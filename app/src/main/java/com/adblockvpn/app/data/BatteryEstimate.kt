package com.adblockvpn.app.data

import android.content.Context
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock

/**
 * Android does not let an app read its own battery attribution, so this estimates it from what we can measure:
 * CPU time of our process (engine + UI) and the device's battery capacity. Shown in the UI as an estimate.
 */
data class BatteryEstimate(val cpuMs: Long, val runMs: Long, val mAh: Double, val capacityMah: Double?, val percentPerDay: Double?) {
    companion object {
        /** Average draw of one busy mid-frequency core on a modern phone SoC, in mA. */
        private const val ACTIVE_CORE_MA = 120.0

        fun measure(context: Context): BatteryEstimate {
            val cpu = Process.getElapsedCpuTime()
            val run = (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()).coerceAtLeast(1)
            val mAh = cpu / 3_600_000.0 * ACTIVE_CORE_MA
            val bm = context.getSystemService(BatteryManager::class.java)
            val chargeUah = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 && it != Long.MIN_VALUE }
            val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 1..100 }
            val capacity = if (chargeUah != null && level != null) chargeUah / 1000.0 / (level / 100.0) else null
            val perDay = capacity?.let { mAh / it * 100.0 * (86_400_000.0 / run) }
            return BatteryEstimate(cpu, run, mAh, capacity, perDay)
        }
    }
}
