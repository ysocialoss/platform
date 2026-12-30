//! The message field: multi-line text that suggests people after "@" and emoji after ":".

use gpui_kit::component::scroll::ScrollableElement as _;
use std::ops::Range;
use std::sync::LazyLock;
use std::time::Duration;

use gpui_kit::component::input::{Enter, Escape, IndentInline, InputEvent, MoveDown, MoveUp, Textarea, TextareaState};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use regex::Regex;
use serde::Deserialize;

use super::attempt;
use super::chat::Chat;
use super::emoji::{INDEX, shortcode_at};
use super::kit::{avatar, name};
use super::theme::{self, colors};
use crate::api::encode;
use crate::types::*;

pub enum MentionEvent {
    Change,
    /// Enter without Shift.
    Submit,
    /// Arrow up in an empty field.
    Up,
    Escape,
}

pub struct MentionInput {
    chat: Entity<Chat>,
    pub state: Entity<TextareaState>,
    /// People in the chat, offered before anyone the server suggests.
    pub people: Vec<User>,
    remote: Vec<User>,
    epoch: usize,
    active: usize,
    /// The caret and text for which the suggestions were closed.
    dismissed: Option<(usize, SharedString)>,
    scroll: ScrollHandle,
    enabled: bool,
}

impl EventEmitter<MentionEvent> for MentionInput {}

enum Offer {
    People(Range<usize>, Vec<User>),
    Emoji(Range<usize>, Vec<(String, String)>),
}

impl Offer {
    fn len(&self) -> usize {
        match self {
            Self::People(_, people) => people.len(),
            Self::Emoji(_, emoji) => emoji.len(),
        }
    }
}

/// The "@name" being typed at the caret.
fn mention_at(text: &str, caret: usize) -> Option<(Range<usize>, String)> {
    static TYPED: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"@([A-Za-z0-9_]{1,32})$").unwrap());
    let before = &text[..caret];
    let found = TYPED.captures(before)?;
    let whole = found.get(0)?;
    let joined = before[..whole.start()].chars().next_back().is_some_and(|c| c.is_alphanumeric() || "_@/.".contains(c));
    let inside = text[caret..].chars().next().is_some_and(|c| c.is_alphanumeric() || c == '_');
    (!joined && !inside).then(|| (whole.range(), found[1].to_lowercase()))
}

impl MentionInput {
    pub fn new(chat: Entity<Chat>, text: &str, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let text: SharedString = text.to_owned().into();
        let state = cx.new(|cx| TextareaState::new(window, cx).auto_grow(1, 7).default_value(text));
        cx.subscribe(&state, |this, _, event, cx| match event {
            InputEvent::Change => {
                this.active = 0;
                this.look_up(cx);
                cx.emit(MentionEvent::Change);
                cx.notify();
            }
            InputEvent::Focus | InputEvent::Blur => cx.notify(),
            _ => {}
        })
        .detach();
        cx.observe(&state, |_, _, cx| cx.notify()).detach();
        Self {
            chat,
            state,
            people: Vec::new(),
            remote: Vec::new(),
            epoch: 0,
            active: 0,
            dismissed: None,
            scroll: ScrollHandle::new(),
            enabled: true,
        }
    }

    pub fn text(&self, cx: &App) -> SharedString {
        self.state.read(cx).value()
    }

    pub fn set_text(&mut self, text: &str, window: &mut Window, cx: &mut Context<Self>) {
        let text = text.to_owned();
        self.state.update(cx, |state, cx| {
            let end = text.len();
            state.set_value(text, window, cx);
            state.set_selected_range(end..end, cx);
        });
        cx.notify();
    }

    pub fn focus(&self, window: &mut Window, cx: &mut Context<Self>) {
        self.state.update(cx, |state, cx| state.focus(window, cx));
    }

    pub fn is_focused(&self, window: &Window, cx: &App) -> bool {
        self.state.read(cx).presentation().focus_handle().is_focused(window)
    }

    pub fn set_enabled(&mut self, enabled: bool, placeholder: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.enabled = enabled;
        self.state.update(cx, |state, cx| {
            state.set_disabled(!enabled, cx);
            if state.presentation().placeholder().as_ref() != placeholder {
                state.set_placeholder(placeholder.to_owned(), window, cx);
            }
        });
    }

    fn look_up(&mut self, cx: &mut Context<Self>) {
        self.epoch += 1;
        let (epoch, state) = (self.epoch, self.state.read(cx));
        let Some((_, query)) = mention_at(&state.value(), state.cursor()) else {
            self.remote.clear();
            return;
        };
        let api = self.chat.read(cx).dm.api.clone();
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(Duration::from_millis(150)).await;
            let Ok(Some(work)) = this.update(cx, |this, cx| {
                (this.epoch == epoch).then(|| {
                    #[derive(Deserialize)]
                    struct Answer {
                        users: Vec<User>,
                    }
                    attempt(cx, async move { Ok(api.read::<Answer>(&format!("/api/profiles/suggestions?q={}", encode(&query))).await?.users) })
                })
            }) else {
                return;
            };
            let users = work.await.unwrap_or_default();
            let _ = this.update(cx, |this, cx| {
                if this.epoch == epoch {
                    this.remote = users;
                    this.active = 0;
                    cx.notify();
                }
            });
        })
        .detach();
    }

    fn offer(&self, window: &Window, cx: &App) -> Option<Offer> {
        if !self.enabled || !self.is_focused(window, cx) {
            return None;
        }
        let state = self.state.read(cx);
        let (text, caret) = (state.value(), state.cursor());
        if !state.selected_range().is_empty() || self.dismissed.as_ref() == Some(&(caret, text.clone())) {
            return None;
        }
        if let Some((range, query)) = mention_at(&text, caret) {
            let matches = |person: &&User| person.handle.to_lowercase().starts_with(&query) || person.display_name.to_lowercase().starts_with(&query);
            let mut people: Vec<User> = self.people.iter().filter(matches).cloned().collect();
            for user in &self.remote {
                if !people.iter().any(|person| person.id == user.id) {
                    people.push(user.clone());
                }
            }
            return (!people.is_empty()).then_some(Offer::People(range, people));
        }
        let (range, query) = shortcode_at(&text, caret)?;
        let found: Vec<_> = INDEX.suggest(&query).into_iter().map(|(entry, name)| (entry.emoji.clone(), name.to_owned())).collect();
        (!found.is_empty()).then_some(Offer::Emoji(range, found))
    }

    fn step(&mut self, by: isize, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let Some(count) = self.offer(window, cx).map(|offer| offer.len()) else { return false };
        self.active = (self.active.min(count - 1) as isize + by).rem_euclid(count as isize) as usize;
        self.scroll.scroll_to_item(self.active);
        cx.stop_propagation();
        cx.notify();
        true
    }

    fn choose(&mut self, index: usize, window: &mut Window, cx: &mut Context<Self>) -> bool {
        let text = self.text(cx);
        let (range, mut with) = match self.offer(window, cx) {
            Some(Offer::People(range, people)) => match people.get(index) {
                Some(person) => (range, format!("@{} ", person.handle)),
                None => return false,
            },
            Some(Offer::Emoji(range, emoji)) => match emoji.get(index) {
                Some((emoji, _)) => (range, emoji.clone()),
                None => return false,
            },
            None => return false,
        };
        if !with.ends_with(' ') && !text[range.end..].starts_with(char::is_whitespace) {
            with.push(' ');
        }
        self.state.update(cx, |state, cx| {
            state.set_selected_range(range, cx);
            state.replace(with, window, cx);
        });
        self.active = 0;
        self.epoch += 1;
        self.remote.clear();
        cx.emit(MentionEvent::Change);
        cx.notify();
        true
    }

    fn popup(&self, offer: &Offer, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let active = self.active.min(offer.len() - 1);
        let row = |index: usize, cx: &mut Context<Self>| {
            div()
                .id(("offer", index))
                .flex()
                .items_center()
                .rounded(px(10.))
                .text_size(px(14.))
                .line_height(px(20.))
                .cursor_pointer()
                .when(index == active, |this| this.bg(c.muted))
                .on_mouse_down(MouseButton::Left, cx.listener(move |this, _, window, cx| {
                    window.prevent_default();
                    cx.stop_propagation();
                    this.choose(index, window, cx);
                }))
                .on_mouse_move(cx.listener(move |this, _, _, cx| {
                    if this.active != index {
                        this.active = index;
                        cx.notify();
                    }
                }))
        };
        let (height, rows): (_, Vec<_>) = match offer {
            Offer::People(_, people) => (
                224.,
                people
                    .iter()
                    .enumerate()
                    .map(|(index, person)| {
                        let named = !person.display_name.trim().is_empty();
                        row(index, cx)
                            .gap(px(8.))
                            .px(px(8.))
                            .py(px(4.))
                            .child(avatar(person, 24.))
                            .when(named, |this| this.child(div().min_w_0().truncate().font_weight(FontWeight::MEDIUM).child(name(person))))
                            .child(div().flex_shrink_0().when(named, |this| this.text_size(px(12.)).text_color(c.muted_foreground)).child(format!("@{}", person.handle)))
                    })
                    .collect(),
            ),
            Offer::Emoji(_, emoji) => (
                192.,
                emoji
                    .iter()
                    .enumerate()
                    .map(|(index, (emoji, name))| {
                        row(index, cx)
                            .gap(px(12.))
                            .px(px(12.))
                            .py(px(6.))
                            .child(div().w(px(24.)).flex().justify_center().text_size(px(18.)).child(theme::emoji(emoji.clone())))
                            .child(div().min_w_0().truncate().child(format!(":{name}:")))
                    })
                    .collect(),
            ),
        };
        deferred(
            div()
                .id("offers")
                .absolute()
                .left_0()
                .right_0()
                .bottom_full()
                .mb(px(6.))
                .max_h(px(height))
                .overflow_y_scroll()
                .track_scroll(&self.scroll)
                .vertical_scrollbar(&self.scroll)
                .child(super::scroll::smooth_wheel(&self.scroll))
                .occlude()
                .rounded(px(14.))
                .border_1()
                .border_color(c.border)
                .bg(c.card)
                .shadow_lg()
                .p(px(4.))
                .children(rows),
        )
        .with_priority(1)
    }
}

impl Render for MentionInput {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let offer = self.offer(window, cx);
        div()
            .relative()
            .flex_1()
            .min_w_0()
            .capture_action(cx.listener(|this, _: &MoveUp, window, cx| {
                if !this.step(-1, window, cx) && this.text(cx).is_empty() {
                    cx.stop_propagation();
                    cx.emit(MentionEvent::Up);
                }
            }))
            .capture_action(cx.listener(|this, _: &MoveDown, window, cx| {
                this.step(1, window, cx);
            }))
            .capture_action(cx.listener(|this, _: &IndentInline, window, cx| {
                let active = this.active;
                if this.choose(active, window, cx) {
                    cx.stop_propagation();
                }
            }))
            .capture_action(cx.listener(|this, action: &Enter, window, cx| {
                if action.shift || this.state.read(cx).is_composing() {
                    return;
                }
                cx.stop_propagation();
                let active = this.active;
                if action.secondary || !this.choose(active, window, cx) {
                    cx.emit(MentionEvent::Submit);
                }
            }))
            .capture_action(cx.listener(|this, _: &Escape, window, cx| {
                if this.state.read(cx).is_composing() {
                    return;
                }
                cx.stop_propagation();
                if this.offer(window, cx).is_some() {
                    let state = this.state.read(cx);
                    this.dismissed = Some((state.cursor(), state.value()));
                    cx.notify();
                } else {
                    cx.emit(MentionEvent::Escape);
                }
            }))
            .child(Textarea::new(&self.state).appearance(false).bordered(false).text_size(px(14.)).line_height(px(20.)))
            .children(offer.map(|offer| self.popup(&offer, cx)))
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn finds_the_mention_being_typed() {
        assert_eq!(mention_at("hi @An", 6), Some((3..6, "an".into())));
        assert_eq!(mention_at("me@An", 5), None);
        assert_eq!(mention_at("@Anna", 3), None);
        assert_eq!(mention_at("@", 1), None);
    }
}
