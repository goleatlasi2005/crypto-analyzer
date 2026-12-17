
package com.cryptoanalyzer

import android.os.Bundle
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.startForegroundService(
            this,
            Intent(this, AnalysisRefreshService::class.java).apply {
                action = AnalysisRefreshService.ACTION_SET_SYMBOL
                putExtra(AnalysisRefreshService.EXTRA_SYMBOL, "BTC")
            }
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7001)
        }
        setContent { CryptoAnalyzerApp() }
    }

    override fun onDestroy() {
        // Pressing Back to leave the app ends the monitoring session. Going
        // Home does not finish the activity, so background monitoring remains.
        if (isFinishing && !isChangingConfigurations) {
            stopService(Intent(this, AnalysisRefreshService::class.java))
        }
        super.onDestroy()
    }
}

private data class MarketTicker(
    val price: Double,
    val change: Double,
    val high: Double,
    val low: Double,
    val volume: Double
)

private val client = OkHttpClient()

private suspend fun fetchBinance(symbol: String): MarketTicker =
    withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.binance.com/api/v3/ticker/24hr?symbol=$symbol")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("خطای Binance: ${response.code}")
            val json = JSONObject(
                response.body?.string() ?: error("پاسخی دریافت نشد")
            )
            MarketTicker(
                json.getString("lastPrice").toDouble(),
                json.getString("priceChangePercent").toDouble(),
                json.getString("highPrice").toDouble(),
                json.getString("lowPrice").toDouble(),
                json.getString("volume").toDouble()
            )
        }
    }

private suspend fun fetchNobitex(): Map<String, MarketTicker> =
    withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://apiv2.nobitex.ir/market/stats?srcCurrency=btc,eth&dstCurrency=usdt")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("خطای Nobitex: ${response.code}")
            val json = JSONObject(
                response.body?.string() ?: error("پاسخی دریافت نشد")
            )

            if (json.optString("status") != "ok") {
                error("پاسخ نامعتبر از Nobitex")
            }

            val stats = json.getJSONObject("stats")
            val result = mutableMapOf<String, MarketTicker>()

            listOf("btc", "eth").forEach { coin ->
                val item = stats.optJSONObject("$coin-usdt")
                    ?: error("اطلاعات ${coin.uppercase()} در نوبیتکس موجود نیست")

                result[coin.uppercase()] = MarketTicker(
                    item.getString("latest").toDouble(),
                    item.optString("dayChange", "0").toDouble(),
                    item.optString("dayHigh", "0").toDouble(),
                    item.optString("dayLow", "0").toDouble(),
                    item.optString("volumeSrc", "0").toDouble()
                )
            }
            result
        }
    }

private fun formatNumber(value: Double): String =
    DecimalFormat("#,##0.00").format(value)

@Composable
private fun ExchangeCard(
    exchange: String,
    coin: String,
    data: MarketTicker?,
    error: String?,
    updatedAt: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF29213D)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(exchange, color = Color(0xFFD8B4FE), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("$coin / USDT", color = Color.White, fontSize = 14.sp)
                }
                Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    if (data != null) {
                        Text("$${formatNumber(data.price)}", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(if (expanded) "بستن ▲" else "جزئیات ▼", color = Color(0xFFD8B4FE), fontSize = 12.sp)
                }
            }
            if (expanded) {
                if (data != null) {
                    Text("تغییر ۲۴ ساعته: ${String.format(Locale.US, "%+.2f%%", data.change)}", color = if (data.change >= 0) Color(0xFF4ADE80) else Color(0xFFF87171))
                    Text("بیشترین قیمت: $${formatNumber(data.high)}", color = Color.LightGray)
                    Text("کمترین قیمت: $${formatNumber(data.low)}", color = Color.LightGray)
                    Text("حجم: ${formatNumber(data.volume)} $coin", color = Color.LightGray)
                    Text("آخرین به‌روزرسانی: $updatedAt", color = Color(0xFFD8B4FE), fontSize = 12.sp)
                } else {
                    Text(error ?: "در حال دریافت اطلاعات...", color = if (error != null) Color(0xFFF87171) else Color.LightGray)
                }
            }
        }
    }
}
@Composable
fun CryptoAnalyzerApp() {
    var selectedCoin by remember { mutableStateOf("BTC") }
    var showAnalysis by remember { mutableStateOf(false) }
    var sourcesExpanded by remember(selectedCoin) { mutableStateOf(false) }
    var binanceExpanded by remember(selectedCoin) { mutableStateOf(false) }
    var nobitexExpanded by remember(selectedCoin) { mutableStateOf(false) }

    // Keep both symbols independently so the first BTC response cannot be
    // displayed as ETH while the next ticker broadcast is still pending.
    val binanceTickers = remember { mutableStateMapOf<String, MarketTicker>() }
    val nobitexTickers = remember { mutableStateMapOf<String, MarketTicker>() }
    val binanceErrors = remember { mutableStateMapOf<String, String>() }
    val nobitexErrors = remember { mutableStateMapOf<String, String>() }
    val tickerUpdatedAt = remember { mutableStateMapOf<String, String>() }

    var manualRefresh by remember { mutableStateOf(0) }

    val context = LocalContext.current

    LaunchedEffect(selectedCoin) {
        context.startService(
            Intent(context, AnalysisRefreshService::class.java).apply {
                action = AnalysisRefreshService.ACTION_SET_SYMBOL
                putExtra(AnalysisRefreshService.EXTRA_SYMBOL, selectedCoin)
            }
        )
    }

    LaunchedEffect(manualRefresh) {
        if (manualRefresh > 0) {
            context.startService(
                Intent(context, AnalysisRefreshService::class.java).apply {
                    action = AnalysisRefreshService.ACTION_REFRESH_TICKERS
                }
            )
        }
    }

    DisposableEffect(context, selectedCoin) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != AnalysisRefreshService.ACTION_TICKER_UPDATED) return
                val exchange = intent.getStringExtra(AnalysisRefreshService.EXTRA_EXCHANGE)
                val coin = intent.getStringExtra(AnalysisRefreshService.EXTRA_SYMBOL)
                val error = intent.getStringExtra(AnalysisRefreshService.EXTRA_ERROR)
                val ticker = if (error == null) {
                    MarketTicker(
                        price = intent.getDoubleExtra("price", 0.0),
                        change = intent.getDoubleExtra("change", 0.0),
                        high = intent.getDoubleExtra("high", 0.0),
                        low = intent.getDoubleExtra("low", 0.0),
                        volume = intent.getDoubleExtra("volume", 0.0)
                    )
                } else null
                if (coin == "BTC" || coin == "ETH") {
                    val timestamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    when (exchange) {
                        "Binance" -> {
                            if (ticker != null) binanceTickers[coin] = ticker
                            if (error != null) binanceErrors[coin] = error else binanceErrors.remove(coin)
                            tickerUpdatedAt["Binance:$coin"] = timestamp
                        }
                        "Nobitex" -> {
                            if (ticker != null) nobitexTickers[coin] = ticker
                            if (error != null) nobitexErrors[coin] = error else nobitexErrors.remove(coin)
                            tickerUpdatedAt["Nobitex:$coin"] = timestamp
                        }
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(AnalysisRefreshService.ACTION_TICKER_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF171126)
        ) {
            if (showAnalysis) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Button(
                        onClick = { showAnalysis = false },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF9333EA)
                        )
                    ) {
                        Text("بازگشت به صفحه اصلی")
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        AnalysisScreen(symbol = selectedCoin)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        Text(
                            "Crypto Analyzer",
                            color = Color(0xFFE9D5FF),
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "تحلیل هوشمند بازار ارز دیجیتال",
                            color = Color.LightGray
                        )
                    }

                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            listOf("BTC", "ETH").forEach { coin ->
                                Button(
                                    onClick = { selectedCoin = coin },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (selectedCoin == coin)
                                            Color(0xFF9333EA) else Color(0xFF3B3150)
                                    )
                                ) {
                                    Text(coin)
                                }
                            }
                        }
                    }

                    item {
                        Button(
                            onClick = { manualRefresh++ },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF9333EA)
                            )
                        ) {
                            Text("⟳ به‌روزرسانی قیمت‌ها")
                        }
                    }

                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF29213D)),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { sourcesExpanded = !sourcesExpanded },
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("منابع قیمت", color = Color(0xFFD8B4FE), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                        Text("قیمت دریافتی از صرافی‌ها و مقایسه آن‌ها", color = Color.LightGray, fontSize = 12.sp)
                                    }
                                    Text(if (sourcesExpanded) "▲" else "▼", color = Color(0xFFD8B4FE), fontSize = 18.sp)
                                }
                                if (sourcesExpanded) {
                                    ExchangeCard(
                                        exchange = "Binance", coin = selectedCoin, data = binanceTickers[selectedCoin],
                                        error = binanceErrors[selectedCoin], updatedAt = tickerUpdatedAt["Binance:$selectedCoin"] ?: "",
                                        expanded = binanceExpanded, onToggle = { binanceExpanded = !binanceExpanded }
                                    )
                                    ExchangeCard(
                                        exchange = "Nobitex", coin = selectedCoin, data = nobitexTickers[selectedCoin],
                                        error = nobitexErrors[selectedCoin], updatedAt = tickerUpdatedAt["Nobitex:$selectedCoin"] ?: "",
                                        expanded = nobitexExpanded, onToggle = { nobitexExpanded = !nobitexExpanded }
                                    )
                                    val binancePrice = binanceTickers[selectedCoin]?.price
                                    val nobitexPrice = nobitexTickers[selectedCoin]?.price
                                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))) {
                                        Column(Modifier.padding(16.dp)) {
                                            Text("مقایسه قیمت دو صرافی", color = Color(0xFFD8B4FE), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                            if (binancePrice != null && nobitexPrice != null) {
                                                Text("اختلاف قیمت: $${formatNumber(kotlin.math.abs(binancePrice - nobitexPrice))}", color = Color.White)
                                            } else {
                                                Text("پس از دریافت قیمت هر دو صرافی نمایش داده می‌شود.", color = Color.LightGray)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Button(
                            onClick = { showAnalysis = true },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF9333EA)
                            )
                        ) {
                            Text(
                                "تحلیل تکنیکال $selectedCoin",
                                fontSize = 17.sp
                            )
                        }
                    }

                    item {
                        Text(
                            "تایم‌فریم‌ها: 5m • 15m • 30m • 1h • 4h • 1d",
                            color = Color.LightGray
                        )
                    }

                    item {
                        Text(
                            "RSI • MACD • EMA • SMA • Bollinger Bands • Ichimoku • Fibonacci • Volume",
                            color = Color.LightGray
                        )
                    }

                    item {
                        Text(
                            "این برنامه فقط تحلیل ارائه می‌دهد و هیچ معامله‌ای انجام نمی‌دهد.",
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}
