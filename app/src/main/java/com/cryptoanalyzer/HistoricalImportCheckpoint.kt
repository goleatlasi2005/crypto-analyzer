package com.cryptoanalyzer

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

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
        val json = JSONObject()
            .put("version", 1)
            .put("startTimeMillis", range.startTimeMillis)
            .put("endTimeExclusiveMillis", range.endTimeExclusiveMillis)
            .put("completed", JSONArray().also { array ->
                completed.sorted().forEach(array::put)
            })
        val target = File(directory, CHECKPOINT_FILE)
        val temporary = File(directory, "$CHECKPOINT_FILE.tmp")
        temporary.writeText(json.toString(), Charsets.UTF_8)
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
        private const val CHECKPOINT_FILE = "import-checkpoint.json"

        fun loadOrCreate(directory: File, nowMillis: Long): HistoricalImportCheckpoint {
            val file = File(directory, CHECKPOINT_FILE)
            if (file.isFile) {
                try {
                    val json = JSONObject(file.readText(Charsets.UTF_8))
                    val range = HistoricalDateRange(
                        json.getLong("startTimeMillis"),
                        json.getLong("endTimeExclusiveMillis")
                    )
                    val array = json.optJSONArray("completed") ?: JSONArray()
                    val completed = buildSet {
                        for (index in 0 until array.length()) add(array.getString(index))
                    }.toMutableSet()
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
            "${request.exchange.name}:${request.symbol.uppercase()}:${request.timeframe}"
    }
}
