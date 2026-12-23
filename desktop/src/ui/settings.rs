//! The settings that matter for chats and calls. The rest are on the website.

use gpui_kit::component::switch::Switch;
use gpui_kit::component::{Disableable as _, WindowExt as _};
use gpui_kit::*;

use super::attempt;
use super::call_kit::AudioMenu;
use super::chat::Chat;
use super::kit::*;
use super::theme::colors;

#[derive(Clone, Copy, PartialEq, Eq)]
enum Setting {
    ReadReceipts,
    HidePreviews,
}

struct Settings {
    chat: Entity<Chat>,
    input: Entity<AudioMenu>,
    output: Entity<AudioMenu>,
    saving: Option<Setting>,
    failed: Option<(Setting, SharedString)>,
}

pub fn open(chat: &Entity<Chat>, window: &mut Window, cx: &mut App) {
    let view = cx.new(|cx| {
        cx.observe(chat, |_, _, cx| cx.notify()).detach();
        Settings {
            chat: chat.clone(),
            input: cx.new(|cx| AudioMenu::new(chat.clone(), true, cx)),
            output: cx.new(|cx| AudioMenu::new(chat.clone(), false, cx)),
            saving: None,
            failed: None,
        }
    });
    window.open_dialog(cx, move |dialog, _, cx| styled_dialog(dialog, 480., cx).child(view.clone()));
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

    fn row(&self, setting: Setting, title: &'static str, text: &'static str, on: Option<bool>, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let error = self.failed.as_ref().filter(|(failed, _)| *failed == setting).map(|(_, error)| error.clone());
        div()
            .px(px(16.))
            .py(px(14.))
            .text_size(px(14.))
            .line_height(px(20.))
            .child(
                div()
                    .flex()
                    .items_center()
                    .justify_between()
                    .gap(px(16.))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(div().font_weight(FontWeight::MEDIUM).child(title))
                            .child(div().mt(px(2.)).text_color(c.muted_foreground).child(text)),
                    )
                    .child(
                        Switch::new(title)
                            .checked(on.unwrap_or_default())
                            .disabled(on.is_none() || self.saving == Some(setting))
                            .accessibility_label(title)
                            .on_change(cx.listener(move |this, on: &bool, _, cx| this.change(setting, *on, cx))),
                    ),
            )
            .children(error.map(|error| div().mt(px(8.)).text_color(c.destructive).child(error)))
    }
}

impl Render for Settings {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let receipts = chat.preferences.as_ref().map(|preferences| preferences.read_receipts);
        let hidden = chat.hide_previews;
        let account = chat.api().base().to_owned();
        let section = |title: &'static str| div().flex().flex_col().gap(px(8.)).child(div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::SEMIBOLD).child(title));
        let card = || div().rounded(px(14.)).border_1().border_color(c.border);
        let privacy = card()
            .child(self.row(
                Setting::ReadReceipts,
                "Read receipts",
                "Let people see when you’ve read their messages. If you turn this off, you won’t see theirs either.",
                receipts,
                cx,
            ))
            .child(div().border_t_1().border_color(c.border))
            .child(self.row(Setting::HidePreviews, "Hide message content", "Hide previews in the app and in push alerts on all your devices.", hidden, cx));
        div()
            .id("settings")
            .max_h(px(620.))
            .overflow_y_scroll()
            .flex()
            .flex_col()
            .gap(px(20.))
            .child(dialog_title("Settings"))
            .child(section("Messages").child(privacy))
            .child(
                section("Voice and sound").child(
                    card()
                        .p(px(8.))
                        .child(self.input.clone())
                        .child(div().mx(px(8.)).my(px(8.)).border_t_1().border_color(c.border))
                        .child(self.output.clone()),
                ),
            )
            .child(
                div()
                    .flex()
                    .items_center()
                    .justify_between()
                    .text_size(px(14.))
                    .line_height(px(20.))
                    .text_color(c.muted_foreground)
                    .child("Your profile and account are on the website.")
                    .child(button("website", "Open", Look::Outline, Dim::Sm, cx).on_click(move |_, _, cx| cx.open_url(&format!("{account}/settings/account")))),
            )
    }
}
