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
        val checkpoint = HistoricalImportCheckpoint.loadOrCreate(directory, nowMillis)
        val range = checkpoint.range
        val requests = buildRequests(range)
        val store = HistoricalDatasetStore(directory)
        val results = mutableListOf<HistoricalSeriesImportResult>()

        requests.forEachIndexed { index, request ->
            val existingFile = store.fileFor(request)
            if (checkpoint.isCompleted(request) && existingFile.isFile && existingFile.length() > 80L) {
                val candleCount = withContext(Dispatchers.IO) {
                    existingFile.useLines { lines -> (lines.count() - 1).coerceAtLeast(0) }
                }
                if (candleCount > 0) {
                    results += HistoricalSeriesImportResult(
                        request = request,
                        candleCount = candleCount,
                        quality = null,
                        savedFilePath = existingFile.absolutePath,
                        error = null
                    )
                    withContext(Dispatchers.Main.immediate) {
                        onProgress(
                            HistoricalBatchProgress(index + 1, requests.size, request, null)
                        )
                    }
                    return@forEachIndexed
                }
            }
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
                checkpoint.markCompleted(request)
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
                        val requestStart = if (
                            exchange == HistoricalExchange.NOBITEX && timeframe in NOBITEX_SHORT_TIMEFRAMES
                        ) {
                            maxOf(range.startTimeMillis, range.endTimeExclusiveMillis - NOBITEX_SHORT_LOOKBACK_MILLIS)
                        } else range.startTimeMillis
                        add(
                            HistoricalCandleRequest(
                                exchange = exchange, symbol = symbol, timeframe = timeframe,
                                startTimeMillis = requestStart,
                                endTimeExclusiveMillis = range.endTimeExclusiveMillis
                            )
                        )
                    }
                }
            }
        }
}
