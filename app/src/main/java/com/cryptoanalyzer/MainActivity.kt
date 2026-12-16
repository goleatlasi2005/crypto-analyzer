
package com.cryptoanalyzer

import android.os.Bundle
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
        setContent { CryptoAnalyzerApp() }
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

private suspend fun fetchBitpin(): Map<String, MarketTicker> =
    withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.bitpin.org/api/v1/mkt/tickers/")
            .header("Accept", "application/json")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("خطای Bitpin: ${response.code}")
            val body = response.body?.string() ?: error("پاسخ خالی از Bitpin")
            val tickers = org.json.JSONArray(body)
            val result = mutableMapOf<String, MarketTicker>()

            for (index in 0 until tickers.length()) {
                val item = tickers.getJSONObject(index)
                val market = item.optString("symbol").uppercase()
                val coin = when (market) {
                    "BTC_USDT", "BTCUSDT" -> "BTC"
                    "ETH_USDT", "ETHUSDT" -> "ETH"
                    else -> continue
                }
                fun number(vararg keys: String): Double {
                    for (key in keys) {
                        val value = item.opt(key)
                        val parsed = when (value) {
                            is Number -> value.toDouble()
                            is String -> value.toDoubleOrNull()
                            else -> null
                        }
                        if (parsed != null) return parsed
                    }
                    return 0.0
                }
                val price = number("price", "last", "last_price")
                val explicitPercent = listOf("percentage", "change_percent", "price_change_percent")
                    .firstNotNullOfOrNull { key ->
                        val value = item.opt(key)
                        when (value) {
                            is Number -> value.toDouble()
                            is String -> value.toDoubleOrNull()
                            else -> null
                        }
                    }
                // Bitpin's raw public ticker contract exposes daily_change_price (absolute),
                // not necessarily a percentage. Convert it using the previous 24h price.
                val dailyChangePrice = number("daily_change_price")
                val previousPrice = price - dailyChangePrice
                val changePercent = explicitPercent
                    ?: if (previousPrice > 0.0) dailyChangePrice / previousPrice * 100.0 else 0.0
                val high = number("high", "high_price")
                val low = number("low", "low_price")
                // The raw ticker endpoint may omit volume; zero means unavailable, not zero trading.
                val volume = number("base_volume", "volume", "volume_base")
                if (price > 0.0) {
                    result[coin] = MarketTicker(price, changePercent, high, low, volume)
                }
            }
            if (result.isEmpty()) error("Bitpin هیچ تیکر معتبری برای BTC_USDT یا ETH_USDT برنگرداند.")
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
                    if (data.volume > 0.0) {
                        Text("حجم: ${formatNumber(data.volume)} $coin", color = Color.LightGray)
                    }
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
    var bitpinExpanded by remember(selectedCoin) { mutableStateOf(false) }

    var binance by remember { mutableStateOf<MarketTicker?>(null) }
    var bitpin by remember { mutableStateOf<MarketTicker?>(null) }
    var binanceError by remember { mutableStateOf<String?>(null) }
    var bitpinError by remember { mutableStateOf<String?>(null) }
    var updatedAt by remember { mutableStateOf("") }

    var manualRefresh by remember { mutableStateOf(0) }

    LaunchedEffect(selectedCoin, manualRefresh) {
        while (true) {
            try {
                binance = fetchBinance("${selectedCoin}USDT")
                binanceError = null
            } catch (e: Exception) {
                binanceError = e.message ?: "خطا در دریافت Binance"
            }

            try {
                val all = fetchBitpin()
                bitpin = all[selectedCoin]
                bitpinError = null
            } catch (e: Exception) {
                bitpinError = e.message ?: "خطا در دریافت Bitpin"
            }

            updatedAt = SimpleDateFormat(
                "HH:mm:ss", Locale.getDefault()
            ).format(Date())

            delay(15_000)
        }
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
                                        exchange = "Binance", coin = selectedCoin, data = binance,
                                        error = binanceError, updatedAt = updatedAt,
                                        expanded = binanceExpanded, onToggle = { binanceExpanded = !binanceExpanded }
                                    )
                                    ExchangeCard(
                                        exchange = "Bitpin", coin = selectedCoin, data = bitpin,
                                        error = bitpinError, updatedAt = updatedAt,
                                        expanded = bitpinExpanded, onToggle = { bitpinExpanded = !bitpinExpanded }
                                    )
                                    val binancePrice = binance?.price
                                    val bitpinPrice = bitpin?.price
                                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))) {
                                        Column(Modifier.padding(16.dp)) {
                                            Text("مقایسه قیمت دو صرافی", color = Color(0xFFD8B4FE), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                            if (binancePrice != null && bitpinPrice != null) {
                                                Text("اختلاف قیمت: $${formatNumber(kotlin.math.abs(binancePrice - bitpinPrice))}", color = Color.White)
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
