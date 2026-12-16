package com.cryptoanalyzer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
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
fun HistoricalImportPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importer = remember { HistoricalHistoryImporter() }

    var importing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<HistoricalBatchProgress?>(null) }
    var result by remember { mutableStateOf<HistoricalBatchResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF29213D))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "دریافت تاریخچهٔ شش‌ماهه",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "داده‌های BTC و ETH از Binance برای شش ماه و از Nobitex برای ۵، ۱۵ و ۳۰ دقیقه یک هفته و برای ۱، ۴ ساعته و روزانه شش ماه دریافت و جداگانه ذخیره می‌شوند.",
                color = Color.LightGray,
                fontSize = 13.sp
            )
            Text(
                "این عملیات فقط دادهٔ عمومی بازار را می‌خواند و هیچ سفارش یا معامله‌ای ثبت نمی‌کند.",
                color = Color(0xFFB8A9D6),
                fontSize = 12.sp
            )

            Button(
                onClick = {
                    scope.launch {
                        importing = true
                        progress = null
                        result = null
                        errorMessage = null
                        try {
                            result = importer.importLastSixMonths(
                                directory = File(context.filesDir, "historical-data"),
                                onProgress = { progress = it }
                            )
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            errorMessage = error.message ?: "دریافت تاریخچه ناموفق بود."
                        } finally {
                            importing = false
                        }
                    }
                },
                enabled = !importing,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF8652D8)
                )
            ) {
                Text(if (importing) "در حال دریافت..." else "شروع دریافت تاریخچه")
            }

            if (importing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                progress?.let { current ->
                    Text(
                        "مجموعه ${current.completedSeries} از ${current.totalSeries}",
                        color = Color.White,
                        fontSize = 13.sp
                    )
                    Text(
                        "${current.currentRequest.exchange} · ${current.currentRequest.symbol} · ${current.currentRequest.timeframe}",
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                    current.pageProgress?.let { page ->
                        Text(
                            "صفحه‌های دریافت‌شده: ${page.pagesFetched} | کندل‌های خام: ${page.rawCandlesReceived}",
                            color = Color.LightGray,
                            fontSize = 12.sp
                        )
                    }
                }
                Text(
                    "دریافت کامل ۲۴ مجموعه ممکن است چند دقیقه زمان ببرد.",
                    color = Color.LightGray,
                    fontSize = 12.sp
                )
            }

            result?.let { completed ->
                Text(
                    "پایان دریافت: ${completed.successfulSeries} موفق، ${completed.failedSeries} ناموفق",
                    color = if (completed.failedSeries == 0) Color(0xFF86EFAC) else Color(0xFFFBBF24),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "تعداد کل کندل‌های معتبر: ${completed.totalCandles}",
                    color = Color.White,
                    fontSize = 13.sp
                )
                Text(
                    "فایل‌ها در حافظهٔ داخلی برنامه، پوشهٔ historical-data ذخیره شدند.",
                    color = Color.LightGray,
                    fontSize = 12.sp
                )
                completed.series.filter { it.error != null }.forEach { failed ->
                    Text(
                        "${failed.request.exchange} · ${failed.request.symbol} · ${failed.request.timeframe}: ${failed.error}",
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp
                    )
                }
            }

            errorMessage?.let {
                Text(it, color = Color(0xFFFCA5A5), fontSize = 13.sp)
            }
        }
    }
}
