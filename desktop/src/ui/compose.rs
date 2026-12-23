//! Starting a chat or a group, and adding people to one.

use std::rc::Rc;
use std::time::Duration;

use gpui_kit::component::WindowExt as _;
use gpui_kit::component::input::{Enter, Input, InputEvent, InputState, MoveDown, MoveUp};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::{Chat, Notice};
use super::kit::*;
use super::theme::colors;
use super::{attempt, go};
use crate::dm::GROUP_LIMIT;
use crate::payload::units;
use crate::types::*;

const RESULTS: usize = 8;
const DEBOUNCE: Duration = Duration::from_millis(180);

type Added = Rc<dyn Fn(&mut Window, &mut App)>;

struct Compose {
    chat: Entity<Chat>,
    /// The group people are added to, and what to do afterwards.
    adding: Option<(Id, Added)>,
    /// People who can't be picked because they are in already.
    taken: Vec<Id>,
    grouping: bool,
    picked: Vec<User>,
    name: Entity<InputState>,
    query: Entity<InputState>,
    /// The people found and what was searched for.
    results: Option<(String, Vec<User>)>,
    active: usize,
    busy: Option<Id>,
    error: SharedString,
    epoch: usize,
}

impl Compose {
    fn term(&self, cx: &App) -> String {
        let query = self.query.read(cx).value();
        let query = query.trim();
        query.strip_prefix('@').unwrap_or(query).to_owned()
    }

    fn room(&self) -> usize {
        GROUP_LIMIT.saturating_sub(self.taken.len() + self.picked.len())
    }

    fn shown(&self, cx: &App) -> &[User] {
        match &self.results {
            Some((_, users)) if !self.term(cx).is_empty() => users,
            _ => &[],
        }
    }

    fn search(&mut self, cx: &mut Context<Self>) {
        self.epoch += 1;
        let (epoch, term) = (self.epoch, self.term(cx));
        if term.is_empty() {
            self.results = None;
            return cx.notify();
        }
        let dm = self.chat.read(cx).dm.clone();
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(DEBOUNCE).await;
            let _ = this.update(cx, |this, cx| {
                if this.epoch != epoch {
                    return;
                }
                let wanted = term.clone();
                go(cx, async move { dm.search_users(&wanted).await.unwrap_or_default() }, move |this, users, cx| {
                    if this.epoch == epoch {
                        let users = users.into_iter().filter(|user| !this.taken.contains(&user.id)).take(RESULTS).collect();
                        this.results = Some((term, users));
                        this.active = 0;
                        cx.notify();
                    }
                });
            });
        })
        .detach();
    }

    fn step(&mut self, by: isize, cx: &mut Context<Self>) {
        let count = self.shown(cx).len() as isize;
        if count > 0 {
            self.active = (self.active as isize + by).rem_euclid(count) as usize;
            cx.notify();
        }
    }

    fn toggle(&mut self, user: &User, window: &mut Window, cx: &mut Context<Self>) {
        self.error = SharedString::default();
        if let Some(at) = self.picked.iter().position(|entry| entry.id == user.id) {
            self.picked.remove(at);
        } else if self.room() > 0 {
            self.picked.push(user.clone());
            self.query.update(cx, |query, cx| {
                query.set_value("", window, cx);
                query.focus(window, cx);
            });
            self.results = None;
        } else {
            self.error = format!("Groups can have up to {GROUP_LIMIT} people.").into();
        }
        self.placeholder(window, cx);
        cx.notify();
    }

    fn placeholder(&self, window: &mut Window, cx: &mut Context<Self>) {
        let text = if self.grouping && self.room() == 0 { "Group is full" } else { "Search people" };
        self.query.update(cx, |query, cx| query.set_placeholder(text, window, cx));
    }

    fn choose(&mut self, user: &User, window: &mut Window, cx: &mut Context<Self>) {
        if self.grouping {
            return self.toggle(user, window, cx);
        }
        let chat = self.chat.read(cx);
        let Some(device) = chat.device.as_deref().cloned().filter(|_| self.busy.is_none()) else { return };
        let (dm, handle) = (chat.dm.clone(), user.handle.clone());
        self.busy = Some(user.id.clone());
        let work = attempt(cx, async move { dm.open(&handle, &device).await });
        self.finish(work, window, cx);
    }

    fn submit(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let chat = self.chat.read(cx);
        let Some(device) = chat.device.as_deref().cloned().filter(|_| self.busy.is_none() && !self.picked.is_empty()) else { return };
        let dm = chat.dm.clone();
        let handles: Vec<_> = self.picked.iter().map(|user| user.handle.clone()).collect();
        self.busy = Some("group".into());
        let work = match &self.adding {
            Some((id, _)) => {
                let id = id.clone();
                attempt(cx, async move { dm.add_members(&id, &handles, &device).await.map(|()| id) })
            }
            None => {
                let name = Some(self.name.read(cx).value().trim().to_owned()).filter(|name| !name.is_empty());
                attempt(cx, async move { dm.create_group(&handles, name.as_deref(), &device).await })
            }
        };
        self.finish(work, window, cx);
    }

    fn finish(&mut self, work: Task<Result<Id, String>>, window: &mut Window, cx: &mut Context<Self>) {
        self.error = SharedString::default();
        cx.notify();
        cx.spawn_in(window, async move |this, cx| {
            let result = work.await;
            let _ = this.update_in(cx, |this, window, cx| {
                this.busy = None;
                match (result, &this.adding) {
                    (Ok(_), Some((_, added))) => {
                        let added = added.clone();
                        window.close_dialog(cx);
                        window.defer(cx, move |window, cx| added(window, cx));
                    }
                    (Ok(id), None) => {
                        window.close_dialog(cx);
                        this.chat.update(cx, |chat, cx| {
                            chat.refresh(cx);
                            cx.emit(Notice::Open(id));
                        });
                    }
                    (Err(error), _) => this.error = error.into(),
                }
                cx.notify();
            });
        })
        .detach();
    }

    fn chips(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let mut chips = Vec::new();
        for user in &self.picked {
            let avatar = person_avatar(user, 20., chat);
            let picked = user.clone();
            chips.push(
                div()
                    .h(px(28.))
                    .flex()
                    .items_center()
                    .gap(px(4.))
                    .rounded_full()
                    .bg(c.muted)
                    .px(px(4.))
                    .text_size(px(12.))
                    .font_weight(FontWeight::MEDIUM)
                    .child(avatar)
                    .child(div().max_w(px(128.)).truncate().child(user.name().to_owned()))
                    .child(
                        div()
                            .id(SharedString::from(format!("remove-{}", user.id)))
                            .size(px(20.))
                            .flex()
                            .items_center()
                            .justify_center()
                            .rounded_full()
                            .cursor_pointer()
                            .hover(|this| this.bg(c.background))
                            .child(icon("x", 12.))
                            .on_click(cx.listener(move |this, _, window, cx| this.toggle(&picked, window, cx))),
                    ),
            );
        }
        let count = self.taken.len() + self.picked.len();
        div()
            .flex()
            .flex_wrap()
            .items_center()
            .gap(px(6.))
            .children(chips)
            .child(div().ml_auto().text_size(px(12.)).text_color(c.muted_foreground).child(format!("{count}/{GROUP_LIMIT}")))
    }

    fn people(&self, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let quiet = |text: String| div().px(px(8.)).py(px(24.)).text_center().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(text).into_any_element();
        let shown = self.shown(cx);
        if shown.is_empty() {
            return match &self.results {
                Some((term, _)) if !self.term(cx).is_empty() => quiet(format!("No one found for “{term}”.")),
                _ => quiet("Start typing a name or handle.".into()),
            };
        }
        let chat = self.chat.read(cx);
        let mut rows = Vec::new();
        for (index, user) in shown.iter().enumerate() {
            let person = user.clone();
            rows.push(
                div()
                    .id(("person", index))
                    .flex()
                    .items_center()
                    .gap(px(12.))
                    .rounded(px(10.))
                    .px(px(10.))
                    .py(px(8.))
                    .cursor_pointer()
                    .when(index == self.active, |this| this.bg(c.muted))
                    .when(self.busy.as_ref() == Some(&user.id), |this| this.opacity(0.6))
                    .child(person_avatar(user, 40., chat))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(name(user)))
                            .child(div().truncate().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(match user.bio.as_deref() {
                                Some(bio) if !bio.is_empty() => format!("@{} · {}", user.handle, bio.replace('\n', " ")),
                                _ => format!("@{}", user.handle),
                            })),
                    )
                    .on_mouse_move(cx.listener(move |this, _, _, cx| {
                        if this.active != index {
                            this.active = index;
                            cx.notify();
                        }
                    }))
                    .on_click(cx.listener(move |this, _, window, cx| this.choose(&person, window, cx))),
            );
        }
        div().children(rows).into_any_element()
    }
}

impl Render for Compose {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let (heading, blurb) = match (&self.adding, self.grouping) {
            (Some(_), _) => ("Add people", None),
            (None, true) => ("New group", None),
            (None, false) => ("New message", Some("Find someone by their name or @handle.".to_owned())),
        };
        let blurb = blurb.unwrap_or_else(|| format!("Pick up to {} people. Groups hold {GROUP_LIMIT} including you.", GROUP_LIMIT.saturating_sub(self.taken.len())));
        let focused = self.query.read(cx).focus_handle(cx).is_focused(window);
        div()
            .flex()
            .flex_col()
            .gap(px(12.))
            .child(
                div().flex().flex_col().gap(px(8.)).child(dialog_title(heading)).child(div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(blurb)),
            )
            .when(self.adding.is_none(), |this| {
                let label = if self.grouping { "Message one person instead" } else { "Start a group" };
                this.child(div().flex().my(px(-4.)).child(icon_label("mode", "users", label, Look::Ghost, Dim::Sm, cx).on_click(cx.listener(|this, _, window, cx| {
                    this.grouping = !this.grouping;
                    this.picked.clear();
                    this.error = SharedString::default();
                    this.placeholder(window, cx);
                    this.query.update(cx, |query, cx| query.focus(window, cx));
                    cx.notify();
                }))))
            })
            .when(self.grouping && self.adding.is_none(), |this| this.child(text_input(&self.name, cx)))
            .when(self.grouping, |this| this.child(self.chips(cx)))
            .child(
                div()
                    .h(px(40.))
                    .flex_shrink_0()
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .rounded(px(10.))
                    .border_1()
                    .border_color(if focused { c.ring } else { c.input })
                    .bg(c.background)
                    .when(focused, |this| this.shadow(vec![BoxShadow { color: c.ring.opacity(0.5), offset: point(px(0.), px(0.)), blur_radius: px(0.), spread_radius: px(3.), inset: false }]))
                    .px(px(12.))
                    .capture_action(cx.listener(|this, _: &MoveDown, _, cx| {
                        cx.stop_propagation();
                        this.step(1, cx);
                    }))
                    .capture_action(cx.listener(|this, _: &MoveUp, _, cx| {
                        cx.stop_propagation();
                        this.step(-1, cx);
                    }))
                    .capture_action(cx.listener(|this, _: &Enter, window, cx| {
                        cx.stop_propagation();
                        if let Some(user) = this.shown(cx).get(this.active).cloned() {
                            this.choose(&user, window, cx);
                        }
                    }))
                    .child(icon("search", 16.).text_color(c.muted_foreground))
                    .child(div().flex_1().min_w_0().child(Input::new(&self.query).appearance(false).text_size(px(14.)).px_0())),
            )
            .child(div().min_h(px(96.)).max_h(px(288.)).overflow_y_scrollbar().child(self.people(cx)))
            .when(!self.error.is_empty(), |this| this.child(div().text_size(px(14.)).text_color(c.destructive).child(self.error.clone())))
            .when(self.grouping, |this| {
                let label = match (&self.adding, self.picked.len()) {
                    (None, _) => "Create group".to_owned(),
                    (Some(_), 0) => "Add".to_owned(),
                    (Some(_), count) => format!("Add {count}"),
                };
                let off = self.picked.is_empty() || self.busy.is_some();
                this.child(div().flex().justify_end().child(
                    disabled(button("submit", label, Look::Primary, Dim::Normal, cx), off).on_click(cx.listener(|this, _, window, cx| this.submit(window, cx))),
                ))
            })
    }
}

fn show(chat: &Entity<Chat>, adding: Option<(Id, Added)>, taken: Vec<Id>, window: &mut Window, cx: &mut App) {
    let query = cx.new(|cx| InputState::new(window, cx).placeholder("Search people").validate(|text, _| units(text) <= 40));
    let title = cx.new(|cx| InputState::new(window, cx).placeholder("Group name (optional)").validate(|text, _| units(text) <= 64));
    let view = cx.new(|cx| {
        cx.subscribe(&query, |this: &mut Compose, _, event, cx| {
            if matches!(event, InputEvent::Change) {
                this.search(cx);
            }
        })
        .detach();
        Compose {
            chat: chat.clone(),
            grouping: adding.is_some(),
            adding,
            taken,
            picked: Vec::new(),
            name: title,
            query: query.clone(),
            results: None,
            active: 0,
            busy: None,
            error: SharedString::default(),
            epoch: 0,
        }
    });
    window.open_dialog(cx, move |dialog, _, cx| styled_dialog(dialog, 448., cx).child(view.clone()));
    query.update(cx, |query, cx| query.focus(window, cx));
}

pub fn open(chat: &Entity<Chat>, window: &mut Window, cx: &mut App) {
    let me = chat.read(cx).me.id.clone();
    show(chat, None, vec![me], window, cx);
}

/// Picks people for a group that exists already; `members` are in it.
pub fn add_people(chat: &Entity<Chat>, group: &str, members: Vec<Id>, window: &mut Window, cx: &mut App, added: impl Fn(&mut Window, &mut App) + 'static) {
    show(chat, Some((group.to_owned(), Rc::new(added))), members, window, cx);
}
