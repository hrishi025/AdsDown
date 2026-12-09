package com.adblockvpn.app.data

import android.content.Context
import android.util.Log
import com.adblockvpn.app.data.db.RequestClass
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

enum class FilterCategory(val label: String) {
    ADS("Ad blocking"),
    PRIVACY("Privacy"),
    SOCIAL("Social"),
    ANNOYANCES("Annoyances"),
    SECURITY("Security"),
    DEVICE("Device & telemetry"),
    OTHER("Other"),
    CUSTOM("Custom"),
}

data class FilterList(
    val id: String,
    val name: String,
    val description: String,
    val url: String,
    val enabledByDefault: Boolean,
    val category: FilterCategory,
    /** Network-request rules are loaded into the URL engine, not the DNS domain matcher. */
    val networkRules: Boolean = false,
)

/** Downloads and stores filter lists, and keeps the user's own block/allow rules. */
class FilterRepository(context: Context, val settings: Settings) {
    private val dir = File(context.filesDir, "filters").apply { mkdirs() }
    private val userRulesFile = File(context.filesDir, "user_rules.txt")
    private val countsFile = File(context.filesDir, "rule_counts.json")

    private val _ruleCounts = MutableStateFlow(readCounts())
    /** Rules taken from each list at the last load, by list name. */
    val ruleCounts: StateFlow<Map<String, Int>> = _ruleCounts.asStateFlow()

    private val _updating = MutableStateFlow(false)
    val updating: StateFlow<Boolean> = _updating.asStateFlow()

    private val _version = MutableStateFlow(0)
    /** Ticks when lists or user rules change on disk. */
    val version: StateFlow<Int> = _version.asStateFlow()

    fun allLists(): List<FilterList> = CATALOG + settings.customLists

    fun file(list: FilterList) = File(dir, "${list.id}.txt")

    fun lastUpdated(list: FilterList): Long = file(list).takeIf { it.exists() }?.lastModified() ?: 0L

    fun enabledLists(): List<FilterList> = allLists().filter(settings::isListEnabled)

    /** Lists to hand to the DNS filter: enabled downloaded lists (non-browser) plus the user's rules. */
    fun activeFiles(): List<Pair<String, File>> =
        enabledLists().filterNot { it.networkRules }.map { it.name to file(it) }.filter { it.second.exists() } +
            listOfNotNull(userRulesFile.takeIf { it.exists() }?.let { USER_RULES_NAME to it })

    /** Lists to hand to the URL rule engine: enabled browser lists only. */
    fun activeNetworkFiles(): List<Pair<String, File>> =
        enabledLists().filter { it.networkRules || it.category == FilterCategory.CUSTOM }
            .map { it.name to file(it) }.filter { it.second.exists() }

    /** Statistics class implied by the list that matched (by list name, as the core reports it). */
    fun classOfList(name: String): RequestClass? = when (allLists().firstOrNull { it.name == name }?.category) {
        FilterCategory.SECURITY -> RequestClass.THREAT
        FilterCategory.DEVICE, FilterCategory.PRIVACY, FilterCategory.SOCIAL -> RequestClass.TRACKER
        FilterCategory.ADS, FilterCategory.ANNOYANCES, FilterCategory.OTHER, FilterCategory.CUSTOM -> RequestClass.AD
        null -> null
    }

    /** Stores the core's per-list counts. DNS and URL-engine reports are kept apart so neither erases the other. */
    fun saveCounts(json: String, network: Boolean = false) = runCatching {
        val lists = JSONObject(json).getJSONObject("lists")
        val networkNames = allLists().filter { it.networkRules }.map { it.name }.toSet()
        // Custom lists feed both engines; their DNS count is the one shown.
        val fresh = lists.keys().asSequence().filter { !network || it in networkNames }.associateWith { lists.getInt(it) }
        val kept = _ruleCounts.value.filterKeys { (it in networkNames) != network }
        val counts = kept + fresh
        _ruleCounts.value = counts
        countsFile.writeText(JSONObject(counts).toString())
    }

    private fun readCounts(): Map<String, Int> = runCatching {
        val o = JSONObject(countsFile.readText())
        o.keys().asSequence().associateWith { o.getInt(it) }
    }.getOrDefault(emptyMap())

    /** Downloads enabled lists that are missing or older than [maxAgeMs]. Returns true if anything changed. */
    fun refresh(maxAgeMs: Long = DAY_MS, force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val due = enabledLists().filter { force || now - lastUpdated(it) > maxAgeMs }
        if (due.isEmpty()) return false
        _updating.value = true
        return try {
            due.map { download(it) }.any { it }.also { if (it) _version.value++ }
        } finally {
            _updating.value = false
        }
    }

    fun download(list: FilterList): Boolean = runCatching {
        val connection = (URL(list.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "AdsDown/1.0")
        }
        try {
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            val tmp = File(dir, "${list.id}.tmp")
            connection.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.length() > 0) { "empty download" }
            check(tmp.renameTo(file(list)) || (file(list).delete() && tmp.renameTo(file(list)))) { "rename failed" }
        } finally {
            connection.disconnect()
        }
        Log.i(TAG, "Downloaded ${list.name}: ${file(list).length()} bytes")
        true
    }.getOrElse {
        Log.w(TAG, "Download of ${list.name} failed: ${it.message}")
        false
    }

    fun addCustomList(name: String, url: String): FilterList {
        val list = FilterList("custom_" + url.hashCode().toUInt().toString(16), name.ifBlank { url.substringAfter("://").substringBefore('/') }, url, url, true, FilterCategory.CUSTOM)
        settings.customLists = settings.customLists.filterNot { it.id == list.id } + list
        settings.setListEnabled(list, true)
        _version.value++
        return list
    }

    fun removeCustomList(list: FilterList) {
        settings.customLists = settings.customLists.filterNot { it.id == list.id }
        file(list).delete()
        _version.value++
    }

    fun userRules(): List<String> =
        if (userRulesFile.exists()) userRulesFile.readLines().map { it.trim() }.filter { it.isNotEmpty() } else emptyList()

    private fun saveUserRules(rules: List<String>) {
        userRulesFile.writeText(rules.distinct().joinToString("\n", postfix = "\n"))
        _version.value++
    }

    /** User decisions override the lists: allow uses `@@`, block uses `$important` so list allow rules don't undo it. */
    fun setUserRule(domain: String, block: Boolean) {
        val host = domain.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').trimEnd('.').lowercase()
        if (host.isEmpty()) return
        saveUserRules(userRules().filterNot { ruleDomain(it) == host } + if (block) "||$host^\$important" else "@@||$host^")
    }

    fun removeUserRule(rule: String) = saveUserRules(userRules() - rule)

    companion object {
        private const val TAG = "FilterRepository"
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        const val USER_RULES_NAME = "My rules"

        fun ruleDomain(rule: String) = rule.removePrefix("@@").removePrefix("||").substringBefore('^')

        val CATALOG = listOf(
            FilterList(
                "adguard_dns", "AdGuard DNS filter",
                "AdGuard Base, Tracking Protection, Mobile ads, EasyList and EasyPrivacy, optimized for DNS",
                "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt", true, FilterCategory.ADS,
            ),
            FilterList(
                "hagezi_pro", "HaGeZi Multi PRO",
                "Ads, tracking, metrics and telemetry with very few false positives",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/pro.txt", true, FilterCategory.ADS,
            ),
            FilterList(
                "awavenue", "AWAvenue Ads",
                "In-app ad SDKs: Pangle, Unity Ads, Mintegral, AppLovin and more",
                "https://raw.githubusercontent.com/TG-Twilight/AWAvenue-Ads-Rule/main/AWAvenue-Ads-Rule.txt", true, FilterCategory.ADS,
            ),
            FilterList(
                "hagezi_popupads", "HaGeZi Pop-up Ads",
                "Pop-ups, pop-unders and malicious ad redirects",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/popupads.txt", true, FilterCategory.ANNOYANCES,
            ),
            FilterList(
                "hagezi_tif_mini", "HaGeZi Threat Intelligence",
                "Malware, phishing, scams and cryptojacking",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/tif.mini.txt", true, FilterCategory.SECURITY,
            ),
            FilterList(
                "hagezi_oppo", "OPPO / OnePlus / Realme",
                "Built-in tracking on OPPO-group phones",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/native.oppo-realme.txt", false, FilterCategory.DEVICE,
            ),
            FilterList(
                "hagezi_samsung", "Samsung",
                "Built-in tracking on Samsung phones",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/native.samsung.txt", false, FilterCategory.DEVICE,
            ),
            FilterList(
                "hagezi_xiaomi", "Xiaomi",
                "Built-in tracking on Xiaomi phones",
                "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/native.xiaomi.txt", false, FilterCategory.DEVICE,
            ),
            FilterList("oisd_small", "OISD small", "Conservative ad and tracker list", "https://small.oisd.nl/", false, FilterCategory.OTHER),
            FilterList(
                "peter_lowe", "Peter Lowe's list", "Long-standing ad and tracking server list",
                "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext", false, FilterCategory.OTHER,
            ),
            FilterList(
                "stevenblack", "StevenBlack hosts", "Unified hosts file of adware and malware domains",
                "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts", false, FilterCategory.OTHER,
            ),
            // URL rules need HTTPS filtering for encrypted requests; HTTP is filtered immediately.
            FilterList(
                "adguard_base", "AdGuard Base",
                "General ad blocking for web pages",
                "https://filters.adtidy.org/android/filters/2_optimized.txt", false, FilterCategory.ADS, networkRules = true,
            ),
            FilterList(
                "tracking_protection", "AdGuard Tracking Protection",
                "Blocks tracking services and web analytics",
                "https://filters.adtidy.org/android/filters/3_optimized.txt", false, FilterCategory.PRIVACY, networkRules = true,
            ),
            FilterList(
                "adguard_social", "AdGuard Social",
                "Social widgets, share buttons and tracking embeds on web pages",
                "https://filters.adtidy.org/android/filters/4_optimized.txt", false, FilterCategory.SOCIAL, networkRules = true,
            ),
            FilterList(
                "mobile_ads", "AdGuard Mobile Ads",
                "In-app ad networks",
                "https://filters.adtidy.org/android/filters/11_optimized.txt", false, FilterCategory.ADS, networkRules = true,
            ),
            FilterList(
                "adguard_annoyances", "AdGuard Annoyances",
                "Cookie notices, pop-ups and other intrusive elements on web pages",
                "https://filters.adtidy.org/android/filters/14_optimized.txt", false, FilterCategory.ANNOYANCES, networkRules = true,
            ),
            FilterList(
                "url_tracking", "AdGuard URL Tracking",
                "Removes tracking parameters from URLs",
                "https://filters.adtidy.org/android/filters/17_optimized.txt", false, FilterCategory.PRIVACY, networkRules = true,
            ),
            FilterList(
                "easylist", "EasyList",
                "Popular ad blocking list for English-language sites",
                "https://easylist.to/easylist/easylist.txt", false, FilterCategory.ADS, networkRules = true,
            ),
            FilterList(
                "easyprivacy", "EasyPrivacy",
                "Blocks tracking and privacy-invasive elements",
                "https://easylist.to/easylist/easyprivacy.txt", false, FilterCategory.PRIVACY, networkRules = true,
            ),
            FilterList(
                "easylist_india", "EasyList India",
                "Indian-specific ad blocking",
                "https://easylist-downloads.adblockplus.org/indianlist.txt", false, FilterCategory.ADS, networkRules = true,
            ),
        )
    }
}
