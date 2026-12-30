//! "Share your screen": what to share where the system has no picker, then a preview before going live.

use std::time::Duration;

use gpui_kit::component::switch::Switch;
use gpui_kit::component::{Disableable as _, WindowExt as _};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::RUNTIME;
use super::chat::{Chat, PREVIEW};
use super::kit::*;
use super::theme::{self, colors};
use crate::screen::{self, QUALITIES, Quality, Target};
use crate::system_audio;

fn label(quality: Quality) -> String {
    if quality.height >= 720 { format!("{}p{}", quality.height, quality.fps) } else { format!("{}p", quality.height) }
}

fn source_name(target: Option<&Target>) -> String {
    match target {
        None => "Your screen".into(),
        Some(target) if target.window => target.title.clone(),
        Some(target) => format!("Entire screen ({})", target.title),
    }
}

struct GoLive {
    chat: Entity<Chat>,
    targets: Option<Vec<Target>>,
    quality: Quality,
    sound: bool,
    /// Nothing to see yet after a while.
    blank: bool,
    closing: bool,
}

pub fn open(chat: &Entity<Chat>, window: &mut Window, cx: &mut App) {
    let view = cx.new(|cx| {
        cx.observe_in(chat, window, |this: &mut GoLive, chat, window, cx| {
            let gone = chat.read(cx).pending.is_none() && this.targets.is_none();
            if (gone || !chat.read(cx).call_state.status.active()) && !std::mem::replace(&mut this.closing, true) {
                window.defer(cx, |window, cx| window.close_dialog(cx));
            }
            cx.notify();
        })
        .detach();
        cx.observe(&chat.read(cx).videos.clone(), |_, _, cx| cx.notify()).detach();
        cx.on_release(|this: &mut GoLive, cx| this.chat.update(cx, |chat, cx| chat.cancel_share(cx))).detach();
        let picking = chat.read(cx).pending.is_none();
        let view = GoLive {
            chat: chat.clone(),
            targets: picking.then(Vec::new),
            quality: screen::quality(Some(&chat.read(cx).prefs.share_quality)),
            sound: system_audio::supported(),
            blank: false,
            closing: false,
        };
        if picking {
            let work = RUNTIME.spawn_blocking(screen::targets);
            cx.spawn(async move |this, cx| {
                if let Ok(targets) = work.await {
                    let _ = this.update(cx, |this, cx| {
                        this.targets = Some(targets);
                        cx.notify();
                    });
                }
            })
            .detach();
        } else {
            view.watch(cx);
        }
        view
    });
    window.open_dialog(cx, move |dialog, _, cx| {
        let c = colors(cx);
        theme::color_emoji(dialog).w(px(448.)).p_0().gap_0().centered().rounded(px(14.)).bg(c.card).child(view.clone())
    });
}

impl GoLive {
    /// Says so when no picture has come after two seconds.
    fn watch(&self, cx: &mut Context<Self>) {
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(Duration::from_secs(2)).await;
            let _ = this.update(cx, |this, cx| {
                this.blank = true;
                cx.notify();
            });
        })
        .detach();
    }

    fn choices(&self, targets: &[Target], cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let rows = targets.iter().cloned().enumerate().map(|(index, target)| {
            div()
                .id(index)
                .flex()
                .items_center()
                .gap(px(12.))
                .rounded(px(10.))
                .px(px(10.))
                .py(px(8.))
                .cursor_pointer()
                .hover(|this| this.bg(c.muted))
                .child(icon(if target.window { "app-window" } else { "monitor" }, 16.).text_color(c.muted_foreground))
                .child(div().min_w_0().truncate().child(target.title.clone()))
                .on_click(cx.listener(move |this, _, _, cx| {
                    let target = target.clone();
                    this.targets = None;
                    this.chat.update(cx, |chat, cx| chat.pick(Some(target), cx));
                    this.watch(cx);
                    cx.notify();
                }))
        });
        let rows: Vec<_> = rows.collect();
        div().text_size(px(14.)).line_height(px(20.)).child(if rows.is_empty() {
            div().py(px(24.)).flex().justify_center().text_color(c.muted_foreground).child(spinner(20.)).into_any_element()
        } else {
            super::scroll::SmoothArea::new("share-targets", div().id("targets").max_h(px(360.)).flex().flex_col().gap(px(2.)).children(rows)).into_any_element()
        })
    }

    fn preview(&self, cx: &App) -> Div {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let picture = chat.videos.read(cx).frames.get(PREVIEW).cloned();
        let name = source_name(chat.pending.as_ref().and_then(|pending| pending.target.as_ref()));
        let blank = self.blank && picture.is_none();
        div()
            .relative()
            .w_full()
            .h(px(234.))
            .rounded(px(10.))
            .overflow_hidden()
            .bg(black())
            .children(picture.map(|picture| img(picture).size_full().rounded(px(10.)).object_fit(ObjectFit::Contain)))
            .when(blank, |this| {
                this.child(
                    div()
                        .absolute()
                        .inset_0()
                        .rounded(px(10.))
                        .bg(c.muted)
                        .flex()
                        .flex_col()
                        .items_center()
                        .justify_center()
                        .gap(px(8.))
                        .text_size(px(14.))
                        .text_color(c.muted_foreground)
                        .child(icon("monitor-up", 24.))
                        .child("Preview unavailable. Sharing still works."),
                )
            })
            .child(
                div().absolute().bottom(px(8.)).left(px(8.)).right(px(8.)).flex().child(
                    div()
                        .min_w_0()
                        .truncate()
                        .rounded(px(8.))
                        .bg(black().opacity(0.7))
                        .px(px(8.))
                        .py(px(2.))
                        .text_size(px(12.))
                        .line_height(px(16.))
                        .text_color(white())
                        .child(name),
                ),
            )
    }

    fn options(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let supported = system_audio::supported();
        let qualities = QUALITIES.map(|quality| {
            let chosen = quality == self.quality;
            div()
                .id(quality.id)
                .flex_1()
                .h(px(32.))
                .flex()
                .items_center()
                .justify_center()
                .rounded(px(8.))
                .border_1()
                .border_color(c.input)
                .text_size(px(12.8))
                .font_weight(FontWeight::MEDIUM)
                .cursor_pointer()
                .when(chosen, |this| this.bg(c.muted))
                .hover(|this| this.bg(c.muted))
                .tooltip(tip(format!("{}, up to {}", quality.hint, screen::format_bitrate(quality.bitrate))))
                .child(label(quality))
                .on_click(cx.listener(move |this, _, _, cx| {
                    this.quality = quality;
                    cx.notify();
                }))
        });
        let title = |text: &'static str| div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(text);
        div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .child(div().flex().flex_col().gap(px(8.)).child(title("Quality")).child(div().flex().gap(px(4.)).children(qualities)))
            .child(
                div()
                    .id("sound")
                    .flex()
                    .items_center()
                    .justify_between()
                    .gap(px(12.))
                    .child(title("Share audio"))
                    .child(Switch::new("audio").checked(self.sound).disabled(!supported).accessibility_label("Share audio").on_change(cx.listener(
                        |this, on: &bool, _, cx| {
                            this.sound = *on;
                            cx.notify();
                        },
                    )))
                    .when(!supported, |this| this.tooltip(tip("Sharing sound isn’t available on this system yet."))),
            )
    }
}

impl Render for GoLive {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let body = div().p(px(16.)).flex().flex_col().gap(px(16.)).child(dialog_title("Share your screen"));
        let ready = self.targets.is_none() && self.chat.read(cx).pending.as_ref().is_some_and(|pending| pending.picked);
        let body = match &self.targets {
            Some(targets) => body.child(self.choices(targets, cx)),
            None => body.child(self.preview(cx)).child(self.options(cx)),
        };
        div().child(body).child(
            dialog_footer(cx)
                .child(button("cancel", "Cancel", Look::Outline, Dim::Normal, cx).on_click(|_, window, cx| window.close_dialog(cx)))
                .when(self.targets.is_none(), |this| {
                    this.child(disabled(button("live", "Go Live", Look::Primary, Dim::Normal, cx), !ready).on_click(cx.listener(|this, _, _, cx| {
                        let (quality, sound) = (this.quality, this.sound);
                        this.chat.update(cx, |chat, cx| chat.go_live(quality, sound, cx));
                    })))
                }),
        )
    }
}
