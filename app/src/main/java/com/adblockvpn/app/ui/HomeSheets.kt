package com.adblockvpn.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdsClick
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.Graph
import com.adblockvpn.app.core.CoreSession
import com.adblockvpn.app.data.AppRule
import com.adblockvpn.app.data.FilterCategory
import com.adblockvpn.app.data.db.NetFilter
import com.adblockvpn.app.data.db.Period
import com.adblockvpn.app.data.db.Ranked
import com.adblockvpn.app.data.db.RequestClass
import com.adblockvpn.app.data.db.SeriesPoint
import com.adblockvpn.app.data.db.StatsDb
import com.adblockvpn.app.data.db.Totals
import com.adblockvpn.app.ui.components.AppIcon
import com.adblockvpn.app.ui.components.GlowIcon
import com.adblockvpn.app.ui.components.GradientText
import com.adblockvpn.app.ui.components.LetterAvatar
import com.adblockvpn.app.ui.components.MetricLine
import com.adblockvpn.app.ui.components.RankRow
import com.adblockvpn.app.ui.components.RingChart
import com.adblockvpn.app.ui.components.StatusChip
import com.adblockvpn.app.ui.components.TrendChart
import com.adblockvpn.app.ui.components.TrendPoint
import com.adblockvpn.app.ui.components.formatBytes
import com.adblockvpn.app.ui.components.formatCompact
import com.adblockvpn.app.ui.components.formatCount
import com.adblockvpn.app.ui.theme.NumberStyle
import com.adblockvpn.app.ui.theme.extended
import com.adblockvpn.app.vpn.BlockerVpnService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What a Home card opens. */
sealed interface HomeSheet {
    data class Category(val cls: RequestClass) : HomeSheet
    data object Blocked : HomeSheet
    data object Saved : HomeSheet
    data object AdBlocking : HomeSheet
    data object Dns : HomeSheet
    data object Https : HomeSheet
    data object Firewall : HomeSheet
    data class Domain(val host: String) : HomeSheet
    data class App(val uid: Int) : HomeSheet
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeSheetHost(
    sheet: HomeSheet,
    onDismiss: () -> Unit,
    onNavigate: (HomeSheet) -> Unit,
    onOpenStats: () -> Unit,
    onOpenFilters: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenCertWizard: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = sheet is HomeSheet.App || sheet is HomeSheet.Domain)
    var pickingDns by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (sheet) {
                is HomeSheet.Category -> CategorySheet(sheet.cls, onNavigate, onOpenStats)
                HomeSheet.Blocked -> BlockedSheet(onNavigate, onOpenStats)
                HomeSheet.Saved -> SavedSheet()
                HomeSheet.AdBlocking -> AdBlockingSheet(onOpenFilters)
                HomeSheet.Dns -> DnsSheet { pickingDns = true }
                HomeSheet.Https -> HttpsSheet(onOpenCertWizard)
                HomeSheet.Firewall -> FirewallSheet(onNavigate, onOpenApps)
                is HomeSheet.Domain -> DomainSheet(sheet.host, onNavigate)
                is HomeSheet.App -> AppSheet(sheet.uid, onNavigate)
            }
        }
    }
    val context = LocalContext.current
    if (pickingDns) DnsPicker(onDismiss = { pickingDns = false }) { BlockerVpnService.restart(context) }
}

// ---------------- building blocks ----------------

@Composable
private fun SheetHeader(icon: ImageVector, tint: Color, title: String, subtitle: String, trailing: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlowIcon(icon, tint, 48.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

@Composable
private fun Section(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)).padding(16.dp),
    ) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun BigStat(value: String, caption: String, brushText: Boolean = true) {
    Column {
        if (brushText) GradientText(value, MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black))
        else Text(value, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
        Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val hourFmt get() = SimpleDateFormat("HH:00", Locale.getDefault())

@Composable
private fun DomainList(rows: List<Ranked>, empty: String, onOpen: (String) -> Unit) {
    val ext = MaterialTheme.extended
    if (rows.isEmpty()) return Note(empty)
    val max = rows.maxOf { it.blocked }.coerceAtLeast(1)
    rows.forEach { d ->
        val info = remember(d.key) { Graph.trackers.lookup(d.key) }
        val tint = info?.let { categoryColor(it.category) } ?: ext.blocked
        RankRow(d.key, info?.companyName, formatCompact(d.blocked), d.blocked.toFloat() / max, tint, { LetterAvatar(info?.companyName ?: d.key, tint) }) { onOpen(d.key) }
    }
}

@Composable
private fun AppList(rows: List<Ranked>, empty: String, onOpen: (Int) -> Unit) {
    if (rows.isEmpty()) return Note(empty)
    val max = rows.maxOf { it.blocked }.coerceAtLeast(1)
    rows.forEach { a ->
        val uid = a.key.toInt()
        val label = remember(uid) { Graph.apps.label(uid) }
        val icon = remember(uid) { Graph.apps.iconForUid(uid) }
        RankRow(label, null, formatCompact(a.blocked), a.blocked.toFloat() / max, MaterialTheme.colorScheme.secondary, { AppIcon(icon, label, 36.dp) }) { onOpen(uid) }
    }
}

// ---------------- sheets ----------------

@Composable
private fun CategorySheet(cls: RequestClass, onNavigate: (HomeSheet) -> Unit, onOpenStats: () -> Unit) {
    val ext = MaterialTheme.extended
    val (icon, tint, title, what) = when (cls) {
        RequestClass.AD -> Quad(Icons.Rounded.AdsClick, ext.ad, "Ads blocked", "Banners, pop-ups, video ads and the ad servers that deliver them.")
        RequestClass.TRACKER -> Quad(Icons.Rounded.Visibility, ext.tracker, "Trackers stopped", "Analytics, telemetry and profiling services that follow you across apps and sites.")
        RequestClass.THREAT -> Quad(Icons.Rounded.GppBad, ext.threat, "Threats blocked", "Malware, phishing, scam and crypto-mining domains from the security lists.")
        RequestClass.OTHER -> Quad(Icons.Rounded.Shield, ext.blocked, "Other blocks", "Blocked by your lists or rules without a known category.")
    }
    val since = StatsDb.startOfToday()
    val today = statsQuery(initial = Totals()) { totals(Period.TODAY, NetFilter.ALL) }
    val series = statsQuery(initial = emptyList<SeriesPoint>()) { series(Period.TODAY, NetFilter.ALL) }
    val domains = statsQuery(cls, initial = emptyList<Ranked>()) { blockedBy(cls, since, limit = 8) }
    val apps = statsQuery(cls, initial = emptyList<Ranked>()) { blockedBy(cls, since, byApp = true, limit = 5) }
    val count = when (cls) { RequestClass.AD -> today.ads; RequestClass.TRACKER -> today.trackers; RequestClass.THREAT -> today.threats; RequestClass.OTHER -> today.blocked - today.ads - today.trackers - today.threats }
    val share = if (today.blocked == 0L) 0 else (count * 100 / today.blocked).toInt()

    SheetHeader(icon, tint, title, "Today") { StatusChip("$share% of blocks", tint) }
    BigStat(formatCount(count), "blocked since midnight")
    Section("Through the day") {
        val fmt = hourFmt
        TrendChart(
            series.map { p ->
                val c = when (cls) { RequestClass.AD -> p.ads; RequestClass.TRACKER -> p.trackers; RequestClass.THREAT -> p.threats; RequestClass.OTHER -> p.otherBlocked }
                TrendPoint(fmt.format(Date(p.start)), p.ads + p.trackers + p.threats + p.otherBlocked, c)
            },
            height = 130.dp, totalColor = MaterialTheme.colorScheme.secondary, blockedColor = tint, totalLabel = "All blocks", blockedLabel = title.substringBefore(' '),
        )
    }
    Section("Top domains") { DomainList(domains, "Nothing in this category yet today.") { onNavigate(HomeSheet.Domain(it)) } }
    Section("Apps it came from") { AppList(apps, "No apps yet.") { onNavigate(HomeSheet.App(it)) } }
    Section("What counts here") { Note(what) }
    FilledTonalButton(onClick = onOpenStats, modifier = Modifier.fillMaxWidth()) { Text("Open full statistics") }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
private fun BlockedSheet(onNavigate: (HomeSheet) -> Unit, onOpenStats: () -> Unit) {
    val ext = MaterialTheme.extended
    val t = statsQuery(initial = Totals()) { totals(Period.TODAY, NetFilter.ALL) }
    val domains = statsQuery(initial = emptyList<Ranked>()) { blockedBy(null, StatsDb.startOfToday(), limit = 8) }
    val other = (t.blocked - t.ads - t.trackers - t.threats).coerceAtLeast(0)
    SheetHeader(Icons.Rounded.Shield, MaterialTheme.colorScheme.primary, "Today's protection", "Everything filtered since midnight")
    Section {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RingChart(
                listOf(ext.ad to t.ads, ext.tracker to t.trackers, ext.threat to t.threats, ext.blocked to other, ext.chartRequests to (t.requests - t.blocked)),
                center = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (t.requests == 0L) "0%" else "%.0f%%".format(t.blocked * 100.0 / t.requests), style = NumberStyle)
                        Text("blocked", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                size = 120.dp,
            )
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                MetricLine(ext.chartRequests, "Requests", formatCompact(t.requests))
                MetricLine(ext.ad, "Ads", formatCompact(t.ads))
                MetricLine(ext.tracker, "Trackers", formatCompact(t.trackers))
                MetricLine(ext.threat, "Threats", formatCompact(t.threats))
                if (other > 0) MetricLine(ext.blocked, "Other", formatCompact(other))
            }
        }
    }
    Section("Most blocked") { DomainList(domains, "Nothing blocked yet today.") { onNavigate(HomeSheet.Domain(it)) } }
    FilledTonalButton(onClick = onOpenStats, modifier = Modifier.fillMaxWidth()) { Text("Open full statistics") }
}

@Composable
private fun SavedSheet() {
    val ext = MaterialTheme.extended
    val t = statsQuery(initial = Totals()) { totals(Period.TODAY, NetFilter.ALL) }
    val week = statsQuery(initial = Totals()) { totals(Period.WEEK, NetFilter.ALL) }
    SheetHeader(Icons.Rounded.Savings, ext.allowed, "Data saved", "An estimate, not a measurement")
    BigStat("≈ " + formatBytes(t.savedEstimate), "today · ≈ ${formatBytes(week.savedEstimate)} this week")
    Section("Today's traffic") {
        MetricLine(MaterialTheme.colorScheme.secondary, "Downloaded", formatBytes(t.bytesDown))
        MetricLine(MaterialTheme.colorScheme.tertiary, "Uploaded", formatBytes(t.bytesUp))
        MetricLine(ext.blocked, "Requests blocked", formatCount(t.blocked))
    }
    Section("How it's estimated") {
        Note("A blocked request never downloads its ad, script or pixel. We count each one as ${formatBytes(Totals.AVG_BLOCKED_BYTES)}, a typical size for ad and tracker responses. Real savings vary: a blocked video ad saves far more, a tracking pixel far less.")
    }
}

@Composable
private fun AdBlockingSheet(onOpenFilters: () -> Unit) {
    val ext = MaterialTheme.extended
    val counts by Graph.filters.ruleCounts.collectAsState()
    val snapshot by CoreSession.snapshot.collectAsState()
    val enabled = remember { Graph.filters.enabledLists() }
    SheetHeader(Icons.Rounded.Shield, ext.allowed, "Ad blocking", "${enabled.size} lists enabled") {
        StatusChip(if (CoreSession.isRunning) "On" else "Off", if (CoreSession.isRunning) ext.allowed else ext.muted, live = CoreSession.isRunning)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        BigStat(formatCompact(snapshot.rules.toLong()), "DNS rules active")
        val urlRules = enabled.filter { it.networkRules }.sumOf { counts[it.name] ?: 0 }
        BigStat(formatCompact(urlRules.toLong()), "web (URL) rules", brushText = false)
    }
    Section("Enabled lists by group") {
        FilterCategory.entries.forEach { cat ->
            val inCat = enabled.filter { it.category == cat }
            if (inCat.isNotEmpty()) MetricLine(MaterialTheme.colorScheme.primary, cat.label, "${inCat.size} · ${formatCompact(inCat.sumOf { (counts[it.name] ?: 0).toLong() })} rules")
        }
    }
    Section("How it works") {
        Note("DNS rules stop apps from even finding ad and tracker servers. Web (URL) rules match full addresses and currently apply to unencrypted (http://) pages; HTTPS pages need HTTPS filtering.")
    }
    Button(onClick = onOpenFilters, modifier = Modifier.fillMaxWidth()) { Text("Manage filters") }
}

@Composable
private fun DnsSheet(onChangeServer: () -> Unit) {
    val ext = MaterialTheme.extended
    val server = remember(Graph.settings.changes.collectAsState().value) { Graph.settings.selectedServer() }
    val t = statsQuery(initial = Totals()) { totals(Period.TODAY, NetFilter.ALL) }
    SheetHeader(Icons.Rounded.Dns, MaterialTheme.colorScheme.secondary, "DNS", server.name) { ProtocolBadge(server.protocol) }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        BigStat(formatCompact(t.dns), "lookups today")
        BigStat(formatCompact(t.dnsBlocked), "answered as blocked", brushText = false)
    }
    Section("Server") {
        MetricLine(MaterialTheme.colorScheme.secondary, "Provider", server.name)
        MetricLine(MaterialTheme.colorScheme.secondary, "Protocol", server.protocol.label)
        MetricLine(ext.muted, "Blocking mode", Graph.settings.blockingMode.label)
        if (server.protocol == com.adblockvpn.app.data.DnsProtocol.PLAIN) Note("Plain DNS is not encrypted: your network can see which sites you look up. Pick a DoH or DoT server to hide them.")
    }
    Button(onClick = onChangeServer, modifier = Modifier.fillMaxWidth()) { Text("Change server") }
}

@Composable
private fun HttpsSheet(onOpenCertWizard: () -> Unit) {
    val ext = MaterialTheme.extended
    val installed = remember { Graph.certs.isInstalled() }
    val created = Graph.certs.hasCa
    val on = Graph.settings.httpsFilteringEnabled && installed
    SheetHeader(Icons.Rounded.Lock, if (on) ext.allowed else ext.warning, "HTTPS filtering", if (on) "Certificate trusted" else "Setup needed") {
        StatusChip(if (on) "Ready" else "Off", if (on) ext.allowed else ext.muted)
    }
    Section("Status") {
        MetricLine(if (created) ext.allowed else ext.muted, "Certificate created", if (created) "Yes" else "No")
        MetricLine(if (installed) ext.allowed else ext.muted, "Trusted by Android", if (installed) "Yes" else "No")
        MetricLine(if (on) ext.allowed else ext.muted, "Switch in Settings", if (Graph.settings.httpsFilteringEnabled) "On" else "Off")
        MetricLine(ext.warning, "Page decryption", "In development")
    }
    Section("What this means today") {
        Note("Your certificate is ready, but the part that decrypts HTTPS pages isn't built yet. Until it is, encrypted pages are filtered by domain (DNS and hostname) only, and URL rules, element hiding and Stealth header options can't reach inside them.")
    }
    Button(onClick = onOpenCertWizard, modifier = Modifier.fillMaxWidth()) { Text(if (installed) "View certificate" else "Set up certificate") }
}

@Composable
private fun FirewallSheet(onNavigate: (HomeSheet) -> Unit, onOpenApps: () -> Unit) {
    val ext = MaterialTheme.extended
    val wifi = remember { Graph.settings.appsWith(AppRule.BLOCK_WIFI) }
    val mobile = remember { Graph.settings.appsWith(AppRule.BLOCK_MOBILE) }
    val all = (wifi + mobile).sorted()
    val t = statsQuery(initial = Totals()) { totals(Period.TODAY, NetFilter.ALL) }
    SheetHeader(Icons.Rounded.WifiOff, ext.tracker, "Firewall", if (all.isEmpty()) "No apps restricted" else "${all.size} apps restricted")
    Section("Restricted apps") {
        if (all.isEmpty()) Note("Block an app's Wi-Fi or mobile data from the Apps tab.")
        all.forEach { pkg ->
            val uid = remember(pkg) { Graph.apps.uidOf(pkg) }
            val label = remember(pkg) { uid?.let(Graph.apps::label) ?: pkg }
            val icon = remember(pkg) { Graph.apps.icon(pkg) }
            val rule = listOfNotNull("Wi-Fi".takeIf { pkg in wifi }, "Mobile".takeIf { pkg in mobile }).joinToString(" + ") + " blocked"
            RankRow(label, rule, "", 0f, ext.tracker, { AppIcon(icon, label, 36.dp) }, onClick = uid?.let { { onNavigate(HomeSheet.App(it)) } })
        }
    }
    if (t.requests > 0) Note("Firewall blocks are counted in Statistics as blocked requests.")
    Button(onClick = onOpenApps, modifier = Modifier.fillMaxWidth()) { Text("Manage apps") }
}

@Composable
private fun DomainSheet(host: String, onNavigate: (HomeSheet) -> Unit) {
    val ext = MaterialTheme.extended
    val context = LocalContext.current
    val info = remember(host) { Graph.trackers.lookup(host) }
    val events = statsQuery(host, initial = emptyList<com.adblockvpn.app.data.db.StoredEvent>()) { recentEvents(host = host, limit = 200) }
    var rule by remember { mutableStateOf<Boolean?>(null) }
    val tint = info?.let { categoryColor(it.category) } ?: ext.blocked
    SheetHeader(Icons.Rounded.Shield, tint, host, info?.let { "${it.companyName} · ${categoryLabel(it.category)}" } ?: "Unknown company")
    Section {
        MetricLine(ext.chartRequests, "Recent requests", events.size.toString())
        MetricLine(ext.blocked, "Blocked", events.count { it.blocked }.toString())
        events.firstOrNull { it.blocked && it.list.isNotEmpty() }?.let { MetricLine(ext.muted, "Blocked by", it.list) }
        events.lastOrNull()?.let { MetricLine(ext.muted, "First seen (7 days)", SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(it.ts))) }
    }
    Section("Apps that contacted it") {
        val byApp = events.groupBy { it.uid }.entries.sortedByDescending { it.value.size }
        if (byApp.isEmpty()) Note("No recent requests.")
        byApp.take(6).forEach { (uid, list) ->
            val label = remember(uid) { Graph.apps.label(uid) }
            val icon = remember(uid) { Graph.apps.iconForUid(uid) }
            RankRow(label, "${list.count { it.blocked }} blocked", list.size.toString(), list.size.toFloat() / events.size.coerceAtLeast(1), MaterialTheme.colorScheme.secondary,
                { AppIcon(icon, label, 36.dp) }) { onNavigate(HomeSheet.App(uid)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { Graph.filters.setUserRule(host, block = true); rule = true; BlockerVpnService.reloadFilters(context, false) }, modifier = Modifier.weight(1f)) {
            Text(if (rule == true) "Blocked ✓" else "Always block")
        }
        FilledTonalButton(onClick = { Graph.filters.setUserRule(host, block = false); rule = false; BlockerVpnService.reloadFilters(context, false) }, modifier = Modifier.weight(1f)) {
            Text(if (rule == false) "Allowed ✓" else "Always allow")
        }
    }
}

@Composable
private fun AppSheet(uid: Int, onNavigate: (HomeSheet) -> Unit) {
    val label = remember(uid) { Graph.apps.label(uid) }
    val icon = remember(uid) { Graph.apps.iconForUid(uid) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(icon, label, 48.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(Graph.apps.packageOf(uid) ?: "uid $uid", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    AppStatsSection(uid, Period.TODAY, push = { onNavigate(HomeSheet.Domain(it)) }, openCompany = {})
    Spacer(Modifier.height(4.dp))
}
