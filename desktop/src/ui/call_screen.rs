//! The call over the whole window, and one stream over the whole screen.

use std::rc::Rc;
use std::time::{Duration, Instant};

use gpui_kit::*;

use super::call_banner::person_button;
use super::call_kit::*;
use super::chat::Chat;
use super::kit::*;
use super::overlay;
use super::stage::Stage;
use super::theme::colors;
use crate::call::Status;
use crate::types::Id;

/// "1:05", or "1:02:05" after an hour.
fn timer(since: Instant) -> String {
    let seconds = since.elapsed().as_secs();
    let (hours, minutes, seconds) = (seconds / 3600, seconds / 60 % 60, seconds % 60);
    if hours > 0 { format!("{hours}:{minutes:02}:{seconds:02}") } else { format!("{minutes}:{seconds:02}") }
}

struct CallScreen {
    chat: Entity<Chat>,
    stage: Entity<Stage>,
    focus: FocusHandle,
    page: Option<Id>,
    closed: bool,
}

pub fn open(chat: &Entity<Chat>, window: &mut Window, cx: &mut App) {
    let view = cx.new(|cx| {
        cx.observe_in(chat, window, |this: &mut CallScreen, chat, window, cx| {
            let chat = chat.read(cx);
            if chat.call_state.conversation.is_empty() || chat.open != this.page {
                this.close(window, cx);
            }
            cx.notify();
        })
        .detach();
        cx.spawn(async move |this, cx| {
            loop {
                cx.background_executor().timer(Duration::from_secs(1)).await;
                if this.update(cx, |_, cx| cx.notify()).is_err() {
                    return;
                }
            }
        })
        .detach();
        let stage = cx.new(|cx| Stage::new(chat.clone(), cx));
        CallScreen { chat: chat.clone(), stage, focus: cx.focus_handle(), page: chat.read(cx).open.clone(), closed: false }
    });
    let focus = view.read(cx).focus.clone();
    overlay::show(view, window, cx);
    window.focus(&focus, cx);
}

impl CallScreen {
    fn close(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if !std::mem::replace(&mut self.closed, true) {
            window.defer(cx, overlay::hide);
        }
    }

    fn people(&self, cx: &mut Context<Self>) -> AnyElement {
        const FACE: f32 = 96.;
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let state = &chat.call_state;
        let waiting = chat.still_ringing(&state.conversation);
        if state.people.is_empty() && waiting.is_empty() {
            let busy = matches!(state.status, Status::Connecting | Status::Reconnecting);
            let mark = if busy { spinner(24.).into_any_element() } else { icon("mic", 24.).into_any_element() };
            return div().flex_1().flex().items_center().justify_center().text_color(c.muted_foreground).child(mark).into_any_element();
        }
        let people = state.people.iter().map(|person| {
            let marks = flagged(person, &chat.prefs).then(|| {
                let mark = div().absolute().right(px(-2.)).bottom(px(-2.)).rounded(px(8.)).border_1().border_color(c.border).bg(c.background).p(px(4.));
                mark.text_color(c.muted_foreground).child(badges(person, 14., &chat.prefs))
            });
            let face = speaker(person, FACE, 24., c.background, &chat.prefs);
            div()
                .id(SharedString::from(person.id.clone()))
                .relative()
                .child(person_button(&self.chat, &person.id, face, FACE, own_name(person), cx))
                .children(marks)
                .into_any_element()
        });
        let waiting = waiting.iter().map(|user| {
            div()
                .p(px(4.))
                .flex()
                .flex_col()
                .items_center()
                .gap(px(6.))
                .child(ringing(&user.id, user, FACE, 24., c.background, cx))
                .child(div().max_w(px(96.)).truncate().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(user.name().to_owned()))
                .into_any_element()
        });
        let everyone: Vec<_> = people.chain(waiting).collect();
        div()
            .flex_1()
            .min_h_0()
            .flex()
            .items_center()
            .justify_center()
            .child(div().max_w(px(896.)).flex().flex_wrap().justify_center().gap(px(20.)).py(px(16.)).children(everyone))
            .into_any_element()
    }

    fn status(&self, cx: &App) -> Div {
        let c = colors(cx);
        let state = &self.chat.read(cx).call_state;
        let line = div().flex().items_center().justify_center().gap(px(6.)).text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground);
        match state.status {
            Status::Live => line
                .children(state.started.map(timer))
                .child("·")
                .child(format!("{} in the call", state.people.len())),
            Status::Connecting => line.child(spinner(12.)).child("Connecting…"),
            Status::Reconnecting => line.child(spinner(12.)).child("Reconnecting…"),
            Status::Ended => line.child("The call ended"),
            Status::Failed => line.text_color(c.destructive).child(if state.error.is_empty() { "Disconnected".to_owned() } else { state.error.clone() }),
        }
    }
}

impl Render for CallScreen {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let state = &chat.call_state;
        let title = if chat.call_title.is_empty() { "Call".to_owned() } else { chat.call_title.clone() };
        let error = Some(state.error.clone()).filter(|error| !error.is_empty() && state.status != Status::Failed);
        let streams = !state.streams.is_empty();
        if !streams {
            self.stage.update(cx, |stage, cx| stage.rest(cx));
        }
        div()
            .track_focus(&self.focus)
            .size_full()
            .flex()
            .flex_col()
            .bg(c.background)
            .text_color(c.foreground)
            .on_key_down(cx.listener(|this, event: &KeyDownEvent, window, cx| {
                if event.keystroke.key == "escape" {
                    this.close(window, cx);
                }
            }))
            .child(
                div()
                    .flex_shrink_0()
                    .relative()
                    .flex()
                    .items_center()
                    .justify_center()
                    .h(px(56.))
                    .px(px(160.))
                    .child(div().truncate().text_size(px(16.)).line_height(px(24.)).font_weight(FontWeight::SEMIBOLD).child(title))
                    .child(div().absolute().left(px(20.)).child(
                        icon_label("back", "chevron-left", "Back", Look::Ghost, Dim::Sm, cx).on_click(cx.listener(|this, _, window, cx| this.close(window, cx))),
                    )),
            )
            .child(div().flex_1().min_h_0().flex().flex_col().px(px(32.)).py(px(8.)).child(if streams {
                div().flex_1().min_h_0().py(px(8.)).child(self.stage.clone()).into_any_element()
            } else {
                self.people(cx)
            }))
            .child(
                div()
                    .flex_shrink_0()
                    .flex()
                    .flex_col()
                    .items_center()
                    .gap(px(12.))
                    .px(px(24.))
                    .pt(px(12.))
                    .pb(px(16.))
                    .children(error.map(|error| div().text_center().text_size(px(12.)).line_height(px(16.)).text_color(c.destructive).child(error)))
                    .child(self.status(cx))
                    .child(
                        div()
                            .flex()
                            .flex_wrap()
                            .items_stretch()
                            .justify_center()
                            .gap(px(8.))
                            .child(control_group(cx).child(mic_control(&self.chat, false, cx)).child(deafen_control(&self.chat, false, cx)))
                            .child(control_group(cx).child(share_control(&self.chat, false, cx)))
                            .child(leave_control(&self.chat, "Leave the call", false, cx)),
                    ),
            )
    }
}

/// One stream on the whole screen.
struct Cinema {
    stage: Entity<Stage>,
    focus: FocusHandle,
    /// Whether the window was made full screen for this.
    ours: bool,
    arrived: bool,
    closed: bool,
}

pub fn watch(chat: &Entity<Chat>, owner: Id, window: &mut Window, cx: &mut App) {
    let ours = !window.is_fullscreen();
    let view = cx.new(|cx| {
        let weak = cx.weak_entity();
        let exit = Rc::new(move |window: &mut Window, cx: &mut App| {
            let _ = weak.update(cx, |this: &mut Cinema, cx| this.close(window, cx));
        });
        let wanted = owner.clone();
        cx.observe_in(chat, window, move |this, chat, window, cx| {
            if !chat.read(cx).call_state.streams.iter().any(|stream| stream.owner == wanted) {
                this.close(window, cx);
            }
        })
        .detach();
        let stage = cx.new(|cx| Stage::new(chat.clone(), cx).only(owner, exit));
        Cinema { stage, focus: cx.focus_handle(), ours, arrived: false, closed: false }
    });
    let focus = view.read(cx).focus.clone();
    overlay::show(view, window, cx);
    window.focus(&focus, cx);
    if ours {
        window.toggle_fullscreen();
    }
}

impl Cinema {
    fn close(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if std::mem::replace(&mut self.closed, true) {
            return;
        }
        if self.ours && window.is_fullscreen() {
            window.toggle_fullscreen();
        }
        window.defer(cx, overlay::hide);
    }
}

impl Render for Cinema {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        // Leaving full screen with the system's own shortcut closes this too.
        let full = window.is_fullscreen();
        if self.arrived && !full {
            self.close(window, cx);
        }
        self.arrived |= full;
        div()
            .track_focus(&self.focus)
            .size_full()
            .bg(black())
            .on_key_down(cx.listener(|this, event: &KeyDownEvent, window, cx| {
                if event.keystroke.key == "escape" {
                    this.close(window, cx);
                }
            }))
            .child(self.stage.clone())
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn long_calls_show_hours() {
        let ago = |seconds| timer(Instant::now().checked_sub(Duration::from_secs(seconds)).unwrap());
        assert_eq!((ago(5).as_str(), ago(65).as_str(), ago(3725).as_str()), ("0:05", "1:05", "1:02:05"));
    }
}
