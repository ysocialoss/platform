//! The navigation column with the account menu.

use gpui_kit::component::popover::Popover;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::Chat;
use super::kit::*;
use super::list::{badge_cycle, ringing_phone};
use super::theme::{self, GREEN_500, GREEN_600, colors};
use crate::store::ThemeChoice;
use crate::types::Status;

pub enum SidebarEvent {
    Messages,
    Settings,
    SignOut,
}

pub struct Sidebar {
    chat: Entity<Chat>,
    menu: bool,
    status_menu: bool,
    status_error: SharedString,
}

impl EventEmitter<SidebarEvent> for Sidebar {}

impl Sidebar {
    pub fn new(chat: Entity<Chat>, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        Self { chat, menu: false, status_menu: false, status_error: SharedString::default() }
    }

    fn badge(&self, cx: &App) -> Option<AnyElement> {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let unread = chat.unread.unread;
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
        let count = (unread > 0).then(|| edge(small_count(count_label(unread), cx)));
        match (count, call) {
            (Some(count), Some(call)) => Some(badge_cycle("messages-badges", count, call).into_any_element()),
            (count, call) => count.or(call).map(IntoElement::into_any_element),
        }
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
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let wide = window.viewport_size().width >= px(1024.);
        let chat = self.chat.read(cx);
        let (me, status) = (chat.me.clone(), chat.shown_status());
        let small = avatar(&me, 34.).text(12.).status(Some(status), c.background);
        let festive = chat.christmas;
        let view = cx.entity();
        let logo = if wide {
            img("wordmark.svg").w(px(124.)).h(px(46.8)).into_any_element()
        } else {
            img("logo.png").size(px(48.)).into_any_element()
        };
        div()
            .size_full()
            .flex()
            .flex_col()
            .p(px(if wide { 12. } else { 8. }))
            .child(div().py(px(4.)).px(px(if wide { 12. } else { 0. })).child(logo))
            .child(
                div()
                    .id("messages")
                    .mt(px(16.))
                    .flex()
                    .h(px(40.))
                    .w_full()
                    .items_center()
                    .gap(px(12.))
                    .px(px(if wide { 12. } else { 14. }))
                    .rounded(px(10.))
                    .bg(c.muted)
                    .font_weight(FontWeight::SEMIBOLD)
                    .cursor_pointer()
                    .on_click(cx.listener(|_, _, _, cx| cx.emit(SidebarEvent::Messages)))
                    .child(
                        div()
                            .relative()
                            .flex_shrink_0()
                            .child(icon("mail", 20.))
                            .children(self.badge(cx).map(|badge| div().absolute().top(px(-8.)).right(px(-10.)).child(badge))),
                    )
                    .when(wide, |this| this.child("Messages")),
            )
            .child(
                div().mt_auto().pt(px(24.)).flex().items_center().child(div().relative().child(
                    Popover::new("account-menu")
                        .anchor(Anchor::BottomLeft)
                        .offset(px(8.))
                        .open(self.menu)
                        .on_open_change(cx.listener(|this, open: &bool, _, cx| {
                            this.menu = *open;
                            this.status_menu &= *open;
                            cx.notify();
                        }))
                        .trigger(icon_only("account", small, "Account menu", cx))
                        .w(px(320.))
                        .p(px(8.))
                        .rounded(px(10.))
                        .content(move |_, _, cx| view.update(cx, |this, cx| this.account(cx).into_any_element())),
                )
                // Buttons cut off what sticks out of them, so the hat goes on top.
                .when(festive, |this| this.child(div().absolute().top(px(1.)).left(px(1.)).child(hat(px(34.)))))),
            )
    }
}
