
package com.cryptoanalyzer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

private val analysisBackground = Color(0xFF171326)
private val analysisCard = Color(0xFF29213D)
private val analysisPurple = Color(0xFFB68CFF)

@Composable
fun AnalysisScreen(symbol: String) {

    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext
    val multiRepository = remember(appContext) { MultiTimeframeAnalysisRepository(appContext) }

    var timeframe by remember { mutableStateOf("1h") }
    var supportTimeframe by remember { mutableStateOf("5m") }

    var chartExpanded by remember { mutableStateOf(false) }
    var chartBinanceExpanded by remember(symbol) { mutableStateOf(false) }
    var chartNobitexExpanded by remember(symbol) { mutableStateOf(false) }
    var supportExpanded by remember { mutableStateOf(false) }
    var supportBinanceExpanded by remember(symbol) { mutableStateOf(false) }
    var supportNobitexExpanded by remember(symbol) { mutableStateOf(false) }
    var signalExpanded by remember(symbol) { mutableStateOf(false) }
    var signalBinanceExpanded by remember(symbol) { mutableStateOf(false) }
    var signalNobitexExpanded by remember(symbol) { mutableStateOf(false) }
    var multiAnalysisExpanded by remember(symbol) { mutableStateOf(false) }
    var binanceAnalysisExpanded by remember(symbol) { mutableStateOf(false) }
    var nobitexAnalysisExpanded by remember(symbol) { mutableStateOf(false) }

    var chartResults by remember {
        mutableStateOf<List<Pair<String, List<Candle>>>>(emptyList())
    }

    var multiResults by remember {
        mutableStateOf<List<ExchangeMultiTimeframeAnalysis>>(emptyList())
    }

    var supportResults by remember {
        mutableStateOf<List<Pair<String, List<SupportResistanceLevel>>>>(emptyList())
    }

    var loading by remember { mutableStateOf(false) }
    var supportLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun loadAnalysis(forceRefresh: Boolean = false) {
        scope.launch {
            loading = true
            errorMessage = null
            try {
                val result = withContext(Dispatchers.Default) {
                    multiRepository.analyze(symbol, forceRefresh)
                }
                multiResults = result
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                errorMessage = error.message ?: "خطا در دریافت اطلاعات بازار"
            } finally {
                loading = false
            }
        }
    }

    fun refreshTimeframe(targetTimeframe: String) {
        scope.launch {
            loading = true
            supportLoading = targetTimeframe == supportTimeframe
            try {
                val current = multiResults
                val updated = withContext(Dispatchers.Default) {
                    val incoming = multiRepository.analyzeTimeframe(
                        symbol = symbol,
                        timeframe = targetTimeframe,
                        forceRefresh = true
                    )
                    multiRepository.mergeTimeframeResults(current, incoming)
                }
                multiResults = updated
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                errorMessage = error.message ?: "خطا در به‌روزرسانی $targetTimeframe"
            } finally {
                loading = false
                supportLoading = false
            }
        }
    }

    LaunchedEffect(symbol) {
        loadAnalysis(forceRefresh = false)
    }

    DisposableEffect(appContext, symbol) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: Intent?) {
                if (intent?.action == AnalysisRefreshService.ACTION_ANALYSIS_UPDATED &&
                    intent.getStringExtra(AnalysisRefreshService.EXTRA_SYMBOL) == symbol
                ) {
                    scope.launch {
                        try {
                            val exchange = intent.getStringExtra(AnalysisRefreshService.EXTRA_EXCHANGE)
                            val updatedTimeframe = intent.getStringExtra(AnalysisRefreshService.EXTRA_TIMEFRAME)
                            val current = multiResults
                            val result = withContext(Dispatchers.Default) {
                                if (!exchange.isNullOrBlank() && !updatedTimeframe.isNullOrBlank()) {
                                    val incoming = multiRepository.analyzeExchangeTimeframe(
                                        symbol = symbol,
                                        timeframe = updatedTimeframe,
                                        exchange = exchange,
                                        forceRefresh = false
                                    )
                                    multiRepository.mergeTimeframeResults(current, incoming)
                                } else {
                                    // Initial service catch-up has no single-frame scope.
                                    multiRepository.analyze(symbol, forceRefresh = false)
                                }
                            }
                            multiResults = result
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            errorMessage = error.message ?: "خطا در دریافت اطلاعات بازار"
                        }
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(AnalysisRefreshService.ACTION_ANALYSIS_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { appContext.unregisterReceiver(receiver) }
    }

    LaunchedEffect(multiResults, timeframe, supportTimeframe) {
        val current = multiResults
        val derived = withContext(Dispatchers.Default) {
            val charts = current.mapNotNull { result ->
                result.timeframeSignals
                    .firstOrNull { it.timeframe == timeframe }
                    ?.candles
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { result.exchange to it }
            }
            val supports = current.mapNotNull { result ->
                result.timeframeSignals
                    .firstOrNull { it.timeframe == supportTimeframe }
                    ?.candles
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { candles ->
                        result.exchange to SupportResistanceEngine.analyze(candles)
                    }
            }
            charts to supports
        }
        chartResults = derived.first
        supportResults = derived.second
    }

    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = analysisBackground
        ) {
            LazyColumn(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {

                item {
                    Text(
                        "تحلیل تکنیکال $symbol",
                        color = Color.White,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Button(
                        onClick = { loadAnalysis(forceRefresh = true) },
                        enabled = !loading && !supportLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF8652D8)
                        )
                    ) {
                        Text("⟳ به‌روزرسانی کل صفحه")
                    }
                }


                // بخش کشویی نمودار
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = analysisCard
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    chartExpanded = !chartExpanded
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "📊 نمودار قیمت",
                                        color = Color.White,
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        if (chartExpanded) "▲" else "▼",
                                        color = analysisPurple,
                                        fontSize = 18.sp
                                    )
                                }
                            }

                            if (chartExpanded) {
                                Text(
                                    "انتخاب تایم‌فریم نمودار",
                                    color = analysisPurple,
                                    fontWeight = FontWeight.Bold
                                )

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        listOf("5m", "15m", "30m"),
                                        listOf("1h", "4h", "1d")
                                    ).forEach { rowFrames ->
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            rowFrames.forEach { frame ->
                                                FilterChip(
                                                    selected = timeframe == frame,
                                                    onClick = { timeframe = frame },
                                                    label = { Text(frame) }
                                                )
                                            }
                                        }
                                    }
                                }

                                if (loading) {
                                    CircularProgressIndicator(color = analysisPurple)
                                    Text(
                                        "در حال دریافت اطلاعات بازار...",
                                        color = Color.LightGray
                                    )
                                }

                                Button(
                                    onClick = { refreshTimeframe(timeframe) },
                                    enabled = !loading,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF8652D8)
                                    )
                                ) {
                                    Text("⟳ به‌روزرسانی نمودار و تحلیل")
                                }

                                if (errorMessage != null) {
                                    Text(
                                        errorMessage!!,
                                        color = Color(0xFFF87171)
                                    )
                                }

                                val binanceChart = chartResults.firstOrNull { it.first == "Binance" }
                                val nobitexChart = chartResults.firstOrNull { it.first == "Nobitex" }
                                val binanceChartError = multiResults.firstOrNull { it.exchange == "Binance" }
                                    ?.timeframeSignals?.firstOrNull { it.timeframe == timeframe }?.error
                                val nobitexChartError = multiResults.firstOrNull { it.exchange == "Nobitex" }
                                    ?.timeframeSignals?.firstOrNull { it.timeframe == timeframe }?.error

                                if (binanceChart != null) {
                                    ChartSourceDrawer(binanceChart, timeframe, chartBinanceExpanded) {
                                        chartBinanceExpanded = !chartBinanceExpanded
                                    }
                                } else {
                                    SourceStatusDrawer("Binance", chartBinanceExpanded, {
                                        chartBinanceExpanded = !chartBinanceExpanded
                                    }, binanceChartError ?: "هنوز داده نمودار از Binance دریافت نشده است.")
                                }

                                if (nobitexChart != null) {
                                    ChartSourceDrawer(nobitexChart, timeframe, chartNobitexExpanded) {
                                        chartNobitexExpanded = !chartNobitexExpanded
                                    }
                                } else {
                                    SourceStatusDrawer("Nobitex", chartNobitexExpanded, {
                                        chartNobitexExpanded = !chartNobitexExpanded
                                    }, nobitexChartError ?: "هنوز داده نمودار از Nobitex دریافت نشده است.")
                                }
                            }
                        }
                    }
                }

                // بخش کشویی حمایت و مقاومت
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = analysisCard
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    supportExpanded = !supportExpanded
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "📈 حمایت و مقاومت",
                                        color = Color.White,
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        if (supportExpanded) "▲" else "▼",
                                        color = analysisPurple,
                                        fontSize = 18.sp
                                    )
                                }
                            }

                            if (supportExpanded) {
                                Text(
                                    "انتخاب تایم‌فریم سطوح:",
                                    color = analysisPurple
                                )

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        listOf("5m", "15m", "30m"),
                                        listOf("1h", "4h", "1d")
                                    ).forEach { rowFrames ->
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            rowFrames.forEach { frame ->
                                                FilterChip(
                                                    selected = supportTimeframe == frame,
                                                    onClick = {
                                                        supportTimeframe = frame
                                                    },
                                                    label = { Text(frame) }
                                                )
                                            }
                                        }
                                    }
                                }

                                Button(
                                    onClick = { refreshTimeframe(supportTimeframe) },
                                    enabled = !supportLoading,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF8652D8)
                                    )
                                ) {
                                    Text("⟳ به‌روزرسانی حمایت و مقاومت")
                                }

                                if (supportLoading) {
                                    CircularProgressIndicator(color = analysisPurple)
                                    Text(
                                        "در حال محاسبه حمایت و مقاومت...",
                                        color = Color.LightGray
                                    )
                                }

                                if (!supportLoading && supportResults.isEmpty()) {
                                    Text(
                                        "سطوح در دسترس نیستند یا داده کافی دریافت نشده است.",
                                        color = Color.LightGray
                                    )
                                }

                                val binanceSupport = supportResults.firstOrNull { it.first == "Binance" }
                                val nobitexSupport = supportResults.firstOrNull { it.first == "Nobitex" }
                                val binanceSupportError = multiResults.firstOrNull { it.exchange == "Binance" }
                                    ?.timeframeSignals?.firstOrNull { it.timeframe == supportTimeframe }?.error
                                val nobitexSupportError = multiResults.firstOrNull { it.exchange == "Nobitex" }
                                    ?.timeframeSignals?.firstOrNull { it.timeframe == supportTimeframe }?.error
                                if (binanceSupport != null) {
                                    SupportResistanceSourceDrawer(binanceSupport, supportTimeframe, supportBinanceExpanded) {
                                        supportBinanceExpanded = !supportBinanceExpanded
                                    }
                                } else {
                                    SourceStatusDrawer("Binance", supportBinanceExpanded, {
                                        supportBinanceExpanded = !supportBinanceExpanded
                                    }, binanceSupportError ?: "هنوز داده حمایت و مقاومت Binance برای $supportTimeframe دریافت نشده است.")
                                }
                                if (nobitexSupport != null) {
                                    SupportResistanceSourceDrawer(nobitexSupport, supportTimeframe, supportNobitexExpanded) {
                                        supportNobitexExpanded = !supportNobitexExpanded
                                    }
                                } else {
                                    SourceStatusDrawer("Nobitex", supportNobitexExpanded, {
                                        supportNobitexExpanded = !supportNobitexExpanded
                                    }, nobitexSupportError ?: "هنوز داده حمایت و مقاومت Nobitex برای $supportTimeframe دریافت نشده است.")
                                }

                                Text(
                                    "سطوح استاتیک از پیوت‌های اخیر و سطوح داینامیک از EMA20، EMA50 و کیجون ایچیموکو محاسبه می‌شوند. قدرت سطوح تخمینی است و واکنش قیمت را تضمین نمی‌کند.",
                                    color = Color.Gray,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = analysisCard)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TextButton(
                                onClick = { multiAnalysisExpanded = !multiAnalysisExpanded },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(
                                            "تحلیل ترکیبی و چندتایم‌فریمی",
                                            color = Color.White,
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            "برآیند کوتاه‌مدت و میان‌مدت هر منبع",
                                            color = Color.LightGray,
                                            fontSize = 12.sp
                                        )
                                    }
                                    Text(
                                        if (multiAnalysisExpanded) "▲" else "▼",
                                        color = analysisPurple,
                                        fontSize = 18.sp
                                    )
                                }
                            }

                            if (multiAnalysisExpanded) {
                                val binanceResult = multiResults.firstOrNull { it.exchange == "Binance" }
                                val nobitexResult = multiResults.firstOrNull { it.exchange == "Nobitex" }

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        TextButton(
                                            onClick = { binanceAnalysisExpanded = !binanceAnalysisExpanded },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text("Binance", color = analysisPurple, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                                Text(if (binanceAnalysisExpanded) "▲" else "▼", color = analysisPurple)
                                            }
                                        }
                                        if (binanceAnalysisExpanded) {
                                            if (loading && binanceResult == null) {
                                                CircularProgressIndicator(color = analysisPurple)
                                            } else if (binanceResult == null) {
                                                Text("داده تحلیلی Binance در دسترس نیست.", color = Color.LightGray)
                                            } else {
                                                ExchangeMultiTimeframeSummary(binanceResult)
                                            }
                                        }
                                    }
                                }

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        TextButton(
                                            onClick = { nobitexAnalysisExpanded = !nobitexAnalysisExpanded },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text("Nobitex", color = analysisPurple, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                                Text(if (nobitexAnalysisExpanded) "▲" else "▼", color = analysisPurple)
                                            }
                                        }
                                        if (nobitexAnalysisExpanded) {
                                            if (loading && nobitexResult == null) {
                                                CircularProgressIndicator(color = analysisPurple)
                                            } else if (nobitexResult == null) {
                                                Text("داده تحلیلی Nobitex در دسترس نیست.", color = Color.LightGray)
                                            } else {
                                                ExchangeMultiTimeframeSummary(nobitexResult)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = analysisCard)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextButton(onClick = { signalExpanded = !signalExpanded }, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("🎯 سیگنال اختصاصی", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                    Text(if (signalExpanded) "▲" else "▼", color = analysisPurple, fontSize = 18.sp)
                                }
                            }
                            if (signalExpanded) {
                                val binanceResult = multiResults.firstOrNull { it.exchange == "Binance" }
                                val nobitexResult = multiResults.firstOrNull { it.exchange == "Nobitex" }
                                if (binanceResult != null) {
                                    SignalSourceDrawer(binanceResult, signalBinanceExpanded) {
                                        signalBinanceExpanded = !signalBinanceExpanded
                                    }
                                } else {
                                    SourceStatusDrawer("Binance", signalBinanceExpanded, {
                                        signalBinanceExpanded = !signalBinanceExpanded
                                    }, "در انتظار دریافت داده‌های اختصاصی Binance...")
                                }
                                if (nobitexResult != null) {
                                    SignalSourceDrawer(nobitexResult, signalNobitexExpanded) {
                                        signalNobitexExpanded = !signalNobitexExpanded
                                    }
                                } else {
                                    SourceStatusDrawer("Nobitex", signalNobitexExpanded, {
                                        signalNobitexExpanded = !signalNobitexExpanded
                                    }, "در انتظار دریافت داده‌های اختصاصی Nobitex...")
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        "نسبت ریسک به بازده بر اساس فاصله قیمت ورود تا حد ضرر و اهداف محاسبه می‌شود. این نسبت تخمینی است و سودآوری معامله را تضمین نمی‌کند. نمودارها از داده‌های صرافی‌ها رسم می‌شوند و امتیاز یا درصد توافق، احتمال موفقیت معامله نیست.",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ExchangeMultiTimeframeSummary(result: ExchangeMultiTimeframeAnalysis) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(
            "تحلیل کوتاه‌مدت" to result.shortTerm,
            "تحلیل میان‌مدت" to result.mediumTerm
        ).forEach { (periodTitle, period) ->
            val signalColor = when (period.finalType) {
                SignalType.BUY -> Color(0xFF4ADE80)
                SignalType.SELL -> Color(0xFFF87171)
                SignalType.HOLD -> Color(0xFFFBBF24)
            }
            val signalText = when (period.finalType) {
                SignalType.BUY -> "خرید"
                SignalType.SELL -> "فروش"
                SignalType.HOLD -> "صبر"
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF29213D))
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(periodTitle, color = analysisPurple, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("تایم‌فریم‌های مبنا: ${period.timeframes.joinToString(" • ")}", color = Color.LightGray, fontSize = 12.sp)
                    Text("برآیند: $signalText", color = signalColor, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("امتیاز ترکیبی: ${period.averageScore} از ۱۰۰", color = Color.White)
                    Text("توافق تایم‌فریم‌ها: ${period.agreementPercent}٪", color = Color.White)

                    val reference = period.referenceSignal
                    if (reference != null) {
                        Divider(color = Color.DarkGray)
                        Text("قیمت مرجع: ${reference.entryPrice}", color = Color.White)
                        val stopLoss = reference.stopLoss
                        val target1 = reference.takeProfit1
                        val target2 = reference.takeProfit2
                        if (stopLoss != null && target1 != null && target2 != null) {
                            Text("حد ضرر: $stopLoss", color = Color(0xFFF87171))
                            Text("هدف اول: $target1", color = Color(0xFF4ADE80))
                            Text("هدف دوم: $target2", color = Color(0xFF4ADE80))
                        }
                    } else {
                        Text("برای این بازه برآیند جهت‌دار یا داده کافی وجود ندارد.", color = Color.LightGray, fontSize = 12.sp)
                    }
                }
            }
        }
        val failedFrames = result.timeframeSignals.filter { it.error != null }
        if (failedFrames.isNotEmpty()) {
            Divider(color = Color.DarkGray)
            Text(
                "وضعیت دریافت داده",
                color = analysisPurple,
                fontWeight = FontWeight.Bold
            )
            failedFrames.forEach { frame ->
                Text(
                    "${frame.timeframe}: ${frame.error}",
                    color = Color(0xFFFBBF24),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun ChartSourceDrawer(
    chart: Pair<String, List<Candle>>,
    timeframe: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(chart.first, color = analysisPurple, fontWeight = FontWeight.Bold)
                    Text(if (expanded) "▲" else "▼", color = analysisPurple)
                }
            }
            if (expanded) {
                Text("نمودار قیمت - $timeframe", color = Color.White, fontWeight = FontWeight.Bold)
                Text("تعداد کندل: ${chart.second.size}", color = Color.LightGray)
                CandlestickChart(candles = chart.second.takeLast(100))
                chart.second.lastOrNull()?.let { last ->
                    Text("آخرین قیمت: ${last.close}", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun SourceStatusDrawer(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    message: String
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(title, color = analysisPurple, fontWeight = FontWeight.Bold)
                    Text(if (expanded) "▲" else "▼", color = analysisPurple)
                }
            }
            if (expanded) Text(message, color = Color.LightGray, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SignalSourceDrawer(
    result: ExchangeMultiTimeframeAnalysis,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(result.exchange, color = analysisPurple, fontWeight = FontWeight.Bold)
                    Text(if (expanded) "▲" else "▼", color = analysisPurple)
                }
            }
            if (expanded) TimeframeSignalTabs(result)
        }
    }
}

@Composable
private fun SupportResistanceSourceDrawer(
    result: Pair<String, List<SupportResistanceLevel>>,
    timeframe: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(result.first, color = analysisPurple, fontWeight = FontWeight.Bold)
                    Text(if (expanded) "▲" else "▼", color = analysisPurple)
                }
            }
            if (expanded) {
                Text("تایم‌فریم: $timeframe", color = Color.LightGray, fontSize = 12.sp)
                if (result.second.isEmpty()) Text("سطح قابل محاسبه‌ای با داده فعلی پیدا نشد.", color = Color.LightGray)
                result.second.forEach { level ->
                    val sideText = if (level.side == LevelSide.SUPPORT) "حمایت" else "مقاومت"
                    val sideColor = if (level.side == LevelSide.SUPPORT) Color(0xFF4ADE80) else Color(0xFFF87171)
                    Text("$sideText | ${level.kind} | قیمت: ${level.price}", color = sideColor, fontWeight = FontWeight.Bold)
                    Text(
                        "فاصله: ${"%.2f".format(level.distancePercent)}٪ | قدرت تخمینی: ${level.strength}/100 | برخوردهای محوری: ${level.touches}",
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

