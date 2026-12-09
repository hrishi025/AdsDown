//! Domain rule engine for DNS-level and connection-level blocking.
//!
//! Supported syntax (covers AdGuard DNS filter, HaGeZi, OISD, Peter Lowe, StevenBlack, AWAvenue):
//! - `||example.com^` blocks the domain and its subdomains, `@@||example.com^` allows them
//! - `$important` makes a block rule win over allow rules, `$badfilter` disables the named rule
//! - `||ads-*.example.com^` and `||prefix.` patterns (wildcards / no trailing separator)
//! - hosts lines (`0.0.0.0 example.com`) block exactly that name; bare domain lines block subdomains too
//!
//! Rules with other modifiers (`$client`, `$dnsrewrite`, ...) or regexes are skipped rather than guessed.
//! Plain domains are stored as 64-bit hashes in one sorted vector: ~16 bytes per rule.

use std::collections::HashSet;

const BLOCK: u8 = 1;
const ALLOW: u8 = 2;
const IMPORTANT: u8 = 4;
const EXACT: u8 = 8;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Verdict {
    /// No rule matched.
    None,
    /// Blocked by a rule from the list with this index.
    Blocked(u16),
    /// Explicitly allowed by a rule from the list with this index.
    Allowed(u16),
}

impl Verdict {
    pub fn is_blocked(self) -> bool {
        matches!(self, Verdict::Blocked(_))
    }
}

#[derive(Clone, Copy)]
struct Entry {
    hash: u64,
    list: u16,
    flags: u8,
}

struct Pattern {
    labels_glob: String,
    anchored_end: bool,
    list: u16,
    flags: u8,
}

#[derive(Default)]
pub struct FilterSet {
    entries: Vec<Entry>,
    patterns: Vec<Pattern>,
    names: Vec<String>,
}

#[derive(Default)]
pub struct FilterBuilder {
    entries: Vec<Entry>,
    patterns: Vec<Pattern>,
    names: Vec<String>,
    disabled: HashSet<String>,
}

pub fn fnv1a(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf2_9ce4_8422_2325u64, |h, &b| (h ^ b as u64).wrapping_mul(0x0000_0100_0000_01b3))
}

fn is_domain_char(c: u8) -> bool {
    c.is_ascii_alphanumeric() || c == b'-' || c == b'.' || c == b'_'
}

impl FilterBuilder {
    /// Registers `$badfilter` rules first so they apply regardless of list order.
    pub fn scan_badfilters(&mut self, text: &str) {
        for line in text.lines() {
            let line = line.trim();
            if let Some((rule, modifiers)) = line.split_once('$') {
                let mods: Vec<&str> = modifiers.split(',').collect();
                if mods.contains(&"badfilter") {
                    let rest: Vec<&str> = mods.into_iter().filter(|m| *m != "badfilter").collect();
                    let original = if rest.is_empty() { rule.to_string() } else { format!("{rule}${}", rest.join(",")) };
                    self.disabled.insert(original.to_ascii_lowercase());
                }
            }
        }
    }

    /// Adds a list and returns the number of rules taken from it.
    pub fn add_list(&mut self, name: &str, text: &str) -> usize {
        let list = self.names.len() as u16;
        self.names.push(name.to_string());
        text.lines().filter(|line| self.add_rule(list, line)).count()
    }

    fn add_rule(&mut self, list: u16, raw: &str) -> bool {
        let line = raw.trim();
        if line.is_empty() || line.starts_with(['!', '#', '[']) || line.contains("##") || line.contains("#@#") {
            return false;
        }
        let lower = line.to_ascii_lowercase();
        if self.disabled.contains(&lower) {
            return false;
        }
        let mut flags = BLOCK;
        let mut rule = lower.as_str();
        if let Some(rest) = rule.strip_prefix("@@") {
            flags = ALLOW;
            rule = rest;
        }
        if let Some((body, modifiers)) = rule.split_once('$') {
            for m in modifiers.split(',') {
                if m != "important" {
                    return false;
                }
                flags |= IMPORTANT;
            }
            rule = body;
        }
        if let Some(body) = rule.strip_prefix("||") {
            let (body, anchored_end) = match body.strip_suffix("^|").or_else(|| body.strip_suffix('^')) {
                Some(b) => (b, true),
                None => (body.strip_suffix('|').unwrap_or(body), body.ends_with('|')),
            };
            if body.is_empty() || !body.bytes().all(|c| is_domain_char(c) || c == b'*') {
                return false;
            }
            if anchored_end && !body.contains('*') && !body.starts_with('.') && !body.ends_with('.') {
                self.push(body, list, flags);
            } else {
                self.patterns.push(Pattern { labels_glob: body.to_string(), anchored_end, list, flags });
            }
            return true;
        }
        if rule.starts_with(['|', '/', '-', '.', '&', '?', '=', ':', '_']) || rule.contains('/') {
            return false;
        }
        // hosts-file line: "0.0.0.0 domain [domain...]" blocks exactly those names.
        let mut parts = rule.split_whitespace();
        let first = parts.next().unwrap_or_default();
        if first.parse::<std::net::IpAddr>().is_ok() {
            let mut added = false;
            for host in parts.take_while(|p| !p.starts_with('#')) {
                if Self::valid_host(host) && !matches!(host, "localhost" | "localhost.localdomain" | "local" | "broadcasthost" | "0.0.0.0") {
                    self.push(host, list, flags | EXACT);
                    added = true;
                }
            }
            return added;
        }
        if parts.next().is_none() && Self::valid_host(first) && first.contains('.') {
            self.push(first, list, flags);
            return true;
        }
        false
    }

    fn valid_host(host: &str) -> bool {
        !host.is_empty() && host.len() <= 253 && host.bytes().all(is_domain_char) && !host.starts_with('.') && !host.ends_with('.')
    }

    fn push(&mut self, domain: &str, list: u16, flags: u8) {
        self.entries.push(Entry { hash: fnv1a(domain.as_bytes()), list, flags });
    }

    pub fn build(mut self) -> FilterSet {
        self.entries.sort_unstable_by_key(|e| e.hash);
        self.entries.dedup_by(|a, b| a.hash == b.hash && a.flags == b.flags);
        self.entries.shrink_to_fit();
        FilterSet { entries: self.entries, patterns: self.patterns, names: self.names }
    }
}

/// Builds a filter set from `(name, path)` pairs and reports the rules taken from each list.
/// Unreadable files are logged and skipped.
pub fn load_files(lists: &[(String, String)]) -> (FilterSet, Vec<(String, usize)>) {
    let texts: Vec<(&str, String)> = lists
        .iter()
        .filter_map(|(name, path)| match std::fs::read(path) {
            Ok(bytes) => Some((name.as_str(), String::from_utf8_lossy(&bytes).into_owned())),
            Err(e) => {
                log::warn!("filter list {name} ({path}): {e}");
                None
            }
        })
        .collect();
    let mut builder = FilterBuilder::default();
    texts.iter().for_each(|(_, text)| builder.scan_badfilters(text));
    let counts = texts
        .iter()
        .map(|(name, text)| {
            let added = builder.add_list(name, text);
            log::info!("filter list {name}: {added} rules");
            (name.to_string(), added)
        })
        .collect();
    (builder.build(), counts)
}

/// Matches `glob` (with `*` wildcards) against the start of `text`; `to_end` requires consuming all of it.
fn glob_match(glob: &[u8], text: &[u8], to_end: bool) -> bool {
    match glob.split_first() {
        None => !to_end || text.is_empty(),
        Some((b'*', rest)) => (0..=text.len()).any(|i| glob_match(rest, &text[i..], to_end)),
        Some((&c, rest)) => text.first() == Some(&c) && glob_match(rest, &text[1..], to_end),
    }
}

impl FilterSet {
    pub fn rule_count(&self) -> usize {
        self.entries.len() + self.patterns.len()
    }

    pub fn list_name(&self, index: u16) -> &str {
        self.names.get(index as usize).map(String::as_str).unwrap_or("")
    }

    pub fn check(&self, host: &str) -> Verdict {
        let host = host.trim_end_matches('.').to_ascii_lowercase();
        if host.is_empty() {
            return Verdict::None;
        }
        let (mut important, mut allow, mut block) = (None, None, None);
        let mut note = |flags: u8, list: u16| {
            if flags & ALLOW != 0 {
                allow.get_or_insert(list);
            } else if flags & IMPORTANT != 0 {
                important.get_or_insert(list);
            } else {
                block.get_or_insert(list);
            }
        };
        let mut level = 0;
        let mut suffix = host.as_str();
        loop {
            let hash = fnv1a(suffix.as_bytes());
            let start = self.entries.partition_point(|e| e.hash < hash);
            for e in self.entries[start..].iter().take_while(|e| e.hash == hash) {
                if e.flags & EXACT == 0 || level == 0 {
                    note(e.flags, e.list);
                }
            }
            match suffix.find('.') {
                Some(dot) => {
                    suffix = &suffix[dot + 1..];
                    level += 1;
                }
                None => break,
            }
        }
        for p in &self.patterns {
            let mut at = Some(0);
            while let Some(i) = at {
                if glob_match(p.labels_glob.as_bytes(), &host.as_bytes()[i..], p.anchored_end) {
                    note(p.flags, p.list);
                    break;
                }
                at = host[i..].find('.').map(|d| i + d + 1);
            }
        }
        match (important, allow, block) {
            (Some(l), _, _) => Verdict::Blocked(l),
            (None, Some(l), _) => Verdict::Allowed(l),
            (None, None, Some(l)) => Verdict::Blocked(l),
            _ => Verdict::None,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn set(lists: &[&str]) -> FilterSet {
        let mut b = FilterBuilder::default();
        lists.iter().for_each(|t| b.scan_badfilters(t));
        for (i, t) in lists.iter().enumerate() {
            b.add_list(&format!("list{i}"), t);
        }
        b.build()
    }

    #[test]
    fn ads_filter_rules_cover_subdomains() {
        let f = set(&["! comment\n||doubleclick.net^\n"]);
        assert_eq!(f.check("doubleclick.net"), Verdict::Blocked(0));
        assert_eq!(f.check("ad.g.DoubleClick.net."), Verdict::Blocked(0));
        assert_eq!(f.check("notdoubleclick.net"), Verdict::None);
        assert_eq!(f.check("net"), Verdict::None);
    }

    #[test]
    fn allow_rules_and_important() {
        let f = set(&["||ads.example.com^\n||track.example.com^$important\n", "@@||example.com^\n"]);
        assert_eq!(f.check("ads.example.com"), Verdict::Allowed(1));
        assert_eq!(f.check("track.example.com"), Verdict::Blocked(0));
    }

    #[test]
    fn badfilter_disables_rule_from_any_list() {
        let f = set(&["||pl.ua^\n||ads.com^\n", "||pl.ua^$badfilter\n"]);
        assert_eq!(f.check("pl.ua"), Verdict::None);
        assert!(f.check("ads.com").is_blocked());
    }

    #[test]
    fn hosts_lines_are_exact_and_domains_lines_are_not() {
        let f = set(&["0.0.0.0 ads.host.com\n127.0.0.1 localhost\n", "tracker.org\n"]);
        assert!(f.check("ads.host.com").is_blocked());
        assert_eq!(f.check("sub.ads.host.com"), Verdict::None);
        assert_eq!(f.check("localhost"), Verdict::None);
        assert!(f.check("x.tracker.org").is_blocked());
    }

    #[test]
    fn wildcard_and_prefix_patterns() {
        let f = set(&["||ad-host-backup-*.aliyuncs.com^\n||fxhpaoxqyajvmdg.\n"]);
        assert!(f.check("ad-host-backup-7.aliyuncs.com").is_blocked());
        assert!(f.check("cdn.ad-host-backup-x.aliyuncs.com").is_blocked());
        assert_eq!(f.check("aliyuncs.com"), Verdict::None);
        assert!(f.check("fxhpaoxqyajvmdg.top").is_blocked());
        assert_eq!(f.check("afxhpaoxqyajvmdg.top"), Verdict::None);
    }

    #[test]
    fn unsupported_rules_are_skipped() {
        let f = set(&["||a.com^$client=1.2.3.4\n/^139\\.45/\nexample.com##.ad\n|http://x.com/ads\n"]);
        assert_eq!(f.rule_count(), 0);
    }
}
