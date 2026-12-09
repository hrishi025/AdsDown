package com.adsdown.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.adsdown.app.ui.components.GlassCard
import com.adsdown.app.ui.components.GlowIcon
import com.adsdown.app.ui.components.GradientText
import com.adsdown.app.ui.components.StatusChip
import com.adsdown.app.ui.components.formatCompact
import com.adsdown.app.ui.theme.Brand
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Http
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adsdown.app.BuildConfig
import com.adsdown.app.Graph
import com.adsdown.app.R
import com.adsdown.app.core.NativeCore
import com.adsdown.app.data.BlockingMode
import com.adsdown.app.data.DnsProtocol
import com.adsdown.app.data.DnsServer
import com.adsdown.app.data.DnsServers
import com.adsdown.app.data.ThemeMode
import com.adsdown.app.ui.components.AppCard
import com.adsdown.app.ui.components.IconBadge
import com.adsdown.app.ui.components.Pill
import com.adsdown.app.ui.theme.extended
import com.adsdown.app.vpn.BlockerVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SettingsPage(val title: String, val subtitle: String) {
    HTTPS("HTTPS filtering", "Certificate and encrypted traffic"),
    STEALTH("Stealth mode", "Extra privacy protections"),
    DNS("DNS", "Server, caching and rewrites"),
    CONNECTION("Connection filtering", "Protocols that can hide traffic"),
    BLOCKING("Blocking behaviour", "How blocked requests are answered"),
    GENERAL("General", "Startup, notifications and look"),
    BACKUP("Backup & data", "Export, import and reset"),
    ABOUT("About", "Version and data sources"),
}

@Composable
fun SettingsScreen(onOpenFilters: () -> Unit = {}, onOpenCertWizard: () -> Unit = {}) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    BackHandler(page != null) { page = null }
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            if (targetState != null) (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 6 } + fadeOut())
            else (slideInHorizontally { -it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { it / 6 } + fadeOut())
        },
        label = "settings",
    ) { current ->
        if (current == null) SettingsHub(onOpen = { page = it }, onOpenFilters = onOpenFilters, onOpenCertWizard = onOpenCertWizard)
        else SettingsPageScaffold(current, onBack = { page = null }) {
            when (current) {
                SettingsPage.HTTPS -> HttpsPage(onOpenCertWizard)
                SettingsPage.STEALTH -> StealthPage()
                SettingsPage.DNS -> DnsPage()
                SettingsPage.CONNECTION -> ConnectionPage()
                SettingsPage.BLOCKING -> BlockingPage()
                SettingsPage.GENERAL -> GeneralPage()
                SettingsPage.BACKUP -> BackupPage()
                SettingsPage.ABOUT -> AboutPage()
            }
        }
    }
}

@Composable
private fun SettingsHub(onOpen: (SettingsPage) -> Unit, onOpenFilters: () -> Unit, onOpenCertWizard: () -> Unit) {
    val settings = Graph.settings
    val ext = MaterialTheme.extended
    val version by settings.changes.collectAsState()
    val running by com.adsdown.app.vpn.VpnState.running.collectAsState()
    val server = remember(version) { settings.selectedServer() }
    val caInstalled = remember(version) { Graph.certs.isInstalled() }
    val counts by Graph.filters.ruleCounts.collectAsState()
    val lists = remember(version) { Graph.filters.enabledLists() }
    val stealthOn = remember(version) { listOf(settings.blockWebRtc).count { it } }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.padding(top = 12.dp)) {
            Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Everything AdsDown does, in one place", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Status summary
        GlassCard(Modifier.fillMaxWidth(), tint = if (running) ext.allowed else ext.muted, radius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlowIcon(Icons.Rounded.Shield, if (running) ext.allowed else ext.muted, 48.dp)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(if (running) "Protection is on" else "Protection is off", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${lists.size} lists · ${formatCompact(counts.values.sum().toLong())} rules · ${server.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip(server.protocol.label, if (server.protocol == DnsProtocol.PLAIN) ext.warning else ext.allowed)
                StatusChip(if (caInstalled) "Certificate trusted" else "No certificate", if (caInstalled) ext.allowed else ext.muted)
                StatusChip(if (settings.blockQuic) "QUIC blocked" else "QUIC allowed", if (settings.blockQuic) ext.allowed else ext.warning)
            }
        }

        HubGroup("Protection") {
            HubRow(Icons.Rounded.FilterAlt, Brand.Teal, "Filters & rules", "${lists.size} lists · allowlist and custom rules", onClick = onOpenFilters)
            HubRow(Icons.Rounded.EnhancedEncryption, Brand.Indigo, SettingsPage.HTTPS.title,
                if (caInstalled) "Certificate trusted" else if (Graph.certs.hasCa) "Certificate not installed" else "Not set up") { onOpen(SettingsPage.HTTPS) }
            HubRow(Icons.Rounded.VisibilityOff, Brand.Violet, SettingsPage.STEALTH.title, if (stealthOn == 0) "Off" else "$stealthOn protection on") { onOpen(SettingsPage.STEALTH) }
            HubRow(Icons.Rounded.Shield, Brand.Coral, "Safe browsing", if (settings.safeBrowsingEnabled) "On" else "Off") {
                settings.safeBrowsingEnabled = !settings.safeBrowsingEnabled
            }
        }
        HubGroup("Network") {
            HubRow(Icons.Rounded.Dns, MaterialTheme.colorScheme.secondary, SettingsPage.DNS.title, server.name, badge = server.protocol) { onOpen(SettingsPage.DNS) }
            HubRow(Icons.Rounded.Bolt, ext.warning, SettingsPage.BLOCKING.title, settings.blockingMode.label) { onOpen(SettingsPage.BLOCKING) }
            HubRow(Icons.Rounded.Speed, ext.ad, SettingsPage.CONNECTION.title, "QUIC, ECH, DNS-over-TLS") { onOpen(SettingsPage.CONNECTION) }
        }
        HubGroup("App") {
            HubRow(Icons.Rounded.Tune, ext.allowed, SettingsPage.GENERAL.title, SettingsPage.GENERAL.subtitle) { onOpen(SettingsPage.GENERAL) }
            HubRow(Icons.Rounded.Backup, Brand.Teal, SettingsPage.BACKUP.title, SettingsPage.BACKUP.subtitle) { onOpen(SettingsPage.BACKUP) }
            HubRow(Icons.Rounded.Info, ext.muted, SettingsPage.ABOUT.title, "Version ${BuildConfig.VERSION_NAME}") { onOpen(SettingsPage.ABOUT) }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HubGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.2.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
    GlassCard(Modifier.fillMaxWidth(), padding = 6.dp, radius = 24.dp, content = content)
}

@Composable
private fun HubRow(icon: ImageVector, tint: Color, title: String, value: String, badge: DnsProtocol? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlowIcon(icon, tint, 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        badge?.let { ProtocolBadge(it) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsPageScaffold(page: SettingsPage, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(page.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content()
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun InfoNote(text: String, tint: Color = MaterialTheme.colorScheme.secondary) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(tint.copy(alpha = 0.10f)).padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Rounded.Info, null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp))
    }
}

private val restartVpn: (android.content.Context) -> Unit = { BlockerVpnService.restart(it) }

@Composable
private fun HttpsPage(onOpenCertWizard: () -> Unit) {
    val context = LocalContext.current
    val settings = Graph.settings
    val version by settings.changes.collectAsState()
    val caInstalled = remember(version) { Graph.certs.isInstalled() }
    Group("Certificate") {
        NavRow(Icons.Rounded.Lock, "HTTPS certificate", if (caInstalled) "Installed and trusted" else if (Graph.certs.hasCa) "Created, not installed yet" else "Not set up") { onOpenCertWizard() }
        ToggleRow(
            Icons.Rounded.EnhancedEncryption, "HTTPS filtering",
            if (caInstalled) "Use the certificate for browser traffic" else "Install the certificate first",
            settings.httpsFilteringEnabled && caInstalled,
        ) { if (it && !caInstalled) onOpenCertWizard() else { settings.httpsFilteringEnabled = it; restartVpn(context) } }
    }
    InfoNote(
        "The certificate setup is complete, but HTTPS page decryption is still in development. Until it ships, encrypted pages are filtered by domain (DNS and hostname), " +
            "which already blocks most ads and trackers. Web (URL) rules, element hiding and Stealth header options will apply to HTTPS pages once decryption lands.",
        MaterialTheme.extended.warning,
    )
}

@Composable
private fun StealthPage() {
    val context = LocalContext.current
    val settings = Graph.settings
    Group("Active now") {
        ToggleRow(Icons.Rounded.VisibilityOff, "Block WebRTC IP discovery", "Blocks public STUN servers so sites can't learn your real IP. May break video calls in browsers.", settings.blockWebRtc) {
            settings.blockWebRtc = it; restartVpn(context)
        }
    }
    Group("Needs HTTPS decryption") {
        val note = "Available when HTTPS decryption ships"
        RuleSwitch(Icons.Rounded.VisibilityOff, "Strip tracking parameters", "utm_*, fbclid, gclid… · $note", false, enabled = false) {}
        RuleSwitch(Icons.Rounded.VisibilityOff, "Hide search queries", "From the referrer sent to sites · $note", false, enabled = false) {}
        RuleSwitch(Icons.Rounded.VisibilityOff, "Trim referrers", "Send only the origin · $note", false, enabled = false) {}
        RuleSwitch(Icons.Rounded.VisibilityOff, "Remove X-Client-Data", "Chrome's experiment header · $note", false, enabled = false) {}
        RuleSwitch(Icons.Rounded.VisibilityOff, "Send Do-Not-Track & GPC", "Privacy request headers · $note", false, enabled = false) {}
        RuleSwitch(Icons.Rounded.VisibilityOff, "Block third-party cookies", "Cross-site tracking cookies · $note", false, enabled = false) {}
    }
    InfoNote("These options change the content of web requests, so they need HTTPS decryption to work. They are shown here so you know what's coming.")
}

@Composable
private fun DnsPage() {
    val context = LocalContext.current
    val settings = Graph.settings
    val version by settings.changes.collectAsState()
    val server = remember(version) { settings.selectedServer() }
    var pickingDns by remember { mutableStateOf(false) }
    Group("Server") {
        NavRow(Icons.Rounded.Dns, stringResource(R.string.dns_server), server.name, badge = server.protocol) { pickingDns = true }
        ToggleRow(Icons.Rounded.SwapVert, stringResource(R.string.plain_fallback), stringResource(R.string.plain_fallback_desc), settings.plainFallback) { settings.plainFallback = it; restartVpn(context) }
        ToggleRow(Icons.Rounded.Cached, stringResource(R.string.optimistic_cache), stringResource(R.string.optimistic_cache_desc), settings.optimisticCache) { settings.optimisticCache = it; restartVpn(context) }
    }
    Group("DNS rewrites") {
        var rewrites by remember { mutableStateOf(settings.dnsRewrites) }
        val entries = rewrites.split(',', '\n').count { it.contains('=') }
        Text("Answer a domain and its subdomains with your own IPv4 address, e.g. for a home server. One per line: nas.home=192.168.1.20",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(rewrites, { rewrites = it }, Modifier.fillMaxWidth(), placeholder = { Text("domain=1.2.3.4") }, minLines = 3, maxLines = 8, shape = RoundedCornerShape(14.dp))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$entries ${if (entries == 1) "rule" else "rules"}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Button(enabled = rewrites != settings.dnsRewrites, onClick = { settings.dnsRewrites = rewrites.trim(); restartVpn(context) }) { Text("Save") }
        }
    }
    if (pickingDns) DnsPicker(onDismiss = { pickingDns = false }) { restartVpn(context) }
}

@Composable
private fun ConnectionPage() {
    val context = LocalContext.current
    val settings = Graph.settings
    Group("Protocols") {
        ToggleRow(Icons.Rounded.Speed, stringResource(R.string.block_quic), stringResource(R.string.block_quic_desc), settings.blockQuic) { settings.blockQuic = it; restartVpn(context) }
        ToggleRow(Icons.Rounded.EnhancedEncryption, stringResource(R.string.block_ech), stringResource(R.string.block_ech_desc), settings.blockEch) { settings.blockEch = it; restartVpn(context) }
        ToggleRow(Icons.Rounded.Lock, stringResource(R.string.block_dot), stringResource(R.string.block_dot_desc), settings.blockDot) { settings.blockDot = it; restartVpn(context) }
    }
    InfoNote("Each of these lets apps hide which site they connect to. Blocking them makes apps fall back to connections we can filter. Per-app QUIC exceptions are in the Apps tab.")
}

@Composable
private fun BlockingPage() {
    val context = LocalContext.current
    val settings = Graph.settings
    val version by settings.changes.collectAsState()
    var pickingMode by remember { mutableStateOf(false) }
    Group("Answer") {
        NavRow(Icons.Rounded.Bolt, stringResource(R.string.blocking_mode), remember(version) { settings.blockingMode.label }) { pickingMode = true }
        var ttl by remember { mutableStateOf(settings.blockedTtl.toFloat()) }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Timer, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(stringResource(R.string.blocked_ttl, ttl.toInt()), style = MaterialTheme.typography.bodyLarge)
                Slider(value = ttl, onValueChange = { ttl = it }, valueRange = 0f..3600f, onValueChangeFinished = { settings.blockedTtl = ttl.toInt(); restartVpn(context) })
            }
        }
    }
    InfoNote("\"Unspecified IP\" makes blocked requests fail instantly and is the most compatible. A short TTL lets a domain work again quickly after you allow it.")
    if (pickingMode) BlockingModeDialog(onDismiss = { pickingMode = false }) { restartVpn(context) }
}

@Composable
private fun GeneralPage() {
    val context = LocalContext.current
    val settings = Graph.settings
    val version by settings.changes.collectAsState()
    Group("Startup") {
        ToggleRow(Icons.Rounded.PowerSettingsNew, stringResource(R.string.start_on_boot), stringResource(R.string.start_on_boot_desc), settings.startOnBoot) { settings.startOnBoot = it }
        NavRow(Icons.Rounded.VpnLock, stringResource(R.string.always_on), stringResource(R.string.always_on_desc)) {
            context.startActivity(Intent(AndroidSettings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    Group("Notifications") {
        ToggleRow(Icons.Rounded.NotificationsActive, stringResource(R.string.live_notification), stringResource(R.string.live_notification_desc), settings.liveNotification) { settings.liveNotification = it }
    }
    Group(stringResource(R.string.theme)) {
        val themes = listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.DARK to R.string.theme_dark, ThemeMode.LIGHT to R.string.theme_light)
        val current = remember(version) { settings.theme }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            themes.forEachIndexed { i, (mode, label) ->
                SegmentedButton(selected = current == mode, onClick = { settings.theme = mode }, shape = SegmentedButtonDefaults.itemShape(i, themes.size)) { Text(stringResource(label)) }
            }
        }
    }
}

@Composable
private fun BackupPage() {
    val context = LocalContext.current
    val settings = Graph.settings
    var message by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        message = runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(settings.exportJson().toByteArray()) }; "Settings exported." }
            .getOrElse { "Export failed: ${it.message}" }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        message = runCatching {
            val n = settings.importJson(context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
            restartVpn(context)
            "Restored $n settings."
        }.getOrElse { "Import failed: ${it.message}" }
    }
    Group("Settings backup") {
            NavRow(Icons.Rounded.Upload, "Export settings", "Lists, DNS, app rules and preferences as a JSON file") { exporter.launch("adsdown-settings.json") }
        NavRow(Icons.Rounded.Download, "Import settings", "Restore from a backup file") { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }
    }
    InfoNote("Backups never contain your HTTPS certificate or its private key; set up the certificate again on a new device.")
    message?.let { InfoNote(it, MaterialTheme.extended.allowed) }
    Group("Statistics") {
        NavRow(Icons.Rounded.DeleteSweep, stringResource(R.string.reset_stats), stringResource(R.string.reset_stats_desc)) { confirmReset = true }
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text(stringResource(R.string.reset_stats)) },
        text = { Text(stringResource(R.string.reset_stats_confirm)) },
        confirmButton = { Button(onClick = { Graph.stats.reset(); Graph.statsDb.clear(); confirmReset = false }) { Text(stringResource(R.string.action_reset)) } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun AboutPage() {
    val context = LocalContext.current
    GlassCard(Modifier.fillMaxWidth(), tint = Brand.Teal, radius = 28.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowIcon(Icons.Rounded.Shield, Brand.Teal, 52.dp)
            Column(Modifier.padding(start = 14.dp)) {
                GradientText(stringResource(R.string.app_name), MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("On-device filtering. DNS queries go to your selected resolver and filter lists come from their publishers; AdsDown does not operate a VPN relay.", style = MaterialTheme.typography.bodySmall)
    }
    Group("Privacy") {
        NavRow(Icons.Rounded.Info, "Privacy policy", "Data handled on-device and by selected providers") {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/hrishi025/AdsDown/blob/master/PRIVACY.md")))
        }
    }
    Group("Data sources") {
        listOf(
            "AdGuard filters" to "GPL-3.0",
            "HaGeZi DNS blocklists" to "GPL-3.0",
            "AdGuard companiesdb (trackers & companies)" to "CC BY-SA 4.0",
            "EasyList / EasyPrivacy" to "GPL-3.0 / CC BY-SA 3.0",
        ).forEach { (name, license) -> NavRow(Icons.Rounded.FilterAlt, name, license, showArrow = false) {} }
    }
    Group("Open-source components") {
        listOf("ipstack" to "Apache-2.0", "rustls" to "Apache-2.0 / ISC / MIT", "tokio" to "MIT", "rcgen" to "Apache-2.0 / MIT", "Jetpack Compose" to "Apache-2.0")
            .forEach { (name, license) -> NavRow(Icons.Rounded.Info, name, license, showArrow = false) {} }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.2.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
    GlassCard(Modifier.fillMaxWidth(), padding = 14.dp, radius = 24.dp) { content() }
}

@Composable
private fun NavRow(icon: ImageVector, title: String, value: String, badge: DnsProtocol? = null, showArrow: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        badge?.let { ProtocolBadge(it) }
        if (showArrow) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ToggleRow(icon: ImageVector, title: String, description: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var checked by remember { mutableStateOf(initial) }
    RuleSwitch(icon, title, description, checked) { checked = it; onChange(it) }
}

@Composable
fun ProtocolBadge(protocol: DnsProtocol) {
    val ext = MaterialTheme.extended
    Pill(protocol.label, if (protocol == DnsProtocol.PLAIN) ext.warning else ext.allowed)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DnsPicker(onDismiss: () -> Unit, onChanged: () -> Unit) {
    val settings = Graph.settings
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(settings.dnsServerId) }
    var custom by remember { mutableStateOf(settings.customDns) }
    val latency = remember { mutableStateMapOf<String, Long>() }
    var testing by remember { mutableStateOf(false) }

    fun choose(id: String) {
        selected = id
        settings.dnsServerId = id
        if (id != DnsServers.CUSTOM_ID) onChanged()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.dns_server), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.dns_picker_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledTonalButton(enabled = !testing, onClick = {
                    testing = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            DnsServers.CATALOG.filter { it.specs.isNotEmpty() }.map { s ->
                                async { s.id to NativeCore.probeUpstream(s.specs.first(), arrayOf("1.1.1.1", "8.8.8.8")) }
                            }.awaitAll()
                        }.forEach { (id, ms) -> latency[id] = ms }
                        testing = false
                    }
                }) {
                    Icon(Icons.Rounded.Speed, null, Modifier.size(18.dp))
                    Text(stringResource(if (testing) R.string.testing else R.string.action_test), Modifier.padding(start = 6.dp))
                }
            }
            LazyColumn(Modifier.padding(top = 8.dp)) {
                items(DnsServers.CATALOG, key = { it.id }) { s -> ServerRow(s, selected == s.id, latency[s.id]) { choose(s.id) } }
                item {
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                        Row(Modifier.fillMaxWidth().clickable { choose(DnsServers.CUSTOM_ID) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected == DnsServers.CUSTOM_ID, onClick = { choose(DnsServers.CUSTOM_ID) })
                            Column {
                                Text(stringResource(R.string.custom_dns), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(stringResource(R.string.custom_dns_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (selected == DnsServers.CUSTOM_ID) {
                            OutlinedTextField(
                                value = custom, onValueChange = { custom = it }, minLines = 2,
                                placeholder = { Text("https://dns.example/dns-query\ntls://dns.example\n9.9.9.9") },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(14.dp),
                            )
                            Button(onClick = { settings.customDns = custom; onChanged(); onDismiss() }, enabled = custom.isNotBlank(), modifier = Modifier.padding(top = 8.dp)) {
                                Text(stringResource(R.string.action_apply))
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerRow(server: DnsServer, selected: Boolean, latency: Long?, onClick: () -> Unit) {
    val ext = MaterialTheme.extended
    Surface(
        onClick = onClick,
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)) else null,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick)
            Column(Modifier.weight(1f)) {
                Text(server.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(server.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (latency != null) {
                Text(
                    if (latency < 0) "—" else "$latency ms",
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        latency < 0 -> ext.blocked
                        latency < 60 -> ext.allowed
                        latency < 200 -> ext.warning
                        else -> ext.blocked
                    },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
            ProtocolBadge(server.protocol)
        }
    }
}

@Composable
private fun BlockingModeDialog(onDismiss: () -> Unit, onChanged: () -> Unit) {
    val settings = Graph.settings
    var mode by remember { mutableStateOf(settings.blockingMode) }
    var v4 by remember { mutableStateOf(settings.customBlockIpv4) }
    var v6 by remember { mutableStateOf(settings.customBlockIpv6) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { IconBadge(Icons.Rounded.Http, MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.blocking_mode)) },
        text = {
            Column {
                BlockingMode.entries.forEach { m ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { mode = m }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = mode == m, onClick = { mode = m })
                        Column {
                            Text(m.label, style = MaterialTheme.typography.bodyLarge)
                            Text(m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (mode == BlockingMode.CUSTOM) {
                    OutlinedTextField(value = v4, onValueChange = { v4 = it.trim() }, label = { Text("IPv4") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = v6, onValueChange = { v6 = it.trim() }, label = { Text("IPv6") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                settings.blockingMode = mode
                settings.customBlockIpv4 = v4
                settings.customBlockIpv6 = v6
                onChanged()
                onDismiss()
            }) { Text(stringResource(R.string.action_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
