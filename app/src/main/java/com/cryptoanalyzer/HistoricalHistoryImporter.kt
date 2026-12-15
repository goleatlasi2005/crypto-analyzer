package com.cryptoanalyzer

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HistoricalSeriesImportResult(
    val request: HistoricalCandleRequest,
    val candleCount: Int,
    val quality: HistoricalDataQuality?,
    val savedFilePath: String?,
    val error: String?
)

data class HistoricalBatchProgress(
    val completedSeries: Int,
    val totalSeries: Int,
    val currentRequest: HistoricalCandleRequest,
    val pageProgress: HistoricalFetchProgress?
)

data class HistoricalBatchResult(
    val range: HistoricalDateRange,
    val series: List<HistoricalSeriesImportResult>
) {
    val successfulSeries: Int get() = series.count { it.error == null }
    val failedSeries: Int get() = series.count { it.error != null }
    val totalCandles: Int get() = series.sumOf { it.candleCount }
}

/** Runs the full BTC/ETH × six-timeframe × two-exchange six-month import. */
class HistoricalHistoryImporter(
    private val repository: HistoricalCandleRepository = HistoricalCandleRepository()
) {
    suspend fun importLastSixMonths(
        directory: File,
        nowMillis: Long = System.currentTimeMillis(),
        onProgress: (HistoricalBatchProgress) -> Unit = {}
    ): HistoricalBatchResult {
        val range = HistoricalDateRange.lastSixCalendarMonths(nowMillis)
        val requests = buildRequests(range)
        val store = HistoricalDatasetStore(directory)
        val results = mutableListOf<HistoricalSeriesImportResult>()

        requests.forEachIndexed { index, request ->
            try {
                val dataset = repository.fetch(request) { page ->
                    withContext(Dispatchers.Main.immediate) {
                        onProgress(
                            HistoricalBatchProgress(
                                completedSeries = index,
                                totalSeries = requests.size,
                                currentRequest = request,
                                pageProgress = page
                            )
                        )
                    }
                }
                if (dataset.candles.isEmpty()) {
                    error("هیچ کندل معتبر و بسته‌شده‌ای برای این مجموعه دریافت نشد.")
                }
                val file = withContext(Dispatchers.IO) { store.save(dataset) }
                results += HistoricalSeriesImportResult(
                    request = request,
                    candleCount = dataset.candles.size,
                    quality = dataset.quality,
                    savedFilePath = file.absolutePath,
                    error = null
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                results += HistoricalSeriesImportResult(
                    request = request,
                    candleCount = 0,
                    quality = null,
                    savedFilePath = null,
                    error = error.message ?: "خطای نامشخص هنگام دریافت تاریخچه"
                )
            }
            withContext(Dispatchers.Main.immediate) {
                onProgress(
                    HistoricalBatchProgress(
                        completedSeries = index + 1,
                        totalSeries = requests.size,
                        currentRequest = request,
                        pageProgress = null
                    )
                )
            }
        }
        return HistoricalBatchResult(range, results)
    }

    internal fun buildRequests(range: HistoricalDateRange): List<HistoricalCandleRequest> =
        buildList {
            HistoricalExchange.values().forEach { exchange ->
                listOf("BTC", "ETH").forEach { symbol ->
                    listOf("5m", "15m", "30m", "1h", "4h", "1d").forEach { timeframe ->
                        add(
                            HistoricalCandleRequest(
                                exchange = exchange,
                                symbol = symbol,
                                timeframe = timeframe,
                                startTimeMillis = range.startTimeMillis,
                                endTimeExclusiveMillis = range.endTimeExclusiveMillis
                            )
                        )
                    }
                }
            }
        }
}
