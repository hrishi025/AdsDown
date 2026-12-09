//! Counters and a bounded log of recent requests, exported to the app as JSON.

use std::collections::{HashMap, VecDeque};
use std::fmt::Write;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

const MAX_EVENTS: usize = 500;
const MAX_TRACKED: usize = 10_000;
const TOP_N: usize = 10;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    Dns(u16),
    Https,
    Http,
}

pub struct Event {
    seq: u64,
    time_ms: u64,
    host: String,
    kind: Kind,
    blocked: bool,
    list: String,
    via: String,
    uid: i32,
}

#[derive(Default, Clone, Copy)]
struct AppCounters {
    requests: u64,
    blocked: u64,
    bytes_up: u64,
    bytes_down: u64,
}

#[derive(Default)]
struct Log {
    seq: u64,
    events: VecDeque<Event>,
    blocked_hosts: HashMap<String, u64>,
    apps: HashMap<i32, AppCounters>,
}

#[derive(Default)]
pub struct Stats {
    pub dns_queries: AtomicU64,
    pub dns_blocked: AtomicU64,
    pub connections: AtomicU64,
    pub connections_blocked: AtomicU64,
    pub quic_dropped: AtomicU64,
    pub firewall_blocked: AtomicU64,
    pub bytes_up: AtomicU64,
    pub bytes_down: AtomicU64,
    log: Mutex<Log>,
}

pub struct Record<'a> {
    pub host: &'a str,
    pub kind: Kind,
    pub blocked: bool,
    pub list: &'a str,
    pub via: &'a str,
    pub uid: i32,
}

fn bump<K: std::hash::Hash + Eq>(map: &mut HashMap<K, u64>, key: K) {
    if map.len() >= MAX_TRACKED {
        map.retain(|_, n| *n > 1);
    }
    *map.entry(key).or_default() += 1;
}

fn top<K: Clone>(map: &HashMap<K, u64>) -> Vec<(K, u64)> {
    let mut items: Vec<(K, u64)> = map.iter().map(|(k, n)| (k.clone(), *n)).collect();
    items.sort_unstable_by(|a, b| b.1.cmp(&a.1));
    items.truncate(TOP_N);
    items
}

fn json_str(out: &mut String, s: &str) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            c if (c as u32) < 0x20 => {
                let _ = write!(out, "\\u{:04x}", c as u32);
            }
            c => out.push(c),
        }
    }
    out.push('"');
}

impl Stats {
    pub fn record(&self, r: Record<'_>) {
        match (r.kind, r.blocked) {
            (Kind::Dns(_), blocked) => {
                self.dns_queries.fetch_add(1, Ordering::Relaxed);
                if blocked {
                    self.dns_blocked.fetch_add(1, Ordering::Relaxed);
                }
            }
            (_, blocked) => {
                self.connections.fetch_add(1, Ordering::Relaxed);
                if blocked {
                    self.connections_blocked.fetch_add(1, Ordering::Relaxed);
                }
            }
        }
        let time_ms = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0);
        let mut log = self.log.lock().unwrap_or_else(|e| e.into_inner());
        let app = log.apps.entry(r.uid).or_default();
        app.requests += 1;
        if r.blocked {
            app.blocked += 1;
            bump(&mut log.blocked_hosts, r.host.to_string());
        }
        log.seq += 1;
        let seq = log.seq;
        if log.events.len() >= MAX_EVENTS {
            log.events.pop_front();
        }
        log.events.push_back(Event {
            seq,
            time_ms,
            host: r.host.to_string(),
            kind: r.kind,
            blocked: r.blocked,
            list: r.list.to_string(),
            via: r.via.to_string(),
            uid: r.uid,
        });
    }

    /// A connection or query refused by the per-app firewall.
    pub fn firewall(&self, uid: i32) {
        self.firewall_blocked.fetch_add(1, Ordering::Relaxed);
        let mut log = self.log.lock().unwrap_or_else(|e| e.into_inner());
        let app = log.apps.entry(uid).or_default();
        app.requests += 1;
        app.blocked += 1;
    }

    /// Bytes relayed for an app's connection (upload = app to internet).
    pub fn traffic(&self, uid: i32, up: u64, down: u64) {
        self.bytes_up.fetch_add(up, Ordering::Relaxed);
        self.bytes_down.fetch_add(down, Ordering::Relaxed);
        let mut log = self.log.lock().unwrap_or_else(|e| e.into_inner());
        let app = log.apps.entry(uid).or_default();
        app.bytes_up += up;
        app.bytes_down += down;
    }

    /// Snapshot as JSON; only events newer than `since_seq` are included.
    pub fn to_json(&self, since_seq: u64, rules: usize) -> String {
        let log = self.log.lock().unwrap_or_else(|e| e.into_inner());
        let mut out = String::with_capacity(4096);
        let n = |a: &AtomicU64| a.load(Ordering::Relaxed);
        let _ = write!(
            out,
            "{{\"dnsQueries\":{},\"dnsBlocked\":{},\"connections\":{},\"connectionsBlocked\":{},\"quicDropped\":{},\"firewallBlocked\":{},\"bytesUp\":{},\"bytesDown\":{},\"rules\":{},\"seq\":{},",
            n(&self.dns_queries),
            n(&self.dns_blocked),
            n(&self.connections),
            n(&self.connections_blocked),
            n(&self.quic_dropped),
            n(&self.firewall_blocked),
            n(&self.bytes_up),
            n(&self.bytes_down),
            rules,
            log.seq,
        );
        out.push_str("\"topHosts\":[");
        for (i, (host, count)) in top(&log.blocked_hosts).iter().enumerate() {
            out.push_str(if i == 0 { "[" } else { ",[" });
            json_str(&mut out, host);
            let _ = write!(out, ",{count}]");
        }
        out.push_str("],\"apps\":[");
        for (i, (uid, a)) in log.apps.iter().enumerate() {
            let _ = write!(out, "{}[{uid},{},{},{},{}]", if i == 0 { "" } else { "," }, a.requests, a.blocked, a.bytes_up, a.bytes_down);
        }
        out.push_str("],\"events\":[");
        for (i, e) in log.events.iter().filter(|e| e.seq > since_seq).enumerate() {
            let (kind, qtype) = match e.kind {
                Kind::Dns(t) => ("dns", t),
                Kind::Https => ("https", 0),
                Kind::Http => ("http", 0),
            };
            let _ = write!(out, "{}{{\"seq\":{},\"time\":{},\"kind\":\"{kind}\",\"qtype\":{qtype},\"blocked\":{},\"uid\":{},\"host\":", if i == 0 { "" } else { "," }, e.seq, e.time_ms, e.blocked, e.uid);
            json_str(&mut out, &e.host);
            out.push_str(",\"list\":");
            json_str(&mut out, &e.list);
            out.push_str(",\"via\":");
            json_str(&mut out, &e.via);
            out.push('}');
        }
        out.push_str("]}");
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn json_contains_counts_and_new_events_only() {
        let s = Stats::default();
        let rec = |host: &'static str, blocked| Record { host, kind: Kind::Https, blocked, list: "L\"1", via: "", uid: 10100 };
        s.record(rec("a.com", false));
        s.record(rec("ads.com", true));
        let json = s.to_json(1, 42);
        assert!(json.contains("\"connections\":2,\"connectionsBlocked\":1"));
        assert!(json.contains("\"rules\":42"));
        assert!(json.contains("\"topHosts\":[[\"ads.com\",1]]"));
        assert!(json.contains("\"apps\":[[10100,2,1,0,0]]"));
        assert!(json.contains("\"host\":\"ads.com\""));
        assert!(!json.contains("\"host\":\"a.com\""));
        assert!(json.contains("L\\\"1"));
    }
}
