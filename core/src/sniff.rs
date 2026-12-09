//! Extracts the destination hostname from the first bytes a client sends:
//! the SNI of a TLS ClientHello (port 443) or the Host header of an HTTP request (port 80).

#[derive(Debug, PartialEq, Eq)]
pub enum Sniffed {
    NeedMore,
    Host(String),
    NoHost,
}

const MAX_TLS_RECORD: usize = 16_384 + 256;
const MAX_HTTP_HEADER: usize = 8_192;

struct Cursor<'a> {
    buf: &'a [u8],
}

impl<'a> Cursor<'a> {
    fn take(&mut self, n: usize) -> Option<&'a [u8]> {
        let (head, rest) = self.buf.split_at_checked(n)?;
        self.buf = rest;
        Some(head)
    }

    fn u8(&mut self) -> Option<usize> {
        self.take(1).map(|b| b[0] as usize)
    }

    fn u16(&mut self) -> Option<usize> {
        self.take(2).map(|b| u16::from_be_bytes([b[0], b[1]]) as usize)
    }

    fn vec8(&mut self) -> Option<&'a [u8]> {
        let n = self.u8()?;
        self.take(n)
    }

    fn vec16(&mut self) -> Option<&'a [u8]> {
        let n = self.u16()?;
        self.take(n)
    }
}

fn clean_host(raw: &[u8]) -> Option<String> {
    let host = std::str::from_utf8(raw).ok()?.trim().trim_end_matches('.').to_ascii_lowercase();
    (!host.is_empty() && host.parse::<std::net::IpAddr>().is_err()).then_some(host)
}

pub fn tls_sni(buf: &[u8]) -> Sniffed {
    if buf.len() < 5 {
        return Sniffed::NeedMore;
    }
    if buf[0] != 0x16 {
        return Sniffed::NoHost;
    }
    let record_len = u16::from_be_bytes([buf[3], buf[4]]) as usize;
    if record_len > MAX_TLS_RECORD {
        return Sniffed::NoHost;
    }
    if buf.len() < 5 + record_len {
        return Sniffed::NeedMore;
    }
    parse_client_hello(&buf[5..5 + record_len]).map_or(Sniffed::NoHost, Sniffed::Host)
}

fn parse_client_hello(handshake: &[u8]) -> Option<String> {
    let mut c = Cursor { buf: handshake };
    if c.u8()? != 1 {
        return None;
    }
    c.take(3)?; // handshake length; extensions are bounded by the record instead
    c.take(2 + 32)?; // client_version + random
    c.vec8()?; // session_id
    c.vec16()?; // cipher_suites
    c.vec8()?; // compression_methods
    let mut ext = Cursor { buf: c.vec16().or(Some(c.buf))? };
    while !ext.buf.is_empty() {
        let kind = ext.u16()?;
        let data = ext.vec16()?;
        if kind == 0 {
            let mut list = Cursor { buf: data };
            let mut names = Cursor { buf: list.vec16()? };
            while !names.buf.is_empty() {
                let name_type = names.u8()?;
                let name = names.vec16()?;
                if name_type == 0 {
                    return clean_host(name);
                }
            }
        }
    }
    None
}

pub fn http_host(buf: &[u8]) -> Sniffed {
    let method_len = buf.iter().take_while(|c| c.is_ascii_uppercase()).count();
    if method_len == buf.len() && buf.len() < 16 {
        return Sniffed::NeedMore;
    }
    if method_len == 0 || buf.get(method_len) != Some(&b' ') {
        return Sniffed::NoHost;
    }
    let mut lines = buf.split(|&c| c == b'\n').peekable();
    lines.next(); // request line
    while let Some(line) = lines.next() {
        if lines.peek().is_none() {
            break; // incomplete last line
        }
        let line = line.strip_suffix(b"\r").unwrap_or(line);
        if line.is_empty() {
            return Sniffed::NoHost;
        }
        if line.len() > 5 && line[..5].eq_ignore_ascii_case(b"host:") {
            let value = &line[5..];
            let host = match value.iter().rposition(|&c| c == b':') {
                Some(i) if !value.contains(&b']') || value[..i].ends_with(b"]") => &value[..i],
                _ => value,
            };
            return clean_host(host).map_or(Sniffed::NoHost, Sniffed::Host);
        }
    }
    if buf.len() >= MAX_HTTP_HEADER { Sniffed::NoHost } else { Sniffed::NeedMore }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn client_hello(host: &str) -> Vec<u8> {
        let name = host.as_bytes();
        let mut sni = Vec::new();
        sni.extend_from_slice(&((name.len() + 3) as u16).to_be_bytes());
        sni.push(0);
        sni.extend_from_slice(&(name.len() as u16).to_be_bytes());
        sni.extend_from_slice(name);
        let mut exts = vec![0x00, 0x0b, 0x00, 0x02, 0x01, 0x00]; // ec_point_formats first
        exts.extend_from_slice(&[0, 0]);
        exts.extend_from_slice(&(sni.len() as u16).to_be_bytes());
        exts.extend_from_slice(&sni);
        let mut body = vec![3, 3];
        body.extend_from_slice(&[7; 32]);
        body.push(0);
        body.extend_from_slice(&[0, 2, 0x13, 0x01, 1, 0]);
        body.extend_from_slice(&(exts.len() as u16).to_be_bytes());
        body.extend_from_slice(&exts);
        let mut hs = vec![1, 0, (body.len() >> 8) as u8, body.len() as u8];
        hs.extend_from_slice(&body);
        let mut rec = vec![0x16, 3, 1, (hs.len() >> 8) as u8, hs.len() as u8];
        rec.extend_from_slice(&hs);
        rec
    }

    #[test]
    fn reads_sni_even_when_split() {
        let hello = client_hello("Ads.Example.com");
        assert_eq!(tls_sni(&hello[..3]), Sniffed::NeedMore);
        assert_eq!(tls_sni(&hello[..hello.len() - 1]), Sniffed::NeedMore);
        assert_eq!(tls_sni(&hello), Sniffed::Host("ads.example.com".into()));
        assert_eq!(tls_sni(b"SSH-2.0-OpenSSH"), Sniffed::NoHost);
    }

    #[test]
    fn reads_http_host() {
        assert_eq!(http_host(b"GET / HTTP/1.1\r\nUser-Agent: x\r\nHost: Ads.com:8080\r\n\r\n"), Sniffed::Host("ads.com".into()));
        assert_eq!(http_host(b"GET / HTTP/1.1\r\nHost: tracker.net"), Sniffed::NeedMore);
        assert_eq!(http_host(b"GE"), Sniffed::NeedMore);
        assert_eq!(http_host(b"GET / HTTP/1.1\r\n\r\n"), Sniffed::NoHost);
        assert_eq!(http_host(b"\x16\x03\x01"), Sniffed::NoHost);
    }
}
