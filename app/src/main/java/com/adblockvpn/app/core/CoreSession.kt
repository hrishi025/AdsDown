package com.adblockvpn.app.core

import com.adblockvpn.app.data.AppTotals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

data class LogEvent(
    val seq: Long,
    val time: Long,
    val host: String,
    val kind: String,
    val qtype: Int,
    val blocked: Boolean,
    val uid: Int,
    val list: String,
    val via: String,
)

/** Counters since protection was turned on. */
data class Snapshot(
    val dnsQueries: Long = 0,
    val dnsBlocked: Long = 0,
    val connections: Long = 0,
    val connectionsBlocked: Long = 0,
    val firewallBlocked: Long = 0,
    val quicDropped: Long = 0,
    val bytesUp: Long = 0,
    val bytesDown: Long = 0,
    val rules: Int = 0,
    val topHosts: List<Pair<String, Long>> = emptyList(),
    val apps: Map<Int, AppTotals> = emptyMap(),
    val events: List<LogEvent> = emptyList(),
) {
    val blocked get() = dnsBlocked + connectionsBlocked + firewallBlocked
    val requests get() = dnsQueries + connections + firewallBlocked
}

/**
 * Owns the native engine handle. All native calls go through one lock so a handle is never used
 * after [stop] frees it.
 */
object CoreSession {
    private const val MAX_EVENTS = 2000
    private val lock = Any()
    private var handle = 0L
    private var lastSeq = 0L
    private val events = ArrayDeque<LogEvent>()

    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    /** Called after each poll with the increase since the previous poll (requests, blocked, per-app). */
    var onDelta: (Long, Long, Map<Int, AppTotals>) -> Unit = { _, _, _ -> }

    /** Called after each poll with the events that are new since the previous poll, oldest first. */
    var onEvents: (List<LogEvent>) -> Unit = {}

    val isRunning: Boolean get() = synchronized(lock) { handle != 0L }

    fun start(tunFd: Int, configJson: String): Boolean = synchronized(lock) {
        handle = NativeCore.start(tunFd, configJson)
        lastSeq = 0
        events.clear()
        _snapshot.value = Snapshot()
        handle != 0L
    }

    /** Returns the core's `{"rules":N,"lists":{…}}` report, or null. */
    fun loadFilters(lists: List<Pair<String, File>>): String? = synchronized(lock) {
        if (handle == 0L) return null
        NativeCore.loadFilters(handle, lists.map { it.first }.toTypedArray(), lists.map { it.second.absolutePath }.toTypedArray())
    }

    /** Returns the core's `{"network":N}` report, or null. */
    fun loadNetwork(lists: List<Pair<String, File>>): String? = synchronized(lock) {
        if (handle == 0L) return null
        NativeCore.loadNetwork(handle, lists.map { it.first }.toTypedArray(), lists.map { it.second.absolutePath }.toTypedArray())
    }

    fun setAppRules(blockWifi: Collection<Int>, blockMobile: Collection<Int>, unfiltered: Collection<Int>, allowQuic: Collection<Int>, onMobile: Boolean): Unit =
        synchronized(lock) {
            if (handle != 0L) NativeCore.setAppRules(handle, blockWifi.toIntArray(), blockMobile.toIntArray(), unfiltered.toIntArray(), allowQuic.toIntArray(), onMobile)
        }

    fun startProxy(caKeyB64: String, caCertPem: String, safeBrowsing: Boolean): Boolean = synchronized(lock) {
        if (handle == 0L) false
        else NativeCore.startProxy(handle, caKeyB64, caCertPem, safeBrowsing) == 1
    }

    /** Fetches new counters and events. Call off the main thread: it waits while filters load. */
    fun poll(): Unit = synchronized(lock) {
        val json = (if (handle == 0L) null else NativeCore.stats(handle, lastSeq)) ?: return
        val o = JSONObject(json)
        val newEvents = o.getJSONArray("events")
        val fresh = ArrayList<LogEvent>(newEvents.length())
        for (i in 0 until newEvents.length()) {
            val e = newEvents.getJSONObject(i)
            val event = LogEvent(
                seq = e.getLong("seq"), time = e.getLong("time"), host = e.getString("host"), kind = e.getString("kind"),
                qtype = e.getInt("qtype"), blocked = e.getBoolean("blocked"), uid = e.getInt("uid"),
                list = e.getString("list"), via = e.getString("via"),
            )
            events.addFirst(event)
            fresh += event
        }
        while (events.size > MAX_EVENTS) events.removeLast()
        lastSeq = o.getLong("seq")
        val hosts = o.getJSONArray("topHosts")
        val apps = o.getJSONArray("apps")
        val previous = _snapshot.value
        val next = Snapshot(
            dnsQueries = o.getLong("dnsQueries"),
            dnsBlocked = o.getLong("dnsBlocked"),
            connections = o.getLong("connections"),
            connectionsBlocked = o.getLong("connectionsBlocked"),
            firewallBlocked = o.getLong("firewallBlocked"),
            quicDropped = o.getLong("quicDropped"),
            bytesUp = o.getLong("bytesUp"),
            bytesDown = o.getLong("bytesDown"),
            rules = o.getInt("rules"),
            topHosts = (0 until hosts.length()).map { hosts.getJSONArray(it).let { a -> a.getString(0) to a.getLong(1) } },
            apps = (0 until apps.length()).associate {
                apps.getJSONArray(it).let { a -> a.getInt(0) to AppTotals(a.getLong(1), a.getLong(2), a.getLong(3), a.getLong(4)) }
            },
            events = events.toList(),
        )
        _snapshot.value = next
        val appDeltas = next.apps.mapNotNull { (uid, now) ->
            val before = previous.apps[uid] ?: AppTotals()
            AppTotals(now.requests - before.requests, now.blocked - before.blocked, now.bytesUp - before.bytesUp, now.bytesDown - before.bytesDown)
                .takeIf { it.requests > 0 || it.blocked > 0 || it.bytes > 0 }
                ?.let { uid to it }
        }.toMap()
        onDelta(next.requests - previous.requests, next.blocked - previous.blocked, appDeltas)
        if (fresh.isNotEmpty()) onEvents(fresh)
    }

    fun stop(): Unit = synchronized(lock) {
        poll()
        if (handle != 0L) NativeCore.stop(handle)
        handle = 0L
    }
}
