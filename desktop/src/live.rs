//! The live socket: tells the app what changed, so it can fetch it.

use std::time::Duration;

use futures::{SinkExt, StreamExt, channel::mpsc};
use serde::Deserialize;
use tokio_tungstenite::tungstenite::{Message, client::IntoClientRequest};

use crate::{api::Api, types::Id};

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(tag = "type", rename_all = "lowercase")]
pub enum Event {
    Ready,
    Offline,
    Devices,
    Conversation {
        id: Id,
        #[serde(default)]
        roster: bool,
        #[serde(default)]
        message: Option<Id>,
        #[serde(default)]
        read: Option<bool>,
        #[serde(default)]
        receipts: Option<bool>,
    },
    Typing {
        id: Id,
        #[serde(rename = "userId")]
        user_id: Id,
    },
    Notifications,
    Previews {
        hidden: bool,
    },
    Status {
        status: crate::types::Status,
    },
    Call {
        id: Id,
    },
}

/// Keeps a connection open until dropped.
pub struct Live {
    typing: mpsc::UnboundedSender<Id>,
    task: tokio::task::AbortHandle,
}

impl Drop for Live {
    fn drop(&mut self) {
        self.task.abort();
    }
}

impl Live {
    /// Must be called inside the tokio runtime.
    pub fn connect(api: Api) -> (Self, mpsc::UnboundedReceiver<Event>) {
        let (events, received) = mpsc::unbounded();
        let (typing, frames) = mpsc::unbounded();
        let task = tokio::spawn(run(api, events, frames)).abort_handle();
        (Self { typing, task }, received)
    }

    pub fn typing(&self, conversation: &str) {
        let _ = self.typing.unbounded_send(conversation.to_owned());
    }
}

async fn run(api: Api, events: mpsc::UnboundedSender<Event>, mut frames: mpsc::UnboundedReceiver<Id>) {
    let mut delay = 1000u64;
    loop {
        if let Err(error) = session(&api, &events, &mut frames, &mut delay).await {
            tracing::debug!(%error, "live updates disconnected");
        }
        if events.unbounded_send(Event::Offline).is_err() {
            return;
        }
        tokio::time::sleep(Duration::from_millis(delay + rand::random_range(0..500))).await;
        delay = (delay * 2).min(30_000);
    }
}

async fn session(api: &Api, events: &mpsc::UnboundedSender<Event>, frames: &mut mpsc::UnboundedReceiver<Id>, delay: &mut u64) -> anyhow::Result<()> {
    let url = api.url("/api/dms/live").replacen("http", "ws", 1);
    let mut request = url.into_client_request()?;
    if let Some(token) = api.token() {
        request.headers_mut().insert("authorization", format!("Bearer {token}").parse()?);
    }
    let (socket, _) = tokio::time::timeout(Duration::from_secs(15), tokio_tungstenite::connect_async(request)).await??;
    let (mut sink, mut stream) = socket.split();
    // A sleeping laptop leaves a dead socket behind, which only a ping notices.
    let mut ping = tokio::time::interval(Duration::from_secs(20));
    let mut silent = 0;
    loop {
        tokio::select! {
            message = stream.next() => {
                silent = 0;
                match message {
                    Some(Ok(Message::Text(text))) => {
                        // Event types this version doesn't know are fine to skip.
                        if let Ok(event) = serde_json::from_str::<Event>(&text) {
                            if event == Event::Ready {
                                *delay = 1000;
                            }
                            events.unbounded_send(event)?;
                        }
                    }
                    Some(Ok(Message::Close(_))) | None => return Ok(()),
                    Some(Ok(_)) => {}
                    Some(Err(error)) => return Err(error.into()),
                }
            }
            Some(id) = frames.next() => {
                sink.send(Message::text(serde_json::json!({ "type": "typing", "id": id }).to_string())).await?;
            }
            _ = ping.tick() => {
                silent += 1;
                anyhow::ensure!(silent <= 3, "the server stopped answering");
                sink.send(Message::Ping(Default::default())).await?;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Local servers have no TLS, so nothing else notices when secure sockets are broken.
    #[tokio::test]
    async fn opens_secure_sockets() {
        let server = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let api = Api::new(&format!("https://{}", server.local_addr().unwrap()), None);
        tokio::spawn(async move { drop(server.accept().await) });
        let (events, _received) = mpsc::unbounded();
        let (_typing, mut frames) = mpsc::unbounded();
        assert!(session(&api, &events, &mut frames, &mut 0).await.is_err(), "the server hangs up, but nothing panics");
    }

    /// Reaches the real server over TLS, which turns away a token it does not know.
    #[tokio::test]
    #[ignore = "needs the internet"]
    async fn reaches_production() {
        let api = Api::new("https://ysocial.cc", Some("unknown".into()));
        let (events, _received) = mpsc::unbounded();
        let (_typing, mut frames) = mpsc::unbounded();
        let error = session(&api, &events, &mut frames, &mut 0).await.unwrap_err().to_string();
        assert!(error.contains("403"), "{error}");
        let error = livekit::Room::connect("wss://ysocial.cc", "none", Default::default()).await.err().unwrap().to_string();
        println!("livekit: {error}");
    }

    #[test]
    fn reads_server_events() {
        let parse = |text| serde_json::from_str::<Event>(text).unwrap();
        assert_eq!(parse(r#"{"type":"ready"}"#), Event::Ready);
        assert_eq!(
            parse(r#"{"type":"conversation","id":"a","roster":false,"message":"m"}"#),
            Event::Conversation { id: "a".into(), roster: false, message: Some("m".into()), read: None, receipts: None }
        );
        assert_eq!(parse(r#"{"type":"typing","id":"a","userId":"u"}"#), Event::Typing { id: "a".into(), user_id: "u".into() });
    }
}
