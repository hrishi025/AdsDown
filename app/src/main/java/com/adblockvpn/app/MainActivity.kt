package com.adblockvpn.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.adblockvpn.app.ui.ActivityScreen
import com.adblockvpn.app.ui.AppsScreen
import com.adblockvpn.app.ui.CertificateWizardScreen
import com.adblockvpn.app.ui.DashboardScreen
import com.adblockvpn.app.ui.FiltersScreen
import com.adblockvpn.app.ui.SettingsScreen
import com.adblockvpn.app.ui.StatisticsScreen
import com.adblockvpn.app.ui.components.AuroraBackground
import com.adblockvpn.app.ui.components.FloatingNavBar
import com.adblockvpn.app.ui.components.NavDestination
import com.adblockvpn.app.ui.theme.AppTheme
import com.adblockvpn.app.vpn.BlockerVpnService
import com.adblockvpn.app.vpn.VpnState

class MainActivity : ComponentActivity() {

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) BlockerVpnService.start(this)
        else Toast.makeText(this, R.string.vpn_permission_denied, Toast.LENGTH_LONG).show()
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            val settingsVersion by Graph.settings.changes.collectAsState()
            val theme = remember(settingsVersion) { Graph.settings.theme }
            AppTheme(theme) {
                AppRoot(onToggle = { running -> if (running) BlockerVpnService.stop(this) else turnOn() })
            }
        }
    }

    private fun turnOn() {
        val consent = VpnService.prepare(this)
        if (consent != null) vpnPermission.launch(consent) else BlockerVpnService.start(this)
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    PROTECTION("Home", Icons.Rounded.Shield),
    STATISTICS("Stats", Icons.Rounded.Insights),
    ACTIVITY("Activity", Icons.AutoMirrored.Rounded.ReceiptLong),
    APPS("Apps", Icons.Rounded.Apps),
    FILTERS("Filters", Icons.Rounded.FilterAlt),
    SETTINGS("Settings", Icons.Rounded.Settings),
}

@Composable
private fun AppRoot(onToggle: (Boolean) -> Unit) {
    val running by VpnState.running.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var certWizardOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(certWizardOpen) { certWizardOpen = false }
    BackHandler(!certWizardOpen && tab != Tab.PROTECTION.ordinal) { tab = Tab.PROTECTION.ordinal }
    val openWizard = { certWizardOpen = true }
    AuroraBackground(Modifier.fillMaxSize(), intensity = if (tab == Tab.PROTECTION.ordinal) 1f else 0.6f) {
        AnimatedContent(
            targetState = if (certWizardOpen) -1 else tab,
            transitionSpec = { (fadeIn() + slideInVertically { it / 24 }) togetherWith fadeOut() },
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(bottom = 76.dp),
            label = "tab",
        ) { current ->
            if (current < 0) CertificateWizardScreen(onBack = { certWizardOpen = false })
            else when (Tab.entries[current]) {
                Tab.PROTECTION -> DashboardScreen(
                    running,
                    onToggle = { onToggle(running) },
                    onOpenActivity = { tab = Tab.ACTIVITY.ordinal },
                    onOpenStats = { tab = Tab.STATISTICS.ordinal },
                    onOpenApps = { tab = Tab.APPS.ordinal },
                    onOpenSettings = { tab = Tab.SETTINGS.ordinal },
                    onOpenFilters = { tab = Tab.FILTERS.ordinal },
                    onOpenCertWizard = openWizard,
                )
                Tab.STATISTICS -> StatisticsScreen()
                Tab.ACTIVITY -> ActivityScreen(running)
                Tab.APPS -> AppsScreen()
                Tab.FILTERS -> FiltersScreen(running)
                Tab.SETTINGS -> SettingsScreen(onOpenFilters = { tab = Tab.FILTERS.ordinal }, onOpenCertWizard = openWizard)
            }
        }
        FloatingNavBar(
            Tab.entries.map { NavDestination(it.label, it.icon) },
            selected = tab,
            onSelect = { certWizardOpen = false; tab = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
