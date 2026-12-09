//! Parses AdGuard/EasyList network rules.
//!
//! Returns `Rule` for network rules or `None` for unsupported/cosmetic rules.

use std::collections::HashSet;
use super::request::RequestType;

#[derive(Default)]
pub struct FilterBuilder {
    rules: Vec<Rule>,
}

impl FilterBuilder {
    /// Adds a list's lines; returns how many became rules.
    pub fn add_list(&mut self, _name: &str, text: &str) -> usize {
        text.lines().filter(|line| self.add_rule(line)).count()
    }

    fn add_rule(&mut self, line: &str) -> bool {
        if let Some(rule) = parse_rule(line) {
            self.rules.push(rule);
            true
        } else {
            false
        }
    }

    pub fn build(self) -> Vec<Rule> {
        let disabled: HashSet<String> = self.rules.iter().filter(|r| r.badfilter).map(|r| r.canonical.clone()).collect();
        self.rules.into_iter().filter(|r| !r.badfilter && !disabled.contains(&r.canonical)).collect()
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RuleKind {
    /// Pattern-based blocking rule
    Pattern {
        pattern: String,
        anchored_start: bool,
        domain_anchor: bool,
        anchored_end: bool,
    },
    /// Regex rule
    Regex(String),
}

#[derive(Debug, Clone)]
pub struct Rule {
    pub kind: RuleKind,
    pub options: RuleOptions,
    pub exception: bool,
    pub important: bool,
    pub badfilter: bool,
    pub canonical: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct RuleOptions {
    pub third_party: Option<bool>,
    pub domains: Option<Vec<String>>,
    pub domains_except: Option<Vec<String>>,
    pub request_types: Option<HashSet<RequestType>>,
    pub request_types_except: Option<HashSet<RequestType>>,
    pub methods: Option<HashSet<String>>,
    pub methods_except: Option<HashSet<String>>,
    pub removeparam: Option<String>,
    pub removeheader: Option<String>,
    pub csp: Option<String>,
    pub redirect: Option<String>,
    pub cookie: Option<bool>,
    pub elemhide: bool,
    pub generichide: bool,
    pub document: bool,
    pub popup: bool,
    pub websocket: bool,
    pub app: Option<String>,
    pub app_except: Option<String>,
    pub match_case: bool,
    pub denyallow: Option<Vec<String>>,
}

/// Parses a single rule line. Returns `None` for unsupported rules (cosmetic, scriptlets, etc.).
pub fn parse_rule(line: &str) -> Option<Rule> {
    let line = line.trim();
    if line.is_empty() || line.starts_with(['!', '#', '[']) || line.contains("##") || line.contains("#$#") || line.contains("#%#") {
        return None;
    }
    let mut line = line;
    let mut exception = false;
    let mut important = false;
    let mut badfilter = false;

    if let Some(rest) = line.strip_prefix("@@") {
        exception = true;
        line = rest;
    }

    let (pattern_part, modifiers) = split_pattern_modifiers(line)?;
    let canonical = canonical_rule(line);

    let kind = if let Some(regex) = pattern_part.strip_prefix('/') {
        if let Some(end) = regex.rfind('/') {
            RuleKind::Regex(regex[..end].to_string())
        } else {
            return None;
        }
    } else if pattern_part.starts_with("||") {
        let body = pattern_part.strip_prefix("||")?;
        let (body, anchored_end) = match body.strip_suffix("^|") {
            Some(b) => (b, true),
            None => match body.strip_suffix('^') {
                Some(b) => (b, true),
                None => (body.strip_suffix('|').unwrap_or(body), body.ends_with('|')),
            },
        };
        RuleKind::Pattern {
            pattern: body.to_string(),
            anchored_start: false,
            domain_anchor: true,
            anchored_end,
        }
    } else if pattern_part.starts_with('|') && pattern_part.ends_with('|') {
        RuleKind::Pattern {
            pattern: pattern_part[1..pattern_part.len() - 1].to_string(),
            anchored_start: true,
            domain_anchor: false,
            anchored_end: true,
        }
    } else if pattern_part.starts_with('|') {
        RuleKind::Pattern {
            pattern: pattern_part[1..].to_string(),
            anchored_start: true,
            domain_anchor: false,
            anchored_end: false,
        }
    } else if pattern_part.ends_with('|') {
        RuleKind::Pattern {
            pattern: pattern_part[..pattern_part.len() - 1].to_string(),
            anchored_start: false,
            domain_anchor: false,
            anchored_end: true,
        }
    } else {
        // Plain domain or path - treat as pattern
        RuleKind::Pattern {
            pattern: pattern_part.to_string(),
            anchored_start: false,
            domain_anchor: false,
            anchored_end: false,
        }
    };

    let mut options = RuleOptions::default();

    for modifier in modifiers.split(',') {
        let modifier = modifier.trim();
        if modifier.is_empty() {
            continue;
        }
        match modifier {
            "important" => important = true,
            "badfilter" => badfilter = true,
            "third-party" | "3p" => options.third_party = Some(true),
            "~third-party" | "~3p" | "1p" => options.third_party = Some(false),
            m if m.starts_with("domain=") => {
                for domain in m[7..].split('|') {
                    if let Some(domain) = domain.strip_prefix('~') {
                        options.domains_except.get_or_insert_with(Vec::new).push(domain.to_ascii_lowercase());
                    } else if !domain.is_empty() {
                        options.domains.get_or_insert_with(Vec::new).push(domain.to_ascii_lowercase());
                    }
                }
            }
            m if m.starts_with("~domain=") => {
                options.domains_except = Some(m[8..].split('|').map(|d| d.trim_start_matches('~').to_ascii_lowercase()).collect());
            }
            m if m.starts_with("method=") => {
                options.methods = Some(m[7..].split('|').map(String::from).collect());
            }
            m if m.starts_with("~method=") => {
                options.methods_except = Some(m[8..].split('|').map(String::from).collect());
            }
            m if m.starts_with("removeparam=") => {
                options.removeparam = Some(m[12..].to_string());
            }
            "removeparam" => options.removeparam = Some(String::new()),
            m if m.starts_with("removeheader=") => {
                options.removeheader = Some(m[13..].to_string());
            }
            m if m.starts_with("csp=") => {
                options.csp = Some(m[4..].to_string());
            }
            m if m.starts_with("redirect=") => {
                options.redirect = Some(m[9..].to_string());
            }
            "cookie" => options.cookie = Some(true),
            "~cookie" => options.cookie = Some(false),
            "elemhide" => options.elemhide = true,
            "~elemhide" => options.elemhide = false,
            "generichide" => options.generichide = true,
            "~generichide" => options.generichide = false,
            "document" => options.document = true,
            "~document" => options.document = false,
            "popup" => options.popup = true,
            "~popup" => options.popup = false,
            "websocket" => {
                options.websocket = true;
                options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Websocket);
            }
            "~websocket" => {
                options.websocket = false;
                options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Websocket);
            }
            m if m.starts_with("app=") => {
                options.app = Some(m[4..].to_string());
            }
            m if m.starts_with("~app=") => {
                options.app_except = Some(m[5..].to_string());
            }
            // Request types
            "script" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Script); }
            "~script" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Script); }
            "image" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Image); }
            "~image" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Image); }
            "stylesheet" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Stylesheet); }
            "~stylesheet" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Stylesheet); }
            "xmlhttprequest" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::XmlHttpRequest); }
            "~xmlhttprequest" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::XmlHttpRequest); }
            "media" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Media); }
            "~media" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Media); }
            "font" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Font); }
            "~font" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Font); }
            "subdocument" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Subdocument); }
            "~subdocument" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Subdocument); }
            "other" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Other); }
            "~other" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Other); }
            "object" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Object); }
            "~object" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Object); }
            "ping" => { options.request_types.get_or_insert_with(HashSet::new).insert(RequestType::Ping); }
            "~ping" => { options.request_types_except.get_or_insert_with(HashSet::new).insert(RequestType::Ping); }
            "match-case" => options.match_case = true,
            "~match-case" => options.match_case = false,
            m if m.starts_with("denyallow=") => {
                options.denyallow = Some(m[10..].split('|').map(String::from).collect());
            }
            // Unsupported modifiers: skip only the modifier, not the whole rule
            "stealth" | "replace" | "hls" | "jsonprune" | "urltransform" | "client" | "ctag" | "dnstype" | "dnsrewrite" => { /* skip modifier */ }
            _ => { /* unknown modifier: skip only this modifier */ }
        }
    }

    Some(Rule { kind, options, exception, important, badfilter, canonical })
}

fn split_pattern_modifiers(line: &str) -> Option<(&str, &str)> {
    let pattern_start = line.strip_prefix("@@").unwrap_or(line);
    if pattern_start.starts_with('/') {
        let bytes = pattern_start.as_bytes();
        let closing = (1..bytes.len()).rev().find(|&i| {
            if bytes[i] != b'/' {
                return false;
            }
            let mut slashes = 0;
            let mut j = i;
            while j > 0 && bytes[j - 1] == b'\\' {
                slashes += 1;
                j -= 1;
            }
            slashes % 2 == 0
        })?;
        let tail = &pattern_start[closing + 1..];
        if tail.is_empty() {
            return Some((line, ""));
        }
        let modifiers = tail.strip_prefix('$')?;
        let pattern_end = line.len() - tail.len();
        Some((&line[..pattern_end], modifiers))
    } else {
        Some(match line.split_once('$') {
            Some((p, m)) => (p, m),
            None => (line, ""),
        })
    }
}

fn canonical_rule(line: &str) -> String {
    let line = line.trim().to_ascii_lowercase();
    let Some((pattern, modifiers)) = split_pattern_modifiers(&line) else { return line };
    let mut modifiers: Vec<_> = modifiers.split(',').map(str::trim).filter(|m| !m.is_empty() && *m != "badfilter").collect();
    modifiers.sort_unstable();
    if modifiers.is_empty() { pattern.to_string() } else { format!("{pattern}${}", modifiers.join(",")) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_basic_pattern() {
        let r = parse_rule("||example.com^").unwrap();
        assert!(matches!(
            r.kind,
            RuleKind::Pattern { ref pattern, domain_anchor: true, anchored_end: true, .. } if pattern == "example.com"
        ));
        assert!(!r.exception);
    }

    #[test]
    fn parses_exception() {
        let r = parse_rule("@@||example.com^").unwrap();
        assert!(r.exception);
    }

    #[test]
    fn parses_important() {
        let r = parse_rule("||example.com^$important").unwrap();
        assert!(r.important);
    }

    #[test]
    fn parses_third_party() {
        let r = parse_rule("||example.com^$third-party").unwrap();
        assert_eq!(r.options.third_party, Some(true));
    }

    #[test]
    fn parses_regex() {
        let r = parse_rule("/example\\.com/").unwrap();
        assert!(matches!(r.kind, RuleKind::Regex(_)));
    }

    #[test]
    fn skips_cosmetic() {
        assert!(parse_rule("example.com##.ad").is_none());
        assert!(parse_rule("example.com#%#//scriptlet()").is_none());
    }

    #[test]
    fn unknown_modifier_keeps_rule() {
        let r = parse_rule("||example.com^$unknown").unwrap();
        assert!(matches!(r.kind, RuleKind::Pattern { .. }));
    }

    #[test]
    fn parses_denyallow() {
        let r = parse_rule("||example.com^$denyallow=google.com|bing.com").unwrap();
        assert_eq!(r.options.denyallow, Some(vec!["google.com".to_string(), "bing.com".to_string()]));
    }

    #[test]
    fn parses_match_case() {
        let r = parse_rule("||Example.com^$match-case").unwrap();
        assert!(r.options.match_case);
    }

    #[test]
    fn parses_mixed_positive_and_negative_domain_modifier() {
        let r = parse_rule("||ads.test^$domain=site.test|~private.site.test").unwrap();
        assert_eq!(r.options.domains, Some(vec!["site.test".to_string()]));
        assert_eq!(r.options.domains_except, Some(vec!["private.site.test".to_string()]));
    }

    #[test]
    fn badfilter_disables_same_rule_independent_of_list_order() {
        let mut b = FilterBuilder::default();
        b.add_list("one", "||ads.test^$script,important\n");
        b.add_list("two", "||ads.test^$badfilter,important,script\n");
        assert!(b.build().is_empty());
    }

    #[test]
    fn regex_can_include_dollar_anchor() {
        let r = parse_rule("/^https?:\\/\\/ads\\.test\\/$/").unwrap();
        assert!(matches!(r.kind, RuleKind::Regex(_)));
    }
}
