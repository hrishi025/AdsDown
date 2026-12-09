//! URL matcher for network rules.
//!
//! Uses token-based indexing for fast lookups, with proper pattern semantics and rule resolution.

use std::collections::HashMap;
use regex::{Regex, RegexBuilder};

use super::parse::{Rule, RuleKind, RuleOptions};
use super::request::Request;

#[derive(Clone)]
pub struct NetworkRule {
    pub pattern: String,
    pub anchored_start: bool,
    pub domain_anchor: bool,
    pub anchored_end: bool,
    pub options: RuleOptions,
    pub exception: bool,
    pub important: bool,
    pub regex: Option<Regex>,
}

#[derive(Clone, Default)]
pub struct NetworkSet {
    rules: Vec<NetworkRule>,
    /// Token hash -> rule indices
    token_index: HashMap<u64, Vec<usize>>,
    /// Rules without usable tokens (kept small)
    generic: Vec<usize>,
}

impl NetworkSet {
    pub fn new(rules: Vec<Rule>) -> Self {
        let mut network_rules = Vec::new();
        let mut token_index: HashMap<u64, Vec<usize>> = HashMap::new();
        let mut generic = Vec::new();

        for rule in rules {
            if rule.badfilter {
                continue;
            }
            let (pattern, anchored_start, domain_anchor, anchored_end, regex) = match &rule.kind {
                RuleKind::Pattern { pattern, anchored_start, domain_anchor, anchored_end } => {
                    (pattern.clone(), *anchored_start, *domain_anchor, *anchored_end, None)
                }
                RuleKind::Regex(pat) => {
                    let regex = RegexBuilder::new(pat).case_insensitive(!rule.options.match_case).build().ok();
                    (pat.clone(), false, false, false, regex)
                }
            };
            let network_rule = NetworkRule {
                pattern: pattern.clone(),
                anchored_start,
                domain_anchor,
                anchored_end,
                options: rule.options,
                exception: rule.exception,
                important: rule.important,
                regex: regex.clone(),
            };
            let idx = network_rules.len();
            network_rules.push(network_rule);

            // Extract a token for indexing (longest token not adjacent to *)
            if regex.is_none() {
                if let Some(token) = extract_token(&pattern) {
                    token_index.entry(token).or_default().push(idx);
                } else {
                    generic.push(idx);
                }
            } else {
                generic.push(idx);
            }
        }

        Self { rules: network_rules, token_index, generic }
    }

    pub fn matches(&self, url: &str, request: &Request) -> Option<MatchResult> {
        let url_lower = url.to_ascii_lowercase();
        let mut candidates = Vec::new();
        let mut seen = vec![false; self.rules.len()];
        for token in extract_url_tokens(&url_lower) {
            if let Some(indices) = self.token_index.get(&token) {
                for &idx in indices {
                    if !seen[idx] {
                        seen[idx] = true;
                        candidates.push(idx);
                    }
                }
            }
        }
        candidates.extend(self.generic.iter().copied());

        let (mut block, mut allow, mut important_block, mut important_allow) = (false, false, false, false);
        for idx in candidates {
            let Some(rule) = self.rules.get(idx) else { continue };
            if !self.check_options(&rule.options, request) {
                continue;
            }
            let matched = if let Some(regex) = &rule.regex {
                regex.is_match(url)
            } else if rule.options.match_case {
                match_pattern(&rule.pattern, url, rule.anchored_start, rule.domain_anchor, rule.anchored_end, true)
            } else {
                match_pattern(&rule.pattern, &url_lower, rule.anchored_start, rule.domain_anchor, rule.anchored_end, false)
            };
            if !matched {
                continue;
            }
            match (rule.exception, rule.important) {
                (false, true) => important_block = true,
                (true, true) => important_allow = true,
                (true, false) => allow = true,
                (false, false) => block = true,
            }
        }

        if important_block {
            Some(MatchResult { exception: false, important: true })
        } else if important_allow {
            Some(MatchResult { exception: true, important: true })
        } else if allow {
            Some(MatchResult { exception: true, important: false })
        } else if block {
            Some(MatchResult { exception: false, important: false })
        } else {
            None
        }
    }

    fn check_options(&self, opts: &RuleOptions, request: &Request) -> bool {
        if let Some(tp) = opts.third_party {
            if tp != request.third_party {
                return false;
            }
        }
        if let Some(ref domains) = opts.domains {
            if domains.is_empty()
                || !domains.iter().any(|d| domain_matches(&request.source_host, d) || domain_matches(&request.source_etld1, d))
            {
                return false;
            }
        }
        if let Some(ref except) = opts.domains_except {
            if except.iter().any(|d| domain_matches(&request.source_host, d) || domain_matches(&request.source_etld1, d)) {
                return false;
            }
        }
        if let Some(ref types) = opts.request_types {
            if !types.contains(&request.kind) {
                return false;
            }
        }
        if let Some(ref except) = opts.request_types_except {
            if except.contains(&request.kind) {
                return false;
            }
        }
        let method = request.method.to_ascii_uppercase();
        if let Some(ref methods) = opts.methods {
            if !methods.iter().any(|m| m.eq_ignore_ascii_case(&method)) {
                return false;
            }
        }
        if let Some(ref methods) = opts.methods_except {
            if methods.iter().any(|m| m.eq_ignore_ascii_case(&method)) {
                return false;
            }
        }
        if let Some(ref denyallow) = opts.denyallow {
            if denyallow.iter().any(|domain| domain_matches(&request.host, domain)) {
                return false;
            }
        }
        true
    }
}

fn domain_matches(host: &str, domain: &str) -> bool {
    let host = host.trim_start_matches('.').trim_end_matches('.').to_ascii_lowercase();
    let domain = domain.trim_start_matches('.').trim_end_matches('.').to_ascii_lowercase();
    !host.is_empty() && (host == domain || host.strip_suffix(&domain).is_some_and(|prefix| prefix.ends_with('.')))
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct MatchResult {
    pub exception: bool,
    pub important: bool,
}

/// Returns one required four-byte literal; every matching URL must contain this token.
fn extract_token(pattern: &str) -> Option<u64> {
    let bytes = pattern.to_ascii_lowercase();
    bytes.as_bytes().windows(4).find(|w| w.iter().all(u8::is_ascii_alphanumeric)).map(fnv1a)
}

fn extract_url_tokens(url: &str) -> Vec<u64> {
    url.as_bytes()
        .windows(4)
        .filter(|w| w.iter().all(u8::is_ascii_alphanumeric))
        .map(fnv1a)
        .collect()
}

/// Match pattern against URL with proper semantics:
/// - `||` anchors to a host label boundary
/// - `^` matches a separator or the end of the URL
/// - `*` matches any sequence
/// - `|` anchors to start/end
fn match_pattern(pattern: &str, url: &str, anchored_start: bool, domain_anchor: bool, anchored_end: bool, case_sensitive: bool) -> bool {
    let url_bytes = url.as_bytes();
    let pat_bytes = pattern.as_bytes();
    if pat_bytes.is_empty() {
        return false;
    }

    let starts = if domain_anchor {
        domain_starts(url)
    } else if anchored_start {
        vec![0]
    } else {
        (0..=url_bytes.len()).collect()
    };

    for start in starts {
        if match_from(pat_bytes, url_bytes, start, anchored_end, case_sensitive) {
            return true;
        }
    }
    false
}

fn domain_starts(url: &str) -> Vec<usize> {
    let scheme_end = url.find("://").map(|i| i + 3).unwrap_or(0);
    let authority_end = url[scheme_end..].find(['/', '?', '#']).map(|i| scheme_end + i).unwrap_or(url.len());
    let authority = &url[scheme_end..authority_end];
    let host_offset = authority.rfind('@').map(|i| i + 1).unwrap_or(0);
    let host_start = scheme_end + host_offset;
    let host = &url[host_start..authority_end];
    let host_end = if host.starts_with('[') {
        host.find(']').map(|i| i + 1).unwrap_or(host.len())
    } else {
        host.find(':').unwrap_or(host.len())
    };

    let mut starts = vec![host_start];
    for (i, byte) in host.as_bytes()[..host_end].iter().enumerate() {
        if *byte == b'.' && i + 1 < host_end {
            starts.push(host_start + i + 1);
        }
    }
    starts
}

fn match_from(pattern: &[u8], text: &[u8], start: usize, anchored_end: bool, case_sensitive: bool) -> bool {
    let (mut p, mut u) = (0, start);
    let mut star: Option<(usize, usize)> = None;
    while p < pattern.len() {
        if pattern[p] == b'*' {
            p += 1;
            if p == pattern.len() {
                return true;
            }
            star = Some((p, u));
            continue;
        }

        let matched = if pattern[p] == b'^' {
            u == text.len() || (u < text.len() && is_separator(text[u]))
        } else {
            u < text.len()
                && if case_sensitive { pattern[p] == text[u] } else { pattern[p].eq_ignore_ascii_case(&text[u]) }
        };
        if matched {
            if pattern[p] != b'^' {
                u += 1;
            }
            p += 1;
            continue;
        }

        let Some((star_pattern, star_text)) = star else { return false };
        if star_text >= text.len() {
            return false;
        }
        let next_text = star_text + 1;
        star = Some((star_pattern, next_text));
        p = star_pattern;
        u = next_text;
    }
    // anchored_end (from ^) means next char must be separator or end
    if anchored_end {
        u == text.len() || (u < text.len() && is_separator(text[u]))
    } else {
        true
    }
}

fn is_separator(c: u8) -> bool {
    !(c.is_ascii_alphanumeric() || matches!(c, b'_' | b'.' | b'%' | b'-'))
}

fn fnv1a(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf2_9ce4_8422_325u64, |h, b| h.wrapping_mul(0x0000_0100_0000_01b3) ^ b.to_ascii_lowercase() as u64)
}

#[cfg(test)]
mod tests {
    use super::*;
    use super::super::parse::parse_rule;
    use super::super::request::RequestType;

    fn request(url: &str, host: &str, source: &str, method: &str, kind: RequestType, third_party: bool) -> Request {
        Request {
            url: url.to_string(),
            host: host.to_string(),
            etld1: host.to_string(),
            source_host: source.to_string(),
            source_etld1: source.to_string(),
            kind,
            method: method.to_string(),
            third_party,
            uid: 1,
        }
    }

    #[test]
    fn domain_anchor_matches_root_and_subdomains_but_not_suffix_spoofs() {
        let set = NetworkSet::new(vec![parse_rule("||example.com^").unwrap()]);
        for url in ["https://example.com/path", "http://www.example.com/", "https://a.b.example.com?q=1"] {
            let host = url.split("://").nth(1).unwrap().split(['/', '?']).next().unwrap();
            assert!(set.matches(url, &request(url, host, "site.test", "GET", RequestType::Other, true)).is_some(), "{url}");
        }
        let url = "https://notexample.com/path";
        assert!(set.matches(url, &request(url, "notexample.com", "", "GET", RequestType::Other, false)).is_none());
    }

    #[test]
    fn separator_is_separator_or_end() {
        let set = NetworkSet::new(vec![parse_rule("ads^").unwrap()]);
        for url in ["https://site.test/ads", "https://site.test/ads?x=1", "https://site.test/ads/x"] {
            assert!(set.matches(url, &request(url, "site.test", "", "GET", RequestType::Other, false)).is_some(), "{url}");
        }
        let url = "https://site.test/adsx";
        assert!(set.matches(url, &request(url, "site.test", "", "GET", RequestType::Other, false)).is_none());
    }

    #[test]
    fn wildcard_matches_variable_length_and_backtracks() {
        let set = NetworkSet::new(vec![parse_rule("||ex*le.com^").unwrap()]);
        for host in ["example.com", "exXXXXle.com", "exle.com"] {
            let url = format!("https://{host}/path");
            assert!(set.matches(&url, &request(&url, host, "", "GET", RequestType::Other, false)).is_some(), "{url}");
        }
    }

    #[test]
    fn exceptions_win_unless_important_block_matches() {
        let ordinary = NetworkSet::new(vec![
            parse_rule("||example.com^").unwrap(),
            parse_rule("@@||example.com^").unwrap(),
        ]);
        let url = "https://example.com/";
        let req = request(url, "example.com", "", "GET", RequestType::Other, false);
        assert_eq!(ordinary.matches(url, &req).unwrap().exception, true);

        let important = NetworkSet::new(vec![
            parse_rule("||example.com^$important").unwrap(),
            parse_rule("@@||example.com^").unwrap(),
        ]);
        assert_eq!(important.matches(url, &req).unwrap().exception, false);
    }

    #[test]
    fn supports_domain_negation_methods_and_type_options() {
        let set = NetworkSet::new(vec![parse_rule("||ads.test^$script,method=GET,domain=site.test|~blocked.test").unwrap()]);
        let url = "https://ads.test/a.js";
        let req = request(url, "ads.test", "www.site.test", "GET", RequestType::Script, true);
        assert!(set.matches(url, &req).is_some());
        let req = request(url, "ads.test", "www.blocked.test", "GET", RequestType::Script, true);
        assert!(set.matches(url, &req).is_none());
        let req = request(url, "ads.test", "site.test", "POST", RequestType::Script, true);
        assert!(set.matches(url, &req).is_none());
        let req = request(url, "ads.test", "site.test", "GET", RequestType::Image, true);
        assert!(set.matches(url, &req).is_none());
    }

    #[test]
    fn case_sensitive_rule_uses_original_url() {
        let set = NetworkSet::new(vec![parse_rule("Banner$match-case").unwrap()]);
        let url = "https://site.test/banner";
        assert!(set.matches(url, &request(url, "site.test", "", "GET", RequestType::Other, false)).is_none());
        let url = "https://site.test/Banner";
        assert!(set.matches(url, &request(url, "site.test", "", "GET", RequestType::Other, false)).is_some());
    }

    #[test]
    fn token_extraction() {
        let token = extract_token("example").unwrap();
        assert_eq!(token, fnv1a(b"exam"));
        assert!(extract_token("abc").is_none());
        assert_eq!(extract_token("ab*cdwxyz"), Some(fnv1a(b"cdwx")));
        assert!(extract_url_tokens("https://banner.test").contains(&fnv1a(b"bann")));
    }
}
