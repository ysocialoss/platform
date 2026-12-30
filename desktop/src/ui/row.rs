//! One message in a conversation.

use std::cell::Cell;
use std::collections::BTreeMap;
use std::rc::Rc;
use std::time::{Duration, Instant};

use chrono::{DateTime, Local};
use gpui_kit::component::WindowExt as _;
use gpui_kit::component::popover::Popover;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::body::{message_body, open_profile};
use super::emoji::{EmojiPicker, INDEX};
use super::files::file_message;
use super::info;
use super::kit::*;
use super::media::{gif_url, picture, shape};
use super::report;
use super::theme::{self, colors, over};
use super::thread::{Delivery, FLASH, Item, Row, Thread, snippet};
use super::voice::VoiceMessage;
use super::clock;
use crate::dm::{Message, join_names, parse_time};
use crate::payload::{Payload, PollPart};
use crate::types::*;

const AVATAR: f32 = 36.;
const GAP: f32 = 10.;
const GIF_HEIGHT: f32 = 256.;
const MAX_SEEN: usize = 6;
const YELLOW_400: u32 = 0xfacc15;
const CHOICES: [(&str, &str); 7] =
    [("👍", "Thumbs up"), ("❤️", "Love"), ("😂", "Funny"), ("🎉", "Celebrate"), ("😮", "Surprised"), ("🙏", "Thanks"), ("👀", "Looking")];

pub fn full_time(time: &DateTime<Local>) -> String {
    format!("{} at {}", time.format("%A, %B %-d, %Y"), clock(time))
}

pub fn medium_time(time: &DateTime<Local>) -> String {
    format!("{}, {}", time.format("%b %-d, %Y"), clock(time))
}

/// A line of text in the middle of a rule, for days and new messages.
fn separator(text: impl Into<SharedString>, ink: Hsla, line: Hsla) -> Div {
    let rule = move || div().flex_1().h(px(1.)).bg(line);
    div()
        .my(px(12.))
        .flex()
        .items_center()
        .gap(px(12.))
        .text_size(px(12.))
        .line_height(px(16.))
        .text_color(ink)
        .child(rule())
        .child(text.into())
        .child(rule())
}

fn lasted(started: &str, ended: &str) -> String {
    let seconds = (parse_time(ended) - parse_time(started)).num_seconds().max(0);
    match (seconds, seconds / 60, seconds / 3600) {
        (..60, ..) => "a few seconds".into(),
        (_, 1, _) => "1 minute".into(),
        (_, minutes @ ..60, _) => format!("{minutes} minutes"),
        (.., 1) => "1 hour".into(),
        (.., hours) => format!("{hours} hours"),
    }
}

fn missed(event: &SystemEvent, me: &str) -> bool {
    event.kind == SystemKind::Call
        && event.actor_id != me
        && event.call.as_ref().is_some_and(|call| call.ended_at.is_some() && !call.joined_ids.iter().any(|id| id == me))
}

/// Plain words for a group event, naming the reader "you".
fn system_text(event: &SystemEvent, person: &dyn Fn(&str) -> Option<String>, me: &str, group: bool) -> String {
    let who = |id: &str, start: bool| match id {
        id if id == me => if start { "You" } else { "you" }.to_owned(),
        id => person(id).unwrap_or_else(|| "Someone".into()),
    };
    let actor = who(&event.actor_id, true);
    let targets = join_names(&event.target_ids.iter().map(|id| who(id, false)).collect::<Vec<_>>());
    let name = event.name.as_deref().filter(|name| !name.is_empty());
    match event.kind {
        SystemKind::Created => match name {
            Some(name) => format!("{actor} created “{name}” with {targets}"),
            None => format!("{actor} created the group with {targets}"),
        },
        SystemKind::Added => format!("{actor} added {targets}"),
        SystemKind::Removed => format!("{actor} removed {targets}"),
        SystemKind::Left => format!("{actor} left the group"),
        SystemKind::Renamed => match name {
            Some(name) => format!("{actor} renamed the group to “{name}”"),
            None => format!("{actor} removed the group name"),
        },
        SystemKind::Promoted => format!("{actor} made {targets} an owner"),
        SystemKind::Demoted => format!("{actor} removed {targets} as owner"),
        SystemKind::Call => match event.call.as_ref().and_then(|call| Some(lasted(&call.started_at, call.ended_at.as_deref()?))) {
            None => format!("{actor} started a call"),
            Some(duration) if missed(event, me) => format!("You missed a call from {} that lasted {duration}", who(&event.actor_id, false)),
            Some(duration) => format!("{actor} started a call that lasted {duration}"),
        },
        SystemKind::IdentityChanged if group => format!("{actor}’s security code changed. Tap to view."),
        SystemKind::IdentityChanged => format!("Your security code with {actor} changed. Tap to view."),
    }
}

/// "You, Ana and 2 others reacted with fire".
fn reacted(people: &[String], mine: bool, label: &str) -> String {
    let count = people.len() + usize::from(mine);
    let mut names: Vec<&str> = mine.then_some("You").into_iter().collect();
    names.extend(people.iter().map(String::as_str).take(if mine { 2 } else { 3 }));
    let list = match count - names.len() {
        0 => match names.split_last() {
            Some((last, rest)) if !rest.is_empty() => format!("{} and {last}", rest.join(", ")),
            _ => names.concat(),
        },
        1 => format!("{} and 1 other", names.join(", ")),
        rest => format!("{} and {rest} others", names.join(", ")),
    };
    format!("{list} reacted with {label}")
}

pub fn report_text(content: &Payload) -> String {
    let mut lines: Vec<String> = Vec::new();
    if !content.text.is_empty() {
        lines.push(content.text.clone());
    }
    lines.extend(content.gif.as_ref().map(|_| "[GIF]".into()));
    lines.extend(content.poll.as_ref().map(|poll| format!("[Poll: {}]", poll.title)));
    lines.extend(content.voice.as_ref().map(|_| "[Voice message]".into()));
    lines.extend(content.file.as_ref().map(|file| format!("[File: {}]", file.name)));
    lines.join("\n")
}

/// The row of quick reactions, or the full picker behind its last button.
struct Tray {
    thread: WeakEntity<Thread>,
    message: Id,
    more: Option<Entity<EmojiPicker>>,
    popover: WeakEntity<gpui_kit::component::popover::PopoverState>,
}

impl Tray {
    fn pick(&mut self, emoji: &str, window: &mut Window, cx: &mut Context<Self>) {
        let _ = self.thread.update(cx, |thread, cx| thread.toggle_reaction(&self.message, emoji, cx));
        let popover = self.popover.clone();
        window.defer(cx, move |window, cx| {
            let _ = popover.update(cx, |popover, cx| popover.dismiss(window, cx));
        });
    }
}

impl Render for Tray {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        if let Some(picker) = &self.more {
            return div().w(px(308.)).p(px(10.)).rounded(px(14.)).bg(c.card).border_1().border_color(c.border).shadow_md().child(picker.clone());
        }
        let cell = |id: usize, name: SharedString| {
            div()
                .id(id)
                .w(px(42.))
                .h(px(42.))
                .flex()
                .items_center()
                .justify_center()
                .rounded_full()
                .text_size(px(26.))
                .line_height(px(34.))
                .cursor_pointer()
                .hover(|this| this.bg(c.muted).text_size(px(32.)))
                .tooltip(tip(name))
        };
        div()
            .h(px(50.))
            .p(px(4.))
            .flex()
            .rounded_full()
            .bg(c.card)
            .border_1()
            .border_color(c.border)
            .shadow_md()
            .children(CHOICES.iter().enumerate().map(|(index, (emoji, name))| {
                cell(index, (*name).into()).child(theme::emoji(*emoji)).on_click(cx.listener(move |this, _, window, cx| this.pick(emoji, window, cx)))
            }))
            .child(cell(CHOICES.len(), "More emoji".into()).text_color(c.muted_foreground).child(icon("ellipsis", 24.)).on_click(cx.listener(|this, _, window, cx| {
                let me = cx.weak_entity();
                this.more = Some(cx.new(|cx| {
                    EmojiPicker::new(window, cx, move |emoji, window, cx| {
                        let _ = me.update(cx, |this, cx| this.pick(&emoji, window, cx));
                    })
                }));
                cx.notify();
            })))
    }
}

#[derive(IntoElement)]
struct PollFill {
    share: f32,
    color: Hsla,
}

#[derive(Clone, Copy)]
struct PollMotion {
    start: f32,
    target: f32,
    changed: Instant,
}

impl PollMotion {
    const DURATION: Duration = Duration::from_millis(500);

    fn width(self) -> f32 {
        let t = self.changed.elapsed().as_secs_f32() / Self::DURATION.as_secs_f32();
        self.start + (self.target - self.start) * css_easing(t, 0., 0., 0.58, 1.)
    }
}

impl RenderOnce for PollFill {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let now = Instant::now();
        let state = window.use_keyed_state("poll-fill", cx, |_, _| {
            Cell::new(PollMotion { start: self.share, target: self.share, changed: now })
        });
        let state = state.read(cx);
        let mut motion = state.get();
        let reduced = cx.reduce_motion();
        if motion.target != self.share || reduced {
            motion = PollMotion { start: if reduced { self.share } else { motion.width() }, target: self.share, changed: now };
            state.set(motion);
        }
        let width = motion.width();
        if motion.start != motion.target && now.duration_since(motion.changed) < PollMotion::DURATION {
            window.request_animation_frame();
        }
        div().absolute().left_0().top_0().bottom_0()
            .w(relative(width))
            .rounded_l(px(9.))
            .when(width >= 1., |this| this.rounded_r(px(9.)))
            .bg(self.color)
    }
}

impl Thread {
    pub(super) fn toggle_reaction(&mut self, id: &str, emoji: &str, cx: &mut Context<Self>) {
        let me = self.me(cx).id.clone();
        let mine = self.message(id).is_some_and(|message| message.reactions.iter().any(|reaction| reaction.user_id == me && reaction.emoji == emoji));
        self.react(id, (!mine).then(|| emoji.to_owned()), cx);
    }

    fn name_of(&self, id: &str) -> Option<String> {
        self.context.as_ref()?.person(id).map(|user| user.name().to_owned())
    }

    fn system(&self, event: &SystemEvent, id: &Id, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let me = self.me(cx).id.clone();
        let text = system_text(event, &|id| self.name_of(id), &me, self.is_group());
        let symbol = match event.kind {
            SystemKind::IdentityChanged => Some("shield-check"),
            SystemKind::Call if missed(event, &me) => Some("phone-missed"),
            SystemKind::Call => Some("phone"),
            _ => None,
        };
        let pill = div()
            .id(SharedString::from(format!("system-{id}")))
            .max_w(relative(0.9))
            .flex()
            .items_center()
            .gap(px(6.))
            .rounded_full()
            .bg(c.muted.opacity(0.6))
            .px(px(12.))
            .py(px(4.))
            .text_center()
            .text_size(px(12.))
            .line_height(px(16.))
            .text_color(c.muted_foreground)
            .children(symbol.map(|name| icon(name, 14.)))
            .child(text);
        let pill = if event.kind == SystemKind::IdentityChanged {
            let actor = event.actor_id.clone();
            pill.cursor_pointer().hover(|this| this.bg(c.muted)).on_click(cx.listener(move |this, _, _, cx| {
                this.code_for = Some(actor.clone());
                this.show_code = true;
                cx.notify();
            }))
        } else {
            pill
        };
        div().my(px(8.)).flex().justify_center().child(pill).into_any_element()
    }

    fn seen_by(&self, seen: &[(Id, DateTime<Local>)], cx: &App) -> Option<AnyElement> {
        let c = colors(cx);
        let context = self.context.as_ref()?;
        let readers: Vec<_> = seen.iter().filter_map(|(id, time)| Some((context.person(id)?, time))).collect();
        let place = div().absolute().right(px(8.)).bottom(px(4.));
        let (_, first) = readers.first()?;
        if !self.is_group() {
            return Some(place.text_size(px(11.2)).line_height(px(16.)).text_color(c.muted_foreground).child(format!("Seen · {}", clock(first))).into_any_element());
        }
        let names = readers.iter().map(|(user, _)| user.name()).collect::<Vec<_>>().join(", ");
        let chat = self.chat.read(cx);
        Some(
            place
                .id("seen")
                .tooltip(tip(format!("Seen by {names}")))
                .flex()
                .h(px(16.))
                .items_center()
                .children(readers.iter().take(MAX_SEEN).enumerate().map(|(index, (user, _))| {
                    div().when(index > 0, |this| this.ml(px(-4.))).child(person_avatar(user, 16., chat).ring(1., c.background))
                }))
                .when(readers.len() > MAX_SEEN, |this| {
                    this.child(div().pl(px(6.)).text_size(px(10.4)).text_color(c.muted_foreground).child(format!("+{}", readers.len() - MAX_SEEN)))
                })
                .into_any_element(),
        )
    }

    fn poll(&self, id: &Id, poll: &PollPart, votes: &[Vote], can_vote: bool, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let me = &self.me(cx).id;
        let mine = votes.iter().find(|vote| vote.user_id == *me).map(|vote| vote.option);
        let total = votes.len();
        let options = poll.options.iter().enumerate().map(|(index, option)| {
            let count = votes.iter().filter(|vote| vote.option == index).count();
            let share = if total == 0 { 0 } else { (count as f32 / total as f32 * 100.).round() as u32 };
            let chosen = mine == Some(index);
            let target = id.clone();
            div()
                .id(("option", index))
                .relative()
                .flex()
                .w_full()
                .items_center()
                .gap(px(8.))
                .overflow_hidden()
                .rounded(px(10.))
                .border_1()
                .border_color(c.border)
                .bg(c.background)
                .px(px(12.))
                .py(px(8.))
                .when(can_vote, |this| {
                    this.cursor_pointer()
                        .hover(|this| this.bg(over(c.muted.opacity(0.6), c.background)))
                        .on_click(cx.listener(move |this, _, _, cx| this.vote(&target, (!chosen).then_some(index), cx)))
                })
                .child(PollFill {
                    share: share as f32 / 100.,
                    color: if chosen { c.primary.opacity(0.2) } else { c.muted },
                })
                .child(
                    div()
                        .relative()
                        .size(px(16.))
                        .flex_shrink_0()
                        .flex()
                        .items_center()
                        .justify_center()
                        .rounded_full()
                        .border_1()
                        .border_color(c.muted_foreground.opacity(0.6))
                        .when(chosen, |this| this.child(icon("check", 12.))),
                )
                .child(div().relative().flex_1().min_w_0().child(option.clone()))
                .child(div().relative().flex_shrink_0().text_size(px(12.)).text_color(c.muted_foreground).child(format!("{share}%")))
        });
        let options: Vec<_> = options.collect();
        div()
            .id(SharedString::from(format!("poll-{id}")))
            .w_full()
            .max_w(px(384.))
            .flex()
            .flex_col()
            .gap(px(8.))
            .rounded(px(14.))
            .border_1()
            .border_color(c.border)
            .bg(c.card)
            .px(px(14.))
            .py(px(12.))
            .text_size(px(14.))
            .line_height(px(20.))
            .child(
                div()
                    .flex()
                    .items_start()
                    .gap(px(8.))
                    .font_weight(FontWeight::SEMIBOLD)
                    .child(div().mt(px(2.)).child(icon("list-checks", 16.).text_color(c.muted_foreground)))
                    .child(div().flex_1().min_w_0().child(poll.title.clone())),
            )
            .child(div().flex().flex_col().gap(px(6.)).children(options))
            .child(div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(format!(
                "{total} {}{}",
                if total == 1 { "vote" } else { "votes" },
                if can_vote { "" } else { " · open once accepted" }
            )))
            .into_any_element()
    }

    fn reactions(&self, message: &Message, can_write: bool, cx: &mut Context<Self>) -> Option<AnyElement> {
        if message.reactions.is_empty() {
            return None;
        }
        let c = colors(cx);
        let me = self.me(cx).id.clone();
        let mut order: Vec<&str> = Vec::new();
        let mut groups: BTreeMap<&str, (bool, Vec<String>)> = BTreeMap::new();
        for reaction in &message.reactions {
            let group = groups.entry(&reaction.emoji).or_insert_with(|| {
                order.push(&reaction.emoji);
                Default::default()
            });
            if reaction.user_id == me {
                group.0 = true;
            } else {
                group.1.push(self.name_of(&reaction.user_id).unwrap_or_else(|| "Someone".into()));
            }
        }
        let chips = order.into_iter().map(|emoji| {
            let (mine, people) = &groups[emoji];
            let (mine, count) = (*mine, people.len() + usize::from(*mine));
            let label = CHOICES
                .iter()
                .find(|(choice, _)| *choice == emoji)
                .map(|(_, label)| (*label).to_owned())
                .or_else(|| INDEX.name_of(emoji).map(|name| name.replace('_', " ")))
                .unwrap_or_else(|| emoji.to_owned());
            let chip = div()
                .id(SharedString::from(format!("reaction-{emoji}")))
                .flex()
                .items_center()
                .rounded_full()
                .border_1()
                .tooltip(tip(reacted(people, mine, &label)));
            if !can_write {
                return chip
                    .h(px(28.))
                    .gap(px(4.))
                    .px(px(8.))
                    .bg(c.background)
                    .border_color(c.border)
                    .text_size(px(12.))
                    .text_color(c.muted_foreground)
                    .child(theme::emoji(emoji.to_owned()))
                    .child(count.to_string());
            }
            let tint = |amount: f32| over(c.foreground.opacity(amount), c.background);
            let (target, emoji_id) = (message.id.clone(), emoji.to_owned());
            chip.h(px(32.))
                .gap(px(6.))
                .pl(px(8.))
                .pr(px(10.))
                .text_size(px(13.))
                .font_weight(FontWeight::MEDIUM)
                .cursor_pointer()
                .map(|this| {
                    if mine {
                        this.bg(tint(0.11)).border_color(tint(0.11)).hover(|this| this.bg(tint(0.15)))
                    } else {
                        this.bg(c.background).border_color(c.border).text_color(c.muted_foreground).hover(|this| this.bg(c.muted).text_color(c.foreground))
                    }
                })
                .child(div().text_size(px(16.)).line_height(px(16.)).child(theme::emoji(emoji.to_owned())))
                .child(count.to_string())
                .on_click(cx.listener(move |this, _, _, cx| this.toggle_reaction(&target, &emoji_id, cx)))
        });
        let chips: Vec<_> = chips.collect();
        let row = div().mt(px(2.)).flex().flex_wrap().items_center().gap(px(6.)).children(chips);
        Some(if can_write { row.py(px(2.)).ml(px(-2.)).child(self.tray(&message.id, cx)).into_any_element() } else { row.into_any_element() })
    }

    /// The round button that offers more reactions.
    fn tray(&self, id: &Id, cx: &mut Context<Self>) -> AnyElement {
        let (thread, message) = (cx.weak_entity(), id.clone());
        let trigger = icon_button_sized("react", "smile-plus", "Add reaction", 32., 18., Look::Outline, cx).rounded_full().text_color(colors(cx).muted_foreground);
        Popover::new(SharedString::from(format!("tray-{id}")))
            .anchor(Anchor::BottomLeft)
            .appearance(false)
            .trigger(trigger)
            .content(move |_, window, cx| {
                let popover = cx.weak_entity();
                
                window.use_keyed_state(SharedString::from(format!("tray-{message}")), cx, |_, _| Tray { thread: thread.clone(), message: message.clone(), more: None, popover })
            })
            .into_any_element()
    }

    fn choose_emoji(&mut self, id: &Id, window: &mut Window, cx: &mut Context<Self>) {
        let (thread, id) = (cx.weak_entity(), id.clone());
        let picker = cx.new(|cx| {
            EmojiPicker::new(window, cx, move |emoji, window, cx| {
                window.close_dialog(cx);
                let _ = thread.update(cx, |thread, cx| thread.react(&id, Some(emoji), cx));
            })
        });
        window.open_dialog(cx, move |dialog, _, cx| {
            styled_dialog(dialog, 384., cx).child(div().flex().flex_col().gap(px(16.)).child(dialog_title("Choose an emoji")).child(picker.clone()))
        });
    }

    fn ask_delete(&mut self, id: &Id, window: &mut Window, cx: &mut Context<Self>) {
        let question = Question {
            title: "Delete this message?".into(),
            description: if self.is_group() {
                "It disappears for everyone and can’t be brought back.".into()
            } else {
                "It disappears for both of you and can’t be brought back.".into()
            },
            confirm: "Delete".into(),
            destructive: true,
        };
        let (thread, id) = (cx.entity(), id.clone());
        confirm(question, window, cx, move |_, cx| thread.update(cx, |thread, cx| thread.delete(&id, cx)));
    }

    fn report(&mut self, message: &Message, window: &mut Window, cx: &mut Context<Self>) {
        let text = |message: &Message| message.content.as_ref().map(|content| (message.id.clone(), report_text(content)));
        let Some(reported) = text(message) else { return };
        let before = self.messages.iter().flatten().take_while(|entry| entry.id != message.id).filter_map(|entry| text(entry));
        let mut earlier: Vec<_> = before.collect();
        earlier.drain(..earlier.len().saturating_sub(report::MAX_CONTEXT));
        let handle = self.context.as_ref().and_then(|context| context.person(&message.sender_id)).map(|user| user.handle.clone()).unwrap_or_default();
        report::open(&self.chat, &self.id, reported, earlier, &handle, window, cx);
    }

    fn tools(&self, message: &Rc<Message>, mine: bool, can_write: bool, cx: &mut Context<Self>) -> Stateful<Div> {
        let c = colors(cx);
        let tool = |id: &'static str, name: &str, label: &'static str, danger: bool, cx: &mut Context<Self>, act: fn(&mut Self, &Rc<Message>, &mut Window, &mut Context<Self>)| {
            let message = message.clone();
            let (ground, ink) = if danger { (c.destructive.opacity(0.1), c.destructive) } else { (over(c.muted.opacity(0.5), c.background), c.foreground) };
            div()
                .id(id)
                .size(px(32.))
                .flex()
                .items_center()
                .justify_center()
                .rounded(px(8.))
                .cursor_pointer()
                .hover(|this| this.bg(ground).text_color(ink))
                .tooltip(tip(label))
                .child(icon(name, 16.))
                .on_click(cx.listener(move |this, _, window, cx| {
                    this.on_tools = None;
                    act(this, &message, window, cx);
                    cx.notify();
                }))
        };
        let id = message.id.clone();
        div()
            .id("tools")
            .absolute()
            .top(px(-16.))
            .right(px(8.))
            .flex()
            .items_center()
            .gap(px(2.))
            .rounded(px(10.))
            .border_1()
            .border_color(c.border)
            .bg(c.background)
            .p(px(2.))
            .shadow_sm()
            .occlude()
            .on_hover(cx.listener(move |this, over: &bool, _, cx| {
                if *over {
                    this.on_tools = Some(id.clone());
                } else if this.on_tools.as_ref() == Some(&id) {
                    this.on_tools = None;
                }
                cx.notify();
            }))
            .when(can_write, |this| {
                this.child(tool("react", "smile-plus", "Add reaction", false, cx, |this, message, window, cx| this.choose_emoji(&message.id, window, cx)))
                    .child(tool("reply", "corner-up-left", "Reply", false, cx, |this, message, window, cx| this.reply_to(message, window, cx)))
            })
            .when(mine && message.content.as_ref().is_some_and(|content| !content.text.is_empty()), |this| {
                this.child(tool("edit", "pencil", "Edit", false, cx, |this, message, window, cx| this.start_edit(message, window, cx)))
            })
            .when(mine, |this| {
                this.child(tool("info", "info", "Message info", false, cx, |this, message, window, cx| {
                    if let Some(context) = &this.context {
                        info::message(&this.chat, message, context, window, cx);
                    }
                }))
                .child(tool("delete", "trash", "Delete", true, cx, |this, message, window, cx| this.ask_delete(&message.id, window, cx)))
            })
            .when(!mine, |this| this.child(tool("report", "flag", "Report message", true, cx, |this, message, window, cx| this.report(message, window, cx))))
    }

    fn edit_box(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        let c = colors(cx);
        let edit = self.edit.as_ref()?;
        let too_long = self.edit_too_long(cx);
        let empty = edit.field.read(cx).text(cx).trim().is_empty();
        let problem = |text: SharedString| div().text_size(px(12.)).line_height(px(16.)).text_color(c.destructive).child(text);
        Some(
            div()
                .flex()
                .flex_col()
                .gap(px(6.))
                .child(div().rounded(px(10.)).border_1().border_color(c.ring).bg(c.background).child(edit.field.clone()))
                .when(!edit.error.is_empty(), |this| this.child(problem(edit.error.clone())))
                .when(too_long, |this| this.child(problem("This message is too long.".into())))
                .child(
                    div()
                        .flex()
                        .gap(px(8.))
                        .child(
                            disabled(button("save", "Save", Look::Primary, Dim::Sm, cx), edit.busy || empty || too_long)
                                .on_click(cx.listener(|this, _, window, cx| this.save_edit(window, cx))),
                        )
                        .child(disabled(button("cancel", "Cancel", Look::Ghost, Dim::Sm, cx), edit.busy).on_click(cx.listener(|this, _, window, cx| this.cancel_edit(window, cx)))),
                )
                .into_any_element(),
        )
    }

    fn reply_line(&self, id: &Id, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let line = div()
            .id("reply")
            .mb(px(2.))
            .flex()
            .min_w_0()
            .items_center()
            .gap(px(6.))
            .text_size(px(12.))
            .line_height(px(16.))
            .text_color(c.muted_foreground)
            .child(icon("corner-up-left", 14.));
        let Some(replied) = self.message(id).cloned() else {
            return line.child(div().italic().child("Original message unavailable")).into_any_element();
        };
        let author = self.context.as_ref().and_then(|context| context.person(&replied.sender_id)).cloned().unwrap_or_default();
        let text = replied.content.as_ref().map_or_else(|| "Message unavailable".into(), |content| snippet(&content.text));
        let target = id.clone();
        line.cursor_pointer()
            .hover(|this| this.text_color(c.foreground))
            .child(div().flex_shrink_0().font_weight(FontWeight::MEDIUM).text_color(c.foreground.opacity(0.8)).child(name(&author)))
            .child(div().min_w_0().truncate().child(text))
            .on_click(cx.listener(move |this, _, _, cx| this.jump(&target, cx)))
            .into_any_element()
    }

    fn content(&mut self, row: &Row, content: &Payload, can_write: bool, window: &mut Window, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let id = row.item.id().clone();
        let mut out = div().min_w_0().flex().flex_col().gap(px(6.));
        if !content.text.is_empty() {
            let prepared = self.prepare(&id, &content.text, cx);
            out = out.child(message_body(SharedString::from(format!("body-{id}")), &prepared.body, window, cx));
        }
        if let Some(gif) = &content.gif {
            let (width, height) = (gif.width.unwrap_or(220.) as f32, gif.height.unwrap_or(165.) as f32);
            let frame = shape(width, height, GIF_HEIGHT).rounded(px(14.)).overflow_hidden();
            out = out.child(match picture(&gif_url(&gif.url), cx) {
                Some(image) => frame.child(img(image).id("gif").absolute().inset_0().size_full().rounded(px(14.)).object_fit(ObjectFit::Contain)),
                None => frame.bg(c.muted),
            });
        }
        let votes = match &row.item {
            Item::Message(message) => message.votes.as_slice(),
            Item::Outgoing(_) => &[],
        };
        let sent = matches!(row.item, Item::Message(_));
        if let Some(poll) = &content.poll {
            out = out.child(self.poll(&id, poll, votes, can_write && sent, cx));
        }
        if let Some(voice) = &content.voice {
            out = out.child(if sent {
                let (chat, conversation) = (self.chat.clone(), self.id.clone());
                let player = self.voices.entry(id.clone()).or_insert_with(|| cx.new(|cx| VoiceMessage::new(chat, conversation, voice.clone(), cx)));
                player.clone().into_any_element()
            } else {
                div().text_size(px(14.)).child("Voice message").into_any_element()
            });
        }
        if let Some(file) = &content.file {
            out = out.child(if sent { file_message(&self.chat, &self.id, file, cx) } else { div().text_size(px(14.)).child(file.name.clone()).into_any_element() });
        }
        match &row.item {
            Item::Message(message) if message.edited => out.child(div().text_size(px(10.4)).line_height(px(15.)).text_color(c.muted_foreground).child("(edited)")),
            Item::Message(_) => out,
            Item::Outgoing(outgoing) => match &outgoing.delivery {
                Delivery::Sending => out.opacity(0.65),
                Delivery::Sent => out,
                Delivery::Failed(error) => {
                    let (retry, dismiss) = (id.clone(), id);
                    out.child(
                        div()
                            .flex()
                            .flex_wrap()
                            .items_center()
                            .gap_x(px(8.))
                            .text_size(px(12.))
                            .child(div().text_color(c.destructive).child(error.clone()))
                            .child(button("retry", "Retry", Look::Ghost, Dim::Sm, cx).on_click(cx.listener(move |this, _, _, cx| this.retry(&retry, cx))))
                            .child(button("dismiss", "Dismiss", Look::Ghost, Dim::Sm, cx).on_click(cx.listener(move |this, _, _, cx| this.dismiss(&dismiss, cx)))),
                    )
                }
            },
        }
    }

    pub(super) fn row(&mut self, index: usize, window: &mut Window, cx: &mut Context<Self>) -> AnyElement {
        let Some(row) = self.rows.get(index).cloned() else { return div().into_any_element() };
        let c = colors(cx);
        let id = row.item.id().clone();
        let frame = div()
            .id(SharedString::from(format!("message-frame-{id}")))
            .pb(px(1.))
            .children(row.day.clone().map(|day| separator(day, c.muted_foreground, c.border)))
            .when(self.first_unread.as_ref() == Some(&id), |this| {
                this.child(separator("New messages", c.primary, c.primary.opacity(0.4)).font_weight(FontWeight::MEDIUM))
            });
        if let Item::Message(message) = &row.item && let Some(event) = &message.system {
            return frame.child(self.system(event, &id, cx)).into_any_element();
        }
        let (me, can_write) = (self.me(cx).id.clone(), self.accepted());
        let mine = row.sender == me;
        let time = row.item.created_at();
        let content = row.item.content().cloned();
        let editing = self.edit.as_ref().is_some_and(|edit| edit.id == id);
        let sender = self.context.as_ref().and_then(|context| context.person(&row.sender)).cloned().unwrap_or_default();
        let mentions_me = !mine && content.as_ref().is_some_and(|content| !content.text.is_empty() && self.prepare(&id, &content.text, cx).mentions_me);
        let shows_tools = !editing && content.is_some() && (self.hovered.as_ref() == Some(&id) || self.on_tools.as_ref() == Some(&id));
        let yellow: Hsla = rgb(YELLOW_400).into();

        let left = if row.header {
            let handle = sender.handle.clone();
            div()
                .id("sender")
                .cursor_pointer()
                .child(person_avatar(&sender, AVATAR, self.chat.read(cx)))
                .on_click(move |_, _, cx| open_profile(&handle, cx))
                .into_any_element()
        } else {
            div()
                .id("stamp")
                .pt(px(4.))
                .text_center()
                .whitespace_nowrap()
                .text_size(px(9.6))
                .line_height(px(16.))
                .text_color(c.muted_foreground)
                .invisible()
                .group_hover("message", |this| this.visible())
                .tooltip(tip(full_time(&time)))
                .child(clock(&time))
                .into_any_element()
        };
        let header = row.header.then(|| {
            let handle = sender.handle.clone();
            div()
                .flex()
                .flex_wrap()
                .items_baseline()
                .gap_x(px(8.))
                .child(
                    div()
                        .id("name")
                        .cursor_pointer()
                        .text_size(px(14.))
                        .line_height(px(20.))
                        .font_weight(FontWeight::SEMIBOLD)
                        .child(name(&sender))
                        .on_click(move |_, _, cx| open_profile(&handle, cx)),
                )
                .child(div().id("time").text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).tooltip(tip(full_time(&time))).child(clock(&time)))
        });
        let reply = content.as_ref().and_then(|content| content.reply.clone()).map(|reply| self.reply_line(&reply, cx));
        let body = match &content {
            _ if editing => self.edit_box(cx).unwrap_or_else(|| div().into_any_element()),
            Some(content) => self.content(&row, content, can_write, window, cx).into_any_element(),
            None => div().text_size(px(14.)).line_height(px(20.)).italic().text_color(c.muted_foreground).child("This message couldn’t be opened.").into_any_element(),
        };
        let message = match &row.item {
            Item::Message(message) => Some(message.clone()),
            Item::Outgoing(_) => None,
        };
        let reactions = message.as_ref().filter(|_| content.is_some()).and_then(|message| self.reactions(message, can_write, cx));
        let tools = message.as_ref().filter(|_| shows_tools).map(|message| self.tools(message, mine, can_write, cx));
        let seen = self.seen_by(&row.seen, cx);
        let hover_id = id.clone();
        let flashing = self.flash.as_ref() == Some(&id);
        let frame = frame
            .child(
                div()
                    .id(SharedString::from(format!("message-{id}")))
                    .group("message")
                    .relative()
                    .flex()
                    .gap(px(GAP))
                    .px(px(8.))
                    .map(|this| if row.header { this.mt(px(8.)).py(px(6.)) } else { this.py(px(2.)) })
                    .map(|this| {
                        if mentions_me {
                            this.bg(yellow.opacity(0.15))
                                .hover(|this| this.bg(yellow.opacity(0.2)))
                                .child(div().absolute().left_0().top_0().bottom_0().w(px(2.)).bg(yellow))
                        } else {
                            this.rounded(px(8.)).hover(|this| this.bg(c.muted.opacity(0.55)))
                        }
                    })
                    .when(seen.is_some(), |this| this.pr(px(96.)))
                    .on_hover(cx.listener(move |this, over: &bool, _, cx| {
                        if *over {
                            this.hovered = Some(hover_id.clone());
                        } else if this.hovered.as_ref() == Some(&hover_id) {
                            this.hovered = None;
                        }
                        cx.notify();
                    }))
                    .when(flashing, |this| {
                        this.child(div().absolute().inset_0().rounded(px(8.)).bg(c.muted).with_animation("flash", Animation::new(FLASH), |this, delta| {
                            let time = delta * FLASH.as_millis() as f32;
                            this.opacity(if time < 100. { time / 100. } else { ((2100. - time) / 700.).clamp(0., 1.) })
                        }))
                    })
                    .child(div().relative().w(px(AVATAR)).flex_shrink_0().child(left))
                    .child(div().relative().flex_1().min_w_0().children(header).children(reply).child(body).children(reactions))
                    .children(seen)
                    .children(tools.map(|tools| tools.with_animation(
                        "message-tools-fade",
                        Animation::new(Duration::from_millis(100)).with_easing(|t| css_easing(t, 0.4, 0., 0.2, 1.)),
                        |tools, opacity| tools.opacity(opacity),
                    ))),
            );
        let duration = Duration::from_millis(180);
        match &self.fading_older {
            Some((messages, started)) if messages.contains(&id) && started.elapsed() < duration => {
                let started = *started;
                frame.with_animation("older-message-fade", Animation::new(duration), move |frame, _| {
                    let t = (started.elapsed().as_secs_f32() / duration.as_secs_f32()).min(1.);
                    frame.opacity(css_easing(t, 0.4, 0., 0.2, 1.))
                }).into_any_element()
            }
            _ => frame.into_any_element(),
        }
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn names_who_reacted() {
        let people = |names: &[&str]| names.iter().map(|name| (*name).to_owned()).collect::<Vec<_>>();
        assert_eq!(reacted(&people(&[]), true, "Love"), "You reacted with Love");
        assert_eq!(reacted(&people(&["Ana"]), true, "Love"), "You and Ana reacted with Love");
        assert_eq!(reacted(&people(&["Ana", "Ben", "Cy", "Di"]), false, "Love"), "Ana, Ben, Cy and 1 other reacted with Love");
        assert_eq!(reacted(&people(&["Ana", "Ben", "Cy", "Di"]), true, "Love"), "You, Ana, Ben and 2 others reacted with Love");
    }

    #[test]
    fn describes_calls() {
        let mut event = SystemEvent {
            kind: SystemKind::Call,
            actor_id: "ana".into(),
            target_ids: vec![],
            name: None,
            call_id: None,
            call: Some(CallStatus { started_at: "2026-01-01T10:00:00Z".into(), ended_at: Some("2026-01-01T11:30:00Z".into()), joined_ids: vec!["ana".into()] }),
        };
        let person = |_: &str| Some("Ana".to_owned());
        assert_eq!(system_text(&event, &person, "me", false), "You missed a call from Ana that lasted 1 hour");
        event.call.as_mut().unwrap().joined_ids.push("me".into());
        assert_eq!(system_text(&event, &person, "me", false), "Ana started a call that lasted 1 hour");
        event.call.as_mut().unwrap().ended_at = None;
        assert_eq!(system_text(&event, &person, "ana", false), "You started a call");
    }
}
