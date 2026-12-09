package com.adblockvpn.app.ui

import android.content.Intent
import android.net.ConnectivityManager
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AdsClick
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adblockvpn.app.Graph
import com.adblockvpn.app.core.CoreSession
import com.adblockvpn.app.data.AppRule
import com.adblockvpn.app.data.db.NetFilter
import com.adblockvpn.app.data.db.Period
import com.adblockvpn.app.data.db.Ranked
import com.adblockvpn.app.data.db.SeriesPoint
import com.adblockvpn.app.data.db.StatsDb
import com.adblockvpn.app.data.db.Totals
import com.adblockvpn.app.ui.components.AnimatedNumber
import com.adblockvpn.app.ui.components.AppIcon
import com.adblockvpn.app.ui.components.BentoTile
import com.adblockvpn.app.ui.components.GlassCard
import com.adblockvpn.app.ui.components.GlowIcon
import com.adblockvpn.app.ui.components.GradientText
import com.adblockvpn.app.ui.components.LetterAvatar
import com.adblockvpn.app.ui.components.PowerButton
import com.adblockvpn.app.ui.components.RankRow
import com.adblockvpn.app.data.db.RequestClass
import com.adblockvpn.app.ui.components.StatusChip
import com.adblockvpn.app.ui.components.TrendChart
import com.adblockvpn.app.ui.components.formatBytes
import com.adblockvpn.app.ui.components.formatCompact
import com.adblockvpn.app.ui.theme.Brand
import com.adblockvpn.app.ui.theme.extended
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    running: Boolean,
    onToggle: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenStats: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenFilters: () -> Unit = {},
    onOpenCertWizard: () -> Unit = {},
) {
    var sheet by remember { mutableStateOf<HomeSheet?>(null) }
    val context = LocalContext.current
    val ext = MaterialTheme.extended
    val snapshot by CoreSession.snapshot.collectAsState()
    val history by Graph.stats.history.collectAsState()
    val updating by Graph.filters.updating.collectAsState()
    val settingsVersion by Graph.settings.changes.collectAsState()
    val server = remember(settingsVersion) { Graph.settings.selectedServer() }
    val firewalled = remember(settingsVersion) { (Graph.settings.appsWith(AppRule.BLOCK_WIFI) + Graph.settings.appsWith(AppRule.BLOCK_MOBILE)).size }
    val privateDns = remember(running) {
        context.getSystemService(ConnectivityManager::class.java).let { cm -> cm.getLinkProperties(cm.activeNetwork)?.isPrivateDnsActive == true }
    }
    val today = statsQuery(initial = Totals()) { totals(Period.TODAY, NetFilter.ALL) }
    val series = statsQuery(initial = emptyList<SeriesPoint>()) { series(Period.DAY, NetFilter.ALL) }
    val topDomains = statsQuery(initial = emptyList<Ranked>()) { topDomains(Period.TODAY, StatsDb.Sort.BLOCKED, null, 5).filter { it.blocked > 0 } }
    val topApps = statsQuery(initial = emptyList<Ranked>()) { topApps(Period.TODAY, NetFilter.ALL, StatsDb.Sort.BLOCKED, 4).filter { it.blocked > 0 } }
    val rate = if (today.requests == 0L) 0.0 else today.blocked * 100.0 / today.requests

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(greeting(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("AdsDown", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp)
            }
            StatusChip(if (running) "Live" else "Paused", if (running) ext.allowed else ext.muted, live = running)
        }

        // Hero
        Hero(running, snapshot.rules == 0 && running, onToggle, server.name, server.protocol.label, snapshot.rules.toLong(), today, rate) { sheet = HomeSheet.Blocked }

        // Issues
        AnimatedVisibility(privateDns) {
            IssueCard(Icons.Rounded.GppMaybe, ext.warning, "Private DNS is bypassing us", "Android's Private DNS sends lookups around the blocker. Turn it off to block ads in every app.", "Open settings") {
                context.startActivity(Intent(AndroidSettings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        AnimatedVisibility(running && (snapshot.rules == 0 || updating)) {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.secondary) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlowIcon(Icons.Rounded.CloudDownload, MaterialTheme.colorScheme.secondary, 36.dp)
                    Text("Fetching the latest filter lists…", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
            }
        }

        // Modules
        val httpsReady = remember(settingsVersion) { Graph.settings.httpsFilteringEnabled && Graph.certs.isInstalled() }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModuleChip(Icons.Rounded.Shield, "Ad blocking", if (running) "${Graph.filters.enabledLists().size} lists on" else "Off", if (running) ext.allowed else ext.muted) { sheet = HomeSheet.AdBlocking }
            ModuleChip(Icons.Rounded.Dns, "DNS", server.name, MaterialTheme.colorScheme.secondary) { sheet = HomeSheet.Dns }
            ModuleChip(Icons.Rounded.Lock, "HTTPS filtering", if (httpsReady) "Certificate ready" else "Not set up", if (httpsReady) ext.allowed else ext.warning) { sheet = HomeSheet.Https }
            ModuleChip(Icons.Rounded.WifiOff, "Firewall", if (firewalled == 0) "No rules" else "$firewalled apps", if (firewalled > 0) ext.tracker else ext.muted) { sheet = HomeSheet.Firewall }
        }

        // Bento
        SectionHeader("Today", "Tap a card for details")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BentoTile(Icons.Rounded.AdsClick, ext.ad, today.ads, "Ads blocked", Modifier.weight(1f).height(140.dp), spark = series.map { it.ads }) { sheet = HomeSheet.Category(RequestClass.AD) }
            BentoTile(Icons.Rounded.Visibility, ext.tracker, today.trackers, "Trackers stopped", Modifier.weight(1f).height(140.dp), spark = series.map { it.trackers }) { sheet = HomeSheet.Category(RequestClass.TRACKER) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BentoTile(Icons.Rounded.GppBad, ext.threat, today.threats, "Threats blocked", Modifier.weight(1f).height(140.dp), spark = series.map { it.threats }) { sheet = HomeSheet.Category(RequestClass.THREAT) }
            BentoTile(Icons.Rounded.Savings, ext.allowed, 0, "Data saved (est.)", Modifier.weight(1f).height(140.dp), valueText = formatBytes(today.savedEstimate),
                spark = series.map { it.ads + it.trackers + it.threats + it.otherBlocked }) { sheet = HomeSheet.Saved }
        }

        // Chart
        GlassCard(Modifier.fillMaxWidth()) {
            CardHeader("Last 24 hours", "Statistics", onOpenStats)
            val fmt = remember { SimpleDateFormat("HH:00", Locale.getDefault()) }
            TrendChart(series.map { it.toTrend(fmt.format(Date(it.start))) }, height = 150.dp)
        }

        // Top blocked domains
        GlassCard(Modifier.fillMaxWidth()) {
            CardHeader("Most blocked today", "Activity", onOpenActivity)
            if (topDomains.isEmpty()) Muted("Nothing blocked yet today. Go browse — we've got you.")
            val max = topDomains.maxOfOrNull { it.blocked }?.coerceAtLeast(1) ?: 1
            topDomains.forEach { d ->
                val company = remember(d.key) { Graph.trackers.lookup(d.key) }
                val tint = company?.let { categoryColor(it.category) } ?: ext.blocked
                RankRow(d.key, company?.companyName, formatCompact(d.blocked), d.blocked.toFloat() / max, tint, { LetterAvatar(company?.companyName ?: d.key, tint) }) {
                    sheet = HomeSheet.Domain(d.key)
                }
            }
        }

        // Top apps
        GlassCard(Modifier.fillMaxWidth()) {
            CardHeader("Noisiest apps", "All apps", onOpenApps)
            if (topApps.isEmpty()) Muted("No app has hit a blocked domain today.")
            val max = topApps.maxOfOrNull { it.blocked }?.coerceAtLeast(1) ?: 1
            topApps.forEach { a ->
                val uid = a.key.toInt()
                val label = remember(uid) { Graph.apps.label(uid) }
                val icon = remember(uid) { Graph.apps.iconForUid(uid) }
                RankRow(label, "${formatCompact(a.requests)} requests", formatCompact(a.blocked), a.blocked.toFloat() / max, MaterialTheme.colorScheme.secondary, { AppIcon(icon, label, 36.dp) }) {
                    sheet = HomeSheet.App(uid)
                }
            }
        }

        // Lifetime
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(Brand.Teal.copy(alpha = 0.22f), Brand.Indigo.copy(alpha = 0.22f), Brand.Violet.copy(alpha = 0.18f))))
                .border(1.dp, Brush.linearGradient(listOf(Brand.Teal.copy(alpha = 0.5f), Brand.Violet.copy(alpha = 0.3f))), RoundedCornerShape(26.dp))
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Blocked since day one", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AnimatedNumber(history.lifetimeBlocked, style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.ExtraBold))
                    Text("out of ${formatCompact(history.lifetimeRequests)} requests", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                GlowIcon(Icons.Rounded.Shield, Brand.Teal, 56.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    sheet?.let { current ->
        HomeSheetHost(
            current,
            onDismiss = { sheet = null },
            onNavigate = { sheet = it },
            onOpenStats = { sheet = null; onOpenStats() },
            onOpenFilters = { sheet = null; onOpenFilters() },
            onOpenApps = { sheet = null; onOpenApps() },
            onOpenCertWizard = { sheet = null; onOpenCertWizard() },
        )
    }
}

@Composable
private fun SectionHeader(title: String, hint: String) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Hero(running: Boolean, busy: Boolean, onToggle: () -> Unit, server: String, protocol: String, rules: Long, today: Totals, rate: Double, onStats: () -> Unit) {
    val ext = MaterialTheme.extended
    val shape = RoundedCornerShape(32.dp)
    val bg by animateColorAsState(if (running) Brand.Teal.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f), label = "herobg")
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(bg)
            .background(Brush.radialGradient(listOf(if (running) Brand.Indigo.copy(alpha = 0.35f) else Color.Transparent, Color.Transparent)))
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.02f))), shape)
            .padding(vertical = 22.dp, horizontal = 18.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            PowerButton(on = running, busy = busy, onClick = onToggle, size = 150.dp)
            if (running) GradientText("You're protected", MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp))
            else Text("Protection is off", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(4.dp))
            Text(
                if (running) "$server · $protocol · ${formatCompact(rules)} rules" else "Tap the button to block ads & trackers in every app",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onStats), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HeroStat("Blocked", Modifier.weight(1f)) { AnimatedNumber(today.blocked, compact = true, color = ext.blocked) }
                HeroStat("Requests", Modifier.weight(1f)) { AnimatedNumber(today.requests, compact = true) }
                HeroStat("Block rate", Modifier.weight(1f)) { Text("%.1f%%".format(rate), style = com.adblockvpn.app.ui.theme.NumberStyle, color = Brand.Teal) }
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, modifier: Modifier, value: @Composable () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.background.copy(alpha = 0.45f)).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        value()
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ModuleChip(icon: ImageVector, title: String, status: String, tint: Color, onClick: () -> Unit) {
    GlassCard(Modifier.width(150.dp), onClick = onClick, padding = 14.dp, radius = 22.dp, tint = tint) {
        GlowIcon(icon, tint, 34.dp)
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        Text(status, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
    }
}

@Composable
private fun IssueCard(icon: ImageVector, tint: Color, title: String, body: String, action: String, onAction: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), onClick = onAction, tint = tint) {
        Row(verticalAlignment = Alignment.Top) {
            GlowIcon(icon, tint, 38.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(action, style = MaterialTheme.typography.labelLarge, color = tint, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun CardHeader(title: String, action: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onAction).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp).width(16.dp))
        }
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Up late?"
}
