package com.cryptoanalyzer

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Durable, series-level checkpoint. A process death may restart the currently
 * downloading series, but already completed CSVs are never downloaded again.
 */
internal class HistoricalImportCheckpoint private constructor(
    private val directory: File,
    val range: HistoricalDateRange,
    private val completed: MutableSet<String>
) {
    fun isCompleted(request: HistoricalCandleRequest): Boolean =
        key(request) in completed

    fun markCompleted(request: HistoricalCandleRequest) {
        completed += key(request)
        persist()
    }

    private fun persist() {
        if (!directory.exists() && !directory.mkdirs()) {
            error("پوشه ذخیره وضعیت دریافت تاریخچه ساخته نشد.")
        }
        val properties = Properties().apply {
            setProperty("version", "2")
            setProperty("startTimeMillis", range.startTimeMillis.toString())
            setProperty("endTimeExclusiveMillis", range.endTimeExclusiveMillis.toString())
            setProperty("completed", completed.sorted().joinToString("|"))
        }
        val target = File(directory, CHECKPOINT_FILE)
        val temporary = File(directory, "$CHECKPOINT_FILE.tmp")
        temporary.outputStream().use { properties.store(it, "Historical import checkpoint") }
        try {
            Files.move(
                temporary.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val CHECKPOINT_FILE = "import-checkpoint.properties"

        fun loadOrCreate(directory: File, nowMillis: Long): HistoricalImportCheckpoint {
            val file = File(directory, CHECKPOINT_FILE)
            if (file.isFile) {
                try {
                    val properties = Properties().apply {
                        file.inputStream().use(::load)
                    }
                    val range = HistoricalDateRange(
                        properties.getProperty("startTimeMillis").toLong(),
                        properties.getProperty("endTimeExclusiveMillis").toLong()
                    )
                    val completed = if (properties.getProperty("version") == "2") {
                        properties.getProperty("completed", "")
                            .split('|').filter { it.isNotBlank() }.toMutableSet()
                    } else mutableSetOf()
                    return HistoricalImportCheckpoint(directory, range, completed)
                } catch (_: Exception) {
                    // A corrupt checkpoint must not prevent a fresh, safe import.
                }
            }
            return HistoricalImportCheckpoint(
                directory,
                HistoricalDateRange.lastSixCalendarMonths(nowMillis),
                mutableSetOf()
            )
        }

        private fun key(request: HistoricalCandleRequest): String =
            "${request.exchange.name}:${request.symbol.uppercase()}:${request.timeframe}:${request.startTimeMillis}:${request.endTimeExclusiveMillis}"
    }
}
