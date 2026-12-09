package com.adblockvpn.app.vpn

/**
 * Addresses of the VPN interface. They must match the constants in `core/src/engine.rs`.
 * 198.18.0.0/15 is reserved for benchmarking (RFC 2544), so it never collides with real networks.
 */
object VpnConfig {
    const val MTU = 1500
    const val TUN_ADDRESS_V4 = "198.18.0.1"
    const val TUN_ADDRESS_V6 = "fd00:6a6b:1::1"
    const val VIRTUAL_DNS_V4 = "198.18.0.2"

    /** Destinations that never go through the VPN: local networks, link-local, multicast, reserved. */
    val EXCLUDED_ROUTES_V4 = listOf(
        "10.0.0.0" to 8,
        "100.64.0.0" to 10,
        "169.254.0.0" to 16,
        "172.16.0.0" to 12,
        "192.168.0.0" to 16,
        "224.0.0.0" to 4,
        "240.0.0.0" to 4,
    )

    val EXCLUDED_ROUTES_V6 = listOf(
        "fc00::" to 7,
        "fe80::" to 10,
        "ff00::" to 8,
    )

    /** Packages excluded by default unless the user removes them. */
    val DEFAULT_EXCLUDED_PACKAGES = listOf(
        "com.android.providers.downloads",
        "com.android.providers.downloads.ui",
        "com.coloros.providers.downloads.ui",
    )
}
