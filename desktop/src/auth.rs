//! Signing in: the browser login with PKCE and the staging personas.

use std::{
    io::{BufRead, BufReader, Write},
    path::PathBuf,
};

use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use futures::channel::mpsc;
use reqwest::Method;
use serde::Deserialize;
use serde_json::json;
use sha2::{Digest, Sha256};

use crate::{
    api::{Api, Error, Request, Result, encode},
    types::Session,
};

const REDIRECT: &str = "ysocial://auth/callback";

pub struct Login {
    pub url: String,
    pub verifier: String,
}

pub fn start(base: &str) -> Login {
    let verifier = URL_SAFE_NO_PAD.encode(rand::random::<[u8; 32]>());
    let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()));
    Login { url: format!("{base}/auth/login?app_redirect={}&code_challenge={challenge}", encode(REDIRECT)), verifier }
}

/// Reads the sign-in redirect. `None` when the link is something else.
pub fn parse_redirect(link: &str) -> Option<std::result::Result<String, String>> {
    let url = url::Url::parse(link).ok()?;
    if url.scheme() != "ysocial" || url.host_str() != Some("auth") || url.path() != "/callback" {
        return None;
    }
    let value = |name: &str| url.query_pairs().find(|(key, _)| key == name).map(|(_, value)| value.into_owned());
    Some(match (value("error"), value("code")) {
        (None, Some(code)) => Ok(code),
        (error, _) => Err(error.unwrap_or_else(|| "invalid_login_code".into())),
    })
}

pub fn login_error(code: &str) -> &'static str {
    match code {
        "account_banned" => "This account is banned.",
        "account_deleted" => "This account was removed.",
        _ => "That didn't work. Give it another try.",
    }
}

#[derive(Deserialize)]
struct Token {
    token: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Persona {
    pub name: String,
    pub description: String,
}

pub async fn exchange(api: &Api, code: &str, verifier: &str) -> Result<String> {
    let request = Request::new(Method::POST, "/auth/app/token").json(&json!({ "code": code, "codeVerifier": verifier }));
    Ok(api.send::<Token>(request).await?.token)
}

pub async fn session(api: &Api) -> Result<Session> {
    api.read("/auth/me").await
}

pub async fn logout(api: &Api) -> Result<()> {
    api.run(Request::new(Method::POST, "/auth/logout")).await
}

/// The test personas of a staging server, or `None` anywhere else.
pub async fn personas(api: &Api) -> Option<Vec<Persona>> {
    #[derive(Deserialize)]
    struct Answer {
        personas: Vec<Persona>,
    }
    api.send::<Answer>(Request::get("/auth/staging/personas")).await.ok().map(|answer| answer.personas)
}

pub async fn persona_login(api: &Api, persona: &str, password: &str) -> Result<String> {
    let body = json!({ "persona": persona, "password": password, "client": "app" });
    let request = Request::new(Method::POST, "/auth/staging/login").json(&body);
    api.send::<Token>(request).await.map(|answer| answer.token).map_err(|error| {
        Error::plain(match error.status() {
            Some(429) => "Too many tries, wait a few minutes.",
            Some(400..500) => "Wrong persona or password.",
            _ => "That didn't work. Give it another try.",
        })
    })
}

/// A program's path for the `Exec` line of a desktop entry. `xdg-open` takes quotes for a part of
/// the path and then finds no program, so only paths that need them get them.
#[cfg(target_os = "linux")]
fn exec(path: &str) -> String {
    if path.chars().all(|c| c.is_alphanumeric() || "/._-+".contains(c)) {
        return path.to_owned();
    }
    // Desktop entries quote with double quotes, and % introduces field codes.
    format!("\"{}\"", path.replace('\\', "\\\\").replace('"', "\\\"").replace('$', "\\$").replace('`', "\\`").replace('%', "%%"))
}

/// Tells the desktop to open `ysocial://` links with this program.
#[cfg(target_os = "linux")]
pub fn register_scheme() -> std::io::Result<()> {
    let Some(dir) = dirs::data_dir().map(|dir| dir.join("applications")) else { return Ok(()) };
    let program = std::env::current_exe()?;
    let program = exec(&program.to_string_lossy());
    let entry = format!(
        "[Desktop Entry]\nType=Application\nName=ysocial\nComment=Messages, calls and screen sharing\nExec={program} %u\nIcon=ysocial\nTerminal=false\nCategories=Network;InstantMessaging;\nStartupWMClass=ysocial\nMimeType=x-scheme-handler/ysocial;\n"
    );
    std::fs::create_dir_all(&dir)?;
    let path = dir.join("ysocial.desktop");
    if std::fs::read_to_string(&path).is_ok_and(|current| current == entry) {
        return Ok(());
    }
    std::fs::write(&path, entry)?;
    if let Some(icons) = dirs::data_dir().map(|dir| dir.join("icons/hicolor/512x512/apps")) {
        std::fs::create_dir_all(&icons)?;
        std::fs::write(icons.join("ysocial.png"), include_bytes!("../assets/icon.png"))?;
    }
    for (command, arguments) in [
        ("update-desktop-database", vec![dir.as_os_str().to_owned()]),
        ("xdg-mime", ["default", "ysocial.desktop", "x-scheme-handler/ysocial"].map(Into::into).to_vec()),
    ] {
        let _ = std::process::Command::new(command).args(arguments).stdout(std::process::Stdio::null()).stderr(std::process::Stdio::null()).status();
    }
    Ok(())
}

#[cfg(not(target_os = "linux"))]
pub fn register_scheme() -> std::io::Result<()> {
    Ok(())
}

#[cfg(unix)]
fn socket_path() -> PathBuf {
    let data = crate::store::data_dir();
    // Socket paths are limited to about a hundred characters, so keep it somewhere short.
    match dirs::runtime_dir() {
        Some(dir) => {
            let digest = Sha256::digest(data.as_os_str().as_encoded_bytes());
            let name: String = digest[..8].iter().map(|byte| format!("{byte:02x}")).collect();
            dir.join(format!("ysocial-{name}.sock"))
        }
        None => data.join("app.sock"),
    }
}

/// Hands `link` to the running app. `true` if there was one, so this process can stop.
#[cfg(unix)]
pub fn hand_over(link: Option<&str>) -> bool {
    let Ok(mut socket) = std::os::unix::net::UnixStream::connect(socket_path()) else { return false };
    writeln!(socket, "{}", link.unwrap_or_default()).is_ok()
}

/// Receives links from later launches; an empty one just asks for the window.
#[cfg(unix)]
pub fn listen() -> std::io::Result<mpsc::UnboundedReceiver<String>> {
    let path = socket_path();
    if let Some(dir) = path.parent() {
        std::fs::create_dir_all(dir)?;
    }
    let _ = std::fs::remove_file(&path);
    let listener = std::os::unix::net::UnixListener::bind(&path)?;
    std::fs::set_permissions(&path, std::os::unix::fs::PermissionsExt::from_mode(0o600))?;
    let (send, receive) = mpsc::unbounded();
    std::thread::Builder::new().name("links".into()).spawn(move || {
        for stream in listener.incoming().flatten() {
            let _ = stream.set_read_timeout(Some(std::time::Duration::from_secs(1)));
            let mut line = String::new();
            let read = BufReader::new(std::io::Read::take(stream, 8192)).read_line(&mut line);
            if read.is_ok() && send.unbounded_send(line.trim().to_owned()).is_err() {
                return;
            }
        }
    })?;
    Ok(receive)
}

#[cfg(not(unix))]
pub fn hand_over(_: Option<&str>) -> bool {
    false
}

#[cfg(not(unix))]
pub fn listen() -> std::io::Result<mpsc::UnboundedReceiver<String>> {
    Ok(mpsc::unbounded().1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[cfg(target_os = "linux")]
    #[test]
    fn only_quotes_paths_that_need_it() {
        assert_eq!(exec("/home/me/target/debug/desktop"), "/home/me/target/debug/desktop");
        assert_eq!(exec("/home/me/my $apps/100%/desktop"), r#""/home/me/my \$apps/100%%/desktop""#);
    }

    #[test]
    fn challenge_belongs_to_the_verifier() {
        let login = start("https://ysocial.cc");
        assert_eq!(login.verifier.len(), 43);
        let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(login.verifier.as_bytes()));
        assert_eq!(login.url, format!("https://ysocial.cc/auth/login?app_redirect=ysocial%3A%2F%2Fauth%2Fcallback&code_challenge={challenge}"));
    }

    #[test]
    fn reads_only_the_login_redirect() {
        assert_eq!(parse_redirect("ysocial://auth/callback?code=abc&onboarding=1"), Some(Ok("abc".into())));
        assert_eq!(parse_redirect("ysocial://auth/callback?error=account_banned"), Some(Err("account_banned".into())));
        assert_eq!(parse_redirect("ysocial://messages/1"), None);
        assert_eq!(parse_redirect("https://auth/callback?code=abc"), None);
    }
}
