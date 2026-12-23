//! The conversation list beside the open chat.

use std::time::Duration;

use gpui_kit::component::menu::{ContextMenuExt as _, PopupMenuItem};
use gpui_kit::component::scroll::ScrollableElement as _;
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
    Devices,
}

pub struct ListView {
    chat: Entity<Chat>,
    filter: Filter,
    /// Where each pill's spring started from.
    previous: Filter,
    reading_all: bool,
    error: SharedString,
    /// The call dock, shown under the list.
    pub dock: Option<AnyView>,
}

impl EventEmitter<ListEvent> for ListView {}

pub fn incoming(conversation: &Conversation, me: &str) -> bool {
    conversation.invite_status == InviteStatus::Pending && conversation.invited_by.as_deref() != Some(me)
}

pub fn blocked_by_me(conversation: &Conversation, me: &str) -> bool {
    conversation.invite_status == InviteStatus::Declined && conversation.invited_by.as_deref() != Some(me)
}

/// Requests wait under Requests, so Unread only counts chats we're in.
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

fn unread_chat(conversation: &Conversation, me: &str) -> bool {
    conversation.unread > 0 && !blocked_by_me(conversation, me) && !incoming(conversation, me)
}

/// "14:05" today, "Mon" this week, "Mar 4" before that.
fn short_time(iso: &str) -> String {
    let (date, now) = (parse_time(iso), chrono::Local::now());
    if date.date_naive() == now.date_naive() {
        super::clock(&date)
    } else if (now - date).num_hours() < 6 * 24 {
        date.format("%a").to_string()
    } else {
        date.format("%b %-d").to_string()
    }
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
            side(beat.floor()) + (side(beat.floor() + 1.) - side(beat.floor())) * beat.fract()
        };
        phone.rotate(radians(f32::to_radians(angle)))
    })
}

/// Two badges taking turns in one spot.
pub fn badge_cycle(id: impl Into<ElementId>, first: impl IntoElement + 'static, second: impl IntoElement + 'static) -> impl IntoElement {
    let fade = |t: f32| match t {
        ..0.4 => 1.,
        ..0.5 => 1. - (t - 0.4) * 10.,
        ..0.9 => 0.,
        _ => (t - 0.9) * 10.,
    };
    let clock = Animation::new(Duration::from_millis(3600)).repeat_synced();
    div()
        .id(id)
        .relative()
        .child(div().child(first).with_animation("first", clock.clone(), move |this, t| this.opacity(fade(t))))
        .child(div().absolute().top_0().right_0().child(second).with_animation("second", clock, move |this, t| this.opacity(fade((t + 0.5).fract()))))
}

impl ListView {
    pub fn new(chat: Entity<Chat>, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        Self { chat, filter: Filter::All, previous: Filter::All, reading_all: false, error: SharedString::default(), dock: None }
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

    /// The filter pills, which swell and push each other aside.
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
            24. + measure(label.into(), 12., FontWeight::MEDIUM) + badge
        });
        let widest = widths.iter().copied().fold(0., f32::max);
        let edge = 8. + (widest * SWELL * 1.3 / 2. + BARGE).ceil() + 2.;
        div().relative().h(px(HEIGHT + 2.)).children(pills.into_iter().enumerate().map(move |(index, (key, label, count))| {
            let on = index == to;
            let width = widths[index];
            let middle = edge - 16. + widths[..index].iter().map(|width| width + GAP).sum::<f32>() + width / 2.;
            let badge = move |scale: f32| {
                (count > 0).then(|| {
                    div()
                        .ml(px(6. * scale))
                        .mr(px(-4. * scale))
                        .h(px(16. * scale))
                        .min_w(px(16. * scale))
                        .px(px(4. * scale))
                        .flex()
                        .flex_shrink_0()
                        .items_center()
                        .justify_center()
                        .rounded_full()
                        .text_size(px(10.4 * scale))
                        .line_height(px(10.4 * scale))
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
                .child(label)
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
                        .top(px((HEIGHT + 2. - high) / 2.))
                        .w(px(wide))
                        .h(px(high))
                        .text_size(px(12. * chip.down))
                        .line_height(px(12. * chip.down))
                        .children(badge(chip.down))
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
        let behind = if current { c.muted } else { c.background };
        let picture = match peer {
            Some(peer) => person_avatar(peer, 40., chat).status(chat.status_of(&peer.id), behind).into_any_element(),
            None => group_avatar(&conversation.members, &me, 40.).into_any_element(),
        };
        let title = match peer {
            Some(peer) => name(peer).into_any_element(),
            None => div().child(chat.title_of(conversation)).into_any_element(),
        };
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
        let time = conversation.last_message_at.as_deref().map(short_time);
        let key = SharedString::from(id.clone());
        let hovered = SharedString::from(format!("row-{id}"));
        let (open, close, menu_chat, menu_id, muted) = (id.clone(), id.clone(), self.chat.clone(), id, conversation.muted);
        div()
            .id(key)
            .group(hovered.clone())
            .relative()
            .flex()
            .items_center()
            .gap(px(12.))
            .rounded(px(10.))
            .pl(px(10.))
            .pr(px(12.))
            .py(px(8.))
            .cursor_pointer()
            .when(current, |this| this.bg(c.muted))
            .hover(|this| this.bg(c.muted))
            .on_click(cx.listener(move |_, _, _, cx| cx.emit(ListEvent::Open(open.clone()))))
            .child(picture)
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(
                        div()
                            .flex()
                            .items_center()
                            .gap(px(6.))
                            .text_size(px(14.))
                            .line_height(px(20.))
                            .font_weight(if unread { FontWeight::SEMIBOLD } else { FontWeight::MEDIUM })
                            .child(div().min_w_0().truncate().child(title))
                            .when(conversation.muted, |this| this.child(icon("bell-off", 12.).text_color(c.muted_foreground))),
                    )
                    .child(
                        div()
                            .flex()
                            .items_center()
                            .gap(px(4.))
                            .text_size(px(12.))
                            .line_height(px(16.))
                            .text_color(if unread || typing { c.foreground } else { c.muted_foreground })
                            .when(typing, |this| this.italic())
                            .when(blocked, |this| this.child(icon("ban", 12.)))
                            .child(div().min_w_0().truncate().child(preview)),
                    ),
            )
            .child(
                div()
                    .flex()
                    .flex_col()
                    .flex_shrink_0()
                    .items_end()
                    .gap(px(4.))
                    .when_some(time, |this, time| {
                        this.child(
                            div()
                                .text_size(px(10.4))
                                .line_height(px(15.6))
                                .text_color(c.muted_foreground)
                                .group_hover(hovered.clone(), |this| this.invisible())
                                .child(time),
                        )
                    })
                    .children(badge),
            )
            .child(
                div().absolute().top(px(6.)).right(px(6.)).invisible().group_hover(hovered, |this| this.visible()).child(
                    icon_button("close", "x", if group { "Leave group" } else { "Close conversation" }, 24., Look::Ghost, cx).on_click(cx.listener(
                        move |_, _, _, cx| {
                            cx.stop_propagation();
                            cx.emit(ListEvent::Close(close.clone()));
                        },
                    )),
                ),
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
            })
    }
}

pub fn list_skeleton(cx: &App) -> impl IntoElement + use<> {
    let rows: Vec<_> = [96., 128., 80., 112., 104.]
        .into_iter()
        .map(|width| {
            div()
                .flex()
                .items_center()
                .gap(px(12.))
                .pl(px(10.))
                .pr(px(12.))
                .py(px(8.))
                .child(skeleton(cx).size(px(40.)).rounded(px(40. * CORNER)))
                .child(
                    div()
                        .flex_1()
                        .min_w_0()
                        .flex()
                        .flex_col()
                        .gap(px(6.))
                        .child(skeleton(cx).h(px(14.)).w(px(width)))
                        .child(skeleton(cx).h(px(12.)).w(px(64.))),
                )
                .child(skeleton(cx).h(px(10.)).w(px(28.)).self_start())
        })
        .collect();
    div().flex().flex_col().gap(px(2.)).children(rows)
}

impl Render for ListView {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let me = chat.me.id.clone();
        let conversations = chat.conversations.clone();
        let list_error: SharedString = chat.list_error.clone().into();
        let pending = match &chat.enrollment {
            Some(crate::dm::Enrollment::Ready { requests, .. }) => requests.len(),
            _ => 0,
        };
        let list = conversations.as_deref().unwrap_or_default();
        let requests = list.iter().filter(|conversation| incoming(conversation, &me)).count();
        let unread = list.iter().filter(|conversation| unread_chat(conversation, &me)).count();
        let waiting: u32 = list.iter().filter(|conversation| incoming(conversation, &me)).map(|conversation| conversation.unread).sum();
        // The badge can count messages of chats that aren't listed, so offer to clear those too.
        let can_read_all = unread > 0 || chat.unread.unread > waiting;
        let filter = self.filter;
        let shown: Vec<_> = list
            .iter()
            .filter(|conversation| match filter {
                Filter::Requests => incoming(conversation, &me) || blocked_by_me(conversation, &me),
                Filter::Unread => unread_chat(conversation, &me),
                Filter::All => !incoming(conversation, &me) && !blocked_by_me(conversation, &me),
            })
            .cloned()
            .collect();
        let header = div()
            .flex_shrink_0()
            .flex()
            .flex_col()
            .gap(px(12.))
            .border_b_1()
            .border_color(c.border)
            .px(px(16.))
            .pt(px(16.))
            .pb(px(12.))
            .child(
                div()
                    .flex()
                    .items_center()
                    .justify_between()
                    .gap(px(8.))
                    .child(div().text_size(px(16.)).font_weight(FontWeight::SEMIBOLD).child("Messages"))
                    .child(
                        div()
                            .mr(px(-6.))
                            .flex()
                            .items_center()
                            .gap(px(2.))
                            .child(
                                div()
                                    .relative()
                                    .child(
                                        icon_button("devices", "shield-check", "Chat devices", 36., Look::Ghost, cx)
                                            .text_color(c.muted_foreground)
                                            .on_click(cx.listener(|_, _, _, cx| cx.emit(ListEvent::Devices))),
                                    )
                                    .when(pending > 0, |this| {
                                        this.child(div().absolute().top(px(2.)).right(px(2.)).child(small_count(pending.to_string(), cx)))
                                    }),
                            )
                            .when(can_read_all, |this| {
                                this.child(
                                    disabled(icon_button("read-all", "check-check", "Mark all as read", 36., Look::Ghost, cx), self.reading_all)
                                        .text_color(c.muted_foreground)
                                        .on_click(cx.listener(|this, _, _, cx| this.read_all(cx))),
                                )
                            })
                            .child(icon_button("new", "plus", "New message", 36., Look::Ghost, cx).on_click(cx.listener(|_, _, _, cx| cx.emit(ListEvent::New)))),
                    ),
            )
            .child(self.pills(requests, unread, window, cx));
        let body = if conversations.is_none() && list_error.is_empty() {
            list_skeleton(cx).into_any_element()
        } else if shown.is_empty() && list_error.is_empty() {
            let text = match filter {
                Filter::Requests => "No message requests.",
                Filter::Unread => "You’re all caught up.",
                Filter::All => "No conversations yet.",
            };
            div()
                .flex()
                .flex_col()
                .items_center()
                .gap(px(8.))
                .px(px(16.))
                .py(px(40.))
                .text_size(px(14.))
                .text_color(c.muted_foreground)
                .child(icon("mail", 24.))
                .child(text)
                .into_any_element()
        } else {
            let rows: Vec<_> = shown.iter().map(|conversation| self.row(conversation, cx).into_any_element()).collect();
            div().flex().flex_col().gap(px(2.)).children(rows).into_any_element()
        };
        let problem = |text: &SharedString| {
            let text = text.clone();
            (!text.is_empty()).then(|| div().px(px(8.)).py(px(8.)).text_size(px(14.)).text_color(c.destructive).child(text))
        };
        div()
            .size_full()
            .flex()
            .flex_col()
            .child(header)
            .child(
                div().flex_1().min_h_0().child(
                    div()
                        .size_full()
                        .overflow_y_scrollbar()
                        .child(div().p(px(8.)).children(problem(&list_error)).children(problem(&self.error)).child(body)),
                ),
            )
            .children(self.dock.clone().map(|dock| div().flex_shrink_0().px(px(12.)).child(dock)))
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
