package com.cryptoanalyzer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Owns all live market polling while the app task exists. Removing the task
 * stops this service; START_NOT_STICKY prevents automatic resurrection.
 */
class AnalysisRefreshService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)
    private val stateMutex = Mutex()
    private val httpClient = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    @Volatile private var activeSymbol: String = "BTC"
    @Volatile private var latestResults: List<ExchangeMultiTimeframeAnalysis> = emptyList()
    private var analysisJob: Job? = null
    private var schedulerJob: Job? = null
    private var tickerJob: Job? = null
    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted) {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                // Older Android versions do not define the specialUse type bit.
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
        }

        when (intent?.action) {
            ACTION_SET_SYMBOL -> {
                val requested = intent.getStringExtra(EXTRA_SYMBOL)
                    ?.uppercase()?.takeIf { it == "BTC" || it == "ETH" } ?: "BTC"
                if (requested != activeSymbol || analysisJob == null) {
                    activeSymbol = requested
                    latestResults = emptyList()
                    startAnalysisCycle(requested)
                }
                if (tickerJob == null) startTickerLoop()
            }
            ACTION_REFRESH_TICKERS -> serviceScope.launch { refreshTickers() }
        }
        return START_NOT_STICKY
    }

    private fun startAnalysisCycle(symbol: String) {
        analysisJob?.cancel()
        schedulerJob?.cancel()
        analysisJob = serviceScope.launch {
            val repository = MultiTimeframeAnalysisRepository(applicationContext)
            try {
                // On every app launch/symbol change, each series catches up from
                // its persisted last candle before normal boundary scheduling.
                val initial = repository.analyze(symbol, forceRefresh = true)
                stateMutex.withLock { latestResults = initial }
                sendAnalysisUpdated(symbol)
                launchTimeframeSchedulers(repository, symbol)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                sendAnalysisUpdated(symbol)
            }
        }
    }

    private fun launchTimeframeSchedulers(
        repository: MultiTimeframeAnalysisRepository,
        symbol: String
    ) {
        // Keep all 12 clocks under one cancellable parent. A coin switch or
        // task removal must not leave schedulers running for an old symbol.
        schedulerJob = serviceScope.launch {
            kotlinx.coroutines.coroutineScope {
                listOf("Binance", "Nobitex").forEach { exchange ->
                    MultiTimeframeAnalysisRepository.supportedTimeframes.forEach { timeframe ->
                        launch {
                            var retryAfterUnchangedOrFailedRefresh = false
                            while (true) {
                                val lastOpen = stateMutex.withLock {
                                    latestResults.firstOrNull { it.exchange == exchange }
                                        ?.timeframeSignals
                                        ?.firstOrNull { it.timeframe == timeframe }
                                        ?.candles?.lastOrNull()?.openTime
                                }
                                val waitMillis = if (retryAfterUnchangedOrFailedRefresh) {
                                    CANDLE_REFRESH_RETRY_DELAY_MS
                                } else {
                                    nextTimeframeRefreshDelayMillis(
                                        timeframe,
                                        System.currentTimeMillis(),
                                        lastOpen
                                    )
                                }
                                delay(waitMillis)
                                try {
                                    val updated = repository.analyzeExchangeTimeframe(
                                        symbol = symbol,
                                        timeframe = timeframe,
                                        exchange = exchange,
                                        forceRefresh = true
                                    )
                                    val refreshedLastOpen = updated.firstOrNull()
                                        ?.timeframeSignals
                                        ?.firstOrNull { it.timeframe == timeframe }
                                        ?.candles?.lastOrNull()?.openTime
                                    stateMutex.withLock {
                                        latestResults = repository.mergeTimeframeResults(latestResults, updated)
                                    }
                                    sendAnalysisUpdated(symbol, exchange, timeframe)
                                    // If the exchange has not published the new candle yet,
                                    // retry at a bounded interval rather than spinning at 1 ms.
                                    retryAfterUnchangedOrFailedRefresh =
                                        lastOpen != null && (refreshedLastOpen == null || refreshedLastOpen <= lastOpen)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    // Retry this timeframe later; other schedulers remain independent.
                                    retryAfterUnchangedOrFailedRefresh = true
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun startTickerLoop() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            var nextTick = System.currentTimeMillis()
            while (true) {
                refreshTickers()
                nextTick += TICKER_INTERVAL_MS
                val wait = (nextTick - System.currentTimeMillis()).coerceAtLeast(1L)
                delay(wait)
            }
        }
    }

    private suspend fun refreshTickers() {
        val binanceTask = serviceScope.async { runCatching { fetchBinanceTicker("BTCUSDT") to fetchBinanceTicker("ETHUSDT") } }
        val nobitexTask = serviceScope.async { runCatching { fetchNobitexTickers() } }
        val binanceResult = binanceTask.await()
        val nobitexResult = nobitexTask.await()

        binanceResult.onSuccess { (btc, eth) ->
            sendTicker("Binance", "BTC", btc)
            sendTicker("Binance", "ETH", eth)
        }.onFailure { sendTickerError("Binance", activeSymbol, it.message ?: "خطای دریافت Binance") }

        nobitexResult.onSuccess { values ->
            values.forEach { (coin, ticker) -> sendTicker("Nobitex", coin, ticker) }
        }.onFailure { sendTickerError("Nobitex", activeSymbol, it.message ?: "خطای دریافت Nobitex") }
    }

    private suspend fun fetchBinanceTicker(symbol: String): ServiceTicker {
        val request = Request.Builder()
            .url("https://api.binance.com/api/v3/ticker/24hr?symbol=$symbol")
            .build()
        httpClient.newCall(request).awaitResponse().use { response ->
            if (!response.isSuccessful) error("خطای Binance: ${response.code}")
            val json = JSONObject(response.body?.string() ?: error("پاسخی دریافت نشد"))
            return ServiceTicker(
                json.getString("lastPrice").toDouble(),
                json.getString("priceChangePercent").toDouble(),
                json.getString("highPrice").toDouble(),
                json.getString("lowPrice").toDouble(),
                json.getString("volume").toDouble()
            )
        }
    }

    private suspend fun fetchNobitexTickers(): Map<String, ServiceTicker> {
        val request = Request.Builder()
            .url("https://apiv2.nobitex.ir/market/stats?srcCurrency=btc,eth&dstCurrency=usdt")
            .build()
        httpClient.newCall(request).awaitResponse().use { response ->
            if (!response.isSuccessful) error("خطای Nobitex: ${response.code}")
            val json = JSONObject(response.body?.string() ?: error("پاسخی دریافت نشد"))
            if (json.optString("status") != "ok") error("پاسخ نامعتبر از Nobitex")
            val stats = json.getJSONObject("stats")
            return listOf("btc", "eth").associate { raw ->
                val item = stats.optJSONObject("$raw-usdt")
                    ?: error("اطلاعات ${raw.uppercase()} در نوبیتکس موجود نیست")
                raw.uppercase() to ServiceTicker(
                    item.getString("latest").toDouble(),
                    item.optString("dayChange", "0").toDouble(),
                    item.optString("dayHigh", "0").toDouble(),
                    item.optString("dayLow", "0").toDouble(),
                    item.optString("volumeSrc", "0").toDouble()
                )
            }
        }
    }

    private fun sendTicker(exchange: String, coin: String, ticker: ServiceTicker) {
        sendBroadcast(Intent(ACTION_TICKER_UPDATED).setPackage(packageName).apply {
            putExtra(EXTRA_EXCHANGE, exchange)
            putExtra(EXTRA_SYMBOL, coin)
            putExtra("price", ticker.price)
            putExtra("change", ticker.change)
            putExtra("high", ticker.high)
            putExtra("low", ticker.low)
            putExtra("volume", ticker.volume)
        })
    }

    private fun sendTickerError(exchange: String, coin: String, message: String) {
        sendBroadcast(Intent(ACTION_TICKER_UPDATED).setPackage(packageName).apply {
            putExtra(EXTRA_EXCHANGE, exchange)
            putExtra(EXTRA_SYMBOL, coin)
            putExtra(EXTRA_ERROR, message)
        })
    }

    private fun sendAnalysisUpdated(
        symbol: String,
        exchange: String? = null,
        timeframe: String? = null
    ) {
        sendBroadcast(Intent(ACTION_ANALYSIS_UPDATED).setPackage(packageName).apply {
            putExtra(EXTRA_SYMBOL, symbol)
            exchange?.let { putExtra(EXTRA_EXCHANGE, it) }
            timeframe?.let { putExtra(EXTRA_TIMEFRAME, it) }
        })
    }

    private fun buildNotification(): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("تحلیل بازار فعال است")
            .setContentText("به‌روزرسانی قیمت‌ها و کندل‌های Binance و Nobitex ادامه دارد.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "به‌روزرسانی تحلیل بازار",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "اعلان دائمی هنگام فعال بودن تحلیل در پس‌زمینه"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        serviceScope.cancel()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private data class ServiceTicker(
        val price: Double,
        val change: Double,
        val high: Double,
        val low: Double,
        val volume: Double
    )

    companion object {
        const val ACTION_SET_SYMBOL = "com.cryptoanalyzer.action.SET_SYMBOL"
        const val ACTION_REFRESH_TICKERS = "com.cryptoanalyzer.action.REFRESH_TICKERS"
        const val ACTION_TICKER_UPDATED = "com.cryptoanalyzer.action.TICKER_UPDATED"
        const val ACTION_ANALYSIS_UPDATED = "com.cryptoanalyzer.action.ANALYSIS_UPDATED"
        const val EXTRA_SYMBOL = "symbol"
        const val EXTRA_EXCHANGE = "exchange"
        const val EXTRA_TIMEFRAME = "timeframe"
        const val EXTRA_ERROR = "error"
        private const val CHANNEL_ID = "analysis_refresh"
        private const val NOTIFICATION_ID = 4107
        private const val TICKER_INTERVAL_MS = 20_000L
    }
}
