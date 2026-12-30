//! Search inside one conversation. The server can't read messages, so this device reads and indexes them.

use std::ops::Range;
use std::rc::Rc;

use chrono::{DateTime, Local};
use gpui_kit::component::input::{Input, InputEvent, InputState};
use gpui_kit::component::menu::{DropdownMenu as _, PopupMenuItem};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use unicode_normalization::UnicodeNormalization as _;
use unicode_normalization::char::is_combining_mark;

use super::chat::{Chat, Notice};
use super::go;
use super::kit::*;
use super::row::medium_time;
use super::theme::colors;
use crate::api::Error;
use crate::crypto::LocalDevice;
use crate::dm::{Context as DmContext, Cursor, Dm};
use crate::live::Event;
use crate::types::*;

const PAGES: usize = 50;
const HITS: usize = 60;
const SHOWN: usize = 160;
const BEFORE: usize = 32;

#[derive(Clone, Copy, PartialEq, Eq)]
enum Sender {
    Anyone,
    Me,
    Them,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Has {
    Any,
    Link,
    Poll,
    Voice,
    Gif,
    File,
}

const CONTENT: [(Has, &str); 6] =
    [(Has::Any, "Anything"), (Has::Link, "Links"), (Has::Poll, "Polls"), (Has::Voice, "Voice messages"), (Has::Gif, "GIFs"), (Has::File, "Files")];

struct Entry {
    id: Id,
    sender: Id,
    time: DateTime<Local>,
    /// The text, and for each character how it is written when letters are compared.
    text: Vec<char>,
    folded: Vec<char>,
    /// Which character of `text` each folded one came from.
    origin: Vec<usize>,
    has: Has,
}

pub enum SearchEvent {
    Pick(Id),
    Close,
}

pub struct ThreadSearch {
    chat: Entity<Chat>,
    context: Rc<DmContext>,
    input: Entity<InputState>,
    sender: Sender,
    has: Has,
    showing: bool,
    index: Option<Vec<Entry>>,
    building: bool,
    stale: bool,
    failed: bool,
}

impl EventEmitter<SearchEvent> for ThreadSearch {}

/// Lowercase without accents, remembering where each letter came from.
fn fold(text: &[char]) -> (Vec<char>, Vec<usize>) {
    let mut folded = Vec::new();
    let mut origin = Vec::new();
    for (index, char) in text.iter().enumerate() {
        for plain in std::iter::once(*char).nfkd().filter(|char| !is_combining_mark(*char)).flat_map(char::to_lowercase) {
            folded.push(plain);
            origin.push(index);
        }
    }
    (folded, origin)
}

fn find(text: &[char], term: &[char], from: usize) -> Option<usize> {
    text.get(from..)?.windows(term.len()).position(|window| window == term).map(|at| at + from)
}

impl Entry {
    fn new(id: Id, sender: Id, time: DateTime<Local>, text: &str, has: Has) -> Self {
        let text: Vec<char> = text.chars().collect();
        let (folded, origin) = fold(&text);
        Self { id, sender, time, text, folded, origin, has }
    }

    /// Where the first of the terms is, if all of them are here.
    fn matches(&self, terms: &[Vec<char>]) -> Option<usize> {
        let mut first = usize::MAX;
        for term in terms {
            first = first.min(find(&self.folded, term, 0)?);
        }
        Some(if first == usize::MAX { 0 } else { self.origin[first] })
    }

    /// The text around a match, with the ranges to highlight.
    fn excerpt(&self, at: usize, terms: &[Vec<char>]) -> (String, Vec<Range<usize>>) {
        let start = at.saturating_sub(BEFORE);
        let end = (start + SHOWN).min(self.text.len());
        let mut marked = vec![false; self.text.len()];
        for term in terms {
            let mut from = 0;
            while let Some(found) = find(&self.folded, term, from) {
                from = found + term.len();
                marked[self.origin[found]..=self.origin[from - 1]].fill(true);
            }
        }
        let mut out = String::from(if start > 0 { "…" } else { "" });
        let mut ranges: Vec<Range<usize>> = Vec::new();
        let mut space = false;
        for index in start..end {
            let char = if self.text[index].is_whitespace() { ' ' } else { self.text[index] };
            if char == ' ' && std::mem::replace(&mut space, true) {
                continue;
            }
            space = char == ' ';
            let begin = out.len();
            out.push(char);
            if marked[index] {
                match ranges.last_mut().filter(|range| range.end == begin) {
                    Some(range) => range.end = out.len(),
                    None => ranges.push(begin..out.len()),
                }
            }
        }
        (out, ranges)
    }
}

async fn read_all(dm: Dm, id: Id, device: LocalDevice) -> Result<Vec<Entry>, Error> {
    let (context, mut page) = tokio::try_join!(dm.context(&id, &device), dm.messages(&id, &device, None))?;
    let mut entries = Vec::new();
    for count in 1.. {
        let before = page.messages.first().map(|message| message.sequence);
        for message in dm.decrypt(&id, &device, &context, page.messages).await {
            let Some(content) = &message.content else { continue };
            let text = content.label();
            if text.is_empty() {
                continue;
            }
            let lower = content.text.to_lowercase();
            let has = match content {
                content if content.poll.is_some() => Has::Poll,
                content if content.voice.is_some() => Has::Voice,
                content if content.file.is_some() => Has::File,
                content if content.gif.is_some() => Has::Gif,
                _ if lower.contains("http://") || lower.contains("https://") => Has::Link,
                _ => Has::Any,
            };
            entries.push(Entry::new(message.id, message.sender_id, message.created_at, &text, has));
        }
        match before.filter(|_| page.more && count < PAGES) {
            Some(before) => page = dm.messages(&id, &device, Some(Cursor::Before(before))).await?,
            None => break,
        }
    }
    entries.sort_by_key(|entry| std::cmp::Reverse(entry.time));
    Ok(entries)
}

impl ThreadSearch {
    pub fn new(chat: Entity<Chat>, context: Rc<DmContext>, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let placeholder = match context.kind {
            Kind::Group => "Search this group".to_owned(),
            Kind::Direct => format!("Search messages with {}", context.peer.name()),
        };
        let input = cx.new(|cx| InputState::new(window, cx).placeholder(placeholder));
        cx.subscribe(&input, |this, _, event, cx| {
            if matches!(event, InputEvent::Change | InputEvent::Focus) {
                this.showing = true;
                this.build(cx);
                cx.notify();
            }
        })
        .detach();
        cx.subscribe(&chat, |this, _, notice, cx| {
            if let Notice::Live(Event::Conversation { id, read: None, receipts: None, .. }) = notice
                && *id == this.context.id
            {
                this.stale = true;
                this.build(cx);
            }
        })
        .detach();
        input.update(cx, |input, cx| input.focus(window, cx));
        Self { chat, context, input, sender: Sender::Anyone, has: Has::Any, showing: true, index: None, building: false, stale: false, failed: false }
    }

    fn active(&self, cx: &App) -> bool {
        self.filtered() || !self.input.read(cx).value().trim().is_empty()
    }

    fn filtered(&self) -> bool {
        self.sender != Sender::Anyone || self.has != Has::Any
    }

    fn build(&mut self, cx: &mut Context<Self>) {
        if self.building || !self.active(cx) || (self.index.is_some() && !self.stale) {
            return;
        }
        let chat = self.chat.read(cx);
        let Some(device) = chat.device.as_deref().cloned() else { return };
        self.building = true;
        self.stale = false;
        self.failed = false;
        go(cx, read_all(chat.dm.clone(), self.context.id.clone(), device), |this, result, cx| {
            this.building = false;
            match result {
                Ok(entries) => this.index = Some(entries),
                Err(_) => this.failed = true,
            }
            if !this.failed {
                this.build(cx);
            }
            cx.notify();
        });
    }

    fn filter(&mut self, sender: Sender, has: Has, cx: &mut Context<Self>) {
        self.sender = sender;
        self.has = has;
        self.showing = true;
        self.build(cx);
        cx.notify();
    }

    fn results(&self, terms: &[Vec<char>], cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let me = self.chat.read(cx).me.id.clone();
        let hits: Vec<_> = self
            .index
            .iter()
            .flatten()
            .filter(|entry| match self.sender {
                Sender::Anyone => true,
                Sender::Me => entry.sender == me,
                Sender::Them => entry.sender != me,
            })
            .filter(|entry| self.has == Has::Any || entry.has == self.has)
            .filter_map(|entry| Some((entry, entry.matches(terms)?)))
            .take(HITS)
            .collect();
        if hits.is_empty() {
            return div()
                .flex()
                .items_center()
                .justify_center()
                .gap(px(8.))
                .px(px(12.))
                .py(px(24.))
                .text_size(px(14.))
                .text_color(c.muted_foreground)
                .child(icon("search-x", 16.))
                .child("No messages match.")
                .into_any_element();
        }
        let chat = self.chat.read(cx);
        let mut rows = Vec::new();
        for (index, (entry, at)) in hits.into_iter().enumerate() {
            let author = self.context.person(&entry.sender).cloned().unwrap_or_default();
            let (text, ranges) = entry.excerpt(at, terms);
            let mark = HighlightStyle { background_color: Some(c.primary.opacity(0.2)), color: Some(c.foreground), font_weight: Some(FontWeight::MEDIUM), ..Default::default() };
            let id = entry.id.clone();
            rows.push(
                div()
                    .id(("hit", index))
                    .flex()
                    .items_start()
                    .gap(px(12.))
                    .rounded(px(10.))
                    .px(px(10.))
                    .py(px(8.))
                    .cursor_pointer()
                    .hover(|this| this.bg(c.muted))
                    .child(div().mt(px(2.)).child(person_avatar(&author, 32., chat)))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(
                                div()
                                    .flex()
                                    .items_baseline()
                                    .justify_between()
                                    .gap(px(8.))
                                    .child(div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(name(&author)))
                                    .child(div().flex_shrink_0().text_size(px(10.4)).text_color(c.muted_foreground).child(medium_time(&entry.time))),
                            )
                            .child(
                                div()
                                    .line_clamp(2)
                                    .text_size(px(12.))
                                    .line_height(px(19.5))
                                    .text_color(c.muted_foreground)
                                    .child(StyledText::new(text).with_highlights(ranges.into_iter().map(|range| (range, mark)))),
                            ),
                    )
                    .on_click(cx.listener(move |this, _, _, cx| {
                        this.showing = false;
                        cx.emit(SearchEvent::Pick(id.clone()));
                        cx.notify();
                    })),
            );
        }
        div().children(rows).into_any_element()
    }

    fn filters(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let view = cx.entity();
        let (sender, has) = (self.sender, self.has);
        let them = if self.context.kind == Kind::Group { "Others".to_owned() } else { self.context.peer.name().to_owned() };
        let senders = [(Sender::Anyone, "Anyone".to_owned()), (Sender::Me, format!("{} (you)", self.chat.read(cx).me.name())), (Sender::Them, them)];
        div()
            .relative()
            .flex_shrink_0()
            .child(icon_button("filter", "sliders-horizontal", "Filter results", 36., Look::Ghost, cx).dropdown_menu_with_anchor(Anchor::TopRight, move |menu, _, _| {
                let mut menu = menu.min_w(px(208.)).label("From");
                for (value, label) in senders.clone() {
                    let view = view.clone();
                    menu = menu.item(PopupMenuItem::new(label).checked(value == sender).on_click(move |_, _, cx| view.update(cx, |this, cx| this.filter(value, this.has, cx))));
                }
                menu = menu.separator().label("Contains");
                for (value, label) in CONTENT {
                    let view = view.clone();
                    menu = menu.item(PopupMenuItem::new(label).checked(value == has).on_click(move |_, _, cx| view.update(cx, |this, cx| this.filter(this.sender, value, cx))));
                }
                menu
            }))
            .when(self.filtered(), |this| this.child(div().absolute().top(px(6.)).right(px(6.)).size(px(8.)).rounded_full().bg(c.primary)))
    }
}

impl Render for ThreadSearch {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let query = self.input.read(cx).value();
        let terms: Vec<Vec<char>> = query.split_whitespace().map(|term| fold(&term.chars().collect::<Vec<_>>()).0).filter(|term| !term.is_empty()).collect();
        let focused = self.input.read(cx).focus_handle(cx).is_focused(window);
        let ready = self.active(cx) && self.showing && (self.failed || self.index.is_some());
        let results = ready.then(|| {
            let panel = super::scroll::SmoothArea::new("search-results", div()
                .absolute()
                .left_0()
                .right_0()
                .top_full()
                .max_h(px(320.))
                .border_b_1()
                .border_color(c.border)
                .bg(c.background)
                .shadow_md()
                .occlude()
                .id("results")
                .child(div().p(px(6.)).child(if self.failed {
                    div()
                        .flex()
                        .items_center()
                        .justify_between()
                        .gap(px(8.))
                        .px(px(8.))
                        .py(px(4.))
                        .text_size(px(14.))
                        .child("Couldn’t search this conversation.")
                        .child(button("retry", "Retry search", Look::Ghost, Dim::Sm, cx).on_click(cx.listener(|this, _, _, cx| {
                            this.failed = false;
                            this.stale = true;
                            this.build(cx);
                            cx.notify();
                        })))
                        .into_any_element()
                } else {
                    self.results(&terms, cx)
                })));
            // The messages come after this in the window, and would be drawn over it.
            deferred(panel)
        });
        div()
            .relative()
            .flex_shrink_0()
            .border_b_1()
            .border_color(c.border)
            .on_key_down(cx.listener(|_, event: &KeyDownEvent, _, cx| {
                if event.keystroke.key == "escape" {
                    cx.stop_propagation();
                    cx.emit(SearchEvent::Close);
                }
            }))
            .child(
                div()
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .px(px(12.))
                    .py(px(8.))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .h(px(36.))
                            .flex()
                            .items_center()
                            .gap(px(8.))
                            .rounded(px(10.))
                            .border_1()
                            .border_color(if focused { c.ring } else { c.input })
                            .bg(c.background)
                            .pl(px(10.))
                            .pr(px(4.))
                            .child(icon("search", 16.).text_color(c.muted_foreground))
                            .child(div().flex_1().min_w_0().child(Input::new(&self.input).appearance(false).text_size(px(14.)).px_0()))
                            .when(self.building, |this| this.child(div().text_color(c.muted_foreground).child(spinner(14.))))
                            .when(!query.is_empty(), |this| {
                                this.child(icon_button("clear", "x", "Clear search", 24., Look::Ghost, cx).on_click(cx.listener(|this, _, window, cx| {
                                    this.input.update(cx, |input, cx| {
                                        input.set_value("", window, cx);
                                        input.focus(window, cx);
                                    });
                                    cx.notify();
                                })))
                            }),
                    )
                    .child(self.filters(cx))
                    .child(icon_button("close", "x", "Close search", 36., Look::Ghost, cx).on_click(cx.listener(|_, _, _, cx| cx.emit(SearchEvent::Close)))),
            )
            .children(results.map(|results| deferred(results).with_priority(1)))
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    fn terms(text: &str) -> Vec<Vec<char>> {
        text.split_whitespace().map(|term| fold(&term.chars().collect::<Vec<_>>()).0).collect()
    }

    #[test]
    fn finds_words_without_accents_or_case() {
        let entry = Entry::new("1".into(), "a".into(), Local::now(), "Ein CAFÉ\nim  Grünen, café", Has::Any);
        assert_eq!(entry.matches(&terms("cafe")), Some(4));
        assert_eq!(entry.matches(&terms("grünen ein")), Some(0));
        assert_eq!(entry.matches(&terms("tee cafe")), None);
        assert_eq!(entry.matches(&[]), Some(0));
        let (text, ranges) = entry.excerpt(4, &terms("cafe"));
        assert_eq!(text, "Ein CAFÉ im Grünen, café");
        assert_eq!(ranges.iter().map(|range| &text[range.clone()]).collect::<Vec<_>>(), ["CAFÉ", "café"]);
    }

    #[test]
    fn excerpts_start_close_to_the_match() {
        let entry = Entry::new("1".into(), "a".into(), Local::now(), &format!("{}needle", "x".repeat(200)), Has::Any);
        let (text, _) = entry.excerpt(200, &terms("needle"));
        assert_eq!(text, format!("…{}needle", "x".repeat(32)));
    }
}
