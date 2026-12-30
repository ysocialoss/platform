//! One open conversation: loading, sending and reading its messages.

use std::collections::{HashMap, HashSet};
use std::rc::Rc;
use std::time::{Duration, Instant};

use chrono::{DateTime, Local};
use gpui_kit::*;
use url::Url;

use super::chat::{Chat, Notice};
use super::composer::{Composer, ComposerEvent, Reply};
use super::emoji::INDEX;
use super::mention::{MentionEvent, MentionInput};
use super::search::ThreadSearch;
use super::voice::VoiceMessage;
use super::{attempt, go, go_in};
use crate::api::Error;
use crate::crypto::{LocalDevice, MESSAGE_BYTE_LIMIT};
use crate::dm::{Context as DmContext, Cursor, Dm, Message, Outgoing, REQUEST_LIMIT, error_text, seen_positions};
use crate::links::{Body, find_mentions, layout};
use crate::live;
use crate::payload::Payload;
use crate::types::*;

pub const SNIPPET: usize = 140;
const BOTTOM_SLACK: f32 = 64.;
const READ_DELAY: Duration = Duration::from_millis(150);
const READ_RETRY: Duration = Duration::from_secs(5);
const READ_BATCH: usize = 40;
const TYPING_EVERY: Duration = Duration::from_secs(3);
pub const FLASH: Duration = Duration::from_millis(2100);
/// Older pages load once this few rows are left above.
const NEAR_TOP: usize = 6;
/// How many older pages a jump may load while looking for its message.
const JUMP_PAGES: usize = 40;

pub enum ThreadEvent {
    /// The person asked to close or leave it.
    Close(Id),
    /// It is gone.
    Closed(Id),
}

#[derive(Clone, PartialEq)]
pub enum Delivery {
    Sending,
    Sent,
    Failed(SharedString),
}

#[derive(Clone, PartialEq)]
pub struct Outbound {
    pub id: Id,
    pub created_at: DateTime<Local>,
    pub payload: Payload,
    pub delivery: Delivery,
}

#[derive(Clone, PartialEq)]
pub enum Item {
    Message(Rc<Message>),
    Outgoing(Rc<Outbound>),
}

impl Item {
    pub fn id(&self) -> &Id {
        match self {
            Self::Message(message) => &message.id,
            Self::Outgoing(message) => &message.id,
        }
    }

    pub fn created_at(&self) -> DateTime<Local> {
        match self {
            Self::Message(message) => message.created_at,
            Self::Outgoing(message) => message.created_at,
        }
    }

    pub fn content(&self) -> Option<&Payload> {
        match self {
            Self::Message(message) => message.content.as_ref(),
            Self::Outgoing(message) => Some(&message.payload),
        }
    }

    fn is_system(&self) -> bool {
        matches!(self, Self::Message(message) if message.is_system())
    }
}

/// One line of the conversation and what is drawn above it.
#[derive(Clone, PartialEq)]
pub struct Row {
    pub item: Item,
    pub sender: Id,
    pub day: Option<SharedString>,
    /// Shows who wrote it instead of continuing the message above.
    pub header: bool,
    /// People whose newest read message this is.
    pub seen: Vec<(Id, DateTime<Local>)>,
}

pub struct Prepared {
    text: String,
    pub body: Body,
    pub mentions_me: bool,
}

pub struct Edit {
    pub id: Id,
    pub field: Entity<MentionInput>,
    initial: String,
    pub busy: bool,
    pub error: SharedString,
}

enum Fresh {
    /// The newest page of a chat that wasn't loaded yet, or can't be continued.
    First(Vec<Message>, bool),
    /// The newest page, reaching back to what is already shown.
    Recent(Vec<Message>, bool),
    /// Only what came after what is already shown.
    Newer(Vec<Message>),
}

#[derive(Default)]
struct Refreshing {
    busy: bool,
    again: Option<bool>,
}

pub struct Thread {
    pub(super) chat: Entity<Chat>,
    pub(super) id: Id,
    pub(super) context: Option<Rc<DmContext>>,
    pub(super) messages: Option<Vec<Rc<Message>>>,
    pub(super) more: bool,
    pub(super) loading_older: bool,
    pub(super) fading_older: Option<(HashSet<Id>, Instant)>,
    pub(super) older_error: SharedString,
    pub(super) read_error: SharedString,
    pub(super) action_error: SharedString,
    pub(super) locked: bool,
    outbox: Vec<Rc<Outbound>>,
    delivering: bool,
    pub(super) rows: Vec<Row>,
    pub(super) list: ListState,
    prepared: HashMap<Id, Rc<Prepared>>,
    pub(super) voices: HashMap<Id, Entity<VoiceMessage>>,
    pub(super) composer: Entity<Composer>,
    pub(super) edit: Option<Edit>,
    unread: Option<HashSet<Id>>,
    held: HashSet<Id>,
    viewed: HashSet<Id>,
    acknowledged: HashSet<Id>,
    reading: bool,
    read_check: bool,
    pub(super) first_unread: Option<Id>,
    pub(super) new_messages: usize,
    /// The message under the pointer, and the one whose toolbar is.
    pub(super) hovered: Option<Id>,
    pub(super) on_tools: Option<Id>,
    pub(super) flash: Option<Id>,
    flash_epoch: usize,
    jump: Option<(Id, usize)>,
    typing_sent: Option<Instant>,
    pub(super) show_code: bool,
    pub(super) code_for: Option<Id>,
    pub(super) search: Option<Entity<ThreadSearch>>,
    pub(super) responding: bool,
    refreshing: Refreshing,
    visible: bool,
    pub(super) focus: FocusHandle,
    pub(super) stage: Entity<super::call_banner::CallBanner>,
}

impl EventEmitter<ThreadEvent> for Thread {}

async fn fetch(dm: Dm, id: Id, device: LocalDevice, cursor: Option<u64>, known: Option<DmContext>, full: bool) -> Result<(DmContext, Fresh), Error> {
    let after = cursor.filter(|_| !full).map(Cursor::After);
    let context = async {
        match known {
            Some(context) if !full => Ok(context),
            _ => dm.context(&id, &device).await,
        }
    };
    let (first, context) = tokio::try_join!(dm.messages(&id, &device, after), context)?;
    let floor = first.messages.first().map(|message| message.sequence);
    let reaches = cursor.is_some_and(|cursor| !first.more || floor.is_some_and(|floor| floor <= cursor));
    let (mut wire, mut more) = (first.messages, first.more);
    let kind = match cursor {
        None => 0,
        Some(_) if full && reaches => 1,
        Some(mut cursor) => {
            if full {
                let page = dm.messages(&id, &device, Some(Cursor::After(cursor))).await?;
                (wire, more) = (page.messages, page.more);
            }
            while more {
                cursor = wire.last().map_or(cursor, |message| message.sequence);
                let page = dm.messages(&id, &device, Some(Cursor::After(cursor))).await?;
                more = page.more && !page.messages.is_empty();
                wire.extend(page.messages);
            }
            2
        }
    };
    let context = if context.knows(&wire) || full { context } else { dm.context(&id, &device).await? };
    let messages = dm.decrypt(&id, &device, &context, wire).await;
    Ok((context, match kind {
        0 => Fresh::First(messages, more),
        1 => Fresh::Recent(messages, more),
        _ => Fresh::Newer(messages),
    }))
}

pub fn snippet(text: &str) -> String {
    text.split_whitespace().collect::<Vec<_>>().join(" ").chars().take(SNIPPET).collect()
}

pub fn day_label(time: &DateTime<Local>) -> String {
    time.format("%b %-d, %Y").to_string()
}

impl Thread {
    pub fn new(chat: Entity<Chat>, id: Id, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let composer = cx.new(|cx| Composer::new(chat.clone(), id.clone(), window, cx));
        cx.subscribe_in(&composer, window, |this, _, event, window, cx| match event {
            ComposerEvent::Send(payload) => this.send(Payload::clone(payload), cx),
            ComposerEvent::Typing => this.typing(cx),
            ComposerEvent::EditLast => this.edit_last(window, cx),
            ComposerEvent::Failed(error) => {
                this.action_error = error.clone().into();
                cx.notify();
            }
        })
        .detach();
        cx.subscribe_in(&chat, window, |this, _, notice, window, cx| {
            if let Notice::Live(event) = notice {
                this.receive(event, window, cx);
            }
        })
        .detach();
        let mut was_focused = chat.read(cx).focused;
        cx.observe(&chat, move |this, chat, cx| {
            let focused = chat.read(cx).focused;
            if focused && !was_focused {
                this.check_reads(cx);
            }
            was_focused = focused;
            cx.notify();
        })
        .detach();
        // While the socket is down, asking again is the only way to see new messages.
        cx.spawn_in(window, async move |this, cx| {
            loop {
                cx.background_executor().timer(Duration::from_secs(15)).await;
                let poll = this.update_in(cx, |this, window, cx| {
                    if this.visible && !this.chat.read(cx).online {
                        this.refresh(false, window, cx);
                    }
                });
                if poll.is_err() {
                    return;
                }
            }
        })
        .detach();
        let list = ListState::new(2, ListAlignment::Bottom, px(400.));
        let me = cx.weak_entity();
        list.set_scroll_handler(move |event, _, cx| {
            let (me, top) = (me.clone(), event.visible_range.start);
            // The list is still borrowed while it reports.
            cx.defer(move |cx| {
                let _ = me.update(cx, |this, cx| this.scrolled(top, cx));
            });
        });
        let stage = cx.new(|cx| super::call_banner::CallBanner::new(chat.clone(), id.clone(), cx));
        let mut thread = Self {
            chat,
            id,
            context: None,
            messages: None,
            more: false,
            loading_older: false,
            fading_older: None,
            older_error: SharedString::default(),
            read_error: SharedString::default(),
            action_error: SharedString::default(),
            locked: false,
            outbox: Vec::new(),
            delivering: false,
            rows: Vec::new(),
            list,
            prepared: HashMap::new(),
            voices: HashMap::new(),
            composer,
            edit: None,
            unread: None,
            held: HashSet::new(),
            viewed: HashSet::new(),
            acknowledged: HashSet::new(),
            reading: false,
            read_check: false,
            first_unread: None,
            new_messages: 0,
            hovered: None,
            on_tools: None,
            flash: None,
            flash_epoch: 0,
            jump: None,
            typing_sent: None,
            show_code: false,
            code_for: None,
            search: None,
            responding: false,
            refreshing: Refreshing::default(),
            visible: false,
            focus: cx.focus_handle(),
            stage,
        };
        thread.refresh(true, window, cx);
        thread
    }

    pub(super) fn me<'a>(&self, cx: &'a App) -> &'a User {
        &self.chat.read(cx).me
    }

    fn device(&self, cx: &App) -> Option<LocalDevice> {
        self.chat.read(cx).device.as_deref().cloned()
    }

    /// Leaves the screen but keeps everything for coming back.
    pub fn hide(&mut self, cx: &mut Context<Self>) {
        self.visible = false;
        self.hovered = None;
        self.on_tools = None;
        let seen: Vec<_> = self.viewed.drain().filter(|id| self.held.contains(id)).collect();
        self.held.clear();
        self.unread = None;
        if !seen.is_empty() {
            self.mark(seen, cx);
        }
        self.first_unread = None;
    }

    pub fn show(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let first = !std::mem::replace(&mut self.visible, true);
        if first {
            let (dm, id) = (self.chat.read(cx).dm.clone(), self.id.clone());
            go(cx, async move { dm.unread_messages(&id).await.unwrap_or_default() }, |this, ids, cx| {
                this.held = ids.iter().cloned().collect();
                this.unread = Some(ids.into_iter().collect());
                this.find_first_unread(cx);
                this.check_reads(cx);
            });
            if self.messages.is_some() {
                self.refresh(true, window, cx);
            }
        }
        self.composer.update(cx, |composer, cx| composer.focus(window, cx));
        cx.notify();
    }

    /// Whether forgetting this chat loses nothing.
    pub fn disposable(&self, cx: &App) -> bool {
        self.outbox.is_empty() && self.edit.is_none() && self.composer.read(cx).is_empty(cx) && !self.voices.values().any(|voice| voice.read(cx).is_playing())
    }

    fn receive(&mut self, event: &live::Event, window: &mut Window, cx: &mut Context<Self>) {
        match event {
            live::Event::Ready | live::Event::Devices => self.refresh(true, window, cx),
            live::Event::Conversation { id, roster, message, read, receipts } if *id == self.id => {
                if let Some(message) = message {
                    self.refresh_one(message.clone(), cx);
                } else if receipts.is_some() {
                    self.refresh_receipts(cx);
                } else if read.is_none() {
                    self.refresh(*roster, window, cx);
                }
            }
            _ => {}
        }
    }

    // Loading

    pub(super) fn refresh(&mut self, full: bool, window: &mut Window, cx: &mut Context<Self>) {
        if self.refreshing.busy {
            self.refreshing.again = Some(self.refreshing.again.unwrap_or(false) || full);
            return;
        }
        let Some(device) = self.device(cx) else { return };
        self.refreshing.busy = true;
        let cursor = self.messages.as_ref().and_then(|messages| messages.last()).map(|message| message.sequence);
        let known = self.context.as_deref().cloned();
        let work = fetch(self.chat.read(cx).dm.clone(), self.id.clone(), device, cursor, known, full);
        go_in(window, cx, work, move |this, result, window, cx| {
            match result {
                Ok((context, fresh)) => this.accept(context, fresh, cursor, cx),
                Err(error) => {
                    if matches!(error, Error::Trust(_)) {
                        this.locked = true;
                    }
                    if error.is("dm_conversation_not_found") && this.messages.is_some() {
                        cx.emit(ThreadEvent::Closed(this.id.clone()));
                    }
                    this.read_error = error_text(&error).into();
                }
            }
            this.sync_composer(window, cx);
            cx.notify();
            this.refreshing.busy = false;
            if let Some(full) = this.refreshing.again.take() {
                this.refresh(full, window, cx);
            }
        });
    }

    fn accept(&mut self, context: DmContext, fresh: Fresh, cursor: Option<u64>, cx: &mut Context<Self>) {
        self.read_error = SharedString::default();
        self.locked = false;
        self.chat.update(cx, |chat, cx| chat.share_group_history(&context, cx));
        // Bodies name the people in the chat, so a changed roster redraws them.
        if self.context.as_ref().is_none_or(|known| known.members != context.members) {
            self.prepared.clear();
        }
        self.context = Some(Rc::new(context));
        let me = self.me(cx).id.clone();
        let keep = |known: &[Rc<Message>], message: Message| known.iter().find(|entry| ***entry == message).cloned().unwrap_or_else(|| Rc::new(message));
        let known = self.messages.take().unwrap_or_default();
        let arrived: Vec<(Id, Id)> = match &fresh {
            Fresh::First(messages, _) | Fresh::Recent(messages, _) | Fresh::Newer(messages) => messages
                .iter()
                .filter(|message| cursor.is_none_or(|cursor| message.sequence > cursor) && !message.is_system())
                .map(|message| (message.id.clone(), message.sender_id.clone()))
                .collect(),
        };
        self.messages = Some(match fresh {
            Fresh::First(messages, more) => {
                self.more = more;
                self.older_error = SharedString::default();
                messages.into_iter().map(|message| keep(&known, message)).collect()
            }
            Fresh::Recent(messages, more) => {
                let floor = messages.first().map_or(u64::MAX, |message| message.sequence);
                let mut all: Vec<_> = if more { known.iter().filter(|message| message.sequence < floor).cloned().collect() } else { Vec::new() };
                if !more {
                    self.more = false;
                }
                all.extend(messages.into_iter().map(|message| keep(&known, message)));
                all
            }
            Fresh::Newer(messages) => {
                let mut all = known;
                for message in messages {
                    if !all.iter().any(|entry| entry.id == message.id) {
                        all.push(Rc::new(message));
                    }
                }
                all
            }
        });
        let from_others: Vec<_> = arrived.iter().filter(|(_, sender)| *sender != me).collect();
        for (_, sender) in &from_others {
            let id = self.id.clone();
            self.chat.update(cx, |chat, cx| chat.stopped_typing(&id, sender, cx));
        }
        if cursor.is_some() && !self.at_bottom() {
            self.new_messages += from_others.len();
        }
        self.rebuild(cx);
        self.find_first_unread(cx);
        self.check_reads(cx);
        self.continue_jump(cx);
    }

    fn refresh_one(&mut self, message_id: Id, cx: &mut Context<Self>) {
        let (Some(device), Some(context)) = (self.device(cx), self.context.as_deref().cloned()) else { return };
        let (dm, id, target) = (self.chat.read(cx).dm.clone(), self.id.clone(), message_id.clone());
        let work = async move {
            let wire = vec![dm.message(&id, &target, &device).await?];
            let context = if context.knows(&wire) { context } else { dm.context(&id, &device).await? };
            Ok::<_, Error>(dm.decrypt(&id, &device, &context, wire).await.pop())
        };
        go(cx, work, move |this, result, cx| {
            let Some(messages) = &mut this.messages else { return };
            match result {
                Ok(Some(message)) => {
                    if let Some(entry) = messages.iter_mut().find(|entry| entry.id == message.id) {
                        *entry = Rc::new(message);
                    }
                }
                Err(error) if error.is("dm_message_not_found") => messages.retain(|entry| entry.id != message_id),
                _ => return,
            }
            this.rebuild(cx);
        });
    }

    fn refresh_receipts(&mut self, cx: &mut Context<Self>) {
        let Some(device) = self.device(cx) else { return };
        let (dm, id) = (self.chat.read(cx).dm.clone(), self.id.clone());
        go(cx, async move { dm.messages(&id, &device, None).await }, |this, result, cx| {
            let (Ok(page), Some(messages)) = (result, &mut this.messages) else { return };
            for wire in page.messages {
                if let Some(entry) = messages.iter_mut().find(|entry| entry.id == wire.id && entry.read_by != wire.read_by) {
                    *entry = Rc::new(Message { read_by: wire.read_by, ..(**entry).clone() });
                }
            }
            this.rebuild(cx);
        });
    }

    pub(super) fn should_load_older_at_scrollbar(&self) -> bool {
        self.more && !self.loading_older && self.older_error.is_empty()
            && if self.list.is_scrollbar_dragging() {
                self.list.logical_scroll_top().item_ix <= NEAR_TOP
            } else {
                !self.at_bottom() && self.list.scroll_px_offset_for_scrollbar().y == px(0.)
            }
    }

    pub(super) fn load_older(&mut self, cx: &mut Context<Self>) {
        let first = self.messages.as_ref().and_then(|messages| messages.first()).map(|message| message.sequence);
        let (Some(before), Some(context), Some(device)) = (first, self.context.as_deref().cloned(), self.device(cx)) else { return };
        if self.loading_older || !self.more {
            return;
        }
        self.loading_older = true;
        self.older_error = SharedString::default();
        let (dm, id) = (self.chat.read(cx).dm.clone(), self.id.clone());
        let work = async move {
            let page = dm.messages(&id, &device, Some(Cursor::Before(before))).await?;
            let context = if context.knows(&page.messages) { context } else { dm.context(&id, &device).await? };
            Ok::<_, Error>((dm.decrypt(&id, &device, &context, page.messages).await, page.more))
        };
        go(cx, work, move |this, result, cx| {
            this.loading_older = false;
            let Some(messages) = &mut this.messages else { return };
            // Something else may have replaced the list in the meantime.
            if messages.first().map(|message| message.sequence) != Some(before) {
                return cx.notify();
            }
            match result {
                Ok((older, more)) => {
                    let held_at_top = this.list.is_scrollbar_dragging() && this.list.scroll_px_offset_for_scrollbar().y == px(0.);
                    let made_progress = !older.is_empty();
                    if made_progress && !cx.reduce_motion() {
                        this.fading_older = Some((older.iter().map(|message| message.id.clone()).collect(), Instant::now()));
                    }
                    messages.splice(0..0, older.into_iter().map(Rc::new));
                    this.more = more && made_progress;
                    this.rebuild(cx);
                    if held_at_top {
                        this.list.scroll_to(ListOffset { item_ix: 0, offset_in_item: px(0.) });
                    }
                    this.find_first_unread(cx);
                    this.continue_jump(cx);
                }
                Err(error) => {
                    this.older_error = error_text(&error).into();
                    this.jump = None;
                }
            }
            cx.notify();
        });
        cx.notify();
    }

    // Rows

    /// Works out the rows and tells the list which of them changed.
    fn rebuild(&mut self, cx: &mut Context<Self>) {
        let me = self.me(cx).id.clone();
        let messages = self.messages.as_deref().unwrap_or_default();
        self.outbox.retain(|sent| !messages.iter().any(|message| message.id == sent.id));
        let items = messages.iter().cloned().map(Item::Message).chain(self.outbox.iter().cloned().map(Item::Outgoing));
        let mut seen: HashMap<Id, Vec<_>> = HashMap::new();
        for (user, (message, time)) in seen_positions(messages.iter().map(|message| &**message), &me) {
            seen.entry(message).or_default().push((user, time));
        }
        let mut rows: Vec<Row> = Vec::with_capacity(messages.len() + self.outbox.len());
        for item in items {
            let sender = match &item {
                Item::Message(message) => message.sender_id.clone(),
                Item::Outgoing(_) => me.clone(),
            };
            let time = item.created_at();
            let previous = rows.last();
            let new_day = previous.is_none_or(|row| row.item.created_at().date_naive() != time.date_naive());
            let continues = previous.is_some_and(|row| {
                row.sender == sender && !row.item.is_system() && time - row.item.created_at() <= chrono::TimeDelta::minutes(5)
            });
            let header = !item.is_system() && (new_day || !continues || item.content().is_some_and(|content| content.reply.is_some()));
            rows.push(Row { seen: seen.remove(item.id()).unwrap_or_default(), item, sender, day: new_day.then(|| day_label(&time).into()), header });
        }
        let same = |a: &Row, b: &Row| a.item.id() == b.item.id();
        let before = &self.rows;
        let head = before.iter().zip(&rows).take_while(|(a, b)| same(a, b)).count();
        let tail = before[head..].iter().rev().zip(rows[head..].iter().rev()).take_while(|(a, b)| same(a, b)).count();
        let (old, new) = (before.len() - head - tail, rows.len() - head - tail);
        // Rows start after the item that loads older messages.
        if old + new > 0 {
            let top = self.list.logical_scroll_top();
            if head == 0 && top.item_ix == 0 && !before.is_empty() && self.list.is_scrolled_to_end() != Some(true) {
                self.list.scroll_to(ListOffset { item_ix: 1, offset_in_item: px(0.) });
            }
            self.list.splice(1 + head..1 + head + old, new);
        }
        let changed = |at: usize, row: &Row| {
            let was = if at < head { at } else { (at + before.len()).checked_sub(rows.len())? };
            before.get(was).filter(|known| same(known, row) && *known != row)
        };
        for (at, row) in rows.iter().enumerate() {
            if changed(at, row).is_some() {
                self.list.remeasure_items(at + 1..at + 2);
            }
        }
        self.rows = rows;
        cx.notify();
    }

    pub(super) fn index_of(&self, id: &str) -> Option<usize> {
        self.rows.iter().position(|row| row.item.id() == id)
    }

    pub(super) fn message(&self, id: &str) -> Option<&Rc<Message>> {
        self.messages.iter().flatten().find(|message| message.id == id)
    }

    /// A message's text laid out once, until it changes.
    pub(super) fn prepare(&mut self, id: &str, text: &str, cx: &App) -> Rc<Prepared> {
        if let Some(known) = self.prepared.get(id).filter(|known| known.text == text) {
            return known.clone();
        }
        let chat = self.chat.read(cx);
        let origin = Url::parse(chat.dm.api.base()).unwrap_or_else(|_| Url::parse("https://ysocial.cc").expect("a valid address"));
        let context = self.context.clone();
        let known = |handle: &str| {
            context.as_ref().is_some_and(|context| {
                context.members.iter().map(|member| &member.user).chain(&context.former).any(|user| user.handle.eq_ignore_ascii_case(handle))
            })
        };
        let me = chat.me.handle.to_lowercase();
        let prepared = Rc::new(Prepared {
            text: text.to_owned(),
            body: layout(text, &origin, &known),
            mentions_me: find_mentions(text).iter().any(|(_, handle)| *handle == me),
        });
        self.prepared.insert(id.to_owned(), prepared.clone());
        prepared
    }

    // Scrolling and reading

    pub(super) fn at_bottom(&self) -> bool {
        let hidden = self.list.max_offset_for_scrollbar().y + self.list.scroll_px_offset_for_scrollbar().y;
        self.list.is_scrolled_to_end() == Some(true) || hidden < px(BOTTOM_SLACK)
    }

    pub(super) fn scrolled(&mut self, top: usize, cx: &mut Context<Self>) {
        if self.at_bottom() {
            self.new_messages = 0;
        }
        if top <= NEAR_TOP && self.older_error.is_empty() {
            self.load_older(cx);
        }
        self.check_reads(cx);
        cx.notify();
    }

    pub(super) fn scroll_down(&mut self, cx: &mut Context<Self>) {
        self.list.scroll_to_end();
        self.new_messages = 0;
        self.check_reads(cx);
        cx.notify();
    }

    fn find_first_unread(&mut self, cx: &mut Context<Self>) {
        if self.first_unread.is_some() {
            return;
        }
        let (Some(unread), me) = (&self.unread, self.me(cx).id.clone()) else { return };
        let first = self.rows.iter().position(|row| row.sender != me && unread.contains(row.item.id()));
        if let Some(index) = first {
            self.first_unread = Some(self.rows[index].item.id().clone());
            self.list.remeasure_items(index + 1..index + 2);
            self.reveal(index);
            cx.notify();
        }
    }

    fn reveal(&self, index: usize) {
        self.list.scroll_to(ListOffset { item_ix: index.max(1), offset_in_item: px(0.) });
    }

    /// Scrolls to a message, loading older ones until it is found.
    pub fn jump(&mut self, id: &str, cx: &mut Context<Self>) {
        self.jump = Some((id.to_owned(), JUMP_PAGES));
        self.continue_jump(cx);
    }

    fn continue_jump(&mut self, cx: &mut Context<Self>) {
        let Some((id, left)) = self.jump.take() else { return };
        if let Some(index) = self.index_of(&id) {
            self.reveal(index);
            self.flash = Some(id);
            self.flash_epoch += 1;
            let epoch = self.flash_epoch;
            cx.spawn(async move |this, cx| {
                cx.background_executor().timer(FLASH).await;
                let _ = this.update(cx, |this, cx| {
                    if this.flash_epoch == epoch {
                        this.flash = None;
                        cx.notify();
                    }
                });
            })
            .detach();
            cx.notify();
        } else if self.more && left > 0 {
            self.jump = Some((id, left - 1));
            self.load_older(cx);
        }
    }

    /// Soon marks what is on screen as read, if someone is looking.
    pub(super) fn check_reads(&mut self, cx: &mut Context<Self>) {
        self.check_reads_after(READ_DELAY, cx);
    }

    fn check_reads_after(&mut self, delay: Duration, cx: &mut Context<Self>) {
        if self.reading || std::mem::replace(&mut self.read_check, true) {
            return;
        }
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(delay).await;
            let _ = this.update(cx, |this, cx| {
                this.read_check = false;
                this.read_visible(cx);
            });
        })
        .detach();
    }

    fn read_visible(&mut self, cx: &mut Context<Self>) {
        // Unread messages are only known once the server has said which they are.
        if !self.visible || self.unread.is_none() || !self.chat.read(cx).focused {
            return;
        }
        let me = self.me(cx).id.clone();
        let frame = self.list.viewport_bounds();
        let mut ready = Vec::new();
        for (index, row) in self.rows.iter().enumerate() {
            let Item::Message(message) = &row.item else { continue };
            let readable = row.sender != me && (message.content.is_some() || message.is_system());
            if !readable || self.acknowledged.contains(&message.id) {
                continue;
            }
            let Some(bounds) = self.list.bounds_for_item(index + 1) else { continue };
            let shown = bounds.bottom().min(frame.bottom()) - bounds.top().max(frame.top());
            if shown <= px(0.) {
                continue;
            }
            if self.held.contains(&message.id) {
                if shown / bounds.size.height.max(px(1.)) >= 0.5 {
                    self.viewed.insert(message.id.clone());
                }
            } else if !message.read_by.iter().any(|receipt| receipt.user_id == me) {
                ready.push(message.id.clone());
            }
        }
        if self.at_bottom() {
            ready.extend(self.held.drain());
            self.viewed.clear();
        }
        if !ready.is_empty() {
            self.mark(ready, cx);
        }
    }

    fn mark(&mut self, ids: Vec<Id>, cx: &mut Context<Self>) {
        let Some(device) = self.device(cx) else { return };
        self.reading = true;
        self.acknowledged.extend(ids.iter().cloned());
        let (dm, id) = (self.chat.read(cx).dm.clone(), self.id.clone());
        let work = async move {
            for (index, batch) in ids.chunks(READ_BATCH).enumerate() {
                if dm.mark_read(&id, &device, batch).await.is_err() {
                    return ids[index * READ_BATCH..].to_vec();
                }
            }
            Vec::new()
        };
        go(cx, work, |this, failed: Vec<Id>, cx| {
            this.reading = false;
            this.chat.update(cx, |chat, cx| chat.refresh(cx));
            for id in &failed {
                this.acknowledged.remove(id);
            }
            let delay = if failed.is_empty() { READ_DELAY } else { READ_RETRY };
            this.check_reads_after(delay, cx);
        });
    }

    // Writing

    pub(super) fn is_group(&self) -> bool {
        self.context.as_ref().is_some_and(|context| context.kind == Kind::Group)
    }

    pub(super) fn accepted(&self) -> bool {
        self.context.as_ref().is_some_and(|context| context.invite_status == InviteStatus::Accepted)
    }

    /// We asked to talk and wait for the answer.
    pub(super) fn asked(&self, cx: &App) -> bool {
        self.context.as_ref().is_some_and(|context| context.invite_status == InviteStatus::Pending && context.invited_by.as_ref() == Some(&self.me(cx).id))
    }

    pub(super) fn declined(&self) -> bool {
        self.context.as_ref().is_some_and(|context| context.invite_status == InviteStatus::Declined)
    }

    pub(super) fn sent_in_request(&self, cx: &App) -> u32 {
        let me = &self.me(cx).id;
        self.messages.iter().flatten().filter(|message| message.sender_id == *me).count() as u32
    }

    pub(super) fn request_open(&self, cx: &App) -> bool {
        let waiting = self.outbox.iter().filter(|message| !matches!(message.delivery, Delivery::Failed(_))).count() as u32;
        let sent = self.context.as_ref().map_or(0, |context| context.request_sent).max(self.sent_in_request(cx) + waiting);
        self.asked(cx) && sent < REQUEST_LIMIT
    }

    pub(super) fn needs_device(&self) -> bool {
        self.context.as_ref().is_some_and(|context| context.kind == Kind::Direct && !context.unreachable.is_empty())
    }

    pub(super) fn paused(&self) -> bool {
        self.context.as_ref().is_some_and(|context| context.peer_opted_out || context.self_opted_out)
    }

    pub(super) fn can_send(&self, cx: &App) -> bool {
        (self.accepted() || self.request_open(cx))
            && !self.needs_device()
            && !self.paused()
            && !self.locked
            && !self.context.as_ref().is_some_and(|context| context.untrusted)
    }

    pub(super) fn sync_composer(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(context) = self.context.clone() else { return };
        let can_send = self.can_send(cx);
        let group = context.kind == Kind::Group;
        let placeholder = if !can_send && !self.accepted() && !self.request_open(cx) {
            if group { "Accept the invite to write".into() } else { "Waiting for them to accept".into() }
        } else if group {
            format!("Message {}", context.title())
        } else {
            format!("Message @{}", context.peer.handle)
        };
        let people = if group { context.others.iter().map(|member| member.user.clone()).collect() } else { Vec::new() };
        self.composer.update(cx, |composer, cx| composer.update_for(can_send, &placeholder, people, window, cx));
    }

    fn typing(&mut self, cx: &mut Context<Self>) {
        if self.accepted() && self.typing_sent.is_none_or(|sent| sent.elapsed() > TYPING_EVERY) {
            self.typing_sent = Some(Instant::now());
            self.chat.read(cx).send_typing(&self.id);
        }
    }

    fn send(&mut self, payload: Payload, cx: &mut Context<Self>) {
        self.typing_sent = None;
        self.action_error = SharedString::default();
        self.outbox.push(Rc::new(Outbound { id: uuid::Uuid::new_v4().to_string(), created_at: Local::now(), payload, delivery: Delivery::Sending }));
        self.rebuild(cx);
        self.scroll_down(cx);
        self.deliver(cx);
    }

    /// Sends the outbox one message at a time, so the order stays right.
    fn deliver(&mut self, cx: &mut Context<Self>) {
        let next = self.outbox.iter().find(|message| message.delivery == Delivery::Sending).cloned();
        let (Some(message), Some(device), Some(context), false) = (next, self.device(cx), self.context.clone(), self.delivering) else { return };
        self.delivering = true;
        let (dm, id, peer) = (self.chat.read(cx).dm.clone(), self.id.clone(), context.peer.id.clone());
        let sent = message.clone();
        let (payload, attachment) = (message.payload.encode(), message.payload.voice.as_ref().map(|voice| &voice.id).or(message.payload.file.as_ref().map(|file| &file.id)).cloned());
        let message_id = message.id.clone();
        let work = async move {
            let out = Outgoing { id: &id, device: &device, peer_id: Some(&peer), message_id: &message_id, payload: &payload, attachment_id: attachment.as_deref(), edit: false };
            dm.transmit(out).await
        };
        go(cx, work, move |this, result, cx| {
            this.delivering = false;
            let delivery = match result {
                Ok(context) => {
                    this.context = Some(Rc::new(context));
                    Delivery::Sent
                }
                Err(error) => Delivery::Failed(error_text(&error).into()),
            };
            if let Some(entry) = this.outbox.iter_mut().find(|entry| entry.id == sent.id) {
                *entry = Rc::new(Outbound { delivery, ..(*sent).clone() });
            }
            this.rebuild(cx);
            this.chat.update(cx, |chat, cx| chat.refresh(cx));
            this.catch_up(cx);
            this.deliver(cx);
        });
    }

    /// Fetches what we just sent without waiting for the server to say so.
    fn catch_up(&mut self, cx: &mut Context<Self>) {
        let me = cx.entity();
        if let Some(window) = cx.windows().first().copied() {
            cx.defer(move |cx| {
                let _ = window.update(cx, |_, window, cx| me.update(cx, |this, cx| this.refresh(false, window, cx)));
            });
        }
    }

    pub(super) fn retry(&mut self, id: &str, cx: &mut Context<Self>) {
        if let Some(entry) = self.outbox.iter_mut().find(|entry| entry.id == id) {
            *entry = Rc::new(Outbound { delivery: Delivery::Sending, ..(**entry).clone() });
            self.rebuild(cx);
            self.deliver(cx);
        }
    }

    pub(super) fn dismiss(&mut self, id: &str, cx: &mut Context<Self>) {
        self.outbox.retain(|entry| entry.id != id);
        self.rebuild(cx);
    }

    pub(super) fn reply_to(&mut self, message: &Message, window: &mut Window, cx: &mut Context<Self>) {
        let author = self.context.as_ref().and_then(|context| context.person(&message.sender_id)).cloned().unwrap_or_default();
        let text = message.content.as_ref().map(|content| snippet(&content.text)).unwrap_or_default();
        let reply = Reply { id: message.id.clone(), author, snippet: text };
        self.composer.update(cx, |composer, cx| {
            composer.set_reply(Some(reply), cx);
            composer.focus(window, cx);
        });
    }

    // Changing messages

    fn edit_last(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let me = self.me(cx).id.clone();
        let latest = self.messages.iter().flatten().rev().find(|message| message.sender_id == me && message.content.as_ref().is_some_and(|content| !content.text.is_empty())).cloned();
        if let Some(message) = latest.filter(|_| self.accepted()) {
            self.start_edit(&message, window, cx);
        }
    }

    pub(super) fn start_edit(&mut self, message: &Message, window: &mut Window, cx: &mut Context<Self>) {
        let Some(content) = &message.content else { return };
        let text = content.text.clone();
        let field = cx.new(|cx| MentionInput::new(self.chat.clone(), &text, window, cx));
        cx.subscribe_in(&field, window, |this, _, event, window, cx| match event {
            MentionEvent::Submit => this.save_edit(window, cx),
            MentionEvent::Escape => this.cancel_edit(window, cx),
            MentionEvent::Change => {
                // The field grows with its text.
                if let Some(index) = this.edit.as_ref().and_then(|edit| this.index_of(&edit.id)) {
                    this.list.remeasure_items(index + 1..index + 2);
                }
                cx.notify();
            }
            MentionEvent::Up => {}
        })
        .detach();
        let end = text.len();
        field.update(cx, |field, cx| {
            if let Some(context) = self.context.as_ref().filter(|context| context.kind == Kind::Group) {
                field.people = context.others.iter().map(|member| member.user.clone()).collect();
            }
            field.state.update(cx, |state, cx| state.set_selected_range(end..end, cx));
            field.focus(window, cx);
        });
        self.edit = Some(Edit { id: message.id.clone(), field, initial: text, busy: false, error: SharedString::default() });
        if let Some(index) = self.index_of(&message.id) {
            self.list.remeasure_items(index + 1..index + 2);
            self.list.scroll_to_reveal_item(index + 1);
        }
        cx.notify();
    }

    pub(super) fn cancel_edit(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(index) = self.edit.take().and_then(|edit| self.index_of(&edit.id)) {
            self.list.remeasure_items(index + 1..index + 2);
        }
        self.composer.update(cx, |composer, cx| composer.focus(window, cx));
        cx.notify();
    }

    pub(super) fn edit_too_long(&self, cx: &App) -> bool {
        self.edit.as_ref().is_some_and(|edit| edit.field.read(cx).text(cx).trim().len() > MESSAGE_BYTE_LIMIT)
    }

    pub(super) fn save_edit(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let too_long = self.edit_too_long(cx);
        let Some(edit) = &mut self.edit else { return };
        let text = edit.field.read(cx).text(cx).trim().to_owned();
        if edit.busy || text.is_empty() || too_long {
            return;
        }
        if text == edit.initial {
            return self.cancel_edit(window, cx);
        }
        edit.busy = true;
        edit.error = SharedString::default();
        let message_id = edit.id.clone();
        let content = self.message(&message_id).and_then(|message| message.content.clone());
        let peer = self.context.as_ref().map(|context| context.peer.id.clone());
        let (Some(content), Some(device), Some(peer)) = (content, self.device(cx), peer) else { return };
        let payload = Payload { text: INDEX.render(&text), ..content }.encode();
        let (dm, id, target) = (self.chat.read(cx).dm.clone(), self.id.clone(), message_id.clone());
        let work = async move {
            let out = Outgoing { id: &id, device: &device, peer_id: Some(&peer), message_id: &target, payload: &payload, attachment_id: None, edit: true };
            dm.transmit(out).await
        };
        go_in(window, cx, work, move |this, result, window, cx| {
            match result {
                Ok(_) => {
                    this.refresh_one(message_id, cx);
                    this.cancel_edit(window, cx);
                }
                Err(error) => {
                    if let Some(edit) = &mut this.edit {
                        edit.busy = false;
                        edit.error = error_text(&error).into();
                    }
                }
            }
            cx.notify();
        });
        cx.notify();
    }

    fn change(&mut self, id: &str, edit: impl FnOnce(&mut Message), cx: &mut Context<Self>) {
        if let Some(entry) = self.messages.iter_mut().flatten().find(|entry| entry.id == id) {
            let mut message = (**entry).clone();
            edit(&mut message);
            *entry = Rc::new(message);
            self.rebuild(cx);
        }
    }

    /// Everyone has at most one reaction on a message.
    pub(super) fn react(&mut self, id: &str, emoji: Option<String>, cx: &mut Context<Self>) {
        let me = self.me(cx).id.clone();
        self.change(id, |message| {
            let mine = message.reactions.iter().position(|reaction| reaction.user_id == me);
            match (mine, &emoji) {
                (Some(at), Some(emoji)) => message.reactions[at].emoji = emoji.clone(),
                (Some(at), None) => drop(message.reactions.remove(at)),
                (None, Some(emoji)) => message.reactions.push(Reaction { user_id: me, emoji: emoji.clone() }),
                (None, None) => {}
            }
        }, cx);
        let (dm, conversation, target) = (self.chat.read(cx).dm.clone(), self.id.clone(), id.to_owned());
        let again = target.clone();
        go(cx, async move { dm.react(&conversation, &target, emoji.as_deref()).await }, move |this, result, cx| this.changed(again, result, cx));
    }

    pub(super) fn vote(&mut self, id: &str, option: Option<usize>, cx: &mut Context<Self>) {
        let me = self.me(cx).id.clone();
        self.change(id, |message| {
            message.votes.retain(|vote| vote.user_id != me);
            if let Some(option) = option {
                message.votes.push(Vote { user_id: me, option });
            }
        }, cx);
        let (dm, conversation, target) = (self.chat.read(cx).dm.clone(), self.id.clone(), id.to_owned());
        let again = target.clone();
        go(cx, async move { dm.vote(&conversation, &target, option).await }, move |this, result, cx| this.changed(again, result, cx));
    }

    fn changed(&mut self, id: Id, result: Result<(), Error>, cx: &mut Context<Self>) {
        if let Err(error) = result {
            self.action_error = error_text(&error).into();
        }
        self.refresh_one(id, cx);
        cx.notify();
    }

    pub(super) fn delete(&mut self, id: &str, cx: &mut Context<Self>) -> Task<Result<(), String>> {
        let (dm, conversation, target) = (self.chat.read(cx).dm.clone(), self.id.clone(), id.to_owned());
        let gone = target.clone();
        let work = attempt(cx, async move { dm.remove(&conversation, &target).await });
        cx.spawn(async move |this, cx| {
            work.await?;
            let _ = this.update(cx, |this, cx| {
                this.messages.iter_mut().for_each(|messages| messages.retain(|entry| entry.id != gone));
                this.composer.update(cx, |composer, cx| {
                    if composer.replying_to() == Some(&gone) {
                        composer.set_reply(None, cx);
                    }
                });
                this.rebuild(cx);
                this.chat.update(cx, |chat, cx| chat.refresh(cx));
            });
            Ok(())
        })
    }

    // Requests

    pub(super) fn respond(&mut self, accept: bool, window: &mut Window, cx: &mut Context<Self>) {
        let Some(device) = self.device(cx).filter(|_| !self.responding && !self.locked) else { return };
        self.responding = true;
        self.action_error = SharedString::default();
        let (dm, id) = (self.chat.read(cx).dm.clone(), self.id.clone());
        go_in(window, cx, async move { dm.respond(&id, &device, accept).await }, move |this, result, window, cx| {
            this.responding = false;
            match result {
                // Declining a group invite leaves the group.
                Ok(()) if !accept && this.is_group() => cx.emit(ThreadEvent::Closed(this.id.clone())),
                Ok(()) => {
                    if let Some(context) = &this.context {
                        let status = if accept { InviteStatus::Accepted } else { InviteStatus::Declined };
                        let mut context = (**context).clone();
                        context.invite_status = status;
                        this.context = Some(Rc::new(context));
                    }
                }
                Err(error) => this.action_error = error_text(&error).into(),
            }
            this.sync_composer(window, cx);
            this.chat.update(cx, |chat, cx| chat.refresh(cx));
            this.refresh(true, window, cx);
            cx.notify();
        });
        cx.notify();
    }

    pub(super) fn unblock(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(device) = self.device(cx).filter(|_| !self.responding) else { return };
        self.responding = true;
        self.action_error = SharedString::default();
        let (dm, id) = (self.chat.read(cx).dm.clone(), self.id.clone());
        go_in(window, cx, async move { dm.unblock(&id, &device).await }, |this, result, window, cx| {
            this.responding = false;
            if let Err(error) = result {
                this.action_error = error_text(&error).into();
            }
            this.chat.update(cx, |chat, cx| chat.refresh(cx));
            this.refresh(true, window, cx);
            cx.notify();
        });
        cx.notify();
    }
}
