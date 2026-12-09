package com.adsdown.app.vpn

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.adsdown.app.MainActivity
import com.adsdown.app.R
import com.adsdown.app.Graph

/** Quick Settings tile that toggles protection. Opens the app when VPN consent is still needed. */
class ProtectionTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        if (VpnState.running.value) {
            BlockerVpnService.stop(this)
        } else if (!Graph.settings.vpnDisclosureAccepted) {
            openApp()
        } else if (VpnService.prepare(this) == null) {
            BlockerVpnService.start(this)
        } else {
            openApp()
            return
        }
        qsTile?.apply {
            state = if (VpnState.running.value) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            updateTile()
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val on = VpnState.running.value
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.subtitle = getString(if (on) R.string.tile_on else R.string.tile_off)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_shield)
        tile.updateTile()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
