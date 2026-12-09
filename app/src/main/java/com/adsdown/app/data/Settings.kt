package com.adsdown.app.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

private const val BACKUP_APP_ID = "AdsDown"
private const val BACKUP_FORMAT_VERSION = 1

enum class BlockingMode(val wire: String, val label: String, val description: String) {
    DEFAULT("default", "Unspecified IP", "Answer 0.0.0.0 / :: so apps fail instantly (recommended)"),
    REFUSED("refused", "REFUSED", "Server refuses the query"),
    NXDOMAIN("nxdomain", "NXDOMAIN", "Domain does not exist"),
    CUSTOM("custom", "Custom IP", "Answer with your own address"),
}

enum class ThemeMode { SYSTEM, DARK, LIGHT }

/** Per-app decisions, keyed by package name. */
enum class AppRule { EXCLUDED, UNFILTERED, BLOCK_WIFI, BLOCK_MOBILE, ALLOW_QUIC }

/** User preferences, backed by SharedPreferences. [changes] ticks on every write so the UI can refresh. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private fun edit(block: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs.edit(action = block)
        _changes.value++
    }

    /** All preferences as JSON for backup. The HTTPS CA lives in a separate store and is never included. */
    fun exportJson(): String {
        val values = JSONObject()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith("https_ca") || key == "vpn_disclosure_accepted") return@forEach
            values.put(key, when (value) {
                is Set<*> -> JSONObject().put("set", JSONArray(value.toList()))
                else -> value
            })
        }
        return JSONObject()
            .put("app", BACKUP_APP_ID)
            .put("version", BACKUP_FORMAT_VERSION)
            .put("settings", values)
            .toString(2)
    }

    /** Restores a backup written by [exportJson]; returns the number of values applied. */
    fun importJson(json: String): Int {
        val root = JSONObject(json)
        require(root.optInt("version", -1) == BACKUP_FORMAT_VERSION) { "Unsupported AdsDown backup version" }
        require(root.optString("app").isNotBlank()) { "Invalid AdsDown backup" }
        val values = root.optJSONObject("settings") ?: error("Invalid AdsDown backup")
        var applied = 0
        edit {
            values.keys().forEach { key ->
                if (key.startsWith("https_ca") || key == "https_filtering_enabled" || key == "vpn_disclosure_accepted") return@forEach
                when (val v = values.get(key)) {
                    is Boolean -> putBoolean(key, v)
                    is Int -> putInt(key, v)
                    is String -> putString(key, v)
                    is JSONObject -> v.optJSONArray("set")?.let { a -> putStringSet(key, (0 until a.length()).map(a::getString).toSet()) }
                    else -> return@forEach
                }
                applied++
            }
        }
        return applied
    }

    var dnsServerId: String
        get() = prefs.getString("dns_server", null) ?: "cloudflare_doh"
        set(value) = edit { putString("dns_server", value) }

    /** Custom upstreams, one per line: URLs (https://, tls://) or IP addresses. */
    var customDns: String
        get() = prefs.getString("custom_dns", "") ?: ""
        set(value) = edit { putString("custom_dns", value) }

    var plainFallback: Boolean
        get() = prefs.getBoolean("plain_fallback", true)
        set(value) = edit { putBoolean("plain_fallback", value) }

    var blockQuic: Boolean
        get() = prefs.getBoolean("block_quic", true)
        set(value) = edit { putBoolean("block_quic", value) }

    var blockEch: Boolean
        get() = prefs.getBoolean("block_ech", true)
        set(value) = edit { putBoolean("block_ech", value) }

    var blockDot: Boolean
        get() = prefs.getBoolean("block_dot", true)
        set(value) = edit { putBoolean("block_dot", value) }

    var blockingMode: BlockingMode
        get() = runCatching { BlockingMode.valueOf(prefs.getString("blocking_mode", null)!!) }.getOrDefault(BlockingMode.DEFAULT)
        set(value) = edit { putString("blocking_mode", value.name) }

    var customBlockIpv4: String
        get() = prefs.getString("custom_ipv4", "") ?: ""
        set(value) = edit { putString("custom_ipv4", value) }

    var customBlockIpv6: String
        get() = prefs.getString("custom_ipv6", "") ?: ""
        set(value) = edit { putString("custom_ipv6", value) }

    var blockedTtl: Int
        get() = prefs.getInt("blocked_ttl", 10)
        set(value) = edit { putInt("blocked_ttl", value) }

    var optimisticCache: Boolean
        get() = prefs.getBoolean("optimistic_cache", true)
        set(value) = edit { putBoolean("optimistic_cache", value) }

    var startOnBoot: Boolean
        get() = prefs.getBoolean("start_on_boot", true)
        set(value) = edit { putBoolean("start_on_boot", value) }

    var liveNotification: Boolean
        get() = prefs.getBoolean("live_notification", true)
        set(value) = edit { putBoolean("live_notification", value) }

    var theme: ThemeMode
        get() = runCatching { ThemeMode.valueOf(prefs.getString("theme", null)!!) }.getOrDefault(ThemeMode.SYSTEM)
        set(value) = edit { putString("theme", value.name) }

    /** Remembered so the boot receiver and tile know whether protection should be running. */
    var protectionWanted: Boolean
        get() = prefs.getBoolean("protection_wanted", false)
        set(value) = edit { putBoolean("protection_wanted", value) }

    var vpnDisclosureAccepted: Boolean
        get() = prefs.getBoolean("vpn_disclosure_accepted", false)
        set(value) = edit { putBoolean("vpn_disclosure_accepted", value) }

    var defaultExclusionsApplied: Boolean
        get() = prefs.getBoolean("default_exclusions_applied", true)
        set(value) = edit { putBoolean("default_exclusions_applied", value) }

    var httpsFilteringEnabled: Boolean
        get() = prefs.getBoolean("https_filtering_enabled", false)
        set(value) = edit { putBoolean("https_filtering_enabled", value) }

    var safeBrowsingEnabled: Boolean
        get() = prefs.getBoolean("safe_browsing_enabled", false)
        set(value) = edit { putBoolean("safe_browsing_enabled", value) }

    // Stealth mode settings
    var stripTrackingParams: Boolean
        get() = prefs.getBoolean("strip_tracking_params", true)
        set(value) = edit { putBoolean("strip_tracking_params", value) }

    var hideSearchQueries: Boolean
        get() = prefs.getBoolean("hide_search_queries", false)
        set(value) = edit { putBoolean("hide_search_queries", value) }

    var trimReferrers: Boolean
        get() = prefs.getBoolean("trim_referrers", true)
        set(value) = edit { putBoolean("trim_referrers", value) }

    var removeClientData: Boolean
        get() = prefs.getBoolean("remove_client_data", true)
        set(value) = edit { putBoolean("remove_client_data", value) }

    var addDntHeader: Boolean
        get() = prefs.getBoolean("add_dnt_header", true)
        set(value) = edit { putBoolean("add_dnt_header", value) }

    var blockThirdPartyCookies: Boolean
        get() = prefs.getBoolean("block_third_party_cookies", false)
        set(value) = edit { putBoolean("block_third_party_cookies", value) }

    var blockWebRtc: Boolean
        get() = prefs.getBoolean("block_webrtc", false)
        set(value) = edit { putBoolean("block_webrtc", value) }

    var blockPush: Boolean
        get() = prefs.getBoolean("block_push", false)
        set(value) = edit { putBoolean("block_push", value) }

    var blockLocation: Boolean
        get() = prefs.getBoolean("block_location", false)
        set(value) = edit { putBoolean("block_location", value) }

    var antiDpi: Boolean
        get() = prefs.getBoolean("anti_dpi", false)
        set(value) = edit { putBoolean("anti_dpi", value) }

    // DNS extras
    var dnsRewrites: String
        get() = prefs.getString("dns_rewrites", "") ?: ""
        set(value) = edit { putString("dns_rewrites", value) }

    var dnssecMode: String
        get() = prefs.getString("dnssec_mode", "off") ?: "off"
        set(value) = edit { putString("dnssec_mode", value) }

    // Firewall extras
    var blockWhenScreenOff: Boolean
        get() = prefs.getBoolean("block_when_screen_off", false)
        set(value) = edit { putBoolean("block_when_screen_off", value) }

    var blockWhenRoaming: Boolean
        get() = prefs.getBoolean("block_when_roaming", false)
        set(value) = edit { putBoolean("block_when_roaming", value) }

    fun isListEnabled(list: FilterList): Boolean = prefs.getBoolean("list_enabled_" + list.id, list.enabledByDefault)

    fun setListEnabled(list: FilterList, enabled: Boolean) = edit { putBoolean("list_enabled_" + list.id, enabled) }

    var customLists: List<FilterList>
        get() = runCatching {
            val array = JSONArray(prefs.getString("custom_lists", "[]"))
            (0 until array.length()).map { i ->
                array.getJSONObject(i).let { FilterList(it.getString("id"), it.getString("name"), it.optString("url"), it.getString("url"), true, FilterCategory.CUSTOM) }
            }
        }.getOrDefault(emptyList())
        set(value) = edit {
            putString("custom_lists", JSONArray(value.map { JSONObject().put("id", it.id).put("name", it.name).put("url", it.url) }).toString())
        }

    fun appsWith(rule: AppRule): Set<String> = prefs.getStringSet("apps_" + rule.name, emptySet()).orEmpty()

    fun setAppRule(packageName: String, rule: AppRule, on: Boolean) = edit {
        val current = appsWith(rule)
        putStringSet("apps_" + rule.name, if (on) current + packageName else current - packageName)
    }

    fun selectedServer(): DnsServer =
        if (dnsServerId == DnsServers.CUSTOM_ID) {
            val specs = customDns.lines().map { it.trim() }.filter { it.isNotEmpty() }
            DnsServer(DnsServers.CUSTOM_ID, "Custom", specs.joinToString(), specs.firstOrNull()?.let(DnsServers::protocolOf) ?: DnsProtocol.PLAIN, specs)
        } else {
            DnsServers.byId(dnsServerId) ?: DnsServers.CATALOG.first()
        }

    /** Upstreams in priority order: the chosen server, then plain fallbacks if enabled. */
    fun upstreams(networkDns: List<String>): List<String> {
        val server = selectedServer()
        val primary = if (server.id == DnsServers.NETWORK_ID) networkDns else server.specs
        val fallback = if (plainFallback || primary.isEmpty()) networkDns.ifEmpty { listOf("1.1.1.1", "8.8.8.8") } else emptyList()
        return (primary + fallback).distinct().ifEmpty { listOf("1.1.1.1") }
    }

    fun engineConfig(mtu: Int, networkDns: List<String>): String = JSONObject()
        .put("mtu", mtu)
        .put("upstreams", JSONArray(upstreams(networkDns)))
        .put("bootstrap", JSONArray((networkDns + listOf("1.1.1.1", "8.8.8.8")).distinct()))
        .put("blockQuic", blockQuic)
        .put("blockEch", blockEch)
        .put("blockDot", blockDot)
        .put("blockingMode", blockingMode.wire)
        .put("customIpv4", customBlockIpv4.trim().ifEmpty { null } ?: JSONObject.NULL)
        .put("customIpv6", customBlockIpv6.trim().ifEmpty { null } ?: JSONObject.NULL)
        .put("blockedTtl", blockedTtl)
        .put("serveStale", optimisticCache)
        .put("stealth", JSONObject()
            .put("stripTrackingParams", stripTrackingParams)
            .put("hideSearchQueries", hideSearchQueries)
            .put("trimReferrers", trimReferrers)
            .put("removeClientData", removeClientData)
            .put("addDntHeader", addDntHeader)
            .put("blockThirdPartyCookies", blockThirdPartyCookies)
            .put("blockWebRtc", blockWebRtc)
            .put("blockPush", blockPush)
            .put("blockLocation", blockLocation)
            .put("antiDpi", antiDpi)
        )
        .put("dnsRewrites", dnsRewrites)
        .put("dnssecMode", dnssecMode)
        .put("blockWhenScreenOff", blockWhenScreenOff)
        .put("blockWhenRoaming", blockWhenRoaming)
        .toString()
}
