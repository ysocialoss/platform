//! The conversation list beside the open chat.

use std::time::Duration;

use gpui_kit::component::input::{Input, InputEvent, InputState};
use gpui_kit::component::menu::{ContextMenuExt as _, PopupMenuItem};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::Chat;
use super::kit::*;
use super::theme::{GREEN_500, GREEN_600, colors};
use crate::dm::{REQUEST_LIMIT, error_text, parse_time};
use crate::types::*;

#[derive(Clone, Copy, PartialEq, Eq)]
enum Filter {
    All,
    Requests,
    Unread,
}

pub enum ListEvent {
    Open(Id),
    Close(Id),
    New,
}

pub struct ListView {
    chat: Entity<Chat>,
    filter: Filter,
    previous: Filter,
    search: Entity<InputState>,
    scroll: ScrollHandle,
    reading_all: bool,
    error: SharedString,
}

impl EventEmitter<ListEvent> for ListView {}

pub fn incoming(conversation: &Conversation, me: &str) -> bool {
    conversation.invite_status == InviteStatus::Pending && conversation.invited_by.as_deref() != Some(me)
}

pub fn blocked_by_me(conversation: &Conversation, me: &str) -> bool {
    conversation.invite_status == InviteStatus::Declined && conversation.invited_by.as_deref() != Some(me)
}

/// How much the chosen filter grows, how far it pushes the others, and how much those shrink.
const SWELL: f32 = 0.2;
const BARGE: f32 = 6.;
const SHRINK: f32 = 0.05;
/// By now the filters have stopped wobbling.
const SETTLED: Duration = Duration::from_millis(900);

/// Where a filter is and how it's stretched.
#[derive(Clone, Copy, Debug, PartialEq)]
struct Chip {
    x: f32,
    across: f32,
    down: f32,
}

impl Chip {
    fn at(index: usize, chosen: usize, width: f32) -> Self {
        let scale = if index == chosen { 1. + SWELL } else { 1. - SHRINK };
        let side = (index as f32 - chosen as f32).clamp(-1., 1.);
        Self { x: side * (width * SWELL / 2. + BARGE), across: scale, down: scale }
    }

    /// On the way to `end`, this many seconds in. Filters further from the chosen one follow later.
    fn toward(self, end: Self, seconds: f32, far: f32) -> Self {
        let stiffness = 580. * (1. - 0.12 * far.min(3.));
        let seconds = seconds - far * 0.022;
        let part = |from: f32, to: f32, moved: f32| from + (to - from) * moved;
        Self {
            x: part(self.x, end.x, spring(seconds, stiffness, 0.9, 0.25)),
            across: part(self.across, end.across, spring(seconds, stiffness * 1.24, 0.8, 0.55)),
            down: part(self.down, end.down, spring(seconds - 0.05, stiffness * 0.86, 0.95, 0.25)),
        }
    }
}

/// How far a spring has moved from 0 to 1.
fn spring(seconds: f32, stiffness: f32, mass: f32, bounce: f32) -> f32 {
    if seconds <= 0. {
        return 0.;
    }
    let (damping, speed) = (1. - bounce, (stiffness / mass).sqrt());
    let wobble = speed * (1. - damping * damping).sqrt();
    let fade = (-damping * speed * seconds).exp();
    1. - fade * ((wobble * seconds).cos() + damping * speed / wobble * (wobble * seconds).sin())
}

/// Requests wait under Requests, so Unread only counts chats we're in.
fn unread_chat(conversation: &Conversation, me: &str) -> bool {
    conversation.unread > 0 && !blocked_by_me(conversation, me) && !incoming(conversation, me)
}

/// A phone that shakes while someone is calling.
pub fn ringing_phone(size: f32) -> impl IntoElement {
    icon("phone", size).with_animation("ringing", Animation::new(Duration::from_millis(1400)).repeat(), |phone, delta| {
        let beat = delta / 0.05;
        let angle = if beat >= 11. {
            0.
        } else {
            let side = |step: f32| match step as usize {
                0 | 11 => 0.,
                step if step % 2 == 1 => -16.,
                _ => 16.,
            };
            side(beat.floor()) + (side(beat.floor() + 1.) - side(beat.floor())) * css_easing(beat.fract(), 0.42, 0., 0.58, 1.)
        };
        phone.rotate(radians(f32::to_radians(angle)))
    })
}

/// Two badges taking turns in one spot.
pub fn badge_cycle(id: impl Into<ElementId>, first: impl IntoElement + 'static, second: impl IntoElement + 'static) -> impl IntoElement {
    let fade = |t: f32| match t {
        ..0.4 => 1.,
        ..0.5 => 1. - css_easing((t - 0.4) * 10., 0.42, 0., 0.58, 1.),
        ..0.9 => 0.,
        _ => css_easing((t - 0.9) * 10., 0.42, 0., 0.58, 1.),
    };
    let clock = Animation::new(Duration::from_millis(3600)).repeat_synced();
    div()
        .id(id)
        .relative()
        .child(div().child(first).with_animation("first", clock.clone(), move |this, t| this.opacity(fade(t))))
        .child(div().absolute().top_0().right_0().child(second).with_animation("second", clock, move |this, t| this.opacity(fade((t + 0.5).fract()))))
}

impl ListView {
    pub fn new(chat: Entity<Chat>, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let search = cx.new(|cx| InputState::new(window, cx).placeholder("Find a chat"));
        cx.subscribe(&search, |_, _, event, cx| {
            if matches!(event, InputEvent::Change) {
                cx.notify();
            }
        }).detach();
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        Self { chat, filter: Filter::All, previous: Filter::All, search, scroll: ScrollHandle::new(), reading_all: false, error: SharedString::default() }
    }

    fn read_all(&mut self, cx: &mut Context<Self>) {
        let chat = self.chat.read(cx);
        let Some(device) = chat.device.clone() else { return };
        let (dm, device) = (chat.dm.clone(), (*device).clone());
        self.reading_all = true;
        self.error = SharedString::default();
        cx.notify();
        super::go(cx, async move { dm.read_all(&device).await }, |this, result, cx| {
            this.reading_all = false;
            if let Err(error) = result {
                this.error = error_text(&error).into();
            }
            this.chat.update(cx, |chat, cx| chat.refresh(cx));
            cx.notify();
        });
    }

    /// The filters, which swell and push each other aside like the website's.
    fn pills(&self, requests: usize, unread: usize, window: &Window, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        const GAP: f32 = 6.;
        const HEIGHT: f32 = 28.;
        let c = colors(cx);
        let pills = [(Filter::All, "All", 0), (Filter::Requests, "Requests", requests), (Filter::Unread, "Unread", unread)];
        let place = |filter: Filter| pills.iter().position(|(key, ..)| *key == filter).unwrap_or_default();
        let (from, to) = (place(self.previous), place(self.filter));
        let measure = |text: SharedString, size: f32, weight: FontWeight| {
            let mut font = window.text_style().font();
            font.weight = weight;
            let run = TextRun { len: text.len(), font, color: c.foreground, background_color: None, underline: None, strikethrough: None };
            f32::from(window.text_system().shape_line(text, px(size), &[run], None).width())
        };
        let widths = pills.map(|(_, label, count)| {
            let badge = if count > 0 { 2. + (measure(count_label(count as u32).into(), 10.4, FontWeight::SEMIBOLD) + 8.).max(16.) } else { 0. };
            (24. + measure(label.into(), 12., FontWeight::MEDIUM) + badge).round()
        });
        let widest = widths.iter().copied().fold(0., f32::max);
        let edge = (widest * SWELL * 1.3 / 2. + BARGE).ceil() + 2.;
        let height = HEIGHT + 2. * ((HEIGHT * SWELL / 2.).ceil() + 2.);
        div().relative().h(px(height)).children(pills.into_iter().enumerate().map(move |(index, (key, label, count))| {
            let on = index == to;
            let width = widths[index];
            let middle = edge + widths[..index].iter().map(|width| width + GAP).sum::<f32>() + width / 2.;
            let badge = move |chip: Chip| {
                (count > 0).then(|| {
                    div()
                        .ml(px(6. * chip.across))
                        .mr(px(-4. * chip.across))
                        .h(px(16. * chip.across))
                        .min_w(px(16. * chip.across))
                        .px(px(4. * chip.across))
                        .flex()
                        .flex_shrink_0()
                        .items_center()
                        .justify_center()
                        .rounded_full()
                        .text_size(px(10.4 * chip.across))
                        .line_height(px(10.4 * chip.across))
                        .font_weight(FontWeight::SEMIBOLD)
                        .map(|this| if on { this.bg(c.background.opacity(0.25)).text_color(c.background) } else { this.bg(c.primary).text_color(c.primary_foreground) })
                        .child(count_label(count as u32))
                })
            };
            let (start, end) = (Chip::at(index, from, widths[from]), Chip::at(index, to, widths[to]));
            div()
                .id(label)
                .absolute()
                .flex()
                .items_center()
                .justify_center()
                .whitespace_nowrap()
                .rounded_full()
                .font_weight(FontWeight::MEDIUM)
                .map(|this| if on { this.bg(c.foreground).text_color(c.background) } else { this.bg(c.muted).text_color(c.muted_foreground).cursor_pointer() })
                .when(!on, |this| this.hover(|this| this.bg(c.muted.blend(c.muted_foreground.opacity(0.11)))))
                .on_click(cx.listener(move |this, _, _, cx| {
                    if this.filter != key {
                        this.previous = std::mem::replace(&mut this.filter, key);
                        cx.notify();
                    }
                }))
                .with_animation(ElementId::NamedInteger("pill".into(), (from * 3 + to) as u64), Animation::new(SETTLED), move |this, t| {
                    let chip = if t >= 1. || from == to { end } else { start.toward(end, t * SETTLED.as_secs_f32(), index.abs_diff(to) as f32) };
                    let (wide, high) = (width * chip.across, HEIGHT * chip.down);
                    this.left(px(middle + chip.x - wide / 2.))
                        .top(px((height - high) / 2.))
                        .w(px(wide))
                        .h(px(high))
                        // GPUI glyphs scale uniformly. Follow the horizontal spring so
                        // the label starts moving with the chip, before the vertical stagger.
                        .child(
                            div()
                                .text_size(px(12. * chip.across))
                                .line_height(px(12. * chip.across))
                                .child(label),
                        )
                        .children(badge(chip))
                })
        }))
    }

    fn row(&self, conversation: &Conversation, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let me = chat.me.id.clone();
        let id = conversation.id.clone();
        let current = chat.open.as_deref() == Some(id.as_str());
        let peer = conversation.peer.as_ref().filter(|_| conversation.kind == Kind::Direct);
        let group = peer.is_none();
        let typing = chat.typing.contains_key(&id);
        let blocked = blocked_by_me(conversation, &me);
        let asked = conversation.invite_status == InviteStatus::Pending && conversation.invited_by.as_ref() == Some(&me);
        let preview: String = if typing {
            "typing…".into()
        } else if blocked {
            "Blocked".into()
        } else if incoming(conversation, &me) {
            if group { "Group invite" } else { "Message request" }.into()
        } else if asked {
            format!("Request · {}/{REQUEST_LIMIT} sent", conversation.request_sent)
        } else if conversation.invite_status == InviteStatus::Declined {
            "Request declined".into()
        } else {
            peer.map_or_else(|| format!("{} people", conversation.members.len()), |peer| format!("@{}", peer.handle))
        };
        let unread = conversation.unread > 0;
        let surface = if c.dark { c.card } else { c.secondary };
        let row_background = if current { c.muted } else { surface };
        let picture = match peer {
            Some(peer) => person_avatar(peer, 40., chat)
                .squircle()
                .status(chat.status_of(&peer.id), row_background)
                .into_any_element(),
            None => group_avatar(&conversation.members, &me, 40.).into_any_element(),
        };
        let title = chat.title_of(conversation);
        let label = format!("{title} · {preview}");
        let display_name = peer.map_or_else(|| title.into_any_element(), |peer| name(peer).into_any_element());
        let time = conversation.last_message_at.as_deref().map(|iso| {
            let time = parse_time(iso);
            if time.date_naive() == chrono::Local::now().date_naive() {
                super::clock(&time)
            } else {
                time.format("%b %-d").to_string()
            }
        });
        let joined = chat.joined() == Some(id.as_str());
        let call = chat.call_in(&id).map(|call| {
            let round = div().size(px(20.)).rounded_full().flex().items_center().justify_center();
            if call.my_ring.is_some() && !joined {
                round.bg(c.muted).text_color(rgb(GREEN_500)).child(ringing_phone(12.))
            } else if joined {
                round.bg(rgb(GREEN_600)).text_color(black()).child(icon("volume-2", 12.))
            } else {
                round.bg(c.muted).text_color(c.muted_foreground).child(icon("volume-2", 12.))
            }
        });
        let counter = unread.then(|| {
            div()
                .h(px(20.))
                .min_w(px(20.))
                .px(px(6.))
                .rounded_full()
                .flex()
                .items_center()
                .justify_center()
                .bg(c.primary)
                .text_color(c.primary_foreground)
                .text_size(px(11.2))
                .line_height(px(11.2))
                .font_weight(FontWeight::SEMIBOLD)
                .child(count_label(conversation.unread))
        });
        let badge = match (counter, call) {
            (Some(counter), Some(call)) => Some(badge_cycle("badges", counter, call).into_any_element()),
            (counter, call) => counter.map(IntoElement::into_any_element).or(call.map(IntoElement::into_any_element)),
        };
        let key = SharedString::from(id.clone());
        let (open, close, menu_chat, menu_id, muted) = (id.clone(), id.clone(), self.chat.clone(), id, conversation.muted);
        let view = cx.entity();
        div()
            .id(key)
            .relative()
            .flex()
            .flex_shrink_0()
            .items_center()
            .gap(px(10.))
            .h(px(58.))
            .px(px(10.))
            .rounded(px(10.))
            .cursor_pointer()
            .tooltip(tip(label))
            .when(current, |this| this.bg(row_background))
            .when(!current, |this| this.hover(|this| this.bg(c.foreground.opacity(0.06))))
            .on_click(cx.listener(move |_, _, _, cx| cx.emit(ListEvent::Open(open.clone()))))
            .child(picture)
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(div().truncate().text_size(px(13.)).line_height(px(19.)).font_weight(if unread || current {
                        FontWeight::SEMIBOLD
                    } else {
                        FontWeight::MEDIUM
                    }).child(display_name))
                    .child(div().truncate().text_size(px(11.)).line_height(px(17.))
                        .text_color(if typing { c.mention } else { c.muted_foreground })
                        .child(preview)),
            )
            .child(
                div().flex_shrink_0().flex().flex_col().items_end().gap(px(3.))
                    .children(time.map(|time| div().text_size(px(10.)).line_height(px(15.)).text_color(c.muted_foreground).child(time)))
                    .children(badge)
                    .when(muted && !unread && chat.call_in(&menu_id).is_none(), |this| this.child(icon("bell-off", 12.).text_color(c.muted_foreground))),
            )
            .context_menu(move |menu, _, _| {
                let (chat, id) = (menu_chat.clone(), menu_id.clone());
                menu.item(
                    PopupMenuItem::new(if muted { "Unmute conversation" } else { "Mute conversation" })
                        .icon(icon(if muted { "bell" } else { "bell-off" }, 16.))
                        .on_click(move |_, _, cx| {
                            chat.update(cx, |chat, cx| drop(chat.set_muted(&id, !muted, cx)));
                        }),
                )
                .item(
                    PopupMenuItem::new(if group { "Leave group" } else { "Close conversation" })
                        .icon(icon("x", 16.))
                        .on_click({
                            let view = view.clone();
                            let close = close.clone();
                            move |_, _, cx| view.update(cx, |_, cx| cx.emit(ListEvent::Close(close.clone())))
                        }),
                )
            })
    }
}

pub fn list_skeleton(cx: &App) -> impl IntoElement + use<> {
    div().flex().flex_col().gap(px(14.)).p(px(12.)).children((0..5).map(|_| {
        div().flex().items_center().gap(px(10.)).px(px(10.)).child(skeleton(cx).size(px(40.)).rounded(px(13.))).child(
            div().flex().flex_col().gap(px(7.))
                .child(skeleton(cx).w(px(96.)).h(px(10.)).rounded_full())
                .child(skeleton(cx).w(px(64.)).h(px(8.)).rounded_full()),
        )
    }))
}

impl Render for ListView {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let me = chat.me.id.clone();
        let conversations = chat.conversations.clone();
        let list_error = chat.list_error.clone();
        let list = conversations.as_deref().unwrap_or_default();
        let requests = list.iter().filter(|conversation| incoming(conversation, &me)).count();
        let unread = list.iter().filter(|conversation| unread_chat(conversation, &me)).count();
        let waiting: u32 = list.iter().filter(|conversation| incoming(conversation, &me)).map(|conversation| conversation.unread).sum();
        let can_read_all = unread > 0 || chat.unread.unread > waiting;
        let filter = self.filter;
        let query = self.search.read(cx).value().trim().to_lowercase();
        let handle_query = query.trim_start_matches('@');
        let shown = list.iter().filter(|conversation| {
            let in_filter = match filter {
                Filter::Requests => incoming(conversation, &me) || blocked_by_me(conversation, &me),
                Filter::Unread => unread_chat(conversation, &me),
                Filter::All => !incoming(conversation, &me) && !blocked_by_me(conversation, &me),
            };
            in_filter && (query.is_empty()
                || chat.title_of(conversation).to_lowercase().contains(&query)
                || (!handle_query.is_empty() && conversation.peer.as_ref().is_some_and(|peer| peer.handle.to_lowercase().contains(handle_query))))
        });
        let shown: Vec<_> = shown.collect();
        let rows: Vec<_> = shown.into_iter().map(|conversation| self.row(conversation, cx)).collect();
        let empty = rows.is_empty() && conversations.is_some() && list_error.is_empty();
        let empty_message = if !query.is_empty() { "No matching chats" } else {
            match filter {
                Filter::All => "No conversations yet",
                Filter::Requests => "No message requests",
                Filter::Unread => "You’re all caught up",
            }
        };
        let problem = |message: SharedString| {
            (!message.is_empty()).then(|| {
                div().p(px(10.)).text_size(px(12.)).line_height(px(18.)).text_color(c.destructive).child(message)
            })
        };
        let filters = self.pills(requests, unread, window, cx);
        div()
            .size_full()
            .flex()
            .flex_col()
            .child(
                div()
                    .flex_shrink_0()
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .px(px(12.))
                    .py(px(8.))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .rounded(px(9.))
                            .bg(c.foreground.opacity(0.05))
                            .child(Input::new(&self.search).appearance(false).text_size(px(13.)).cleanable(true)
                                .prefix(icon("search", 15.).text_color(c.muted_foreground))),
                    )
                    .child(icon_button("new", "plus", "New message", 34., Look::Primary, cx)
                        .on_click(cx.listener(|_, _, _, cx| cx.emit(ListEvent::New))))
                    .when(can_read_all, |this| {
                        this.child(disabled(icon_button("read-all", "check-check", "Mark all as read", 34., Look::Ghost, cx), self.reading_all)
                            .on_click(cx.listener(|this, _, _, cx| this.read_all(cx))))
                    }),
            )
            .child(
                div().flex_1().min_h_0().child(
                    super::scroll::fixed_vertical(&self.scroll,
                        div().child(filters).child(
                            div().flex().flex_col().gap(px(2.)).px(px(8.)).pb(px(10.))
                                .children(problem(list_error.clone().into()))
                                .children(problem(self.error.clone()))
                                .when(conversations.is_none() && list_error.is_empty(), |this| this.child(list_skeleton(cx)))
                                .when(empty, |this| this.child(div().p(px(12.)).text_size(px(13.)).text_color(c.muted_foreground).child(empty_message)))
                                .children(rows),
                        ),
                    ),
                ),
            )
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn filters_settle_where_the_website_puts_them() {
        // Measured there with a first filter 39px wide.
        assert_eq!(Chip::at(1, 0, 39.), Chip { x: 9.9, across: 0.95, down: 0.95 });
        let (start, end) = (Chip::at(0, 0, 39.), Chip::at(0, 2, 66.));
        assert_eq!(start.toward(end, 0., 2.), start);
        let settled = start.toward(end, SETTLED.as_secs_f32(), 2.);
        assert!((settled.x - end.x).abs() < 0.05 && (settled.across - end.across).abs() < 0.002, "{settled:?}");
    }
}
