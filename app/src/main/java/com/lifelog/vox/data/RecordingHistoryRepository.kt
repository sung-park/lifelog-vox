package com.lifelog.vox.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Aggregates recorded speech into a weekday × hour grid so the main screen can
 * show how much of the week has been captured — and where "now" sits in it.
 *
 * The store is one small JSON file shaped like
 * ```
 * { "2026-12-05": { "7": 123456, "9": 654321 } }
 * ```
 * i.e. local date → hour of day → recorded milliseconds. Dates older than
 * [RETAINED_DAYS] are pruned on every write so the file stays small.
 *
 * This aggregate is deliberately kept separate from the per-segment JSONL
 * written by [com.lifelog.vox.audio.MetadataLogger]. That file is the source
 * for STT; answering "how much was recorded in this hour" from it would mean
 * rescanning every file on every change, whereas this map is updated in place
 * as each segment lands.
 */
class RecordingHistoryRepository(private val context: Context) {

    companion object {
        private const val TAG = "RecordingHistory"
        private const val HISTORY_FILE = "recording_history.json"

        /** How much history to keep before pruning older dates. */
        private const val RETAINED_DAYS = 56L

        /**
         * How long to wait before writing accumulated changes to disk. Keeps
         * the capture loop off the storage path during long sessions, where a
         * segment ends every few seconds.
         */
        private const val PERSIST_DEBOUNCE_MS = 2_000L
    }

    /** One cell of the grid: a weekday row and an hour-of-day column. */
    data class Cell(val dayOfWeek: DayOfWeek, val hour: Int)

    private val mutex = Mutex()

    /** Owns the debounced disk writes; lives as long as the repository. */
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var persistJob: Job? = null

    /** Local date → (hour → recorded ms). Insertion ordered, oldest first. */
    private val byDate = LinkedHashMap<LocalDate, MutableMap<Int, Long>>()

    private var loaded = false

    private val _cells = MutableStateFlow<Map<Cell, Long>>(emptyMap())

    /** Recorded milliseconds per grid cell, summed across all retained dates. */
    val cells: StateFlow<Map<Cell, Long>> = _cells.asStateFlow()

    private val storeFile: File get() = File(context.filesDir, HISTORY_FILE)

    /** (Re)load the store from disk and publish the aggregate. */
    suspend fun reload() = withContext(Dispatchers.IO) {
        mutex.withLock {
            byDate.clear()
            readStoreLocked()
            loaded = true
            publishLocked()
        }
    }

    /**
     * Credit the speech recorded between [start] and [end] to the grid, splitting
     * a segment that crosses an hour boundary across both hours.
     *
     * The in-memory map is updated here so the UI sees the change immediately;
     * the disk write is deferred (see [schedulePersist]) so a long session does
     * not block the capture loop on storage.
     */
    suspend fun addSegment(start: Instant, end: Instant) = withContext(Dispatchers.IO) {
        if (end <= start) return@withContext
        mutex.withLock {
            ensureLoadedLocked()
            pruneLocked()
            creditLocked(start, end)
            publishLocked()
        }
        schedulePersist()
    }

    /**
     * Write pending changes to disk now instead of waiting out the debounce.
     * Called when capture stops, so a kill cannot lose the last segments.
     */
    suspend fun flush() {
        persistJob?.cancel()
        persistJob = null
        mutex.withLock { writeStoreLocked() }
    }

    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = persistScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            mutex.withLock { writeStoreLocked() }
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        readStoreLocked()
        loaded = true
    }

    private fun creditLocked(start: Instant, end: Instant) {
        val zone = ZoneId.systemDefault()
        var cursor = LocalDateTime.ofInstant(start, zone)
        val limit = LocalDateTime.ofInstant(end, zone)

        while (cursor.isBefore(limit)) {
            val hourEnd = cursor.truncatedTo(ChronoUnit.HOURS).plusHours(1)
            val sliceEnd = if (hourEnd.isBefore(limit)) hourEnd else limit
            val hours = byDate.getOrPut(cursor.toLocalDate()) { mutableMapOf() }
            val elapsed = Duration.between(cursor, sliceEnd).toMillis()
            hours[cursor.hour] = (hours[cursor.hour] ?: 0L) + elapsed
            cursor = sliceEnd
        }
    }

    private fun pruneLocked() {
        val cutoff = LocalDate.now().minusDays(RETAINED_DAYS)
        byDate.keys.removeAll { it.isBefore(cutoff) }
    }

    private fun publishLocked() {
        val aggregate = HashMap<Cell, Long>()
        for ((date, hours) in byDate) {
            for ((hour, ms) in hours) {
                if (ms <= 0L) continue
                aggregate.merge(Cell(date.dayOfWeek, hour), ms, Long::plus)
            }
        }
        _cells.value = aggregate
    }

    private fun readStoreLocked() {
        val file = storeFile
        if (!file.exists()) return
        try {
            val root = JSONObject(file.readText())
            val dateKeys = root.keys()
            while (dateKeys.hasNext()) {
                val dateKey = dateKeys.next()
                val date = runCatching { LocalDate.parse(dateKey) }.getOrNull() ?: continue
                val hoursJson = root.optJSONObject(dateKey) ?: continue
                val hours = mutableMapOf<Int, Long>()
                val hourKeys = hoursJson.keys()
                while (hourKeys.hasNext()) {
                    val hourKey = hourKeys.next()
                    val hour = hourKey.toIntOrNull() ?: continue
                    val ms = hoursJson.optLong(hourKey)
                    if (ms > 0L) hours[hour] = ms
                }
                if (hours.isNotEmpty()) byDate[date] = hours
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read history store; starting empty", e)
        }
    }

    private fun writeStoreLocked() {
        try {
            val root = JSONObject()
            for ((date, hours) in byDate) {
                val hoursJson = JSONObject()
                for ((hour, ms) in hours) {
                    if (ms > 0L) hoursJson.put(hour.toString(), ms)
                }
                root.put(date.toString(), hoursJson)
            }
            storeFile.writeText(root.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Could not write history store", e)
        }
    }
}