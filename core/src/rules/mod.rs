//! Network rule engine for URL filtering.
//!
//! This module parses AdGuard/EasyList network rules and matches them against HTTP requests.
//! Domain-only rules are handled by the separate `filter` module.

pub mod parse;
pub mod network;
pub mod request;

pub use parse::{Rule, RuleKind};
pub use network::NetworkSet;
pub use request::{Request, RequestType};
