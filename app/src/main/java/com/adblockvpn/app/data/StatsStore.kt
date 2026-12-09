package com.adblockvpn.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HourBucket(val hour: Long, val requests: Long, val blocked: Long)

data class AppTotals(val requests: Long = 0, val blocked: Long = 0, val bytesUp: Long = 0, val bytesDown: Long = 0) {
    operator fun plus(o: AppTotals) = AppTotals(requests + o.requests, blocked + o.blocked, bytesUp + o.bytesUp, bytesDown + o.bytesDown)
    val bytes get() = bytesUp + bytesDown
}

data class History(
    val hours: List<HourBucket> = emptyList(),
    val apps: Map<Int, AppTotals> = emptyMap(),
    val lifetimeRequests: Long = 0,
    val lifetimeBlocked: Long = 0,
) {
    private fun since(fromHour: Long) = hours.filter { it.hour >= fromHour }
    fun today(nowMs: Long = System.currentTimeMillis()): Pair<Long, Long> {
        val midnight = java.util.Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis / HOUR_MS
        return since(midnight).let { b -> b.sumOf { it.requests } to b.sumOf { it.blocked } }
    }

    /** The last [count] hours, oldest first, with empty hours filled in. */
    fun lastHours(count: Int, nowMs: Long = System.currentTimeMillis()): List<HourBucket> {
        val current = nowMs / HOUR_MS
        val byHour = hours.associateBy { it.hour }
        return (current - count + 1..current).map { byHour[it] ?: HourBucket(it, 0, 0) }
    }

    companion object {
        const val HOUR_MS = 3_600_000L
    }
}

/** Persistent statistics: hourly totals for 30 days and lifetime per-app counters. */
class StatsStore(context: Context) {
    private val file = File(context.filesDir, "history.json")
    private val _history = MutableStateFlow(load())
    val history: StateFlow<History> = _history.asStateFlow()
    private var dirty = false

    /** Adds increments measured since the previous call. */
    @Synchronized
    fun add(requests: Long, blocked: Long, apps: Map<Int, AppTotals>) {
        if (requests == 0L && blocked == 0L && apps.isEmpty()) return
        val h = _history.value
        val hour = System.currentTimeMillis() / History.HOUR_MS
        val oldest = hour - RETAIN_HOURS
        val hours = h.hours.filter { it.hour > oldest }.toMutableList()
        val idx = hours.indexOfFirst { it.hour == hour }
        if (idx >= 0) hours[idx] = hours[idx].let { it.copy(requests = it.requests + requests, blocked = it.blocked + blocked) }
        else hours += HourBucket(hour, requests, blocked)
        val merged = h.apps.toMutableMap()
        apps.forEach { (uid, delta) -> merged[uid] = (merged[uid] ?: AppTotals()) + delta }
        _history.value = History(hours, merged, h.lifetimeRequests + requests, h.lifetimeBlocked + blocked)
        dirty = true
    }

    @Synchronized
    fun flush() {
        if (!dirty) return
        val h = _history.value
        val json = JSONObject()
            .put("hours", JSONArray(h.hours.map { JSONArray(listOf(it.hour, it.requests, it.blocked)) }))
            .put("apps", JSONArray(h.apps.map { (uid, t) -> JSONArray(listOf(uid, t.requests, t.blocked, t.bytesUp, t.bytesDown)) }))
            .put("lifetimeRequests", h.lifetimeRequests)
            .put("lifetimeBlocked", h.lifetimeBlocked)
        val tmp = File(file.parentFile, "history.tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(file)
        dirty = false
    }

    @Synchronized
    fun reset() {
        _history.value = History()
        file.delete()
        dirty = false
    }

    private fun load(): History = runCatching {
        val o = JSONObject(file.readText())
        val hours = o.getJSONArray("hours").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { b -> HourBucket(b.getLong(0), b.getLong(1), b.getLong(2)) } } }
        val apps = o.getJSONArray("apps").let { a ->
            (0 until a.length()).associate { a.getJSONArray(it).let { b -> b.getInt(0) to AppTotals(b.getLong(1), b.getLong(2), b.getLong(3), b.getLong(4)) } }
        }
        History(hours, apps, o.optLong("lifetimeRequests"), o.optLong("lifetimeBlocked"))
    }.getOrDefault(History())

    private companion object {
        const val RETAIN_HOURS = 30 * 24
    }
}
