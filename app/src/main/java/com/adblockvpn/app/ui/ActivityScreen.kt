package com.adblockvpn.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.Graph
import com.adblockvpn.app.R
import com.adblockvpn.app.core.CoreSession
import com.adblockvpn.app.core.LogEvent
import com.adblockvpn.app.ui.components.AppIcon
import com.adblockvpn.app.ui.components.EmptyState
import com.adblockvpn.app.ui.components.LiveDot
import com.adblockvpn.app.ui.components.Pill
import com.adblockvpn.app.ui.theme.extended
import com.adblockvpn.app.vpn.BlockerVpnService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun kindLabel(e: LogEvent) = when (e.kind) {
    "dns" -> "DNS · " + when (e.qtype) {
        1 -> "A"
        28 -> "AAAA"
        65 -> "HTTPS"
        5 -> "CNAME"
        else -> "type ${e.qtype}"
    }
    "https" -> "HTTPS · SNI"
    else -> "HTTP · Host"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(running: Boolean) {
    val snapshot by CoreSession.snapshot.collectAsState()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<LogEvent?>(null) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val ext = MaterialTheme.extended
    val apps = Graph.apps

    val shown = remember(snapshot.events, filter, query) {
        val q = query.trim()
        snapshot.events.filter { e ->
            (filter == 0 || (filter == 1) == e.blocked) && (q.isEmpty() || e.host.contains(q, true) || apps.label(e.uid).contains(q, true))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_activity), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            if (running) {
                LiveDot(ext.allowed)
                Text(stringResource(R.string.live), style = MaterialTheme.typography.labelMedium, color = ext.allowed, modifier = Modifier.padding(start = 6.dp))
            }
        }
        TextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(stringResource(R.string.search_hint)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, null) } },
            shape = RoundedCornerShape(18.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        )
        val labels = listOf(R.string.filter_all, R.string.filter_blocked, R.string.filter_allowed)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            labels.forEachIndexed { i, label ->
                SegmentedButton(selected = filter == i, onClick = { filter = i }, shape = SegmentedButtonDefaults.itemShape(i, labels.size)) {
                    Text(stringResource(label))
                }
            }
        }
        if (shown.isEmpty()) {
            EmptyState(
                Icons.Rounded.ReceiptLong,
                stringResource(if (running) R.string.log_empty_title else R.string.log_off_title),
                stringResource(if (running) R.string.log_empty_body else R.string.log_off_body),
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 16.dp)) {
            items(shown, key = { it.seq }) { e ->
                EventRow(e, timeFormat.format(Date(e.time)), Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) { selected = e }
            }
        }
    }

    selected?.let { e -> EventSheet(e, timeFormat.format(Date(e.time))) { selected = null } }
}

@Composable
private fun EventRow(e: LogEvent, time: String, modifier: Modifier, onClick: () -> Unit) {
    val ext = MaterialTheme.extended
    val label = remember(e.uid) { Graph.apps.label(e.uid) }
    val icon = remember(e.uid) { Graph.apps.iconForUid(e.uid) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            AppIcon(icon, label, 40.dp)
            Box(
                Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.background).padding(2.dp)
                    .clip(CircleShape).background(if (e.blocked) ext.blocked else ext.allowed),
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(e.host, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$label · ${kindLabel(e)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Pill(stringResource(if (e.blocked) R.string.label_blocked else R.string.label_allowed), if (e.blocked) ext.blocked else ext.muted)
            Spacer(Modifier.height(4.dp))
            Text(time, style = MaterialTheme.typography.labelSmall, color = ext.muted)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventSheet(e: LogEvent, time: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val ext = MaterialTheme.extended
    val label = remember(e.uid) { Graph.apps.label(e.uid) }
    val icon = remember(e.uid) { Graph.apps.iconForUid(e.uid) }
    fun save(block: Boolean) {
        Graph.filters.setUserRule(e.host, block)
        BlockerVpnService.reloadFilters(context)
        Toast.makeText(context, context.getString(if (block) R.string.rule_blocked else R.string.rule_allowed, e.host), Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (e.blocked) Icons.Rounded.Block else Icons.Rounded.CheckCircle, null,
                    tint = if (e.blocked) ext.blocked else ext.allowed, modifier = Modifier.size(28.dp),
                )
                Text(
                    stringResource(if (e.blocked) R.string.sheet_blocked else R.string.sheet_allowed),
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 10.dp).weight(1f),
                    color = if (e.blocked) ext.blocked else ext.allowed,
                )
                IconButton(onClick = { copy(context, e.host) }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.action_copy)) }
            }
            Text(e.host, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(icon, label, 32.dp)
                Spacer(Modifier.width(10.dp))
                Text(label, style = MaterialTheme.typography.bodyLarge)
            }
            DetailLine(stringResource(R.string.detail_time), time)
            DetailLine(stringResource(R.string.detail_type), kindLabel(e))
            if (e.list.isNotEmpty()) DetailLine(stringResource(if (e.blocked) R.string.detail_blocked_by else R.string.detail_allowed_by), e.list)
            if (e.via.isNotEmpty()) DetailLine(stringResource(R.string.detail_cname), stringResource(R.string.detail_cname_value, e.via))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { save(false) }, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.action_allow_domain), Modifier.padding(start = 8.dp))
                }
                Button(
                    onClick = { save(true) }, modifier = Modifier.weight(1f).height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ext.blocked, contentColor = Color.White),
                ) {
                    Icon(Icons.Rounded.Block, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.action_block_domain), Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("domain", text))
    Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
}
