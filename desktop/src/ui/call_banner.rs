//! The call on top of its conversation, and the button that starts one.

use gpui_kit::component::popover::Popover;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::call_kit::*;
use super::chat::Chat;
use super::kit::*;
use super::stage::Stage;
use super::theme::{GREEN_600, colors};
use super::{call_screen, overlay};
use crate::call::Status;
use crate::types::Id;

const FACE: f32 = 80.;
const STAGE_HEIGHT: f32 = 360.;
const MIN_HEIGHT: f32 = 160.;
/// The heading, one row of people with their names, and the controls.
const PEOPLE_HEIGHT: f32 = 212.;

pub fn call_button(chat: &Entity<Chat>, id: &str, cx: &mut App) -> AnyElement {
    let state = chat.read(cx);
    let joined = state.joined() == Some(id);
    let start = state.call_in(id).is_none();
    let label = if joined { "In the call" } else if start { "Start a call" } else { "Join the call" };
    let (chat, id) = (chat.clone(), id.to_owned());
    disabled(icon_button("call", "phone", label, 36., Look::Ghost, cx), joined)
        .on_click(move |_, _, cx| chat.update(cx, |chat, cx| chat.join(&id, start, cx)))
        .into_any_element()
}

/// Someone's picture that opens what you can do about them.
pub fn person_button(chat: &Entity<Chat>, id: &Id, face: impl IntoElement, size: f32, label: String, cx: &App) -> Popover {
    let clear = transparent_black();
    // Buttons cut off what sticks out of them, so this one has room for the ring.
    let trigger = tinted("person", label, clear, clear, colors(cx).foreground, cx).size(px(size + 8.)).child(face);
    let (chat, id) = (chat.clone(), id.clone());
    Popover::new("panel")
        .anchor(Anchor::BottomLeft)
        .offset(px(8.))
        .trigger(trigger)
        .w(px(320.))
        .p(px(12.))
        .rounded(px(10.))
        .content(move |_, window, cx| window.use_keyed_state("person", cx, |_, cx| PersonPanel::new(chat.clone(), id.clone(), cx)))
}

pub struct CallBanner {
    chat: Entity<Chat>,
    id: Id,
    stage: Entity<Stage>,
    /// Where a resize started: the pointer, and the height then.
    drag: Option<(Pixels, f32)>,
    height: f32,
}

impl CallBanner {
    pub fn new(chat: Entity<Chat>, id: Id, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |this, chat, cx| {
            if chat.read(cx).open.as_ref() != Some(&this.id) {
                this.stage.update(cx, |stage, cx| stage.rest(cx));
            }
            cx.notify();
        })
        .detach();
        let stage = cx.new(|cx| Stage::new(chat.clone(), cx));
        let height = chat.read(cx).prefs.call_height;
        Self { chat, id, stage, drag: None, height }
    }

    fn name(text: &str, cx: &App) -> Div {
        div()
            .max_w(px(96.))
            .truncate()
            .text_size(px(12.))
            .line_height(px(16.))
            .text_color(colors(cx).muted_foreground)
            .child(text.to_owned())
    }

    fn people(&self, joined: bool, calling: bool, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let column = || div().flex().flex_col().items_center().gap(px(2.));
        let mut entries: Vec<AnyElement> = Vec::new();
        if joined {
            for person in &chat.call_state.people {
                let label = if person.local { "You".to_owned() } else { person.name.clone() };
                let marks = flagged(person, &chat.prefs).then(|| {
                    let mark = div().absolute().right(px(-2.)).bottom(px(-2.)).rounded(px(8.)).border_1().border_color(c.border).bg(c.card).p(px(4.));
                    mark.text_color(c.muted_foreground).child(badges(person, 14., &chat.prefs))
                });
                let face = speaker(person, FACE, 20., c.card, &chat.prefs);
                let button = person_button(&self.chat, &person.id, face, FACE, label.clone(), cx);
                entries.push(
                    column()
                        .id(SharedString::from(person.id.clone()))
                        .child(div().relative().child(button).children(marks))
                        .child(Self::name(&label, cx))
                        .into_any_element(),
                );
            }
        } else if let Some(call) = chat.call_in(&self.id) {
            let caller_id = call.people.iter().find(|user| user.id == call.started_by).or(call.people.first()).map(|user| user.id.clone());
            for user in &call.people {
                let face = if calling && caller_id.as_ref() == Some(&user.id) {
                    caller("caller", user, FACE, 20., c.card, chat.ring_started()).into_any_element()
                } else {
                    avatar(user, FACE).text(20.).into_any_element()
                };
                entries.push(column().child(div().p(px(4.)).child(face)).child(Self::name(user.name(), cx)).into_any_element());
            }
        }
        for user in chat.still_ringing(&self.id) {
            let face = ringing(&format!("ringing-{}", user.id), &user, FACE, 20., c.card, cx);
            entries.push(column().child(div().p(px(4.)).child(face)).child(Self::name(user.name(), cx)).into_any_element());
        }
        if entries.is_empty() {
            entries.push(div().h(px(FACE)).flex().items_center().child(spinner(20.)).into_any_element());
        }
        div().flex_1().min_h_0().flex().flex_wrap().items_center().content_center().justify_center().gap(px(20.)).px(px(16.)).children(entries)
    }

    fn controls(&self, joined: bool, calling: bool, cx: &mut Context<Self>) -> Div {
        let bar = div().flex_shrink_0().flex().flex_wrap().items_stretch().justify_center().gap(px(8.)).px(px(16.)).pt(px(4.)).pb(px(16.));
        if joined {
            return bar
                .child(control_group(cx).child(mic_control(&self.chat, false, cx)).child(deafen_control(&self.chat, false, cx)))
                .child(control_group(cx).child(share_control(&self.chat, false, cx)))
                .child(leave_control(&self.chat, "Leave the call", false, cx));
        }
        let green: Hsla = rgb(GREEN_600).into();
        let join = tinted("join", "Join the call", green, green.opacity(0.85), white(), cx)
            .h(px(48.))
            .px(px(20.))
            .rounded(px(10.))
            .text_size(px(14.))
            .child(div().flex().items_center().gap(px(6.)).child(icon("phone", 16.)).child("Join"))
            .on_click(cx.listener(|this, _, _, cx| {
                let id = this.id.clone();
                this.chat.update(cx, |chat, cx| chat.join(&id, false, cx));
            }));
        bar.child(join).when(calling, |bar| {
            bar.child(
                icon_label("decline", "phone-off", "Decline", Look::Outline, Dim::Normal, cx).h(px(48.)).px(px(16.)).on_click(cx.listener(|this, _, _, cx| {
                    let id = this.id.clone();
                    this.chat.update(cx, |chat, cx| chat.decline(&id, cx));
                })),
            )
        })
    }

    fn resize(&mut self, height: f32, least: f32, window: &Window, cx: &mut Context<Self>) {
        self.height = height.clamp(least, highest(window).max(least)).round();
        cx.notify();
    }

    fn save(&mut self, cx: &mut Context<Self>) {
        let height = self.height;
        self.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.call_height = height, cx));
    }
}

fn highest(window: &Window) -> f32 {
    (f32::from(window.viewport_size().height) * 0.7).round().max(MIN_HEIGHT)
}

impl Render for CallBanner {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let stage = {
            let chat = self.chat.read(cx);
            chat.joined() == Some(&self.id) && !chat.call_state.streams.is_empty()
        };
        // The full screen view draws the streams itself.
        if !stage || overlay::covered(cx) {
            self.stage.update(cx, |stage, cx| stage.rest(cx));
        }
        let chat = self.chat.read(cx);
        let joined = chat.joined() == Some(&self.id);
        let call = chat.call_in(&self.id);
        let calling = !joined && call.is_some_and(|call| call.my_ring.is_some());
        if !joined && call.is_none_or(|call| call.people.is_empty() && call.ringing.is_empty()) {
            return div().into_any_element();
        }
        let count = if joined { chat.call_state.people.len() } else { call.map_or(0, |call| call.people.len()) };
        let heading = match chat.call_state.status {
            Status::Connecting if joined => "Connecting…".into(),
            Status::Reconnecting if joined => "Reconnecting…".into(),
            _ if calling => {
                let caller = call.and_then(|call| call.people.iter().find(|user| user.id == call.started_by).or(call.people.first()));
                caller.map_or("Incoming call".to_owned(), |user| format!("{} is calling", user.name()))
            }
            _ => format!("{count} in the call"),
        };
        let group = chat.conversation(&self.id).filter(|conversation| conversation.kind == crate::types::Kind::Group).map(|conversation| chat.title_of(conversation));
        let error = Some(chat.call_state.error.clone()).filter(|error| joined && !error.is_empty());
        if self.drag.is_none() {
            self.height = chat.prefs.call_height;
        }
        let least = if stage { MIN_HEIGHT } else { PEOPLE_HEIGHT };
        let height = self.height.clamp(least, highest(window).max(least));
        let height = if stage { height.max(STAGE_HEIGHT.min(highest(window))) } else { height };
        let grip = SharedString::from("grip");
        div()
            .relative()
            .flex_shrink_0()
            .h(px(height))
            .flex()
            .flex_col()
            .overflow_hidden()
            .border_b_1()
            .border_color(c.border)
            .bg(c.card)
            .child(
                div()
                    .flex_shrink_0()
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .px(px(16.))
                    .pt(px(12.))
                    .text_size(px(14.))
                    .line_height(px(20.))
                    .child(div().flex_shrink_0().font_weight(FontWeight::MEDIUM).child(heading))
                    .children(group.map(|title| div().min_w_0().truncate().text_color(c.muted_foreground).child(title)))
                    .when(joined, |this| {
                        this.child(div().flex_1()).child(
                            icon_button("maximize", "maximize-2", "Full screen", 32., Look::Ghost, cx)
                                .text_color(c.muted_foreground)
                                .on_click(cx.listener(|this, _, window, cx| call_screen::open(&this.chat, window, cx))),
                        )
                    }),
            )
            .child(if stage {
                let covered = overlay::covered(cx);
                div().flex_1().min_h_0().mx(px(16.)).mt(px(8.)).mb(px(8.)).when(!covered, |this| this.child(self.stage.clone())).into_any_element()
            } else {
                self.people(joined, calling, cx).into_any_element()
            })
            .children(error.map(|error| {
                div().flex_shrink_0().px(px(16.)).pb(px(4.)).text_center().text_size(px(12.)).line_height(px(16.)).text_color(c.destructive).child(error)
            }))
            .child(self.controls(joined, calling, cx))
            .child(
                div()
                    .id("resize")
                    .group(grip.clone())
                    .absolute()
                    .left_0()
                    .right_0()
                    .bottom_0()
                    .h(px(12.))
                    .flex()
                    .items_center()
                    .justify_center()
                    .cursor_row_resize()
                    .child(
                        div()
                            .w(px(40.))
                            .h(px(4.))
                            .rounded_full()
                            .bg(c.foreground.opacity(if self.drag.is_some() { 0.6 } else { 0.2 }))
                            .group_hover(grip, |this| this.bg(c.foreground.opacity(0.4))),
                    )
                    .on_mouse_down(MouseButton::Left, cx.listener(move |this, event: &MouseDownEvent, _, cx| {
                        cx.stop_propagation();
                        this.drag = Some((event.position.y, height));
                        this.height = height;
                        cx.notify();
                    })),
            )
            .when_some(self.drag, |this, (from, before)| {
                // The pointer leaves the handle while dragging, so the whole window listens.
                let (view, release) = (cx.weak_entity(), cx.weak_entity());
                this.child(canvas(|_, _, _| {}, move |_, _, window, _| {
                    window.on_mouse_event(move |event: &MouseMoveEvent, phase, window, cx| {
                        if phase.capture() && event.dragging() {
                            let _ = view.update(cx, |this, cx| this.resize(before + f32::from(event.position.y - from), least, window, cx));
                        }
                    });
                    window.on_mouse_event(move |_: &MouseUpEvent, phase, _, cx| {
                        if phase.capture() {
                            let _ = release.update(cx, |this, cx| {
                                if this.drag.take().is_some() {
                                    this.save(cx);
                                }
                                cx.notify();
                            });
                        }
                    });
                }))
            })
            .into_any_element()
    }
}
