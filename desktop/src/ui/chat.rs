//! What the signed-in person sees everywhere: conversations, unread counts, presence and calls.

use std::collections::{HashMap, HashSet, VecDeque};
use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};

use futures::StreamExt;
use futures::channel::oneshot;
use gpui_kit::*;

use super::{RUNTIME, attempt, go};
use crate::api::{Api, Error};
use crate::audio::{self, Playing, Sound};
use crate::call::{self, Call};
use crate::crypto::LocalDevice;
use crate::dm::{Context as DmContext, Dm, Enrollment, Preferences, Unread, error_text};
use crate::links::find_mentions;
use crate::live::{self, Live};
use crate::screen::{self, Capture, CaptureEvent, Target};
use crate::store::Prefs;
use crate::types::*;

const RING_LEVEL: f32 = 0.7;
const MESSAGE_LEVEL: f32 = 0.6;
const IDLE_AFTER: Duration = Duration::from_secs(5 * 60);
const HEARTBEAT: Duration = Duration::from_secs(45);
const TYPING_SHOWN: Duration = Duration::from_millis(5500);

/// Keeps one refresh running at a time and remembers that another was asked for.
#[derive(Default)]
pub struct Gate {
    busy: bool,
    again: bool,
    pending: bool,
}

impl Gate {
    pub fn enter(&mut self) -> bool {
        self.again = self.busy;
        !std::mem::replace(&mut self.busy, true)
    }

    pub fn leave(&mut self) -> bool {
        self.busy = false;
        std::mem::take(&mut self.again)
    }

    pub fn schedule(&mut self) -> bool {
        !std::mem::replace(&mut self.pending, true)
    }

    pub fn fire(&mut self) {
        self.pending = false;
    }
}

/// A call someone is in, with its ring times on our own clock.
#[derive(Clone, PartialEq)]
pub struct ChatCall {
    pub conversation: Id,
    pub started_by: Id,
    pub people: Vec<User>,
    pub ringing: Vec<(User, Instant)>,
    pub my_ring: Option<Instant>,
}

impl ChatCall {
    fn new(wire: WireCall) -> Self {
        let now = Instant::now();
        let until = |ms: i64| now + Duration::from_millis(ms.max(0) as u64);
        Self {
            conversation: wire.conversation_id,
            started_by: wire.started_by,
            people: wire.participants,
            ringing: wire.ringing.into_iter().map(|entry| (entry.user, until(entry.ring_ms))).collect(),
            my_ring: wire.my_ring_ms.map(until),
        }
    }

    fn expire(&mut self, now: Instant) {
        self.ringing.retain(|(_, until)| *until > now);
        self.my_ring = self.my_ring.filter(|until| *until > now);
    }
}

/// The newest decoded frame of every stream.
#[derive(Default)]
pub struct Videos {
    pub frames: HashMap<Id, Arc<RenderImage>>,
}

impl Videos {
    pub fn put(&mut self, id: &str, image: Arc<RenderImage>, cx: &mut Context<Self>) {
        if let Some(old) = self.frames.insert(id.to_owned(), image) {
            cx.drop_image(old, None);
        }
        cx.notify();
    }

    pub fn keep(&mut self, wanted: impl Fn(&str) -> bool, cx: &mut Context<Self>) {
        let gone: Vec<_> = self.frames.keys().filter(|id| !wanted(id)).cloned().collect();
        for id in gone {
            if let Some(old) = self.frames.remove(&id) {
                cx.drop_image(old, None);
            }
        }
    }
}

pub struct Backfill {
    pub running: bool,
    pub shared: u64,
    key: String,
}

/// The key of the preview in [`Videos`] before a stream has started.
pub const PREVIEW: &str = "preview";

/// Something picked in "Share your screen" that isn't live yet.
pub struct Pending {
    pub target: Option<Target>,
    pub picked: bool,
    capture: Capture,
}

/// How large each stream is drawn, in pixels.
pub type Shown = HashMap<Id, (u32, u32)>;

/// Something other views react to.
#[derive(Clone)]
pub enum Notice {
    Live(live::Event),
    Open(Id),
    /// Something was picked to share, or on some systems still has to be.
    Share,
    SignedOut,
}

pub struct Chat {
    pub dm: Dm,
    pub me: User,
    pub prefs: Prefs,
    pub enrollment: Option<Enrollment>,
    pub device: Option<Rc<LocalDevice>>,
    pub enroll_error: String,
    pub backfill: Backfill,
    pub conversations: Option<Vec<Conversation>>,
    pub list_error: String,
    pub preferences: Option<Preferences>,
    pub unread: Unread,
    pub christmas: bool,
    pub hide_previews: Option<bool>,
    pub typing: HashMap<Id, HashMap<Id, Instant>>,
    pub statuses: HashMap<Id, Status>,
    pub calls: Vec<ChatCall>,
    pub call: Option<Call>,
    /// Refreshed whenever the call reports a change.
    pub call_state: call::State,
    pub call_title: String,
    pub videos: Entity<Videos>,
    pub pending: Option<Pending>,
    capture_epoch: usize,
    /// The capture that is being streamed.
    streaming: Option<usize>,
    /// What every view with streams draws.
    stages: HashMap<EntityId, Shown>,
    visible: HashSet<Id>,
    /// The conversation on screen.
    pub open: Option<Id>,
    pub focused: bool,
    preference: Status,
    away: bool,
    away_epoch: usize,
    pub online: bool,
    muted: HashSet<Id>,
    seen: VecDeque<Id>,
    shared_history: HashSet<(Id, Id)>,
    ring: Option<Playing>,
    ring_epoch: usize,
    ring_started: Option<Instant>,
    enrolling: Gate,
    listing: Gate,
    counting: Gate,
    calling: Gate,
    live: Option<Live>,
}

impl EventEmitter<Notice> for Chat {}

impl Chat {
    pub fn new(dm: Dm, me: User, prefs: Prefs, cx: &mut Context<Self>) -> Self {
        let mut chat = Self {
            dm,
            me,
            prefs,
            enrollment: None,
            device: None,
            enroll_error: String::new(),
            backfill: Backfill { running: false, shared: 0, key: String::new() },
            conversations: None,
            list_error: String::new(),
            preferences: None,
            unread: Unread::default(),
            christmas: false,
            hide_previews: None,
            typing: HashMap::new(),
            statuses: HashMap::new(),
            calls: Vec::new(),
            call: None,
            call_state: call::State { status: call::Status::Ended, ..Default::default() },
            call_title: String::new(),
            videos: cx.new(|_| Videos::default()),
            pending: None,
            capture_epoch: 0,
            streaming: None,
            stages: HashMap::new(),
            visible: HashSet::new(),
            open: None,
            focused: true,
            preference: Status::Online,
            away: false,
            away_epoch: 0,
            online: false,
            muted: HashSet::new(),
            seen: VecDeque::new(),
            shared_history: HashSet::new(),
            ring: None,
            ring_epoch: 0,
            ring_started: None,
            enrolling: Gate::default(),
            listing: Gate::default(),
            counting: Gate::default(),
            calling: Gate::default(),
            live: None,
        };
        chat.connect(cx);
        chat.enroll(cx);
        chat.heartbeat(cx);
        chat.load_presence(cx);
        let dm = chat.dm.clone();
        go(cx, async move { dm.christmas().await }, |chat, christmas, cx| {
            chat.christmas = christmas.unwrap_or(false);
            cx.notify();
        });
        let dm = chat.dm.clone();
        go(cx, async move { dm.hides_previews().await }, |chat, hidden, cx| {
            chat.hide_previews = hidden.ok();
            cx.notify();
        });
        let mut rejections = chat.dm.api.rejections();
        cx.spawn(async move |this, cx| {
            if rejections.changed().await.is_ok() {
                let _ = this.update(cx, |chat, cx| chat.expired(cx));
            }
        })
        .detach();
        chat
    }

    pub fn api(&self) -> &Api {
        &self.dm.api
    }

    fn expired(&mut self, cx: &mut Context<Self>) {
        self.stop(cx);
        cx.emit(Notice::SignedOut);
    }

    /// Ends everything running for this account.
    pub fn stop(&mut self, cx: &mut Context<Self>) {
        self.live = None;
        self.ring = None;
        self.leave_call(cx);
    }

    // Live updates

    fn connect(&mut self, cx: &mut Context<Self>) {
        let (live, mut events) = {
            let _guard = RUNTIME.enter();
            Live::connect(self.dm.api.clone())
        };
        self.live = Some(live);
        cx.spawn(async move |this, cx| {
            while let Some(event) = events.next().await {
                if this.update(cx, |chat, cx| chat.receive(event, cx)).is_err() {
                    return;
                }
            }
        })
        .detach();
        // While the socket is down, asking again is the only way to notice anything.
        cx.spawn(async move |this, cx| {
            loop {
                cx.background_executor().timer(Duration::from_secs(25)).await;
                let poll = |chat: &mut Self, cx: &mut Context<Self>| {
                    if !chat.online {
                        chat.enroll(cx);
                        chat.refresh(cx);
                    }
                    chat.load_calls(cx);
                    chat.count(cx);
                    chat.load_statuses(cx);
                };
                if this.update(cx, poll).is_err() {
                    return;
                }
            }
        })
        .detach();
    }

    fn receive(&mut self, event: live::Event, cx: &mut Context<Self>) {
        match &event {
            live::Event::Ready => {
                self.online = true;
                self.enroll(cx);
                self.refresh(cx);
                self.load_calls(cx);
                self.load_presence(cx);
                self.load_muted(cx);
            }
            live::Event::Offline => self.online = false,
            live::Event::Devices => self.enroll(cx),
            live::Event::Conversation { id, roster, message, read, receipts } => {
                self.refresh_soon(cx);
                if *roster {
                    self.load_muted(cx);
                }
                let fresh = message.is_none() && read.is_none() && receipts.is_none() && !roster;
                if fresh && !self.muted.contains(id) && !self.watching(id) {
                    self.consider(id.clone(), cx);
                }
            }
            live::Event::Typing { id, user_id } => {
                let (id, user) = (id.clone(), user_id.clone());
                self.typing.entry(id).or_default().insert(user, Instant::now());
                self.expire_typing(TYPING_SHOWN, cx);
            }
            live::Event::Notifications => self.count(cx),
            live::Event::Previews { hidden } => self.hide_previews = Some(*hidden),
            live::Event::Status { status } => self.preference = *status,
            live::Event::Call { .. } => self.load_calls(cx),
        }
        cx.emit(Notice::Live(event));
        cx.notify();
    }

    fn expire_typing(&mut self, after: Duration, cx: &mut Context<Self>) {
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(after + Duration::from_millis(20)).await;
            let _ = this.update(cx, |chat, cx| {
                for people in chat.typing.values_mut() {
                    people.retain(|_, since| since.elapsed() < TYPING_SHOWN);
                }
                chat.typing.retain(|_, people| !people.is_empty());
                cx.notify();
            });
        })
        .detach();
    }

    pub fn stopped_typing(&mut self, conversation: &str, user: &str, cx: &mut Context<Self>) {
        if let Some(people) = self.typing.get_mut(conversation)
            && people.remove(user).is_some()
        {
            if people.is_empty() {
                self.typing.remove(conversation);
            }
            cx.notify();
        }
    }

    pub fn send_typing(&self, conversation: &str) {
        if let Some(live) = &self.live {
            live.typing(conversation);
        }
    }

    // This device

    pub fn enroll(&mut self, cx: &mut Context<Self>) {
        if !self.enrolling.enter() {
            return;
        }
        let (dm, id) = (self.dm.clone(), self.me.id.clone());
        go(cx, async move { dm.enroll(&id).await }, |chat, result, cx| {
            match result {
                Ok(next) => {
                    chat.enroll_error.clear();
                    match &next {
                        Enrollment::Ready { device, .. } => {
                            if chat.device.as_ref().is_none_or(|current| current.keys.id != device.keys.id) {
                                chat.device = Some(Rc::new(device.clone()));
                                chat.load_preferences(cx);
                                chat.refresh(cx);
                            }
                        }
                        _ => chat.device = None,
                    }
                    chat.enrollment = Some(next);
                    chat.share_with_devices(cx);
                }
                Err(error) => {
                    if matches!(error, Error::Trust(_)) {
                        chat.enrollment = None;
                        chat.device = None;
                    }
                    chat.enroll_error = error_text(&error);
                }
            }
            cx.notify();
            if chat.enrolling.leave() {
                chat.enroll(cx);
            }
        });
    }

    /// Hands older message keys to this account's other verified devices.
    fn share_with_devices(&mut self, cx: &mut Context<Self>) {
        let Some(Enrollment::Ready { device, devices, .. }) = &self.enrollment else { return };
        let targets: Vec<DeviceKeys> = devices
            .iter()
            .filter(|entry| entry.id() != device.keys.id && entry.trusted() && !entry.revoked())
            .map(|entry| entry.device.keys.clone())
            .collect();
        let mut ids: Vec<_> = targets.iter().map(|keys| keys.id.as_str()).collect();
        ids.sort_unstable();
        let key = format!("{}:{}", device.keys.id, ids.join(","));
        if targets.is_empty() || key == self.backfill.key {
            return;
        }
        self.backfill = Backfill { running: true, shared: 0, key: key.clone() };
        let (dm, device) = (self.dm.clone(), device.clone());
        let work = async move {
            let mut total = 0;
            for target in targets {
                match dm.backfill(&device, &target, None).await {
                    Ok(count) => total += count,
                    Err(error) => tracing::debug!(%error, "could not share older messages"),
                }
            }
            total
        };
        go(cx, work, move |chat, shared, cx| {
            if chat.backfill.key == key {
                chat.backfill.running = false;
                chat.backfill.shared = shared;
                cx.notify();
            }
        });
    }

    /// Gives people added to a group the older messages, once per device.
    pub fn share_group_history(&mut self, context: &DmContext, cx: &mut Context<Self>) {
        let Some(device) = self.device.clone() else { return };
        if context.kind != Kind::Group || context.me.status != InviteStatus::Accepted {
            return;
        }
        let id = context.id.clone();
        let targets: Vec<_> = context
            .history_targets
            .iter()
            .filter(|target| self.shared_history.insert((id.clone(), target.id.clone())))
            .cloned()
            .collect();
        if targets.is_empty() {
            return;
        }
        let (dm, device, group) = (self.dm.clone(), (*device).clone(), id.clone());
        let work = async move {
            let mut failed = Vec::new();
            for target in targets {
                if dm.backfill(&device, &target, Some(&group)).await.is_err() {
                    failed.push(target.id);
                }
            }
            failed
        };
        go(cx, work, move |chat, failed, _| {
            for target in failed {
                chat.shared_history.remove(&(id.clone(), target));
            }
        });
    }

    // The conversation list

    fn refresh_soon(&mut self, cx: &mut Context<Self>) {
        if !self.listing.schedule() {
            return;
        }
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(Duration::from_millis(80)).await;
            let _ = this.update(cx, |chat, cx| {
                chat.listing.fire();
                chat.refresh(cx);
            });
        })
        .detach();
    }

    pub fn refresh(&mut self, cx: &mut Context<Self>) {
        self.count(cx);
        let Some(device) = self.device.clone() else {
            if self.enrollment.is_none() || !self.enroll_error.is_empty() {
                self.enroll(cx);
            }
            return;
        };
        if !self.listing.enter() {
            return;
        }
        let (dm, device) = (self.dm.clone(), (*device).clone());
        go(cx, async move { dm.conversations(&device).await }, |chat, result, cx| {
            match result {
                Ok(list) => {
                    chat.conversations = Some(list);
                    chat.list_error.clear();
                    chat.load_statuses(cx);
                }
                Err(error) => chat.list_error = error_text(&error),
            }
            cx.notify();
            if chat.listing.leave() {
                chat.refresh(cx);
            }
        });
    }

    pub fn conversation(&self, id: &str) -> Option<&Conversation> {
        self.conversations.iter().flatten().find(|conversation| conversation.id == id)
    }

    pub fn title_of(&self, conversation: &Conversation) -> String {
        match &conversation.peer {
            Some(peer) if conversation.kind == Kind::Direct => peer.name().to_owned(),
            _ => crate::dm::group_title(conversation.name.as_deref(), &conversation.members, &self.me.id),
        }
    }

    pub fn count(&mut self, cx: &mut Context<Self>) {
        if !self.counting.enter() {
            return;
        }
        let dm = self.dm.clone();
        go(cx, async move { dm.unread().await }, |chat, result, cx| {
            if let Ok(unread) = result {
                chat.unread = unread;
                cx.notify();
            }
            if chat.counting.leave() {
                chat.count(cx);
            }
        });
    }

    pub fn load_preferences(&mut self, cx: &mut Context<Self>) {
        let dm = self.dm.clone();
        go(cx, async move { dm.preferences().await }, |chat, result, cx| {
            if let Ok(preferences) = result {
                chat.preferences = Some(preferences);
                cx.notify();
            }
        });
    }

    pub fn set_messaging(&mut self, enabled: bool, cx: &mut Context<Self>) -> Task<Result<(), String>> {
        let Some(device) = self.device.clone() else { return Task::ready(Ok(())) };
        let (dm, device) = (self.dm.clone(), (*device).clone());
        let work = attempt(cx, async move { dm.set_messaging(&device, enabled).await });
        cx.spawn(async move |this, cx| {
            work.await?;
            let _ = this.update(cx, |chat, cx| {
                if let Some(preferences) = &mut chat.preferences {
                    preferences.enabled = enabled;
                }
                chat.refresh(cx);
                cx.notify();
            });
            Ok(())
        })
    }

    fn load_muted(&mut self, cx: &mut Context<Self>) {
        let dm = self.dm.clone();
        go(cx, async move { dm.muted().await }, |chat, result, _| {
            if let Ok(ids) = result {
                chat.muted = ids.into_iter().collect();
            }
        });
    }

    pub fn set_muted(&mut self, id: &str, muted: bool, cx: &mut Context<Self>) -> oneshot::Receiver<bool> {
        let (done, answer) = oneshot::channel();
        let (dm, id) = (self.dm.clone(), id.to_owned());
        let target = id.clone();
        go(cx, async move { dm.mute(&target, muted).await }, move |chat, result, cx| {
            if result.is_ok() {
                if muted {
                    chat.muted.insert(id.clone());
                } else {
                    chat.muted.remove(&id);
                }
                if let Some(entry) = chat.conversations.iter_mut().flatten().find(|entry| entry.id == id) {
                    entry.muted = muted;
                }
                cx.notify();
                chat.refresh(cx);
            }
            let _ = done.send(result.is_ok());
        });
        answer
    }

    pub fn save(&mut self, edit: impl FnOnce(&mut Prefs), cx: &mut Context<Self>) {
        let before = self.prefs.clone();
        edit(&mut self.prefs);
        if self.prefs == before {
            return;
        }
        if self.prefs.output_device != before.output_device {
            audio::set_speaker(Some(self.prefs.output_device.clone()).filter(|id| !id.is_empty()));
        }
        if let Some(call) = &self.call {
            call.set(call::Settings::from(&self.prefs));
        }
        let prefs = self.prefs.clone();
        cx.background_spawn(async move { prefs.save() }).detach();
        cx.notify();
    }

    // Sounds and alerts

    pub fn watching(&self, id: &str) -> bool {
        self.focused && self.open.as_deref() == Some(id)
    }

    pub fn do_not_disturb(&self) -> bool {
        self.preference == Status::Dnd
    }

    /// Plays a sound and shows an alert when the newest message deserves one.
    fn consider(&mut self, id: Id, cx: &mut Context<Self>) {
        let Some(device) = self.device.clone() else { return };
        if self.do_not_disturb() {
            return;
        }
        let (dm, device) = (self.dm.clone(), (*device).clone());
        let conversation = id.clone();
        let work = async move {
            let page = dm.messages(&conversation, &device, None).await?;
            let Some(newest) = page.messages.into_iter().max_by_key(|message| message.sequence) else { return Ok(None) };
            let context = dm.context(&conversation, &device).await?;
            let message = dm.decrypt(&conversation, &device, &context, vec![newest]).await.pop();
            Ok::<_, Error>(message.map(|message| (context, message)))
        };
        go(cx, work, move |chat, result, cx| {
            let Ok(Some((context, message))) = result else { return };
            if chat.seen.contains(&message.id) {
                return;
            }
            chat.seen.push_back(message.id.clone());
            if chat.seen.len() > 200 {
                chat.seen.pop_front();
            }
            let me = &chat.me.id;
            let old = (chrono::Local::now() - message.created_at).num_seconds() > 60;
            if message.sender_id == *me || message.is_system() || old || message.read_by.iter().any(|receipt| receipt.user_id == *me) {
                return;
            }
            if chat.watching(&id) || chat.do_not_disturb() {
                return;
            }
            if context.kind == Kind::Group {
                let handle = chat.me.handle.to_lowercase();
                let text = message.content.as_ref().map(|content| content.text.as_str()).unwrap_or_default();
                if !find_mentions(text).iter().any(|(_, name)| name.to_lowercase() == handle) {
                    return;
                }
            }
            Sound::Message.play(MESSAGE_LEVEL);
            if chat.focused {
                return;
            }
            let author = context.person(&message.sender_id).map_or("Someone", User::name);
            let title = match context.kind {
                Kind::Direct => author.to_owned(),
                Kind::Group => format!("{author} in {}", context.title()),
            };
            let body = match &message.content {
                Some(content) if chat.hide_previews == Some(false) => content.label(),
                _ => "Sent you a message".into(),
            };
            cx.show_system_notification(SystemNotification {
                tag: format!("message:{id}").into(),
                title: title.into(),
                body: body.into(),
                actions: Vec::new(),
            });
        });
    }

    // Presence

    pub fn shown_status(&self) -> Status {
        match self.preference {
            Status::Online if self.away => Status::Idle,
            status => status,
        }
    }

    pub fn preference(&self) -> Status {
        self.preference
    }

    pub fn status_of(&self, user: &str) -> Option<Status> {
        if user == self.me.id { Some(self.shown_status()) } else { self.statuses.get(user).copied() }
    }

    pub fn set_status(&mut self, status: Status, cx: &mut Context<Self>, failed: impl FnOnce(&mut Self, String, &mut Context<Self>) + 'static) {
        let previous = std::mem::replace(&mut self.preference, status);
        cx.notify();
        let dm = self.dm.clone();
        go(cx, async move { dm.set_presence(status).await }, move |chat, result, cx| {
            if let Err(error) = result {
                chat.preference = previous;
                failed(chat, error.message(), cx);
                cx.notify();
            }
        });
    }

    fn load_presence(&mut self, cx: &mut Context<Self>) {
        let dm = self.dm.clone();
        go(cx, async move { dm.presence().await }, |chat, result, cx| {
            if let Ok(status) = result {
                chat.preference = status;
                cx.notify();
            }
        });
    }

    fn beat(&self) {
        let (dm, away) = (self.dm.clone(), self.away);
        RUNTIME.spawn(async move {
            let _ = dm.presence_seen(away).await;
        });
    }

    fn heartbeat(&mut self, cx: &mut Context<Self>) {
        self.beat();
        cx.spawn(async move |this, cx| {
            loop {
                cx.background_executor().timer(HEARTBEAT).await;
                if this.update(cx, |chat, _| chat.beat()).is_err() {
                    return;
                }
            }
        })
        .detach();
    }

    pub fn set_focused(&mut self, focused: bool, cx: &mut Context<Self>) {
        if self.focused == focused {
            return;
        }
        self.focused = focused;
        self.away_epoch += 1;
        cx.notify();
        if focused {
            if std::mem::take(&mut self.away) {
                self.beat();
            }
            self.load_statuses(cx);
            if let Some(open) = &self.open {
                cx.dismiss_system_notification(&format!("message:{open}")).detach();
            }
            return;
        }
        let epoch = self.away_epoch;
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(IDLE_AFTER).await;
            let _ = this.update(cx, |chat, cx| {
                if chat.away_epoch == epoch {
                    chat.away = true;
                    chat.beat();
                    cx.notify();
                }
            });
        })
        .detach();
    }

    fn load_statuses(&mut self, cx: &mut Context<Self>) {
        let people = self.conversations.iter().flatten().flat_map(|conversation| {
            conversation.peer.iter().map(|peer| &peer.id).chain(
                conversation.members.iter().filter(|_| self.open.as_ref() == Some(&conversation.id)).map(|member| &member.user.id),
            )
        });
        let ids: HashSet<Id> = people.filter(|id| **id != self.me.id).cloned().collect();
        if ids.is_empty() {
            return;
        }
        let (dm, ids) = (self.dm.clone(), ids.into_iter().collect::<Vec<_>>());
        go(cx, async move { dm.presence_of(&ids).await }, |chat, result, cx| {
            if let Ok(statuses) = result
                && statuses != chat.statuses
            {
                chat.statuses = statuses;
                cx.notify();
            }
        });
    }

    // Calls

    pub fn load_calls(&mut self, cx: &mut Context<Self>) {
        if !self.calling.enter() {
            return;
        }
        let dm = self.dm.clone();
        go(cx, async move { dm.calls().await }, |chat, result, cx| {
            if let Ok(calls) = result {
                chat.calls = calls.into_iter().map(ChatCall::new).collect();
                chat.update_ring(cx);
            }
            if chat.calling.leave() {
                chat.load_calls(cx);
            }
        });
    }

    pub fn call_in(&self, conversation: &str) -> Option<&ChatCall> {
        self.calls.iter().find(|call| call.conversation == conversation)
    }

    /// People the call is still ringing.
    pub fn still_ringing(&self, conversation: &str) -> Vec<User> {
        let Some(call) = self.call_in(conversation) else { return Vec::new() };
        let joined = self.joined() == Some(conversation);
        let present = |user: &User| match joined {
            true => self.call_state.people.iter().any(|person| person.id == user.id),
            false => call.people.iter().any(|person| person.id == user.id),
        };
        call.ringing.iter().map(|(user, _)| user).filter(|user| !present(user)).cloned().collect()
    }

    /// The conversation whose call we're in.
    pub fn joined(&self) -> Option<&str> {
        self.call_state.status.active().then_some(self.call_state.conversation.as_str())
    }

    pub fn incoming(&self) -> Option<&ChatCall> {
        let joined = self.joined();
        self.calls.iter().find(|call| call.my_ring.is_some() && Some(call.conversation.as_str()) != joined)
    }

    /// When the ringtone began its four-second cycle, so avatars can pulse along.
    pub fn ring_started(&self) -> Instant {
        self.ring_started.unwrap_or_else(Instant::now)
    }

    fn update_ring(&mut self, cx: &mut Context<Self>) {
        let now = Instant::now();
        for call in &mut self.calls {
            call.expire(now);
        }
        let ringing = self.incoming().map(|call| (call.conversation.clone(), call.people.iter().find(|user| user.id == call.started_by).or(call.people.first()).cloned()));
        if ringing.is_none() {
            self.ring = None;
            self.ring_started = None;
            if let Some(tag) = self.calls.is_empty().then_some("call") {
                cx.dismiss_system_notification(tag).detach();
            }
        } else if self.ring_started.is_none() {
            self.ring_started = Some(now);
            if !self.do_not_disturb() {
                self.ring = Sound::Ring.repeat(RING_LEVEL);
                if let Some((_, caller)) = ringing
                    && !self.focused
                {
                    cx.show_system_notification(SystemNotification {
                        tag: "call".into(),
                        title: "Incoming call".into(),
                        body: format!("{} is calling", caller.as_ref().map_or("Someone", User::name)).into(),
                        actions: Vec::new(),
                    });
                }
            }
        }
        let next = self.calls.iter().flat_map(|call| call.ringing.iter().map(|(_, until)| *until).chain(call.my_ring)).min();
        self.ring_epoch += 1;
        if let Some(next) = next {
            let epoch = self.ring_epoch;
            cx.spawn(async move |this, cx| {
                cx.background_executor().timer(next.saturating_duration_since(now) + Duration::from_millis(20)).await;
                let _ = this.update(cx, |chat, cx| {
                    if chat.ring_epoch == epoch {
                        chat.update_ring(cx);
                    }
                });
            })
            .detach();
        }
        cx.notify();
    }

    fn drop_my_ring(&mut self, conversation: &str, cx: &mut Context<Self>) {
        for call in self.calls.iter_mut().filter(|call| call.conversation == conversation) {
            call.my_ring = None;
        }
        self.update_ring(cx);
    }

    pub fn decline(&mut self, conversation: &str, cx: &mut Context<Self>) {
        self.drop_my_ring(conversation, cx);
        let (dm, id) = (self.dm.clone(), conversation.to_owned());
        RUNTIME.spawn(async move {
            let _ = dm.call_action(&id, "decline", None).await;
        });
    }

    pub fn join(&mut self, conversation: &str, start: bool, cx: &mut Context<Self>) {
        if self.joined() == Some(conversation) {
            return;
        }
        self.drop_my_ring(conversation, cx);
        self.leave_call(cx);
        self.call_title = self.conversation(conversation).map(|found| self.title_of(found)).unwrap_or_default();
        let (call, updates) = {
            let _guard = RUNTIME.enter();
            Call::join(self.dm.clone(), conversation.to_owned(), start, call::Settings::from(&self.prefs))
        };
        self.call_state = call.state();
        self.call = Some(call);
        self.visible.clear();
        let call::Updates { mut changed, mut pictures } = updates;
        cx.spawn(async move |this, cx| {
            while changed.next().await.is_some() {
                let update = this.update(cx, |chat, cx| {
                    let Some(call) = &chat.call else { return false };
                    let state = call.state();
                    let ended = chat.call_state.status.active() && !state.status.active();
                    chat.call_state = state;
                    let owners: HashSet<Id> = chat.call_state.streams.iter().map(|stream| stream.owner.clone()).collect();
                    chat.videos.update(cx, |videos, cx| videos.keep(|id| owners.contains(id) || id == PREVIEW, cx));
                    if ended {
                        chat.load_calls(cx);
                    }
                    cx.notify();
                    true
                });
                if !matches!(update, Ok(true)) {
                    return;
                }
            }
        })
        .detach();
        cx.spawn(async move |this, cx| {
            while pictures.next().await.is_some() {
                if this.update(cx, |chat, cx| chat.pull_pictures(cx)).is_err() {
                    return;
                }
            }
        })
        .detach();
        cx.notify();
    }

    fn pull_pictures(&mut self, cx: &mut Context<Self>) {
        let Some(call) = &self.call else { return };
        let sizes = self.sizes();
        let mut fresh = Vec::new();
        for (id, slot) in call.slots().into_iter().filter(|(id, _)| *id != self.me.id) {
            if let Some((width, height)) = sizes.get(&id) {
                slot.set_wanted(*width, *height);
            }
            if let Some(picture) = slot.take().filter(|_| sizes.contains_key(&id)) {
                fresh.push((id, picture));
            }
        }
        self.show_pictures(fresh, cx);
    }

    fn show_pictures(&self, pictures: Vec<(Id, screen::Picture)>, cx: &mut Context<Self>) {
        self.videos.update(cx, |videos, cx| {
            for (id, picture) in pictures {
                if let Some(image) = render_image(picture) {
                    videos.put(&id, image, cx);
                }
            }
        });
    }

    /// The largest size every visible stream is drawn at.
    fn sizes(&self) -> Shown {
        let mut sizes = Shown::new();
        for (id, (width, height)) in self.stages.values().flatten() {
            let size = sizes.entry(id.clone()).or_default();
            *size = (size.0.max(*width), size.1.max(*height));
        }
        sizes
    }

    /// Tells the call which streams a view draws, so the others aren't sent.
    pub fn place(&mut self, view: EntityId, shown: Shown) {
        if shown.is_empty() {
            self.stages.remove(&view);
        } else if self.stages.get(&view) != Some(&shown) {
            self.stages.insert(view, shown);
        }
        let Some(call) = &self.call else { return };
        let visible: HashSet<Id> = self.stages.values().flat_map(|shown| shown.keys().cloned()).collect();
        if visible != self.visible {
            call.show(visible.clone());
            self.visible = visible;
        }
    }

    // Sharing the screen

    /// Opens the system's picker, or shows our own list where there is none.
    pub fn request_share(&mut self, cx: &mut Context<Self>) {
        if self.call_state.status != call::Status::Live || self.pending.is_some() {
            return;
        }
        if screen::has_system_picker() {
            self.pick(None, cx);
        } else {
            cx.emit(Notice::Share);
        }
    }

    pub fn pick(&mut self, target: Option<Target>, cx: &mut Context<Self>) {
        self.capture_epoch += 1;
        let epoch = self.capture_epoch;
        let (changed, mut pictures) = futures::channel::mpsc::unbounded();
        let (capture, mut events) = Capture::start(target.clone(), screen::quality(Some(&self.prefs.share_quality)), changed);
        let preview = capture.slot.clone();
        preview.set_wanted(960, 540);
        self.pending = Some(Pending { target, picked: false, capture });
        cx.spawn(async move |this, cx| {
            while pictures.next().await.is_some() {
                let update = |chat: &mut Self, cx: &mut Context<Self>| {
                    // Always taken: the slot only hears about newer pictures after that.
                    let Some(picture) = preview.take() else { return };
                    if chat.pending.is_some() && chat.capture_epoch == epoch {
                        chat.show_pictures(vec![(PREVIEW.to_owned(), picture)], cx);
                    } else if chat.streaming == Some(epoch)
                        && let Some((width, height)) = chat.sizes().get(&chat.me.id)
                    {
                        preview.set_wanted(*width, *height);
                        chat.show_pictures(vec![(chat.me.id.clone(), picture)], cx);
                    }
                };
                if this.update(cx, update).is_err() {
                    return;
                }
            }
        })
        .detach();
        cx.spawn(async move |this, cx| {
            while let Some(event) = events.next().await {
                let update = |chat: &mut Self, cx: &mut Context<Self>| {
                    let waiting = chat.capture_epoch == epoch && chat.pending.is_some();
                    match event {
                        CaptureEvent::Started if waiting => {
                            chat.pending.as_mut().expect("just checked").picked = true;
                            if screen::has_system_picker() {
                                cx.emit(Notice::Share);
                            }
                        }
                        CaptureEvent::Stopped if waiting => chat.cancel_share(cx),
                        CaptureEvent::Stopped if chat.streaming == Some(epoch) => chat.stop_sharing(cx),
                        _ => {}
                    }
                    cx.notify();
                };
                if this.update(cx, update).is_err() {
                    return;
                }
            }
        })
        .detach();
        cx.notify();
    }

    pub fn cancel_share(&mut self, cx: &mut Context<Self>) {
        self.pending = None;
        self.videos.update(cx, |videos, cx| videos.keep(|id| id != PREVIEW, cx));
        cx.notify();
    }

    pub fn go_live(&mut self, quality: screen::Quality, sound: bool, cx: &mut Context<Self>) {
        let Some(pending) = self.pending.take() else { return };
        self.save(|prefs| prefs.share_quality = quality.id.into(), cx);
        if let Some(call) = &self.call {
            call.share(pending.capture, quality, sound);
            self.streaming = Some(self.capture_epoch);
        }
        self.cancel_share(cx);
    }

    pub fn stop_sharing(&mut self, cx: &mut Context<Self>) {
        self.streaming = None;
        if let Some(call) = &self.call {
            call.stop_sharing();
        }
        cx.notify();
    }

    pub fn leave_call(&mut self, cx: &mut Context<Self>) {
        self.pending = None;
        self.streaming = None;
        let Some(call) = self.call.take() else { return };
        let id = std::mem::take(&mut self.call_state.conversation);
        self.call_state = call::State { status: call::Status::Ended, ..Default::default() };
        {
            let _guard = RUNTIME.enter();
            drop(call.leave());
        }
        self.videos.update(cx, |videos, cx| videos.keep(|_| false, cx));
        // The server takes a moment to notice, so don't show ourselves as still in it.
        let me = self.me.id.clone();
        for call in self.calls.iter_mut().filter(|call| call.conversation == id) {
            call.people.retain(|person| person.id != me);
        }
        self.calls.retain(|call| !call.people.is_empty());
        cx.notify();
    }

    /// Leaves the call and waits, but not for long, so quitting tells the others.
    pub fn hang_up(&mut self) -> impl Future<Output = ()> + use<> {
        self.ring = None;
        let leaving = self.call.take().map(|call| {
            let _guard = RUNTIME.enter();
            call.leave()
        });
        async move {
            if let Some(leaving) = leaving {
                let (done, finished) = oneshot::channel::<()>();
                RUNTIME.spawn(async move {
                    let _ = tokio::time::timeout(Duration::from_secs(2), leaving).await;
                    let _ = done.send(());
                });
                let _ = finished.await;
            }
        }
    }
}

pub fn render_image(picture: crate::screen::Picture) -> Option<Arc<RenderImage>> {
    let buffer = image::RgbaImage::from_raw(picture.width, picture.height, picture.data)?;
    Some(Arc::new(RenderImage::new(vec![image::Frame::new(buffer)])))
}
