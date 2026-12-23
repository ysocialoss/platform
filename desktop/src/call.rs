//! The one call this app is in. A task owns the connection; the window reads snapshots of it.

use std::{
    collections::{BTreeMap, HashMap, HashSet},
    sync::{
        Arc,
        atomic::{AtomicBool, AtomicU32, Ordering},
    },
    time::{Duration, Instant},
};

use futures::{StreamExt, channel::mpsc as channel};
use livekit::{
    DisconnectReason,
    options::{AudioEncoding, DegradationPreference, TrackPublishOptions, VideoCodec, VideoEncoding, VideoPreset},
    prelude::*,
    track::VideoQuality,
    webrtc::{
        audio_source::{AudioSourceOptions, RtcAudioSource, native::NativeAudioSource},
        audio_stream::native::NativeAudioStream,
        prelude::AudioFrame,
        video_source::{RtcVideoSource, VideoResolution, native::NativeVideoSource},
        video_stream::native::NativeVideoStream,
    },
};
use parking_lot::Mutex;
use serde_json::json;
use tokio::sync::mpsc;

use crate::{
    api::Error,
    audio::{self, Activity, FRAME, Microphone, NoiseFilter, Playing, RATE, Sound},
    dm::Dm,
    screen::{Capture, Quality, Slot},
    store::{Prefs, Volume},
    system_audio::SystemAudio,
    types::Id,
};

pub const MAX_PERSON_VOLUME: f32 = 4.;
const CALL_SOUND: f32 = 0.6;
const MAX_PREVIEWS: usize = 6;
const MAX_WATCHED: usize = 25;
const WATCH_GRACE: Duration = Duration::from_secs(15);

#[derive(Debug, Clone, PartialEq)]
pub struct Person {
    pub id: Id,
    pub name: String,
    pub handle: String,
    pub avatar_url: Option<String>,
    pub local: bool,
    pub speaking: bool,
    pub muted: bool,
    pub deafened: bool,
    pub streaming: bool,
    pub watching: Vec<Id>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Stream {
    pub owner: Id,
    pub local: bool,
    pub has_audio: bool,
    pub ready: bool,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum Status {
    #[default]
    Connecting,
    Live,
    Reconnecting,
    /// Everyone left, or the call was over before we got in.
    Ended,
    /// [`State::error`] says why.
    Failed,
}

impl Status {
    pub fn active(self) -> bool {
        matches!(self, Self::Connecting | Self::Live | Self::Reconnecting)
    }
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct State {
    pub status: Status,
    pub conversation: Id,
    pub muted: bool,
    pub deafened: bool,
    pub people: Vec<Person>,
    pub started: Option<Instant>,
    pub error: String,
    pub sharing: bool,
    pub streams: Vec<Stream>,
    pub watching: Vec<Id>,
}

/// How loud everything is, and through which devices. Sent again whenever a setting changes.
#[derive(Debug, Clone, PartialEq)]
pub struct Settings {
    pub input: Option<String>,
    pub gain: f32,
    pub filter: Option<NoiseFilter>,
    pub calls: Volume,
    pub streams: Volume,
    pub people: BTreeMap<Id, f32>,
    pub muted_people: Vec<Id>,
}

impl From<&Prefs> for Settings {
    fn from(prefs: &Prefs) -> Self {
        Self {
            input: Some(prefs.input_device.clone()).filter(|id| !id.is_empty()),
            gain: prefs.input_gain,
            filter: prefs.filter(),
            calls: prefs.call_volume,
            streams: prefs.stream_volume,
            people: prefs.people.clone(),
            muted_people: prefs.muted_people.clone(),
        }
    }
}

impl Settings {
    fn voice(&self, id: &str, deafened: bool) -> f32 {
        if deafened || self.muted_people.iter().any(|muted| muted == id) {
            return 0.;
        }
        self.calls.gain() * self.people.get(id).copied().unwrap_or(1.).clamp(0., MAX_PERSON_VOLUME)
    }

    fn stream(&self, deafened: bool) -> f32 {
        if deafened { 0. } else { self.calls.gain() * self.streams.gain() }
    }
}

enum Command {
    ToggleMute,
    ToggleDeafen,
    Settings(Settings),
    Watch(Id, bool),
    /// Streams currently on screen; others don't need to be sent.
    Visible(HashSet<Id>),
    Share { capture: Capture, quality: Quality, audio: bool },
    StopSharing,
    Leave,
}

enum Internal {
    Speaking(Id, bool),
    Recheck,
    DeafenSent(u64, Option<bool>),
    WatchingSent(u64, Option<Vec<Id>>),
    Microphone(u64, anyhow::Result<Microphone>),
}

struct Shared {
    state: Mutex<State>,
    slots: Mutex<HashMap<Id, Slot>>,
    changed: channel::UnboundedSender<()>,
    announced: AtomicBool,
    /// How loud the microphone is right now.
    level: Arc<AtomicU32>,
}

impl Shared {
    fn edit(&self, edit: impl FnOnce(&mut State)) {
        let mut state = self.state.lock();
        let before = state.clone();
        edit(&mut state);
        if *state != before && !self.announced.swap(true, Ordering::AcqRel) {
            let _ = self.changed.unbounded_send(());
        }
    }
}

/// Dropping this leaves the call.
pub struct Call {
    commands: mpsc::UnboundedSender<Command>,
    shared: Arc<Shared>,
    done: Option<tokio::task::JoinHandle<()>>,
}

impl Drop for Call {
    fn drop(&mut self) {
        let _ = self.commands.send(Command::Leave);
    }
}

pub struct Updates {
    /// The state changed; read it with [`Call::state`].
    pub changed: channel::UnboundedReceiver<()>,
    /// A video has a new picture; see [`Call::slots`].
    pub pictures: channel::UnboundedReceiver<()>,
}

impl Call {
    /// Must be called inside the tokio runtime.
    pub fn join(dm: Dm, conversation: Id, start: bool, settings: Settings) -> (Self, Updates) {
        let (changed, on_change) = channel::unbounded();
        let (pictures, on_picture) = channel::unbounded();
        let (commands, inbox) = mpsc::unbounded_channel();
        let shared = Arc::new(Shared {
            state: Mutex::new(State { conversation: conversation.clone(), ..State::default() }),
            slots: Mutex::default(),
            changed,
            announced: AtomicBool::new(false),
            level: Arc::default(),
        });
        let (internal, internal_inbox) = mpsc::unbounded_channel();
        let session = Session {
            dm,
            conversation,
            shared: shared.clone(),
            settings,
            pictures,
            internal,
            room: None,
            deafened: false,
            mic_before_deafen: false,
            want_mic: true,
            mic: Mic::default(),
            voices: HashMap::new(),
            streams: HashMap::new(),
            videos: HashMap::new(),
            speaking: HashSet::new(),
            watching: Vec::new(),
            missing: HashMap::new(),
            visible: HashSet::new(),
            sharing: None,
            deafen_sync: Sync::default(),
            watching_sync: Sync::default(),
        };
        let done = tokio::spawn(session.run(inbox, internal_inbox, start));
        (Self { commands, shared, done: Some(done) }, Updates { changed: on_change, pictures: on_picture })
    }

    pub fn state(&self) -> State {
        self.shared.announced.store(false, Ordering::Release);
        self.shared.state.lock().clone()
    }

    /// How loud our microphone is, as the root mean square of its samples.
    pub fn level(&self) -> f32 {
        f32::from_bits(self.shared.level.load(Ordering::Relaxed))
    }

    pub fn slots(&self) -> HashMap<Id, Slot> {
        self.shared.slots.lock().clone()
    }

    fn send(&self, command: Command) {
        let _ = self.commands.send(command);
    }

    pub fn toggle_mute(&self) {
        self.send(Command::ToggleMute);
    }

    pub fn toggle_deafen(&self) {
        self.send(Command::ToggleDeafen);
    }

    pub fn set(&self, settings: Settings) {
        self.send(Command::Settings(settings));
    }

    pub fn watch(&self, owner: &str, on: bool) {
        self.send(Command::Watch(owner.to_owned(), on));
    }

    pub fn show(&self, visible: HashSet<Id>) {
        self.send(Command::Visible(visible));
    }

    pub fn share(&self, capture: Capture, quality: Quality, audio: bool) {
        self.send(Command::Share { capture, quality, audio });
    }

    pub fn stop_sharing(&self) {
        self.send(Command::StopSharing);
    }

    /// Resolves once the others have been told.
    pub fn leave(mut self) -> tokio::task::JoinHandle<()> {
        self.send(Command::Leave);
        self.done.take().expect("a call is left once")
    }
}

/// Keeps a value on the server up to date, always with the newest one.
#[derive(Default)]
struct Sync<T> {
    sent: T,
    epoch: u64,
    busy: bool,
}

/// Aborts its task when dropped.
struct Task(tokio::task::AbortHandle);

impl Drop for Task {
    fn drop(&mut self) {
        self.0.abort();
    }
}

struct Output {
    playing: Playing,
    _task: Task,
}

#[derive(Default)]
struct Mic {
    device: Option<Microphone>,
    publication: Option<LocalTrackPublication>,
    /// Whether what the microphone hears is sent.
    open: Arc<AtomicBool>,
    epoch: u64,
    opening: bool,
    source: Option<NativeAudioSource>,
}

struct Sharing {
    capture: Option<Capture>,
    _audio: Option<SystemAudio>,
    tracks: Vec<TrackSid>,
}

enum End {
    Left,
    Over,
    Failed(String),
    Lost,
}

struct Session {
    dm: Dm,
    conversation: Id,
    shared: Arc<Shared>,
    settings: Settings,
    pictures: channel::UnboundedSender<()>,
    internal: mpsc::UnboundedSender<Internal>,
    room: Option<Room>,
    deafened: bool,
    mic_before_deafen: bool,
    want_mic: bool,
    mic: Mic,
    voices: HashMap<Id, Output>,
    streams: HashMap<Id, Output>,
    videos: HashMap<Id, Task>,
    speaking: HashSet<Id>,
    watching: Vec<Id>,
    /// When a watched stream vanished. It may just be reconnecting.
    missing: HashMap<Id, Instant>,
    visible: HashSet<Id>,
    sharing: Option<Sharing>,
    deafen_sync: Sync<bool>,
    watching_sync: Sync<Vec<Id>>,
}

fn retryable(error: &Error) -> bool {
    matches!(error.status(), Some(0 | 408 | 409 | 425 | 429 | 500 | 502 | 503 | 504))
}

fn spawn(future: impl Future<Output = ()> + Send + 'static) -> Task {
    Task(tokio::spawn(future).abort_handle())
}

impl Session {
    async fn run(mut self, mut inbox: mpsc::UnboundedReceiver<Command>, mut internal: mpsc::UnboundedReceiver<Internal>, start: bool) {
        // Leaving has to work at any point, also while a connection attempt hangs.
        let mut waiting: Vec<Command> = Vec::new();
        let mut first = true;
        let end = 'call: loop {
            let connecting = if first { self.connect(start).await_or_leave(&mut inbox, &mut waiting).await } else { self.reconnect(&mut inbox, &mut waiting).await };
            first = false;
            let mut events = match connecting {
                Ok(events) => events,
                Err(end) => break end,
            };
            self.after_connect().await;
            for command in waiting.drain(..) {
                if self.command(command).await {
                    break 'call End::Left;
                }
            }
            let reason = loop {
                tokio::select! {
                    command = inbox.recv() => {
                        if self.command(command.unwrap_or(Command::Leave)).await {
                            break 'call End::Left;
                        }
                    }
                    Some(message) = internal.recv() => self.internal(message).await,
                    event = events.recv() => match event {
                        Some(RoomEvent::Disconnected { reason }) => break reason,
                        Some(event) => self.event(event).await,
                        None => break DisconnectReason::UnknownReason,
                    },
                }
            };
            self.drop_room();
            match reason {
                DisconnectReason::ClientInitiated => break End::Left,
                DisconnectReason::RoomDeleted | DisconnectReason::RoomClosed => break End::Over,
                DisconnectReason::DuplicateIdentity => break End::Failed("You joined this call from another tab or device.".into()),
                DisconnectReason::ParticipantRemoved => break End::Failed("You were removed from this call.".into()),
                reason => tracing::info!(?reason, "lost the call, joining again"),
            }
        };
        self.finish(end).await;
    }

    async fn finish(mut self, end: End) {
        let joined = self.shared.state.lock().started.is_some();
        let left = matches!(end, End::Left);
        if joined {
            Sound::Leave.play(CALL_SOUND * self.settings.calls.gain());
        }
        self.sharing = None;
        self.mic = Mic::default();
        self.voices.clear();
        self.streams.clear();
        self.videos.clear();
        self.shared.slots.lock().clear();
        self.shared.edit(|state| {
            let conversation = std::mem::take(&mut state.conversation);
            *state = State { conversation, status: Status::Ended, ..State::default() };
            match end {
                End::Failed(error) => (state.status, state.error) = (Status::Failed, error),
                End::Lost => (state.status, state.error) = (Status::Failed, "Lost the connection to the call.".into()),
                End::Left | End::Over => {}
            }
        });
        if let Some(room) = self.room.take() {
            let _ = tokio::time::timeout(Duration::from_secs(3), room.close()).await;
        }
        if joined && left {
            let _ = self.dm.call_action(&self.conversation, "left", None).await;
        }
    }

    async fn connect(&mut self, start: bool) -> Result<mpsc::UnboundedReceiver<RoomEvent>, Error> {
        let mut delay = Duration::from_millis(500);
        let mut attempt = 0;
        let ticket = loop {
            match self.dm.join_call(&self.conversation, start).await {
                Ok(ticket) => break ticket,
                Err(error) if attempt < 3 && retryable(&error) => {
                    attempt += 1;
                    tokio::time::sleep(delay).await;
                    delay = (delay * 2).min(Duration::from_secs(4));
                }
                Err(error) => return Err(error),
            }
        };
        let mut options = RoomOptions::default();
        options.auto_subscribe = false;
        options.dynacast = true;
        options.flex_fec = false;
        let connecting = Room::connect(&ticket.url, &ticket.token, options);
        let (room, events) = tokio::time::timeout(Duration::from_secs(25), connecting)
            .await
            .map_err(|_| Error::offline())?
            .map_err(|error| {
                tracing::warn!(%error, "could not connect to the call");
                Error::plain("Could not connect to the call. Try again.")
            })?;
        self.room = Some(room);
        Ok(events)
    }

    async fn reconnect(&mut self, inbox: &mut mpsc::UnboundedReceiver<Command>, waiting: &mut Vec<Command>) -> Result<mpsc::UnboundedReceiver<RoomEvent>, End> {
        self.shared.edit(|state| state.status = Status::Reconnecting);
        let given_up = Instant::now() + Duration::from_secs(300);
        let mut attempt = 0;
        while attempt < 6 && Instant::now() < given_up {
            let pause = Duration::from_millis((1000 << attempt).min(15_000));
            let result = async {
                tokio::time::sleep(pause).await;
                self.connect(false).await
            }
            .await_or_leave(inbox, waiting)
            .await;
            match result {
                Err(End::Lost) => {}
                // The network is gone; that shouldn't use up the attempts.
                Err(End::Failed(error)) if error == Error::offline().message() => attempt = attempt.max(2) - 1,
                Err(End::Failed(error)) if error == CONNECT_FAILED => {}
                result => return result,
            }
            attempt += 1;
        }
        Err(End::Lost)
    }

    /// Forgets everything that belonged to a connection that is gone.
    fn drop_room(&mut self) {
        self.room = None;
        self.voices.clear();
        self.streams.clear();
        self.videos.clear();
        self.speaking.clear();
        self.sharing = None;
        self.mic.publication = None;
        self.mic.source = None;
        self.mic.device = None;
        self.mic.epoch += 1;
        self.mic.opening = false;
        let mut slots = self.shared.slots.lock();
        slots.clear();
    }

    async fn after_connect(&mut self) {
        self.deafen_sync = Sync { epoch: self.deafen_sync.epoch + 1, ..Sync::default() };
        self.watching_sync = Sync { epoch: self.watching_sync.epoch + 1, ..Sync::default() };
        self.apply_subscriptions();
        let first = self.shared.state.lock().started.is_none();
        if !self.deafened && self.want_mic {
            self.open_microphone();
        }
        self.shared.edit(|state| {
            state.status = Status::Live;
            state.started.get_or_insert_with(Instant::now);
        });
        if first {
            Sound::Join.play(CALL_SOUND * self.settings.calls.gain());
        }
        self.flush();
        self.sync();
    }

    /// Opening a device can take a while, so it happens on the side.
    fn open_microphone(&mut self) {
        self.want_mic = true;
        self.mic.open.store(true, Ordering::Relaxed);
        if let Some(publication) = &self.mic.publication {
            publication.unmute();
        }
        if self.mic.device.is_some() || self.mic.opening {
            return;
        }
        self.mic.opening = true;
        self.mic.epoch += 1;
        let source = self
            .mic
            .source
            .get_or_insert_with(|| NativeAudioSource::new(AudioSourceOptions::default(), RATE, 1, 0))
            .clone();
        let (epoch, open, internal) = (self.mic.epoch, self.mic.open.clone(), self.internal.clone());
        let (device, gain, filter) = (self.settings.input.clone(), self.settings.gain, self.settings.filter);
        let (me, level) = (self.local_id(), self.shared.level.clone());
        tokio::task::spawn_blocking(move || {
            let report = internal.clone();
            let mut activity = Activity::new();
            let mut speaking = false;
            let result = Microphone::open(device, gain, filter, move |frame| {
                let open = open.load(Ordering::Relaxed);
                level.store(if open { crate::audio::loudness(frame) } else { 0. }.to_bits(), Ordering::Relaxed);
                let now = activity.push(if open { frame } else { &[0; FRAME] }, 1) && open;
                if now != speaking {
                    speaking = now;
                    let _ = report.send(Internal::Speaking(me.clone(), now));
                }
                if open {
                    let frame = AudioFrame { data: frame.into(), sample_rate: RATE, num_channels: 1, samples_per_channel: FRAME as u32 };
                    // Without a queue the frame is handed over before this returns.
                    let _ = futures::executor::block_on(source.capture_frame(&frame));
                }
            });
            let _ = internal.send(Internal::Microphone(epoch, result));
        });
    }

    fn close_microphone(&mut self) {
        self.shared.level.store(0, Ordering::Relaxed);
        self.want_mic = false;
        self.mic.open.store(false, Ordering::Relaxed);
        if let Some(publication) = &self.mic.publication {
            publication.mute();
        }
    }

    async fn publish_microphone(&mut self) {
        let (Some(room), Some(source)) = (&self.room, &self.mic.source) else { return };
        if self.mic.publication.is_some() {
            return;
        }
        let track = LocalAudioTrack::create_audio_track("microphone", RtcAudioSource::Native(source.clone()));
        let options = TrackPublishOptions {
            source: TrackSource::Microphone,
            audio_encoding: Some(AudioEncoding { max_bitrate: 24_000 }),
            dtx: true,
            red: true,
            ..Default::default()
        };
        match room.local_participant().publish_track(LocalTrack::Audio(track), options).await {
            Ok(publication) => {
                if !self.want_mic {
                    publication.mute();
                }
                self.mic.publication = Some(publication);
            }
            Err(error) => {
                tracing::warn!(%error, "could not publish the microphone");
                self.shared.edit(|state| state.error = "Could not turn on your microphone. Try again.".into());
            }
        }
        self.sync();
    }

    fn local_id(&self) -> Id {
        self.room.as_ref().map(|room| room.local_participant().identity().to_string()).unwrap_or_default()
    }

    fn muted(&self) -> bool {
        self.mic.publication.as_ref().is_none_or(LocalTrackPublication::is_muted)
    }

    fn effect(&self, sound: Sound) {
        sound.play(CALL_SOUND * self.settings.calls.gain());
    }

    /// Returns `true` when it's time to leave.
    async fn command(&mut self, command: Command) -> bool {
        match command {
            Command::Leave => return true,
            Command::ToggleMute => {
                if self.muted() && !self.mic.opening {
                    // Talking means hearing again, like in any voice app.
                    if self.deafened {
                        self.set_deafened(false, true);
                    } else {
                        self.effect(Sound::Unmute);
                        self.open_microphone();
                    }
                } else {
                    self.effect(Sound::Mute);
                    self.close_microphone();
                }
            }
            Command::ToggleDeafen => self.set_deafened(!self.deafened, false),
            Command::Settings(settings) => {
                let device_changed = settings.input != self.settings.input;
                self.settings = settings;
                if let Some(device) = &self.mic.device {
                    device.set_gain(self.settings.gain);
                    device.set_filter(self.settings.filter);
                }
                if device_changed && self.mic.device.take().is_some() {
                    let muted = self.muted();
                    self.open_microphone();
                    if muted {
                        self.close_microphone();
                    }
                }
                self.apply_volumes();
            }
            Command::Watch(owner, on) => {
                if owner != self.local_id() {
                    let mut next: Vec<Id> = self.watching.iter().filter(|id| **id != owner).cloned().collect();
                    if on {
                        next.push(owner);
                        let extra = next.len().saturating_sub(MAX_WATCHED);
                        next.drain(..extra);
                    }
                    self.watching = next;
                    self.apply_subscriptions();
                    self.flush();
                }
            }
            Command::Visible(visible) => {
                self.visible = visible;
                self.apply_subscriptions();
            }
            Command::Share { capture, quality, audio } => self.share(capture, quality, audio).await,
            Command::StopSharing => self.stop_sharing().await,
        }
        self.sync();
        false
    }

    fn set_deafened(&mut self, deafened: bool, talk: bool) {
        if self.deafened == deafened {
            return;
        }
        self.deafened = deafened;
        self.apply_volumes();
        self.effect(if deafened { Sound::Deafen } else { Sound::Undeafen });
        if deafened {
            self.mic_before_deafen = !self.muted() || self.mic.opening;
            if self.mic_before_deafen {
                self.close_microphone();
            }
        } else if talk || self.mic_before_deafen {
            self.open_microphone();
        }
        self.flush();
    }

    async fn internal(&mut self, message: Internal) {
        match message {
            Internal::Speaking(id, true) => {
                self.speaking.insert(id);
            }
            Internal::Speaking(id, false) => {
                self.speaking.remove(&id);
            }
            Internal::Recheck => {}
            Internal::DeafenSent(epoch, sent) if epoch == self.deafen_sync.epoch => {
                self.deafen_sync.busy = false;
                if let Some(sent) = sent {
                    self.deafen_sync.sent = sent;
                    self.flush();
                }
            }
            Internal::WatchingSent(epoch, sent) if epoch == self.watching_sync.epoch => {
                self.watching_sync.busy = false;
                if let Some(sent) = sent {
                    self.watching_sync.sent = sent;
                    self.flush();
                }
            }
            Internal::DeafenSent(..) | Internal::WatchingSent(..) => {}
            Internal::Microphone(epoch, result) => {
                if epoch != self.mic.epoch {
                    return;
                }
                self.mic.opening = false;
                match result {
                    Ok(device) => {
                        self.mic.device = Some(device);
                        self.publish_microphone().await;
                    }
                    Err(error) => {
                        // Listening still works without a microphone.
                        tracing::warn!(%error, "could not open the microphone");
                        self.close_microphone();
                        self.shared.edit(|state| state.error = "No microphone found. You can still listen.".into());
                    }
                }
            }
        }
        self.sync();
    }

    async fn event(&mut self, event: RoomEvent) {
        match event {
            RoomEvent::TrackSubscribed { track, publication, participant } => self.subscribed(track, &publication, participant.identity().to_string()),
            RoomEvent::TrackUnsubscribed { publication, participant, .. } | RoomEvent::TrackUnpublished { publication, participant } => {
                self.unsubscribed(publication.source(), participant.identity().as_str());
                self.apply_subscriptions();
            }
            RoomEvent::TrackPublished { .. } => self.apply_subscriptions(),
            RoomEvent::ParticipantConnected(_) => {
                self.effect(Sound::Join);
                self.apply_subscriptions();
            }
            RoomEvent::ParticipantDisconnected(participant) => {
                self.effect(Sound::Leave);
                for source in [TrackSource::Microphone, TrackSource::Screenshare, TrackSource::ScreenshareAudio] {
                    self.unsubscribed(source, participant.identity().as_str());
                }
                self.apply_subscriptions();
            }
            RoomEvent::Reconnecting => self.shared.edit(|state| state.status = Status::Reconnecting),
            RoomEvent::Reconnected => {
                self.shared.edit(|state| state.status = Status::Live);
                // A full reconnect starts over without the attributes the server set.
                self.deafen_sync = Sync { epoch: self.deafen_sync.epoch + 1, ..Sync::default() };
                self.watching_sync = Sync { epoch: self.watching_sync.epoch + 1, ..Sync::default() };
                self.apply_subscriptions();
                self.flush();
            }
            RoomEvent::LocalTrackRepublished { previous_sid, publication, .. } => {
                if publication.source() == TrackSource::Microphone {
                    self.mic.publication = Some(publication);
                } else if let Some(sharing) = &mut self.sharing {
                    sharing.tracks.retain(|sid| *sid != previous_sid);
                    sharing.tracks.push(publication.sid());
                }
            }
            _ => {}
        }
        self.sync();
    }

    fn subscribed(&mut self, track: RemoteTrack, publication: &RemoteTrackPublication, id: Id) {
        match track {
            RemoteTrack::Audio(track) => {
                let voice = publication.source() != TrackSource::ScreenshareAudio;
                let channels = if voice { 1 } else { 2 };
                let gain = if voice { self.settings.voice(&id, self.deafened) } else { self.settings.stream(self.deafened) };
                let playing = audio::live(channels, gain);
                let (output, internal, owner) = (playing.clone(), self.internal.clone(), id.clone());
                let mut frames = NativeAudioStream::new(track.rtc_track(), RATE as i32, channels as i32);
                let task = spawn(async move {
                    let mut activity = Activity::new();
                    let mut speaking = false;
                    while let Some(frame) = frames.next().await {
                        output.push(&frame.data);
                        if voice {
                            let now = activity.push(&frame.data, channels);
                            if now != speaking {
                                speaking = now;
                                let _ = internal.send(Internal::Speaking(owner.clone(), now));
                            }
                        }
                    }
                });
                let sounds = if voice { &mut self.voices } else { &mut self.streams };
                sounds.insert(id, Output { playing, _task: task });
            }
            RemoteTrack::Video(track) => {
                let slot = self.shared.slots.lock().entry(id.clone()).or_insert_with(|| Slot::new(self.pictures.clone())).clone();
                let mut frames = NativeVideoStream::new(track.rtc_track());
                let task = spawn(async move {
                    while let Some(frame) = frames.next().await {
                        slot.put(&frame.buffer.to_i420());
                    }
                });
                self.videos.insert(id, task);
            }
        }
    }

    fn unsubscribed(&mut self, source: TrackSource, id: &str) {
        match source {
            TrackSource::Screenshare => {
                self.videos.remove(id);
                self.shared.slots.lock().remove(id);
            }
            TrackSource::ScreenshareAudio => {
                self.streams.remove(id);
            }
            _ => {
                self.voices.remove(id);
                self.speaking.remove(id);
            }
        }
    }

    fn apply_volumes(&self) {
        for (id, voice) in &self.voices {
            voice.playing.set_gain(self.settings.voice(id, self.deafened));
        }
        for stream in self.streams.values() {
            stream.playing.set_gain(self.settings.stream(self.deafened));
        }
    }

    /// Microphones always, a stream's sound only when watched, and small previews of a few others.
    fn apply_subscriptions(&self) {
        let Some(room) = &self.room else { return };
        let mut previews = 0;
        let mut participants: Vec<_> = room.remote_participants().into_values().collect();
        participants.sort_by_key(|participant| (participant.joined_at(), participant.identity().to_string()));
        for participant in participants {
            let id = participant.identity().to_string();
            let watched = self.watching.contains(&id);
            for publication in participant.track_publications().into_values() {
                let want = match publication.source() {
                    TrackSource::Microphone => true,
                    TrackSource::ScreenshareAudio => watched,
                    TrackSource::Screenshare => {
                        let preview = !watched && previews < MAX_PREVIEWS;
                        previews += preview as usize;
                        watched || preview
                    }
                    _ => false,
                };
                if publication.is_desired() != want {
                    publication.set_subscribed(want);
                }
                if want && publication.source() == TrackSource::Screenshare {
                    if publication.simulcasted() {
                        publication.set_video_quality(if watched { VideoQuality::High } else { VideoQuality::Low });
                    }
                    let shown = self.visible.contains(&id);
                    if publication.is_subscribed() && publication.is_enabled() != shown {
                        publication.set_enabled(shown);
                    }
                }
            }
        }
    }

    fn flush(&mut self) {
        if self.room.is_none() {
            return;
        }
        if !self.deafen_sync.busy && self.deafen_sync.sent != self.deafened {
            self.deafen_sync.busy = true;
            let (dm, id, internal) = (self.dm.clone(), self.conversation.clone(), self.internal.clone());
            let (want, epoch) = (self.deafened, self.deafen_sync.epoch);
            tokio::spawn(async move {
                let sent = send_state(&dm, &id, "deafen", json!({ "deafened": want })).await;
                let _ = internal.send(Internal::DeafenSent(epoch, sent.then_some(want)));
            });
        }
        if !self.watching_sync.busy && self.watching_sync.sent != self.watching {
            self.watching_sync.busy = true;
            let (dm, id, internal) = (self.dm.clone(), self.conversation.clone(), self.internal.clone());
            let (want, epoch) = (self.watching.clone(), self.watching_sync.epoch);
            tokio::spawn(async move {
                let sent = send_state(&dm, &id, "watching", json!({ "watching": want })).await;
                let _ = internal.send(Internal::WatchingSent(epoch, sent.then_some(want)));
            });
        }
    }

    async fn share(&mut self, capture: Capture, quality: Quality, with_audio: bool) {
        self.stop_sharing().await;
        let Some(room) = &self.room else { return };
        let me = room.local_participant();
        let (width, height) = capture.size(quality);
        let source = NativeVideoSource::new(VideoResolution { width, height }, true);
        let track = LocalVideoTrack::create_video_track("screen", RtcVideoSource::Native(source.clone()));
        let preview = quality.height > 360;
        let options = TrackPublishOptions {
            source: TrackSource::Screenshare,
            video_codec: VideoCodec::VP8,
            video_encoding: Some(VideoEncoding { max_bitrate: quality.bitrate, max_framerate: quality.fps as f64 }),
            simulcast: preview,
            simulcast_layers: preview
                .then(|| vec![VideoPreset { encoding: VideoEncoding { max_bitrate: 200_000, max_framerate: 3. }, width: 640, height: 360 }]),
            degradation_preference: Some(match quality.id {
                "1080p30" => DegradationPreference::MaintainResolution,
                "720p60" => DegradationPreference::MaintainFramerate,
                _ => DegradationPreference::Balanced,
            }),
            ..Default::default()
        };
        capture.set_quality(quality);
        capture.publish(source);
        let mut sharing = Sharing { capture: None, _audio: None, tracks: Vec::new() };
        match me.publish_track(LocalTrack::Video(track), options).await {
            Ok(publication) => sharing.tracks.push(publication.sid()),
            Err(error) => {
                tracing::warn!(%error, "could not publish the screen");
                self.shared.edit(|state| state.error = "Could not start your stream. Try again.".into());
                return;
            }
        }
        if with_audio {
            let source = NativeAudioSource::new(AudioSourceOptions::default(), RATE, 2, 0);
            let track = LocalAudioTrack::create_audio_track("screen-audio", RtcAudioSource::Native(source.clone()));
            let options = TrackPublishOptions {
                source: TrackSource::ScreenshareAudio,
                audio_encoding: Some(AudioEncoding { max_bitrate: 128_000 }),
                dtx: false,
                red: false,
                ..Default::default()
            };
            let recording = SystemAudio::start(move |frame| {
                let frame = AudioFrame { data: frame.into(), sample_rate: RATE, num_channels: 2, samples_per_channel: FRAME as u32 };
                let _ = futures::executor::block_on(source.capture_frame(&frame));
            });
            match recording {
                Ok(recording) => {
                    if let Ok(publication) = me.publish_track(LocalTrack::Audio(track), options).await {
                        sharing.tracks.push(publication.sid());
                        sharing._audio = Some(recording);
                    }
                }
                Err(error) => {
                    tracing::warn!(%error, "could not record the computer's sound");
                    self.shared.edit(|state| state.error = "Your stream has no sound: it couldn’t be recorded.".into());
                }
            }
        }
        self.shared.slots.lock().insert(me.identity().to_string(), capture.slot.clone());
        sharing.capture = Some(capture);
        self.sharing = Some(sharing);
    }

    async fn stop_sharing(&mut self) {
        let Some(sharing) = self.sharing.take() else { return };
        drop(sharing.capture);
        self.shared.slots.lock().remove(&self.local_id());
        if let Some(room) = &self.room {
            for sid in sharing.tracks {
                if let Err(error) = room.local_participant().unpublish_track(&sid).await {
                    tracing::debug!(%error, "could not unpublish the screen");
                }
            }
        }
    }

    /// Drops streams that ended from the watch list, but only after a while.
    fn prune_watching(&mut self, live: &HashSet<Id>) {
        let now = Instant::now();
        self.missing.retain(|id, _| !live.contains(id) && self.watching.contains(id));
        for id in self.watching.iter().filter(|id| !live.contains(*id)) {
            if !self.missing.contains_key(id) {
                self.missing.insert(id.clone(), now);
                let internal = self.internal.clone();
                tokio::spawn(async move {
                    tokio::time::sleep(WATCH_GRACE + Duration::from_millis(50)).await;
                    let _ = internal.send(Internal::Recheck);
                });
            }
        }
        let before = self.watching.len();
        let missing = &self.missing;
        self.watching.retain(|id| missing.get(id).is_none_or(|since| now - *since < WATCH_GRACE));
        if self.watching.len() != before {
            self.apply_subscriptions();
            self.flush();
        }
    }

    /// Publishes the room as the window sees it.
    fn sync(&mut self) {
        let Some(room) = &self.room else { return };
        let local = room.local_participant();
        let me = local.identity().to_string();
        let mut remotes: Vec<_> = room.remote_participants().into_values().collect();
        remotes.sort_by_key(|participant| (participant.joined_at(), participant.identity().to_string()));
        let mut people = vec![self.person(&me, &local.name(), &local.metadata(), &local.attributes(), true, !self.want_mic || self.mic.publication.is_none(), self.sharing.is_some())];
        let mut streams = Vec::new();
        if let Some(sharing) = &self.sharing {
            streams.push(Stream { owner: me, local: true, has_audio: sharing._audio.is_some(), ready: true });
        }
        for participant in remotes {
            let id = participant.identity().to_string();
            let tracks: Vec<_> = participant.track_publications().into_values().collect();
            let find = |source| tracks.iter().find(|track| track.source() == source);
            let screen = find(TrackSource::Screenshare);
            people.push(self.person(
                &id,
                &participant.name(),
                &participant.metadata(),
                &participant.attributes(),
                false,
                find(TrackSource::Microphone).is_none_or(|track| track.is_muted()),
                screen.is_some(),
            ));
            if let Some(screen) = screen {
                streams.push(Stream { owner: id, local: false, has_audio: find(TrackSource::ScreenshareAudio).is_some(), ready: screen.track().is_some() });
            }
        }
        let live = streams.iter().filter(|stream| !stream.local).map(|stream| stream.owner.clone()).collect();
        self.prune_watching(&live);
        let (deafened, watching, sharing) = (self.deafened, self.watching.clone(), self.sharing.is_some());
        self.shared.edit(|state| {
            state.muted = people[0].muted;
            state.deafened = deafened;
            state.people = people;
            state.streams = streams;
            state.watching = watching;
            state.sharing = sharing;
        });
    }

    #[allow(clippy::too_many_arguments)]
    fn person(&self, id: &str, name: &str, metadata: &str, attributes: &HashMap<String, String>, local: bool, muted: bool, streaming: bool) -> Person {
        #[derive(Default, serde::Deserialize)]
        #[serde(rename_all = "camelCase", default)]
        struct Metadata {
            handle: Option<String>,
            avatar_url: Option<String>,
        }
        let metadata: Metadata = serde_json::from_str(metadata).unwrap_or_default();
        let handle = metadata.handle.unwrap_or_default();
        let name = [name, &handle, "Someone"].into_iter().find(|name| !name.is_empty()).unwrap_or_default().to_owned();
        Person {
            id: id.to_owned(),
            name,
            handle,
            avatar_url: metadata.avatar_url,
            local,
            speaking: !muted && self.speaking.contains(id),
            muted,
            deafened: if local { self.deafened } else { attributes.get("deafened").is_some_and(|value| value == "1") },
            streaming,
            watching: if local { self.watching.clone() } else { parse_watching(attributes.get("watching").map(String::as_str)) },
        }
    }
}

const CONNECT_FAILED: &str = "Could not connect to the call. Try again.";

/// Runs a connection attempt, but gives up at once when the person leaves.
trait OrLeave {
    async fn await_or_leave(self, inbox: &mut mpsc::UnboundedReceiver<Command>, waiting: &mut Vec<Command>) -> Result<mpsc::UnboundedReceiver<RoomEvent>, End>;
}

impl<F: Future<Output = Result<mpsc::UnboundedReceiver<RoomEvent>, Error>>> OrLeave for F {
    async fn await_or_leave(self, inbox: &mut mpsc::UnboundedReceiver<Command>, waiting: &mut Vec<Command>) -> Result<mpsc::UnboundedReceiver<RoomEvent>, End> {
        let mut attempt = std::pin::pin!(self);
        loop {
            tokio::select! {
                result = &mut attempt => {
                    return result.map_err(|error| match error.status() {
                        Some(410) => End::Over,
                        _ => End::Failed(crate::dm::error_text(&error)),
                    });
                }
                command = inbox.recv() => match command {
                    None | Some(Command::Leave) => return Err(End::Left),
                    Some(command) => waiting.push(command),
                },
            }
        }
    }
}

async fn send_state(dm: &Dm, id: &str, action: &str, body: serde_json::Value) -> bool {
    let mut delay = 500;
    for _ in 0..8 {
        match dm.call_action(id, action, Some(body.clone())).await {
            Ok(()) => return true,
            Err(error) if retryable(&error) => {
                tokio::time::sleep(Duration::from_millis(delay)).await;
                delay = (delay * 2).min(8000);
            }
            Err(_) => return false,
        }
    }
    false
}

fn parse_watching(value: Option<&str>) -> Vec<Id> {
    let mut ids: Vec<Id> = Vec::new();
    for id in value.unwrap_or_default().split(',').map(str::trim).filter(|id| !id.is_empty()) {
        if ids.len() < MAX_WATCHED && !ids.iter().any(|known| known == id) {
            ids.push(id.to_owned());
        }
    }
    ids
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn loudness_combines_every_slider() {
        let mut settings = Settings {
            input: None,
            gain: 1.,
            filter: None,
            calls: Volume { level: 0.5, muted: false },
            streams: Volume { level: 0.5, muted: false },
            people: BTreeMap::from([("a".into(), 3.), ("b".into(), 99.)]),
            muted_people: vec!["c".into()],
        };
        assert_eq!(settings.voice("a", false), 1.5);
        assert_eq!(settings.voice("b", false), 2.);
        assert_eq!((settings.voice("c", false), settings.voice("a", true)), (0., 0.));
        assert_eq!(settings.stream(false), 0.25);
        settings.calls.muted = true;
        assert_eq!((settings.voice("a", false), settings.stream(false)), (0., 0.));
    }

    #[test]
    fn watch_lists_are_cleaned() {
        assert_eq!(parse_watching(Some(" a,b,,a ")), ["a", "b"]);
        assert!(parse_watching(None).is_empty());
    }
}
