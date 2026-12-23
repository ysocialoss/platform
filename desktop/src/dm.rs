//! Direct messages: device-signed requests, verified conversation contexts, sending and backfill.

use std::{
    collections::{BTreeMap, HashMap},
    time::Duration,
};

use reqwest::{Method, header::HeaderValue};
use serde::{Deserialize, de::DeserializeOwned};
use serde_json::{Value, json};

use crate::{
    api::{Api, Error, Request, Result, encode},
    crypto::{self, Directory, EncryptedMessage, LocalDevice, fingerprint, format_code, verify_directory},
    payload::Payload,
    store::Store,
    types::*,
};

pub const GROUP_LIMIT: usize = 10;
pub const REQUEST_LIMIT: u32 = 3;
pub const DEVICE_KIND: &str = "desktop";

pub fn device_label() -> String {
    let system = match std::env::consts::OS {
        "linux" => "Linux",
        "macos" => "macOS",
        "windows" => "Windows",
        other => other,
    };
    format!("ysocial on {system}")
}

/// Everything needed to talk to one account's messages.
#[derive(Clone)]
pub struct Dm {
    pub api: Api,
    pub store: Store,
}

#[derive(Clone)]
pub enum Cursor {
    After(u64),
    Before(u64),
}

#[derive(Debug, Clone, Default, Deserialize)]
pub struct Unread {
    pub unread: u32,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Preferences {
    pub enabled: bool,
    #[serde(default = "on")]
    pub read_receipts: bool,
}

fn on() -> bool {
    true
}

fn now_ms() -> i64 {
    chrono::Utc::now().timestamp_millis()
}

fn conversation(id: &str) -> String {
    format!("/api/dms/conversations/{}", encode(id))
}

impl Dm {
    pub fn new(api: Api, store: Store) -> Self {
        Self { api, store }
    }

    fn proven<'a>(device: &LocalDevice, mut request: Request<'a>, binding: &str) -> Request<'a> {
        let (time, signature) = device.access(request.method.as_str(), request.path, binding, now_ms());
        request.headers.insert("x-dm-time", HeaderValue::from_str(&time).expect("digits"));
        request.headers.insert("x-dm-signature", HeaderValue::from_str(&signature).expect("base64"));
        request
    }

    async fn read<T: DeserializeOwned>(&self, device: &LocalDevice, path: &str) -> Result<T> {
        self.api.send(Self::proven(device, Request::get(path), "")).await
    }

    /// Group management requests are signed over their exact JSON body, which ends in the device id.
    async fn signed<T: DeserializeOwned>(&self, device: &LocalDevice, method: Method, path: &str, fields: Value) -> Result<T> {
        let mut fields: Vec<String> = fields
            .as_object()
            .into_iter()
            .flatten()
            .map(|(key, value)| format!("{}:{}", json!(key), value))
            .collect();
        fields.push(format!("\"deviceId\":{}", json!(device.keys.id)));
        let body = format!("{{{}}}", fields.join(","));
        let request = Self::proven(device, Request::new(method, path), &body);
        self.api.send(request.raw(body)).await
    }

    async fn write(&self, method: Method, path: &str, body: Value) -> Result<()> {
        self.api.run(Request::new(method, path).json(&body)).await
    }

    async fn bound(&self, device: &LocalDevice, method: Method, path: &str, body: Value, binding: &str) -> Result<()> {
        self.api.run(Self::proven(device, Request::new(method, path).json(&body), binding)).await
    }

    // Devices

    pub async fn devices(&self) -> Result<Vec<OwnDevice>> {
        #[derive(Deserialize)]
        struct Answer {
            devices: Vec<OwnDevice>,
        }
        Ok(self.api.send::<Answer>(Request::get("/api/dms/devices")).await?.devices)
    }

    fn registration(device: &LocalDevice) -> Value {
        json!({
            "id": device.keys.id, "signingKey": device.keys.signing_key, "encryptionKey": device.keys.encryption_key,
            "proof": device.proof, "label": device_label(), "kind": DEVICE_KIND,
        })
    }

    pub async fn register(&self, device: &LocalDevice) -> Result<()> {
        self.write(Method::POST, "/api/dms/devices", Self::registration(device)).await
    }

    pub async fn register_recovery(&self, device: &LocalDevice) -> Result<()> {
        let body = json!({
            "id": device.keys.id, "signingKey": device.keys.signing_key, "encryptionKey": device.keys.encryption_key,
            "proof": device.proof, "label": "Recovery key", "recovery": true,
        });
        self.write(Method::POST, "/api/dms/devices", body).await
    }

    pub async fn reset(&self, device: &LocalDevice, previous_root_id: &str) -> Result<()> {
        let mut body = Self::registration(device);
        body["previousRootId"] = json!(previous_root_id);
        self.write(Method::POST, "/api/dms/devices/reset", body).await
    }

    pub async fn rename_device(&self, actor: &LocalDevice, id: &str, label: &str) -> Result<()> {
        self.signed(actor, Method::PATCH, &format!("/api/dms/devices/{}", encode(id)), json!({ "label": label })).await
    }

    pub async fn approve(&self, actor: &LocalDevice, target: &DeviceKeys) -> Result<()> {
        let body = json!({ "actorId": actor.keys.id, "signature": actor.sign_approval(target) });
        self.write(Method::POST, &format!("/api/dms/devices/{}/approve", encode(&target.id)), body).await
    }

    pub async fn revoke(&self, actor: &LocalDevice, target_id: &str) -> Result<()> {
        let body = json!({ "actorId": actor.keys.id, "signature": actor.sign_revocation(target_id) });
        self.write(Method::POST, &format!("/api/dms/devices/{}/revoke", encode(target_id)), body).await
    }

    /// Shares message keys this device can open with another device. Returns how many were stored.
    pub async fn backfill(&self, actor: &LocalDevice, target: &DeviceKeys, group: Option<&str>) -> Result<u64> {
        let base = match group {
            Some(id) => format!("{}/devices/{}", conversation(id), encode(&target.id)),
            None if target.user_id != actor.keys.user_id => return Err(Error::trust("The message could not be shared with this device.")),
            None => format!("/api/dms/devices/{}", encode(&target.id)),
        };
        #[derive(Deserialize)]
        struct Stored {
            stored: u64,
        }
        let mut after: Option<String> = None;
        let mut shared = 0;
        loop {
            let cursor = after.map(|after| format!("&after={after}")).unwrap_or_default();
            let page: BackfillPage = self.read(actor, &format!("{base}/backfill?device={}{cursor}", actor.keys.id)).await?;
            let last = page.messages.last().map(|message| message.sequence.clone());
            let (device, keys) = (actor.clone(), target.clone());
            let items: Vec<(String, String)> = tokio::task::spawn_blocking(move || {
                page.messages
                    .iter()
                    .filter_map(|message| Some((message.id.clone(), crypto::rewrap(&device, &keys, message).ok()?)))
                    .collect()
            })
            .await
            .map_err(|_| Error::plain("Older messages could not be shared."))?;
            if !items.is_empty() {
                let body = json!({
                    "deviceId": actor.keys.id,
                    "items": items.iter().map(|(id, envelope)| json!({ "messageId": id, "envelope": envelope })).collect::<Vec<_>>(),
                });
                let path = format!("{base}/envelopes");
                let request = Request::new(Method::POST, &path).json(&body);
                shared += self.api.send::<Stored>(Self::proven(actor, request, &crypto::envelope_binding(&items))).await?.stored;
            }
            match last {
                Some(last) if page.more => after = Some(last),
                _ => return Ok(shared),
            }
        }
    }

    // Account-wide

    pub async fn conversations(&self, device: &LocalDevice) -> Result<Vec<Conversation>> {
        #[derive(Deserialize)]
        struct Answer {
            conversations: Vec<Conversation>,
        }
        let path = format!("/api/dms/conversations?device={}", device.keys.id);
        Ok(self.read::<Answer>(device, &path).await?.conversations)
    }

    pub async fn preferences(&self) -> Result<Preferences> {
        self.api.send(Request::get("/api/dms/preferences")).await
    }

    pub async fn set_read_receipts(&self, enabled: bool) -> Result<()> {
        self.write(Method::PUT, "/api/dms/preferences/read-receipts", json!({ "enabled": enabled })).await
    }

    pub async fn set_messaging(&self, device: &LocalDevice, enabled: bool) -> Result<()> {
        let body = json!({ "deviceId": device.keys.id, "enabled": enabled });
        self.bound(device, Method::PUT, "/api/dms/preferences", body, if enabled { "on" } else { "off" }).await
    }

    pub async fn muted(&self) -> Result<Vec<Id>> {
        #[derive(Deserialize)]
        struct Answer {
            ids: Vec<Id>,
        }
        Ok(self.api.send::<Answer>(Request::get("/api/dms/muted")).await?.ids)
    }

    pub async fn unread(&self) -> Result<Unread> {
        self.api.send(Request::get("/api/dms/unread")).await
    }

    pub async fn read_all(&self, device: &LocalDevice) -> Result<()> {
        self.signed(device, Method::PUT, "/api/dms/read", json!({})).await
    }

    pub async fn open(&self, handle: &str, device: &LocalDevice) -> Result<Id> {
        #[derive(Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct Answer {
            id: Id,
            peer_id: Id,
        }
        let request = Request::new(Method::POST, "/api/dms/conversations").json(&json!({ "handle": handle, "deviceId": device.keys.id }));
        let Answer { id, peer_id } = self.api.send(Self::proven(device, request, handle)).await?;
        self.store.pin_conversation(&device.keys.user_id, &id, &peer_id)?;
        Ok(id)
    }

    pub async fn create_group(&self, handles: &[String], name: Option<&str>, device: &LocalDevice) -> Result<Id> {
        #[derive(Deserialize)]
        struct Answer {
            id: Id,
        }
        let fields = json!({ "handles": handles, "name": name });
        Ok(self.signed::<Answer>(device, Method::POST, "/api/dms/conversations", fields).await?.id)
    }

    pub async fn search_users(&self, query: &str) -> Result<Vec<User>> {
        #[derive(Deserialize)]
        struct Answer {
            users: Vec<User>,
        }
        Ok(self.api.read::<Answer>(&format!("/api/search?type=users&q={}", encode(query))).await?.users)
    }

    pub fn link_preview_asset(kind: &str, url: &str, key: &str) -> String {
        format!("/api/dms/link-preview-{kind}?url={}&key={}", encode(url), encode(key))
    }

    /// One page of GIFs and whether another follows.
    pub async fn search_gifs(&self, query: &str, page: u32) -> Result<(Vec<Gif>, bool)> {
        #[derive(Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct Answer {
            items: Vec<Gif>,
            #[serde(default)]
            has_next: bool,
        }
        let request = Request::new(Method::POST, "/api/banners/gifs/search").json(&json!({ "query": query, "page": page }));
        let answer: Answer = self.api.send(request).await?;
        Ok((answer.items, answer.has_next))
    }

    // One conversation

    pub async fn mute(&self, id: &str, muted: bool) -> Result<()> {
        self.write(Method::PUT, &format!("{}/mute", conversation(id)), json!({ "muted": muted })).await
    }

    pub async fn rename(&self, id: &str, name: Option<&str>, device: &LocalDevice) -> Result<()> {
        self.signed(device, Method::PUT, &conversation(id), json!({ "name": name })).await
    }

    pub async fn add_members(&self, id: &str, handles: &[String], device: &LocalDevice) -> Result<()> {
        self.signed(device, Method::POST, &format!("{}/members", conversation(id)), json!({ "handles": handles })).await
    }

    pub async fn remove_member(&self, id: &str, user_id: &str, device: &LocalDevice) -> Result<()> {
        self.signed(device, Method::DELETE, &format!("{}/members/{}", conversation(id), encode(user_id)), json!({})).await
    }

    pub async fn make_owner(&self, id: &str, user_id: &str, device: &LocalDevice) -> Result<()> {
        let path = format!("{}/members/{}/role", conversation(id), encode(user_id));
        self.signed(device, Method::PUT, &path, json!({ "role": "owner" })).await
    }

    pub async fn leave(&self, id: &str, device: &LocalDevice) -> Result<()> {
        self.signed(device, Method::POST, &format!("{}/leave", conversation(id)), json!({})).await
    }

    pub async fn respond(&self, id: &str, device: &LocalDevice, accept: bool) -> Result<()> {
        let response = if accept { "accepted" } else { "declined" };
        let body = json!({ "deviceId": device.keys.id, "response": response });
        self.bound(device, Method::POST, &format!("{}/invite", conversation(id)), body, response).await
    }

    pub async fn close(&self, id: &str, device: &LocalDevice) -> Result<()> {
        self.bound(device, Method::POST, &format!("{}/close", conversation(id)), json!({ "deviceId": device.keys.id }), "close").await
    }

    pub async fn unblock(&self, id: &str, device: &LocalDevice) -> Result<()> {
        self.bound(device, Method::POST, &format!("{}/unblock", conversation(id)), json!({ "deviceId": device.keys.id }), "unblock").await
    }

    pub async fn messages(&self, id: &str, device: &LocalDevice, cursor: Option<Cursor>) -> Result<MessagePage> {
        let cursor = match cursor {
            None => String::new(),
            Some(Cursor::After(sequence)) => format!("&after={sequence}"),
            Some(Cursor::Before(sequence)) => format!("&before={sequence}"),
        };
        self.read(device, &format!("{}/messages?device={}{cursor}", conversation(id), device.keys.id)).await
    }

    pub async fn message(&self, id: &str, message_id: &str, device: &LocalDevice) -> Result<WireMessage> {
        #[derive(Deserialize)]
        struct Answer {
            message: WireMessage,
        }
        let path = format!("{}/messages/{}?device={}", conversation(id), encode(message_id), device.keys.id);
        Ok(self.read::<Answer>(device, &path).await?.message)
    }

    pub async fn unread_messages(&self, id: &str) -> Result<Vec<Id>> {
        #[derive(Deserialize)]
        struct Answer {
            ids: Vec<Id>,
        }
        let path = format!("{}/unread-messages", conversation(id));
        Ok(self.api.send::<Answer>(Request::get(&path)).await?.ids)
    }

    pub async fn mark_read(&self, id: &str, device: &LocalDevice, message_ids: &[Id]) -> Result<()> {
        let body = json!({ "deviceId": device.keys.id, "messageIds": message_ids });
        self.bound(device, Method::PUT, &format!("{}/read", conversation(id)), body, &json!(message_ids).to_string()).await
    }

    pub async fn send(&self, id: &str, message: &EncryptedMessage) -> Result<()> {
        self.api.run(Request::new(Method::POST, &format!("{}/messages", conversation(id))).json(message)).await
    }

    pub async fn edit(&self, id: &str, message: &EncryptedMessage) -> Result<()> {
        let path = format!("{}/messages/{}", conversation(id), encode(&message.id));
        self.api.run(Request::new(Method::PUT, &path).json(message)).await
    }

    pub async fn remove(&self, id: &str, message_id: &str) -> Result<()> {
        self.api.run(Request::new(Method::DELETE, &format!("{}/messages/{}", conversation(id), encode(message_id)))).await
    }

    pub async fn react(&self, id: &str, message_id: &str, emoji: Option<&str>) -> Result<()> {
        let path = format!("{}/messages/{}/reaction", conversation(id), encode(message_id));
        self.write(Method::PUT, &path, json!({ "emoji": emoji })).await
    }

    pub async fn vote(&self, id: &str, message_id: &str, option: Option<usize>) -> Result<()> {
        let path = format!("{}/messages/{}/vote", conversation(id), encode(message_id));
        self.write(Method::PUT, &path, json!({ "option": option })).await
    }

    /// Uploads ciphertext with a device-signed request, reporting progress from 0 to 1.
    pub async fn upload(&self, id: &str, device: &LocalDevice, attachment_id: &str, data: Vec<u8>, progress: impl Fn(f32) + Send + Sync + 'static) -> Result<()> {
        let path = format!("{}/attachments?device={}", conversation(id), device.keys.id);
        let (time, signature) = device.access("POST", &path, attachment_id, now_ms());
        let total = data.len().max(1);
        let data = bytes_in_chunks(data);
        let mut sent = 0;
        let stream = futures::stream::iter(data.into_iter().map(move |chunk| {
            sent += chunk.len();
            progress(sent as f32 / total as f32);
            Ok::<_, std::io::Error>(chunk)
        }));
        let used = self.api.token();
        let response = self
            .api
            .builder(Method::POST, &path)
            .header("content-type", "application/octet-stream")
            .header("content-length", total)
            .header("x-dm-attachment-id", attachment_id)
            .header("x-dm-time", time)
            .header("x-dm-signature", signature)
            .timeout(Duration::from_secs(600))
            .body(reqwest::Body::wrap_stream(stream))
            .send()
            .await?;
        if response.status().as_u16() == 413 {
            return Err(Error::Api { status: 413, code: "dm_attachment_too_large".into() });
        }
        self.api.check(response, used).await.map(|_| ())
    }

    pub async fn download(&self, id: &str, attachment_id: &str) -> Result<Vec<u8>> {
        let path = format!("{}/attachments/{}", conversation(id), encode(attachment_id));
        self.api.bytes(Request::get(&path).timeout(Duration::from_secs(300))).await.map_err(|error| match error {
            Error::Api { status: status @ 400.., .. } => Error::Api { status, code: "dm_attachment_not_found".into() },
            error => error,
        })
    }

    // Calls

    pub async fn calls(&self) -> Result<Vec<WireCall>> {
        #[derive(Deserialize)]
        struct Answer {
            calls: Vec<WireCall>,
        }
        Ok(self.api.send::<Answer>(Request::get("/api/dms/calls")).await?.calls)
    }

    pub async fn join_call(&self, id: &str, start: bool) -> Result<CallTicket> {
        let path = format!("{}/call", conversation(id));
        self.api.send(Request::new(Method::POST, &path).json(&json!({ "start": start })).timeout(Duration::from_secs(15))).await
    }

    pub async fn call_action(&self, id: &str, action: &str, body: Option<Value>) -> Result<()> {
        let path = format!("{}/call/{action}", conversation(id));
        let mut request = Request::new(Method::POST, &path);
        if let Some(body) = &body {
            request = request.json(body);
        }
        self.api.run(request).await
    }

    // Presence

    /// Whether the account asked for alerts without message text.
    pub async fn hides_previews(&self) -> Result<bool> {
        #[derive(Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct Settings {
            hide_content: bool,
        }
        Ok(self.api.read::<Settings>("/api/notifications/push").await?.hide_content)
    }

    pub async fn set_hides_previews(&self, hidden: bool) -> Result<()> {
        self.api.run(Request::new(Method::PATCH, "/api/notifications/previews").json(&json!({ "hideContent": hidden }))).await
    }

    /// Whether avatars wear their Christmas hats.
    pub async fn christmas(&self) -> Result<bool> {
        #[derive(Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct Celebrations {
            christmas_season: bool,
        }
        Ok(self.api.read::<Celebrations>("/api/celebrations").await?.christmas_season)
    }

    pub async fn presence_seen(&self, away: bool) -> Result<()> {
        self.write(Method::POST, "/api/presence/seen", json!({ "away": away })).await
    }

    pub async fn presence(&self) -> Result<Status> {
        #[derive(Deserialize)]
        struct Answer {
            status: Status,
        }
        Ok(self.api.read::<Answer>("/api/presence").await?.status)
    }

    pub async fn set_presence(&self, status: Status) -> Result<()> {
        self.write(Method::PUT, "/api/presence", json!({ "status": status })).await
    }

    pub async fn presence_of(&self, ids: &[Id]) -> Result<HashMap<Id, Status>> {
        #[derive(Deserialize)]
        struct Answer {
            statuses: HashMap<Id, Status>,
            #[serde(default)]
            mobile: Vec<Id>,
        }
        let Answer { mut statuses, mobile } = self.api.read(&format!("/api/presence/users?ids={}", ids.join(","))).await?;
        for id in mobile {
            if let Some(status) = statuses.get_mut(&id)
                && *status == Status::Online
            {
                *status = Status::Mobile;
            }
        }
        Ok(statuses)
    }

    // Verified contexts

    pub async fn context(&self, id: &str, device: &LocalDevice) -> Result<Context> {
        let wire: WireContext = self.read(device, &format!("{}?device={}", conversation(id), device.keys.id)).await?;
        let (store, id, device) = (self.store.clone(), id.to_owned(), device.clone());
        tokio::task::spawn_blocking(move || Context::verify(&store, &id, &device, wire))
            .await
            .map_err(|_| Error::plain("Something went wrong in Messages. Try again."))?
    }

    pub async fn transmit(&self, out: Outgoing<'_>) -> Result<Context> {
        for attempt in 0.. {
            let context = self.context(out.id, out.device).await?;
            if let Some(peer_id) = out.peer_id
                && context.kind == Kind::Direct
                && context.peer.id != peer_id
            {
                return Err(Error::trust("The conversation participants changed. This conversation is locked."));
            }
            if context.untrusted {
                return Err(Error::trust(match context.kind {
                    Kind::Group => format!("@{}’s security code could not be verified.", context.peer.handle),
                    Kind::Direct => "The contact’s security code could not be verified.".into(),
                }));
            }
            if context.kind == Kind::Direct && !context.unreachable.is_empty() {
                return Err(Error::plain("The other person needs a verified device to receive messages."));
            }
            let recipients: Vec<DeviceKeys> = context.own.active().map(|device| device.keys.clone()).chain(context.recipients.iter().cloned()).collect();
            let (id, message_id, device, text) = (out.id.to_owned(), out.message_id.to_owned(), out.device.clone(), out.payload.to_owned());
            let mut body = tokio::task::spawn_blocking(move || crypto::encrypt_message(&id, &message_id, &device, &recipients, &text))
                .await
                .map_err(|_| Error::plain("The message could not be encrypted."))??;
            body.attachment_id = out.attachment_id.map(str::to_owned);
            let result = if out.edit { self.edit(out.id, &body).await } else { self.send(out.id, &body).await };
            match result {
                Ok(()) => return Ok(context),
                Err(error) if attempt == 0 && error.is("dm_device_roster_changed") => continue,
                Err(error) => return Err(error),
            }
        }
        unreachable!()
    }

    pub async fn decrypt(&self, id: &str, device: &LocalDevice, context: &Context, messages: Vec<WireMessage>) -> Vec<Message> {
        let (id, device, keys) = (id.to_owned(), device.clone(), context.sender_keys.clone());
        tokio::task::spawn_blocking(move || {
            std::thread::scope(|scope| {
                let threads = std::thread::available_parallelism().map_or(2, |count| count.get().min(4));
                let size = messages.len().div_ceil(threads).max(1);
                let parts: Vec<_> = messages
                    .chunks(size)
                    .map(|part| {
                        let (id, device, keys) = (&id, &device, &keys);
                        scope.spawn(move || part.iter().map(|message| Message::open(id, device, keys, message)).collect::<Vec<_>>())
                    })
                    .collect();
                parts.into_iter().flat_map(|part| part.join().unwrap_or_default()).collect()
            })
        })
        .await
        .unwrap_or_default()
    }
}

fn bytes_in_chunks(data: Vec<u8>) -> Vec<Vec<u8>> {
    data.chunks(64 * 1024).map(<[u8]>::to_vec).collect()
}

pub struct Outgoing<'a> {
    pub id: &'a str,
    pub device: &'a LocalDevice,
    /// The person a direct chat was opened with; sending stops if the server names someone else.
    pub peer_id: Option<&'a str>,
    pub message_id: &'a str,
    pub payload: &'a str,
    pub attachment_id: Option<&'a str>,
    pub edit: bool,
}

/// A conversation whose people and devices were all checked.
#[derive(Debug, Clone)]
pub struct Context {
    pub id: Id,
    pub kind: Kind,
    pub name: Option<String>,
    pub me: Member,
    pub members: Vec<Member>,
    pub former: Vec<User>,
    pub others: Vec<Member>,
    /// The person whose security code can't be trusted, else the first other member.
    pub peer: User,
    pub untrusted: bool,
    /// Security codes of everyone else, for the codes panel.
    pub codes: Vec<(User, String, bool)>,
    own: Directory,
    /// Devices other than our own that every send must be encrypted for.
    recipients: Vec<DeviceKeys>,
    /// Active devices of accepted members, who may get older group messages.
    pub history_targets: Vec<DeviceKeys>,
    /// Receiving members with no verified device.
    pub unreachable: Vec<User>,
    pub invite_status: InviteStatus,
    pub invited_by: Option<Id>,
    pub request_sent: u32,
    pub self_opted_out: bool,
    pub peer_opted_out: bool,
    sender_keys: BTreeMap<Id, DeviceKeys>,
}

impl Context {
    fn verify(store: &Store, id: &str, device: &LocalDevice, wire: WireContext) -> Result<Self> {
        let broken = || Error::trust("The conversation participants could not be verified.");
        let unapproved = || Error::trust("This device’s approval could not be verified.");
        let owner = &device.keys.user_id;
        let devices = &wire.devices;
        let me = wire.members.iter().find(|member| member.user.id == *owner).cloned().ok_or_else(broken)?;
        let others: Vec<Member> = wire.members.iter().filter(|member| member.user.id != *owner).cloned().collect();
        if wire.kind == Kind::Direct && (others.len() != 1 || wire.members.len() != 2) {
            return Err(broken());
        }
        let own = verify_directory(owner, devices, None)?.ok_or_else(unapproved)?;
        if !store.trusted_root(owner, &own.root.keys, false)? {
            return Err(unapproved());
        }
        store.remember_removals(owner, &own)?;
        if !own.active().any(|entry| entry.keys == device.keys) {
            return Err(unapproved());
        }
        // Direct chats pin their one peer. Group rosters change, and the server announces each change.
        if wire.kind == Kind::Direct {
            store.pin_conversation(owner, id, &others[0].user.id)?;
        }

        let mut sender_keys: BTreeMap<Id, DeviceKeys> =
            own.verified.values().map(|device| (device.keys.id.clone(), device.keys.clone())).collect();
        let mut learn = |directory: &Directory, trusted: bool| -> Result<()> {
            for keys in store.historical_keys(owner, directory, devices)? {
                sender_keys.insert(keys.id.clone(), keys);
            }
            if trusted {
                sender_keys.extend(directory.verified.values().map(|device| (device.keys.id.clone(), device.keys.clone())));
            }
            Ok(())
        };

        let mut people = Vec::new();
        for member in &others {
            let directory = verify_directory(&member.user.id, devices, None)?;
            let trusted = match &directory {
                Some(directory) => store.accept_root(owner, &directory.root.keys)?,
                None => false,
            };
            if let Some(directory) = &directory {
                if trusted {
                    store.remember_removals(owner, directory)?;
                }
                learn(directory, trusted)?;
            }
            people.push((member, directory, trusted));
        }
        // Former members only ever send old messages, so their keys are used to read, never to encrypt.
        for person in &wire.former {
            if let Some(directory) = verify_directory(&person.id, devices, None)? {
                let trusted = store.accept_root(owner, &directory.root.keys)?;
                learn(&directory, trusted)?;
            }
        }

        let suspicious = |(_, directory, trusted): &&(&Member, Option<Directory>, bool)| directory.is_some() && !trusted;
        let focus = people.iter().find(suspicious).or_else(|| people.first());
        let code = |directory: &Option<Directory>| {
            directory.as_ref().map(|directory| format_code(&fingerprint(&directory.root.keys))).unwrap_or_default()
        };
        let active = |directory: &Option<Directory>| -> Vec<DeviceKeys> {
            directory.iter().flat_map(Directory::active).map(|device| device.keys.clone()).collect()
        };
        let receiving = || people.iter().filter(|(member, ..)| member.receives);
        Ok(Self {
            id: id.to_owned(),
            kind: wire.kind,
            name: wire.name,
            peer: focus.map_or_else(|| me.user.clone(), |(member, ..)| member.user.clone()),
            untrusted: people.iter().any(|person| suspicious(&person)),
            codes: people.iter().map(|(member, directory, trusted)| (member.user.clone(), code(directory), *trusted)).collect(),
            recipients: receiving().flat_map(|(_, directory, _)| active(directory)).collect(),
            unreachable: receiving().filter(|(_, directory, _)| active(directory).is_empty()).map(|(member, ..)| member.user.clone()).collect(),
            history_targets: people
                .iter()
                .filter(|(member, ..)| member.status == InviteStatus::Accepted)
                .flat_map(|(_, directory, _)| active(directory))
                .collect(),
            me,
            others,
            members: wire.members,
            former: wire.former,
            own,
            invite_status: wire.invite_status,
            invited_by: wire.invited_by,
            request_sent: wire.request_sent,
            self_opted_out: wire.self_opted_out,
            peer_opted_out: wire.peer_opted_out,
            sender_keys,
        })
    }

    /// Everyone who has been in the chat, so names resolve for people who since left too.
    pub fn person(&self, id: &str) -> Option<&User> {
        self.members.iter().map(|member| &member.user).chain(&self.former).find(|user| user.id == id)
    }

    /// Whether everything these messages were signed with is known here.
    pub fn knows(&self, messages: &[WireMessage]) -> bool {
        self.untrusted || messages.iter().all(|message| message.kind.as_deref() == Some("system") || self.sender_keys.contains_key(&message.sender_device_id))
    }

    pub fn title(&self) -> String {
        match self.kind {
            Kind::Direct => self.peer.name().to_owned(),
            Kind::Group => group_title(self.name.as_deref(), &self.members, &self.me.user.id),
        }
    }
}

/// A group's name, or its members' first names when it has none.
pub fn group_title(name: Option<&str>, members: &[Member], self_id: &str) -> String {
    if let Some(name) = name.map(str::trim).filter(|name| !name.is_empty()) {
        return name.to_owned();
    }
    let names: Vec<_> = members
        .iter()
        .filter(|member| member.user.id != self_id)
        .map(|member| member.user.name().split_whitespace().next().unwrap_or_default())
        .collect();
    match names.len() {
        0 => "Just you".into(),
        1..=3 => names.join(", "),
        count => format!("{} +{}", names[..3].join(", "), count - 3),
    }
}

/// "a", "a and b", "a, b, and c".
pub fn join_names<S: AsRef<str>>(names: &[S]) -> String {
    match names {
        [] => String::new(),
        [one] => one.as_ref().to_owned(),
        [first, second] => format!("{} and {}", first.as_ref(), second.as_ref()),
        [rest @ .., last] => {
            format!("{}, and {}", rest.iter().map(AsRef::as_ref).collect::<Vec<_>>().join(", "), last.as_ref())
        }
    }
}

/// A message as shown: decrypted, or `None` content when this device can't open it.
#[derive(Debug, Clone, PartialEq)]
pub struct Message {
    pub id: Id,
    pub sender_id: Id,
    pub sequence: u64,
    pub created_at: chrono::DateTime<chrono::Local>,
    pub edited: bool,
    pub content: Option<Payload>,
    pub system: Option<SystemEvent>,
    pub reactions: Vec<Reaction>,
    pub votes: Vec<Vote>,
    pub read_by: Vec<Receipt>,
}

pub fn parse_time(text: &str) -> chrono::DateTime<chrono::Local> {
    chrono::DateTime::parse_from_rfc3339(text).map(|time| time.with_timezone(&chrono::Local)).unwrap_or_default()
}

impl Message {
    fn open(id: &str, device: &LocalDevice, keys: &BTreeMap<Id, DeviceKeys>, message: &WireMessage) -> Self {
        let system = message.system.clone().map(|mut system| {
            if message.call.is_some() {
                system.call = message.call.clone();
            }
            system
        });
        let readable = message.kind.as_deref() != Some("system") && message.envelope.is_some();
        let content = keys
            .get(&message.sender_device_id)
            .filter(|_| readable)
            .and_then(|sender| crypto::decrypt_message(id, device, sender, message).ok())
            .map(|text| Payload::decode(&text));
        Self {
            id: message.id.clone(),
            sender_id: message.sender_id.clone(),
            sequence: message.sequence,
            created_at: parse_time(&message.created_at),
            edited: message.edited_at.is_some(),
            content,
            system,
            reactions: message.reactions.clone(),
            votes: message.votes.clone(),
            read_by: message.read_by.clone(),
        }
    }

    pub fn is_system(&self) -> bool {
        self.system.is_some()
    }
}

/// How far each person has read: `user → (message, when)`. Writing counts as having read.
pub fn seen_positions<'a>(messages: impl IntoIterator<Item = &'a Message>, self_id: &str) -> BTreeMap<Id, (Id, chrono::DateTime<chrono::Local>)> {
    let mut latest = BTreeMap::new();
    for message in messages.into_iter().filter(|message| !message.is_system()) {
        for receipt in &message.read_by {
            if receipt.user_id != self_id && receipt.user_id != message.sender_id {
                latest.insert(receipt.user_id.clone(), (message.id.clone(), parse_time(&receipt.read_at)));
            }
        }
        if message.sender_id != self_id {
            latest.insert(message.sender_id.clone(), (message.id.clone(), message.created_at));
        }
    }
    latest
}

/// What to tell the person when something in Messages fails.
pub fn error_text(error: &Error) -> String {
    let known = error.code().and_then(|code| {
        Some(match code {
            "dm_user_not_found" => "No available user has that handle.",
            "dm_self" => "Choose someone other than yourself.",
            "dm_group_limit" => "Groups can have up to 10 people.",
            "dm_group_forbidden" => "Only the group’s owner or admins can do that.",
            "dm_group_required" => "That only works in group chats.",
            "dm_member_not_found" => "That person isn’t in this group anymore.",
            "dm_identity_changed" => "The account’s chat identity changed. Reload Messages and try again.",
            "dm_device_limit" => "This account has reached its device limit.",
            "dm_device_unverified" => "This device needs to be verified.",
            "invalid_dm_device_access" => "Couldn’t verify this device. Check your system clock and try again.",
            "dm_device_not_found" => "The device request has expired.",
            "dm_device_unavailable" => "The device request has expired or was removed.",
            "dm_device_revoked" => "This device was removed from Messages.",
            "dm_conversation_not_found" | "dm_conversation_unavailable" => "This conversation is unavailable.",
            "dm_recipient_not_enrolled" => "The other person needs to open Messages first.",
            "dm_invite_required" => "Messages are available after the invite is accepted.",
            "dm_request_limit" => "You’ve sent the 3 messages a request allows. You can write again once they accept.",
            "dm_opted_out" => "Messages are turned off for your account. Turn them back on from Chat devices.",
            "dm_recipient_opted_out" => "This person has turned off Messages.",
            "dm_blocked" => "Messages between you and this person are turned off.",
            "dm_block_owner_required" => "Only the person who declined can unblock.",
            "dm_attachment_limit" => "Too many files are waiting to be sent. Try again in a moment.",
            "dm_attachment_unavailable" => "That file is no longer available. Attach it again.",
            "dm_attachment_too_large" => "Files can be up to 25 MB.",
            "avatar_storage_unavailable" => "File storage is unavailable right now. Try again in a moment.",
            "avatar_storage_not_configured" => "File sharing isn’t available on this server.",
            "dm_attachment_not_found" => "This file is no longer available.",
            "dm_message_not_found" => "That message no longer exists.",
            "dm_message_owner_required" => "You can only change your own messages.",
            "invalid_dm_reaction" => "That emoji can’t be used as a reaction.",
            "dm_invite_already_answered" => "This invite has already been answered.",
            "dm_device_roster_changed" => "The verified devices changed. Send again to use the current list.",
            "network_unavailable" => "Couldn't reach Messages. Check your connection and try again.",
            _ => return None,
        })
    });
    known.map(str::to_owned).unwrap_or_else(|| error.message())
}

/// How this device stands with the account, decided before any message is read.
#[derive(Clone)]
pub enum Enrollment {
    Revoked { device: LocalDevice },
    /// Waiting for approval on a verified device.
    Pending { device: LocalDevice, root: DeviceKeys, code: String, label: String },
    /// The account has no room for another device.
    Full { device: LocalDevice, root: DeviceKeys },
    /// The account's chat identity is new to this device and has to be compared by hand.
    Confirm { root: DeviceKeys, code: String, label: String, expected: Option<String>, local_root: bool },
    RecoverySetup { device: LocalDevice },
    Ready { device: LocalDevice, root: DeviceKeys, devices: Vec<OwnDevice>, requests: Vec<(OwnDevice, String)> },
}

pub fn active_recovery(devices: &[OwnDevice]) -> Option<&OwnDevice> {
    devices.iter().find(|entry| entry.recovery && !entry.revoked() && entry.device.approval.is_some())
}

impl Dm {
    pub async fn enroll(&self, user_id: &str) -> Result<Enrollment> {
        let mut devices = self.devices().await?;
        let (store, id) = (self.store.clone(), user_id.to_owned());
        let device = tokio::task::spawn_blocking(move || match store.device(&id)? {
            Some(device) => Ok(device),
            None => store.create_device(&id),
        })
        .await
        .map_err(|_| Error::plain("Could not create this device’s chat keys."))??;
        if devices.is_empty() {
            self.store.set_recovery_required(user_id, true)?;
        }
        if !devices.iter().any(|entry| entry.id() == device.keys.id) {
            if let Err(error) = self.register(&device).await {
                if error.is("dm_device_revoked") {
                    return Ok(Enrollment::Revoked { device });
                }
                if error.is("dm_device_limit")
                    && let Some(root) = devices.iter().find(|entry| entry.device.root)
                {
                    return Ok(Enrollment::Full { root: root.device.keys.clone(), device });
                }
                return Err(error);
            }
            devices = self.devices().await?;
        }
        self.judge(user_id, device, devices).await
    }

    async fn judge(&self, user_id: &str, device: LocalDevice, devices: Vec<OwnDevice>) -> Result<Enrollment> {
        let store = self.store.clone();
        let user_id = user_id.to_owned();
        tokio::task::spawn_blocking(move || {
            let current = devices
                .iter()
                .find(|entry| entry.id() == device.keys.id)
                .ok_or_else(|| Error::trust("This device’s registration could not be found."))?;
            if current.device.keys != device.keys {
                return Err(Error::trust("This device’s chat keys do not match its registration."));
            }
            let root = devices
                .iter()
                .find(|entry| entry.device.root)
                .map(|entry| entry.device.keys.clone())
                .ok_or_else(|| Error::trust("The account’s chat key is missing."))?;
            let list: Vec<DirectoryDevice> = devices.iter().map(|entry| entry.device.clone()).collect();
            let directory = verify_directory(&user_id, &list, None)?;
            let label = current.label.clone();
            if !current.trusted() {
                if directory.is_none() {
                    return Err(Error::trust("The account’s chat key could not be verified."));
                }
                let code = crypto::pairing_code(&root, &device.keys);
                return Ok(Enrollment::Pending { device, root, code, label });
            }
            let directory = directory
                .filter(|directory| directory.verified.contains_key(&device.keys.id))
                .ok_or_else(|| Error::trust("This device’s approval could not be verified."))?;
            let trusted = store.trusted_root(&user_id, &directory.root.keys, current.device.root)?;
            if trusted {
                store.remember_removals(&user_id, &directory)?;
            }
            if current.revoked() {
                return Ok(Enrollment::Revoked { device });
            }
            if !trusted {
                let status = store.root_status(&user_id, &root);
                let local_root = current.device.root;
                let code = if local_root { status.code } else { crypto::pairing_code(&root, &device.keys) };
                return Ok(Enrollment::Confirm { root, code, label, expected: status.known, local_root });
            }
            if store.recovery_required(&user_id) && active_recovery(&devices).is_none() {
                return Ok(Enrollment::RecoverySetup { device });
            }
            let requests = devices
                .iter()
                .filter(|entry| !entry.trusted() && !entry.revoked() && !entry.recovery)
                .map(|entry| (entry.clone(), crypto::pairing_code(&root, &entry.device.keys)))
                .collect();
            Ok(Enrollment::Ready { device, root, devices, requests })
        })
        .await
        .map_err(|_| Error::plain("Something went wrong in Messages. Try again."))?
    }

    /// Verifies this device with a recovery key file and pulls the older messages over.
    pub async fn restore(&self, user_id: &str, device: &LocalDevice, text: String) -> Result<()> {
        let recovery = tokio::task::spawn_blocking(move || LocalDevice::import_text(&text))
            .await
            .map_err(|_| Error::plain("This recovery key file is damaged."))??;
        if recovery.keys.user_id != user_id {
            return Err(Error::plain("This recovery key belongs to a different account."));
        }
        let devices = self.devices().await?;
        devices
            .iter()
            .find(|entry| entry.id() == recovery.keys.id)
            .filter(|entry| entry.recovery && !entry.revoked() && entry.device.approval.is_some() && entry.device.keys == recovery.keys)
            .ok_or_else(|| Error::plain("This recovery key is no longer active. Use the newest recovery key file."))?;
        let list: Vec<DirectoryDevice> = devices.into_iter().map(|entry| entry.device).collect();
        verify_directory(user_id, &list, None)?
            .filter(|directory| directory.verified.contains_key(&recovery.keys.id))
            .ok_or_else(|| Error::plain("This recovery key could not be verified."))?;
        self.approve(&recovery, &device.keys).await?;
        if let Err(error) = self.backfill(&recovery, &device.keys, None).await {
            tracing::warn!(%error, "could not share older messages from the recovery key");
        }
        Ok(())
    }

    pub async fn turn_on_recovery(&self, actor: &LocalDevice, recovery: &LocalDevice, replacing: Option<&str>) -> Result<()> {
        self.register_recovery(recovery).await?;
        self.approve(actor, &recovery.keys).await?;
        if let Some(id) = replacing {
            self.revoke(actor, id).await?;
        }
        self.store.set_recovery_required(&actor.keys.user_id, false)
    }
}
