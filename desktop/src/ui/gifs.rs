//! Choosing a GIF and writing a poll.

use gpui_kit::component::scroll::ScrollableElement as _;
use std::rc::Rc;

use gpui_kit::component::input::{InputEvent, InputState};
use gpui_kit::component::WindowExt as _;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::attempt;
use super::chat::Chat;
use super::kit::*;
use super::media::{gif_url, picture};
use super::theme::colors;
use crate::payload::{GifPart, POLL_OPTION_LIMIT, POLL_OPTIONS, POLL_TITLE_LIMIT, PollPart};
use crate::types::*;

const RESULTS_HEIGHT: f32 = 320.;
const WIDTH: f32 = 512.;
const GAP: f32 = 8.;
const LAST_PAGE: u32 = 100;

type Pick<T> = Rc<dyn Fn(T, &mut Window, &mut App)>;

struct GifPicker {
    chat: Entity<Chat>,
    input: Entity<InputState>,
    query: String,
    page: u32,
    items: Vec<Gif>,
    more: bool,
    loading: bool,
    error: SharedString,
    epoch: usize,
    scroll: ScrollHandle,
    pick: Pick<GifPart>,
}

impl GifPicker {
    fn load(&mut self, cx: &mut Context<Self>) {
        self.loading = true;
        self.error = SharedString::default();
        self.epoch += 1;
        let (epoch, dm, query, page) = (self.epoch, self.chat.read(cx).dm.clone(), self.query.clone(), self.page);
        let work = attempt(cx, async move { dm.search_gifs(&query, page).await });
        cx.spawn(async move |this, cx| {
            let result = work.await;
            let _ = this.update(cx, |this, cx| {
                if this.epoch != epoch {
                    return;
                }
                this.loading = false;
                match result {
                    Ok((items, more)) => {
                        this.more = more && !items.is_empty() && page < LAST_PAGE;
                        for item in items {
                            if !this.items.iter().any(|known| known.id == item.id) {
                                this.items.push(item);
                            }
                        }
                    }
                    Err(error) => this.error = error.into(),
                }
                cx.notify();
            });
        })
        .detach();
        cx.notify();
    }

    fn search(&mut self, cx: &mut Context<Self>) {
        self.query = self.input.read(cx).value().trim().to_owned();
        self.page = 1;
        self.items.clear();
        self.more = false;
        self.scroll.set_offset(point(px(0.), px(0.)));
        self.load(cx);
    }

    fn near_end(&self) -> bool {
        self.scroll.max_offset().y + self.scroll.offset().y < px(200.)
    }
}

impl Render for GifPicker {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        if self.more && !self.loading && self.error.is_empty() && self.near_end() {
            self.page += 1;
            self.load(cx);
        }
        // Tiles go into whichever column is shortest, as on the website.
        let columns = 3;
        let width = (WIDTH - 32. - GAP * (columns - 1) as f32) / columns as f32;
        let mut heights = [0f32; 3];
        let mut tiles = Vec::with_capacity(self.items.len());
        for (index, item) in self.items.iter().enumerate() {
            let column = (0..columns).min_by(|a, b| heights[*a].total_cmp(&heights[*b])).unwrap_or(0);
            let ratio = item.height.unwrap_or(165.) / item.width.unwrap_or(220.).max(1.);
            let height = (width - 4.) * ratio as f32 + 4.;
            let top = heights[column];
            heights[column] += height + GAP;
            let near = top + f32::from(self.scroll.offset().y) < RESULTS_HEIGHT * 2. && top + height + f32::from(self.scroll.offset().y) > -RESULTS_HEIGHT;
            let image = if near { picture(&gif_url(&item.preview_url), cx) } else { None };
            tiles.push(
                div()
                    .id(("gif", index))
                    .absolute()
                    .top(px(top))
                    .left(px(column as f32 * (width + GAP)))
                    .w(px(width))
                    .h(px(height))
                    .rounded(px(10.))
                    .overflow_hidden()
                    .bg(c.muted)
                    .cursor_pointer()
                    .hover(|this| this.opacity(0.85))
                    .children(image.map(|image| img(image).id(("gif-image", index)).size_full().rounded(px(10.)).object_fit(ObjectFit::Cover)))
                    .on_click(cx.listener(move |this, _, window, cx| {
                        let Some(item) = this.items.get(index) else { return };
                        let part = GifPart {
                            url: item.url.clone(),
                            preview_url: Some(item.preview_url.clone()),
                            title: item.title.chars().take(200).collect(),
                            width: item.width,
                            height: item.height,
                        };
                        window.close_dialog(cx);
                        (this.pick.clone())(part, window, cx);
                    })),
            );
        }
        let total = heights.into_iter().fold(0., f32::max);
        let empty = self.items.is_empty() && !self.loading && self.error.is_empty();
        div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .child(dialog_title("Choose a GIF"))
            .child(
                div()
                    .flex()
                    .gap(px(8.))
                    .child(div().flex_1().child(text_input(&self.input, cx)))
                    .child(button("search", "Search", Look::Outline, Dim::Normal, cx).on_click(cx.listener(|this, _, _, cx| this.search(cx)))),
            )
            .child(
                div()
                    .id("gifs")
                    .h(px(RESULTS_HEIGHT))
                    .overflow_y_scroll()
                    .track_scroll(&self.scroll)
                    .vertical_scrollbar(&self.scroll)
                    .child(super::scroll::smooth_wheel(&self.scroll))
                    .on_scroll(cx.listener(|_, _, _, cx| cx.notify()))
                    .child(div().relative().h(px(total)).children(tiles))
                    .when(self.loading, |this| {
                        this.child(div().p(px(12.)).flex().justify_center().text_color(c.muted_foreground).child(spinner(20.)))
                    })
                    .when(empty, |this| this.child(div().p(px(12.)).text_size(px(14.)).text_color(c.muted_foreground).child("No GIFs found.")))
                    .when(!self.error.is_empty(), |this| {
                        this.child(
                            div()
                                .p(px(12.))
                                .flex()
                                .flex_col()
                                .items_start()
                                .gap(px(8.))
                                .child(div().text_size(px(14.)).text_color(c.destructive).child(self.error.clone()))
                                .child(button("retry", "Retry", Look::Outline, Dim::Normal, cx).on_click(cx.listener(|this, _, _, cx| this.load(cx)))),
                        )
                    }),
            )
            .child(
                div().id("klipy").cursor_pointer().child(img("klipy.svg").h(px(20.)).w(px(118.)).object_fit(ObjectFit::Contain)).on_click(|_, _, cx| cx.open_url("https://klipy.com")),
            )
    }
}

pub fn choose_gif(chat: &Entity<Chat>, window: &mut Window, cx: &mut App, pick: impl Fn(GifPart, &mut Window, &mut App) + 'static) {
    let chat = chat.clone();
    let input = cx.new(|cx| InputState::new(window, cx).placeholder("Search KLIPY"));
    let view = cx.new(|cx| {
        cx.subscribe(&input, |this: &mut GifPicker, _, event, cx| {
            if matches!(event, InputEvent::PressEnter { .. }) {
                this.search(cx);
            }
        })
        .detach();
        let mut picker = GifPicker {
            chat,
            input: input.clone(),
            query: String::new(),
            page: 1,
            items: Vec::new(),
            more: false,
            loading: false,
            error: SharedString::default(),
            epoch: 0,
            scroll: ScrollHandle::new(),
            pick: Rc::new(pick),
        };
        picker.load(cx);
        picker
    });
    window.open_dialog(cx, move |dialog, _, cx| styled_dialog(dialog, WIDTH, cx).child(view.clone()));
    input.update(cx, |input, cx| input.focus(window, cx));
}

struct PollForm {
    title: Entity<InputState>,
    options: Vec<Entity<InputState>>,
    pick: Pick<PollPart>,
}

impl PollForm {
    fn poll(&self, cx: &App) -> Option<PollPart> {
        let title = self.title.read(cx).value().trim().to_owned();
        let options: Vec<_> = self.options.iter().map(|option| option.read(cx).value().trim().to_owned()).collect();
        (!title.is_empty() && options.iter().all(|option| !option.is_empty()) && self.unique(cx)).then_some(PollPart { title, options })
    }

    fn unique(&self, cx: &App) -> bool {
        let mut filled: Vec<_> = self.options.iter().map(|option| option.read(cx).value().trim().to_lowercase()).filter(|option| !option.is_empty()).collect();
        let count = filled.len();
        filled.sort();
        filled.dedup();
        filled.len() == count
    }

    fn send(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Some(poll) = self.poll(cx) {
            window.close_dialog(cx);
            (self.pick.clone())(poll, window, cx);
        }
    }
}

fn field(placeholder: String, limit: usize, window: &mut Window, cx: &mut Context<PollForm>) -> Entity<InputState> {
    let input = cx.new(|cx| InputState::new(window, cx).placeholder(placeholder).validate(move |text, _| crate::payload::units(text) <= limit));
    cx.subscribe_in(&input, window, |this, _, event, window, cx| match event {
        InputEvent::Change => cx.notify(),
        InputEvent::PressEnter { .. } => this.send(window, cx),
        _ => {}
    })
    .detach();
    input
}

impl Render for PollForm {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let removable = self.options.len() > 2;
        let rows = self.options.iter().enumerate().map(|(index, option)| {
            div().flex().items_center().gap(px(6.)).child(div().flex_1().child(text_input(option, cx))).when(removable, |this| {
                this.child(
                    icon_button(("remove", index), "x", format!("Remove option {}", index + 1), 36., Look::Ghost, cx).on_click(cx.listener(move |this, _, window, cx| {
                        this.options.remove(index);
                        for (index, option) in this.options.iter().enumerate() {
                            option.update(cx, |option, cx| option.set_placeholder(format!("Option {}", index + 1), window, cx));
                        }
                        cx.notify();
                    })),
                )
            })
        });
        let rows: Vec<_> = rows.collect();
        let (full, ready, unique) = (self.options.len() >= POLL_OPTIONS, self.poll(cx).is_some(), self.unique(cx));
        div()
            .flex()
            .flex_col()
            .gap(px(12.))
            .child(
                div().flex().flex_col().gap(px(4.)).child(dialog_title("Create a poll")).child(
                    div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child("Both of you can vote, and change your vote, until it’s deleted."),
                ),
            )
            .child(
                div()
                    .flex()
                    .flex_col()
                    .gap(px(8.))
                    .child(text_input(&self.title, cx))
                    .children(rows)
                    .when(!unique, |this| this.child(div().text_size(px(12.)).text_color(c.destructive).child("Each option has to be different."))),
            )
            .child(
                div()
                    .flex()
                    .items_center()
                    .justify_between()
                    .child(disabled(icon_label("add", "plus", "Add option", Look::Ghost, Dim::Sm, cx), full).on_click(cx.listener(|this, _, window, cx| {
                        let next = field(format!("Option {}", this.options.len() + 1), POLL_OPTION_LIMIT, window, cx);
                        next.update(cx, |next, cx| next.focus(window, cx));
                        this.options.push(next);
                        cx.notify();
                    })))
                    .child(disabled(button("send", "Send poll", Look::Primary, Dim::Normal, cx), !ready).on_click(cx.listener(|this, _, window, cx| this.send(window, cx)))),
            )
    }
}

pub fn create_poll(window: &mut Window, cx: &mut App, pick: impl Fn(PollPart, &mut Window, &mut App) + 'static) {
    let view = cx.new(|cx| PollForm {
        title: field("Ask a question".into(), POLL_TITLE_LIMIT, window, cx),
        options: (1..=2).map(|index| field(format!("Option {index}"), POLL_OPTION_LIMIT, window, cx)).collect(),
        pick: Rc::new(pick),
    });
    let title = view.read(cx).title.clone();
    window.open_dialog(cx, move |dialog, _, cx| styled_dialog(dialog, 384., cx).child(view.clone()));
    title.update(cx, |title, cx| title.focus(window, cx));
}
