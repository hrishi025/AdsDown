package com.adblockvpn.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.adblockvpn.app.data.BatteryEstimate
import com.adblockvpn.app.ui.components.BentoTile
import com.adblockvpn.app.ui.components.GlassCard
import com.adblockvpn.app.ui.components.GlowIcon
import com.adblockvpn.app.ui.components.GradientText
import com.adblockvpn.app.ui.components.RatioBar
import com.adblockvpn.app.ui.components.formatCount
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.Graph
import com.adblockvpn.app.data.db.NetFilter
import com.adblockvpn.app.data.db.Period
import com.adblockvpn.app.data.db.Ranked
import com.adblockvpn.app.data.db.RequestClass
import com.adblockvpn.app.data.db.SeriesPoint
import com.adblockvpn.app.data.db.StatsDb
import com.adblockvpn.app.data.db.Totals
import com.adblockvpn.app.data.db.TrackerInfo
import com.adblockvpn.app.ui.components.AppCard
import com.adblockvpn.app.ui.components.AppIcon
import com.adblockvpn.app.ui.components.IconBadge
import com.adblockvpn.app.ui.components.LetterAvatar
import com.adblockvpn.app.ui.components.MetricLine
import com.adblockvpn.app.ui.components.RankRow
import com.adblockvpn.app.ui.components.RingChart
import com.adblockvpn.app.ui.components.SectionTitle
import com.adblockvpn.app.ui.components.SegmentedSelector
import com.adblockvpn.app.ui.components.TrendChart
import com.adblockvpn.app.ui.components.TrendPoint
import com.adblockvpn.app.ui.components.formatBytes
import com.adblockvpn.app.ui.components.formatCompact
import com.adblockvpn.app.ui.theme.NumberStyle
import com.adblockvpn.app.ui.theme.extended
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface StatsRoute {
    data object Main : StatsRoute
    data class Company(val id: String) : StatsRoute
    data class Domain(val host: String) : StatsRoute
    data class App(val uid: Int) : StatsRoute
}

private enum class RankTab(val label: String) { APPS("Apps"), COMPANIES("Companies"), DOMAINS("Domains") }

/** Re-query at most every few seconds while the engine writes every second. */
@Composable
private fun statsTick(): Int = Graph.statsDb.version.collectAsState().value / 5

@Composable
fun <T> statsQuery(vararg keys: Any?, initial: T, block: StatsDb.() -> T): T {
    val tick = statsTick()
    return produceState(initial, tick, *keys) { value = withContext(Dispatchers.IO) { runCatching { Graph.statsDb.block() }.getOrDefault(initial) } }.value
}

@Composable
fun StatisticsScreen() {
    var stack by remember { mutableStateOf(listOf<StatsRoute>(StatsRoute.Main)) }
    var period by rememberSaveable { mutableStateOf(Period.TODAY) }
    var net by rememberSaveable { mutableStateOf(NetFilter.ALL) }
    val push = { r: StatsRoute -> stack = stack + r }
    BackHandler(stack.size > 1) { stack = stack.dropLast(1) }

    AnimatedContent(
        targetState = stack,
        transitionSpec = {
            if (targetState.size >= initialState.size) (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 6 } + fadeOut())
            else (slideInHorizontally { -it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { it / 6 } + fadeOut())
        },
        label = "stats",
    ) { s ->
        val back = { stack = s.dropLast(1) }
        when (val route = s.last()) {
            StatsRoute.Main -> StatsMain(period, net, { period = it }, { net = it }, push)
            is StatsRoute.Company -> CompanyDetail(route.id, period, back, push)
            is StatsRoute.Domain -> DomainDetail(route.host, period, back, push)
            is StatsRoute.App -> AppStatsDetail(route.uid, period, back, push)
        }
    }
}

@Composable
private fun StatsMain(period: Period, net: NetFilter, onPeriod: (Period) -> Unit, onNet: (NetFilter) -> Unit, push: (StatsRoute) -> Unit) {
    val ext = MaterialTheme.extended
    val totals = statsQuery(period, net, initial = Totals()) { totals(period, net) }
    val series = statsQuery(period, net, initial = emptyList<SeriesPoint>()) { series(period, net) }
    var tab by rememberSaveable { mutableStateOf(RankTab.APPS) }
    var sort by rememberSaveable { mutableStateOf(StatsDb.Sort.BLOCKED) }
    var confirmClear by remember { mutableStateOf(false) }

    val companies = statsQuery(period, initial = emptyList<Pair<TrackerInfo, Ranked>>()) { topCompanies(period, StatsDb.Sort.BLOCKED, null, 500) }
    val topApp = statsQuery(period, net, initial = emptyList<Ranked>()) { topApps(period, net, StatsDb.Sort.BLOCKED, 1) }.firstOrNull()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Statistics", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("What AdsDown stopped for you", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { confirmClear = true }) { Icon(Icons.Rounded.DeleteSweep, "Clear statistics", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        SegmentedSelector(Period.entries, period, { it.label }, onPeriod)
        SegmentedSelector(NetFilter.entries, net, { when (it) { NetFilter.ALL -> "Any network"; NetFilter.WIFI -> "Wi-Fi"; NetFilter.MOBILE -> "Mobile" } }, onNet)

        HeroCard(totals, period)
        Highlights(totals, series, period, companies.firstOrNull(), topApp, push)
        RequestsCard(totals, series, period)
        CategoryCard(companies)
        DataCard(totals)
        DnsCard(totals)
        BatteryCard()

        AppCard(Modifier.fillMaxWidth()) {
            SegmentedSelector(RankTab.entries, tab, { it.label }, { tab = it })
            Spacer(Modifier.height(10.dp))
            SegmentedSelector(
                if (tab == RankTab.APPS) StatsDb.Sort.entries else listOf(StatsDb.Sort.BLOCKED, StatsDb.Sort.ACTIVE), sort,
                { when (it) { StatsDb.Sort.ACTIVE -> "Most active"; StatsDb.Sort.BLOCKED -> "Most blocked"; StatsDb.Sort.TRACKED -> "Most tracked" } }, { sort = it },
            )
            Spacer(Modifier.height(8.dp))
            when (tab) {
                RankTab.APPS -> AppRanking(period, net, sort, push)
                RankTab.COMPANIES -> CompanyRanking(period, sort, null, push)
                RankTab.DOMAINS -> DomainRanking(period, sort, null, push)
            }
        }
        Text(
            "Tracker and company data: AdGuard companiesdb, CC BY-SA 4.0. Data saved is an estimate.",
            style = MaterialTheme.typography.labelSmall, color = ext.muted, modifier = Modifier.padding(bottom = 16.dp),
        )
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear statistics?") },
        text = { Text("All statistics and the stored activity log will be deleted permanently.") },
        confirmButton = { TextButton(onClick = { Graph.statsDb.clear(); Graph.stats.reset(); confirmClear = false }) { Text("Clear", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
}

private fun bucketLabel(p: SeriesPoint, period: Period): String =
    SimpleDateFormat(if (period.bucketHours == 1L) "HH:00" else "EEE d MMM", Locale.getDefault()).format(Date(p.start))

@Composable
private fun RequestsCard(t: Totals, series: List<SeriesPoint>, period: Period) {
    val ext = MaterialTheme.extended
    val allowed = MaterialTheme.extended.chartRequests
    val other = ext.blocked
    AppCard(Modifier.fillMaxWidth()) {
        SectionTitle("Requests")
        Row(verticalAlignment = Alignment.CenterVertically) {
            RingChart(
                listOf(ext.ad to t.ads, ext.tracker to t.trackers, ext.threat to t.threats, other to (t.blocked - t.ads - t.trackers - t.threats).coerceAtLeast(0), allowed to (t.requests - t.blocked)),
                center = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (t.requests == 0L) "0%" else "%.0f%%".format(t.blocked * 100.0 / t.requests), style = NumberStyle)
                        Text("blocked", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
            )
            Column(Modifier.weight(1f).padding(start = 18.dp)) {
                MetricLine(allowed, "Processed", formatCompact(t.requests))
                MetricLine(ext.ad, "Ads", formatCompact(t.ads))
                MetricLine(ext.tracker, "Trackers", formatCompact(t.trackers))
                MetricLine(ext.threat, "Threats", formatCompact(t.threats))
            }
        }
        Spacer(Modifier.height(14.dp))
        TrendChart(series.map { it.toTrend(bucketLabel(it, period)) }, height = 160.dp)
    }
}

fun SeriesPoint.toTrend(label: String): TrendPoint {
    val blocked = ads + trackers + threats + otherBlocked
    return TrendPoint(label, allowed + blocked, blocked)
}

@Composable
private fun HeroCard(t: Totals, period: Period) {
    val ext = MaterialTheme.extended
    val rate = if (t.requests == 0L) 0.0 else t.blocked * 100.0 / t.requests
    GlassCard(Modifier.fillMaxWidth(), padding = 20.dp, radius = 28.dp, tint = MaterialTheme.colorScheme.primary) {
        Text(period.label.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            GradientText(formatCount(t.blocked), MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Black))
            Text("  blocked", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
        }
        Text(
            "out of ${formatCount(t.requests)} requests · ${"%.1f".format(rate)}% filtered · ≈ ${formatBytes(t.savedEstimate)} saved",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        val other = (t.blocked - t.ads - t.trackers - t.threats).coerceAtLeast(0)
        SegmentBar(listOf(ext.ad to t.ads, ext.tracker to t.trackers, ext.threat to t.threats, ext.blocked to other))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LegendCount(ext.ad, "Ads", t.ads)
            LegendCount(ext.tracker, "Trackers", t.trackers)
            LegendCount(ext.threat, "Threats", t.threats)
            if (other > 0) LegendCount(ext.blocked, "Other", other)
        }
    }
}

@Composable
private fun SegmentBar(parts: List<Pair<Color, Long>>) {
    val total = parts.sumOf { it.second }
    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))) {
        if (total > 0) parts.filter { it.second > 0 }.forEach { (c, v) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(c)) }
    }
}

@Composable
private fun LegendCount(color: Color, label: String, value: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(" $label ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formatCompact(value), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Highlights(t: Totals, series: List<SeriesPoint>, period: Period, topCompany: Pair<TrackerInfo, Ranked>?, topApp: Ranked?, push: (StatsRoute) -> Unit) {
    val ext = MaterialTheme.extended
    val peak = series.maxByOrNull { it.ads + it.trackers + it.threats + it.otherBlocked }?.takeIf { it.ads + it.trackers + it.threats + it.otherBlocked > 0 }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HighlightTile(Icons.Rounded.Bolt, ext.warning, if (period.bucketHours == 1L) "Busiest hour" else "Busiest day",
            peak?.let { bucketLabel(it, period) } ?: "—", peak?.let { "${formatCompact(it.ads + it.trackers + it.threats + it.otherBlocked)} blocked" } ?: "No blocks yet")
        HighlightTile(Icons.Rounded.Business, ext.tracker, "Top tracker company", topCompany?.first?.companyName ?: "—",
            topCompany?.let { "${formatCompact(it.second.blocked)} blocked" } ?: "Waiting for data") { topCompany?.let { push(StatsRoute.Company(it.first.companyId)) } }
        if (topApp != null) {
            val uid = topApp.key.toInt()
            HighlightTile(Icons.Rounded.Apps, MaterialTheme.colorScheme.secondary, "Most blocked app", remember(uid) { Graph.apps.label(uid) }, "${formatCompact(topApp.blocked)} blocked") { push(StatsRoute.App(uid)) }
        }
        HighlightTile(Icons.Rounded.Shield, ext.allowed, "Threats stopped", formatCompact(t.threats), if (t.threats == 0L) "All clear" else "Malware & phishing")
    }
}

@Composable
private fun HighlightTile(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, caption: String, value: String, sub: String, onClick: (() -> Unit)? = null) {
    GlassCard(Modifier.width(168.dp), onClick = onClick, padding = 14.dp, radius = 22.dp, tint = tint) {
        GlowIcon(icon, tint, 32.dp)
        Spacer(Modifier.height(10.dp))
        Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}

@Composable
private fun CategoryCard(companies: List<Pair<TrackerInfo, Ranked>>) {
    val byCat = remember(companies) {
        companies.groupBy { it.first.category }.mapValues { (_, l) -> l.sumOf { it.second.blocked } to l.size }
            .filter { it.value.first > 0 }.entries.sortedByDescending { it.value.first }
    }
    AppCard(Modifier.fillMaxWidth()) {
        SectionTitle("Blocked by category")
        if (byCat.isEmpty()) return@AppCard EmptyRank(if (Graph.trackers.loaded) null else "Company data downloads in the background after protection starts.")
        val max = byCat.first().value.first.coerceAtLeast(1)
        byCat.take(8).forEach { (cat, v) ->
            val color = categoryColor(cat)
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                    Text(categoryLabel(cat), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 10.dp))
                    Text("${v.second} ${if (v.second == 1) "company" else "companies"} · ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatCompact(v.first), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(6.dp))
                RatioBar(v.first.toFloat() / max, color)
            }
        }
    }
}

@Composable
private fun DataCard(t: Totals) {
    val ext = MaterialTheme.extended
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BentoTile(Icons.Rounded.CloudDownload, MaterialTheme.colorScheme.secondary, t.bytesDown, "Downloaded", Modifier.weight(1f), valueText = formatBytes(t.bytesDown))
        BentoTile(Icons.Rounded.CloudUpload, MaterialTheme.colorScheme.tertiary, t.bytesUp, "Uploaded", Modifier.weight(1f), valueText = formatBytes(t.bytesUp))
        BentoTile(Icons.Rounded.Savings, ext.allowed, t.savedEstimate, "Saved (est.)", Modifier.weight(1f), valueText = formatBytes(t.savedEstimate))
    }
}

@Composable
private fun DnsCard(t: Totals) {
    val ext = MaterialTheme.extended
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowIcon(Icons.Rounded.Dns, MaterialTheme.colorScheme.secondary, 36.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("DNS", style = MaterialTheme.typography.titleMedium)
                Text(Graph.settings.selectedServer().name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (t.dns == 0L) "0%" else "%.0f%%".format(t.dnsBlocked * 100.0 / t.dns), style = NumberStyle, color = ext.blocked)
        }
        Spacer(Modifier.height(10.dp))
        RatioBar(if (t.dns == 0L) 0f else t.dnsBlocked.toFloat() / t.dns, ext.blocked)
        Spacer(Modifier.height(8.dp))
        MetricLine(ext.chartRequests, "Queries", formatCompact(t.dns))
        MetricLine(ext.blocked, "Blocked", formatCompact(t.dnsBlocked))
        MetricLine(ext.allowed, "Connections checked by hostname", formatCompact((t.requests - t.dns).coerceAtLeast(0)))
    }
}

@Composable
private fun BatteryCard() {
    val ext = MaterialTheme.extended
    val context = androidx.compose.ui.platform.LocalContext.current
    val b = statsQuery(initial = null as BatteryEstimate?) { BatteryEstimate.measure(context) }
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowIcon(Icons.Rounded.BatteryChargingFull, ext.warning, 36.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("Battery", style = MaterialTheme.typography.titleMedium)
                Text("Estimate from measured CPU time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (b?.percentPerDay != null) Text("≈ ${"%.1f".format(b.percentPerDay)}%/day", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ext.warning)
        }
        if (b != null) {
            Spacer(Modifier.height(8.dp))
            MetricLine(ext.warning, "Used since start (est.)", "%.1f mAh".format(b.mAh))
            MetricLine(ext.muted, "CPU time", "%.1f s over %s".format(b.cpuMs / 1000.0, formatDuration(b.runMs)))
            b.capacityMah?.let { MetricLine(ext.muted, "Battery capacity (reported)", "%.0f mAh".format(it)) }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val m = ms / 60_000
    return if (m < 60) "${m} min" else "${m / 60} h ${m % 60} min"
}

@Composable
private fun AppRanking(period: Period, net: NetFilter, sort: StatsDb.Sort, push: (StatsRoute) -> Unit) {
    val ext = MaterialTheme.extended
    val rows = statsQuery(period, net, sort, initial = emptyList<Ranked>()) { topApps(period, net, sort, 30) }
    if (rows.isEmpty()) return EmptyRank()
    val max = rows.maxOf { metric(it, sort) }.coerceAtLeast(1)
    rows.forEach { r ->
        val uid = r.key.toInt()
        val label = remember(uid) { Graph.apps.label(uid) }
        val icon = remember(uid) { Graph.apps.iconForUid(uid) }
        RankRow(label, "${formatCompact(r.requests)} requests · ${formatCompact(r.blocked)} blocked", formatCompact(metric(r, sort)),
            metric(r, sort).toFloat() / max, if (sort == StatsDb.Sort.TRACKED) ext.tracker else ext.blocked, { AppIcon(icon, label, 36.dp) }) { push(StatsRoute.App(uid)) }
    }
}

@Composable
private fun CompanyRanking(period: Period, sort: StatsDb.Sort, uid: Int?, push: (StatsRoute) -> Unit) {
    val ext = MaterialTheme.extended
    val rows = statsQuery(period, sort, uid, initial = emptyList<Pair<TrackerInfo, Ranked>>()) { topCompanies(period, sort, uid, 30) }
    if (rows.isEmpty()) return EmptyRank(if (Graph.trackers.loaded) null else "Company data downloads in the background after protection starts.")
    val max = rows.maxOf { metric(it.second, sort) }.coerceAtLeast(1)
    rows.forEach { (info, r) ->
        RankRow(info.companyName, categoryLabel(info.category), formatCompact(metric(r, sort)), metric(r, sort).toFloat() / max,
            categoryColor(info.category), { LetterAvatar(info.companyName, categoryColor(info.category)) }) { push(StatsRoute.Company(info.companyId)) }
    }
}

@Composable
private fun DomainRanking(period: Period, sort: StatsDb.Sort, uid: Int?, push: (StatsRoute) -> Unit) {
    val ext = MaterialTheme.extended
    val rows = statsQuery(period, sort, uid, initial = emptyList<Ranked>()) { topDomains(period, sort, uid, 30) }
    if (rows.isEmpty()) return EmptyRank()
    val max = rows.maxOf { metric(it, sort) }.coerceAtLeast(1)
    rows.forEach { r ->
        val company = remember(r.key) { Graph.trackers.lookup(r.key) }
        RankRow(r.key, company?.companyName, formatCompact(metric(r, sort)), metric(r, sort).toFloat() / max,
            if (r.blocked > 0) ext.blocked else ext.allowed, { LetterAvatar(r.key, company?.let { categoryColor(it.category) } ?: ext.muted) }) { push(StatsRoute.Domain(r.key)) }
    }
}

private fun metric(r: Ranked, sort: StatsDb.Sort) = when (sort) { StatsDb.Sort.ACTIVE -> r.requests; StatsDb.Sort.BLOCKED -> r.blocked; StatsDb.Sort.TRACKED -> r.trackers }

@Composable
private fun EmptyRank(note: String? = null) {
    Text(note ?: "Nothing recorded for this period yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
}

fun categoryLabel(c: String) = c.replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable
fun categoryColor(c: String): Color {
    val ext = MaterialTheme.extended
    return when (c) {
        "advertising", "pornvertising" -> ext.ad
        "site_analytics", "mobile_analytics", "telemetry" -> ext.tracker
        "social_media" -> MaterialTheme.colorScheme.secondary
        "cdn", "hosting", "essential" -> ext.allowed
        else -> ext.muted
    }
}

// ---------------- detail pages ----------------

@Composable
private fun DetailScaffold(title: String, subtitle: String?, back: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        content()
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun CompanyDetail(id: String, period: Period, back: () -> Unit, push: (StatsRoute) -> Unit) {
    val ext = MaterialTheme.extended
    val domains = statsQuery(id, period, initial = emptyList<Ranked>()) { companyDomains(id, period) }
    val apps = statsQuery(id, period, initial = emptyList<Ranked>()) { companyApps(id, period) }
    val info = domains.firstOrNull()?.let { Graph.trackers.lookup(it.key) }
    DetailScaffold(info?.companyName ?: id, info?.let { categoryLabel(it.category) + (if (it.website.isNotEmpty()) " · " + it.website.removePrefix("https://").removePrefix("http://").trimEnd('/') else "") }, back) {
        val req = domains.sumOf { it.requests }; val blk = domains.sumOf { it.blocked }
        AppCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RingChart(listOf(ext.blocked to blk, ext.chartRequests to (req - blk)), center = { Text(formatCompact(req), style = NumberStyle) }, size = 110.dp)
                Column(Modifier.weight(1f).padding(start = 18.dp)) {
                    MetricLine(ext.chartRequests, "Requests", formatCompact(req))
                    MetricLine(ext.blocked, "Blocked", formatCompact(blk))
                    MetricLine(ext.muted, "Domains", domains.size.toString())
                    MetricLine(ext.muted, "Apps", apps.size.toString())
                }
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            SectionTitle("Domains")
            val max = domains.maxOfOrNull { it.requests }?.coerceAtLeast(1) ?: 1
            domains.take(50).forEach { d ->
                RankRow(d.key, "${formatCompact(d.blocked)} blocked", formatCompact(d.requests), d.requests.toFloat() / max, if (d.blocked > 0) ext.blocked else ext.allowed,
                    { LetterAvatar(d.key, ext.muted) }) { push(StatsRoute.Domain(d.key)) }
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            SectionTitle("Apps that contacted it")
            if (apps.isEmpty()) EmptyRank()
            val max = apps.maxOfOrNull { it.requests }?.coerceAtLeast(1) ?: 1
            apps.take(50).forEach { a ->
                val uid = a.key.toInt(); val label = remember(uid) { Graph.apps.label(uid) }; val icon = remember(uid) { Graph.apps.iconForUid(uid) }
                RankRow(label, "${formatCompact(a.blocked)} blocked", formatCompact(a.requests), a.requests.toFloat() / max, MaterialTheme.colorScheme.secondary,
                    { AppIcon(icon, label, 36.dp) }) { push(StatsRoute.App(uid)) }
            }
        }
    }
}

@Composable
private fun DomainDetail(host: String, period: Period, back: () -> Unit, push: (StatsRoute) -> Unit) {
    val ext = MaterialTheme.extended
    val info = remember(host) { Graph.trackers.lookup(host) }
    val events = statsQuery(host, initial = emptyList<com.adblockvpn.app.data.db.StoredEvent>()) { recentEvents(host = host, limit = 100) }
    var userRule by remember { mutableStateOf<Boolean?>(null) }
    DetailScaffold(host, info?.let { "${it.companyName} · ${categoryLabel(it.category)}" }, back) {
        AppCard(Modifier.fillMaxWidth()) {
            val blocked = events.count { it.blocked }
            MetricLine(ext.chartRequests, "Recent requests", events.size.toString())
            MetricLine(ext.blocked, "Blocked", blocked.toString())
            events.firstOrNull { it.blocked && it.list.isNotEmpty() }?.let { MetricLine(ext.muted, "Blocked by", it.list) }
            events.firstOrNull()?.let { MetricLine(ext.muted, "Classified as", when (it.cls) { RequestClass.AD -> "Ad"; RequestClass.TRACKER -> "Tracker"; RequestClass.THREAT -> "Threat"; RequestClass.OTHER -> "Other" }) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { Graph.filters.setUserRule(host, block = true); userRule = true }) { Text(if (userRule == true) "Blocked ✓" else "Always block", color = ext.blocked) }
                TextButton(onClick = { Graph.filters.setUserRule(host, block = false); userRule = false }) { Text(if (userRule == false) "Allowed ✓" else "Always allow", color = ext.allowed) }
            }
            if (info != null) TextButton(onClick = { push(StatsRoute.Company(info.companyId)) }) { Text("Open ${info.companyName}") }
        }
        AppCard(Modifier.fillMaxWidth()) {
            SectionTitle("Apps")
            events.groupBy { it.uid }.entries.sortedByDescending { it.value.size }.forEach { (uid, list) ->
                val label = remember(uid) { Graph.apps.label(uid) }; val icon = remember(uid) { Graph.apps.iconForUid(uid) }
                RankRow(label, "${list.count { it.blocked }} blocked", list.size.toString(), list.size.toFloat() / events.size.coerceAtLeast(1), MaterialTheme.colorScheme.secondary,
                    { AppIcon(icon, label, 36.dp) }) { push(StatsRoute.App(uid)) }
            }
        }
        RecentEventsCard(events.take(30))
    }
}

@Composable
private fun AppStatsDetail(uid: Int, period: Period, back: () -> Unit, push: (StatsRoute) -> Unit) {
    val label = remember(uid) { Graph.apps.label(uid) }
    DetailScaffold(label, Graph.apps.packageOf(uid), back) { AppStatsSection(uid, period, push = { host -> push(StatsRoute.Domain(host)) }, openCompany = { push(StatsRoute.Company(it)) }) }
}

/** Per-app statistics: shared by the Statistics drill-down and the App details screen. */
@Composable
fun AppStatsSection(uid: Int, period: Period, push: (String) -> Unit, openCompany: (String) -> Unit) {
    val ext = MaterialTheme.extended
    val totals = statsQuery(uid, period, initial = Totals()) { totals(period, NetFilter.ALL, uid) }
    val series = statsQuery(uid, period, initial = emptyList<SeriesPoint>()) { series(period, NetFilter.ALL, uid) }
    val domains = statsQuery(uid, period, initial = emptyList<Ranked>()) { topDomains(period, StatsDb.Sort.ACTIVE, uid, 20) }
    val companies = statsQuery(uid, period, initial = emptyList<Pair<TrackerInfo, Ranked>>()) { topCompanies(period, StatsDb.Sort.ACTIVE, uid, 10) }
    val events = statsQuery(uid, initial = emptyList<com.adblockvpn.app.data.db.StoredEvent>()) { recentEvents(uid = uid, limit = 30) }
    RequestsCard(totals, series, period)
    DataCard(totals)
    AppCard(Modifier.fillMaxWidth()) {
        SectionTitle("Companies contacted")
        if (companies.isEmpty()) EmptyRank()
        val max = companies.maxOfOrNull { it.second.requests }?.coerceAtLeast(1) ?: 1
        companies.forEach { (info, r) ->
            RankRow(info.companyName, categoryLabel(info.category), formatCompact(r.requests), r.requests.toFloat() / max, categoryColor(info.category),
                { LetterAvatar(info.companyName, categoryColor(info.category)) }) { openCompany(info.companyId) }
        }
    }
    AppCard(Modifier.fillMaxWidth()) {
        SectionTitle("Top domains")
        if (domains.isEmpty()) EmptyRank()
        val max = domains.maxOfOrNull { it.requests }?.coerceAtLeast(1) ?: 1
        domains.forEach { d ->
            RankRow(d.key, "${formatCompact(d.blocked)} blocked", formatCompact(d.requests), d.requests.toFloat() / max, if (d.blocked > 0) ext.blocked else ext.allowed,
                { LetterAvatar(d.key, ext.muted) }) { push(d.key) }
        }
    }
    RecentEventsCard(events)
}

@Composable
private fun RecentEventsCard(events: List<com.adblockvpn.app.data.db.StoredEvent>) {
    val ext = MaterialTheme.extended
    val fmt = remember { SimpleDateFormat("d MMM HH:mm:ss", Locale.getDefault()) }
    AppCard(Modifier.fillMaxWidth()) {
        SectionTitle("Recent activity")
        if (events.isEmpty()) EmptyRank()
        events.forEach { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                LetterAvatar(e.kind.uppercase(), if (e.blocked) ext.blocked else ext.allowed, 28.dp)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(e.host, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Text(fmt.format(Date(e.ts)) + if (e.list.isNotEmpty()) " · ${e.list}" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Text(if (e.blocked) "Blocked" else "Allowed", style = MaterialTheme.typography.labelSmall, color = if (e.blocked) ext.blocked else ext.allowed)
            }
        }
    }
}
