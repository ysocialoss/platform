//! What a message's plaintext holds. Mirrors `web/src/features/dms/message-payload.ts`.

use serde::{Deserialize, Serialize};
use serde_json::Value;

const MARKER: char = '\u{1}';
pub const FILE_NAME_LIMIT: usize = 200;
pub const FILE_SIZE_LIMIT: u64 = 25 * 1024 * 1024;
pub const POLL_TITLE_LIMIT: usize = 140;
pub const POLL_OPTION_LIMIT: usize = 60;
pub const POLL_OPTIONS: usize = 6;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GifPart {
    pub url: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub preview_url: Option<String>,
    pub title: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub width: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub height: Option<f64>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PollPart {
    pub title: String,
    pub options: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct VoicePart {
    pub id: String,
    pub key: String,
    pub iv: String,
    pub mime: String,
    pub seconds: f64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub wave: Option<Vec<f32>>,
}

/// An end-to-end encrypted file; its ciphertext is bound to the conversation and id.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct FilePart {
    pub id: String,
    pub key: String,
    pub iv: String,
    pub mime: String,
    pub name: String,
    pub size: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub width: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub height: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub blurhash: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Payload {
    pub text: String,
    pub reply: Option<String>,
    pub gif: Option<GifPart>,
    pub poll: Option<PollPart>,
    pub voice: Option<VoicePart>,
    pub file: Option<FilePart>,
}

fn is_id(value: &str) -> bool {
    value.len() == 36
        && value.bytes().enumerate().all(|(index, byte)| match index {
            8 | 13 | 18 | 23 => byte == b'-',
            _ => matches!(byte, b'0'..=b'9' | b'a'..=b'f'),
        })
}

/// String lengths in the payload rules count UTF-16 units, as in the browser.
pub fn units(text: &str) -> usize {
    text.encode_utf16().count()
}

/// Keeps a display-safe file name: no paths, control or bidi characters.
pub fn clean_file_name(name: &str) -> String {
    let base = name.rsplit(['/', '\\']).next().unwrap_or_default();
    let formatting = |c: char| {
        matches!(c, '\u{ad}' | '\u{600}'..='\u{605}' | '\u{61c}' | '\u{6dd}' | '\u{70f}' | '\u{180e}'
            | '\u{200b}'..='\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2060}'..='\u{2064}' | '\u{2066}'..='\u{206f}' | '\u{feff}'
            | '\u{fff9}'..='\u{fffb}' | '\u{e0001}' | '\u{e0020}'..='\u{e007f}')
    };
    let mut clean = String::new();
    for c in base.chars().filter(|c| !c.is_control() && !formatting(*c)).collect::<String>().trim().chars() {
        if units(&clean) + c.len_utf16() > FILE_NAME_LIMIT {
            break;
        }
        clean.push(c);
    }
    if clean.is_empty() || clean == "." || clean == ".." { "file".into() } else { clean }
}

fn read_gif(value: &Value) -> Option<GifPart> {
    let mut gif: GifPart = serde_json::from_value(value.clone()).ok()?;
    let ok = |url: &str| url.starts_with("https://") && units(url) <= 2048;
    gif.preview_url = gif.preview_url.filter(|url| ok(url));
    (ok(&gif.url) && units(&gif.title) <= 200).then_some(gif)
}

fn read_poll(value: &Value) -> Option<PollPart> {
    let poll: PollPart = serde_json::from_value(value.clone()).ok()?;
    let ok = units(&poll.title) <= POLL_TITLE_LIMIT
        && (2..=POLL_OPTIONS).contains(&poll.options.len())
        && poll.options.iter().all(|option| units(option) <= POLL_OPTION_LIMIT);
    ok.then_some(poll)
}

fn read_voice(value: &Value) -> Option<VoicePart> {
    let mut value = value.clone();
    if !value["wave"].as_array().is_some_and(|wave| wave.len() <= 128 && wave.iter().all(Value::is_number)) {
        value.as_object_mut()?.remove("wave");
    }
    let voice: VoicePart = serde_json::from_value(value).ok()?;
    let ok = is_id(&voice.id) && voice.key.len() <= 64 && voice.iv.len() <= 32 && voice.mime.len() <= 80 && voice.seconds.is_finite();
    ok.then_some(voice)
}

fn is_mime(mime: &str) -> bool {
    let part = |text: &str| {
        text.starts_with(|c: char| c.is_ascii_alphanumeric())
            && text.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"!#$&^_.+-".contains(&byte))
    };
    mime.len() <= 80 && mime.split_once('/').is_some_and(|(kind, sub)| part(kind) && part(sub))
}

fn read_file(value: &Value) -> Option<FilePart> {
    let mut value = value.clone();
    let object = value.as_object_mut()?;
    let dimension = |part: Option<&Value>| part.and_then(Value::as_u64).is_some_and(|part| (1..=20_000).contains(&part));
    let sized = dimension(object.get("width")) && dimension(object.get("height"));
    let hash = object.get("blurhash").and_then(Value::as_str).is_some_and(|hash| (6..=40).contains(&hash.len()) && hash.is_ascii());
    if !sized {
        object.remove("width");
        object.remove("height");
    }
    if !sized || !hash {
        object.remove("blurhash");
    }
    let mut file: FilePart = serde_json::from_value(value).ok()?;
    let ok = is_id(&file.id)
        && file.key.len() <= 64
        && file.iv.len() <= 32
        && is_mime(&file.mime)
        && units(&file.name) <= FILE_NAME_LIMIT
        && file.size <= FILE_SIZE_LIMIT;
    file.mime = file.mime.to_lowercase();
    file.name = clean_file_name(&file.name);
    ok.then_some(file)
}

impl Payload {
    pub fn text(text: impl Into<String>) -> Self {
        Self { text: text.into(), ..Self::default() }
    }

    pub fn encode(&self) -> String {
        #[derive(Serialize)]
        struct Wire<'a> {
            #[serde(skip_serializing_if = "Option::is_none")]
            r: &'a Option<String>,
            #[serde(skip_serializing_if = "str::is_empty")]
            t: &'a str,
            #[serde(skip_serializing_if = "Option::is_none")]
            g: &'a Option<GifPart>,
            #[serde(skip_serializing_if = "Option::is_none")]
            p: &'a Option<PollPart>,
            #[serde(skip_serializing_if = "Option::is_none")]
            v: &'a Option<VoicePart>,
            #[serde(skip_serializing_if = "Option::is_none")]
            f: &'a Option<FilePart>,
        }
        let Self { text, reply, gif, poll, voice, file } = self;
        if reply.is_none() && gif.is_none() && poll.is_none() && voice.is_none() && file.is_none() {
            return text.clone();
        }
        let wire = Wire { r: reply, t: text, g: gif, p: poll, v: voice, f: file };
        format!("{MARKER}{}", serde_json::to_string(&wire).expect("payloads always serialize"))
    }

    pub fn decode(raw: &str) -> Self {
        let Some(rest) = raw.strip_prefix(MARKER) else { return Self::text(raw) };
        let read = || -> Option<Self> {
            let value: Value = serde_json::from_str(rest).ok()?;
            let object = value.as_object()?;
            let text = match object.get("t") {
                None => String::new(),
                Some(text) => text.as_str()?.to_owned(),
            };
            let reply = match object.get("r") {
                None => None,
                Some(reply) => Some(reply.as_str().filter(|id| is_id(id))?.to_owned()),
            };
            Some(Self {
                text,
                reply,
                gif: object.get("g").and_then(read_gif),
                poll: object.get("p").and_then(read_poll),
                voice: object.get("v").and_then(read_voice),
                file: object.get("f").and_then(read_file),
            })
        };
        read().unwrap_or_else(|| Self::text(rest))
    }

    /// The one-line description used in replies and notifications.
    pub fn label(&self) -> String {
        if !self.text.trim().is_empty() {
            return self.text.clone();
        }
        if let Some(file) = &self.file {
            return if file.mime.starts_with("image/") { "Photo".into() } else { format!("File: {}", file.name) };
        }
        if self.voice.is_some() {
            return "Voice message".into();
        }
        if let Some(poll) = &self.poll {
            return format!("Poll: {}", poll.title);
        }
        if self.gif.is_some() { "GIF".into() } else { String::new() }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ID: &str = "0b8f5a0e-7f39-4e0e-9a53-6a6a1c1f7a10";

    #[test]
    fn plain_text_stays_plain() {
        assert_eq!(Payload::text("hi").encode(), "hi");
        assert_eq!(Payload::decode("hi"), Payload::text("hi"));
    }

    #[test]
    fn round_trips_every_part() {
        let payload = Payload {
            text: "look".into(),
            reply: Some(ID.into()),
            poll: Some(PollPart { title: "Lunch?".into(), options: vec!["Yes".into(), "No".into()] }),
            file: Some(FilePart {
                id: ID.into(), key: "k".into(), iv: "i".into(), mime: "image/png".into(), name: "a.png".into(), size: 3,
                width: Some(4), height: Some(5), blurhash: Some("LEHV6nWB2yk8".into()),
            }),
            ..Payload::default()
        };
        assert_eq!(Payload::decode(&payload.encode()), payload);
    }

    #[test]
    fn rejects_bad_parts_but_keeps_the_text() {
        let raw = format!("\u{1}{}", r#"{"t":"x","g":{"url":"http://plain.example/a.gif","title":"a"},"p":{"title":"t","options":["one"]}}"#);
        assert_eq!(Payload::decode(&raw), Payload::text("x"));
        assert_eq!(Payload::decode("\u{1}{\"r\":\"nope\",\"t\":\"x\"}").text, "{\"r\":\"nope\",\"t\":\"x\"}");
    }

    #[test]
    fn file_names_are_safe_to_show_and_save() {
        assert_eq!(clean_file_name("../../etc/passwd"), "passwd");
        assert_eq!(clean_file_name("invoice\u{202e}fdp.exe"), "invoicefdp.exe");
        assert_eq!(clean_file_name(".."), "file");
    }
}
