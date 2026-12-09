package com.adsdown.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.adsdown.app.Graph

/** Restores protection after reboot or app update if it was on and VPN consent is still granted. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val settings = Graph.settings
        if (settings.vpnDisclosureAccepted && settings.startOnBoot && settings.protectionWanted && VpnService.prepare(context) == null) {
            BlockerVpnService.start(context)
        }
    }
}
