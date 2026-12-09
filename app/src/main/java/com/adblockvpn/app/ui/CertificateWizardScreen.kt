package com.adblockvpn.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.Graph
import com.adblockvpn.app.data.CertificateManager
import com.adblockvpn.app.ui.components.GlassCard
import com.adblockvpn.app.ui.components.GlowIcon
import com.adblockvpn.app.ui.components.GradientText
import com.adblockvpn.app.ui.theme.extended
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Three steps: generate the CA, save it to Downloads, install it from system settings. Installation is detected automatically. */
@Composable
fun CertificateWizardScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val certs = Graph.certs
    val scope = rememberCoroutineScope()
    val ext = MaterialTheme.extended
    var hasCa by remember { mutableStateOf(certs.hasCa) }
    var saved by remember { mutableStateOf(false) }
    var installed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // The user installs in another app; poll the trust store so the screen updates on return.
    LaunchedEffect(hasCa) {
        while (hasCa) {
            installed = withContext(Dispatchers.IO) { certs.isInstalled() }
            if (installed) Graph.settings.httpsFilteringEnabled = true
            delay(1500)
        }
    }

    fun save() {
        certs.saveToDownloads().onSuccess { saved = true; error = null }.onFailure { error = "Could not save to Downloads: ${it.message}" }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text("HTTPS filtering", style = MaterialTheme.typography.titleLarge)
        }

        GlassCard(Modifier.fillMaxWidth(), tint = if (installed) ext.allowed else MaterialTheme.colorScheme.primary) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlowIcon(Icons.Rounded.VerifiedUser, if (installed) ext.allowed else MaterialTheme.colorScheme.primary, 48.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    GradientText(if (installed) "Certificate trusted" else "Set up your certificate", MaterialTheme.typography.titleLarge)
                    Text(
                        if (installed) "Browsers on this phone will accept AdsDown's filtered HTTPS connections."
                        else "A personal certificate made on this phone lets AdsDown filter HTTPS pages in browsers. Its private key is locked in Android Keystore and never leaves the device.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Step(1, "Create certificate", if (hasCa) "Created on this phone" else "Takes a second", done = hasCa) {
            if (!hasCa) Button(enabled = !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    val r = withContext(Dispatchers.IO) { certs.generate() }
                    busy = false
                    r.onSuccess { hasCa = true; save() }.onFailure { error = "Generation failed: ${it.message}" }
                }
            }) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary) else Text("Create")
            }
        }

        Step(2, "Save to Downloads", if (saved) "Saved as Downloads/${CertificateManager.FILE_NAME}" else "Android installs certificates only from a file", done = saved || installed, enabled = hasCa) {
            if (hasCa && !installed) OutlinedButton(onClick = { save() }) { Text(if (saved) "Save again" else "Save") }
        }

        Step(3, "Install in system settings", if (installed) "Installed and trusted" else "Choose \"CA certificate\", tap \"Install anyway\", then pick ${CertificateManager.FILE_NAME}", done = installed, enabled = saved || installed) {
            if (saved && !installed) Button(onClick = {
                if (!certs.openInstaller(context)) Toast.makeText(context, "Open Settings → Security → Install a certificate", Toast.LENGTH_LONG).show()
            }) { Text("Open installer") }
        }

        if (!installed && saved) GlassCard(Modifier.fillMaxWidth(), padding = 14.dp) {
            Text("If the installer doesn't open", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Settings → Password & security → System security → Credential storage → Install from storage → CA certificate → Install anyway → Downloads → ${CertificateManager.FILE_NAME}. This screen turns green by itself once it's installed.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

        if (installed) {
            GlassCard(Modifier.fillMaxWidth(), padding = 14.dp) {
                Text("Good to know", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "• Chrome, Edge, Brave, Samsung Internet and most browsers trust it automatically.\n" +
                        "• Firefox: Settings → About Firefox → tap the logo 5 times → Secret settings → \"Use third-party CA certificates\".\n" +
                        "• Banking, payment, government and Google account traffic is never decrypted.\n" +
                        "• Apps (not browsers) ignore user certificates on Android; they stay protected by DNS and connection blocking.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            TextButton(onClick = { certs.openTrustedCredentials(context) }) { Text("View in Trusted credentials") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Step(n: Int, title: String, body: String, done: Boolean, enabled: Boolean = true, action: @Composable () -> Unit) {
    val ext = MaterialTheme.extended
    val color = when { done -> ext.allowed; enabled -> MaterialTheme.colorScheme.primary; else -> ext.muted }
    GlassCard(Modifier.fillMaxWidth(), padding = 16.dp, tint = if (done) ext.allowed else Color.Transparent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                if (done) Icon(Icons.Rounded.Check, null, tint = color, modifier = Modifier.size(20.dp))
                else Text(n.toString(), color = color, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = if (enabled) Color.Unspecified else ext.muted)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            action()
        }
    }
}
