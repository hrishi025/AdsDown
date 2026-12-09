//! Upstream DNS transports: plain DNS (UDP, TCP on truncation), DNS-over-TLS (RFC 7858) and
//! DNS-over-HTTPS over HTTP/2 (RFC 8484). Encrypted connections are kept open and reused.
//!
//! Upstream specs:
//! - `1.1.1.1`, `1.1.1.1:53`, `[2606:4700::1111]:53` — plain DNS
//! - `tls://dns.google`, `tls://1.1.1.1:853` — DNS-over-TLS
//! - `https://dns.google/dns-query` — DNS-over-HTTPS
//! - an optional `|ip,ip` suffix pins the server addresses so no bootstrap lookup is needed.

use std::io;
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex as StdMutex};
use std::time::{Duration, Instant};

use bytes::Bytes;
use h2::client::SendRequest;
use rustls::ClientConfig;
use rustls::pki_types::ServerName;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio::sync::Mutex;
use tokio::time::timeout;
use tokio_rustls::TlsConnector;
use tokio_rustls::client::TlsStream;

use crate::dns;

const QUERY_TIMEOUT: Duration = Duration::from_secs(4);
const CONNECT_TIMEOUT: Duration = Duration::from_secs(5);
const MAX_IDLE_TLS: usize = 4;

enum Transport {
    Plain,
    Tls,
    Https { path: String },
}

pub struct Upstream {
    spec: String,
    transport: Transport,
    host: String,
    port: u16,
    addrs: Mutex<Vec<SocketAddr>>,
    h2: Mutex<Option<SendRequest<Bytes>>>,
    idle_tls: StdMutex<Vec<TlsStream<TcpStream>>>,
}

fn parse_host_port(authority: &str, default_port: u16) -> Option<(String, u16)> {
    if let Ok(addr) = authority.parse::<SocketAddr>() {
        return Some((addr.ip().to_string(), addr.port()));
    }
    if let Ok(ip) = authority.trim_matches(['[', ']']).parse::<IpAddr>() {
        return Some((ip.to_string(), default_port));
    }
    match authority.rsplit_once(':') {
        Some((host, port)) => Some((host.to_string(), port.parse().ok()?)),
        None if !authority.is_empty() => Some((authority.to_string(), default_port)),
        None => None,
    }
}

impl Upstream {
    pub fn parse(spec: &str) -> Option<Self> {
        let spec = spec.trim();
        let (main, pinned) = match spec.split_once('|') {
            Some((m, p)) => (m, p.split(',').filter_map(|s| s.trim().parse::<IpAddr>().ok()).collect::<Vec<_>>()),
            None => (spec, Vec::new()),
        };
        let (transport, rest, default_port) = if let Some(rest) = main.strip_prefix("https://") {
            let (authority, path) = rest.split_once('/').map_or((rest, "/dns-query".to_string()), |(a, p)| (a, format!("/{p}")));
            (Transport::Https { path }, authority, 443)
        } else if let Some(rest) = main.strip_prefix("tls://") {
            (Transport::Tls, rest.trim_end_matches('/'), 853)
        } else {
            (Transport::Plain, main.strip_prefix("udp://").unwrap_or(main), 53)
        };
        let (host, port) = parse_host_port(rest, default_port)?;
        let mut addrs: Vec<SocketAddr> = pinned.into_iter().map(|ip| SocketAddr::new(ip, port)).collect();
        if let Ok(ip) = host.parse::<IpAddr>() {
            addrs.insert(0, SocketAddr::new(ip, port));
        } else if matches!(transport, Transport::Plain) {
            return None;
        }
        Some(Self {
            spec: spec.to_string(),
            transport,
            host,
            port,
            addrs: Mutex::new(addrs),
            h2: Mutex::new(None),
            idle_tls: StdMutex::new(Vec::new()),
        })
    }

    pub fn spec(&self) -> &str {
        &self.spec
    }

    async fn addrs(&self, bootstrap: &[SocketAddr]) -> io::Result<Vec<SocketAddr>> {
        let mut addrs = self.addrs.lock().await;
        if addrs.is_empty() {
            let mut resolved = Vec::new();
            for qtype in [dns::TYPE_A, dns::TYPE_AAAA] {
                if let Ok(reply) = plain_exchange(&dns::build_query(&self.host, qtype), bootstrap).await {
                    resolved.extend(dns::inspect_answer(&reply).map(|i| i.addresses).unwrap_or_default());
                }
            }
            if resolved.is_empty() {
                return Err(io::Error::new(io::ErrorKind::NotFound, format!("cannot bootstrap {}", self.host)));
            }
            resolved.sort_by_key(|ip| ip.is_ipv6());
            *addrs = resolved.into_iter().map(|ip| SocketAddr::new(ip, self.port)).collect();
            log::info!("bootstrapped {} -> {:?}", self.host, *addrs);
        }
        Ok(addrs.clone())
    }

    async fn connect_tls(&self, config: &Arc<ClientConfig>, bootstrap: &[SocketAddr]) -> io::Result<TlsStream<TcpStream>> {
        let name = ServerName::try_from(self.host.clone()).map_err(io::Error::other)?;
        let mut last = io::Error::from(io::ErrorKind::NotConnected);
        for addr in self.addrs(bootstrap).await? {
            let attempt = async {
                let tcp = TcpStream::connect(addr).await?;
                tcp.set_nodelay(true)?;
                TlsConnector::from(config.clone()).connect(name.clone(), tcp).await
            };
            match timeout(CONNECT_TIMEOUT, attempt).await {
                Ok(Ok(stream)) => return Ok(stream),
                Ok(Err(e)) => last = e,
                Err(_) => last = io::ErrorKind::TimedOut.into(),
            }
        }
        Err(last)
    }

    async fn exchange(&self, query: &[u8], ctx: &Resolver) -> io::Result<Vec<u8>> {
        match &self.transport {
            Transport::Plain => plain_exchange(query, &self.addrs(&ctx.bootstrap).await?).await,
            Transport::Tls => {
                let pooled = self.idle_tls.lock().unwrap_or_else(|e| e.into_inner()).pop();
                if let Some(stream) = pooled {
                    if let Ok(reply) = self.dot_query(stream, query).await {
                        return Ok(reply);
                    }
                }
                let stream = self.connect_tls(&ctx.dot_config, &ctx.bootstrap).await?;
                self.dot_query(stream, query).await
            }
            Transport::Https { path } => {
                if let Some(client) = self.cached_h2().await {
                    if let Ok(reply) = self.doh_query(client, path, query).await {
                        return Ok(reply);
                    }
                }
                let stream = self.connect_tls(&ctx.doh_config, &ctx.bootstrap).await?;
                let (client, connection) = h2::client::handshake(stream).await.map_err(io::Error::other)?;
                tokio::spawn(async move {
                    if let Err(e) = connection.await {
                        log::debug!("DoH connection closed: {e}");
                    }
                });
                *self.h2.lock().await = Some(client.clone());
                self.doh_query(client, path, query).await
            }
        }
    }

    async fn cached_h2(&self) -> Option<SendRequest<Bytes>> {
        self.h2.lock().await.clone()
    }

    async fn dot_query(&self, mut stream: TlsStream<TcpStream>, query: &[u8]) -> io::Result<Vec<u8>> {
        let mut framed = (query.len() as u16).to_be_bytes().to_vec();
        framed.extend_from_slice(query);
        stream.write_all(&framed).await?;
        loop {
            let len = stream.read_u16().await? as usize;
            let mut reply = vec![0u8; len];
            stream.read_exact(&mut reply).await?;
            if reply.len() >= 12 && reply[..2] == query[..2] {
                let mut idle = self.idle_tls.lock().unwrap_or_else(|e| e.into_inner());
                if idle.len() < MAX_IDLE_TLS {
                    idle.push(stream);
                }
                return Ok(reply);
            }
        }
    }

    async fn doh_query(&self, client: SendRequest<Bytes>, path: &str, query: &[u8]) -> io::Result<Vec<u8>> {
        let mut client = client.ready().await.map_err(io::Error::other)?;
        let request = http::Request::builder()
            .method("POST")
            .uri(format!("https://{}{path}", self.host))
            .header("content-type", "application/dns-message")
            .header("accept", "application/dns-message")
            .header("content-length", query.len())
            .body(())
            .map_err(io::Error::other)?;
        // RFC 8484 recommends ID 0 so responses are cacheable; the original ID is restored below.
        let mut body = query.to_vec();
        body[..2].copy_from_slice(&[0, 0]);
        let (response, mut send) = client.send_request(request, false).map_err(io::Error::other)?;
        send.send_data(Bytes::from(body), true).map_err(io::Error::other)?;
        let response = response.await.map_err(io::Error::other)?;
        if response.status() != http::StatusCode::OK {
            return Err(io::Error::other(format!("DoH status {}", response.status())));
        }
        let mut stream = response.into_body();
        let mut reply = Vec::new();
        while let Some(chunk) = stream.data().await {
            let chunk = chunk.map_err(io::Error::other)?;
            reply.extend_from_slice(&chunk);
            let _ = stream.flow_control().release_capacity(chunk.len());
        }
        if reply.len() < 12 {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "short DoH reply"));
        }
        reply[..2].copy_from_slice(&query[..2]);
        Ok(reply)
    }

    async fn invalidate(&self) {
        *self.h2.lock().await = None;
        self.idle_tls.lock().unwrap_or_else(|e| e.into_inner()).clear();
    }
}

/// Plain DNS to each address in order: UDP first, TCP when the answer is truncated.
pub async fn plain_exchange(query: &[u8], servers: &[SocketAddr]) -> io::Result<Vec<u8>> {
    let mut last = io::Error::new(io::ErrorKind::NotFound, "no DNS server");
    for &server in servers {
        let result = match timeout(Duration::from_millis(2500), dns::udp_exchange(query, server)).await {
            Ok(Ok(reply)) if reply[2] & 0x02 != 0 => timeout(Duration::from_millis(2500), dns::tcp_exchange(query, server)).await,
            other => other,
        };
        match result {
            Ok(Ok(reply)) => return Ok(reply),
            Ok(Err(e)) => last = e,
            Err(_) => last = io::ErrorKind::TimedOut.into(),
        }
    }
    Err(last)
}

fn tls_config(alpn: &[u8]) -> Arc<ClientConfig> {
    let roots = rustls::RootCertStore { roots: webpki_roots::TLS_SERVER_ROOTS.to_vec() };
    let mut config = ClientConfig::builder_with_provider(Arc::new(rustls::crypto::ring::default_provider()))
        .with_safe_default_protocol_versions()
        .expect("ring supports the default TLS versions")
        .with_root_certificates(roots)
        .with_no_client_auth();
    config.alpn_protocols = vec![alpn.to_vec()];
    Arc::new(config)
}

/// Ordered list of upstreams: the first that answers wins, later ones act as fallbacks.
pub struct Resolver {
    upstreams: Vec<Upstream>,
    bootstrap: Vec<SocketAddr>,
    doh_config: Arc<ClientConfig>,
    dot_config: Arc<ClientConfig>,
}

impl Resolver {
    pub fn new(specs: &[String], bootstrap: &[String]) -> Self {
        let upstreams: Vec<Upstream> = specs.iter().filter_map(|s| Upstream::parse(s).or_else(|| {
            log::warn!("ignoring invalid upstream {s:?}");
            None
        })).collect();
        let mut bootstrap: Vec<SocketAddr> = bootstrap.iter().filter_map(|s| Upstream::parse(s)).filter_map(|u| u.addrs.into_inner().first().copied()).collect();
        if bootstrap.is_empty() {
            bootstrap = vec!["1.1.1.1:53".parse().expect("valid"), "8.8.8.8:53".parse().expect("valid")];
        }
        Self { upstreams, bootstrap, doh_config: tls_config(b"h2"), dot_config: tls_config(b"dot") }
    }

    pub fn is_empty(&self) -> bool {
        self.upstreams.is_empty()
    }

    pub async fn resolve(&self, query: &[u8]) -> io::Result<Vec<u8>> {
        let mut last = io::Error::new(io::ErrorKind::NotFound, "no upstream DNS configured");
        for upstream in &self.upstreams {
            match timeout(QUERY_TIMEOUT, upstream.exchange(query, self)).await {
                Ok(Ok(reply)) => return Ok(reply),
                Ok(Err(e)) => {
                    log::debug!("upstream {} failed: {e}", upstream.spec);
                    upstream.invalidate().await;
                    last = e;
                }
                Err(_) => {
                    upstream.invalidate().await;
                    last = io::ErrorKind::TimedOut.into();
                }
            }
        }
        Err(last)
    }

    /// Measures one lookup through the first upstream; used by the settings screen.
    pub async fn probe(&self) -> io::Result<Duration> {
        let started = Instant::now();
        let reply = self.resolve(&dns::build_query("example.com", dns::TYPE_A)).await?;
        match dns::inspect_answer(&reply) {
            Some(info) if info.rcode == 0 => Ok(started.elapsed()),
            _ => Err(io::Error::other("bad answer")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_upstream_specs() {
        let plain = Upstream::parse("9.9.9.9").unwrap();
        assert!(matches!(plain.transport, Transport::Plain));
        assert_eq!(plain.addrs.into_inner(), vec!["9.9.9.9:53".parse::<SocketAddr>().unwrap()]);

        let doh = Upstream::parse("https://dns.google/dns-query|8.8.8.8,8.8.4.4").unwrap();
        assert!(matches!(&doh.transport, Transport::Https { path } if path == "/dns-query"));
        assert_eq!((doh.host.as_str(), doh.port), ("dns.google", 443));
        assert_eq!(doh.addrs.into_inner().len(), 2);

        let dot = Upstream::parse("tls://1.1.1.1").unwrap();
        assert!(matches!(dot.transport, Transport::Tls));
        assert_eq!(dot.addrs.into_inner(), vec!["1.1.1.1:853".parse::<SocketAddr>().unwrap()]);

        let custom_port = Upstream::parse("https://doh.example:8443/q").unwrap();
        assert_eq!((custom_port.port, custom_port.addrs.into_inner().len()), (8443, 0));

        assert!(Upstream::parse("dns.google").is_none());
    }
}
