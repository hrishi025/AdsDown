//! Connection dispatcher: accepts flows from the user-space TCP/IP stack, applies the per-app
//! firewall and the filters, and relays allowed traffic to its real destination.
//!
//! - DNS (port 53, any destination, UDP and TCP) is answered locally: blocked names get the configured
//!   blocked answer, allowed ones go to the upstreams (plain / DoT / DoH), and CNAME chains are checked
//!   to unmask disguised trackers. Answers are cached with accurate TTLs and optionally served stale.
//! - TCP 443 / 80: the TLS SNI or HTTP Host is read before connecting, so blocked hosts never get a connection.
//! - QUIC (UDP 443) is optionally dropped so clients fall back to TCP, where the hostname is visible.
//! - DNS-over-TLS (TCP 853) is optionally dropped so apps fall back to plain DNS that we can filter.

use std::collections::HashSet;
use std::io;
use std::net::{Ipv4Addr, Ipv6Addr, SocketAddr};
use std::sync::{Arc, Mutex, RwLock};
use std::time::Duration;

use ipstack::{IpStack, IpStackConfig, IpStackStream, IpStackTcpStream, IpStackUdpStream, TcpConfig};
use serde::Deserialize;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};
use tokio::net::{TcpStream, UdpSocket};
use tokio::time::{Instant, timeout, timeout_at};

use crate::config;
use crate::dns::{self, BlockAnswer, Cached};
use crate::filter::{FilterSet, Verdict};
use crate::icmp;
use crate::rules::{NetworkSet, Request, RequestType};
use crate::sniff::{self, Sniffed};
use crate::stats::{Kind, Record, Stats};
use crate::upstream::Resolver;
use std::default::Default;

const CONNECT_TIMEOUT: Duration = Duration::from_secs(10);
const SNIFF_TIMEOUT: Duration = Duration::from_secs(3);
const TCP_IDLE_TIMEOUT: Duration = Duration::from_secs(15 * 60);
const UDP_IDLE_TIMEOUT: Duration = Duration::from_secs(60);
const MAX_DATAGRAM: usize = 65_535;
/// Firefox disables its built-in DNS-over-HTTPS when this canary name does not resolve.
const DOH_CANARY: &str = "use-application-dns.net";

pub const PROTO_TCP: i32 = 6;
pub const PROTO_UDP: i32 = 17;

/// Resolves the Android UID owning a connection (protocol, local, remote); -1 if unknown.
pub type UidLookup = Arc<dyn Fn(i32, SocketAddr, SocketAddr) -> i32 + Send + Sync>;

#[derive(Deserialize, Clone, Copy, Debug, Default, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum BlockingMode {
    #[default]
    Default,
    Refused,
    Nxdomain,
    Custom,
}

/// Engine settings, sent by the app as JSON.
#[derive(Deserialize, Debug)]
#[serde(rename_all = "camelCase", default)]
pub struct EngineConfig {
    pub mtu: u16,
    /// Upstreams in priority order; later entries are fallbacks.
    pub upstreams: Vec<String>,
    /// Plain DNS servers used to resolve the hostnames of encrypted upstreams.
    pub bootstrap: Vec<String>,
    pub block_quic: bool,
    pub block_dot: bool,
    pub block_ech: bool,
    pub blocking_mode: BlockingMode,
    pub custom_ipv4: Option<Ipv4Addr>,
    pub custom_ipv6: Option<Ipv6Addr>,
    pub blocked_ttl: u32,
    pub serve_stale: bool,
    pub stealth: StealthConfig,
    pub dns_rewrites: String,
    pub dnssec_mode: String,
    pub block_when_screen_off: bool,
    pub block_when_roaming: bool,
    /// Safe browsing: show warning page instead of blocking
    pub safe_browsing: bool,
}

/// Stealth mode settings.
#[derive(Deserialize, Debug, Default, Clone)]
#[serde(rename_all = "camelCase", default)]
pub struct StealthConfig {
    pub strip_tracking_params: bool,
    pub hide_search_queries: bool,
    pub trim_referrers: bool,
    pub remove_client_data: bool,
    pub add_dnt_header: bool,
    pub block_third_party_cookies: bool,
    pub block_webrtc: bool,
    pub block_push: bool,
    pub block_location: bool,
    pub anti_dpi: bool,
}

impl Default for EngineConfig {
    fn default() -> Self {
        Self {
            mtu: 1500,
            upstreams: vec!["1.1.1.1".into()],
            bootstrap: Vec::new(),
            block_quic: true,
            block_dot: true,
            block_ech: true,
            blocking_mode: BlockingMode::Default,
            custom_ipv4: None,
            custom_ipv6: None,
            blocked_ttl: 10,
            serve_stale: true,
            stealth: StealthConfig::default(),
            dns_rewrites: String::new(),
            dnssec_mode: "off".to_string(),
            block_when_screen_off: false,
            block_when_roaming: false,
            safe_browsing: false,
        }
    }
}

impl EngineConfig {
    fn block_answer(&self) -> BlockAnswer {
        match self.blocking_mode {
            BlockingMode::Default => BlockAnswer::Unspecified,
            BlockingMode::Refused => BlockAnswer::Refused,
            BlockingMode::Nxdomain => BlockAnswer::NxDomain,
            BlockingMode::Custom => BlockAnswer::Custom(
                self.custom_ipv4.unwrap_or(Ipv4Addr::UNSPECIFIED),
                self.custom_ipv6.unwrap_or(Ipv6Addr::UNSPECIFIED),
            ),
        }
    }
}

/// Per-app decisions made in the app's Apps screen.
#[derive(Default, Debug)]
pub struct AppRules {
    pub block_wifi: HashSet<i32>,
    pub block_mobile: HashSet<i32>,
    /// Apps whose traffic is relayed without filtering.
    pub bypass: HashSet<i32>,
    /// Apps allowed to use QUIC (HTTP/3) even when QUIC blocking is on.
    pub allow_quic: HashSet<i32>,
    pub on_mobile: bool,
}

impl AppRules {
    fn firewalled(&self, uid: i32) -> bool {
        if self.on_mobile { &self.block_mobile } else { &self.block_wifi }.contains(&uid)
    }

    fn quic_allowed(&self, uid: i32) -> bool {
        self.allow_quic.contains(&uid)
    }
}

pub struct Shared {
    pub config: EngineConfig,
    resolver: Resolver,
    pub filter: RwLock<Arc<FilterSet>>,
    pub network: RwLock<Arc<NetworkSet>>,
    pub apps: RwLock<AppRules>,
    pub stats: Stats,
    pub cache: Mutex<dns::Cache>,
    pub uid_lookup: Option<UidLookup>,
    pub proxy: RwLock<Option<Arc<crate::proxy::Proxy>>>,
    rewrites: Vec<(String, Ipv4Addr)>,
}

/// Public STUN servers browsers use to discover the device's real IP for WebRTC (Stealth mode).
const WEBRTC_STUN_DOMAINS: &[&str] = &[
    "stun.l.google.com",
    "stun1.l.google.com",
    "stun2.l.google.com",
    "stun3.l.google.com",
    "stun4.l.google.com",
    "stun.services.mozilla.com",
    "global.stun.twilio.com",
    "stun.cloudflare.com",
];

/// True if `name` is `domain` or a subdomain of it.
fn is_within(name: &str, domain: &str) -> bool {
    name == domain || (name.len() > domain.len() && name.ends_with(domain) && name.as_bytes()[name.len() - domain.len() - 1] == b'.')
}

/// Parses DNS rewrites: `domain=ipv4` entries separated by commas or new lines.
fn parse_dns_rewrites(rewrites: &str) -> Vec<(String, Ipv4Addr)> {
    rewrites
        .split([',', '\n'])
        .filter_map(|pair| {
            let (domain, ip) = pair.split_once('=')?;
            let domain = domain.trim().trim_end_matches('.').to_ascii_lowercase();
            (!domain.is_empty()).then_some(())?;
            Some((domain, ip.trim().parse().ok()?))
        })
        .collect()
}

/// What a flow's owning app is allowed to do.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Policy {
    Filter,
    Bypass,
    Firewalled,
}

impl Shared {
    pub fn new(config: EngineConfig, uid_lookup: Option<UidLookup>) -> Self {
        let resolver = Resolver::new(&config.upstreams, &config.bootstrap);
        let rewrites = parse_dns_rewrites(&config.dns_rewrites);
        Self {
            rewrites,
            config,
            resolver,
            filter: RwLock::new(Arc::new(FilterSet::default())),
            network: RwLock::new(Arc::new(NetworkSet::default())),
            apps: RwLock::new(AppRules::default()),
            stats: Stats::default(),
            cache: Mutex::new(dns::Cache::default()),
            uid_lookup,
            proxy: RwLock::new(None),
        }
    }

    pub fn set_proxy(&self, proxy: Option<Arc<crate::proxy::Proxy>>) {
        *self.proxy.write().unwrap_or_else(|e| e.into_inner()) = proxy;
    }

    pub fn filter(&self) -> Arc<FilterSet> {
        self.filter.read().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn set_filter(&self, filter: FilterSet) {
        *self.filter.write().unwrap_or_else(|e| e.into_inner()) = Arc::new(filter);
        self.cache.lock().unwrap_or_else(|e| e.into_inner()).clear();
    }

    pub fn set_network(&self, network: NetworkSet) {
        *self.network.write().unwrap_or_else(|e| e.into_inner()) = Arc::new(network);
    }

    pub fn network(&self) -> Arc<NetworkSet> {
        self.network.read().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn set_apps(&self, rules: AppRules) {
        *self.apps.write().unwrap_or_else(|e| e.into_inner()) = rules;
    }

    fn policy(&self, uid: i32) -> Policy {
        let apps = self.apps.read().unwrap_or_else(|e| e.into_inner());
        if apps.firewalled(uid) {
            Policy::Firewalled
        } else if apps.bypass.contains(&uid) {
            Policy::Bypass
        } else {
            Policy::Filter
        }
    }

    async fn owner_uid(&self, proto: i32, local: SocketAddr, remote: SocketAddr) -> i32 {
        let Some(lookup) = self.uid_lookup.clone() else { return -1 };
        tokio::task::spawn_blocking(move || lookup(proto, local, remote)).await.unwrap_or(-1)
    }

    fn cache_lock(&self) -> std::sync::MutexGuard<'_, dns::Cache> {
        self.cache.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Resolves upstream, checks CNAME targets, and caches. Returns the reply or the blocking CNAME.
    async fn resolve_checked(&self, query: &[u8], q: &dns::Question, check_cnames: bool) -> io::Result<Result<Vec<u8>, (String, u16)>> {
        let reply = self.resolver.resolve(query).await?;
        if let Some(info) = dns::inspect_answer(&reply) {
            if check_cnames {
                let filter = self.filter();
                if let Some((cname, list)) = info.cnames.iter().find_map(|c| match filter.check(c) {
                    Verdict::Blocked(list) => Some((c.clone(), list)),
                    _ => None,
                }) {
                    return Ok(Err((cname, list)));
                }
            }
            self.cache_lock().put(q, &reply, &info);
        }
        Ok(Ok(reply))
    }

    /// Answers one DNS query from an app.
    async fn answer_dns(self: &Arc<Self>, query: &[u8], uid: i32) -> Option<Vec<u8>> {
        let Some(q) = dns::parse_question(query) else {
            return self.resolver.resolve(query).await.ok();
        };
        // DNS rewrites: check if domain has a custom IP
        if let Some((_, ip)) = self.rewrites.iter().find(|(domain, _)| is_within(&q.name, domain)) {
            return Some(dns::custom_reply(query, &q, *ip));
        }
        let policy = self.policy(uid);
        if policy == Policy::Filter && self.config.stealth.block_webrtc && WEBRTC_STUN_DOMAINS.iter().any(|d| is_within(&q.name, d)) {
            self.stats.record(Record { host: &q.name, kind: Kind::Dns(q.qtype), blocked: true, list: "Stealth mode", via: "", uid });
            return Some(dns::blocked_reply(query, &q, self.config.block_answer(), self.config.blocked_ttl));
        }
        if policy == Policy::Firewalled {
            self.stats.firewall(uid);
            return Some(dns::empty_reply(query, &q, dns::RCODE_REFUSED));
        }
        if q.name == DOH_CANARY {
            return Some(dns::empty_reply(query, &q, dns::RCODE_NXDOMAIN));
        }
        let filter = self.filter();
        let filtering = policy == Policy::Filter;
        let log = |host: &str, blocked: bool, list: u16, via: &str| {
            if q.qtype != dns::TYPE_HTTPS || blocked {
                self.stats.record(Record { host, kind: Kind::Dns(q.qtype), blocked, list: filter.list_name(list), via, uid });
            }
        };
        let blocked_reply = || dns::blocked_reply(query, &q, self.config.block_answer(), self.config.blocked_ttl);
        match if filtering { filter.check(&q.name) } else { Verdict::None } {
            Verdict::Blocked(list) => {
                log(&q.name, true, list, "");
                return Some(blocked_reply());
            }
            Verdict::Allowed(list) => log(&q.name, false, list, ""),
            Verdict::None => log(&q.name, false, u16::MAX, ""),
        }
        // HTTPS/SVCB records carry Encrypted Client Hello keys, which would hide the hostname from SNI filtering.
        if q.qtype == dns::TYPE_HTTPS && self.config.block_ech && filtering {
            return Some(dns::empty_reply(query, &q, 0));
        }
        match self.cache_lock().get(&q, self.config.serve_stale) {
            Some(Cached::Fresh(reply)) => return Some(reply),
            Some(Cached::Stale(reply)) => {
                let shared = self.clone();
                let query = query.to_vec();
                tokio::spawn(async move {
                    if let Some(q) = dns::parse_question(&query) {
                        let _ = shared.resolve_checked(&query, &q, false).await;
                    }
                });
                return Some(reply);
            }
            None => {}
        }
        match self.resolve_checked(query, &q, filtering).await {
            Ok(Ok(reply)) => Some(reply),
            Ok(Err((cname, list))) => {
                self.stats.record(Record { host: &cname, kind: Kind::Dns(q.qtype), blocked: true, list: filter.list_name(list), via: &q.name, uid });
                Some(blocked_reply())
            }
            Err(e) => {
                log::debug!("dns {}: {e}", q.name);
                dns::servfail(query)
            }
        }
    }
}

pub async fn run<D>(device: D, shared: Arc<Shared>) -> io::Result<()>
where
    D: AsyncRead + AsyncWrite + Unpin + Send + 'static,
{
    let mut stack_config = IpStackConfig::default();
    stack_config.mtu(shared.config.mtu).map_err(io::Error::other)?;
    stack_config.udp_timeout(UDP_IDLE_TIMEOUT);
    let mut tcp_config = TcpConfig::default();
    tcp_config.timeout = TCP_IDLE_TIMEOUT;
    stack_config.with_tcp_config(tcp_config);

    let mut stack = IpStack::new(stack_config, device);
    log::info!("engine started, mtu {}", shared.config.mtu);
    loop {
        match stack.accept().await.map_err(io::Error::other)? {
            IpStackStream::Tcp(stream) => {
                let shared = shared.clone();
                tokio::spawn(async move {
                    let dst = stream.peer_addr();
                    if let Err(e) = handle_tcp(stream, &shared).await {
                        log::debug!("tcp {dst}: {e}");
                    }
                });
            }
            IpStackStream::Udp(stream) => {
                let shared = shared.clone();
                tokio::spawn(async move {
                    let dst = stream.peer_addr();
                    if let Err(e) = handle_udp(stream, &shared).await {
                        log::debug!("udp {dst}: {e}");
                    }
                });
            }
            IpStackStream::UnknownTransport(packet) => {
                if let Some(reply) = icmp::handle_icmp(packet.payload(), config::TUN_ADDRESS_V4, config::TUN_ADDRESS_V6) {
                    let _ = packet.send(reply);
                } else {
                    log::trace!("dropping {:?} packet to {}", packet.ip_protocol(), packet.dst_addr());
                }
            }
            IpStackStream::UnknownNetwork(_) => {}
        }
    }
}

async fn handle_tcp(mut inbound: IpStackTcpStream, shared: &Arc<Shared>) -> io::Result<()> {
    let (local, target) = (inbound.local_addr(), inbound.peer_addr());
    let uid = shared.owner_uid(PROTO_TCP, local, target).await;
    if target.port() == 53 {
        return dns_over_tcp(inbound, shared, uid).await;
    }
    let policy = shared.policy(uid);
    if policy == Policy::Firewalled {
        shared.stats.firewall(uid);
        return Ok(());
    }
    if target.port() == 853 && shared.config.block_dot && policy == Policy::Filter {
        return Ok(());
    }
    let mut head = Vec::new();
    let sniffer: Option<(fn(&[u8]) -> Sniffed, Kind)> = match target.port() {
        443 => Some((sniff::tls_sni, Kind::Https)),
        80 => Some((sniff::http_host, Kind::Http)),
        _ => None,
    };
    if let Some((sniffer, kind)) = sniffer {
        let deadline = Instant::now() + SNIFF_TIMEOUT;
        let mut chunk = [0u8; 4096];
        let host = loop {
            match timeout_at(deadline, inbound.read(&mut chunk)).await {
                Ok(Ok(0)) => return Ok(()),
                Ok(Ok(n)) => head.extend_from_slice(&chunk[..n]),
                Ok(Err(e)) => return Err(e),
                Err(_) => break None,
            }
            match sniffer(&head) {
                Sniffed::NeedMore => continue,
                Sniffed::Host(host) => break Some(host),
                Sniffed::NoHost => break None,
            }
        };
        if let Some(host) = host {
            let filter = shared.filter();
            let verdict = if policy == Policy::Filter { filter.check(&host) } else { Verdict::None };
            let list = match verdict {
                Verdict::Blocked(l) | Verdict::Allowed(l) => filter.list_name(l),
                Verdict::None => "",
            };
            shared.stats.record(Record { host: &host, kind, blocked: verdict.is_blocked(), list, via: "", uid });
            if verdict.is_blocked() {
                return Ok(());
            }
            // For HTTP (port 80), check network matcher
            if target.port() == 80 && policy == Policy::Filter {
                if let Some(url) = parse_http_url(&head, &host) {
                    let network = shared.network();
                    let request = Request {
                        url: url.clone(),
                        host: host.clone(),
                        etld1: host.clone(), // TODO: proper eTLD+1
                        source_host: String::new(),
                        source_etld1: String::new(),
                        kind: RequestType::Other,
                        method: "GET".to_string(),
                        third_party: false,
                        uid,
                    };
                    if let Some(m) = network.matches(&url, &request) {
                        if !m.exception {
                            shared.stats.record(Record { host: &host, kind: Kind::Http, blocked: true, list: "network", via: "", uid });
                            // Send 403 response
                            let response = b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n";
                            inbound.write_all(response).await?;
                            return Ok(());
                        }
                    }
                }
            }
        }
    }
    let mut outbound = timeout(CONNECT_TIMEOUT, TcpStream::connect(target))
        .await
        .map_err(|_| io::Error::from(io::ErrorKind::TimedOut))??;
    outbound.set_nodelay(true)?;
    if !head.is_empty() {
        outbound.write_all(&head).await?;
    }
    let mut inbound = Metered::new(inbound, shared, uid, true);
    inbound.pending = head.len() as u64;
    let mut outbound = Metered::new(outbound, shared, uid, false);
    let result = tokio::io::copy_bidirectional(&mut inbound, &mut outbound).await;
    let _ = outbound.inner.shutdown().await;
    let _ = inbound.inner.shutdown().await;
    result.map(|_| ())
}

/// Counts bytes read through a stream and reports them to the stats in batches, so long-lived
/// connections show up in data usage while they are still open.
struct Metered<'a, T> {
    inner: T,
    shared: &'a Shared,
    uid: i32,
    upload: bool,
    pending: u64,
}

impl<'a, T> Metered<'a, T> {
    const FLUSH_BYTES: u64 = 64 * 1024;

    fn new(inner: T, shared: &'a Shared, uid: i32, upload: bool) -> Self {
        Self { inner, shared, uid, upload, pending: 0 }
    }

    fn flush_stats(&mut self) {
        if self.pending > 0 {
            let (up, down) = if self.upload { (self.pending, 0) } else { (0, self.pending) };
            self.shared.stats.traffic(self.uid, up, down);
            self.pending = 0;
        }
    }
}

impl<T> Drop for Metered<'_, T> {
    fn drop(&mut self) {
        self.flush_stats();
    }
}

impl<T: AsyncRead + Unpin> AsyncRead for Metered<'_, T> {
    fn poll_read(mut self: std::pin::Pin<&mut Self>, cx: &mut std::task::Context<'_>, buf: &mut tokio::io::ReadBuf<'_>) -> std::task::Poll<io::Result<()>> {
        let before = buf.filled().len();
        let result = std::pin::Pin::new(&mut self.inner).poll_read(cx, buf);
        if let std::task::Poll::Ready(Ok(())) = result {
            self.pending += (buf.filled().len() - before) as u64;
            if self.pending >= Self::FLUSH_BYTES {
                self.flush_stats();
            }
        }
        result
    }
}

impl<T: AsyncWrite + Unpin> AsyncWrite for Metered<'_, T> {
    fn poll_write(mut self: std::pin::Pin<&mut Self>, cx: &mut std::task::Context<'_>, buf: &[u8]) -> std::task::Poll<io::Result<usize>> {
        std::pin::Pin::new(&mut self.inner).poll_write(cx, buf)
    }

    fn poll_flush(mut self: std::pin::Pin<&mut Self>, cx: &mut std::task::Context<'_>) -> std::task::Poll<io::Result<()>> {
        std::pin::Pin::new(&mut self.inner).poll_flush(cx)
    }

    fn poll_shutdown(mut self: std::pin::Pin<&mut Self>, cx: &mut std::task::Context<'_>) -> std::task::Poll<io::Result<()>> {
        std::pin::Pin::new(&mut self.inner).poll_shutdown(cx)
    }
}

async fn dns_over_tcp(mut inbound: IpStackTcpStream, shared: &Arc<Shared>, uid: i32) -> io::Result<()> {
    loop {
        let len = match inbound.read_u16().await {
            Ok(len) => len as usize,
            Err(e) if e.kind() == io::ErrorKind::UnexpectedEof => return Ok(()),
            Err(e) => return Err(e),
        };
        let mut query = vec![0u8; len];
        inbound.read_exact(&mut query).await?;
        let Some(reply) = shared.answer_dns(&query, uid).await else { return Ok(()) };
        let mut framed = (reply.len() as u16).to_be_bytes().to_vec();
        framed.extend_from_slice(&reply);
        inbound.write_all(&framed).await?;
    }
}

async fn handle_udp(mut inbound: IpStackUdpStream, shared: &Arc<Shared>) -> io::Result<()> {
    let (local, target) = (inbound.local_addr(), inbound.peer_addr());
    let uid = shared.owner_uid(PROTO_UDP, local, target).await;
    let mut from_app = vec![0u8; MAX_DATAGRAM];
    if target.port() == 53 {
        loop {
            let n = inbound.read(&mut from_app).await?;
            if n == 0 {
                return Ok(());
            }
            if let Some(reply) = shared.answer_dns(&from_app[..n], uid).await {
                inbound.write_all(&reply).await?;
            }
        }
    }
    let policy = shared.policy(uid);
    let swallow = match policy {
        Policy::Firewalled => {
            shared.stats.firewall(uid);
            true
        }
        Policy::Filter if target.port() == 443 && shared.config.block_quic && !shared.apps.read().unwrap().quic_allowed(uid) => {
            shared.stats.quic_dropped.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            true
        }
        _ => false,
    };
    if swallow {
        // Drain the flow until it idles out so the client gives up instead of retransmitting into new flows.
        while inbound.read(&mut from_app).await? > 0 {}
        return Ok(());
    }
    let bind: SocketAddr = if target.is_ipv4() { "0.0.0.0:0" } else { "[::]:0" }.parse().expect("valid bind address");
    let socket = UdpSocket::bind(bind).await?;
    socket.connect(target).await?;
    let mut from_net = vec![0u8; MAX_DATAGRAM];
    let (mut up, mut down) = (0u64, 0u64);
    let result: io::Result<()> = async {
        loop {
            tokio::select! {
                read = inbound.read(&mut from_app) => match read? {
                    0 => return Ok(()),
                    n => { socket.send(&from_app[..n]).await?; up += n as u64; }
                },
                received = socket.recv(&mut from_net) => {
                    let n = received?;
                    inbound.write_all(&from_net[..n]).await?;
                    down += n as u64;
                }
            }
            if up + down >= 64 * 1024 {
                shared.stats.traffic(uid, up, down);
                (up, down) = (0, 0);
            }
        }
    }
    .await;
    shared.stats.traffic(uid, up, down);
    result
}

/// Extracts the full URL from an HTTP request head (GET /path HTTP/1.1 ... Host: example.com).
fn parse_http_url(head: &[u8], host: &str) -> Option<String> {
    let head_str = std::str::from_utf8(head).ok()?;
    let first_line = head_str.lines().next()?;
    let parts: Vec<&str> = first_line.split_whitespace().collect();
    if parts.len() < 2 {
        return None;
    }
    let method = parts[0];
    let path = parts[1];
    if method == "GET" || method == "POST" || method == "HEAD" {
        Some(format!("http://{host}{path}"))
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::filter::FilterBuilder;

    fn query(name: &str, qtype: u16) -> Vec<u8> {
        dns::build_query(name, qtype)
    }

    #[test]
    fn rewrites_parse_and_match_subdomains_only() {
        let r = parse_dns_rewrites("nas.home=192.168.1.20\n Router.Lan. = 10.0.0.1 ,bad=999.1.1.1,noeq");
        assert_eq!(r, vec![("nas.home".into(), Ipv4Addr::new(192, 168, 1, 20)), ("router.lan".into(), Ipv4Addr::new(10, 0, 0, 1))]);
        assert!(is_within("nas.home", "nas.home"));
        assert!(is_within("a.nas.home", "nas.home"));
        assert!(!is_within("evilnas.home", "nas.home"));
        assert!(!is_within("home", "nas.home"));
    }

    fn shared_with(rules: &str, config: EngineConfig) -> Arc<Shared> {
        let shared = Shared::new(EngineConfig { upstreams: vec![], ..config }, None);
        let mut b = FilterBuilder::default();
        b.add_list("Test list", rules);
        shared.set_filter(b.build());
        Arc::new(shared)
    }

    #[test]
    fn config_parses_from_app_json() {
        let c: EngineConfig = serde_json::from_str(
            r#"{"mtu":1400,"upstreams":["https://dns.google/dns-query|8.8.8.8"],"blockingMode":"custom","customIpv4":"10.0.0.1","blockQuic":false}"#,
        )
        .unwrap();
        assert_eq!((c.mtu, c.blocking_mode, c.block_quic, c.block_ech), (1400, BlockingMode::Custom, false, true));
        assert_eq!(c.block_answer(), BlockAnswer::Custom(Ipv4Addr::new(10, 0, 0, 1), Ipv6Addr::UNSPECIFIED));
    }

    #[tokio::test]
    async fn blocked_name_is_answered_locally_and_logged() {
        let shared = shared_with("||ads.example.com^\n", EngineConfig::default());
        let reply = shared.answer_dns(&query("x.ads.example.com", dns::TYPE_A), 10123).await.unwrap();
        assert_eq!(&reply[reply.len() - 4..], &[0, 0, 0, 0]);
        assert_eq!(shared.stats.dns_blocked.load(std::sync::atomic::Ordering::Relaxed), 1);
        let json = shared.stats.to_json(0, 0);
        assert!(json.contains("\"host\":\"x.ads.example.com\"") && json.contains("\"list\":\"Test list\""));
        assert!(json.contains("\"uid\":10123"));
    }

    #[tokio::test]
    async fn refused_mode_and_firewall_and_bypass() {
        let shared = shared_with("||ads.example.com^\n", EngineConfig { blocking_mode: BlockingMode::Refused, ..Default::default() });
        let reply = shared.answer_dns(&query("ads.example.com", dns::TYPE_A), 1).await.unwrap();
        assert_eq!(reply[3] & 0x0F, dns::RCODE_REFUSED);

        shared.set_apps(AppRules { block_wifi: [7].into(), bypass: [8].into(), ..Default::default() });
        shared.answer_dns(&query("anything.com", dns::TYPE_A), 7).await.unwrap();
        assert_eq!(shared.stats.firewall_blocked.load(std::sync::atomic::Ordering::Relaxed), 1);
        // Bypassed app: not blocked; with no upstream configured the lookup fails with SERVFAIL.
        let bypassed = shared.answer_dns(&query("ads.example.com", dns::TYPE_A), 8).await.unwrap();
        assert_eq!(bypassed[3] & 0x0F, 2);
    }

    #[tokio::test]
    async fn ech_records_and_doh_canary_are_suppressed() {
        let shared = shared_with("", EngineConfig::default());
        let https = shared.answer_dns(&query("site.com", dns::TYPE_HTTPS), -1).await.unwrap();
        assert_eq!((https[3] & 0x0F, https[7]), (0, 0));
        let canary = shared.answer_dns(&query(DOH_CANARY, dns::TYPE_A), -1).await.unwrap();
        assert_eq!(canary[3] & 0x0F, dns::RCODE_NXDOMAIN);
    }
}
