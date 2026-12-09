//! Request context for URL matching.

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum RequestType {
    Script,
    Image,
    Stylesheet,
    XmlHttpRequest,
    Media,
    Font,
    Subdocument,
    Document,
    Other,
    Object,
    Ping,
    Websocket,
}

impl RequestType {
    pub fn from_str(s: &str) -> Option<Self> {
        Some(match s {
            "script" => Self::Script,
            "image" => Self::Image,
            "stylesheet" => Self::Stylesheet,
            "xmlhttprequest" => Self::XmlHttpRequest,
            "media" => Self::Media,
            "font" => Self::Font,
            "subdocument" => Self::Subdocument,
            "document" => Self::Document,
            "other" => Self::Other,
            "object" => Self::Object,
            "ping" => Self::Ping,
            "websocket" => Self::Websocket,
            _ => return None,
        })
    }
}

#[derive(Debug, Clone)]
pub struct Request {
    pub url: String,
    pub host: String,
    pub etld1: String,
    pub source_host: String,
    pub source_etld1: String,
    pub kind: RequestType,
    pub method: String,
    pub third_party: bool,
    pub uid: i32,
}
