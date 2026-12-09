//! VPN interface constants. Must match `VpnConfig.kt` in the app.

use std::net::{Ipv4Addr, Ipv6Addr};

pub const MTU: u16 = 1500;
pub const TUN_ADDRESS_V4: Ipv4Addr = Ipv4Addr::new(198, 18, 0, 1);
pub const TUN_ADDRESS_V6: Ipv6Addr = Ipv6Addr::new(0xfd00, 0x6a6b, 0x0001, 0, 0, 0, 0, 1);
pub const VIRTUAL_DNS_V4: Ipv4Addr = Ipv4Addr::new(198, 18, 0, 2);

/// Outbound proxy configuration.
#[derive(Debug, Clone, Default)]
pub struct OutboundProxy {
    /// Proxy type: "socks5", "http", or "https"
    pub proxy_type: String,
    /// Proxy address (e.g., "127.0.0.1:9050" for Orbot)
    pub address: String,
    /// Optional username for authentication
    pub username: Option<String>,
    /// Optional password for authentication
    pub password: Option<String>,
}
