package com.adblockvpn.app.data

enum class DnsProtocol(val label: String) { DOH("DoH"), DOT("DoT"), PLAIN("Plain") }

/** An upstream resolver choice. [specs] use the core's upstream syntax (`https://…|ip,ip`, `tls://…`, `ip`). */
data class DnsServer(
    val id: String,
    val name: String,
    val description: String,
    val protocol: DnsProtocol,
    val specs: List<String>,
)

object DnsServers {
    const val NETWORK_ID = "network"
    const val CUSTOM_ID = "custom"

    val CATALOG = listOf(
        DnsServer(
            "cloudflare_doh", "Cloudflare", "Fast and private, no filtering", DnsProtocol.DOH,
            listOf("https://cloudflare-dns.com/dns-query|1.1.1.1,1.0.0.1"),
        ),
        DnsServer(
            "cloudflare_security", "Cloudflare Security", "Also blocks malware and phishing", DnsProtocol.DOH,
            listOf("https://security.cloudflare-dns.com/dns-query|1.1.1.2,1.0.0.2"),
        ),
        DnsServer(
            "google_doh", "Google Public DNS", "Reliable, no filtering", DnsProtocol.DOH,
            listOf("https://dns.google/dns-query|8.8.8.8,8.8.4.4"),
        ),
        DnsServer(
            "quad9_doh", "Quad9", "Blocks malicious domains, Swiss privacy", DnsProtocol.DOH,
            listOf("https://dns.quad9.net/dns-query|9.9.9.9,149.112.112.112"),
        ),
        DnsServer(
            "adguard_doh", "AdGuard DNS", "Blocks ads and trackers server-side too", DnsProtocol.DOH,
            listOf("https://dns.adguard-dns.com/dns-query|94.140.14.14,94.140.15.15"),
        ),
        DnsServer(
            "adguard_unfiltered", "AdGuard DNS Unfiltered", "No filtering", DnsProtocol.DOH,
            listOf("https://unfiltered.adguard-dns.com/dns-query|94.140.14.140,94.140.14.141"),
        ),
        DnsServer("cloudflare_dot", "Cloudflare (TLS)", "DNS-over-TLS", DnsProtocol.DOT, listOf("tls://1.1.1.1", "tls://1.0.0.1")),
        DnsServer("quad9_dot", "Quad9 (TLS)", "DNS-over-TLS, blocks malware", DnsProtocol.DOT, listOf("tls://dns.quad9.net|9.9.9.9,149.112.112.112")),
        DnsServer("cloudflare_plain", "Cloudflare (plain)", "Unencrypted, lowest latency", DnsProtocol.PLAIN, listOf("1.1.1.1", "1.0.0.1")),
        DnsServer("google_plain", "Google (plain)", "Unencrypted", DnsProtocol.PLAIN, listOf("8.8.8.8", "8.8.4.4")),
        DnsServer(NETWORK_ID, "Network default", "Your router or carrier, unencrypted", DnsProtocol.PLAIN, emptyList()),
    )

    fun byId(id: String): DnsServer? = CATALOG.firstOrNull { it.id == id }

    fun protocolOf(spec: String) = when {
        spec.startsWith("https://") -> DnsProtocol.DOH
        spec.startsWith("tls://") -> DnsProtocol.DOT
        else -> DnsProtocol.PLAIN
    }
}
