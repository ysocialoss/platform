//! How an open conversation is laid out.

use std::time::Duration;

use gpui_kit::component::menu::{DropdownMenu as _, PopupMenuItem};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::body::open_profile;
use super::info;
use super::kit::*;
use super::search::{SearchEvent, ThreadSearch};
use super::theme::colors;
use super::thread::{Thread, ThreadEvent};
use crate::dm::REQUEST_LIMIT;
use crate::types::*;

fn earlier_skeleton(cx: &App) -> Div {
    let line = |name: f32, text: f32| {
        div().h(px(40.)).flex().items_center().gap(px(10.)).child(skeleton(cx).size(px(36.)).rounded_full()).child(
            div()
                .flex()
                .flex_col()
                .gap(px(8.))
                .child(skeleton(cx).h(px(10.)).w(px(name)))
                .child(skeleton(cx).h(px(12.)).w(px(text))),
        )
    };
    div().px(px(8.)).py(px(4.)).flex().flex_col().gap(px(12.)).child(line(64., 192.)).child(line(96., 144.))
}

fn thread_skeleton(cx: &App) -> Div {
    let c = colors(cx);
    let bubble = |width: f32, height: f32| skeleton(cx).h(px(height)).w(px(width)).rounded(px(18.));
    div()
        .size_full()
        .flex()
        .flex_col()
        .child(
            div().flex_shrink_0().border_b_1().border_color(c.border).px(px(16.)).py(px(8.)).child(
                div().h(px(40.)).px(px(4.)).flex().items_center().gap(px(10.)).child(skeleton(cx).size(px(32.)).rounded(px(9.6))).child(
                    div()
                        .flex()
                        .flex_col()
                        .gap(px(6.))
                        .child(skeleton(cx).h(px(14.)).w(px(112.)))
                        .child(skeleton(cx).h(px(12.)).w(px(64.))),
                ),
            ),
        )
        .child(
            div()
                .flex_1()
                .min_h_0()
                .flex()
                .flex_col()
                .justify_end()
                .px(px(12.))
                .pb(px(12.))
                .child(
                    div()
                        .flex()
                        .flex_col()
                        .gap(px(8.))
                        .px(px(4.))
                        .pb(px(12.))
                        .child(bubble(160., 36.))
                        .child(div().flex().justify_end().child(bubble(208., 36.)))
                        .child(bubble(240., 48.)),
                )
                .child(skeleton(cx).h(px(44.)).w_full().rounded(px(14.))),
        )
}

/// A bar under the messages that asks for a decision.
fn decision(title: String, text: String, actions: Vec<AnyElement>, cx: &App) -> Div {
    let c = colors(cx);
    div()
        .flex_shrink_0()
        .flex()
        .items_center()
        .justify_between()
        .gap(px(12.))
        .border_t_1()
        .border_color(c.border)
        .bg(c.muted.opacity(0.3))
        .px(px(16.))
        .py(px(12.))
        .child(
            div()
                .min_w_0()
                .child(div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(title))
                .child(div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(text)),
        )
        .child(div().flex().flex_shrink_0().gap(px(8.)).children(actions))
}

fn typing_dot(index: usize, color: Hsla, reduced_motion: bool) -> impl IntoElement {
    let animation = Animation::new(Duration::from_millis(1200)).repeat();
    div().size(px(6.)).rounded_full().bg(color).with_animation(("dot", index), animation, move |dot, delta| {
        let at = (delta + 1. - index as f32 * 0.16 / 1.2).fract();
        let lift = match at {
            ..0.3 => css_easing(at / 0.3, 0.42, 0., 0.58, 1.),
            ..0.6 => 1. - css_easing((at - 0.3) / 0.3, 0.42, 0., 0.58, 1.),
            _ => 0.,
        };
        if reduced_motion {
            dot.opacity(0.7)
        } else {
            dot.opacity(0.45 + 0.55 * lift).relative().top(px(-4. * lift))
        }
    })
}

impl Thread {
    fn header(&self, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let group = self.is_group();
        let person = |id: &'static str| {
            div()
                .id(id)
                .group("profile")
                .flex_1()
                .min_w_0()
                .flex()
                .items_center()
                .gap(px(10.))
                .rounded(px(10.))
                .px(px(4.))
                .py(px(2.))
                .cursor_pointer()
                .hover(|this| this.bg(c.muted))
        };
        let lines = |title: AnyElement, below: String| {
            div()
                .flex_1()
                .min_w_0()
                .child(
                    div()
                        .truncate()
                        .text_size(px(14.))
                        .line_height(px(20.))
                        .font_weight(FontWeight::SEMIBOLD)
                        .group_hover("profile", |this| this.underline())
                        .child(title),
                )
                .child(div().truncate().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(below))
        };
        let who = match &self.context {
            Some(context) if group => person("group")
                .child(group_avatar(&context.members, &context.me.user.id, 32.))
                .child(lines(context.title().into_any_element(), format!("{} people", context.members.len())))
                .on_click(cx.listener(|this, _, window, cx| this.group_info(window, cx)))
                .into_any_element(),
            Some(context) => {
                let handle = context.peer.handle.clone();
                person("person")
                    .child(person_avatar(&context.peer, 32., self.chat.read(cx)))
                    .child(lines(name(&context.peer).into_any_element(), format!("@{}", context.peer.handle)))
                    .on_click(move |_, _, cx| open_profile(&handle, cx))
                    .into_any_element()
            }
            None => div().flex_1().px(px(4.)).text_size(px(14.)).font_weight(FontWeight::SEMIBOLD).child("Conversation").into_any_element(),
        };
        let view = cx.entity();
        let call = self.accepted().then(|| super::call_banner::call_button(&self.chat, &self.id, cx));
        div()
            .flex_shrink_0()
            .flex()
            .items_center()
            .gap(px(6.))
            .border_b_1()
            .border_color(c.border)
            .px(px(16.))
            .py(px(8.))
            .child(who)
            .children(call)
            .child(icon_button("search", "search", "Search this conversation", 36., Look::Ghost, cx).on_click(cx.listener(|this, _, window, cx| this.toggle_search(window, cx))))
            .child(icon_button("code", "lock-keyhole", "Chat security code", 36., Look::Ghost, cx).on_click(cx.listener(|this, _, _, cx| {
                this.code_for = None;
                this.show_code = !this.show_code;
                cx.notify();
            })))
            .child(icon_button("options", "ellipsis", "Conversation options", 36., Look::Ghost, cx).dropdown_menu_with_anchor(Anchor::TopRight, move |menu, _, _| {
                let item = |label: &'static str, symbol: &str, act: fn(&mut Thread, &mut Window, &mut Context<Thread>)| {
                    let view = view.clone();
                    PopupMenuItem::new(label).icon(icon(symbol, 16.)).on_click(move |_, window, cx| view.update(cx, |this, cx| act(this, window, cx)))
                };
                menu.min_w(px(200.))
                    .when(group, |menu| menu.item(item("Group info", "users", |this, window, cx| this.group_info(window, cx))))
                    .item(item("Security code", "shield-check", |this, _, cx| {
                        this.code_for = None;
                        this.show_code = true;
                        cx.notify();
                    }))
                    .item(
                        item(if group { "Leave group" } else { "Close conversation" }, if group { "log-out" } else { "eye-off" }, |this, _, cx| {
                            cx.emit(ThreadEvent::Close(this.id.clone()));
                        })
                        .danger(),
                    )
            }))
            .into_any_element()
    }

    fn group_info(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(context) = self.context.clone() {
            let (chat, thread) = (self.chat.clone(), cx.entity());
            window.defer(cx, move |window, cx| info::group(&chat, &thread, &context, window, cx));
        }
    }

    fn toggle_search(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(context) = self.context.clone().filter(|_| self.search.is_none()) else {
            self.search = None;
            self.composer.update(cx, |composer, cx| composer.focus(window, cx));
            return cx.notify();
        };
        let search = cx.new(|cx| ThreadSearch::new(self.chat.clone(), context, window, cx));
        cx.subscribe_in(&search, window, |this, _, event, window, cx| match event {
            SearchEvent::Pick(id) => this.jump(id, cx),
            SearchEvent::Close => {
                this.search = None;
                this.composer.update(cx, |composer, cx| composer.focus(window, cx));
                cx.notify();
            }
        })
        .detach();
        self.search = Some(search);
        cx.notify();
    }

    fn untrusted_bar(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        let c = colors(cx);
        let context = self.context.as_ref().filter(|context| context.untrusted)?;
        let text = if self.is_group() {
            format!("@{}’s security code could not be verified, so messages can’t be sent.", context.peer.handle)
        } else {
            "This contact’s security code could not be verified, so messages can’t be sent.".into()
        };
        Some(
            div()
                .flex_shrink_0()
                .flex()
                .items_center()
                .justify_between()
                .gap(px(8.))
                .border_b_1()
                .border_color(c.border)
                .px(px(16.))
                .py(px(8.))
                .text_size(px(14.))
                .line_height(px(20.))
                .child(div().flex_1().min_w_0().child(text))
                .when(!self.show_code, |this| {
                    this.child(button("view-code", "View code", Look::Outline, Dim::Sm, cx).on_click(cx.listener(|this, _, _, cx| {
                        this.code_for = None;
                        this.show_code = true;
                        cx.notify();
                    })))
                })
                .into_any_element(),
        )
    }

    fn code_panel(&self, cx: &App) -> Option<AnyElement> {
        let c = colors(cx);
        let context = self.context.as_ref().filter(|_| self.show_code)?;
        let who = self.code_for.as_ref().unwrap_or(&context.peer.id);
        let code = context.codes.iter().find(|(user, code, _)| user.id == *who && !code.is_empty());
        let quiet = |text: String| div().text_color(c.muted_foreground).child(text);
        let panel = div()
            .flex_shrink_0()
            .flex()
            .flex_col()
            .gap(px(4.))
            .border_b_1()
            .border_color(c.border)
            .bg(c.muted.opacity(0.25))
            .px(px(16.))
            .py(px(12.))
            .text_size(px(14.))
            .line_height(px(20.));
        Some(match code {
            Some((user, code, _)) => panel
                .child(quiet(format!("Compare this security code with @{} outside this app.", user.handle)))
                .child(div().font_family(mono(cx)).text_size(px(12.)).line_height(px(16.)).child(code.clone()))
                .into_any_element(),
            None => panel.child(quiet("Security code unavailable.".into())).into_any_element(),
        })
    }

    fn above(&self, cx: &mut Context<Self>) -> AnyElement {
        let top = div().pt(px(24.));
        if !self.more {
            return top.into_any_element();
        }
        top.child(div().h(px(100.)).child(if self.older_error.is_empty() {
            earlier_skeleton(cx).into_any_element()
        } else {
            div()
                .size_full()
                .flex()
                .items_center()
                .justify_center()
                .child(button("retry-older", "Retry earlier messages", Look::Ghost, Dim::Sm, cx).on_click(cx.listener(|this, _, _, cx| this.load_older(cx))))
                .into_any_element()
        }))
        .into_any_element()
    }

    fn below(&self, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let quiet = |text: String| div().px(px(8.)).text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(text);
        let mut out = div().px(px(12.)).pb(px(8.));
        let Some(context) = self.context.as_ref().filter(|_| !self.locked) else { return out.into_any_element() };
        if self.rows.is_empty() && self.messages.is_some() && self.read_error.is_empty() {
            if self.needs_device() || self.paused() || self.asked(cx) {
                out = out.child(quiet("No messages yet.".into()));
            } else if self.accepted() {
                out = out.child(quiet("No messages on this device yet.".into()));
            }
        }
        if self.declined() && context.invited_by.as_ref() == Some(&self.me(cx).id) {
            out = out.child(quiet(format!("@{} isn’t accepting messages from you.", context.peer.handle)).pt(px(12.)));
        }
        let typing: Vec<User> = self
            .chat
            .read(cx)
            .typing
            .get(&self.id)
            .filter(|_| self.accepted())
            .map(|people| people.keys().filter_map(|id| context.person(id).cloned()).collect())
            .unwrap_or_default();
        if !typing.is_empty() {
            out = out.child(
                div()
                    .flex()
                    .items_end()
                    .gap(px(10.))
                    .px(px(8.))
                    .pt(px(8.))
                    .pb(px(4.))
                    .child(div().w(px(36.)).flex_shrink_0().flex().justify_center().child(people_avatars(&typing, 24., 3, cx)))
                    .child(
                        div()
                            .flex()
                            .items_center()
                            .gap(px(4.))
                            .rounded(px(18.))
                            .rounded_bl(px(8.))
                            .bg(c.muted)
                            .px(px(14.))
                            .py(px(12.))
                            .children((0..3).map(|index| typing_dot(index, c.muted_foreground, cx.reduce_motion())))
                            .with_animation(
                                "typing-pop",
                                Animation::new(Duration::from_millis(320)).with_easing(|t| css_easing(t, 0.34, 1.56, 0.64, 1.)),
                                |bubble, t| {
                                    let scale = 0.6 + 0.4 * t;
                                    bubble.opacity(t.clamp(0., 1.)).px(px(14. * scale)).py(px(12. * scale))
                                },
                            ),
                    ),
            );
        }
        out.into_any_element()
    }

    fn history(&self, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let rows = list(
            self.list.clone(),
            cx.processor(|this, index: usize, window, cx| match index {
                0 => this.above(cx),
                index if index > this.rows.len() => this.below(cx),
                index => div().px(px(12.)).child(this.row(index - 1, window, cx)).into_any_element(),
            }),
        )
        .size_full();
        div()
            .relative()
            .flex_1()
            .min_h_0()
            .child(rows)
            .child({
                let thread = cx.weak_entity();
                super::scroll::smooth_wheel(&self.list).virtualized().on_change(move |cx| {
                    let _ = thread.update(cx, |this, cx| {
                        this.scrolled(this.list.logical_scroll_top().item_ix, cx);
                    });
                })
            })
            .child(gpui_kit::component::scroll::Scrollbar::vertical(&self.list))
            .when(self.new_messages > 0, |this| {
                let label = format!("{} new {}", self.new_messages, if self.new_messages == 1 { "message" } else { "messages" });
                this.child(
                    div().absolute().bottom(px(12.)).left_0().right_0().flex().justify_center().child(
                        icon_label("new-messages", "arrow-down", label, Look::Outline, Dim::Sm, cx)
                            .rounded_full()
                            .bg(c.background)
                            .shadow_sm()
                            .on_click(cx.listener(|this, _, _, cx| this.scroll_down(cx))),
                    ),
                )
            })
            .into_any_element()
    }

    fn answers(&self, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let decline = if self.is_group() {
            button("decline", "Decline", Look::Outline, Dim::Sm, cx)
        } else {
            icon_label("decline", "ban", "Decline", Look::Outline, Dim::Sm, cx)
        };
        vec![
            disabled(button("accept", "Accept", Look::Primary, Dim::Sm, cx), self.responding)
                .on_click(cx.listener(|this, _, window, cx| this.respond(true, window, cx)))
                .into_any_element(),
            disabled(decline, self.responding).on_click(cx.listener(|this, _, window, cx| this.respond(false, window, cx))).into_any_element(),
        ]
    }

    fn request_bar(&self, cx: &mut Context<Self>) -> Option<AnyElement> {
        let context = self.context.clone().filter(|_| !self.locked)?;
        let me = self.me(cx).id.clone();
        let mine = context.invited_by.as_ref() == Some(&me);
        let handle = &context.peer.handle;
        match context.invite_status {
            InviteStatus::Pending if self.is_group() => {
                let title = match context.invited_by.as_ref().and_then(|id| context.person(id)) {
                    Some(inviter) => format!("{} added you to this group", inviter.name()),
                    None => "You were added to this group".into(),
                };
                Some(decision(title, "Accept to send messages. Declining leaves the group.".into(), self.answers(cx), cx).into_any_element())
            }
            InviteStatus::Pending if !mine => Some(
                decision(
                    format!("@{handle} wants to message you"),
                    format!("They can send up to {REQUEST_LIMIT} messages until you accept. Declining blocks messages between you two."),
                    self.answers(cx),
                    cx,
                )
                .into_any_element(),
            ),
            InviteStatus::Declined if !mine => {
                let unblock = disabled(button("unblock", "Unblock", Look::Outline, Dim::Sm, cx), self.responding)
                    .on_click(cx.listener(|this, _, window, cx| this.unblock(window, cx)))
                    .into_any_element();
                Some(
                    decision(
                        format!("You blocked messages from @{handle}"),
                        "Neither of you can send messages. Unblock to talk again.".into(),
                        vec![unblock],
                        cx,
                    )
                    .into_any_element(),
                )
            }
            _ => None,
        }
    }

    fn asked_bar(&self, cx: &App) -> Option<AnyElement> {
        let c = colors(cx);
        let context = self.context.as_ref()?;
        if !self.asked(cx) || self.needs_device() || self.paused() {
            return None;
        }
        let sent = self.sent_in_request(cx).max(context.request_sent).min(REQUEST_LIMIT);
        let rest = if self.request_open(cx) {
            format!("You can send up to {REQUEST_LIMIT} messages before the other person accepts.")
        } else {
            "You’ve reached the limit. The other person needs to accept before you can send more.".into()
        };
        Some(
            div()
                .mb(px(8.))
                .flex_shrink_0()
                .flex()
                .items_start()
                .gap(px(12.))
                .border_y_1()
                .border_color(c.border)
                .bg(c.muted)
                .px(px(16.))
                .py(px(12.))
                .text_size(px(14.))
                .line_height(px(20.))
                .child(
                    div()
                        .size(px(32.))
                        .flex_shrink_0()
                        .flex()
                        .items_center()
                        .justify_center()
                        .rounded_full()
                        .bg(c.background)
                        .text_color(c.muted_foreground)
                        .child(icon("mail", 16.)),
                )
                .child(
                    div()
                        .flex_1()
                        .min_w_0()
                        .child(
                            div()
                                .flex()
                                .items_center()
                                .justify_between()
                                .child(div().font_weight(FontWeight::SEMIBOLD).child("Message request"))
                                .child(
                                    div()
                                        .rounded_full()
                                        .border_1()
                                        .border_color(c.border)
                                        .bg(c.background)
                                        .px(px(10.))
                                        .py(px(2.))
                                        .text_size(px(12.))
                                        .line_height(px(16.))
                                        .font_weight(FontWeight::MEDIUM)
                                        .text_color(c.muted_foreground)
                                        .child(format!("{sent} of {REQUEST_LIMIT} sent")),
                                ),
                        )
                        .child(div().mt(px(4.)).text_color(c.muted_foreground).child(format!("You’re asking to start a conversation. {rest}"))),
                )
                .into_any_element(),
        )
    }

    fn writing(&self, cx: &App) -> Option<AnyElement> {
        let c = colors(cx);
        let context = self.context.as_ref()?;
        if !self.accepted() && !self.asked(cx) {
            return None;
        }
        let place = div().flex_shrink_0().px(px(12.)).pt(px(4.)).pb(px(12.));
        if !self.needs_device() && !self.paused() {
            return Some(place.child(self.composer.clone()).into_any_element());
        }
        let handle = &context.peer.handle;
        let text = if context.self_opted_out {
            "You turned Messages off. Turn them back on from Chat devices to write here.".to_owned()
        } else if context.peer_opted_out {
            format!("@{handle} has turned off Messages.")
        } else {
            format!("@{handle} needs a verified device to receive messages.")
        };
        Some(
            place
                .flex()
                .justify_center()
                .child(
                    div()
                        .max_w_full()
                        .flex()
                        .items_center()
                        .gap(px(8.))
                        .rounded_full()
                        .border_1()
                        .border_color(c.border)
                        .bg(c.muted.opacity(0.5))
                        .px(px(16.))
                        .py(px(8.))
                        .text_size(px(14.))
                        .line_height(px(20.))
                        .text_color(c.muted_foreground)
                        .child(icon("shield-question-mark", 16.))
                        .child(div().min_w_0().child(text)),
                )
                .into_any_element(),
        )
    }
}

impl Focusable for Thread {
    fn focus_handle(&self, _: &App) -> FocusHandle {
        self.focus.clone()
    }
}

impl Render for Thread {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        if self.messages.is_none() && self.read_error.is_empty() {
            return thread_skeleton(cx).into_any_element();
        }
        // Scrollbar changes update the list anchor directly and bypass its wheel callback.
        if self.should_load_older_at_scrollbar() {
            let thread = cx.weak_entity();
            cx.defer(move |cx| {
                let _ = thread.update(cx, |this, cx| {
                    if this.should_load_older_at_scrollbar() {
                        this.load_older(cx);
                    }
                });
            });
        }
        let problem = |text: SharedString| div().flex_1().min_w_0().text_size(px(12.)).line_height(px(16.)).text_color(c.destructive).child(text);
        div()
            .id("thread")
            .track_focus(&self.focus)
            .size_full()
            .min_w_0()
            .flex()
            .flex_col()
            .bg(c.background)
            .on_drop(cx.listener(|this, paths: &ExternalPaths, _, cx| {
                if let Some(path) = paths.paths().first().filter(|_| this.can_send(cx)) {
                    this.composer.update(cx, |composer, cx| composer.attach_path(path, cx));
                }
            }))
            .child(self.header(cx))
            .child(self.stage.clone())
            .children(self.search.clone())
            .children(self.untrusted_bar(cx))
            .children(self.code_panel(cx))
            .child(self.history(cx))
            .when(!self.read_error.is_empty(), |this| {
                this.child(
                    div()
                        .flex_shrink_0()
                        .flex()
                        .items_center()
                        .gap(px(8.))
                        .px(px(16.))
                        .py(px(4.))
                        .child(problem(self.read_error.clone()))
                        .child(button("retry-read", "Retry", Look::Ghost, Dim::Sm, cx).on_click(cx.listener(|this, _, window, cx| this.refresh(true, window, cx)))),
                )
            })
            .when(!self.action_error.is_empty(), |this| this.child(div().flex_shrink_0().px(px(16.)).py(px(4.)).child(problem(self.action_error.clone()))))
            .children(self.request_bar(cx))
            .children(self.asked_bar(cx))
            .children(self.writing(cx))
            .into_any_element()
    }
}
