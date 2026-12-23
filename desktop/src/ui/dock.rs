//! The call while its conversation isn't open: a small bar with the controls, or the buttons to answer.

use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::call_banner::person_button;
use super::call_kit::*;
use super::call_screen;
use super::chat::{Chat, ChatCall, Notice};
use super::kit::*;
use super::stage::live_tag;
use super::theme::{GREEN_600, colors};
use crate::call::{Person, Status};

pub struct Dock {
    chat: Entity<Chat>,
    expanded: bool,
    /// Over the page instead of under the chat list.
    pub floating: bool,
}

impl Dock {
    pub fn new(chat: Entity<Chat>, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |this, chat, cx| {
            this.expanded &= chat.read(cx).call_state.status.active();
            cx.notify();
        })
        .detach();
        Self { chat, expanded: false, floating: false }
    }

    fn incoming(&self, call: &ChatCall, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let calling = call.people.iter().find(|user| user.id == call.started_by).or(call.people.first());
        let others = call.people.iter().filter(|user| calling.is_none_or(|caller| caller.id != user.id)).take(4);
        let since = self.chat.read(cx).ring_started();
        let green: Hsla = rgb(GREEN_600).into();
        let (accept, decline, open) = (call.conversation.clone(), call.conversation.clone(), call.conversation.clone());
        let answer = |id: &'static str, label: &'static str, name: &str, color: Hsla, ink: Hsla| {
            tinted(id, label, color, color.opacity(0.85), ink, cx).w(px(48.)).h(px(40.)).rounded(px(10.)).child(icon(name, 16.))
        };
        div()
            .flex()
            .items_center()
            .gap(px(8.))
            .py(px(8.))
            .pr(px(8.))
            .pl(px(12.))
            .child(
                div()
                    .id("caller")
                    .flex()
                    .flex_shrink_0()
                    .items_center()
                    .cursor_pointer()
                    .children(calling.map(|user| caller("ring", user, 32., 9.6, c.card, since)))
                    .children(others.map(|user| div().ml(px(-8.)).child(avatar(user, 28.).text(9.6).ring(2., c.card))))
                    .on_click(cx.listener(move |this, _, _, cx| {
                        let id = open.clone();
                        this.chat.update(cx, |_, cx| cx.emit(Notice::Open(id)));
                    })),
            )
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .truncate()
                    .text_size(px(14.))
                    .line_height(px(20.))
                    .font_weight(FontWeight::MEDIUM)
                    .children(calling.map(|user| user.name().to_owned())),
            )
            .child(answer("decline", "Decline the call", "phone-off", c.destructive, white()).on_click(cx.listener(move |this, _, _, cx| {
                this.chat.update(cx, |chat, cx| chat.decline(&decline, cx));
            })))
            .child(answer("accept", "Accept the call", "phone", green, black()).on_click(cx.listener(move |this, _, _, cx| {
                this.chat.update(cx, |chat, cx| chat.join(&accept, false, cx));
            })))
    }

    fn person(&self, person: &Person, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let prefs = &self.chat.read(cx).prefs;
        let volume = volume_of(prefs, &person.id);
        let line = if !person.local && volume != 1. && !muted_for_me(prefs, &person.id) {
            format!("Volume {}%", (volume * 100.).round())
        } else if person.handle.is_empty() {
            String::new()
        } else {
            format!("@{}", person.handle)
        };
        let label = if person.local { "You".to_owned() } else { person.name.clone() };
        let face = speaker(person, 32., 9.6, c.card, prefs);
        div()
            .id(SharedString::from(person.id.clone()))
            .flex()
            .items_center()
            .gap(px(8.))
            .rounded(px(10.))
            .px(px(4.))
            .py(px(2.))
            .hover(|this| this.bg(c.muted))
            .child(person_button(&self.chat, &person.id, face, 32., label.clone(), cx))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(label))
                    .child(div().truncate().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(line)),
            )
            .when(person.streaming, |this| this.child(live_tag()))
            .child(badges(person, 16., prefs).pr(px(4.)).text_color(c.muted_foreground))
    }

    fn people(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let state = self.chat.read(cx).call_state.clone();
        let mut rows: Vec<AnyElement> = state.people.iter().map(|person| self.person(person, cx).into_any_element()).collect();
        for user in self.chat.read(cx).still_ringing(&state.conversation) {
            let face = ringing(&format!("ringing-{}", user.id), &user, 32., 9.6, c.card, cx);
            rows.push(
                div()
                    .flex()
                    .items_center()
                    .gap(px(12.))
                    .px(px(8.))
                    .py(px(6.))
                    .child(face)
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .text_color(c.muted_foreground)
                            .child(div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(user.name().to_owned()))
                            .child(div().text_size(px(12.)).line_height(px(16.)).child("Calling...")),
                    )
                    .into_any_element(),
            );
        }
        div()
            .child(div().id("people").max_h(px(256.)).overflow_y_scroll().p(px(8.)).flex().flex_col().gap(px(2.)).children(rows))
            .child(div().mx(px(12.)).border_t_1().border_color(c.border))
    }

    fn bar(&self, cx: &mut Context<Self>) -> Div {
        const GROUP: &str = "open-call";
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let state = &chat.call_state;
        let active = state.status.active();
        let waiting = matches!(state.status, Status::Connecting | Status::Reconnecting);
        // The controls need the space, so words only appear where there are no controls.
        let status = match state.status {
            Status::Connecting => "Connecting…",
            Status::Reconnecting => "Reconnecting…",
            Status::Live => "",
            Status::Ended => "The call ended",
            Status::Failed if state.error.is_empty() => "Disconnected",
            Status::Failed => &state.error,
        }
        .to_owned();
        let failed = state.status == Status::Failed;
        let error = Some(state.error.clone()).filter(|error| !failed && !error.is_empty());
        let shown = if self.floating { 3 } else { 2 };
        let faces: Vec<_> = state.people.iter().take(shown).map(|person| speaker(person, 28., 9.6, c.card, &chat.prefs)).collect();
        let empty = faces.is_empty();
        let stack = div()
            .id("fullscreen")
            .group(GROUP)
            .relative()
            .flex_shrink_0()
            .flex()
            .children(faces.into_iter().enumerate().map(|(index, face)| div().when(index > 0, |this| this.ml(px(-8.))).child(face)))
            .when(empty, |this| {
                let mark = div().size(px(28.)).rounded_full().bg(c.muted).text_color(c.muted_foreground).flex().items_center().justify_center();
                this.child(if waiting { mark.child(spinner(14.)) } else { mark.child(icon("mic", 14.)) })
            })
            .when(active, |this| {
                this.cursor_pointer()
                    .child(
                        div()
                            .absolute()
                            .inset_0()
                            .rounded(px(10.))
                            .bg(c.background.opacity(0.7))
                            .flex()
                            .items_center()
                            .justify_center()
                            .invisible()
                            .group_hover(GROUP, |this| this.visible())
                            .child(icon("maximize-2", 14.)),
                    )
                    .tooltip(tip("Open the call full screen"))
                    .on_click(cx.listener(|this, _, window, cx| call_screen::open(&this.chat, window, cx)))
            });
        let middle = div()
            .id("expand")
            .flex_1()
            .min_w_0()
            .h(px(32.))
            .flex()
            .items_center()
            .gap(px(8.))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .truncate()
                    .text_size(px(12.))
                    .line_height(px(16.))
                    .text_color(if failed { c.destructive } else { c.muted_foreground })
                    .when(!active, |this| this.child(status)),
            )
            .when(active, |this| {
                let turn = if self.expanded { percentage(0.5) } else { percentage(0.) };
                this.cursor_pointer()
                    .child(icon("chevron-up", 16.).text_color(c.muted_foreground).rotate(turn))
                    .tooltip(tip(if self.expanded { "Hide people in the call" } else { "Show people in the call" }))
                    .on_click(cx.listener(|this, _, _, cx| {
                        this.expanded = !this.expanded;
                        cx.notify();
                    }))
            });
        let row = div().flex().items_center().gap(px(6.)).py(px(8.)).pr(px(8.)).pl(px(10.)).child(stack).child(middle);
        let row = if active {
            let group = control_group(cx)
                .child(mic_control(&self.chat, true, cx))
                .child(deafen_control(&self.chat, true, cx))
                .child(share_control(&self.chat, true, cx));
            row.child(group).child(leave_control(&self.chat, "Leave the call", true, cx))
        } else {
            row.child(
                icon_button("dismiss", "x", "Close", 32., Look::Ghost, cx)
                    .rounded_full()
                    .text_color(c.muted_foreground)
                    .on_click(cx.listener(|this, _, _, cx| this.chat.update(cx, |chat, cx| chat.leave_call(cx)))),
            )
        };
        div().when(self.expanded && active, |this| this.child(self.people(cx))).child(row).children(error.map(|error| {
            div().px(px(12.)).pb(px(8.)).text_size(px(12.)).line_height(px(16.)).text_color(c.destructive).child(error)
        }))
    }
}

impl Render for Dock {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let open = chat.open.as_deref();
        let incoming = chat.incoming().filter(|call| open != Some(&call.conversation)).cloned();
        let here = &chat.call_state.conversation;
        let shown = !here.is_empty() && open != Some(here);
        let floating = self.floating;
        let frame = || {
            if floating {
                div().w(px(384.)).rounded(px(18.)).border_1().border_color(c.border).bg(c.card).shadow_lg()
            } else {
                div().mt(px(12.)).border_t_1().border_color(c.border).pt(px(12.)).pb(px(4.))
            }
        };
        let incoming = incoming.map(|call| frame().child(self.incoming(&call, cx)));
        let bar = shown.then(|| frame().child(self.bar(cx)));
        div().flex().flex_col().when(floating, |this| this.gap(px(8.))).children(incoming).children(bar)
    }
}
