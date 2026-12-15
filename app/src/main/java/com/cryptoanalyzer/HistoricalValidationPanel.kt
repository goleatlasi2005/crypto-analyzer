package com.cryptoanalyzer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun HistoricalValidationPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runner = remember { HistoricalValidationRunner() }
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<HistoricalValidationReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF29213D))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(
                "ارزیابی تاریخچه و اعتبار تشخیص روند",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "کیفیت ۲۴ فایل CSV را بررسی می‌کند و بک‌تست را فقط روی بازه‌های پیوسته اجرا می‌کند. این عملیات فقط خواندنی است.",
                color = Color.LightGray,
                fontSize = 12.sp
            )
            Button(
                onClick = {
                    scope.launch {
                        running = true
                        error = null
                        report = null
                        try {
                            report = runner.run(File(context.filesDir, "historical-data"))
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            error = failure.message ?: "بررسی تاریخچه ناموفق بود."
                        } finally {
                            running = false
                        }
                    }
                },
                enabled = !running,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8652D8))
            ) {
                Text(if (running) "در حال بررسی..." else "بررسی کیفیت و اجرای بک‌تست")
            }
            if (running) CircularProgressIndicator(color = Color(0xFFB68CFF))
            error?.let { Text(it, color = Color(0xFFFCA5A5), fontSize = 12.sp) }
            report?.let { result ->
                Divider(color = Color.DarkGray)
                Text(
                    "مجموع کندل‌ها: ${result.totalActual} از ${result.totalExpected} کندل مورد انتظار",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "مجموع پوشش: ${percent(result.totalActual, result.totalExpected)}٪ | سری‌های دارای نتیجه بک‌تست: ${result.evaluatedSeries} از ۲۴",
                    color = Color(0xFF86EFAC),
                    fontSize = 12.sp
                )
                result.series.forEach { item ->
                    Divider(color = Color.DarkGray)
                    Text(
                        "${item.exchange} · ${item.symbol} · ${item.timeframe}",
                        color = Color(0xFFB68CFF),
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "کندل: ${item.actualCandles} / ${item.expectedCandles} | پوشش: ${"%.1f".format(item.coveragePercent)}٪",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                    Text(
                        "کندل مفقود: ${item.missingIntervals} | تکراری: ${item.duplicateRows} | فاصله نامنظم: ${item.irregularGaps} | ردیف نامعتبر: ${item.malformedRows}",
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                    item.backtest?.let { backtest ->
                        Text(
                            "نمونه ارزیابی: ${backtest.evaluatedSamples} | دقت: ${ratio(backtest.accuracy)} | دقت متوازن: ${ratio(backtest.balancedAccuracy)} | پوشش بک‌تست: ${ratio(backtest.coverage)}",
                            color = Color.White,
                            fontSize = 12.sp
                        )
                        Text(
                            "Precision صعودی/نزولی/خنثی: ${ratio(backtest.perClass[TrendDirection.BULLISH]?.precision)} / ${ratio(backtest.perClass[TrendDirection.BEARISH]?.precision)} / ${ratio(backtest.perClass[TrendDirection.NEUTRAL]?.precision)}",
                            color = Color.LightGray,
                            fontSize = 11.sp
                        )
                        Text(
                            "Recall صعودی/نزولی/خنثی: ${ratio(backtest.perClass[TrendDirection.BULLISH]?.recall)} / ${ratio(backtest.perClass[TrendDirection.BEARISH]?.recall)} / ${ratio(backtest.perClass[TrendDirection.NEUTRAL]?.recall)}",
                            color = Color.LightGray,
                            fontSize = 11.sp
                        )
                    } ?: Text(
                        "بک‌تست معتبر کافی برای این سری در دسترس نیست.",
                        color = Color(0xFFFBBF24),
                        fontSize = 11.sp
                    )
                    item.warning?.let {
                        Text("هشدار: $it", color = Color(0xFFFBBF24), fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "از: ${item.firstOpenTime?.let(::utcDate) ?: "—"}",
                            color = Color.Gray,
                            fontSize = 10.sp
                        )
                        Text(
                            "تا: ${item.lastOpenTime?.let(::utcDate) ?: "—"}",
                            color = Color.Gray,
                            fontSize = 10.sp
                        )
                    }
                }
                Text(
                    "توجه: دقت تاریخی، تضمین عملکرد آینده یا احتمال موفقیت معامله نیست. برچسب واقعی این بک‌تست با حرکت قیمت در ۱۲ کندل بعد و آستانه ۱ ATR ساخته می‌شود.",
                    color = Color.Gray,
                    fontSize = 11.sp
                )
            }
        }
    }
}

private fun ratio(value: Double?): String =
    value?.takeIf { it.isFinite() }?.let { "${"%.1f".format(it * 100.0)}٪" } ?: "—"

private fun percent(actual: Int, expected: Int): String =
    if (expected <= 0) "—" else "${"%.1f".format(actual * 100.0 / expected)}"

private fun utcDate(timestamp: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(java.util.Date(timestamp))
