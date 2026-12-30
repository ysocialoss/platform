//! The navigation column with the account menu.

use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::Chat;
use super::kit::*;
use super::list::{ListView, list_skeleton, ringing_phone};
use super::theme::{self, GREEN_500, GREEN_600, colors};
use crate::store::ThemeChoice;
use crate::types::Status;

pub enum SidebarEvent {
    Devices,
    Settings,
    SignOut,
}

pub struct Sidebar {
    chat: Entity<Chat>,
    list: Entity<ListView>,
    menu: bool,
    status_menu: bool,
    status_error: SharedString,
}

impl EventEmitter<SidebarEvent> for Sidebar {}

impl Sidebar {
    pub fn new(chat: Entity<Chat>, list: Entity<ListView>, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        Self { chat, list, menu: false, status_menu: false, status_error: SharedString::default() }
    }

    fn call_badge(&self, cx: &App) -> Option<AnyElement> {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let ringing = chat.incoming().is_some();
        let edge = |inner: Div| div().rounded_full().p(px(2.)).bg(c.background).child(inner);
        let round = || div().size(px(16.)).rounded_full().flex().items_center().justify_center();
        let call = if chat.joined().is_some() {
            Some(edge(round().bg(rgb(GREEN_600)).text_color(black()).child(icon("volume-2", 10.))))
        } else if ringing {
            Some(edge(round().text_color(rgb(GREEN_500)).child(ringing_phone(10.))))
        } else if !chat.calls.is_empty() {
            Some(edge(round().bg(c.foreground).text_color(c.background).child(icon("volume-2", 10.))))
        } else {
            None
        };
        call.map(IntoElement::into_any_element)
    }

    fn theme_switch(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let current = self.chat.read(cx).prefs.theme;
        let options = [(ThemeChoice::System, "System", "monitor"), (ThemeChoice::Light, "Light", "sun"), (ThemeChoice::Dark, "Dark", "moon")];
        div().px(px(4.)).child(div().flex().gap(px(4.)).rounded(px(10.)).bg(c.muted).p(px(4.)).children(options.map(|(choice, label, glyph)| {
            div()
                .id(label)
                .flex_1()
                .h(px(32.))
                .flex()
                .items_center()
                .justify_center()
                .gap(px(6.))
                .rounded(px(8.))
                .border_1()
                .border_color(transparent_black())
                .text_size(px(12.))
                .font_weight(FontWeight::MEDIUM)
                .text_color(c.muted_foreground)
                .cursor_pointer()
                .hover(|this| this.text_color(c.foreground))
                .when(current == choice, |this| this.bg(c.background).text_color(c.foreground).border_color(c.foreground.opacity(0.1)).shadow_sm())
                .child(icon(glyph, 14.))
                .child(label)
                .on_click(cx.listener(move |this, _, window, cx| {
                    theme::apply(choice, window.appearance(), cx);
                    this.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.theme = choice, cx));
                }))
        })))
    }

    fn status_options(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let current = self.chat.read(cx).preference();
        let options = [
            (Status::Online, "Switches to Idle or Offline on its own."),
            (Status::Idle, "Show as away."),
            (Status::Dnd, "No pushes or ringing."),
            (Status::Offline, "Appear offline."),
        ];
        div()
            .flex()
            .flex_col()
            .gap(px(4.))
            .children(options.map(|(status, description)| {
                div()
                    .id(status_label(status))
                    .flex()
                    .items_start()
                    .gap(px(12.))
                    .p(px(8.))
                    .rounded(px(10.))
                    .cursor_pointer()
                    .hover(|this| this.bg(c.muted))
                    .when(current == status, |this| this.bg(c.muted))
                    .child(div().mt(px(4.)).child(status_icon(status, px(13.6), cx)))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(status_label(status)))
                            .child(div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(description)),
                    )
                    .when(current == status, |this| this.child(icon("check", 16.).mt(px(2.)).text_color(c.muted_foreground)))
                    .on_click(cx.listener(move |this, _, _, cx| {
                        this.status_error = SharedString::default();
                        this.status_menu = false;
                        let view = cx.entity().downgrade();
                        this.chat.update(cx, |chat, cx| {
                            chat.set_status(status, cx, move |_, error, cx| {
                                let _ = view.update(cx, |this, cx| {
                                    this.status_error = error.into();
                                    this.status_menu = true;
                                    cx.notify();
                                });
                            });
                        });
                        cx.notify();
                    }))
            }))
            .when(!self.status_error.is_empty(), |this| {
                this.child(div().px(px(8.)).text_size(px(12.)).text_color(c.destructive).child(self.status_error.clone()))
            })
    }

    fn account(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let me = chat.me.clone();
        let shown = chat.shown_status();
        let profile = chat.api().url(&format!("/@{}", me.handle));
        let settings = chat.api().url("/settings/account");
        let large = person_avatar(&me, 44., chat);
        div()
            .w_full()
            .flex()
            .flex_col()
            .gap(px(4.))
            .child(
                div()
                    .flex()
                    .gap(px(4.))
                    .child(
                        div()
                            .id("profile")
                            .flex()
                            .flex_1()
                            .min_w_0()
                            .items_center()
                            .gap(px(12.))
                            .rounded(px(10.))
                            .p(px(8.))
                            .cursor_pointer()
                            .hover(|this| this.bg(c.muted))
                            .on_click(cx.listener(move |this, _, _, cx| {
                                this.menu = false;
                                cx.open_url(&profile);
                                cx.notify();
                            }))
                            .child(large)
                            .child(
                                div()
                                    .min_w_0()
                                    .child(div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::SEMIBOLD).child(name(&me)))
                                    .child(div().truncate().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(format!("@{}", me.handle))),
                            ),
                    )
                    .child(
                        div()
                            .id("status")
                            .w(px(32.))
                            .flex()
                            .items_center()
                            .justify_center()
                            .rounded(px(10.))
                            .cursor_pointer()
                            .hover(|this| this.bg(c.muted))
                            .when(self.status_menu, |this| this.bg(c.muted))
                            .tooltip(tip(format!("Status: {}", status_label(shown))))
                            .on_click(cx.listener(|this, _, _, cx| {
                                this.status_menu = !this.status_menu;
                                cx.notify();
                            }))
                            .child(status_icon(shown, px(13.6), cx)),
                    ),
            )
            .when(self.status_menu, |this| this.child(self.status_options(cx)))
            .child(self.theme_switch(cx))
            .child(menu_row("settings", "settings", "Settings", false, cx).on_click(cx.listener(|this, _, _, cx| {
                this.menu = false;
                cx.emit(SidebarEvent::Settings);
                cx.notify();
            })))
            .child(menu_row("account", "user-round", "Account on the website", false, cx).on_click(cx.listener(move |this, _, _, cx| {
                this.menu = false;
                cx.open_url(&settings);
                cx.notify();
            })))
            .child(menu_row("sign-out", "log-out", "Sign out", true, cx).on_click(cx.listener(|this, _, _, cx| {
                this.menu = false;
                cx.emit(SidebarEvent::SignOut);
                cx.notify();
            })))
    }
}

impl Render for Sidebar {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let (me, status) = (chat.me.clone(), chat.shown_status());
        let small = avatar(&me, 34.).squircle().text(12.).status(Some(status), if c.dark { c.card } else { c.secondary });
        let festive = chat.christmas;
        let loading = chat.enrollment.is_none() && chat.enroll_error.is_empty();
        let pending_devices = match &chat.enrollment {
            Some(crate::dm::Enrollment::Ready { requests, .. }) => Some(requests.len()),
            _ => None,
        };
        let ready = pending_devices.is_some() && chat.preferences.as_ref().is_none_or(|preferences| preferences.enabled);
        let expanded = self.menu.then(|| self.account(cx).into_any_element());
        let account = div()
            .relative()
            .w_full()
            .flex()
            .items_center()
            .gap(px(10.))
            .child(small)
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .text_left()
                    .child(div().truncate().line_height(px(19.)).text_size(px(13.)).font_weight(FontWeight::SEMIBOLD).child(name(&me)))
                    .child(div().truncate().line_height(px(16.)).text_size(px(11.)).text_color(c.muted_foreground).child(status_label(status))),
            )
            .child(icon("chevrons-up-down", 14.).text_color(c.muted_foreground))
            .when(festive, |this| this.child(div().absolute().top_0().left_0().child(hat(px(34.)))));
        div()
            .size_full()
            .flex()
            .flex_col()
            .bg(if c.dark { c.card } else { c.secondary })
            .child(
                div()
                    .flex_shrink_0()
                    .flex()
                    .items_center()
                    .gap(px(10.))
                    .mx(px(12.))
                    .mt(px(12.))
                    .px(px(6.))
                    .h(px(48.))
                    .child(img("logo.png").size(px(30.)).rounded(px(9.)))
                    .child(div().flex_1().text_size(px(19.)).font_weight(FontWeight::SEMIBOLD).child("Chats"))
                    .children(self.call_badge(cx))
                    .when_some(pending_devices, |this, pending| {
                        this.child(
                            div()
                                .relative()
                                .child(icon_button("chat-devices", "monitor-smartphone", "Chat devices", 36., Look::Ghost, cx)
                                    .on_click(cx.listener(|_, _, _, cx| cx.emit(SidebarEvent::Devices))))
                                .when(pending > 0, |this| {
                                    this.child(div().absolute().top_0().right_0().child(count_label(pending as u32))
                                        .px(px(4.)).rounded_full().bg(c.primary).text_color(c.primary_foreground)
                                        .text_size(px(10.)).line_height(px(14.)))
                                }),
                        )
                    }),
            )
            .child(
                div()
                    .flex_1()
                    .min_h_0()
                    .flex()
                    .flex_col()
                    .child(
                        div()
                            .flex_1()
                            .min_h_0()
                            .when(ready, |this| this.child(self.list.clone()))
                            .when(loading, |this| this.child(list_skeleton(cx))),
                    )
                    .when_some(expanded, |this, expanded| {
                        this.child(
                            div()
                                .id("account-panel")
                                .flex_shrink_1()
                                .min_h_0()
                                .overflow_y_scroll()
                                .border_t_1()
                                .border_color(c.border)
                                .px(px(8.))
                                .py(px(8.))
                                .child(expanded),
                        )
                    }),
            )
            .child(
                div()
                    .flex_shrink_0()
                    .border_t_1()
                    .border_color(c.border)
                    .p(px(8.))
                    .child(
                        icon_only("account", account, "Account menu", cx)
                            .w_full()
                            .h(px(48.))
                            .px(px(8.))
                            .on_click(cx.listener(|this, _, _, cx| {
                                this.menu = !this.menu;
                                if !this.menu {
                                    this.status_menu = false;
                                }
                                cx.notify();
                            })),
                    ),
            )
    }
}
