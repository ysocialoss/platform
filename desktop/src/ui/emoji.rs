//! Emoji names, search and the picker.

use std::collections::HashMap;
use std::ops::Range;
use std::rc::Rc;
use std::sync::LazyLock;

use gpui_kit::component::input::{Input, InputEvent, InputState, MoveDown, MoveLeft, MoveRight, MoveUp};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use regex::Regex;

use super::kit::{icon, tip};
use super::theme::{self, colors};

pub struct Emoji {
    pub emoji: String,
    names: Vec<String>,
    keywords: Vec<String>,
    group: u8,
}

impl Emoji {
    pub fn label(&self) -> String {
        self.names[0].replace('_', " ")
    }
}

pub struct Index {
    pub entries: Vec<Emoji>,
    by_name: HashMap<String, usize>,
    by_emoji: HashMap<String, usize>,
}

const SHORTEST_QUERY: usize = 2;
const SUGGESTIONS: usize = 40;

pub static INDEX: LazyLock<Index> = LazyLock::new(|| {
    type Row = (String, Vec<String>, Vec<String>);
    let groups: Vec<(u8, Vec<Row>)> =
        serde_json::from_str(include_str!("../../../web/src/lib/emoji-data.json")).expect("the bundled emoji list is valid");
    let mut index = Index { entries: Vec::new(), by_name: HashMap::new(), by_emoji: HashMap::new() };
    for (group, rows) in groups {
        for (emoji, names, keywords) in rows {
            let at = index.entries.len();
            for name in &names {
                index.by_name.entry(name.clone()).or_insert(at);
            }
            index.by_emoji.insert(emoji.clone(), at);
            index.entries.push(Emoji { emoji, names, keywords, group });
        }
    }
    index
});

const fn in_name(byte: u8) -> bool {
    matches!(byte, b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' | b'_' | b'+' | b'-')
}

impl Index {
    pub fn name_of(&self, emoji: &str) -> Option<String> {
        self.by_emoji.get(emoji).map(|at| self.entries[*at].label())
    }

    /// Turns `:tada:` into the emoji it names.
    pub fn render(&self, text: &str) -> String {
        static TOKEN: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i):([a-z0-9_+-]{1,32}):").unwrap());
        let mut out = String::with_capacity(text.len());
        let mut at = 0;
        while let Some(found) = TOKEN.captures_at(text, at) {
            let whole = found.get(0).unwrap();
            let clear = !text[..whole.start()].ends_with(|c: char| c.is_ascii_digit());
            let known = self.by_name.get(&found[1].to_ascii_lowercase()).filter(|_| clear);
            // An unknown name may end in the colon that starts the next one.
            let end = if known.is_some() { whole.end() } else { whole.end() - 1 };
            out.push_str(&text[at..whole.start()]);
            match known {
                Some(entry) => out.push_str(&self.entries[*entry].emoji),
                None => out.push_str(&text[whole.start()..end]),
            }
            at = end;
        }
        out.push_str(&text[at..]);
        out
    }

    /// Emoji matching `query`, best first, with the name that matched.
    pub fn search(&self, query: &str, limit: usize) -> Vec<(&Emoji, &str)> {
        let needle = query.to_lowercase();
        let score = |entry: &Emoji| {
            let by_name = entry.names.iter().filter_map(|name| {
                if *name == needle {
                    Some(0)
                } else if name.starts_with(&needle) {
                    Some(1)
                } else if name.split(['_', '-']).any(|word| word.starts_with(&needle)) {
                    Some(2)
                } else {
                    name.contains(&needle).then_some(3)
                }
            });
            by_name.min().or_else(|| entry.keywords.iter().any(|word| word.starts_with(&needle)).then_some(4))
        };
        let mut found: Vec<_> = self.entries.iter().filter_map(|entry| Some((score(entry)?, entry))).collect();
        found.sort_by_key(|(score, entry)| (*score, entry.names[0].len()));
        found
            .into_iter()
            .take(limit)
            .map(|(_, entry)| (entry, entry.names.iter().find(|name| name.starts_with(&needle)).unwrap_or(&entry.names[0]).as_str()))
            .collect()
    }

    pub fn suggest(&self, query: &str) -> Vec<(&Emoji, &str)> {
        self.search(query, SUGGESTIONS)
    }
}

/// The `:name` being typed at the caret: what to replace and what to look for.
pub fn shortcode_at(text: &str, caret: usize) -> Option<(Range<usize>, String)> {
    let before = &text[..caret];
    let start = before.len() - before.bytes().rev().take_while(|byte| in_name(*byte)).count();
    let query = &before[start..];
    let lead = before[..start].strip_suffix(':')?;
    if !(SHORTEST_QUERY..=32).contains(&query.len()) || lead.ends_with(|c: char| c.is_ascii_digit()) {
        return None;
    }
    let next = text[caret..].bytes().next();
    if next.is_some_and(in_name) {
        return None;
    }
    Some((start - 1..if next == Some(b':') { caret + 1 } else { caret }, query.to_ascii_lowercase()))
}

const TABS: [(Option<u8>, &str, &str); 10] = [
    (None, "", "All"),
    (Some(0), "😀", "Smileys and emotion"),
    (Some(1), "👋", "People and body"),
    (Some(3), "🐻", "Animals and nature"),
    (Some(4), "🍎", "Food and drink"),
    (Some(5), "🚗", "Travel and places"),
    (Some(6), "⚽", "Activities"),
    (Some(7), "💡", "Objects"),
    (Some(8), "💟", "Symbols"),
    (Some(9), "🏁", "Flags"),
];
const COLUMNS: usize = 8;
const ROW: f32 = 38.;

type Pick = Rc<dyn Fn(String, &mut Window, &mut App)>;

pub struct EmojiPicker {
    search: Entity<InputState>,
    group: Option<u8>,
    shown: Rc<Vec<usize>>,
    active: usize,
    moved: bool,
    scroll: UniformListScrollHandle,
    pick: Pick,
}

impl EmojiPicker {
    pub fn new(window: &mut Window, cx: &mut Context<Self>, pick: impl Fn(String, &mut Window, &mut App) + 'static) -> Self {
        let search = cx.new(|cx| InputState::new(window, cx).placeholder("Search emoji"));
        cx.subscribe_in(&search, window, |this, _, event, window, cx| match event {
            InputEvent::Change => this.filter(cx),
            InputEvent::PressEnter { .. } => {
                if let Some(at) = this.shown.get(this.active) {
                    (this.pick.clone())(INDEX.entries[*at].emoji.clone(), window, cx);
                }
            }
            _ => {}
        })
        .detach();
        search.update(cx, |search, cx| search.focus(window, cx));
        let mut picker =
            Self { search, group: Some(0), shown: Rc::default(), active: 0, moved: false, scroll: UniformListScrollHandle::new(), pick: Rc::new(pick) };
        picker.filter(cx);
        picker
    }

    fn term(&self, cx: &App) -> String {
        self.search.read(cx).value().trim().trim_matches(':').to_lowercase()
    }

    fn filter(&mut self, cx: &mut Context<Self>) {
        let term = self.term(cx);
        let shown = if term.is_empty() {
            (0..INDEX.entries.len()).filter(|at| self.group.is_none_or(|group| INDEX.entries[*at].group == group)).collect()
        } else {
            INDEX.search(&term, 96).into_iter().filter_map(|(entry, _)| INDEX.by_emoji.get(&entry.emoji).copied()).collect()
        };
        self.shown = Rc::new(shown);
        self.active = 0;
        self.moved = !term.is_empty();
        self.scroll.scroll_to_item(0, ScrollStrategy::Top);
        cx.notify();
    }

    fn step(&mut self, by: isize, cx: &mut Context<Self>) {
        cx.stop_propagation();
        self.active = self.active.saturating_add_signed(by).min(self.shown.len().saturating_sub(1));
        self.moved = true;
        self.scroll.scroll_to_item(self.active / COLUMNS, ScrollStrategy::Nearest);
        cx.notify();
    }
}

impl Render for EmojiPicker {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let searching = !self.term(cx).is_empty();
        let tabs = TABS.iter().enumerate().map(|(index, (group, emoji, label))| {
            let current = !searching && self.group == *group;
            let group = *group;
            div()
                .id(("tab", index))
                .flex_1()
                .h(px(28.))
                .flex()
                .items_center()
                .justify_center()
                .rounded(px(8.))
                .text_size(px(16.))
                .cursor_pointer()
                .when(current, |this| this.bg(c.muted))
                .hover(|this| this.bg(c.muted))
                .tooltip(tip(*label))
                .child(if emoji.is_empty() { icon("layout-grid", 16.).into_any_element() } else { emoji.into_any_element() })
                .on_click(cx.listener(move |this, _, window, cx| {
                    this.group = group;
                    this.search.update(cx, |search, cx| search.set_value("", window, cx));
                    this.filter(cx);
                }))
        });
        let (shown, active, moved) = (self.shown.clone(), self.active, self.moved);
        let grid = uniform_list(
            "emoji",
            shown.len().div_ceil(COLUMNS),
            cx.processor(move |_, rows: Range<usize>, _, cx| {
                rows.map(|row| {
                    let cells = (row * COLUMNS..(row + 1) * COLUMNS).map(|at| {
                        let Some(entry) = shown.get(at).map(|entry| &INDEX.entries[*entry]) else { return div().flex_1().into_any_element() };
                        let emoji = entry.emoji.clone();
                        div()
                            .id(("emoji", at))
                            .flex_1()
                            .h(px(36.))
                            .flex()
                            .items_center()
                            .justify_center()
                            .rounded(px(8.))
                            .text_size(px(20.))
                            .cursor_pointer()
                            .when(moved && at == active, |this| this.bg(c.muted))
                            .hover(|this| this.bg(c.muted))
                            .tooltip(tip(entry.label()))
                            .child(theme::emoji(emoji.clone()))
                            .on_click(cx.listener(move |this, _, window, cx| (this.pick.clone())(emoji.clone(), window, cx)))
                            .into_any_element()
                    });
                    div().w_full().h(px(ROW)).pb(px(2.)).flex().gap(px(2.)).children(cells)
                })
                .collect::<Vec<_>>()
            }),
        )
        .track_scroll(&self.scroll)
        .size_full();
        div()
            .flex()
            .flex_col()
            .gap(px(8.))
            .w_full()
            .capture_action(cx.listener(|this, _: &MoveUp, _, cx| this.step(-(COLUMNS as isize), cx)))
            .capture_action(cx.listener(|this, _: &MoveDown, _, cx| this.step(COLUMNS as isize, cx)))
            .capture_action(cx.listener(|this, _: &MoveLeft, _, cx| this.step(-1, cx)))
            .capture_action(cx.listener(|this, _: &MoveRight, _, cx| this.step(1, cx)))
            .child(
                Input::new(&self.search)
                    .h(px(36.))
                    .text_size(px(14.))
                    .rounded(px(10.))
                    .bg(c.background)
                    .border_color(c.input)
                    .prefix(icon("search", 16.).text_color(c.muted_foreground)),
            )
            .child(div().flex().gap(px(2.)).pb(px(6.)).border_b_1().border_color(c.border).children(tabs))
            .child(div().h(px(224.)).child(if self.shown.is_empty() {
                div().py(px(24.)).flex().justify_center().text_size(px(14.)).text_color(c.muted_foreground).child("No emoji found.").into_any_element()
            } else {
                div().relative().size_full()
                    .child(grid)
                    .child(super::scroll::smooth_wheel(&self.scroll))
                    .child(gpui_kit::component::scroll::Scrollbar::vertical(&self.scroll))
                    .into_any_element()
            }))
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn renders_names() {
        assert_eq!(INDEX.render("yay :tada: :nope:grinning: 10:30:45 :"), "yay 🎉 :nope😀 10:30:45 :");
    }

    #[test]
    fn finds_what_is_typed() {
        assert_eq!(shortcode_at("hi :ta", 6), Some((3..6, "ta".into())));
        assert_eq!(shortcode_at("hi :ta:", 6), Some((3..7, "ta".into())));
        assert_eq!(shortcode_at("at 10:30", 8), None);
        assert_eq!(shortcode_at(":t", 2), None);
        assert_eq!(INDEX.suggest("tad")[0].0.emoji, "🎉");
    }
}
