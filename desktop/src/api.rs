//! HTTP client for the ysocial API: bearer auth, error codes and user-facing error text.

use std::{sync::Arc, time::Duration};

use parking_lot::RwLock;
use reqwest::{Method, header::HeaderMap};
use serde::de::DeserializeOwned;
use tokio::sync::watch;

#[derive(Debug, Clone, thiserror::Error)]
pub enum Error {
    #[error("{code}")]
    Api { status: u16, code: String },
    /// Something about a person's or device's keys could not be verified.
    #[error("{0}")]
    Trust(String),
    #[error("{0}")]
    Plain(String),
    #[error("unexpected answer")]
    Decode,
}

pub type Result<T> = std::result::Result<T, Error>;

impl Error {
    pub fn trust(message: impl Into<String>) -> Self {
        Self::Trust(message.into())
    }

    pub fn plain(message: impl Into<String>) -> Self {
        Self::Plain(message.into())
    }

    pub fn offline() -> Self {
        Self::Api { status: 0, code: "network_unavailable".into() }
    }

    pub fn code(&self) -> Option<&str> {
        match self {
            Self::Api { code, .. } => Some(code),
            _ => None,
        }
    }

    pub fn is(&self, code: &str) -> bool {
        self.code() == Some(code)
    }

    pub fn status(&self) -> Option<u16> {
        match self {
            Self::Api { status, .. } => Some(*status),
            _ => None,
        }
    }

    /// The number people can report, the same one the website and the Android app show.
    pub fn trace_code(&self) -> String {
        match self {
            Self::Api { status: 0, .. } => "YS-0001".into(),
            Self::Api { status, code } => match KNOWN_CODES.iter().find(|(known, _)| known == code) {
                Some((_, number)) => format!("YS-{number}"),
                None => {
                    let hash = format!("{status}:{code}")
                        .encode_utf16()
                        .fold(0u32, |hash, unit| (hash * 31 + unit as u32) % 1000);
                    format!("YS-{}", 9000 + hash)
                }
            },
            Self::Decode => "YS-0002".into(),
            _ => "YS-0003".into(),
        }
    }

    fn friendly(&self) -> &'static str {
        match self {
            Self::Decode => "We got an unexpected answer from the server. Please try again.",
            Self::Api { status, code } => match (code.as_str(), *status) {
                ("account_banned", _) => "This account is banned.",
                ("sign_in_required", _) => "Sign in to continue.",
                ("blocked", _) => "You can't interact with this account because one of you blocked the other.",
                ("gif_search_limit", _) => "You've searched a lot recently. Try again in a few minutes.",
                ("gif_search_unavailable" | "klipy_not_configured", _) => "GIF search isn't available right now.",
                ("invalid_search", _) => "This search isn't valid. Try something shorter.",
                ("voice_chats_unavailable", _) => "Calls aren't available on this server.",
                ("voice_chat_full", _) => "This call is full.",
                ("dm_call_nobody", _) => "Nobody in this chat can be called right now.",
                ("voice_chat_ended" | "voice_chat_not_found" | "dm_call_ended", _) => "This call has ended.",
                (_, 0) => "You seem to be offline. Check your connection and try again.",
                (_, 408) => "The server took too long to answer. Check your connection and try again.",
                (_, 401) => "Your session has ended. Sign in again.",
                (_, 403) => "You don't have permission to do that.",
                (_, 404) => "We couldn't find what you were looking for.",
                (_, 429) => "Too many requests. Wait a moment, then try again.",
                (_, 500..) => "Something went wrong on our side. Please try again in a moment.",
                _ => "Something went wrong. Please try again.",
            },
            _ => "Something went wrong. Please try again.",
        }
    }

    pub fn message(&self) -> String {
        match self {
            Self::Trust(message) | Self::Plain(message) => message.clone(),
            _ => format!("{} ({})", self.friendly(), self.trace_code()),
        }
    }
}

impl From<reqwest::Error> for Error {
    fn from(error: reqwest::Error) -> Self {
        if error.is_timeout() {
            Self::Api { status: 408, code: "request_timeout".into() }
        } else if error.is_decode() {
            Self::Decode
        } else {
            Self::offline()
        }
    }
}

const KNOWN_CODES: &[(&str, u16)] = &[
    ("invalid_origin", 1001), ("sign_in_required", 1002), ("onboarding_required", 1003), ("account_deleted", 1004),
    ("already_onboarded", 1005), ("invalid_login_state", 1006), ("invalid_provider_identity", 1007),
    ("login_not_configured", 1008), ("provider_unavailable", 1009), ("invalid_login_code", 1010),
    ("invalid_app_redirect", 1011), ("invalid_code_challenge", 1012), ("invalid_cursor", 4001),
    ("avatar_storage_not_configured", 5004), ("avatar_storage_unavailable", 5005), ("invalid_gif_selection", 6001),
    ("invalid_search", 6002), ("gif_search_limit", 6003), ("gif_search_unavailable", 6004), ("klipy_not_configured", 6005),
    ("route_not_found", 7001), ("unexpected_response", 7002), ("blocked", 8004), ("voice_chats_unavailable", 9401),
    ("voice_chat_not_found", 9402), ("voice_chat_ended", 9403), ("voice_chat_full", 9404), ("voice_chat_removed", 9405),
    ("not_in_voice_chat", 9409), ("invalid_user_id", 9413),
];

struct Inner {
    base: String,
    client: reqwest::Client,
    token: RwLock<Option<String>>,
    /// Bumped whenever the server rejects the current token.
    rejected: watch::Sender<u64>,
}

#[derive(Clone)]
pub struct Api(Arc<Inner>);

pub struct Request<'a> {
    pub method: Method,
    pub path: &'a str,
    pub body: Option<String>,
    pub headers: HeaderMap,
    pub timeout: Duration,
}

impl<'a> Request<'a> {
    pub fn new(method: Method, path: &'a str) -> Self {
        Self { method, path, body: None, headers: HeaderMap::new(), timeout: Duration::from_secs(12) }
    }

    pub fn get(path: &'a str) -> Self {
        Self::new(Method::GET, path)
    }

    pub fn json(mut self, body: &impl serde::Serialize) -> Self {
        self.body = Some(serde_json::to_string(body).expect("request bodies always serialize"));
        self
    }

    pub fn raw(mut self, body: String) -> Self {
        self.body = Some(body);
        self
    }

    pub fn timeout(mut self, timeout: Duration) -> Self {
        self.timeout = timeout;
        self
    }
}

impl Api {
    pub fn new(base: &str, token: Option<String>) -> Self {
        // The build contains two TLS backends, and WebSockets (live updates, calls) panic unless
        // one is picked. It fails if that already happened, which is fine.
        let _ = rustls::crypto::aws_lc_rs::default_provider().install_default();
        let client = reqwest::Client::builder()
            .user_agent(concat!("ysocial-desktop/", env!("CARGO_PKG_VERSION")))
            .connect_timeout(Duration::from_secs(10))
            .build()
            .expect("the HTTP client can always be built");
        Self(Arc::new(Inner {
            base: base.trim_end_matches('/').to_owned(),
            client,
            token: RwLock::new(token),
            rejected: watch::channel(0).0,
        }))
    }

    pub fn base(&self) -> &str {
        &self.0.base
    }

    pub fn url(&self, path: &str) -> String {
        if path.starts_with("https://") || path.starts_with("http://") {
            path.to_owned()
        } else {
            format!("{}{path}", self.0.base)
        }
    }

    pub fn token(&self) -> Option<String> {
        self.0.token.read().clone()
    }

    pub fn set_token(&self, token: Option<String>) {
        *self.0.token.write() = token;
    }

    pub fn rejections(&self) -> watch::Receiver<u64> {
        self.0.rejected.subscribe()
    }

    /// Only requests to our own server may carry the session token.
    pub fn is_own(&self, url: &str) -> bool {
        url.strip_prefix(self.base()).is_some_and(|rest| rest.starts_with('/'))
    }

    pub fn builder(&self, method: Method, url: &str) -> reqwest::RequestBuilder {
        let url = self.url(url);
        let mut request = self.0.client.request(method, &url);
        if self.is_own(&url)
            && let Some(token) = self.token()
        {
            request = request.bearer_auth(token);
        }
        request
    }

    pub async fn check(&self, response: reqwest::Response, used: Option<String>) -> Result<reqwest::Response> {
        let status = response.status();
        if status.is_success() {
            return Ok(response);
        }
        #[derive(serde::Deserialize)]
        struct Body {
            error: String,
        }
        let code = response.json::<Body>().await.map(|body| body.error).unwrap_or_else(|_| "unexpected_response".into());
        if status.as_u16() == 401 && used.is_some() && used == self.token() {
            self.0.rejected.send_modify(|count| *count += 1);
        }
        let error = Error::Api { status: status.as_u16(), code };
        tracing::warn!(trace = error.trace_code(), "request failed");
        Err(error)
    }

    pub async fn bytes(&self, request: Request<'_>) -> Result<Vec<u8>> {
        let used = self.token();
        let mut builder = self.builder(request.method, request.path).timeout(request.timeout).headers(request.headers);
        if let Some(body) = request.body {
            builder = builder.header("content-type", "application/json").body(body);
        }
        let response = self.check(builder.send().await?, used).await?;
        Ok(response.bytes().await?.to_vec())
    }

    pub async fn send<T: DeserializeOwned>(&self, request: Request<'_>) -> Result<T> {
        let path = request.path.to_owned();
        let bytes = self.bytes(request).await?;
        // Endpoints without a result answer 204; `()` reads from `null`.
        let text: &[u8] = if bytes.is_empty() { b"null" } else { &bytes };
        serde_json::from_slice(text).map_err(|error| {
            tracing::error!(path, %error, "unexpected response shape");
            Error::Decode
        })
    }

    pub async fn run(&self, request: Request<'_>) -> Result<()> {
        self.bytes(request).await.map(|_| ())
    }

    /// Repeats a read on transient failures. Writes are never repeated on their own.
    pub async fn read<T: DeserializeOwned>(&self, path: &str) -> Result<T> {
        let mut delay = Duration::from_secs(1);
        for attempt in 0.. {
            match self.send(Request::get(path)).await {
                Err(Error::Api { status, .. }) if attempt < 5 && matches!(status, 0 | 408 | 425 | 500 | 502 | 503 | 504) => {
                    tokio::time::sleep(delay).await;
                    delay = (delay * 2).min(Duration::from_secs(30));
                }
                result => return result,
            }
        }
        unreachable!()
    }
}

/// Percent-encodes one path segment or query value like `encodeURIComponent`.
pub fn encode(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for byte in value.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' | b'!' | b'*' | b'\'' | b'(' | b')' => out.push(byte as char),
            _ => out.push_str(&format!("%{byte:02X}")),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn trace_codes_match_the_shared_client() {
        assert_eq!(Error::offline().trace_code(), "YS-0001");
        assert_eq!(Error::Api { status: 401, code: "sign_in_required".into() }.trace_code(), "YS-1002");
        let unknown = Error::Api { status: 409, code: "dm_device_limit".into() }.trace_code();
        assert!(unknown.starts_with("YS-9"), "{unknown}");
    }

    #[test]
    fn the_token_only_goes_to_our_own_server() {
        let api = Api::new("https://ysocial.cc", Some("secret".into()));
        assert!(api.is_own("https://ysocial.cc/api/dms"));
        assert!(!api.is_own("https://ysocial.cc.evil.example/api"));
        assert!(!api.is_own("https://media.example/a.gif"));
    }

    #[test]
    fn encodes_like_the_browser() {
        assert_eq!(encode("a b/ü~"), "a%20b%2F%C3%BC~");
    }
}
