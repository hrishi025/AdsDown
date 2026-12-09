package com.adblockvpn.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.Graph
import com.adblockvpn.app.R
import com.adblockvpn.app.data.FilterCategory
import com.adblockvpn.app.data.FilterList
import com.adblockvpn.app.data.FilterRepository
import com.adblockvpn.app.ui.components.GlassCard
import com.adblockvpn.app.ui.components.IconBadge
import com.adblockvpn.app.ui.components.Pill
import com.adblockvpn.app.ui.components.formatCompact
import com.adblockvpn.app.ui.components.formatCount
import com.adblockvpn.app.ui.theme.extended
import com.adblockvpn.app.vpn.BlockerVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FiltersScreen(running: Boolean, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = Graph.filters
    val counts by repo.ruleCounts.collectAsState()
    val updating by repo.updating.collectAsState()
    val version by repo.version.collectAsState()
    val settingsVersion by Graph.settings.changes.collectAsState()
    val ext = MaterialTheme.extended
    var domain by remember { mutableStateOf("") }
    var addingList by remember { mutableStateOf(false) }
    val lists = remember(version, settingsVersion) { repo.allLists() }
    val userRules = remember(version) { repo.userRules() }
    val activeRules = counts.values.sum()

    fun applyChange(forceUpdate: Boolean = false) {
        if (running) {
            BlockerVpnService.reloadFilters(context, forceUpdate)
        } else if (forceUpdate) {
            scope.launch { withContext(Dispatchers.IO) { repo.refresh(force = true) } }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.padding(end = 8.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("Filtering", style = MaterialTheme.typography.headlineMedium)
                    Text("Blocklists, allowlists and custom rules", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primary) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.FilterAlt, MaterialTheme.colorScheme.primary, 48.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(formatCount(activeRules.toLong()), style = com.adblockvpn.app.ui.theme.NumberStyle)
                        Text(
                            stringResource(R.string.filters_summary, repo.enabledLists().size) +
                                " · DNS rules and web request rules are handled separately",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(onClick = { applyChange(forceUpdate = true) }, enabled = !updating) {
                        Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                        Text(stringResource(R.string.action_update), Modifier.padding(start = 6.dp))
                    }
                }
                if (updating) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
                }
            }
        }
        item(key = "url_status") { UrlRulesStatus(settingsVersion) }
        FilterCategory.entries.forEach { category ->
            val inCategory = lists.filter { it.category == category }
            if (inCategory.isEmpty() && category != FilterCategory.CUSTOM) return@forEach
            item(key = "h_" + category.name) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(category.label, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${inCategory.count { Graph.settings.isListEnabled(it) }} of ${inCategory.size} enabled",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (category == FilterCategory.CUSTOM) {
                        TextButton(onClick = { addingList = true }) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Text(stringResource(R.string.action_add_list), Modifier.padding(start = 4.dp))
                        }
                    }
                }
            }
            items(inCategory, key = { it.id }) { list ->
                ListCard(list, Graph.settings.isListEnabled(list), counts[list.name], repo, onToggle = { enabled ->
                    Graph.settings.setListEnabled(list, enabled)
                    applyChange()
                }, onRemove = if (category == FilterCategory.CUSTOM) ({ repo.removeCustomList(list); applyChange() }) else null)
            }
        }
        item(key = "rules_header") {
            Text(stringResource(R.string.user_rules_header), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp))
        }
        item(key = "rules_input") {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.secondary) {
                OutlinedTextField(
                    value = domain, onValueChange = { domain = it }, singleLine = true,
                    placeholder = { Text(stringResource(R.string.user_rule_hint)) }, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(enabled = domain.isNotBlank(), modifier = Modifier.weight(1f), onClick = {
                        repo.setUserRule(domain, block = true); domain = ""; applyChange()
                    }) { Icon(Icons.Rounded.Block, null, Modifier.size(18.dp)); Text(stringResource(R.string.action_block), Modifier.padding(start = 6.dp)) }
                    FilledTonalButton(enabled = domain.isNotBlank(), modifier = Modifier.weight(1f), onClick = {
                        repo.setUserRule(domain, block = false); domain = ""; applyChange()
                    }) { Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp)); Text(stringResource(R.string.action_allow), Modifier.padding(start = 6.dp)) }
                }
                if (userRules.isEmpty()) {
                    Text(stringResource(R.string.user_rules_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                }
                userRules.forEach { rule ->
                    val allow = rule.startsWith("@@")
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill(stringResource(if (allow) R.string.label_allowed else R.string.label_blocked), if (allow) ext.allowed else ext.blocked)
                        Text(FilterRepository.ruleDomain(rule), Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { repo.removeUserRule(rule); applyChange() }) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_remove)) }
                    }
                }
            }
        }
    }

    if (addingList) AddListDialog(onDismiss = { addingList = false }) { name, url ->
        repo.addCustomList(name, url)
        addingList = false
        if (running) BlockerVpnService.reloadFilters(context, forceUpdate = true) else scope.launch { withContext(Dispatchers.IO) { repo.refresh() } }
    }
}

/** One honest line about where "Web rules" lists apply, based on the real HTTPS state. */
@Composable
private fun UrlRulesStatus(settingsVersion: Int) {
    val ext = MaterialTheme.extended
    val installed = remember(settingsVersion) { Graph.certs.isInstalled() }
    val httpsOn = Graph.settings.httpsFilteringEnabled && installed
    val (tint, title, body) = when {
        httpsOn -> Triple(
            ext.warning, "HTTPS filtering is on · decryption in development",
            "Your certificate is trusted. Web rules lists currently filter http:// pages only; HTTPS pages are protected by your DNS lists until decryption ships.",
        )
        installed -> Triple(ext.muted, "HTTPS filtering is off", "Web rules lists apply to http:// pages only. Turn on HTTPS filtering in Settings.")
        else -> Triple(ext.muted, "HTTPS filtering not set up", "Web rules lists apply to http:// pages only. Set up the certificate in Settings → HTTPS filtering.")
    }
    GlassCard(Modifier.fillMaxWidth().padding(top = 4.dp), padding = 14.dp, radius = 20.dp, tint = tint) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Lock, tint, 36.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ListCard(list: FilterList, enabled: Boolean, rules: Int?, repo: FilterRepository, onToggle: (Boolean) -> Unit, onRemove: (() -> Unit)?) {
    val updated = repo.lastUpdated(list)
    GlassCard(Modifier.fillMaxWidth(), padding = 16.dp, radius = 22.dp, tint = MaterialTheme.colorScheme.primary) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(list.name, style = MaterialTheme.typography.titleSmall)
                Text(list.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (enabled && rules != null) Pill(stringResource(R.string.rules_count, formatCompact(rules.toLong())), MaterialTheme.colorScheme.primary)
                    if (list.networkRules) Pill("Web rules", MaterialTheme.colorScheme.secondary)
                    Text(
                        if (updated == 0L) stringResource(R.string.list_not_downloaded) else DateUtils.getRelativeTimeSpanString(updated).toString(),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.extended.muted,
                    )
                }
            }
            if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_remove)) }
            Switch(checked = enabled, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun AddListDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    val valid = url.startsWith("https://") || url.startsWith("http://")
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Link, null) },
        title = { Text(stringResource(R.string.add_list_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.add_list_body), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = url, onValueChange = { url = it.trim() }, singleLine = true, label = { Text("URL") })
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.add_list_name)) })
            }
        },
        confirmButton = { Button(enabled = valid, onClick = { onAdd(name, url) }) { Text(stringResource(R.string.action_add)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
