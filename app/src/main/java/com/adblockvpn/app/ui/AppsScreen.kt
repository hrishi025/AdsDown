package com.adblockvpn.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterAltOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalCellularOff
import androidx.compose.material.icons.rounded.VpnKeyOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.Graph
import com.adblockvpn.app.R
import com.adblockvpn.app.data.AppInfo
import com.adblockvpn.app.data.AppRule
import com.adblockvpn.app.data.AppTotals
import com.adblockvpn.app.ui.components.AppCard
import com.adblockvpn.app.ui.components.AppIcon
import com.adblockvpn.app.ui.components.EmptyState
import com.adblockvpn.app.ui.components.formatBytes
import com.adblockvpn.app.ui.components.formatCompact
import com.adblockvpn.app.ui.components.formatCount
import com.adblockvpn.app.ui.theme.extended
import com.adblockvpn.app.vpn.BlockerVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class AppSort(val label: Int) { BLOCKED(R.string.sort_blocked), DATA(R.string.sort_data), NAME(R.string.sort_name) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen() {
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { Graph.apps.networkApps() } }
    val history by Graph.stats.history.collectAsState()
    val settingsVersion by Graph.settings.changes.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AppInfo?>(null) }

    val shown = remember(apps, history, query, sort, showSystem, settingsVersion) {
        val q = query.trim()
        apps.orEmpty()
            .filter { (showSystem || !it.system || hasRules(it)) && (q.isEmpty() || it.label.contains(q, true) || it.packageName.contains(q, true)) }
            .let { list ->
                when (AppSort.entries[sort]) {
                    AppSort.BLOCKED -> list.sortedByDescending { history.apps[it.uid]?.blocked ?: 0 }
                    AppSort.DATA -> list.sortedByDescending { history.apps[it.uid]?.bytes ?: 0 }
                    AppSort.NAME -> list
                }
            }
    }

    Column(Modifier.fillMaxSize()) {
        Text(stringResource(R.string.tab_apps), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 20.dp, top = 12.dp))
        Text(stringResource(R.string.apps_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
        TextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(stringResource(R.string.search_apps)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, null) } },
            shape = RoundedCornerShape(18.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        )
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSort.entries.forEachIndexed { i, s -> FilterChip(selected = sort == i, onClick = { sort = i }, label = { Text(stringResource(s.label)) }) }
            FilterChip(selected = showSystem, onClick = { showSystem = !showSystem }, label = { Text(stringResource(R.string.show_system)) })
        }
        when {
            apps == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            shown.isEmpty() -> EmptyState(Icons.Rounded.Apps, stringResource(R.string.apps_empty_title), stringResource(R.string.apps_empty_body))
            else -> LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                items(shown, key = { it.packageName }) { app ->
                    AppRow(app, history.apps[app.uid] ?: AppTotals(), Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) { selected = app }
                }
            }
        }
    }
    selected?.let { app -> AppSheet(app, history.apps[app.uid] ?: AppTotals()) { selected = null } }
}

private fun hasRules(app: AppInfo) = AppRule.entries.any { app.packageName in Graph.settings.appsWith(it) }

@Composable
private fun AppRow(app: AppInfo, totals: AppTotals, modifier: Modifier, onClick: () -> Unit) {
    val ext = MaterialTheme.extended
    val icon = remember(app.packageName) { Graph.apps.icon(app.packageName) }
    val settings = Graph.settings
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, app.label, 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.app_row_stats, formatCompact(totals.requests), formatCompact(totals.blocked), formatBytes(totals.bytes)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (app.packageName in settings.appsWith(AppRule.EXCLUDED)) RuleIcon(Icons.Rounded.VpnKeyOff, ext.warning)
            if (app.packageName in settings.appsWith(AppRule.UNFILTERED)) RuleIcon(Icons.Rounded.FilterAltOff, ext.warning)
            if (app.packageName in settings.appsWith(AppRule.BLOCK_WIFI)) RuleIcon(Icons.Rounded.WifiOff, ext.blocked)
            if (app.packageName in settings.appsWith(AppRule.BLOCK_MOBILE)) RuleIcon(Icons.Rounded.SignalCellularOff, ext.blocked)
        }
    }
}

@Composable
private fun RuleIcon(icon: ImageVector, tint: Color) = Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppSheet(app: AppInfo, totals: AppTotals, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val settings = Graph.settings
    val ext = MaterialTheme.extended
    val icon = remember(app.packageName) { Graph.apps.icon(app.packageName) }
    fun state(rule: AppRule) = app.packageName in settings.appsWith(rule)
    var excluded by remember { mutableStateOf(state(AppRule.EXCLUDED)) }
    var unfiltered by remember { mutableStateOf(state(AppRule.UNFILTERED)) }
    var blockWifi by remember { mutableStateOf(state(AppRule.BLOCK_WIFI)) }
    var blockMobile by remember { mutableStateOf(state(AppRule.BLOCK_MOBILE)) }
    var allowQuic by remember { mutableStateOf(state(AppRule.ALLOW_QUIC)) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(icon, app.label, 56.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(app.label, style = MaterialTheme.typography.titleLarge)
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MiniStat(stringResource(R.string.legend_requests), formatCount(totals.requests), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                MiniStat(stringResource(R.string.legend_blocked), formatCount(totals.blocked), ext.blocked, Modifier.weight(1f))
                MiniStat(stringResource(R.string.stat_data), formatBytes(totals.bytes), MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
            }
            RuleSwitch(Icons.Rounded.FilterAltOff, stringResource(R.string.rule_filter), stringResource(R.string.rule_filter_desc), !unfiltered, enabled = !excluded) {
                unfiltered = !it
                settings.setAppRule(app.packageName, AppRule.UNFILTERED, unfiltered)
                BlockerVpnService.updateAppRules(context)
            }
            RuleSwitch(Icons.Rounded.Wifi, stringResource(R.string.rule_wifi), stringResource(R.string.rule_wifi_desc), !blockWifi, enabled = !excluded) {
                blockWifi = !it
                settings.setAppRule(app.packageName, AppRule.BLOCK_WIFI, blockWifi)
                BlockerVpnService.updateAppRules(context)
            }
            RuleSwitch(Icons.Rounded.SignalCellularAlt, stringResource(R.string.rule_mobile), stringResource(R.string.rule_mobile_desc), !blockMobile, enabled = !excluded) {
                blockMobile = !it
                settings.setAppRule(app.packageName, AppRule.BLOCK_MOBILE, blockMobile)
                BlockerVpnService.updateAppRules(context)
            }
            RuleSwitch(Icons.Rounded.Search, stringResource(R.string.rule_quic), stringResource(R.string.rule_quic_desc), allowQuic, enabled = !excluded) {
                allowQuic = it
                settings.setAppRule(app.packageName, AppRule.ALLOW_QUIC, allowQuic)
                BlockerVpnService.updateAppRules(context)
            }
            RuleSwitch(Icons.Rounded.VpnKeyOff, stringResource(R.string.rule_route), stringResource(R.string.rule_route_desc), !excluded) {
                excluded = !it
                settings.setAppRule(app.packageName, AppRule.EXCLUDED, excluded)
                BlockerVpnService.restart(context)
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: Color, modifier: Modifier) {
    AppCard(modifier, padding = 12.dp) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = color, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
fun RuleSwitch(icon: ImageVector, title: String, description: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(enabled) { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
    Spacer(Modifier.height(2.dp))
}
