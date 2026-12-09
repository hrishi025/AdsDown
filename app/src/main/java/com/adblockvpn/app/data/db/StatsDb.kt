package com.adblockvpn.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.adblockvpn.app.core.LogEvent
import com.adblockvpn.app.data.AppTotals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NetFilter { ALL, WIFI, MOBILE }

enum class Period(val label: String, val hours: Long, val bucketHours: Long) {
    TODAY("Today", -1, 1),
    DAY("24 h", 24, 1),
    WEEK("7 days", 7 * 24, 24),
    MONTH("30 days", 30 * 24, 24),
    ALL("All time", Long.MAX_VALUE / 4, 24),
}

data class Totals(
    val requests: Long = 0, val blocked: Long = 0, val ads: Long = 0, val trackers: Long = 0, val threats: Long = 0,
    val bytesUp: Long = 0, val bytesDown: Long = 0, val dns: Long = 0, val dnsBlocked: Long = 0,
) {
    /** Estimate of traffic avoided: blocked requests × an average ad/tracker response size. */
    val savedEstimate get() = blocked * AVG_BLOCKED_BYTES

    companion object { const val AVG_BLOCKED_BYTES = 12_000L }
}

data class SeriesPoint(val start: Long, val allowed: Long, val ads: Long, val trackers: Long, val threats: Long, val otherBlocked: Long)

data class Ranked(val key: String, val requests: Long, val blocked: Long, val trackers: Long)

data class StoredEvent(val ts: Long, val uid: Int, val host: String, val kind: String, val blocked: Boolean, val list: String, val cls: RequestClass)

/**
 * On-device statistics in SQLite (no extra dependency):
 * - `hourly`: (hour, net, uid) → counters, kept 30 days, then rolled into `daily` (kept forever)
 * - `domains`: (day, host, uid) → requests / blocked, kept 30 days
 * - `events`: raw log, kept 7 days / 100k rows
 */
class StatsDb(context: Context, private val trackers: TrackerDb, private val listClass: (String) -> RequestClass?) :
    SQLiteOpenHelper(context, "stats.db", null, 1) {

    private val _version = MutableStateFlow(0)
    /** Ticks after every write batch so screens can re-query. */
    val version: StateFlow<Int> = _version.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE hourly(hour INTEGER, net INTEGER, uid INTEGER, requests INTEGER DEFAULT 0, blocked INTEGER DEFAULT 0, ads INTEGER DEFAULT 0, trackers INTEGER DEFAULT 0, threats INTEGER DEFAULT 0, dns INTEGER DEFAULT 0, dns_blocked INTEGER DEFAULT 0, up INTEGER DEFAULT 0, down INTEGER DEFAULT 0, PRIMARY KEY(hour, net, uid))")
        db.execSQL("CREATE TABLE daily(day INTEGER, net INTEGER, uid INTEGER, requests INTEGER DEFAULT 0, blocked INTEGER DEFAULT 0, ads INTEGER DEFAULT 0, trackers INTEGER DEFAULT 0, threats INTEGER DEFAULT 0, dns INTEGER DEFAULT 0, dns_blocked INTEGER DEFAULT 0, up INTEGER DEFAULT 0, down INTEGER DEFAULT 0, PRIMARY KEY(day, net, uid))")
        db.execSQL("CREATE TABLE domains(day INTEGER, host TEXT, uid INTEGER, requests INTEGER DEFAULT 0, blocked INTEGER DEFAULT 0, PRIMARY KEY(day, host, uid))")
        db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, uid INTEGER, host TEXT, kind TEXT, blocked INTEGER, list TEXT, cls INTEGER)")
        db.execSQL("CREATE INDEX events_ts ON events(ts)")
        db.execSQL("CREATE INDEX events_uid ON events(uid, ts)")
        db.execSQL("CREATE INDEX domains_uid ON domains(uid, day)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun classify(e: LogEvent): RequestClass {
        listClass(e.list)?.takeIf { it == RequestClass.THREAT }?.let { return it }
        val byDb = trackers.classify(e.host)
        if (byDb != RequestClass.OTHER) return byDb
        return if (e.blocked) listClass(e.list) ?: RequestClass.AD else RequestClass.OTHER
    }

    /** Records one poll's worth of new events and per-app byte deltas. */
    @Synchronized
    fun record(events: List<LogEvent>, bytes: Map<Int, AppTotals>, onMobile: Boolean) {
        if (events.isEmpty() && bytes.isEmpty()) return
        val net = if (onMobile) NetFilter.MOBILE.ordinal else NetFilter.WIFI.ordinal
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (e in events) {
                val cls = classify(e)
                val hour = e.time / HOUR_MS
                val dns = e.kind == "dns"
                val b = if (e.blocked) 1 else 0
                ensureRow(db, "hourly", "hour", hour, net, e.uid)
                db.execSQL(
                    "UPDATE hourly SET requests=requests+1, blocked=blocked+?, ads=ads+?, trackers=trackers+?, threats=threats+?, dns=dns+?, dns_blocked=dns_blocked+? WHERE hour=? AND net=? AND uid=?",
                    arrayOf<Any>(b, if (e.blocked && cls == RequestClass.AD) 1 else 0, if (e.blocked && cls == RequestClass.TRACKER) 1 else 0,
                        if (e.blocked && cls == RequestClass.THREAT) 1 else 0, if (dns) 1 else 0, if (dns) b else 0, hour, net, e.uid),
                )
                val day = dayOf(e.time)
                db.execSQL("INSERT OR IGNORE INTO domains(day, host, uid) VALUES(?,?,?)", arrayOf<Any>(day, e.host, e.uid))
                db.execSQL("UPDATE domains SET requests=requests+1, blocked=blocked+? WHERE day=? AND host=? AND uid=?", arrayOf<Any>(b, day, e.host, e.uid))
                db.execSQL("INSERT INTO events(ts, uid, host, kind, blocked, list, cls) VALUES(?,?,?,?,?,?,?)", arrayOf<Any>(e.time, e.uid, e.host, e.kind, b, e.list, cls.ordinal))
            }
            val hour = System.currentTimeMillis() / HOUR_MS
            for ((uid, t) in bytes) {
                if (t.bytesUp == 0L && t.bytesDown == 0L) continue
                ensureRow(db, "hourly", "hour", hour, net, uid)
                db.execSQL("UPDATE hourly SET up=up+?, down=down+? WHERE hour=? AND net=? AND uid=?", arrayOf<Any>(t.bytesUp, t.bytesDown, hour, net, uid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _version.value++
    }

    /** Rolls hourly rows older than 30 days into daily rows and trims old domains/events. Call about hourly. */
    @Synchronized
    fun maintain() {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val cutoffHour = now / HOUR_MS - 30 * 24
        db.beginTransaction()
        try {
            db.execSQL(
                """INSERT OR REPLACE INTO daily(day, net, uid, requests, blocked, ads, trackers, threats, dns, dns_blocked, up, down)
                   SELECT d, net, uid, SUM(r), SUM(b), SUM(a), SUM(t), SUM(th), SUM(dn), SUM(db), SUM(u), SUM(dw) FROM (
                     SELECT (hour * 3600000 / 86400000) AS d, net, uid, requests r, blocked b, ads a, trackers t, threats th, dns dn, dns_blocked db, up u, down dw FROM hourly WHERE hour < ?
                     UNION ALL SELECT day, net, uid, requests, blocked, ads, trackers, threats, dns, dns_blocked, up, down FROM daily
                       WHERE day IN (SELECT DISTINCT hour * 3600000 / 86400000 FROM hourly WHERE hour < ?)
                   ) GROUP BY d, net, uid""",
                arrayOf(cutoffHour, cutoffHour),
            )
            db.execSQL("DELETE FROM hourly WHERE hour < ?", arrayOf(cutoffHour))
            db.execSQL("DELETE FROM domains WHERE day < ?", arrayOf(dayOf(now) - 30))
            db.execSQL("DELETE FROM events WHERE ts < ?", arrayOf(now - 7 * DAY_MS))
            db.execSQL("DELETE FROM events WHERE id <= (SELECT MAX(id) FROM events) - ?", arrayOf(MAX_EVENTS))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun clear() {
        writableDatabase.apply { listOf("hourly", "daily", "domains", "events").forEach { delete(it, null, null) } }
        _version.value++
    }

    // ---- queries (call off the main thread) ----

    private fun sinceHour(period: Period): Long = if (period == Period.TODAY) startOfToday() / HOUR_MS
        else (System.currentTimeMillis() / HOUR_MS - period.hours + 1).coerceAtLeast(0)

    private fun netClause(net: NetFilter) = if (net == NetFilter.ALL) "" else " AND net=${net.ordinal}"

    private fun uidClause(uid: Int?) = if (uid == null) "" else " AND uid=$uid"

    /** Hourly rows plus, for periods reaching past 30 days, the rolled-up daily rows. */
    private fun unionSql(period: Period, net: NetFilter, uid: Int?, cols: String): Pair<String, Array<String>> {
        val h = sinceHour(period)
        val sql = "SELECT $cols FROM hourly WHERE hour >= ?${netClause(net)}${uidClause(uid)} UNION ALL " +
            "SELECT $cols FROM daily WHERE day * 24 >= ?${netClause(net)}${uidClause(uid)}"
        return sql to arrayOf(h.toString(), h.toString())
    }

    fun totals(period: Period, net: NetFilter, uid: Int? = null): Totals {
        val (inner, args) = unionSql(period, net, uid, "requests, blocked, ads, trackers, threats, up, down, dns, dns_blocked")
        readableDatabase.rawQuery("SELECT SUM(requests), SUM(blocked), SUM(ads), SUM(trackers), SUM(threats), SUM(up), SUM(down), SUM(dns), SUM(dns_blocked) FROM ($inner)", args).use { c ->
            if (!c.moveToFirst()) return Totals()
            return Totals(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getLong(4), c.getLong(5), c.getLong(6), c.getLong(7), c.getLong(8))
        }
    }

    fun series(period: Period, net: NetFilter, uid: Int? = null): List<SeriesPoint> {
        val bucket = period.bucketHours
        val (inner, args) = unionSql(period, net, uid, "hour AS h, requests, blocked, ads, trackers, threats")
            .let { (s, a) -> s.replace("FROM daily", "FROM (SELECT day * 24 AS hour, * FROM daily)") to a }
        val rows = HashMap<Long, LongArray>()
        readableDatabase.rawQuery("SELECT h / $bucket AS b, SUM(requests), SUM(blocked), SUM(ads), SUM(trackers), SUM(threats) FROM ($inner) GROUP BY b", args).use { c ->
            while (c.moveToNext()) rows[c.getLong(0)] = longArrayOf(c.getLong(1), c.getLong(2), c.getLong(3), c.getLong(4), c.getLong(5))
        }
        val nowB = System.currentTimeMillis() / HOUR_MS / bucket
        val count = when (period) {
            Period.TODAY -> (System.currentTimeMillis() - startOfToday()) / HOUR_MS + 1
            Period.ALL -> (rows.keys.minOrNull()?.let { nowB - it + 1 } ?: 1).coerceAtMost(365)
            else -> period.hours / bucket
        }
        return (nowB - count + 1..nowB).map { b ->
            val r = rows[b] ?: LongArray(5)
            SeriesPoint(b * bucket * HOUR_MS, r[0] - r[1], r[2], r[3], r[4], (r[1] - r[2] - r[3] - r[4]).coerceAtLeast(0))
        }
    }

    enum class Sort { ACTIVE, BLOCKED, TRACKED }

    fun topApps(period: Period, net: NetFilter, sort: Sort, limit: Int = 100): List<Ranked> {
        val (inner, args) = unionSql(period, net, null, "uid, requests, blocked, trackers, up, down")
        val order = when (sort) { Sort.ACTIVE -> "r"; Sort.BLOCKED -> "b"; Sort.TRACKED -> "t" }
        return readableDatabase.rawQuery("SELECT uid, SUM(requests) r, SUM(blocked) b, SUM(trackers) t FROM ($inner) GROUP BY uid ORDER BY $order DESC LIMIT $limit", args).use { c ->
            buildList { while (c.moveToNext()) add(Ranked(c.getInt(0).toString(), c.getLong(1), c.getLong(2), c.getLong(3))) }
        }
    }

    fun topDomains(period: Period, sort: Sort, uid: Int? = null, limit: Int = 100): List<Ranked> {
        val since = if (period == Period.TODAY) dayOf(System.currentTimeMillis()) else dayOf(System.currentTimeMillis()) - (period.hours / 24).coerceAtMost(30)
        val order = if (sort == Sort.ACTIVE) "r" else "b"
        return readableDatabase.rawQuery("SELECT host, SUM(requests) r, SUM(blocked) b FROM domains WHERE day >= ?${uidClause(uid)} GROUP BY host ORDER BY $order DESC LIMIT $limit", arrayOf(since.toString())).use { c ->
            buildList { while (c.moveToNext()) add(Ranked(c.getString(0), c.getLong(1), c.getLong(2), 0)) }
        }
    }

    /** Companies aggregated from domain rows via companiesdb; key is the company id. */
    fun topCompanies(period: Period, sort: Sort, uid: Int? = null, limit: Int = 100): List<Pair<TrackerInfo, Ranked>> {
        val acc = HashMap<String, Pair<TrackerInfo, LongArray>>()
        topDomains(period, Sort.ACTIVE, uid, 5000).forEach { d ->
            val info = trackers.lookup(d.key) ?: return@forEach
            val e = acc.getOrPut(info.companyId) { info to LongArray(2) }
            e.second[0] += d.requests; e.second[1] += d.blocked
        }
        return acc.values.map { (info, v) -> info to Ranked(info.companyId, v[0], v[1], v[0]) }
            .sortedByDescending { if (sort == Sort.BLOCKED) it.second.blocked else it.second.requests }.take(limit)
    }

    fun companyDomains(companyId: String, period: Period): List<Ranked> =
        topDomains(period, Sort.ACTIVE, null, 5000).filter { trackers.lookup(it.key)?.companyId == companyId }

    fun companyApps(companyId: String, period: Period): List<Ranked> {
        val hosts = companyDomains(companyId, period).map { it.key }.toSet()
        if (hosts.isEmpty()) return emptyList()
        val since = dayOf(System.currentTimeMillis()) - (if (period == Period.TODAY) 0 else (period.hours / 24).coerceAtMost(30))
        val acc = HashMap<Int, LongArray>()
        readableDatabase.rawQuery("SELECT uid, host, requests, blocked FROM domains WHERE day >= ?", arrayOf(since.toString())).use { c ->
            while (c.moveToNext()) if (c.getString(1) in hosts) acc.getOrPut(c.getInt(0)) { LongArray(2) }.let { it[0] += c.getLong(2); it[1] += c.getLong(3) }
        }
        return acc.map { (uid, v) -> Ranked(uid.toString(), v[0], v[1], 0) }.sortedByDescending { it.requests }
    }

    /** Blocked requests since [sinceMs] grouped by host (or by app when [byApp]), optionally of one class. Uses the 7-day event log. */
    fun blockedBy(cls: RequestClass?, sinceMs: Long, byApp: Boolean = false, limit: Int = 8): List<Ranked> {
        val key = if (byApp) "uid" else "host"
        val args = buildList { add(sinceMs.toString()); if (cls != null) add(cls.ordinal.toString()) }.toTypedArray()
        val clsClause = if (cls != null) " AND cls=?" else ""
        return readableDatabase.rawQuery(
            "SELECT $key, COUNT(*) n FROM events WHERE blocked=1 AND ts>=?$clsClause GROUP BY $key ORDER BY n DESC LIMIT $limit", args,
        ).use { c -> buildList { while (c.moveToNext()) add(Ranked(c.getString(0), c.getLong(1), c.getLong(1), 0)) } }
    }

    fun recentEvents(uid: Int? = null, host: String? = null, limit: Int = 50): List<StoredEvent> {
        val where = buildList { if (uid != null) add("uid=$uid"); if (host != null) add("host=?") }.joinToString(" AND ").ifEmpty { "1" }
        return readableDatabase.rawQuery("SELECT ts, uid, host, kind, blocked, list, cls FROM events WHERE $where ORDER BY id DESC LIMIT $limit", host?.let { arrayOf(it) } ?: emptyArray()).use { c ->
            buildList { while (c.moveToNext()) add(StoredEvent(c.getLong(0), c.getInt(1), c.getString(2), c.getString(3), c.getInt(4) == 1, c.getString(5) ?: "", RequestClass.entries[c.getInt(6)])) }
        }
    }

    private fun ensureRow(db: SQLiteDatabase, table: String, timeCol: String, time: Long, net: Int, uid: Int) =
        db.execSQL("INSERT OR IGNORE INTO $table($timeCol, net, uid) VALUES(?,?,?)", arrayOf<Any>(time, net, uid))

    companion object {
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 24 * HOUR_MS
        private const val MAX_EVENTS = 100_000

        fun dayOf(ms: Long): Long = ms / DAY_MS

        fun startOfToday(): Long = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
