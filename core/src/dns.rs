//! Minimal DNS wire-format handling: parse questions, inspect and rewrite answers, synthesize
//! blocked replies, and a response cache with accurate TTLs and optional stale serving.

use std::collections::HashMap;
use std::io;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::time::{Duration, Instant};

use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpStream, UdpSocket};

pub const TYPE_A: u16 = 1;
pub const TYPE_CNAME: u16 = 5;
pub const TYPE_AAAA: u16 = 28;
const TYPE_OPT: u16 = 41;
pub const TYPE_HTTPS: u16 = 65;
const RCODE_SERVFAIL: u8 = 2;
pub const RCODE_NXDOMAIN: u8 = 3;
pub const RCODE_REFUSED: u8 = 5;
const MIN_CACHE_TTL: u32 = 10;
const MAX_CACHE_TTL: u32 = 86_400;
/// How long past expiry an answer may still be served while it is refreshed in the background.
const STALE_WINDOW: Duration = Duration::from_secs(24 * 3600);
const STALE_TTL: u32 = 10;
const MAX_CACHE_ENTRIES: usize = 10_000;

pub struct Question {
    pub id: u16,
    pub name: String,
    pub qtype: u16,
    /// Offset just past the first question, i.e. the header + question bytes to echo back.
    end: usize,
}

/// How blocked names are answered.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum BlockAnswer {
    /// 0.0.0.0 / :: for A / AAAA, empty NOERROR otherwise (what AdGuard calls "default").
    #[default]
    Unspecified,
    Refused,
    NxDomain,
    Custom(Ipv4Addr, Ipv6Addr),
}

fn u16_at(msg: &[u8], pos: usize) -> Option<u16> {
    Some(u16::from_be_bytes([*msg.get(pos)?, *msg.get(pos + 1)?]))
}

fn u32_at(msg: &[u8], pos: usize) -> Option<u32> {
    Some(u32::from_be_bytes(msg.get(pos..pos + 4)?.try_into().ok()?))
}

/// Reads a possibly compressed name at `pos`; returns it and the offset after it in the original position.
fn read_name(msg: &[u8], mut pos: usize) -> Option<(String, usize)> {
    let mut name = String::new();
    let mut end = None;
    for _ in 0..128 {
        let len = *msg.get(pos)? as usize;
        match len & 0xC0 {
            0xC0 => {
                end.get_or_insert(pos + 2);
                pos = ((len & 0x3F) << 8) | *msg.get(pos + 1)? as usize;
            }
            0 if len == 0 => return Some((name, end.unwrap_or(pos + 1))),
            0 => {
                let label = msg.get(pos + 1..pos + 1 + len)?;
                if !name.is_empty() {
                    name.push('.');
                }
                name.extend(label.iter().map(|&c| (c as char).to_ascii_lowercase()));
                pos += 1 + len;
            }
            _ => return None,
        }
    }
    None
}

pub fn parse_question(msg: &[u8]) -> Option<Question> {
    if u16_at(msg, 4)? == 0 || msg[2] & 0x80 != 0 {
        return None;
    }
    let (name, pos) = read_name(msg, 12)?;
    Some(Question { id: u16_at(msg, 0)?, name, qtype: u16_at(msg, pos)?, end: pos + 4 })
}

/// A recursive query for `name` (used to bootstrap encrypted upstreams and to probe them).
pub fn build_query(name: &str, qtype: u16) -> Vec<u8> {
    let id = (std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.subsec_nanos()).unwrap_or(0) & 0xFFFF) as u16;
    let mut m = id.to_be_bytes().to_vec();
    m.extend_from_slice(&[0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0]);
    for label in name.trim_end_matches('.').split('.') {
        m.push(label.len() as u8);
        m.extend_from_slice(label.as_bytes());
    }
    m.push(0);
    m.extend_from_slice(&qtype.to_be_bytes());
    m.extend_from_slice(&[0, 1]);
    m
}

fn reply_header(query: &[u8], q: &Question, rcode: u8, answers: u16) -> Vec<u8> {
    let mut out = Vec::with_capacity(q.end + 32);
    out.extend_from_slice(&query[..q.end]);
    out[2] = 0x80 | (query[2] & 0x79); // QR, keep opcode + RD
    out[3] = 0x80 | rcode; // RA
    out[4..12].copy_from_slice(&[0, 1, (answers >> 8) as u8, answers as u8, 0, 0, 0, 0]);
    out
}

pub fn blocked_reply(query: &[u8], q: &Question, mode: BlockAnswer, ttl: u32) -> Vec<u8> {
    let (v4, v6) = match mode {
        BlockAnswer::Refused => return reply_header(query, q, RCODE_REFUSED, 0),
        BlockAnswer::NxDomain => return reply_header(query, q, RCODE_NXDOMAIN, 0),
        BlockAnswer::Unspecified => (Ipv4Addr::UNSPECIFIED, Ipv6Addr::UNSPECIFIED),
        BlockAnswer::Custom(v4, v6) => (v4, v6),
    };
    let rdata = match q.qtype {
        TYPE_A => v4.octets().to_vec(),
        TYPE_AAAA => v6.octets().to_vec(),
        _ => return reply_header(query, q, 0, 0),
    };
    let mut out = reply_header(query, q, 0, 1);
    out.extend_from_slice(&[0xC0, 0x0C]);
    out.extend_from_slice(&q.qtype.to_be_bytes());
    out.extend_from_slice(&[0, 1]);
    out.extend_from_slice(&ttl.to_be_bytes());
    out.extend_from_slice(&(rdata.len() as u16).to_be_bytes());
    out.extend_from_slice(&rdata);
    out
}

pub fn empty_reply(query: &[u8], q: &Question, rcode: u8) -> Vec<u8> {
    reply_header(query, q, rcode, 0)
}

/// Reply with a custom IPv4 address (for DNS rewrites).
pub fn custom_reply(query: &[u8], q: &Question, ip: Ipv4Addr) -> Vec<u8> {
    let rdata = if q.qtype == TYPE_A { ip.octets().to_vec() } else { return reply_header(query, q, 0, 0) };
    let mut out = reply_header(query, q, 0, 1);
    out.extend_from_slice(&[0xC0, 0x0C]);
    out.extend_from_slice(&q.qtype.to_be_bytes());
    out.extend_from_slice(&[0, 1]);
    out.extend_from_slice(&300u32.to_be_bytes()); // 5 min TTL
    out.extend_from_slice(&(rdata.len() as u16).to_be_bytes());
    out.extend_from_slice(&rdata);
    out
}

pub fn servfail(query: &[u8]) -> Option<Vec<u8>> {
    parse_question(query).map(|q| reply_header(query, &q, RCODE_SERVFAIL, 0))
}

pub struct AnswerInfo {
    pub rcode: u8,
    pub truncated: bool,
    pub cnames: Vec<String>,
    pub addresses: Vec<IpAddr>,
    pub min_ttl: Option<u32>,
}

/// Visits every resource record after the question section: (section index, type, ttl offset, rdata range).
fn for_each_record(msg: &[u8], mut visit: impl FnMut(usize, u16, usize, std::ops::Range<usize>)) -> Option<()> {
    let qd = u16_at(msg, 4)?;
    let counts = [u16_at(msg, 6)?, u16_at(msg, 8)?, u16_at(msg, 10)?];
    let mut pos = 12;
    for _ in 0..qd {
        pos = read_name(msg, pos)?.1 + 4;
    }
    for (section, count) in counts.into_iter().enumerate() {
        for _ in 0..count {
            pos = read_name(msg, pos)?.1;
            let rtype = u16_at(msg, pos)?;
            let rdlen = u16_at(msg, pos + 8)? as usize;
            let rdata = pos + 10..pos + 10 + rdlen;
            if rdata.end > msg.len() {
                return None;
            }
            visit(section, rtype, pos + 4, rdata.clone());
            pos = rdata.end;
        }
    }
    Some(())
}

pub fn inspect_answer(msg: &[u8]) -> Option<AnswerInfo> {
    let mut info = AnswerInfo { rcode: *msg.get(3)? & 0x0F, truncated: msg[2] & 0x02 != 0, cnames: Vec::new(), addresses: Vec::new(), min_ttl: None };
    let mut cname_targets = Vec::new();
    for_each_record(msg, |section, rtype, ttl_at, rdata| {
        if section != 0 {
            return;
        }
        let ttl = u32_at(msg, ttl_at).unwrap_or(0);
        info.min_ttl = Some(info.min_ttl.map_or(ttl, |t: u32| t.min(ttl)));
        match (rtype, rdata.len()) {
            (TYPE_CNAME, _) => cname_targets.push(rdata.start),
            (TYPE_A, 4) => info.addresses.push(IpAddr::from(<[u8; 4]>::try_from(&msg[rdata]).expect("length checked"))),
            (TYPE_AAAA, 16) => info.addresses.push(IpAddr::from(<[u8; 16]>::try_from(&msg[rdata]).expect("length checked"))),
            _ => {}
        }
    })?;
    for start in cname_targets {
        info.cnames.push(read_name(msg, start)?.0);
    }
    Some(info)
}

/// Rewrites the TTL of every record except EDNS OPT.
pub fn rewrite_ttls(msg: &mut [u8], ttl: impl Fn(u32) -> u32) {
    let mut positions = Vec::new();
    let _ = for_each_record(msg, |_, rtype, ttl_at, _| {
        if rtype != TYPE_OPT {
            positions.push(ttl_at);
        }
    });
    for at in positions {
        let new = ttl(u32_at(msg, at).unwrap_or(0));
        msg[at..at + 4].copy_from_slice(&new.to_be_bytes());
    }
}

struct Entry {
    reply: Vec<u8>,
    stored: Instant,
    ttl: u32,
}

pub enum Cached {
    Fresh(Vec<u8>),
    /// Expired but usable; the caller should refresh it.
    Stale(Vec<u8>),
}

#[derive(Default)]
pub struct Cache {
    entries: HashMap<(String, u16), Entry>,
}

impl Cache {
    pub fn get(&mut self, q: &Question, serve_stale: bool) -> Option<Cached> {
        let key = (q.name.clone(), q.qtype);
        let entry = self.entries.get(&key)?;
        let age = entry.stored.elapsed();
        let fresh = age < Duration::from_secs(entry.ttl as u64);
        if !fresh && !(serve_stale && age < Duration::from_secs(entry.ttl as u64) + STALE_WINDOW) {
            self.entries.remove(&key);
            return None;
        }
        let mut reply = entry.reply.clone();
        reply[..2].copy_from_slice(&q.id.to_be_bytes());
        let elapsed = age.as_secs() as u32;
        if fresh {
            rewrite_ttls(&mut reply, |t| t.saturating_sub(elapsed).max(1));
            Some(Cached::Fresh(reply))
        } else {
            rewrite_ttls(&mut reply, |_| STALE_TTL);
            Some(Cached::Stale(reply))
        }
    }

    pub fn put(&mut self, q: &Question, reply: &[u8], info: &AnswerInfo) {
        if info.truncated || !(info.rcode == 0 || info.rcode == RCODE_NXDOMAIN) {
            return;
        }
        if self.entries.len() >= MAX_CACHE_ENTRIES {
            self.entries.retain(|_, e| e.stored.elapsed() < Duration::from_secs(e.ttl as u64));
            if self.entries.len() >= MAX_CACHE_ENTRIES {
                self.entries.clear();
            }
        }
        let ttl = info.min_ttl.unwrap_or(60).clamp(MIN_CACHE_TTL, MAX_CACHE_TTL);
        self.entries.insert((q.name.clone(), q.qtype), Entry { reply: reply.to_vec(), stored: Instant::now(), ttl });
    }

    pub fn clear(&mut self) {
        self.entries.clear();
    }
}

pub async fn udp_exchange(query: &[u8], server: SocketAddr) -> io::Result<Vec<u8>> {
    let bind: SocketAddr = if server.is_ipv4() { "0.0.0.0:0" } else { "[::]:0" }.parse().expect("valid bind address");
    let socket = UdpSocket::bind(bind).await?;
    socket.connect(server).await?;
    socket.send(query).await?;
    let mut buf = vec![0u8; 4096];
    loop {
        let n = socket.recv(&mut buf).await?;
        if n >= 12 && buf[..2] == query[..2] {
            buf.truncate(n);
            return Ok(buf);
        }
    }
}

pub async fn tcp_exchange(query: &[u8], server: SocketAddr) -> io::Result<Vec<u8>> {
    let mut stream = TcpStream::connect(server).await?;
    let mut framed = (query.len() as u16).to_be_bytes().to_vec();
    framed.extend_from_slice(query);
    stream.write_all(&framed).await?;
    let len = stream.read_u16().await? as usize;
    let mut reply = vec![0u8; len];
    stream.read_exact(&mut reply).await?;
    Ok(reply)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn query(name: &str, qtype: u16) -> Vec<u8> {
        let mut m = build_query(name, qtype);
        m[..2].copy_from_slice(&[0x12, 0x34]);
        m
    }

    fn answer_with_a(name: &str, ttl: u32) -> Vec<u8> {
        let m = query(name, TYPE_A);
        let q = parse_question(&m).unwrap();
        let mut r = reply_header(&m, &q, 0, 1);
        r.extend_from_slice(&[0xC0, 0x0C, 0, 1, 0, 1]);
        r.extend_from_slice(&ttl.to_be_bytes());
        r.extend_from_slice(&[0, 4, 93, 184, 216, 34]);
        r
    }

    #[test]
    fn parses_question() {
        let q = parse_question(&query("Ads.Example.com", TYPE_AAAA)).unwrap();
        assert_eq!((q.id, q.name.as_str(), q.qtype), (0x1234, "ads.example.com", TYPE_AAAA));
    }

    #[test]
    fn blocking_modes() {
        let m = query("ads.example.com", TYPE_A);
        let q = parse_question(&m).unwrap();
        let r = blocked_reply(&m, &q, BlockAnswer::Unspecified, 10);
        assert_eq!((&r[..2], r[2] & 0x80, u16_at(&r, 6)), (&[0x12, 0x34][..], 0x80, Some(1)));
        assert_eq!(&r[r.len() - 4..], &[0, 0, 0, 0]);
        assert_eq!(inspect_answer(&r).unwrap().min_ttl, Some(10));
        assert_eq!(blocked_reply(&m, &q, BlockAnswer::Refused, 10)[3] & 0x0F, RCODE_REFUSED);
        assert_eq!(blocked_reply(&m, &q, BlockAnswer::NxDomain, 10)[3] & 0x0F, RCODE_NXDOMAIN);
        let custom = blocked_reply(&m, &q, BlockAnswer::Custom(Ipv4Addr::new(10, 0, 0, 9), Ipv6Addr::UNSPECIFIED), 10);
        assert_eq!(inspect_answer(&custom).unwrap().addresses, vec![IpAddr::V4(Ipv4Addr::new(10, 0, 0, 9))]);
    }

    #[test]
    fn finds_compressed_cname_targets_and_addresses() {
        let m = query("www.site.com", TYPE_A);
        let q = parse_question(&m).unwrap();
        let mut r = reply_header(&m, &q, 0, 2);
        r.extend_from_slice(&[0xC0, 0x0C, 0, 5, 0, 1, 0, 0, 0, 60]);
        let target = [7, b'm', b'e', b't', b'r', b'i', b'c', b's', 7, b't', b'r', b'a', b'c', b'k', b'e', b'r', 3, b'n', b'e', b't', 0];
        let target_pos = r.len() + 2;
        r.extend_from_slice(&(target.len() as u16).to_be_bytes());
        r.extend_from_slice(&target);
        r.extend_from_slice(&[0xC0, target_pos as u8, 0, 1, 0, 1, 0, 0, 0, 30, 0, 4, 1, 2, 3, 4]);
        let info = inspect_answer(&r).unwrap();
        assert_eq!(info.cnames, vec!["metrics.tracker.net".to_string()]);
        assert_eq!(info.addresses, vec![IpAddr::V4(Ipv4Addr::new(1, 2, 3, 4))]);
        assert_eq!(info.min_ttl, Some(30));
    }

    #[test]
    fn cache_rewrites_ttls_and_serves_stale() {
        let m = query("example.com", TYPE_A);
        let q = parse_question(&m).unwrap();
        let reply = answer_with_a("example.com", 300);
        let mut cache = Cache::default();
        cache.put(&q, &reply, &inspect_answer(&reply).unwrap());
        let Some(Cached::Fresh(hit)) = cache.get(&q, false) else { panic!("expected fresh hit") };
        assert!(inspect_answer(&hit).unwrap().min_ttl.unwrap() <= 300);

        cache.entries.values_mut().for_each(|e| e.stored -= Duration::from_secs(400));
        let Some(Cached::Stale(stale)) = cache.get(&q, true) else { panic!("expected stale hit") };
        assert_eq!(inspect_answer(&stale).unwrap().min_ttl, Some(STALE_TTL));
        assert!(cache.get(&q, false).is_none());
    }

    #[test]
    fn rejects_responses_and_garbage() {
        let mut m = query("a.com", TYPE_A);
        m[2] |= 0x80;
        assert!(parse_question(&m).is_none());
        assert!(parse_question(&[0; 5]).is_none());
        assert!(parse_question(&[0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0xC0, 0x0C]).is_none());
    }
}
