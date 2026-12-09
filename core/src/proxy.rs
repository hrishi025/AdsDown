//! Local HTTP/HTTPS proxy for content inspection and modification.
//!
//! Intercepts HTTPS connections, generates leaf certificates signed by the CA,
//! decrypts traffic, applies rules, and re-encrypts to the real server.

use std::sync::Arc;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::net::TcpStream;
use rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs8KeyDer};
use rustls::ServerConfig;
use rustls::ClientConfig;
use rustls::RootCertStore;
use webpki_roots::TLS_SERVER_ROOTS;

/// HTML warning page for safe browsing
const WARNING_PAGE: &str = r#"<!DOCTYPE html>
<html>
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>AdsDown - Warning</title>
    <style>
        body {
            font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
            background: linear-gradient(135deg, #1a1a2e 0%, #16213e 100%);
            color: #fff;
            display: flex;
            align-items: center;
            justify-content: center;
            min-height: 100vh;
            margin: 0;
            padding: 20px;
        }
        .container {
            max-width: 500px;
            text-align: center;
            background: rgba(255,255,255,0.1);
            backdrop-filter: blur(10px);
            border-radius: 20px;
            padding: 40px;
            box-shadow: 0 8px 32px rgba(0,0,0,0.3);
        }
        .icon {
            font-size: 64px;
            margin-bottom: 20px;
        }
        h1 {
            margin: 0 0 20px 0;
            font-size: 28px;
        }
        p {
            margin: 0 0 30px 0;
            line-height: 1.6;
            opacity: 0.9;
        }
        .button {
            background: linear-gradient(135deg, #00d4ff 0%, #7b2cbf 100%);
            border: none;
            color: white;
            padding: 15px 40px;
            border-radius: 30px;
            font-size: 16px;
            cursor: pointer;
            transition: transform 0.2s;
        }
        .button:hover {
            transform: scale(1.05);
        }
    </style>
</head>
<body>
    <div class="container">
        <div class="icon">⚠️</div>
        <h1>Site Blocked</h1>
        <p>This site has been blocked by AdsDown to protect your privacy and security.</p>
        <button class="button" onclick="history.back()">Go Back</button>
    </div>
</body>
</html>"#;

pub struct Proxy {
    ca_key: Vec<u8>,
    ca_cert: Vec<u8>,
    enabled: Arc<std::sync::atomic::AtomicBool>,
    safe_browsing: Arc<std::sync::atomic::AtomicBool>,
}

impl Proxy {
    pub fn new(ca_key: Vec<u8>, ca_cert: Vec<u8>) -> Self {
        log::info!("Proxy created with CA credentials (key: {} bytes, cert: {} bytes)", ca_key.len(), ca_cert.len());
        Self {
            ca_key,
            ca_cert,
            enabled: Arc::new(std::sync::atomic::AtomicBool::new(false)),
            safe_browsing: Arc::new(std::sync::atomic::AtomicBool::new(false)),
        }
    }

    pub fn start(&self) {
        self.enabled.store(true, std::sync::atomic::Ordering::Relaxed);
    }

    pub fn stop(&self) {
        self.enabled.store(false, std::sync::atomic::Ordering::Relaxed);
    }

    pub fn set_safe_browsing(&self, enabled: bool) {
        self.safe_browsing.store(enabled, std::sync::atomic::Ordering::Relaxed);
    }

    /// Start the proxy on the given address.
    pub async fn run(&self, addr: &str) -> std::io::Result<()> {
        let listener = TcpListener::bind(addr).await?;
        log::info!("MITM proxy listening on {addr}");
        while self.enabled.load(std::sync::atomic::Ordering::Relaxed) {
            if let Ok((stream, _)) = listener.accept().await {
                let proxy = self.clone();
                tokio::spawn(async move {
                    if let Err(e) = proxy.handle_connection(stream).await {
                        log::warn!("proxy connection error: {e}");
                    }
                });
            }
        }
        Ok(())
    }

    async fn handle_connection(&self, mut stream: TcpStream) -> std::io::Result<()> {
        let mut buf = [0u8; 8192];
        let n = stream.read(&mut buf).await?;
        let request = String::from_utf8_lossy(&buf[..n]).to_string();

        // Check for HTTP CONNECT (HTTPS tunnel)
        let connect_target = request.lines().next().and_then(|l| l.strip_prefix("CONNECT ").map(|s| s.to_string()));
        if let Some(target) = connect_target {
            let host = target.split_whitespace().next().unwrap_or("").to_string();
            log::info!("proxy: HTTPS CONNECT to {}", host);

            // Send 200 Connection Established
            stream.write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n").await?;

            // Generate leaf certificate for this host
            let leaf_cert = match self.generate_leaf_cert(&host) {
                Ok(cert) => cert,
                Err(e) => {
                    log::error!("Failed to generate leaf cert for {}: {}", host, e);
                    return Ok(());
                }
            };

            // Set up TLS server config with leaf cert
            let server_config = match self.server_config(&leaf_cert) {
                Ok(config) => config,
                Err(e) => {
                    log::error!("Failed to create server config: {}", e);
                    return Ok(());
                }
            };

            // Accept TLS connection from client
            let tls_acceptor = tokio_rustls::TlsAcceptor::from(Arc::new(server_config));
            let tls_stream = match tls_acceptor.accept(stream).await {
                Ok(s) => s,
                Err(e) => {
                    log::warn!("TLS accept failed: {}", e);
                    return Ok(());
                }
            };

            // Connect to real server with TLS
            let (server_host, server_port) = host.split_once(':').unwrap_or((&host, "443"));
            let upstream = match TcpStream::connect(format!("{}:{}", server_host, server_port)).await {
                Ok(s) => s,
                Err(e) => {
                    log::warn!("Failed to connect to upstream {}: {}", host, e);
                    return Ok(());
                }
            };

            let client_config = self.client_config();
            let tls_connector = tokio_rustls::TlsConnector::from(Arc::new(client_config));
            let server_name = rustls::pki_types::ServerName::try_from(host.clone())
                .unwrap_or_else(|_| rustls::pki_types::ServerName::try_from("localhost".to_string()).unwrap())
                .to_owned();
            let upstream_tls = match tls_connector.connect(server_name, upstream).await {
                Ok(s) => s,
                Err(e) => {
                    log::warn!("TLS connect to upstream failed: {}", e);
                    return Ok(());
                }
            };

            // Relay traffic between client and upstream
            let (mut client_read, mut client_write) = tokio::io::split(tls_stream);
            let (mut server_read, mut server_write) = tokio::io::split(upstream_tls);

            let client_to_server = tokio::spawn(async move {
                let mut buf = [0u8; 8192];
                loop {
                    match client_read.read(&mut buf).await {
                        Ok(0) => break,
                        Ok(n) => {
                            if server_write.write_all(&buf[..n]).await.is_err() {
                                break;
                            }
                        }
                        Err(_) => break,
                    }
                }
            });

            let server_to_client = tokio::spawn(async move {
                let mut buf = [0u8; 8192];
                let mut response_buffer = Vec::new();
                let mut headers_parsed = false;
                let mut is_html = false;
                const MAX_BUFFER: usize = 100_000; // Limit buffer to 100KB

                loop {
                    match server_read.read(&mut buf).await {
                        Ok(0) => break,
                        Ok(n) => {
                            if !headers_parsed {
                                response_buffer.extend_from_slice(&buf[..n]);

                                // Check if we have complete headers
                                if let Some(header_end) = response_buffer.windows(4).position(|w| w == b"\r\n\r\n") {
                                    headers_parsed = true;

                                    // Parse headers to detect HTML
                                    let headers_str = String::from_utf8_lossy(&response_buffer[..header_end]);
                                    for line in headers_str.lines() {
                                        if line.to_lowercase().starts_with("content-type:") {
                                            if line.to_lowercase().contains("text/html") {
                                                is_html = true;
                                            }
                                        }
                                    }

                                    // Send headers first
                                    if client_write.write_all(&response_buffer[..header_end + 4]).await.is_err() {
                                        break;
                                    }

                                    // If not HTML, send remaining body and continue
                                    if !is_html {
                                        if client_write.write_all(&response_buffer[header_end + 4..]).await.is_err() {
                                            break;
                                        }
                                        response_buffer.clear();
                                    } else {
                                        // Keep body for HTML modification
                                        let body_start = header_end + 4;
                                        response_buffer = response_buffer[body_start..].to_vec();
                                    }
                                }
                            } else if is_html {
                                // Accumulate HTML body
                                response_buffer.extend_from_slice(&buf[..n]);

                                // Check if we have enough to inject (after <head> or <body>)
                                if let Some(injection_pos) = find_injection_point(&response_buffer) {
                                    // Inject cosmetic filtering CSS and script
                                    let css_rules = generate_css_rules();
                                    let scriptlets = generate_scriptlets();
                                    let injection = format!(
                                        "<style>{}</style><script>(function(){{console.log('AdsDown: Cosmetic filtering active');{}}})()</script>",
                                        css_rules,
                                        scriptlets
                                    );
                                    let before = &response_buffer[..injection_pos];
                                    let after = &response_buffer[injection_pos..];

                                    if client_write.write_all(before).await.is_err() {
                                        break;
                                    }
                                    if client_write.write_all(injection.as_bytes()).await.is_err() {
                                        break;
                                    }
                                    if client_write.write_all(after).await.is_err() {
                                        break;
                                    }

                                    // Switch to simple relay mode for remaining data
                                    is_html = false;
                                } else if response_buffer.len() > MAX_BUFFER {
                                    // Buffer too large, just flush and switch to relay
                                    if client_write.write_all(&response_buffer).await.is_err() {
                                        break;
                                    }
                                    is_html = false;
                                    response_buffer.clear();
                                }
                            } else {
                                // Not HTML or already injected, just relay
                                if client_write.write_all(&buf[..n]).await.is_err() {
                                    break;
                                }
                            }
                        }
                        Err(_) => break,
                    }
                }

                // Flush any remaining data
                if !response_buffer.is_empty() {
                    let _ = client_write.write_all(&response_buffer).await;
                }
            });

            let _ = tokio::join!(client_to_server, server_to_client);
            return Ok(());
        }

        // Handle plain HTTP requests
        log::info!("proxy: HTTP request received");
        if self.safe_browsing.load(std::sync::atomic::Ordering::Relaxed) {
            // Return warning page for safe browsing
            let response = format!(
                "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: {}\r\n\r\n{}",
                WARNING_PAGE.len(),
                WARNING_PAGE
            );
            stream.write_all(response.as_bytes()).await?;
        } else {
            let response_body = "AdsDown: HTTP filtered";
            let response = format!(
                "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: {}\r\n\r\n{}",
                response_body.len(),
                response_body
            );
            stream.write_all(response.as_bytes()).await?;
        }

        Ok(())
    }

    fn generate_leaf_cert(&self, host: &str) -> Result<(CertificateDer<'static>, PrivateKeyDer<'static>), Box<dyn std::error::Error>> {
        use rcgen::{KeyPair, CertificateParams, DistinguishedName, DnType, Issuer};

        // Parse CA key and cert
        let ca_key = KeyPair::from_pem(&String::from_utf8(self.ca_key.clone())?)?;
        let ca_cert_pem = String::from_utf8(self.ca_cert.clone())?;

        // Create issuer from CA cert
        let issuer = Issuer::from_ca_cert_pem(&ca_cert_pem, ca_key)?;

        // Generate leaf key
        let leaf_key = KeyPair::generate()?;

        // Create leaf cert signed by CA
        let mut params = CertificateParams::new(vec![host.to_string()])?;
        params.not_before = time::OffsetDateTime::now_utc();
        params.not_after = time::OffsetDateTime::now_utc() + time::Duration::days(365);
        params.distinguished_name = DistinguishedName::new();
        params.distinguished_name.push(DnType::CommonName, host);

        let leaf_cert = params.signed_by(&leaf_key, &issuer)?;
        let leaf_der = leaf_cert.der().to_vec();

        Ok((
            CertificateDer::from(leaf_der),
            PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(leaf_key.serialize_der()))
        ))
    }

    fn server_config(&self, leaf_cert: &(CertificateDer<'static>, PrivateKeyDer<'static>)) -> Result<ServerConfig, Box<dyn std::error::Error>> {
        let config = ServerConfig::builder()
            .with_no_client_auth()
            .with_single_cert(vec![leaf_cert.0.clone()], leaf_cert.1.clone_key())?;
        Ok(config)
    }

    fn client_config(&self) -> ClientConfig {
        let mut root_store = RootCertStore::empty();
        root_store.extend(TLS_SERVER_ROOTS.iter().cloned());

        ClientConfig::builder()
            .with_root_certificates(root_store)
            .with_no_client_auth()
    }
}

/// Find the injection point in HTML (after <head> or at start of <body>)
fn find_injection_point(html: &[u8]) -> Option<usize> {
    let html_str = String::from_utf8_lossy(html);
    let html_lower = html_str.to_lowercase();

    // Try to inject after <head>
    if let Some(pos) = html_lower.find("<head>") {
        return Some(pos + 6);
    }

    // Try to inject at start of <body>
    if let Some(pos) = html_lower.find("<body") {
        // Find the closing > of the body tag
        if let Some(close_pos) = html_lower[pos..].find('>') {
            return Some(pos + close_pos + 1);
        }
    }

    // Fallback: inject at the very beginning
    Some(0)
}

/// Generate CSS rules for element hiding (placeholder - would be loaded from filter lists)
fn generate_css_rules() -> String {
    // Common ad selector patterns
    r#"
        .ad, .ads, .advertisement, .banner-ad, .google-ad, .ad-container { display: none !important; }
        iframe[src*="ads"], iframe[src*="banner"] { display: none !important; }
        div[id*="ad"], div[class*="ad"] { display: none !important; }
    "#.to_string()
}

/// Generate JavaScript scriptlets for blocking (placeholder - would be loaded from filter lists)
fn generate_scriptlets() -> String {
    // Common scriptlet patterns
    r#"
        // Block common ad scripts
        if (window.adsbygoogle) { window.adsbygoogle = undefined; }
        if (window.googletag) { window.googletag = undefined; }
    "#.to_string()
}

impl Clone for Proxy {
    fn clone(&self) -> Self {
        Self {
            ca_key: self.ca_key.clone(),
            ca_cert: self.ca_cert.clone(),
            enabled: self.enabled.clone(),
            safe_browsing: self.safe_browsing.clone(),
        }
    }
}
