package com.adsdown.app.data

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import java.util.concurrent.ConcurrentHashMap

data class AppInfo(val packageName: String, val uid: Int, val label: String, val system: Boolean)

/** Packages visible in the selected distribution flavor, plus label and icon lookup by UID. */
class AppRepository(context: Context) {
    private val pm = context.applicationContext.packageManager
    private val ownPackage = context.packageName
    private val labels = ConcurrentHashMap<Int, String>()
    private val icons = LruCache<String, Bitmap>(256)

    /** Slow (reads visible packages and permissions); call off the main thread. */
    fun networkApps(): List<AppInfo> =
        installedPackages()
            .filter { it.packageName != ownPackage && it.requestedPermissions?.contains(Manifest.permission.INTERNET) == true }
            .mapNotNull { info ->
                val app = info.applicationInfo ?: return@mapNotNull null
                AppInfo(info.packageName, app.uid, pm.getApplicationLabel(app).toString(), app.flags and ApplicationInfo.FLAG_SYSTEM != 0)
            }
            .sortedBy { it.label.lowercase() }

    private fun installedPackages(): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        }

    fun uidOf(packageName: String): Int? = runCatching { pm.getApplicationInfo(packageName, 0).uid }.getOrNull()

    fun packageOf(uid: Int): String? = pm.getPackagesForUid(uid)?.firstOrNull()

    fun label(uid: Int): String = labels.getOrPut(uid) {
        when {
            uid < 0 -> "Unknown app"
            uid == Process.ROOT_UID -> "Root"
            uid == Process.SYSTEM_UID -> "Android system"
            else -> {
                val packages = pm.getPackagesForUid(uid).orEmpty()
                val names = packages.mapNotNull { pkg -> runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull() }
                when {
                    names.size == 1 -> names.first()
                    names.isNotEmpty() -> names.first() + " +${names.size - 1}"
                    else -> pm.getNameForUid(uid) ?: "UID $uid"
                }
            }
        }
    }

    fun icon(packageName: String): Bitmap? = icons.get(packageName) ?: runCatching {
        pm.getApplicationIcon(packageName).toBitmap(96, 96).also { icons.put(packageName, it) }
    }.getOrNull()

    fun iconForUid(uid: Int): Bitmap? = packageOf(uid)?.let(::icon)
}
