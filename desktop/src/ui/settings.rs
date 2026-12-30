//! The settings that matter for chats and calls. The rest are on the website.

use gpui_kit::component::switch::Switch;
use gpui_kit::component::{Disableable as _, WindowExt as _};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::attempt;
use super::call_kit::AudioMenu;
use super::chat::Chat;
use super::kit::*;
use super::theme::{self, colors};
use crate::store::ThemeChoice;

#[derive(Clone, Copy, PartialEq, Eq)]
enum Setting {
    ReadReceipts,
    HidePreviews,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Tab {
    Account,
    Appearance,
    Privacy,
    Voice,
}

impl Tab {
    fn label(self) -> &'static str {
        match self {
            Self::Account => "Account",
            Self::Appearance => "Appearance",
            Self::Privacy => "Privacy and safety",
            Self::Voice => "Voice and video",
        }
    }

    fn nav_id(self) -> &'static str {
        match self {
            Self::Account => "settings-tab-account",
            Self::Appearance => "settings-tab-appearance",
            Self::Privacy => "settings-tab-privacy",
            Self::Voice => "settings-tab-voice",
        }
    }

    fn scroll_id(self) -> &'static str {
        match self {
            Self::Account => "settings-scroll-account",
            Self::Appearance => "settings-scroll-appearance",
            Self::Privacy => "settings-scroll-privacy",
            Self::Voice => "settings-scroll-voice",
        }
    }

    fn content_id(self) -> &'static str {
        match self {
            Self::Account => "settings-account",
            Self::Appearance => "settings-appearance",
            Self::Privacy => "settings-privacy",
            Self::Voice => "settings-voice",
        }
    }
}

pub enum SettingsEvent {
    SignOut,
}

pub struct Settings {
    chat: Entity<Chat>,
    input: Entity<AudioMenu>,
    output: Entity<AudioMenu>,
    tab: Tab,
    saving: Option<Setting>,
    failed: Option<(Setting, SharedString)>,
}

impl EventEmitter<SettingsEvent> for Settings {}

pub fn open(chat: &Entity<Chat>, window: &mut Window, cx: &mut App) -> Entity<Settings> {
    let view = cx.new(|cx| {
        cx.observe(chat, |_, _, cx| cx.notify()).detach();
        Settings {
            chat: chat.clone(),
            input: cx.new(|cx| AudioMenu::new(chat.clone(), true, cx)),
            output: cx.new(|cx| AudioMenu::new(chat.clone(), false, cx)),
            tab: Tab::Appearance,
            saving: None,
            failed: None,
        }
    });
    let height = (window.viewport_size().height - px(64.)).min(px(704.)).max(px(420.));
    let shown = view.clone();
    window.open_dialog(cx, move |dialog, _, cx| {
        styled_dialog(dialog, 896., cx)
            .bg(colors(cx).background)
            .rounded(px(10.))
            .p_0()
            .gap_0()
            .close_button(false)
            .child(div().h(height).w_full().child(shown.clone()))
    });
    view
}

impl Settings {
    fn change(&mut self, setting: Setting, on: bool, cx: &mut Context<Self>) {
        self.saving = Some(setting);
        self.failed = None;
        cx.notify();
        let dm = self.chat.read(cx).dm.clone();
        let work = attempt(cx, async move {
            match setting {
                Setting::ReadReceipts => dm.set_read_receipts(on).await,
                Setting::HidePreviews => dm.set_hides_previews(on).await,
            }
        });
        cx.spawn(async move |this, cx| {
            let result = work.await;
            let _ = this.update(cx, |this, cx| {
                this.saving = None;
                match result {
                    Ok(()) => this.chat.update(cx, |chat, cx| {
                        match (setting, &mut chat.preferences) {
                            (Setting::HidePreviews, _) => chat.hide_previews = Some(on),
                            (Setting::ReadReceipts, Some(preferences)) => preferences.read_receipts = on,
                            _ => {}
                        }
                        cx.notify();
                    }),
                    Err(error) => this.failed = Some((setting, error.into())),
                }
                cx.notify();
            });
        })
        .detach();
    }

    fn row(
        &self,
        setting: Setting,
        title: &'static str,
        text: &'static str,
        on: Option<bool>,
        cx: &mut Context<Self>,
    ) -> Div {
        let c = colors(cx);
        let error = self.failed.as_ref().filter(|(failed, _)| *failed == setting).map(|(_, error)| error.clone());
        let saving = self.saving == Some(setting);
        div()
            .px(px(16.))
            .py(px(14.))
            .flex()
            .items_center()
            .gap(px(16.))
            .text_size(px(14.))
            .line_height(px(20.))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(div().font_weight(FontWeight::MEDIUM).child(title))
                    .child(div().mt(px(2.)).text_size(px(13.)).line_height(px(18.)).text_color(c.muted_foreground).child(text))
                    .when_some(error, |this, error| {
                        this.child(div().mt(px(6.)).text_size(px(13.)).line_height(px(18.)).text_color(c.destructive).child(error))
                    }),
            )
            .child(
                div()
                    .flex_shrink_0()
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .when(saving, |this| this.child(div().text_color(c.muted_foreground).child(spinner(14.))))
                    .child(
                        Switch::new(title)
                            .checked(on.unwrap_or_default())
                            .disabled(on.is_none() || saving)
                            .accessibility_label(title)
                            .on_change(cx.listener(move |this, on: &bool, _, cx| this.change(setting, *on, cx))),
                    ),
            )
    }

    fn nav_item(&self, tab: Tab, glyph: &'static str, cx: &mut Context<Self>) -> Stateful<Div> {
        let c = colors(cx);
        let active = self.tab == tab;
        let hover = if active { c.foreground.opacity(0.08) } else { c.foreground.opacity(0.05) };
        div()
            .id(tab.nav_id())
            .w_full()
            .h(px(36.))
            .flex()
            .items_center()
            .gap(px(10.))
            .px(px(10.))
            .rounded(px(6.))
            .text_size(px(14.))
            .line_height(px(20.))
            .font_weight(FontWeight::MEDIUM)
            .text_color(if active { c.foreground } else { c.muted_foreground })
            .cursor_pointer()
            .when(active, |this| this.bg(c.foreground.opacity(0.08)).text_color(c.foreground))
            .hover(move |this| this.bg(hover).text_color(c.foreground))
            .child(icon(glyph, 16.))
            .child(tab.label())
            .on_click(cx.listener(move |this, _, _, cx| {
                this.tab = tab;
                cx.notify();
            }))
    }

    fn footer(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let (me, festive) = {
            let chat = self.chat.read(cx);
            (chat.me.clone(), chat.christmas)
        };
        div()
            .flex_shrink_0()
            .flex()
            .items_center()
            .gap(px(10.))
            .border_t_1()
            .border_color(c.border)
            .p(px(12.))
            .child(avatar(&me, 32.).squircle().text(12.).hat(festive))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(div().truncate().text_size(px(13.)).line_height(px(17.)).font_weight(FontWeight::MEDIUM).child(name(&me)))
                    .child(div().truncate().text_size(px(11.)).line_height(px(14.)).text_color(c.muted_foreground).child(format!("@{}", me.handle))),
            )
            .child(
                div()
                    .id("settings-sign-out")
                    .size(px(32.))
                    .flex_shrink_0()
                    .flex()
                    .items_center()
                    .justify_center()
                    .rounded(px(6.))
                    .text_color(c.muted_foreground)
                    .cursor_pointer()
                    .hover(|this| this.bg(c.destructive.opacity(0.1)).text_color(c.destructive))
                    .tooltip(tip("Sign out"))
                    .child(icon("log-out", 16.))
                    .on_click(cx.listener(|_, _, window, cx| {
                        window.close_dialog(cx);
                        cx.emit(SettingsEvent::SignOut);
                    })),
            )
    }

    fn theme_switch(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let current = self.chat.read(cx).prefs.theme;
        let options = [(ThemeChoice::System, "System", "monitor"), (ThemeChoice::Light, "Light", "sun"), (ThemeChoice::Dark, "Dark", "moon")];
        div().flex().gap(px(4.)).rounded(px(8.)).bg(c.muted).p(px(4.)).children(options.map(|(choice, label, glyph)| {
            let selected = current == choice;
            div()
                .id(label)
                .flex_1()
                .h(px(32.))
                .flex()
                .items_center()
                .justify_center()
                .gap(px(8.))
                .rounded(px(6.))
                .border_1()
                .border_color(transparent_black())
                .text_size(px(12.5))
                .line_height(px(18.))
                .font_weight(FontWeight::MEDIUM)
                .text_color(c.muted_foreground)
                .cursor_pointer()
                .hover(|this| this.text_color(c.foreground))
                .when(selected, |this| this.bg(c.background).text_color(c.foreground).border_color(c.foreground.opacity(0.1)).shadow_sm())
                .child(icon(glyph, 14.))
                .child(label)
                .on_click(cx.listener(move |this, _, window, cx| {
                    theme::apply(choice, window.appearance(), cx);
                    this.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.theme = choice, cx));
                }))
        }))
    }

    fn account_page(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let (me, status, festive, profile_url, settings_url) = {
            let chat = self.chat.read(cx);
            (
                chat.me.clone(),
                chat.shown_status(),
                chat.christmas,
                chat.api().url(&format!("/@{}", chat.me.handle)),
                chat.api().url("/settings/account"),
            )
        };
        let profile = profile_url.clone();
        let settings = settings_url.clone();
        div()
            .flex()
            .flex_col()
            .gap(px(32.))
            .child(
                section("Profile", cx).child(
                    div()
                        .flex()
                        .items_center()
                        .gap(px(16.))
                        .px(px(16.))
                        .py(px(14.))
                        .child(
                            avatar(&me, 64.)
                                .squircle()
                                .text(22.)
                                .status(Some(status), if c.dark { c.card } else { c.secondary })
                                .hat(festive),
                        )
                        .child(
                            div()
                                .flex_1()
                                .min_w_0()
                                .child(div().truncate().text_size(px(18.)).line_height(px(24.)).font_weight(FontWeight::SEMIBOLD).child(name(&me)))
                                .child(
                                    div()
                                        .truncate()
                                        .text_size(px(13.))
                                        .line_height(px(18.))
                                        .text_color(c.muted_foreground)
                                        .child(format!("@{} · {}", me.handle, status_label(status))),
                                ),
                        ),
                ),
            )
            .child(
                section("Account", cx)
                    .child(
                        div()
                            .px(px(16.))
                            .text_size(px(14.))
                            .line_height(px(20.))
                            .text_color(c.muted_foreground)
                            .child("Update your profile picture, display name, handle, security, and account details on the ysocial website."),
                    )
                    .child(
                        div()
                            .flex()
                            .flex_wrap()
                            .items_center()
                            .gap(px(8.))
                            .px(px(16.))
                            .child(
                                button("account-profile", "View profile", Look::Outline, Dim::Normal, cx)
                                    .on_click(move |_, _, cx| cx.open_url(&profile)),
                            )
                            .child(
                                icon_label("account-settings", "external-link", "Account settings", Look::Primary, Dim::Normal, cx)
                                    .on_click(move |_, _, cx| cx.open_url(&settings)),
                            ),
                    ),
            )
    }

    fn appearance_page(&self, cx: &mut Context<Self>) -> Div {
        div().flex().flex_col().gap(px(32.)).child(section("Theme", cx).child(self.theme_switch(cx)))
    }

    fn privacy_page(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let (receipts, hidden) = {
            let chat = self.chat.read(cx);
            (chat.preferences.as_ref().map(|preferences| preferences.read_receipts), chat.hide_previews)
        };
        div().flex().flex_col().gap(px(32.)).child(
            section("Messages", cx)
                .child(self.row(
                    Setting::ReadReceipts,
                    "Read receipts",
                    "Let people see when you’ve read their messages. If you turn this off, you won’t see theirs either.",
                    receipts,
                    cx,
                ))
                .child(div().h(px(1.)).bg(c.border))
                .child(self.row(
                    Setting::HidePreviews,
                    "Hide message content",
                    "Hide previews in the app and in push alerts on all your devices.",
                    hidden,
                    cx,
                )),
        )
    }

    fn voice_page(&self, cx: &mut Context<Self>) -> Div {
        div()
            .flex()
            .flex_col()
            .gap(px(32.))
            .child(section("Input", cx).child(self.input.clone()))
            .child(section("Output", cx).child(self.output.clone()))
    }

    fn page(&self, cx: &mut Context<Self>) -> Div {
        match self.tab {
            Tab::Account => self.account_page(cx),
            Tab::Appearance => self.appearance_page(cx),
            Tab::Privacy => self.privacy_page(cx),
            Tab::Voice => self.voice_page(cx),
        }
    }
}

fn section(title: &'static str, cx: &App) -> Div {
    div().flex().flex_col().gap(px(10.)).child(
        div()
            .px(px(1.))
            .text_size(px(14.))
            .line_height(px(20.))
            .font_weight(FontWeight::SEMIBOLD)
            .text_color(colors(cx).foreground)
            .child(title),
    )
}

impl Render for Settings {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let side = theme::over(c.muted.opacity(0.4), c.background);
        let page = self.page(cx);
        div()
            .size_full()
            .flex()
            .overflow_hidden()
            .child(
                div()
                    .w(px(240.))
                    .h_full()
                    .flex_shrink_0()
                    .flex()
                    .flex_col()
                    .bg(side)
                    .border_r_1()
                    .border_color(c.border)
                    .child(
                        div()
                            .flex_shrink_0()
                            .h(px(56.))
                            .flex()
                            .items_center()
                            .border_b_1()
                            .border_color(c.border)
                            .px(px(20.))
                            .text_size(px(16.))
                            .line_height(px(22.))
                            .font_weight(FontWeight::SEMIBOLD)
                            .child("Settings"),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_h_0()
                            .flex()
                            .flex_col()
                            .gap(px(2.))
                            .p(px(12.))
                            .child(self.nav_item(Tab::Account, "user-round", cx))
                            .child(self.nav_item(Tab::Appearance, "palette", cx))
                            .child(self.nav_item(Tab::Privacy, "shield-check", cx))
                            .child(self.nav_item(Tab::Voice, "mic", cx)),
                    )
                    .child(self.footer(cx)),
            )
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .h_full()
                    .flex()
                    .flex_col()
                    .bg(c.background)
                    .child(
                        div()
                            .flex_shrink_0()
                            .h(px(56.))
                            .flex()
                            .items_center()
                            .justify_between()
                            .gap(px(12.))
                            .border_b_1()
                            .border_color(c.border)
                            .px(px(32.))
                            .child(
                                div()
                                    .truncate()
                                    .text_size(px(16.))
                                    .line_height(px(22.))
                                    .font_weight(FontWeight::SEMIBOLD)
                                    .child(self.tab.label()),
                            )
                            .child(
                                icon_button("settings-close", "x", "Close settings", 32., Look::Ghost, cx)
                                    .on_click(|_, window, cx| window.close_dialog(cx)),
                            ),
                    )
                    .child(
                        div().flex_1().min_h_0().child(
                            super::scroll::SmoothArea::new(
                                self.tab.scroll_id(),
                                div()
                                    .id(self.tab.content_id())
                                    .size_full()
                                    .child(
                                        div()
                                            .w_full()
                                            .max_w(px(672.))
                                            .mx_auto()
                                            .px(px(32.))
                                            .pt(px(28.))
                                            .pb(px(40.))
                                            .child(page),
                                    ),
                            ),
                        ),
                    ),
            )
    }
}
