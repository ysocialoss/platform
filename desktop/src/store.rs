//! Everything the app keeps on disk: the session, this device's chat keys, the security codes it
//! has pinned, and preferences. Files are only readable by the current user.

use std::{
    collections::BTreeMap,
    fs,
    io::Write,
    path::{Path, PathBuf},
    sync::Arc,
};

use parking_lot::Mutex;
use serde::{Deserialize, Serialize, de::DeserializeOwned};

use crate::{
    api::{Error, Result},
    audio::NoiseFilter,
    crypto::{Directory, LocalDevice, RecoveryFile, fingerprint, verify_directory},
    types::{DeviceKeys, DirectoryDevice},
};

pub fn data_dir() -> PathBuf {
    std::env::var_os("YSOCIAL_DATA_DIR")
        .map(PathBuf::from)
        .or_else(|| dirs::data_dir().map(|dir| dir.join("ysocial")))
        .unwrap_or_else(|| PathBuf::from(".ysocial"))
}

/// Writes through a private temporary file, so a crash can't leave a half-written one behind.
pub fn write_private(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    let dir = path.parent().unwrap_or(Path::new("."));
    let mut builder = fs::DirBuilder::new();
    builder.recursive(true);
    #[cfg(unix)]
    std::os::unix::fs::DirBuilderExt::mode(&mut builder, 0o700);
    builder.create(dir)?;
    let temporary = path.with_extension(format!("tmp-{}", uuid::Uuid::new_v4().simple()));
    let mut options = fs::OpenOptions::new();
    options.write(true).create_new(true);
    #[cfg(unix)]
    std::os::unix::fs::OpenOptionsExt::mode(&mut options, 0o600);
    let mut file = options.open(&temporary)?;
    file.write_all(bytes)?;
    file.sync_all()?;
    fs::rename(&temporary, path).inspect_err(|_| {
        let _ = fs::remove_file(&temporary);
    })
}

/// `Ok(None)` only when the file doesn't exist; a damaged file is an error, never a fresh start.
fn read_json<T: DeserializeOwned>(path: &Path) -> std::io::Result<Option<T>> {
    match fs::read(path) {
        Ok(bytes) => serde_json::from_slice(&bytes).map(Some).map_err(std::io::Error::other),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(error) => Err(error),
    }
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
struct IdentityPin {
    current: String,
    #[serde(default)]
    previous: Vec<String>,
}

#[derive(Debug, Default, Serialize, Deserialize)]
#[serde(default)]
struct Vault {
    token: Option<String>,
    devices: BTreeMap<String, RecoveryFile>,
    /// `owner:user` → the security code last accepted for that person.
    identities: BTreeMap<String, IdentityPin>,
    /// `owner:conversation` → the one person a direct chat belongs to.
    conversations: BTreeMap<String, String>,
    /// `owner:user` → devices that were removed and may never come back.
    removed: BTreeMap<String, Vec<String>>,
    /// Accounts that still have to save a recovery key before chatting.
    recovery_required: Vec<String>,
}

struct Inner {
    path: PathBuf,
    vault: Mutex<Vault>,
}

/// The account data of one server.
#[derive(Clone)]
pub struct Store(Arc<Inner>);

pub struct RootStatus {
    pub known: Option<String>,
    previous: Vec<String>,
    pub code: String,
    pub trusted: bool,
}

impl Store {
    pub fn open(server: &str) -> Result<Self> {
        let host: String = server
            .trim_start_matches("https://")
            .trim_start_matches("http://")
            .chars()
            .map(|c| if c.is_ascii_alphanumeric() || c == '.' || c == '-' { c } else { '_' })
            .collect();
        Self::at(data_dir().join(host).join("account.json"))
    }

    fn at(path: PathBuf) -> Result<Self> {
        let vault = read_json(&path)
            .map_err(|error| Error::plain(format!("The saved chat keys in {} could not be opened: {error}", path.display())))?
            .unwrap_or_default();
        Ok(Self(Arc::new(Inner { path, vault: Mutex::new(vault) })))
    }

    fn change<T>(&self, edit: impl FnOnce(&mut Vault) -> Result<T>) -> Result<T> {
        let mut vault = self.0.vault.lock();
        let before = serde_json::to_vec(&*vault).map_err(|_| Error::plain("The chat keys could not be saved."))?;
        let result = edit(&mut vault)?;
        let after = serde_json::to_vec_pretty(&*vault).map_err(|_| Error::plain("The chat keys could not be saved."))?;
        if let Err(error) = write_private(&self.0.path, &after) {
            *vault = serde_json::from_slice(&before).unwrap_or_default();
            return Err(Error::plain(format!("The chat keys could not be saved: {error}")));
        }
        Ok(result)
    }

    pub fn token(&self) -> Option<String> {
        self.0.vault.lock().token.clone()
    }

    pub fn set_token(&self, token: Option<String>) -> Result<()> {
        self.change(|vault| {
            vault.token = token;
            Ok(())
        })
    }

    pub fn device(&self, user_id: &str) -> Result<Option<LocalDevice>> {
        let file = self.0.vault.lock().devices.get(user_id).cloned();
        file.map(|file| LocalDevice::import(&file).map_err(|_| Error::plain("This device’s chat keys could not be opened."))).transpose()
    }

    pub fn create_device(&self, user_id: &str) -> Result<LocalDevice> {
        let device = LocalDevice::generate(user_id)?;
        let file = device.export()?;
        self.change(|vault| {
            vault.devices.insert(user_id.to_owned(), file);
            Ok(())
        })?;
        Ok(device)
    }

    pub fn clear_revoked_device(&self, device: &LocalDevice) -> Result<()> {
        self.change(|vault| {
            if vault.devices.get(&device.keys.user_id).is_some_and(|saved| saved.device_id == device.keys.id) {
                vault.devices.remove(&device.keys.user_id);
            }
            Ok(())
        })
    }

    pub fn recovery_required(&self, user_id: &str) -> bool {
        self.0.vault.lock().recovery_required.iter().any(|id| id == user_id)
    }

    pub fn set_recovery_required(&self, user_id: &str, required: bool) -> Result<()> {
        if self.recovery_required(user_id) == required {
            return Ok(());
        }
        self.change(|vault| {
            vault.recovery_required.retain(|id| id != user_id);
            if required {
                vault.recovery_required.push(user_id.to_owned());
            }
            Ok(())
        })
    }

    pub fn root_status(&self, owner: &str, root: &DeviceKeys) -> RootStatus {
        let code = fingerprint(root);
        let pin = self.0.vault.lock().identities.get(&format!("{owner}:{}", root.user_id)).cloned();
        let known = pin.as_ref().map(|pin| pin.current.clone());
        RootStatus { trusted: known.as_deref() == Some(&code), known, previous: pin.map(|pin| pin.previous).unwrap_or_default(), code }
    }

    pub fn trusted_root(&self, owner: &str, root: &DeviceKeys, allow_first_use: bool) -> Result<bool> {
        let status = self.root_status(owner, root);
        if status.trusted {
            return Ok(true);
        }
        if status.known.is_some() || !allow_first_use {
            return Ok(false);
        }
        self.confirm_root(owner, root, None)?;
        Ok(true)
    }

    /// Whether `root` can be trusted, pinning it if it's new: on first use, or when the contact's
    /// code changed (the old one is kept so their old messages still open). The chat shows that the
    /// code changed. A code replaced before is refused: it can only come back by replaying old keys.
    pub fn accept_root(&self, owner: &str, root: &DeviceKeys) -> Result<bool> {
        if self.trusted_root(owner, root, true)? {
            return Ok(true);
        }
        let status = self.root_status(owner, root);
        if status.previous.contains(&status.code) {
            return Ok(false);
        }
        match self.confirm_root(owner, root, status.known.as_deref()) {
            Ok(()) => Ok(true),
            Err(Error::Trust(_)) => Ok(self.root_status(owner, root).trusted),
            Err(error) => Err(error),
        }
    }

    pub fn confirm_root(&self, owner: &str, root: &DeviceKeys, expected: Option<&str>) -> Result<()> {
        let code = fingerprint(root);
        self.change(|vault| {
            let key = format!("{owner}:{}", root.user_id);
            let known = vault.identities.get(&key);
            if known.is_some_and(|pin| pin.current == code) {
                return Ok(());
            }
            if known.map(|pin| pin.current.as_str()) != expected || known.is_some_and(|pin| pin.previous.contains(&code)) {
                return Err(Error::trust("The saved chat security code changed. Check the code again."));
            }
            let previous = known.map(|pin| pin.previous.iter().cloned().chain([pin.current.clone()]).collect()).unwrap_or_default();
            vault.identities.insert(key, IdentityPin { current: code, previous });
            Ok(())
        })
    }

    pub fn pin_conversation(&self, owner: &str, conversation_id: &str, peer_id: &str) -> Result<()> {
        let key = format!("{owner}:{conversation_id}");
        let known = self.0.vault.lock().conversations.get(&key).cloned();
        match known {
            Some(known) if known == peer_id => Ok(()),
            Some(_) => Err(Error::trust("The conversation participants changed. This conversation is locked.")),
            None => self.change(|vault| {
                vault.conversations.insert(key, peer_id.to_owned());
                Ok(())
            }),
        }
    }

    pub fn remember_removals(&self, owner: &str, directory: &Directory) -> Result<()> {
        let key = format!("{owner}:{}", directory.root.keys.user_id);
        let known = self.0.vault.lock().removed.get(&key).cloned().unwrap_or_default();
        if directory.active().any(|device| known.contains(&device.keys.id)) {
            return Err(Error::trust("The device list included a previously removed device."));
        }
        let fresh: Vec<_> = directory
            .verified
            .values()
            .filter(|device| device.revoked_at.is_some() && !known.contains(&device.keys.id))
            .map(|device| device.keys.id.clone())
            .collect();
        if fresh.is_empty() {
            return Ok(());
        }
        self.change(|vault| {
            vault.removed.entry(key).or_default().extend(fresh);
            Ok(())
        })
    }

    /// Keys a person used before resetting their chat identity, so their old messages still open.
    pub fn historical_keys(&self, owner: &str, current: &Directory, devices: &[DirectoryDevice]) -> Result<Vec<DeviceKeys>> {
        let user_id = &current.root.keys.user_id;
        let Some(pin) = self.0.vault.lock().identities.get(&format!("{owner}:{user_id}")).cloned() else { return Ok(Vec::new()) };
        let mut keys = Vec::new();
        for root in devices.iter().filter(|device| device.keys.user_id == *user_id && device.root && device.generation < current.root.generation) {
            let code = fingerprint(&root.keys);
            if (code == pin.current || pin.previous.contains(&code))
                && let Some(directory) = verify_directory(user_id, devices, Some(root.generation))?
            {
                keys.extend(directory.verified.into_values().map(|device| device.keys));
            }
        }
        Ok(keys)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Volume {
    pub level: f32,
    pub muted: bool,
}

impl Default for Volume {
    fn default() -> Self {
        Self { level: 1.0, muted: false }
    }
}

impl Volume {
    pub fn gain(self) -> f32 {
        if self.muted { 0.0 } else { self.level }
    }
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ThemeChoice {
    #[default]
    System,
    Light,
    Dark,
}

/// Preferences the website keeps in the browser's local storage.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Prefs {
    pub theme: ThemeChoice,
    pub input_device: String,
    pub output_device: String,
    pub input_gain: f32,
    /// Stronger noise suppression than the website has.
    pub denoise: bool,
    pub noise_filter: NoiseFilter,
    pub voice_volume: Volume,
    pub call_volume: Volume,
    pub stream_volume: Volume,
    /// Per-person call volumes, 0 to 4.
    pub people: BTreeMap<String, f32>,
    pub muted_people: Vec<String>,
    pub share_quality: String,
    pub call_height: f32,
    pub recent_emoji: Vec<String>,
    pub sidebar_collapsed: bool,
    pub recovery_banner_dismissed: bool,
}

impl Default for Prefs {
    fn default() -> Self {
        Self {
            theme: ThemeChoice::System,
            input_device: String::new(),
            output_device: String::new(),
            input_gain: 1.0,
            denoise: false,
            noise_filter: NoiseFilter::default(),
            voice_volume: Volume::default(),
            call_volume: Volume::default(),
            stream_volume: Volume::default(),
            people: BTreeMap::new(),
            muted_people: Vec::new(),
            share_quality: "720p30".into(),
            call_height: 240.0,
            recent_emoji: Vec::new(),
            sidebar_collapsed: false,
            recovery_banner_dismissed: false,
        }
    }
}

impl Prefs {
    /// The filter in use, or `None` while noise suppression is off.
    pub fn filter(&self) -> Option<NoiseFilter> {
        self.denoise.then_some(self.noise_filter)
    }

    fn path() -> PathBuf {
        data_dir().join("preferences.json")
    }

    /// Damaged preferences fall back to the defaults; nothing here is worth blocking the app.
    pub fn load() -> Self {
        let mut prefs: Self = read_json(&Self::path())
            .inspect_err(|error| tracing::warn!(%error, "could not read preferences"))
            .ok()
            .flatten()
            .unwrap_or_default();
        prefs.input_gain = if prefs.input_gain.is_finite() { prefs.input_gain.clamp(0.0, 2.0) } else { 1.0 };
        prefs
    }

    pub fn save(&self) {
        let bytes = serde_json::to_vec_pretty(self).expect("preferences always serialize");
        if let Err(error) = write_private(&Self::path(), &bytes) {
            tracing::warn!(%error, "could not save preferences");
        }
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;

    pub fn temporary() -> Store {
        let path = std::env::temp_dir().join(format!("ysocial-test-{}", uuid::Uuid::new_v4())).join("account.json");
        Store::at(path).unwrap()
    }

    fn cleanup(store: &Store) {
        let _ = fs::remove_dir_all(store.0.path.parent().unwrap());
    }

    fn keys(user: &str) -> DeviceKeys {
        DeviceKeys { id: uuid::Uuid::new_v4().to_string(), user_id: user.into(), encryption_key: "e".into(), signing_key: "s".into() }
    }

    #[test]
    fn a_replaced_security_code_can_never_come_back() {
        let store = temporary();
        let (first, second) = (keys("bob"), keys("bob"));
        assert!(store.accept_root("me", &first).unwrap());
        assert!(store.accept_root("me", &second).unwrap(), "a changed code is accepted and pinned");
        assert!(!store.accept_root("me", &first).unwrap(), "the old code is a replay");
        assert!(store.root_status("me", &second).trusted);
        cleanup(&store);
    }

    #[test]
    fn our_own_changed_code_needs_confirmation() {
        let store = temporary();
        let (first, second) = (keys("me"), keys("me"));
        assert!(store.trusted_root("me", &first, true).unwrap());
        assert!(!store.trusted_root("me", &second, true).unwrap());
        assert!(store.confirm_root("me", &second, Some("wrong")).is_err());
        let known = store.root_status("me", &second).known;
        store.confirm_root("me", &second, known.as_deref()).unwrap();
        assert!(store.root_status("me", &second).trusted);
        cleanup(&store);
    }

    #[test]
    fn a_direct_chat_is_locked_to_its_person() {
        let store = temporary();
        store.pin_conversation("me", "c", "bob").unwrap();
        store.pin_conversation("me", "c", "bob").unwrap();
        assert!(store.pin_conversation("me", "c", "mallory").is_err());
        cleanup(&store);
    }

    #[test]
    fn keys_survive_a_restart_and_stay_private() {
        let store = temporary();
        let device = store.create_device("me").unwrap();
        store.set_token(Some("token".into())).unwrap();
        let reopened = Store::at(store.0.path.clone()).unwrap();
        assert_eq!(reopened.device("me").unwrap().unwrap().keys, device.keys);
        assert_eq!(reopened.token().as_deref(), Some("token"));
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            assert_eq!(fs::metadata(&store.0.path).unwrap().permissions().mode() & 0o777, 0o600);
        }
        cleanup(&store);
    }

    #[test]
    fn a_damaged_key_file_is_an_error_not_a_new_identity() {
        let store = temporary();
        store.create_device("me").unwrap();
        fs::write(&store.0.path, b"{").unwrap();
        assert!(Store::at(store.0.path.clone()).is_err());
        cleanup(&store);
    }
}
