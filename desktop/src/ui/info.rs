//! Who read a message, and who is in a group.

use std::rc::Rc;

use chrono::{DateTime, Local};
use gpui_kit::component::WindowExt as _;
use gpui_kit::component::input::{InputEvent, InputState};
use gpui_kit::component::menu::{DropdownMenu as _, PopupMenuItem};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::Chat;
use super::compose;
use super::go_in;
use super::kit::*;
use super::row::medium_time;
use super::theme::{HEADING, colors};
use super::thread::Thread;
use crate::api::Error;
use crate::crypto::LocalDevice;
use crate::dm::{Context as DmContext, Dm, GROUP_LIMIT, Message, error_text, parse_time};
use crate::payload::units;
use crate::types::{InviteStatus, Role as Rank, *};

const NAME_LIMIT: usize = 64;

fn heading(symbol: &str, text: &'static str, cx: &App) -> Div {
    div()
        .flex()
        .items_center()
        .gap(px(6.))
        .text_size(px(12.))
        .line_height(px(16.))
        .font_weight(FontWeight::SEMIBOLD)
        .text_color(colors(cx).muted_foreground)
        .child(icon(symbol, 14.))
        .child(text)
}

fn reader(user: &User, time: Option<DateTime<Local>>, chat: &Chat, cx: &App) -> Div {
    let c = colors(cx);
    div()
        .flex()
        .items_center()
        .gap(px(10.))
        .child(person_avatar(user, 32., chat))
        .child(div().flex_1().min_w_0().truncate().text_size(px(14.)).when(time.is_some(), |this| this.font_weight(FontWeight::MEDIUM)).child(name(user)))
        .children(time.map(|time| div().flex_shrink_0().text_size(px(12.)).text_color(c.muted_foreground).child(medium_time(&time))))
}

/// Who has read one of our messages. People who joined after it are left out.
pub fn message(chat: &Entity<Chat>, message: &Message, context: &DmContext, window: &mut Window, cx: &mut App) {
    let me = context.me.user.id.clone();
    let audience: Vec<_> = context
        .members
        .iter()
        .filter(|member| member.user.id != me && member.user.id != message.sender_id && member.joined_sequence < message.sequence)
        .map(|member| member.user.clone())
        .collect();
    let readers: Vec<_> = message
        .read_by
        .iter()
        .filter_map(|receipt| Some((audience.iter().find(|user| user.id == receipt.user_id)?.clone(), parse_time(&receipt.read_at))))
        .collect();
    let unread: Vec<_> = audience.into_iter().filter(|user| !readers.iter().any(|(reader, _)| reader.id == user.id)).collect();
    let (chat, sent) = (chat.clone(), medium_time(&message.created_at));
    window.open_dialog(cx, move |dialog, _, cx| {
        let c = colors(cx);
        let chat = chat.read(cx);
        let quiet = |text: &'static str| div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(text);
        let content = div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .child(div().flex().flex_col().gap(px(8.)).child(dialog_title("Message info")).child(
                div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(format!("Sent {sent}")),
            ));
        let content = if chat.preferences.as_ref().is_some_and(|preferences| !preferences.read_receipts) {
            content.child(quiet("Read receipts are off. Turn them on in Settings to see who has read your messages."))
        } else {
            let read = div().flex().flex_col().gap(px(8.)).child(heading("check-check", "read by", cx));
            content
                .child(if readers.is_empty() {
                    read.child(quiet("No one yet."))
                } else {
                    read.children(readers.iter().map(|(user, time)| reader(user, Some(*time), chat, cx)))
                })
                .when(!unread.is_empty(), |this| {
                    this.child(
                        div()
                            .flex()
                            .flex_col()
                            .gap(px(8.))
                            .child(heading("clock", "not read yet", cx))
                            .children(unread.iter().map(|user| reader(user, None, chat, cx).opacity(0.7)))
                            .child(div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child("People who turned read receipts off show here too.")),
                    )
                })
        };
        styled_dialog(dialog, 384., cx).child(content)
    });
}

/// Members, roles and the name of a group. Owners manage it; leaving is in the chat's menu.
struct GroupInfo {
    chat: Entity<Chat>,
    thread: Entity<Thread>,
    context: Rc<DmContext>,
    name: Entity<InputState>,
    busy: bool,
    error: SharedString,
}

impl GroupInfo {
    fn run<F>(&mut self, window: &mut Window, cx: &mut Context<Self>, action: impl FnOnce(Dm, Id, LocalDevice) -> F)
    where
        F: Future<Output = Result<(), Error>> + Send + 'static,
    {
        let chat = self.chat.read(cx);
        let Some(device) = chat.device.as_deref().cloned().filter(|_| !self.busy) else { return };
        self.busy = true;
        self.error = SharedString::default();
        let work = action(chat.dm.clone(), self.context.id.clone(), device);
        go_in(window, cx, work, |this, result, window, cx| {
            this.busy = false;
            match result {
                Ok(()) => this.changed(window, cx),
                Err(error) => this.error = error_text(&error).into(),
            }
            cx.notify();
        });
        cx.notify();
    }

    fn changed(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        self.chat.update(cx, |chat, cx| chat.refresh(cx));
        self.thread.update(cx, |thread, cx| thread.refresh(true, window, cx));
    }

    fn new_name(&self, cx: &App) -> Option<Option<String>> {
        let name = Some(self.name.read(cx).value().trim().to_owned()).filter(|name| !name.is_empty());
        (name != self.context.name).then_some(name)
    }

    fn rename(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(name) = self.new_name(cx) {
            self.run(window, cx, |dm, id, device| async move { dm.rename(&id, name.as_deref(), &device).await });
        }
    }

    fn member(&self, member: &Member, manager: bool, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let user = &member.user;
        let me = user.id == self.context.me.user.id;
        let view = cx.entity();
        let options = (manager && !me && member.role != Rank::Owner).then(|| {
            let (promoted, removed) = (user.id.clone(), user.id.clone());
            let promote = view.clone();
            disabled(
                icon_button(SharedString::from(format!("options-{}", user.id)), "ellipsis", format!("Options for {}", user.name()), 32., Look::Ghost, cx),
                self.busy,
            )
            .dropdown_menu_with_anchor(Anchor::TopRight, move |menu, _, _| {
                let (promote, view, promoted, removed) = (promote.clone(), view.clone(), promoted.clone(), removed.clone());
                menu.item(PopupMenuItem::new("Make owner").icon(icon("crown", 16.)).on_click(move |_, window, cx| {
                    let user = promoted.clone();
                    promote.update(cx, |this, cx| this.run(window, cx, |dm, id, device| async move { dm.make_owner(&id, &user, &device).await }));
                }))
                .item(PopupMenuItem::new("Remove from group").icon(icon("user-minus", 16.)).danger().on_click(move |_, window, cx| {
                    let user = removed.clone();
                    view.update(cx, |this, cx| this.run(window, cx, |dm, id, device| async move { dm.remove_member(&id, &user, &device).await }));
                }))
            })
        });
        div()
            .flex()
            .items_center()
            .gap(px(10.))
            .rounded(px(10.))
            .px(px(4.))
            .py(px(6.))
            .child(person_avatar(user, 36., self.chat.read(cx)))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(
                        div()
                            .flex()
                            .items_center()
                            .text_size(px(14.))
                            .line_height(px(20.))
                            .font_weight(FontWeight::MEDIUM)
                            .child(div().truncate().child(name(user)))
                            .when(member.role == Rank::Owner, |this| this.child(div().ml(px(4.)).child(icon("crown", 14.).text_color(rgb(0xeab308)))))
                            .when(me, |this| this.child(div().ml(px(4.)).flex_shrink_0().text_color(c.muted_foreground).child("(you)"))),
                    )
                    .child(div().truncate().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(format!(
                        "@{}{}",
                        user.handle,
                        if member.status == InviteStatus::Pending { " · Invited" } else { "" }
                    ))),
            )
            .children(options)
            .into_any_element()
    }
}

impl Render for GroupInfo {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        if let Some(context) = &self.thread.read(cx).context {
            self.context = context.clone();
        }
        let context = self.context.clone();
        let manager = context.me.status == InviteStatus::Accepted && context.me.role == Rank::Owner;
        let mut members: Vec<_> = context.members.iter().collect();
        members.sort_by_key(|member| member.role);
        let rows: Vec<_> = members.into_iter().map(|member| self.member(member, manager, cx)).collect();
        let unchanged = self.new_name(cx).is_none();
        div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .child(
                div().flex().items_center().gap(px(12.)).child(group_avatar(&context.members, &context.me.user.id, 48.)).child(
                    div()
                        .min_w_0()
                        .flex_1()
                        .child(div().truncate().font_family(HEADING).text_size(px(16.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(context.title()))
                        .child(div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(format!("{} of {GROUP_LIMIT} people", context.members.len()))),
                ),
            )
            .when(manager, |this| {
                this.child(
                    div().flex().gap(px(8.)).child(div().flex_1().child(text_input(&self.name, cx))).child(
                        disabled(button("save", "Save", Look::Outline, Dim::Normal, cx), self.busy || unchanged)
                            .on_click(cx.listener(|this, _, window, cx| this.rename(window, cx))),
                    ),
                )
            })
            .child(
                div()
                    .flex()
                    .flex_col()
                    .gap(px(4.))
                    .child(
                        div()
                            .h(px(32.))
                            .flex()
                            .items_center()
                            .justify_between()
                            .child(div().text_size(px(12.)).text_color(c.muted_foreground).child("people"))
                            .when(manager && context.members.len() < GROUP_LIMIT, |this| {
                                this.child(icon_label("add", "user-plus", "Add", Look::Ghost, Dim::Sm, cx).on_click(cx.listener(|this, _, window, cx| {
                                    let members = this.context.members.iter().map(|member| member.user.id.clone()).collect();
                                    let view = cx.entity();
                                    compose::add_people(&this.chat, &this.context.id, members, window, cx, move |window, cx| {
                                        view.update(cx, |this, cx| this.changed(window, cx));
                                    });
                                })))
                            }),
                    )
                    .child(div().max_h(px(320.)).overflow_y_scrollbar().child(div().flex().flex_col().gap(px(2.)).children(rows))),
            )
            .when(!self.error.is_empty(), |this| this.child(div().text_size(px(14.)).text_color(c.destructive).child(self.error.clone())))
    }
}

pub fn group(chat: &Entity<Chat>, thread: &Entity<Thread>, context: &Rc<DmContext>, window: &mut Window, cx: &mut App) {
    let current = context.name.clone().unwrap_or_default();
    let input = cx.new(|cx| InputState::new(window, cx).placeholder("Group name").default_value(current).validate(|text, _| units(text) <= NAME_LIMIT));
    let view = cx.new(|cx| {
        cx.observe(thread, |_, _, cx| cx.notify()).detach();
        cx.subscribe_in(&input, window, |this: &mut GroupInfo, _, event, window, cx| match event {
            InputEvent::PressEnter { .. } => this.rename(window, cx),
            _ => cx.notify(),
        })
        .detach();
        GroupInfo { chat: chat.clone(), thread: thread.clone(), context: context.clone(), name: input, busy: false, error: SharedString::default() }
    });
    window.open_dialog(cx, move |dialog, _, cx| styled_dialog(dialog, 448., cx).child(view.clone()));
}
