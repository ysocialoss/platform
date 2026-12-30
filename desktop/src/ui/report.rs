//! Reporting a message to the moderators.

use gpui_kit::component::WindowExt as _;
use gpui_kit::component::checkbox::Checkbox;
use gpui_kit::component::input::{InputEvent, Textarea, TextareaState};
use gpui_kit::component::notification::Notification;
use gpui_kit::component::menu::{DropdownMenu as _, PopupMenuItem};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use reqwest::Method;
use serde::Deserialize;
use serde_json::json;

use super::chat::Chat;
use super::go_in;
use super::kit::*;
use super::theme::{color_emoji, colors};
use crate::api::Request;
use crate::dm::error_text;
use crate::payload::units;
use crate::types::*;

pub const MAX_CONTEXT: usize = 5;
const DETAILS: usize = 1000;
const ILLEGAL_DETAILS: usize = 30;

const REASONS: [(&str, &str, &str); 11] = [
    ("spam", "Spam", "Ads, scams, repetitive or misleading links"),
    ("harassment", "Harassment or bullying", "Targeting, threatening or intimidating someone"),
    ("hate", "Hate speech", "Attacks on people for who they are"),
    ("violence", "Violence or threats", "Threats, glorifying or inciting violence"),
    ("sexual", "Sexual content", "Nudity, sexual content or exploitation"),
    ("self_harm", "Self-harm or suicide", "Encouraging or depicting self-harm"),
    ("misinformation", "Misinformation", "False information that can cause harm"),
    ("impersonation", "Impersonation", "Pretending to be someone else"),
    ("ai_generated", "AI-generated content", "Text, images, audio or video made by AI, which is not allowed"),
    ("illegal", "Illegal content", "Content that breaks the law"),
    ("other", "Something else", "Tell us more below"),
];

const LAWS: [(&str, &str); 11] = [
    ("child_sexual_abuse", "Child sexual abuse material (§ 184b StGB)"),
    ("terrorism", "Terrorist content (§§ 89a, 129a StGB)"),
    ("threats", "Threats or calls for crimes (§§ 111, 241 StGB)"),
    ("incitement", "Incitement to hatred (§ 130 StGB)"),
    ("insult_defamation", "Insult or defamation (§§ 185 to 187 StGB)"),
    ("unconstitutional_symbols", "Symbols of unconstitutional organisations (§ 86a StGB)"),
    ("privacy_violation", "Violation of privacy or personal images (§ 201a StGB, GDPR)"),
    ("intellectual_property", "Copyright or trademark infringement"),
    ("fraud", "Fraud or scams (§ 263 StGB)"),
    ("youth_protection", "Content harmful to minors (JMStV)"),
    ("other", "Another law"),
];

struct Report {
    chat: Entity<Chat>,
    conversation: Id,
    handle: String,
    message: (Id, String),
    earlier: Vec<(Id, String)>,
    reason: Option<&'static str>,
    law: Option<&'static str>,
    details: Entity<TextareaState>,
    include: bool,
    good_faith: bool,
    sending: bool,
    error: SharedString,
}

impl Report {
    fn ready(&self, cx: &App) -> bool {
        let details = units(self.details.read(cx).value().trim());
        match self.reason {
            None => false,
            Some("other") => details > 0,
            Some("illegal") => details >= ILLEGAL_DETAILS && self.good_faith,
            Some(_) => true,
        }
    }

    fn send(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        #[derive(Deserialize)]
        struct Answer {
            status: String,
            reference: Option<String>,
        }
        if self.sending || !self.ready(cx) {
            return;
        }
        let earlier = if self.include { self.earlier.as_slice() } else { &[] };
        let messages: Vec<_> = earlier.iter().chain([&self.message]).map(|(id, text)| json!({ "id": id, "text": text })).collect();
        let mut body = json!({
            "reason": self.reason,
            "details": self.details.read(cx).value().trim(),
            "target": { "type": "message", "conversationId": self.conversation, "messageId": self.message.0, "messages": messages },
        });
        if self.reason == Some("illegal") {
            body["goodFaith"] = true.into();
            if let Some(law) = self.law {
                body["legalGround"] = law.into();
            }
        }
        self.sending = true;
        self.error = SharedString::default();
        let api = self.chat.read(cx).dm.api.clone();
        let work = async move { api.send::<Answer>(Request::new(Method::POST, "/api/reports").json(&body)).await };
        go_in(window, cx, work, |this, result, window, cx| {
            this.sending = false;
            match result {
                Ok(answer) => {
                    window.close_dialog(cx);
                    let title = if answer.status == "already_reported" { "You already reported this" } else { "Report received" };
                    let text = match answer.reference {
                        Some(reference) => format!(
                            "Reference {}. Moderators will review it and you'll see the outcome under Moderation notices.",
                            reference.chars().take(8).collect::<String>()
                        ),
                        None => "Thanks for helping keep ysocial safe. Moderators will review it.".into(),
                    };
                    window.push_notification(Notification::new().title(title).message(text), cx);
                }
                Err(error) => this.error = error_text(&error).into(),
            }
            cx.notify();
        });
        cx.notify();
    }

    fn reason_row(&self, index: usize, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let (value, label, hint) = REASONS[index];
        let chosen = self.reason == Some(value);
        div()
            .id(value)
            .flex()
            .items_start()
            .gap(px(12.))
            .rounded(px(10.))
            .px(px(8.))
            .py(px(8.))
            .cursor_pointer()
            .hover(|this| this.bg(c.muted))
            .when(chosen, |this| this.bg(c.muted))
            .child(
                div()
                    .mt(px(2.))
                    .size(px(16.))
                    .flex_shrink_0()
                    .flex()
                    .items_center()
                    .justify_center()
                    .rounded_full()
                    .border_1()
                    .border_color(if chosen { c.primary } else { c.input })
                    .when(chosen, |this| this.bg(c.primary).child(div().size(px(8.)).rounded_full().bg(c.primary_foreground))),
            )
            .child(
                div()
                    .min_w_0()
                    .child(div().text_size(px(14.)).line_height(px(17.5)).font_weight(FontWeight::MEDIUM).child(label))
                    .child(div().text_size(px(12.)).line_height(px(15.)).text_color(c.muted_foreground).child(hint)),
            )
            .on_click(cx.listener(move |this, _, window, cx| {
                this.reason = Some(value);
                let hint = if value == "illegal" { format!("Explain why, at least {ILLEGAL_DETAILS} characters") } else { "Anything moderators should know".into() };
                this.details.update(cx, |details, cx| details.set_placeholder(hint, window, cx));
                cx.notify();
            }))
            .into_any_element()
    }
}

impl Render for Report {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let illegal = self.reason == Some("illegal");
        let optional = || div().font_weight(FontWeight::NORMAL).text_color(c.muted_foreground).child("(optional)");
        let label = |text: &'static str| div().flex().gap(px(4.)).text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(text);
        let count = self.earlier.len();
        let reasons: Vec<_> = (0..REASONS.len()).map(|index| self.reason_row(index, cx)).collect();
        let shared = match count {
            0 => String::new(),
            _ if !self.include => String::new(),
            1 => " and the message before it".into(),
            count => format!(" and the {count} messages before it"),
        };
        let view = cx.entity();
        let form = div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .child(
                div().flex().flex_col().gap(px(8.)).child(dialog_title("Report message")).child(
                    div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(
                        "Why are you reporting this? Your report is private: the person you report won't see who sent it.",
                    ),
                ),
            )
            .child(div().flex().flex_col().children(reasons))
            .when(illegal, |this| {
                let chosen = LAWS.iter().find(|(value, _)| Some(*value) == self.law).map_or("Not sure", |(_, label)| label);
                this.child(
                    div().flex().flex_col().gap(px(6.)).child(label("Which law does it break?").child(optional())).child(
                        icon_label("law", "chevron-down", chosen, Look::Outline, Dim::Normal, cx).w_full().dropdown_menu_with_anchor(Anchor::BottomLeft, move |menu, _, _| {
                            let options = std::iter::once((None, "Not sure")).chain(LAWS.iter().map(|(value, label)| (Some(*value), *label)));
                            options.fold(menu, |menu, (value, label)| {
                                let view = view.clone();
                                menu.item(PopupMenuItem::new(label).on_click(move |_, _, cx| {
                                    view.update(cx, |this, cx| {
                                        this.law = value;
                                        cx.notify();
                                    });
                                }))
                            })
                        }),
                    ),
                )
            })
            .child(
                div()
                    .flex()
                    .flex_col()
                    .gap(px(6.))
                    .child(label(if illegal { "Why is this illegal?" } else { "Details" }).when(!illegal && self.reason != Some("other"), |this| this.child(optional())))
                    .child(Textarea::new(&self.details).h(px(80.)).text_size(px(14.)).rounded(px(10.)).border_color(c.input)),
            )
            .when(illegal, |this| {
                this.child(
                    Checkbox::new("good-faith")
                        .checked(self.good_faith)
                        .text_size(px(12.))
                        .label("I believe in good faith that the information in this report is accurate and complete.")
                        .on_change(cx.listener(|this, checked, _, cx| {
                            this.good_faith = *checked;
                            cx.notify();
                        })),
                )
            })
            .child(
                div()
                    .flex()
                    .flex_col()
                    .gap(px(10.))
                    .rounded(px(10.))
                    .border_1()
                    .border_color(rgba(0xf59e0b66))
                    .bg(rgba(0xf59e0b1a))
                    .p(px(12.))
                    .text_size(px(14.))
                    .line_height(px(20.))
                    .child(
                        div()
                            .flex()
                            .items_start()
                            .gap(px(8.))
                            .font_weight(FontWeight::MEDIUM)
                            .child(div().mt(px(2.)).child(icon("lock-open", 16.).text_color(rgb(if c.dark { 0xfbbf24 } else { 0xd97706 }))))
                            .child(div().flex_1().min_w_0().child("This message will be decrypted and sent to moderators")),
                    )
                    .child(div().text_size(px(12.)).line_height(px(19.5)).text_color(c.muted_foreground).child(format!(
                        "Chats are end-to-end encrypted, so moderators can't read them on their own. Reporting sends a readable copy of the reported message from @{}{shared} to the ysocial moderation team. Nothing else in this chat is shared.",
                        self.handle
                    )))
                    .when(count > 0, |this| {
                        let text = if count == 1 { "Include the previous message for context".to_owned() } else { format!("Include the previous {count} messages for context") };
                        this.child(Checkbox::new("context").checked(self.include).text_size(px(12.)).label(text).on_change(cx.listener(|this, checked, _, cx| {
                            this.include = *checked;
                            cx.notify();
                        })))
                    }),
            )
            .when(!self.error.is_empty(), |this| this.child(div().text_size(px(14.)).text_color(c.destructive).child(self.error.clone())));
        let send = if self.sending { "Sending…" } else { "Send report" };
        super::scroll::SmoothArea::new("report-scroll", div()
            .id("report")
            .max_h(window.viewport_size().height * 0.9)
            .child(div().p(px(16.)).child(form))
            .child(
                dialog_footer(cx)
                    .child(disabled(button("cancel", "Cancel", Look::Outline, Dim::Normal, cx), self.sending).on_click(|_, window, cx| window.close_dialog(cx)))
                    .child(
                        disabled(icon_label("send", "flag", send, Look::Destructive, Dim::Normal, cx), self.sending || !self.ready(cx))
                            .on_click(cx.listener(|this, _, window, cx| this.send(window, cx))),
                    ),
            ))
    }
}

/// `earlier` holds the messages before the reported one, oldest first.
pub fn open(chat: &Entity<Chat>, conversation: &str, message: (Id, String), earlier: Vec<(Id, String)>, handle: &str, window: &mut Window, cx: &mut App) {
    let details = cx.new(|cx| TextareaState::new(window, cx).placeholder("Anything moderators should know"));
    let view = cx.new(|cx| {
        cx.subscribe_in(&details, window, |_, details, _: &InputEvent, window, cx| {
            let text = details.read(cx).value();
            if text.chars().count() > DETAILS {
                let kept: String = text.chars().take(DETAILS).collect();
                details.update(cx, |details, cx| details.set_value(kept, window, cx));
            }
            cx.notify();
        })
        .detach();
        Report {
            chat: chat.clone(),
            conversation: conversation.to_owned(),
            handle: handle.to_owned(),
            message,
            earlier,
            reason: None,
            law: None,
            details,
            include: true,
            good_faith: false,
            sending: false,
            error: SharedString::default(),
        }
    });
    window.open_dialog(cx, move |dialog, _, cx| {
        let c = colors(cx);
        color_emoji(dialog).w(px(448.)).p_0().gap_0().centered().rounded(px(14.)).bg(c.card).child(view.clone())
    });
}
