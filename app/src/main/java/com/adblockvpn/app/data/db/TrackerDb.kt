package com.adblockvpn.app.data.db

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** What a blocked or allowed request counts as in statistics. */
enum class RequestClass { AD, TRACKER, THREAT, OTHER }

data class TrackerInfo(val tracker: String, val category: String, val companyId: String, val companyName: String, val website: String)

/**
 * AdGuard companiesdb (CC BY-SA 4.0, https://github.com/AdguardTeam/companiesdb), downloaded at runtime and
 * cached in filesDir. Maps a domain (or any parent domain) to its tracker, category and company.
 */
class TrackerDb(context: Context) {
    private val dir = File(context.filesDir, "trackerdb").apply { mkdirs() }
    private val trackersFile = File(dir, "trackers.json")
    private val companiesFile = File(dir, "companies.json")

    @Volatile private var domains: Map<String, String> = emptyMap()
    @Volatile private var trackers: Map<String, Triple<String, String, String>> = emptyMap()
    @Volatile private var companies: Map<String, Pair<String, String>> = emptyMap()

    val loaded get() = domains.isNotEmpty()

    /** Loads the cached copy; call from a background thread. */
    fun load() = runCatching {
        if (!trackersFile.exists() || !companiesFile.exists()) return@runCatching
        val t = JSONObject(trackersFile.readText())
        val categories = t.getJSONObject("categories").let { c -> c.keys().asSequence().associateWith { c.getString(it) } }
        val tr = t.getJSONObject("trackers")
        trackers = tr.keys().asSequence().associateWith { id ->
            tr.getJSONObject(id).let { Triple(it.optString("name", id), categories[it.optInt("categoryId", 11).toString()] ?: "unknown", it.optString("companyId")) }
        }
        val td = t.getJSONObject("trackerDomains")
        domains = td.keys().asSequence().associateWith { td.getString(it) }
        val co = JSONObject(companiesFile.readText()).getJSONObject("companies")
        companies = co.keys().asSequence().associateWith { id -> co.getJSONObject(id).let { it.optString("name", id) to it.optString("websiteUrl") } }
        Log.i(TAG, "companiesdb: ${domains.size} domains, ${trackers.size} trackers, ${companies.size} companies")
    }.onFailure { Log.w(TAG, "companiesdb load failed", it) }

    /** Downloads both files if missing or older than [maxAgeMs]. Returns true if updated. */
    fun refresh(maxAgeMs: Long = WEEK_MS): Boolean {
        val stale = !trackersFile.exists() || System.currentTimeMillis() - trackersFile.lastModified() > maxAgeMs
        if (!stale) return false
        val ok = download(TRACKERS_URL, trackersFile) && download(COMPANIES_URL, companiesFile)
        if (ok) load()
        return ok
    }

    fun lookup(host: String): TrackerInfo? {
        var name = host.trim().trimEnd('.').lowercase()
        while (true) {
            domains[name]?.let { id ->
                val (tracker, category, companyId) = trackers[id] ?: return null
                val (companyName, website) = companies[companyId] ?: (tracker to "")
                return TrackerInfo(tracker, category, companyId.ifEmpty { id }, companyName, website)
            }
            val dot = name.indexOf('.')
            if (dot < 0 || dot == name.length - 1) return null
            name = name.substring(dot + 1)
        }
    }

    fun classify(host: String): RequestClass = when (lookup(host)?.category) {
        "advertising", "pornvertising" -> RequestClass.AD
        "site_analytics", "mobile_analytics", "social_media", "telemetry", "customer_interaction", "audio_video_player", "comments", "email", "misc" -> RequestClass.TRACKER
        else -> RequestClass.OTHER
    }

    private fun download(url: String, target: File): Boolean = runCatching {
        val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000 }
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            val tmp = File(dir, target.name + ".tmp")
            c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            JSONObject(tmp.readText())
            check(tmp.renameTo(target) || (target.delete() && tmp.renameTo(target)))
        } finally {
            c.disconnect()
        }
        true
    }.getOrElse { Log.w(TAG, "download $url failed: ${it.message}"); false }

    private companion object {
        const val TAG = "TrackerDb"
        const val WEEK_MS = 7 * 24 * 3600_000L
        const val TRACKERS_URL = "https://raw.githubusercontent.com/AdguardTeam/companiesdb/main/dist/trackers.json"
        const val COMPANIES_URL = "https://raw.githubusercontent.com/AdguardTeam/companiesdb/main/dist/companies.json"
    }
}
