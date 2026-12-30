//! Shapes of the API's JSON answers.

use serde::{Deserialize, Deserializer, Serialize};

pub type Id = String;

/// Message sequences are 64-bit integers sent as strings.
fn sequence<'de, D: Deserializer<'de>>(deserializer: D) -> Result<u64, D::Error> {
    String::deserialize(deserializer)?.parse().map_err(serde::de::Error::custom)
}

/// Accepts anything that parses and drops anything that doesn't, so one odd paint can't break a list.
fn lenient<'de, D: Deserializer<'de>, T: serde::de::DeserializeOwned>(deserializer: D) -> Result<Option<T>, D::Error> {
    let value = Option::<serde_json::Value>::deserialize(deserializer)?;
    Ok(value.and_then(|value| serde_json::from_value(value).ok()))
}

fn yes() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PaintStop {
    pub color: String,
    pub at: f32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum PaintDefinition {
    Linear { angle: f32, #[serde(default)] interpolation: Option<String>, stops: Vec<PaintStop> },
    Radial { shape: String, stops: Vec<PaintStop> },
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Paint {
    pub definition: PaintDefinition,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct User {
    pub id: Id,
    pub handle: String,
    pub display_name: String,
    #[serde(default)]
    pub avatar_url: Option<String>,
    #[serde(default, deserialize_with = "lenient")]
    pub paint: Option<Paint>,
    #[serde(default)]
    pub bio: Option<String>,
    #[serde(default)]
    pub name_paints_disabled: bool,
    #[serde(default)]
    pub name_paint_animations_disabled: bool,
}

impl User {
    pub fn name(&self) -> &str {
        if self.display_name.trim().is_empty() { &self.handle } else { &self.display_name }
    }
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Kind {
    #[default]
    Direct,
    Group,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, PartialOrd, Ord, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Role {
    Owner,
    Admin,
    #[default]
    Member,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum InviteStatus {
    Pending,
    #[default]
    Accepted,
    Declined,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Member {
    #[serde(flatten)]
    pub user: User,
    #[serde(default)]
    pub role: Role,
    #[serde(default)]
    pub status: InviteStatus,
    #[serde(default, deserialize_with = "sequence")]
    pub joined_sequence: u64,
    #[serde(default = "yes")]
    pub receives: bool,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Conversation {
    pub id: Id,
    #[serde(default)]
    pub kind: Kind,
    #[serde(default)]
    pub name: Option<String>,
    #[serde(default)]
    pub role: Role,
    #[serde(default)]
    pub peer: Option<User>,
    #[serde(default)]
    pub members: Vec<Member>,
    pub last_message_at: Option<String>,
    #[serde(default)]
    pub unread: u32,
    #[serde(default)]
    pub request_sent: u32,
    #[serde(default)]
    pub muted: bool,
    pub invited_by: Option<Id>,
    pub invite_status: InviteStatus,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceKeys {
    pub id: Id,
    pub user_id: Id,
    pub encryption_key: String,
    pub signing_key: String,
}

fn first_generation() -> u32 {
    1
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DirectoryDevice {
    #[serde(flatten)]
    pub keys: DeviceKeys,
    pub proof: String,
    pub root: bool,
    #[serde(default = "first_generation")]
    pub generation: u32,
    pub approved_by: Option<Id>,
    pub approval: Option<String>,
    pub revoked_at: Option<String>,
    pub revoked_by: Option<Id>,
    pub revocation: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OwnDevice {
    #[serde(flatten)]
    pub device: DirectoryDevice,
    pub label: String,
    #[serde(default)]
    pub kind: Option<String>,
    #[serde(default)]
    pub recovery: bool,
    pub created_at: String,
}

impl OwnDevice {
    pub fn id(&self) -> &str {
        &self.device.keys.id
    }

    pub fn trusted(&self) -> bool {
        self.device.root || self.device.approval.is_some()
    }

    pub fn revoked(&self) -> bool {
        self.device.revoked_at.is_some()
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WireContext {
    #[serde(default)]
    pub kind: Kind,
    #[serde(default)]
    pub name: Option<String>,
    pub members: Vec<Member>,
    pub devices: Vec<DirectoryDevice>,
    /// People who left; kept so their earlier messages still open and show their name.
    #[serde(default)]
    pub former: Vec<User>,
    #[serde(default)]
    pub request_sent: u32,
    #[serde(default)]
    pub self_opted_out: bool,
    #[serde(default)]
    pub peer_opted_out: bool,
    pub invited_by: Option<Id>,
    pub invite_status: InviteStatus,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CallStatus {
    pub started_at: String,
    pub ended_at: Option<String>,
    pub joined_ids: Vec<Id>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SystemKind {
    Created,
    Added,
    Removed,
    Left,
    Renamed,
    Promoted,
    Demoted,
    IdentityChanged,
    Call,
}

/// Server-written group events; they share the message sequence but carry no ciphertext.
#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SystemEvent {
    #[serde(rename = "type")]
    pub kind: SystemKind,
    pub actor_id: Id,
    #[serde(default)]
    pub target_ids: Vec<Id>,
    #[serde(default)]
    pub name: Option<String>,
    #[serde(default)]
    pub call_id: Option<Id>,
    #[serde(default)]
    pub call: Option<CallStatus>,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Reaction {
    pub user_id: Id,
    pub emoji: String,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Vote {
    pub user_id: Id,
    pub option: usize,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Receipt {
    pub user_id: Id,
    pub read_at: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WireMessage {
    pub id: Id,
    pub sender_id: Id,
    pub sender_device_id: Id,
    pub version: u32,
    pub iv: String,
    pub ciphertext: String,
    pub signature: String,
    #[serde(default)]
    pub kind: Option<String>,
    #[serde(default)]
    pub system: Option<SystemEvent>,
    #[serde(default)]
    pub call: Option<CallStatus>,
    #[serde(default)]
    pub envelope: Option<String>,
    #[serde(deserialize_with = "sequence")]
    pub sequence: u64,
    pub created_at: String,
    #[serde(default)]
    pub edited_at: Option<String>,
    #[serde(default)]
    pub reactions: Vec<Reaction>,
    #[serde(default)]
    pub votes: Vec<Vote>,
    #[serde(default)]
    pub read_by: Vec<Receipt>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct MessagePage {
    pub messages: Vec<WireMessage>,
    pub more: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackfillMessage {
    pub id: Id,
    pub conversation_id: Id,
    pub sender_id: Id,
    pub sender_device_id: Id,
    pub version: u32,
    pub envelope: String,
    pub sequence: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct BackfillPage {
    pub messages: Vec<BackfillMessage>,
    pub more: bool,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LinkPreview {
    #[serde(default)]
    pub kind: Option<String>,
    pub href: String,
    pub title: String,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub site_name: Option<String>,
    #[serde(default)]
    pub image_key: Option<String>,
    #[serde(default)]
    pub icon_key: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Ringing {
    pub user: User,
    pub ring_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WireCall {
    pub id: Id,
    pub conversation_id: Id,
    pub started_by: Id,
    pub started_at: String,
    pub participants: Vec<User>,
    pub ringing: Vec<Ringing>,
    pub my_ring_ms: Option<i64>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CallTicket {
    pub url: String,
    pub token: String,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Gif {
    pub id: String,
    pub title: String,
    pub preview_url: String,
    pub url: String,
    #[serde(default)]
    pub width: Option<f64>,
    #[serde(default)]
    pub height: Option<f64>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Status {
    #[default]
    Online,
    Mobile,
    Idle,
    Dnd,
    Offline,
}

#[derive(Debug, Clone, Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Session {
    pub authenticated: bool,
    pub needs_onboarding: bool,
    pub pending_approval: bool,
    pub ban: Option<serde_json::Value>,
    pub user: Option<User>,
    pub avatar_url: Option<String>,
}

impl Session {
    /// The signed-in person, once their account can actually be used.
    pub fn viewer(&self) -> Option<User> {
        if !self.authenticated || self.needs_onboarding || self.pending_approval || self.ban.is_some() {
            return None;
        }
        self.user.clone().map(|mut user| {
            if user.avatar_url.is_none() {
                user.avatar_url = self.avatar_url.clone();
            }
            user
        })
    }
}
