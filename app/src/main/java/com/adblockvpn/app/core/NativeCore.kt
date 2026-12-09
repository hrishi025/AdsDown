package com.adblockvpn.app.core

import android.net.ConnectivityManager
import java.net.InetAddress
import java.net.InetSocketAddress

/** JNI bridge to the Rust core in `core/` (libadblockcore.so). Use through [CoreSession]. */
object NativeCore {
    init {
        System.loadLibrary("adblockcore")
    }

    @Volatile
    private var connectivity: ConnectivityManager? = null

    fun init(connectivity: ConnectivityManager) {
        this.connectivity = connectivity
    }

    /**
     * Starts the packet engine on a detached VPN interface descriptor with a JSON engine config.
     * The core takes ownership of [tunFd] and closes it on [stop].
     * Returns an opaque handle, or 0 if the engine could not start.
     */
    external fun start(tunFd: Int, configJson: String): Long

    /** Replaces the active rules. Returns `{"rules":N,"lists":{name:count}}`, or null on error. */
    external fun loadFilters(handle: Long, names: Array<String>, paths: Array<String>): String?

    /** Per-app firewall (by UID), the list of apps whose traffic is not filtered, and apps allowed to use QUIC. */
    external fun setAppRules(handle: Long, blockWifi: IntArray, blockMobile: IntArray, unfiltered: IntArray, allowQuic: IntArray, onMobile: Boolean)

    /** Load network (URL) rules for HTTP filtering. Returns JSON {"network": N}. */
    external fun loadNetwork(handle: Long, names: Array<String>, paths: Array<String>): String?

    /** Generate a CA certificate for HTTPS filtering. Returns JSON {"cert": pem, "key": pkcs8_b64}. */
    external fun generateCa(): String?

    /** Start the MITM proxy with the CA credentials. Returns 1 on success. */
    external fun startProxy(handle: Long, caKeyB64: String, caCertPem: String, safeBrowsing: Boolean): Int

    /** JSON snapshot of counters plus log events newer than [sinceSeq]. */
    external fun stats(handle: Long, sinceSeq: Long): String?

    /** Blocking: resolves example.com through [spec]; latency in ms or -1. Works without a running engine. */
    external fun probeUpstream(spec: String, bootstrap: Array<String>): Long

    /** Stops the engine started with [start] and releases all its resources. */
    external fun stop(handle: Long)

    /** Called from native engine threads to attribute a connection to an app. */
    @JvmStatic
    fun ownerUid(protocol: Int, localIp: ByteArray, localPort: Int, remoteIp: ByteArray, remotePort: Int): Int = runCatching {
        connectivity?.getConnectionOwnerUid(
            protocol,
            InetSocketAddress(InetAddress.getByAddress(localIp), localPort),
            InetSocketAddress(InetAddress.getByAddress(remoteIp), remotePort),
        ) ?: -1
    }.getOrDefault(-1)
}
