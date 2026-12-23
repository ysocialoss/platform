//! End-to-end encryption for messages. Byte-for-byte the same protocol as
//! `web/src/features/dms/dm-crypto.ts`, so every client can read every other client's messages.

use std::{
    collections::{BTreeMap, HashMap, HashSet},
    sync::Arc,
};

use aes_gcm::{
    Aes256Gcm, KeyInit,
    aead::{Aead, Payload},
};
use base64::{Engine, engine::general_purpose::STANDARD};
use p256::ecdsa::{
    Signature, SigningKey, VerifyingKey,
    signature::{Signer, Verifier},
};
use p256::pkcs8::{DecodePrivateKey as _, DecodePublicKey as _, EncodePrivateKey as _, EncodePublicKey as _};
use rsa::Oaep;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};

use crate::{
    api::{Error, Result},
    types::{BackfillMessage, DeviceKeys, DirectoryDevice, WireMessage},
};

const VERSION: u32 = 1;
pub const MESSAGE_BYTE_LIMIT: usize = 4000;

/// This device's identity. The private keys never leave the machine.
#[derive(Clone)]
pub struct LocalDevice(Arc<DeviceInner>);

pub struct DeviceInner {
    pub keys: DeviceKeys,
    pub proof: String,
    decryption: rsa::PrivateKey,
    signing: SigningKey,
}

impl std::ops::Deref for LocalDevice {
    type Target = DeviceInner;

    fn deref(&self) -> &DeviceInner {
        &self.0
    }
}

impl std::fmt::Debug for LocalDevice {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "LocalDevice({})", self.keys.id)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct RecoveryFile {
    pub format: String,
    pub version: u32,
    pub user_id: String,
    pub device_id: String,
    pub encryption_key: String,
    pub signing_key: String,
    pub proof: String,
    pub encryption_private_key: String,
    pub signing_private_key: String,
}

const RECOVERY_FORMAT: &str = "ysocial-chat-recovery";
const NOT_RECOVERY: &str = "This is not a recovery key file.";
const DAMAGED_RECOVERY: &str = "This recovery key file is damaged.";

pub fn encode(bytes: impl AsRef<[u8]>) -> String {
    STANDARD.encode(bytes)
}

pub fn decode(text: &str) -> Result<Vec<u8>> {
    STANDARD.decode(text).map_err(|_| Error::trust("The message could not be decrypted."))
}

/// The signed form of a list of fields: compact JSON, exactly like `JSON.stringify`.
fn transcript(fields: Vec<Value>) -> Vec<u8> {
    serde_json::to_vec(&Value::Array(fields)).expect("JSON values always serialize")
}

fn key_fields(keys: &DeviceKeys) -> Vec<Value> {
    vec![json!(keys.user_id), json!(keys.id), json!(keys.encryption_key), json!(keys.signing_key)]
}

fn tagged(tag: &str, rest: impl IntoIterator<Item = Value>) -> Vec<u8> {
    transcript([json!(tag), json!(VERSION)].into_iter().chain(rest).collect())
}

fn device_proof(keys: &DeviceKeys) -> Vec<u8> {
    tagged("ysocial.dm.device", key_fields(keys))
}

fn approval_proof(actor_id: &str, target: &DeviceKeys) -> Vec<u8> {
    tagged("ysocial.dm.approve", std::iter::once(json!(actor_id)).chain(key_fields(target)))
}

fn revocation_proof(actor: &DeviceKeys, target_id: &str) -> Vec<u8> {
    tagged("ysocial.dm.revoke", [json!(actor.id), json!(actor.user_id), json!(target_id)])
}

fn sign(key: &SigningKey, payload: &[u8]) -> String {
    let signature: Signature = key.sign(payload);
    encode(signature.to_bytes())
}

fn verify(keys: &DeviceKeys, payload: &[u8], signature: &str) -> bool {
    let check = || -> Option<bool> {
        let key = VerifyingKey::from_public_key_der(&STANDARD.decode(&keys.signing_key).ok()?).ok()?;
        let signature = Signature::from_slice(&STANDARD.decode(signature).ok()?).ok()?;
        Some(key.verify(payload, &signature).is_ok())
    };
    check().unwrap_or(false)
}

fn rsa_encrypt(public: &str, label: Vec<u8>, data: &[u8]) -> Result<Vec<u8>> {
    let fail = || Error::trust("A device key could not be used.");
    let key = <rsa::PublicKey as rsa::pkcs8::DecodePublicKey>::from_public_key_der(&decode(public)?).map_err(|_| fail())?;
    key.encrypt(&mut rand::rng(), Oaep::<Sha256>::new_with_label(label), data).map_err(|_| fail())
}

fn rsa_decrypt(key: &rsa::PrivateKey, label: Vec<u8>, data: &[u8]) -> Result<Vec<u8>> {
    key.decrypt_blinded(&mut rand::rng(), Oaep::<Sha256>::new_with_label(label), data)
        .map_err(|_| Error::trust("The message could not be decrypted."))
}

fn cipher(key: &[u8]) -> Result<Aes256Gcm> {
    Aes256Gcm::new_from_slice(key).map_err(|_| Error::trust("The message could not be decrypted."))
}

fn aes_encrypt(key: &[u8], iv: &[u8; 12], aad: &[u8], msg: &[u8]) -> Result<Vec<u8>> {
    cipher(key)?
        .encrypt(&(*iv).into(), Payload { msg, aad })
        .map_err(|_| Error::plain("The message could not be encrypted."))
}

fn aes_decrypt(key: &[u8], iv: &[u8], aad: &[u8], msg: &[u8]) -> Result<Vec<u8>> {
    let fail = || Error::trust("The message could not be decrypted.");
    let iv: [u8; 12] = iv.try_into().map_err(|_| fail())?;
    cipher(key)?.decrypt(&iv.into(), Payload { msg, aad }).map_err(|_| fail())
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn code(payload: &[u8]) -> String {
    hex(&Sha256::digest(payload)).to_uppercase()
}

impl LocalDevice {
    pub fn generate(user_id: &str) -> Result<Self> {
        let fail = |_| Error::plain("Could not create this device’s chat keys.");
        let decryption = rsa::PrivateKey::new(&mut rand::rng(), 2048).map_err(fail)?;
        let secret = p256::SecretKey::from_slice(&loop {
            let candidate: [u8; 32] = rand::random();
            if p256::SecretKey::from_slice(&candidate).is_ok() {
                break candidate;
            }
        })
        .map_err(|_| Error::plain("Could not create this device’s chat keys."))?;
        Self::assemble(user_id.to_owned(), uuid::Uuid::new_v4().to_string(), decryption, SigningKey::from(secret))
    }

    fn assemble(user_id: String, id: String, decryption: rsa::PrivateKey, signing: SigningKey) -> Result<Self> {
        let fail = || Error::plain("Could not create this device’s chat keys.");
        let encryption_key = rsa::pkcs8::EncodePublicKey::to_public_key_der(&rsa::PublicKey::from(&decryption)).map_err(|_| fail())?;
        let signing_key = signing.verifying_key().to_public_key_der().map_err(|_| fail())?;
        let keys = DeviceKeys { id, user_id, encryption_key: encode(encryption_key), signing_key: encode(signing_key) };
        let proof = sign(&signing, &device_proof(&keys));
        Ok(Self(Arc::new(DeviceInner { keys, proof, decryption, signing })))
    }

    /// The recovery file format doubles as how this app stores its own keys.
    pub fn export(&self) -> Result<RecoveryFile> {
        let fail = || Error::plain("Could not save the chat keys.");
        let encryption = rsa::pkcs8::EncodePrivateKey::to_pkcs8_der(&self.decryption).map_err(|_| fail())?;
        let signing = self.signing.to_pkcs8_der().map_err(|_| fail())?;
        Ok(RecoveryFile {
            format: RECOVERY_FORMAT.into(),
            version: 1,
            user_id: self.keys.user_id.clone(),
            device_id: self.keys.id.clone(),
            encryption_key: self.keys.encryption_key.clone(),
            signing_key: self.keys.signing_key.clone(),
            proof: self.proof.clone(),
            encryption_private_key: encode(encryption.as_bytes()),
            signing_private_key: encode(signing.as_bytes()),
        })
    }

    pub fn import(file: &RecoveryFile) -> Result<Self> {
        if file.format != RECOVERY_FORMAT || file.version != 1 {
            return Err(Error::plain(NOT_RECOVERY));
        }
        let open = || -> Option<Self> {
            let decryption =
                <rsa::PrivateKey as rsa::pkcs8::DecodePrivateKey>::from_pkcs8_der(&decode(&file.encryption_private_key).ok()?).ok()?;
            let signing = SigningKey::from_pkcs8_der(&decode(&file.signing_private_key).ok()?).ok()?;
            let device = Self::assemble(file.user_id.clone(), file.device_id.clone(), decryption, signing).ok()?;
            // Recomputing the public halves proves the private keys belong to them.
            let same = device.keys.encryption_key == file.encryption_key && device.keys.signing_key == file.signing_key;
            (same && verify(&device.keys, &device_proof(&device.keys), &file.proof)).then(|| {
                let DeviceInner { keys, decryption, signing, .. } = Arc::into_inner(device.0).expect("not shared yet");
                Self(Arc::new(DeviceInner { keys, proof: file.proof.clone(), decryption, signing }))
            })
        };
        open().ok_or_else(|| Error::plain(DAMAGED_RECOVERY))
    }

    pub fn import_text(text: &str) -> Result<Self> {
        let file: RecoveryFile = serde_json::from_str(text).map_err(|_| Error::plain(NOT_RECOVERY))?;
        Self::import(&file)
    }

    pub fn sign_approval(&self, target: &DeviceKeys) -> String {
        sign(&self.signing, &approval_proof(&self.keys.id, target))
    }

    pub fn sign_revocation(&self, target_id: &str) -> String {
        sign(&self.signing, &revocation_proof(&self.keys, target_id))
    }

    /// Headers proving a request comes from this device: `(x-dm-time, x-dm-signature)`.
    pub fn access(&self, method: &str, path: &str, binding: &str, now_ms: i64) -> (String, String) {
        let time = now_ms.to_string();
        let payload = tagged(
            "ysocial.dm.access",
            [json!(self.keys.user_id), json!(self.keys.id), json!(method), json!(path), json!(binding), json!(time)],
        );
        let signature = sign(&self.signing, &payload);
        (time, signature)
    }
}

pub fn fingerprint(root: &DeviceKeys) -> String {
    code(&tagged("ysocial.dm.identity", key_fields(root)))
}

pub fn pairing_code(root: &DeviceKeys, target: &DeviceKeys) -> String {
    let mut digest = code(&tagged("ysocial.dm.pair.request", key_fields(root).into_iter().chain(key_fields(target))));
    digest.truncate(16);
    digest
}

pub fn format_code(code: &str) -> String {
    code.as_bytes().chunks(4).map(|part| std::str::from_utf8(part).unwrap_or_default()).collect::<Vec<_>>().join(" ")
}

/// A person's devices, checked back to the one that started their chat identity.
#[derive(Debug, Clone)]
pub struct Directory {
    pub root: DirectoryDevice,
    pub verified: BTreeMap<String, DirectoryDevice>,
}

impl Directory {
    pub fn active(&self) -> impl Iterator<Item = &DirectoryDevice> {
        self.verified.values().filter(|device| device.revoked_at.is_none())
    }
}

pub fn verify_directory(user_id: &str, devices: &[DirectoryDevice], generation: Option<u32>) -> Result<Option<Directory>> {
    let broken = || Error::trust("The device list could not be verified.");
    let certified: Vec<_> = devices
        .iter()
        .filter(|device| device.keys.user_id == user_id && (device.root || device.approved_by.is_some()))
        .collect();
    let current = generation.unwrap_or_else(|| certified.iter().map(|device| device.generation).max().unwrap_or(0));
    let devices: Vec<_> = certified.into_iter().filter(|device| device.generation == current).collect();
    if devices.is_empty() {
        return Ok(None);
    }
    let roots: Vec<_> = devices.iter().filter(|device| device.root).collect();
    let remaining: HashMap<&str, &DirectoryDevice> =
        devices.iter().filter(|device| !device.root).map(|device| (device.keys.id.as_str(), *device)).collect();
    let [root] = roots.as_slice() else { return Err(broken()) };
    if root.approved_by.is_some()
        || root.approval.is_some()
        || remaining.len() != devices.len() - 1
        || remaining.contains_key(root.keys.id.as_str())
        || !verify(&root.keys, &device_proof(&root.keys), &root.proof)
    {
        return Err(broken());
    }

    let mut verified = BTreeMap::from([(root.keys.id.clone(), (**root).clone())]);
    for start in remaining.values() {
        let mut chain = Vec::new();
        let mut seen = HashSet::new();
        let mut next = Some(*start);
        while let Some(device) = next {
            if verified.contains_key(&device.keys.id) || !seen.insert(device.keys.id.as_str()) {
                break;
            }
            chain.push(device);
            next = device
                .approved_by
                .as_deref()
                .and_then(|id| remaining.get(id).copied().or_else(|| (id == root.keys.id).then_some(**root)));
        }
        let mut approver = next.filter(|device| verified.contains_key(&device.keys.id)).ok_or_else(broken)?;
        for entry in chain.into_iter().rev() {
            let approved = entry
                .approval
                .as_deref()
                .is_some_and(|approval| verify(&approver.keys, &approval_proof(&approver.keys.id, &entry.keys), approval));
            if !approved || !verify(&entry.keys, &device_proof(&entry.keys), &entry.proof) {
                return Err(broken());
            }
            verified.insert(entry.keys.id.clone(), entry.clone());
            approver = entry;
        }
    }

    for entry in verified.values() {
        if entry.revoked_at.is_none() && entry.revoked_by.is_none() && entry.revocation.is_none() {
            continue;
        }
        let actor = entry.revoked_by.as_ref().and_then(|id| verified.get(id));
        let valid = match (&entry.revoked_at, actor, &entry.revocation) {
            (Some(_), Some(actor), Some(revocation)) => {
                actor.keys.id != entry.keys.id && verify(&actor.keys, &revocation_proof(&actor.keys, &entry.keys.id), revocation)
            }
            _ => false,
        };
        if !valid {
            return Err(Error::trust("A device removal could not be verified."));
        }
    }
    Ok(Some(Directory { root: (**root).clone(), verified }))
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EncryptedMessage {
    pub id: String,
    pub sender_device_id: String,
    pub version: u32,
    pub iv: String,
    pub ciphertext: String,
    pub signature: String,
    pub envelopes: BTreeMap<String, String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub attachment_id: Option<String>,
}

struct MessageContext<'a> {
    conversation: &'a str,
    message: &'a str,
    sender: &'a str,
    device: &'a str,
}

impl MessageContext<'_> {
    fn fields(&self) -> [Value; 5] {
        [json!(VERSION), json!(self.conversation), json!(self.message), json!(self.sender), json!(self.device)]
    }

    fn build(&self, tag: &str, rest: impl IntoIterator<Item = Value>) -> Vec<u8> {
        transcript(std::iter::once(json!(tag)).chain(self.fields()).chain(rest).collect())
    }

    fn body(&self) -> Vec<u8> {
        self.build("ysocial.dm.body", [])
    }

    fn envelope(&self, device_id: &str) -> Vec<u8> {
        self.build("ysocial.dm.envelope", [json!(device_id)])
    }

    fn proof(&self, iv: &str, ciphertext: &str) -> Vec<u8> {
        self.build("ysocial.dm.message", [json!(iv), json!(ciphertext)])
    }
}

pub fn encrypt_message<'a>(
    conversation_id: &str,
    message_id: &str,
    sender: &LocalDevice,
    recipients: impl IntoIterator<Item = &'a DeviceKeys>,
    text: &str,
) -> Result<EncryptedMessage> {
    if text.is_empty() || text.len() > MESSAGE_BYTE_LIMIT {
        return Err(Error::plain("Message length is out of range."));
    }
    let context = MessageContext {
        conversation: conversation_id,
        message: message_id,
        sender: &sender.keys.user_id,
        device: &sender.keys.id,
    };
    let nonce: [u8; 12] = rand::random();
    let key: [u8; 32] = rand::random();
    let iv = encode(nonce);
    let ciphertext = encode(aes_encrypt(&key, &nonce, &context.body(), text.as_bytes())?);
    let envelopes = recipients
        .into_iter()
        .map(|device| Ok((device.id.clone(), encode(rsa_encrypt(&device.encryption_key, context.envelope(&device.id), &key)?))))
        .collect::<Result<_>>()?;
    let signature = sign(&sender.signing, &context.proof(&iv, &ciphertext));
    Ok(EncryptedMessage {
        id: message_id.to_owned(),
        sender_device_id: sender.keys.id.clone(),
        version: VERSION,
        iv,
        ciphertext,
        signature,
        envelopes,
        attachment_id: None,
    })
}

pub fn decrypt_message(conversation_id: &str, recipient: &LocalDevice, sender: &DeviceKeys, message: &WireMessage) -> Result<String> {
    if message.version != VERSION || message.sender_id != sender.user_id || message.sender_device_id != sender.id {
        return Err(Error::trust("The message sender could not be verified."));
    }
    let context = MessageContext {
        conversation: conversation_id,
        message: &message.id,
        sender: &message.sender_id,
        device: &message.sender_device_id,
    };
    if !verify(sender, &context.proof(&message.iv, &message.ciphertext), &message.signature) {
        return Err(Error::trust("The message signature could not be verified."));
    }
    let envelope = message.envelope.as_deref().ok_or_else(|| Error::trust("The message could not be decrypted."))?;
    let key = rsa_decrypt(&recipient.decryption, context.envelope(&recipient.keys.id), &decode(envelope)?)?;
    let plain = aes_decrypt(&key, &decode(&message.iv)?, &context.body(), &decode(&message.ciphertext)?)?;
    String::from_utf8(plain).map_err(|_| Error::trust("The message could not be decrypted."))
}

/// Re-wraps a message's key so another device can open it. The message itself stays as sent.
pub fn rewrap(actor: &LocalDevice, target: &DeviceKeys, message: &BackfillMessage) -> Result<String> {
    if message.version != VERSION || target.id == actor.keys.id {
        return Err(Error::trust("The message could not be shared with this device."));
    }
    let context = MessageContext {
        conversation: &message.conversation_id,
        message: &message.id,
        sender: &message.sender_id,
        device: &message.sender_device_id,
    };
    let key = rsa_decrypt(&actor.decryption, context.envelope(&actor.keys.id), &decode(&message.envelope)?)?;
    Ok(encode(rsa_encrypt(&target.encryption_key, context.envelope(&target.id), &key)?))
}

pub fn envelope_binding(items: &[(String, String)]) -> String {
    let lines = items.iter().map(|(id, envelope)| format!("{id}:{envelope}")).collect::<Vec<_>>().join("\n");
    hex(&Sha256::digest(lines.as_bytes()))
}

/// Ciphertext limit enforced by the API; AES-GCM adds a 16 byte tag.
pub const FILE_BYTE_LIMIT: usize = 25 * 1024 * 1024 - 16;

/// Binds a file's ciphertext to its conversation and attachment id so it can't be swapped for another.
pub fn file_binding(conversation_id: &str, attachment_id: &str) -> Vec<u8> {
    tagged("ysocial.dm.file", [json!(conversation_id), json!(attachment_id)])
}

pub struct EncryptedFile {
    pub data: Vec<u8>,
    pub key: String,
    pub iv: String,
}

pub fn encrypt_file(plain: &[u8], binding: &[u8]) -> Result<EncryptedFile> {
    let key: [u8; 32] = rand::random();
    let iv: [u8; 12] = rand::random();
    Ok(EncryptedFile { data: aes_encrypt(&key, &iv, binding, plain)?, key: encode(key), iv: encode(iv) })
}

pub fn decrypt_file(data: &[u8], key: &str, iv: &str, binding: &[u8]) -> Result<Vec<u8>> {
    aes_decrypt(&decode(key)?, &decode(iv)?, binding, data)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Written by the web client's code; see tests/web-vectors.ts.
    fn vectors() -> Value {
        serde_json::from_str(include_str!("../tests/web-vectors.json")).unwrap()
    }

    fn text(value: &Value) -> &str {
        value.as_str().unwrap()
    }

    #[test]
    fn opens_what_the_web_client_wrote() {
        let web = vectors();
        let peer = LocalDevice::import_text(text(&web["peer"])).unwrap();
        let devices: Vec<DirectoryDevice> = serde_json::from_value(web["directory"].clone()).unwrap();
        let directory = verify_directory("alice", &devices, None).unwrap().unwrap();
        assert_eq!(directory.verified.len(), 2);
        assert_eq!(directory.active().count(), 1);
        let root = &directory.root.keys;
        assert_eq!(fingerprint(root), text(&web["fingerprint"]));
        assert_eq!(pairing_code(root, &devices[1].keys), text(&web["pairing"]));

        let conversation = text(&web["conversationId"]);
        let message: WireMessage = serde_json::from_value(web["message"].clone()).unwrap();
        assert_eq!(decrypt_message(conversation, &peer, root, &message).unwrap(), text(&web["text"]));
        assert!(decrypt_message("elsewhere", &peer, root, &message).is_err());

        let file = &web["file"];
        let data = decode(text(&file["data"])).unwrap();
        let binding = file_binding(conversation, text(&web["attachmentId"]));
        let plain = decrypt_file(&data, text(&file["key"]), text(&file["iv"]), &binding).unwrap();
        assert_eq!(plain, text(&web["text"]).as_bytes());
        assert!(decrypt_file(&data, text(&file["key"]), text(&file["iv"]), b"").is_err());
        let items = [("a".to_owned(), "b".to_owned()), ("c".to_owned(), "d".to_owned())];
        assert_eq!(envelope_binding(&items), text(&web["binding"]));
    }

    #[test]
    fn refuses_a_tampered_directory() {
        let devices: Vec<DirectoryDevice> = serde_json::from_value(vectors()["directory"].clone()).unwrap();
        let mut unapproved = devices.clone();
        unapproved[1].approval = Some(devices[0].proof.clone());
        assert!(verify_directory("alice", &unapproved, None).is_err());
        let mut revived = devices.clone();
        revived[1].revoked_at = None;
        assert!(verify_directory("alice", &revived, None).is_err());
        assert!(verify_directory("bob", &devices, None).unwrap().is_none());
    }

    #[test]
    fn round_trips_between_devices() {
        let web = vectors();
        let conversation = text(&web["conversationId"]);
        let sender = LocalDevice::generate("alice").unwrap();
        let recipient = LocalDevice::generate("bob").unwrap();
        let message_text = text(&web["text"]);
        let sent = encrypt_message(conversation, "22222222-2222-4222-8222-222222222222", &sender, [&recipient.keys], message_text).unwrap();
        let mut wire = serde_json::to_value(&sent).unwrap();
        wire["envelope"] = wire["envelopes"][&recipient.keys.id].clone();
        wire["senderId"] = json!("alice");
        wire["sequence"] = json!("1");
        wire["createdAt"] = json!("2026-01-01T00:00:00Z");
        let received: WireMessage = serde_json::from_value(wire.clone()).unwrap();
        assert_eq!(decrypt_message(conversation, &recipient, &sender.keys, &received).unwrap(), message_text);

        let file = encrypt_file(message_text.as_bytes(), &file_binding(conversation, text(&web["attachmentId"]))).unwrap();
        // `node tests/web-vectors.ts check <file>` opens these with the web client's code.
        if let Ok(path) = std::env::var("YSOCIAL_VECTORS_OUT") {
            let mut keys = serde_json::to_value(&sender.keys).unwrap();
            keys["proof"] = json!(sender.proof);
            let mut root = keys.clone();
            for (field, value) in [("root", json!(true)), ("generation", json!(1))] {
                root[field] = value;
            }
            let out = json!({
                "sender": keys, "directory": [root], "message": wire,
                "recipient": serde_json::to_string(&recipient.export().unwrap()).unwrap(),
                "file": { "data": encode(&file.data), "key": file.key, "iv": file.iv },
            });
            std::fs::write(path, out.to_string()).unwrap();
        }
    }
}
