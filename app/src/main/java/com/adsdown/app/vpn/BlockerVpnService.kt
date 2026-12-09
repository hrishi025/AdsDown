package com.adsdown.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.adsdown.app.Graph
import com.adsdown.app.MainActivity
import com.adsdown.app.R
import com.adsdown.app.core.CoreSession
import com.adsdown.app.core.NativeCore
import com.adsdown.app.data.AppRule
import com.adsdown.app.data.FilterCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.text.NumberFormat

class BlockerVpnService : VpnService() {

    private var running = false
    private var routesIpv6 = false
    private var onMobile = false
    private var watchingNetwork = false
    private var pollJob: Job? = null
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settings get() = Graph.settings
    private val filters get() = Graph.filters

    // Our own app is excluded from the VPN, so its default network is the real underlying one.
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (!running || linkProperties.hasIpv6Internet() == routesIpv6) return
            Log.i(TAG, "IPv6 availability changed, rebuilding VPN")
            restartEngine()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val mobile = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            if (mobile != onMobile) {
                onMobile = mobile
                if (running) scope.launch { pushAppRules() }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!settings.vpnDisclosureAccepted && intent?.action != ACTION_STOP) {
            settings.protectionWanted = false
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                settings.protectionWanted = false
                shutdown()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> if (running) restartEngine()
            ACTION_RELOAD_FILTERS -> if (running) scope.launch { loadFilters(refresh = intent.getBooleanExtra(EXTRA_FORCE_UPDATE, false)) }
            ACTION_APP_RULES -> if (running) scope.launch { pushAppRules() }
        }
        settings.protectionWanted = true
        startInForeground()
        if (!watchingNetwork) {
            connectivity.registerDefaultNetworkCallback(networkCallback, Handler(Looper.getMainLooper()))
            watchingNetwork = true
        }
        if (!running && !startEngine()) shutdown()
        return START_STICKY
    }

    override fun onRevoke() {
        settings.protectionWanted = false
        shutdown()
    }

    override fun onDestroy() {
        stopWatchingNetwork()
        stopEngine()
        scope.cancel()
        super.onDestroy()
    }

    private fun restartEngine() {
        stopEngine()
        if (!startEngine()) shutdown()
    }

    private fun startEngine(): Boolean {
        NativeCore.init(connectivity)
        val stats = Graph.stats
        val statsDb = Graph.statsDb
        CoreSession.onDelta = { requests, blocked, apps ->
            stats.add(requests, blocked, apps)
            runCatching { statsDb.record(emptyList(), apps, onMobile) }.onFailure { Log.w(TAG, "stats bytes", it) }
        }
        CoreSession.onEvents = { events -> runCatching { statsDb.record(events, emptyMap(), onMobile) }.onFailure { Log.w(TAG, "stats events", it) } }
        val underlying = connectivity.getLinkProperties(connectivity.activeNetwork)
        onMobile = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        // Routing IPv6 on a network without IPv6 internet makes apps try IPv6 and fail instead of using IPv4.
        routesIpv6 = underlying?.hasIpv6Internet() == true
        val networkDns = underlying?.dnsServers.orEmpty().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(VpnConfig.MTU)
            .addAddress(VpnConfig.TUN_ADDRESS_V4, 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(VpnConfig.VIRTUAL_DNS_V4)
            .setBlocking(false)
            // The core's own sockets must bypass the VPN, otherwise relayed traffic loops back in.
            .addDisallowedApplication(packageName)
            .setConfigureIntent(mainActivityIntent())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        val excluded = settings.appsWith(AppRule.EXCLUDED).toMutableSet()
        if (settings.defaultExclusionsApplied) {
            VpnConfig.DEFAULT_EXCLUDED_PACKAGES.forEach { excluded.add(it) }
        }
        excluded.forEach { pkg ->
            try {
                builder.addDisallowedApplication(pkg)
            } catch (_: PackageManager.NameNotFoundException) {
                settings.setAppRule(pkg, AppRule.EXCLUDED, false)
            }
        }
        if (routesIpv6) builder.addAddress(VpnConfig.TUN_ADDRESS_V6, 128).addRoute("::", 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val excluded = VpnConfig.EXCLUDED_ROUTES_V4 + if (routesIpv6) VpnConfig.EXCLUDED_ROUTES_V6 else emptyList()
            excluded.forEach { (address, prefix) -> builder.excludeRoute(IpPrefix(InetAddress.getByName(address), prefix)) }
        }
        Log.i(TAG, "Starting VPN, IPv6 routed: $routesIpv6, mobile: $onMobile")
        val tun = builder.establish() ?: return false.also { Log.w(TAG, "VPN not prepared") }
        if (!CoreSession.start(tun.detachFd(), settings.engineConfig(VpnConfig.MTU, networkDns))) {
            Log.e(TAG, "Native core failed to start")
            return false
        }
        running = true
        VpnState.setRunning(true)
        TileService.requestListeningState(this, ComponentName(this, ProtectionTileService::class.java))
        scope.launch {
            pushAppRules()
            loadFilters(refresh = false)
            startProxyIfNeeded()
        }
        pollJob = scope.launch { pollLoop() }
        return true
    }

    private fun pushAppRules() {
        val uids = { rule: AppRule -> settings.appsWith(rule).mapNotNull(Graph.apps::uidOf) }
        CoreSession.setAppRules(uids(AppRule.BLOCK_WIFI), uids(AppRule.BLOCK_MOBILE), uids(AppRule.UNFILTERED), uids(AppRule.ALLOW_QUIC), onMobile)
    }

    /** Loads what is on disk immediately, then downloads missing or stale lists and reloads if needed. */
    private fun loadFilters(refresh: Boolean) {
        if (!refresh) CoreSession.loadFilters(filters.activeFiles())?.let(filters::saveCounts)
        if (filters.refresh(force = refresh) || refresh) {
            CoreSession.loadFilters(filters.activeFiles())?.let(filters::saveCounts)
        }
        // Load network rules for browser lists
        val browserFiles = filters.activeNetworkFiles()
        CoreSession.loadNetwork(browserFiles)?.let { filters.saveCounts(it, network = true) }
    }

    /** Hands the CA to the core so it is ready once HTTPS interception exists; nothing is decrypted yet. */
    private fun startProxyIfNeeded() {
        if (!settings.httpsFilteringEnabled) return
        val caKey = Graph.certs.privateKeyB64()
        val caCert = Graph.certs.certPem
        if (caKey != null && caCert != null) CoreSession.startProxy(caKey, caCert, settings.safeBrowsingEnabled)
        else Log.w(TAG, "HTTPS filtering enabled but the CA is not available")
    }

    private suspend fun pollLoop() {
        var ticks = 0
        while (scope.isActive && running) {
            runCatching { CoreSession.poll() }.onFailure { Log.w(TAG, "poll failed", it) }
            ticks++
            if (ticks % 5 == 0 && settings.liveNotification) notifications.notify(NOTIFICATION_ID, buildNotification())
            if (ticks % 30 == 0) {
                Graph.stats.flush()
                if (ticks % 3600 == 0) filters.refresh().takeIf { it }?.let { CoreSession.loadFilters(filters.activeFiles())?.let(filters::saveCounts) }
                if (ticks % 3600 == 30) {
                    runCatching { Graph.statsDb.maintain() }.onFailure { Log.w(TAG, "stats maintenance", it) }
                    Graph.trackers.refresh()
                }
            }
            delay(1000)
        }
    }

    private fun stopEngine() {
        running = false
        pollJob?.cancel()
        CoreSession.stop()
        Graph.stats.flush()
        VpnState.setRunning(false)
        TileService.requestListeningState(this, ComponentName(this, ProtectionTileService::class.java))
    }

    private fun stopWatchingNetwork() {
        if (watchingNetwork) {
            connectivity.unregisterNetworkCallback(networkCallback)
            watchingNetwork = false
        }
    }

    private fun shutdown() {
        stopWatchingNetwork()
        stopEngine()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val (requests, blocked) = Graph.stats.history.value.today()
        val nf = NumberFormat.getIntegerInstance()
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, BlockerVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text, nf.format(blocked), nf.format(requests)))
            .setContentIntent(mainActivityIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setColor(0xFF19C59A.toInt())
            .addAction(Notification.Action.Builder(null, getString(R.string.action_pause), stopIntent).build())
            .build()
    }

    private fun startInForeground() {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    private fun mainActivityIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "BlockerVpnService"
        private const val CHANNEL_ID = "protection"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_START = "com.adsdown.app.START"
        private const val ACTION_STOP = "com.adsdown.app.STOP"
        private const val ACTION_RESTART = "com.adsdown.app.RESTART"
        private const val ACTION_RELOAD_FILTERS = "com.adsdown.app.RELOAD_FILTERS"
        private const val ACTION_APP_RULES = "com.adsdown.app.APP_RULES"
        private const val EXTRA_FORCE_UPDATE = "force_update"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, BlockerVpnService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, BlockerVpnService::class.java).setAction(ACTION_STOP))
        }

        private fun sendIfRunning(context: Context, intent: Intent) {
            if (VpnState.running.value) context.startService(intent.setClass(context, BlockerVpnService::class.java))
        }

        /** Applies changed settings (DNS, exclusions, ...) by rebuilding the VPN; no-op when protection is off. */
        fun restart(context: Context) = sendIfRunning(context, Intent(ACTION_RESTART))

        /** Reloads rules after list or user-rule changes; [forceUpdate] re-downloads every enabled list first. */
        fun reloadFilters(context: Context, forceUpdate: Boolean = false) =
            sendIfRunning(context, Intent(ACTION_RELOAD_FILTERS).putExtra(EXTRA_FORCE_UPDATE, forceUpdate))

        /** Pushes changed firewall / unfiltered app rules to the running engine. */
        fun updateAppRules(context: Context) = sendIfRunning(context, Intent(ACTION_APP_RULES))

        private fun LinkProperties.hasIpv6Internet() =
            routes.any { it.isDefaultRoute && it.destination.address is Inet6Address }
    }
}
