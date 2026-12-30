//! The people and streams of a call as tiles, all alike or with one in front.

use std::collections::HashMap;
use std::rc::Rc;

use gpui_kit::component::button::Button;
use gpui_kit::component::popover::Popover;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::call_kit::*;
use super::chat::{Chat, Shown};
use super::kit::*;
use super::theme::{GREEN_500, RED_600, colors};
use crate::call::{Person, Stream};
use crate::screen::{Zoom, grid};
use crate::types::{Id, User};

const GAP: f32 = 8.;
const ASPECT: f32 = 16. / 9.;

#[derive(Clone, PartialEq)]
enum Tile {
    Stream { stream: Stream, owner: Option<Person>, watching: bool, viewers: Vec<Person> },
    Person(Person),
    Ringing(User),
}

impl Tile {
    fn key(&self) -> SharedString {
        match self {
            Self::Stream { stream, .. } => format!("stream:{}", stream.owner),
            Self::Person(person) => format!("person:{}", person.id),
            Self::Ringing(user) => format!("ringing:{}", user.id),
        }
        .into()
    }
}

/// The largest box of this shape that fits.
fn fit(aspect: f32, width: f32, height: f32) -> (f32, f32) {
    if width / height > aspect { ((height * aspect).floor(), height) } else { (width, (width / aspect).floor()) }
}

type Exit = Rc<dyn Fn(&mut Window, &mut App)>;

pub struct Stage {
    chat: Entity<Chat>,
    area: Bounds<Pixels>,
    focused: Option<SharedString>,
    menu: Option<SharedString>,
    zooms: HashMap<Id, Zoom>,
    surfaces: HashMap<Id, Bounds<Pixels>>,
    drag: Option<(Id, Point<Pixels>)>,
    moved: bool,
    /// Shows nothing but this stream, with a way out.
    only: Option<(Id, Exit)>,
}

impl Stage {
    pub fn new(chat: Entity<Chat>, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        cx.observe(&chat.read(cx).videos.clone(), |_, _, cx| cx.notify()).detach();
        let id = cx.entity_id();
        cx.on_release(move |stage: &mut Self, cx| stage.chat.update(cx, |chat, _| chat.place(id, Shown::new()))).detach();
        Self {
            chat,
            area: Bounds::default(),
            focused: None,
            menu: None,
            zooms: HashMap::new(),
            surfaces: HashMap::new(),
            drag: None,
            moved: false,
            only: None,
        }
    }

    /// Only one stream, for the full screen.
    pub fn only(mut self, owner: Id, exit: Exit) -> Self {
        self.only = Some((owner, exit));
        self
    }

    /// Stops asking for pictures while nobody sees this.
    pub fn rest(&self, cx: &mut Context<Self>) {
        let id = cx.entity_id();
        self.chat.update(cx, |chat, _| chat.place(id, Shown::new()));
    }

    fn focus_on(&mut self, key: SharedString, cx: &mut Context<Self>) {
        if let Some(owner) = key.strip_prefix("stream:")
            && let Some(call) = &self.chat.read(cx).call
        {
            call.watch(owner, true);
        }
        self.focused = Some(key);
        cx.notify();
    }

    fn toggle(&mut self, key: SharedString, cx: &mut Context<Self>) {
        if std::mem::take(&mut self.moved) || self.only.is_some() {
            return;
        }
        if self.focused.as_ref() == Some(&key) {
            self.focused = None;
            cx.notify();
        } else {
            self.focus_on(key, cx);
        }
    }

    fn tiles(&self, cx: &App) -> Vec<Tile> {
        let chat = self.chat.read(cx);
        let state = &chat.call_state;
        let streams = state.streams.iter().filter(|stream| self.only.as_ref().is_none_or(|(owner, _)| *owner == stream.owner)).map(|stream| Tile::Stream {
            stream: stream.clone(),
            owner: state.people.iter().find(|person| person.id == stream.owner).cloned(),
            watching: state.watching.contains(&stream.owner),
            viewers: state.people.iter().filter(|person| !person.local && person.watching.contains(&stream.owner)).cloned().collect(),
        });
        let mut tiles: Vec<_> = streams.collect();
        if self.only.is_none() {
            tiles.extend(state.people.iter().cloned().map(Tile::Person));
            tiles.extend(chat.still_ringing(&state.conversation).into_iter().map(Tile::Ringing));
        }
        tiles
    }

    fn name_tag(text: String, live: bool) -> Div {
        div()
            .absolute()
            .bottom(px(8.))
            .left(px(8.))
            .right(px(8.))
            .flex()
            .child(
                div()
                    .min_w_0()
                    .flex()
                    .items_center()
                    .gap(px(6.))
                    .rounded(px(6.))
                    .bg(black().opacity(0.6))
                    .px(px(8.))
                    .py(px(2.))
                    .text_size(px(12.))
                    .line_height(px(16.))
                    .text_color(white())
                    .when(live, |this| this.child(live_tag()))
                    .child(div().min_w_0().truncate().child(text)),
            )
    }

    fn person(&self, person: &Person, height: f32, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let c = colors(cx);
        let prefs = &self.chat.read(cx).prefs;
        let talking = person.speaking && !person.muted && !muted_for_me(prefs, &person.id);
        let size = (height * 0.38).min(96.);
        let face = speaker(person, size, (height * 0.12).min(24.), c.muted, prefs);
        let marks = flagged(person, prefs).then(|| badges(person, 14., prefs));
        let key = SharedString::from(format!("person:{}", person.id));
        let mut parts = vec![
            div()
                .id("face")
                .cursor_pointer()
                .child(face)
                .on_click(cx.listener(move |this, _, _, cx| {
                    cx.stop_propagation();
                    this.menu = Some(key.clone());
                    cx.notify();
                }))
                .into_any_element(),
            Self::name_tag(own_name(person), false).into_any_element(),
        ];
        if talking {
            parts.insert(0, div().absolute().inset_0().rounded(px(8.)).border_2().border_color(rgb(GREEN_500)).into_any_element());
        }
        if let Some(marks) = marks {
            let marks = div().absolute().right(px(8.)).bottom(px(8.)).rounded(px(6.)).bg(black().opacity(0.6)).p(px(4.)).text_color(white()).child(marks);
            parts.push(marks.into_any_element());
        }
        parts
    }

    fn viewers(&self, viewers: &[Person], cx: &App) -> impl IntoElement + use<> {
        let label = if viewers.len() == 1 { "1 person is watching".into() } else { format!("{} people are watching", viewers.len()) };
        let trigger = bar_button("viewers", label, cx)
            .h(px(32.))
            .px(px(8.))
            .text_size(px(12.8))
            .child(div().flex().items_center().gap(px(4.)).child(icon("eye", 14.)).child(viewers.len().to_string()));
        let viewers = viewers.to_vec();
        Popover::new("viewers-list").anchor(Anchor::BottomRight).offset(px(8.)).trigger(trigger).w(px(256.)).p(px(8.)).rounded(px(10.)).content(move |_, _, cx| {
            let c = colors(cx);
            let row = |person: &Person| {
                div().flex().items_center().gap(px(8.)).p(px(4.)).child(avatar(&as_user(person), 24.).text(8.8)).child(div().min_w_0().truncate().child(person.name.clone()))
            };
            div()
                .flex()
                .flex_col()
                .gap(px(8.))
                .text_size(px(14.))
                .line_height(px(20.))
                .child(div().px(px(4.)).text_size(px(12.)).line_height(px(16.)).font_weight(FontWeight::MEDIUM).text_color(c.muted_foreground).child("Watching your stream"))
                .child(if viewers.is_empty() {
                    div().px(px(4.)).pb(px(4.)).text_color(c.muted_foreground).child("Nobody is watching yet.").into_any_element()
                } else {
                    super::scroll::SmoothArea::new("stage-viewers", div().id("viewers").flex().flex_col().gap(px(2.)).max_h(px(240.)).children(viewers.iter().map(row))).into_any_element()
                })
        })
    }

    fn stream(&self, tile: &Tile, width: f32, height: f32, group: &SharedString, cx: &mut Context<Self>) -> Vec<AnyElement> {
        let Tile::Stream { stream, owner, watching, viewers } = tile else { return Vec::new() };
        let watched = stream.local || *watching;
        let picture = self.chat.read(cx).videos.read(cx).frames.get(&stream.owner).cloned();
        let visible = stream.local || stream.ready;
        let name = owner.as_ref().map_or("Someone".to_owned(), own_name);
        let id = stream.owner.clone();
        let zoom = if watched && visible { self.zooms.get(&id).copied().unwrap_or(Zoom::NONE) } else { Zoom::NONE };
        let zoomed = zoom.scale > 1.;
        let corner = px(if self.only.is_some() || zoomed { 0. } else { 8. });
        let mut parts = Vec::new();
        if visible {
            let (this, key) = (cx.entity(), id.clone());
            let surface = div().id("surface").absolute().inset_0().overflow_hidden().child(
                canvas(move |bounds, _, cx| this.update(cx, |this, _| this.measure(key, bounds)), |_, _, _, _| {}).absolute().size_full(),
            );
            let surface = surface.when_some(picture, |this, picture| {
                let image = img(picture).object_fit(ObjectFit::Contain).rounded(corner);
                if watched {
                    return this.child(image.absolute().left(px(zoom.x)).top(px(zoom.y)).w(px(width * zoom.scale)).h(px(height * zoom.scale)));
                }
                // A tiny picture stretched this far is a blur.
                this.child(image.size_full()).child(div().absolute().inset_0().rounded(corner).bg(black().opacity(0.5)))
            });
            parts.push(if watched {
                let (start, scroll) = (id.clone(), id.clone());
                surface
                    .when(zoomed, |this| this.cursor(if self.drag.is_some() { CursorStyle::ClosedHand } else { CursorStyle::OpenHand }))
                    .on_scroll(cx.listener(move |this, event: &ScrollEvent, _, cx| {
                        cx.stop_propagation();
                        this.zoom(&scroll, f32::from(event.delta.pixel_delta(px(20.)).y), event.position, cx);
                    }))
                    .on_mouse_down(MouseButton::Left, cx.listener(move |this, event: &MouseDownEvent, _, _| {
                        this.moved = false;
                        this.drag = zoomed.then(|| (start.clone(), event.position));
                    }))
                    .on_mouse_move(cx.listener(|this, event: &MouseMoveEvent, _, cx| this.pan(event, cx)))
                    .on_mouse_up(MouseButton::Left, cx.listener(|this, _, _, _| this.drag = None))
                    .on_mouse_up_out(MouseButton::Left, cx.listener(|this, _, _, _| this.drag = None))
                    .into_any_element()
            } else {
                surface.into_any_element()
            });
        } else {
            let user = owner.as_ref().map(as_user).unwrap_or_default();
            let face = avatar(&user, (height * 0.38).min(96.)).text((height * 0.12).min(24.));
            parts.push(div().opacity(0.6).child(face).into_any_element());
        }
        if !watched {
            let key = tile.key();
            let watch = tinted("watch", "Watch Stream", black().opacity(0.55), black().opacity(0.7), white(), cx)
                .h(px(36.))
                .px(px(16.))
                .text_size(px(12.8))
                .child("Watch Stream")
                .on_click(cx.listener(move |this, _, _, cx| {
                    cx.stop_propagation();
                    this.moved = false;
                    this.focus_on(key.clone(), cx);
                }));
            parts.push(div().absolute().inset_0().flex().items_center().justify_center().child(watch).into_any_element());
        }
        parts.push(Self::name_tag(name.clone(), true).into_any_element());
        let alone = self.only.is_some();
        let mut bar = Vec::new();
        if zoomed {
            let reset = id.clone();
            bar.push(
                bar_button("zoom", "Reset zoom", cx)
                    .h(px(32.))
                    .px(px(8.))
                    .text_size(px(12.8))
                    .child(format!("{}%", (zoom.scale * 100.).round()))
                    .on_click(cx.listener(move |this, _, _, cx| {
                        cx.stop_propagation();
                        this.zooms.remove(&reset);
                        cx.notify();
                    }))
                    .into_any_element(),
            );
        }
        if stream.local {
            bar.push(self.viewers(viewers, cx).into_any_element());
        }
        if watched && visible {
            let (label, glyph) = if alone { ("Exit full screen", "minimize") } else { ("Full screen", "maximize") };
            bar.push(
                bar_button("fullscreen", label, cx)
                    .size(px(32.))
                    .child(icon(glyph, 16.))
                    .on_click(cx.listener(move |this, _, window, cx| {
                        cx.stop_propagation();
                        match &this.only {
                            Some((_, exit)) => exit.clone()(window, cx),
                            None => super::call_screen::watch(&this.chat, id.clone(), window, cx),
                        }
                    }))
                    .into_any_element(),
            );
        }
        let bar = div().absolute().right(px(8.)).bottom(px(8.)).flex().items_center().gap(px(4.)).children(bar);
        parts.push(bar.when(!alone, |this| this.invisible().group_hover(group.clone(), |this| this.visible())).into_any_element());
        parts
    }

    fn measure(&mut self, owner: Id, bounds: Bounds<Pixels>) {
        if self.surfaces.get(&owner).is_some_and(|before| before.size != bounds.size) {
            self.zooms.remove(&owner);
        }
        self.surfaces.insert(owner, bounds);
    }

    fn zoom(&mut self, owner: &Id, delta: f32, at: Point<Pixels>, cx: &mut Context<Self>) {
        let Some(bounds) = self.surfaces.get(owner) else { return };
        let zoom = self.zooms.entry(owner.clone()).or_insert(Zoom::NONE);
        let at = at - bounds.origin;
        *zoom = zoom.at(-delta, (at.x.into(), at.y.into()), bounds.size.width.into(), bounds.size.height.into());
        cx.notify();
    }

    fn pan(&mut self, event: &MouseMoveEvent, cx: &mut Context<Self>) {
        let Some((owner, from)) = self.drag.as_mut().filter(|_| event.dragging()) else { return };
        let (dx, dy) = (f32::from(event.position.x - from.x), f32::from(event.position.y - from.y));
        if !self.moved && dx.abs() + dy.abs() < 4. {
            return;
        }
        self.moved = true;
        *from = event.position;
        if let (Some(zoom), Some(bounds)) = (self.zooms.get_mut(owner), self.surfaces.get(owner)) {
            *zoom = Zoom { x: zoom.x + dx, y: zoom.y + dy, ..*zoom }.clamp(bounds.size.width.into(), bounds.size.height.into());
        }
        cx.notify();
    }

    fn more(&self, tile: &Tile, group: &SharedString, cx: &mut Context<Self>) -> AnyElement {
        let key = tile.key();
        let open = self.menu.as_ref() == Some(&key);
        let (view, chat, tile) = (cx.weak_entity(), self.chat.clone(), tile.clone());
        let trigger = bar_button("more", "More", cx).size(px(32.)).child(icon("ellipsis", 16.));
        let popover = Popover::new("menu")
            .anchor(Anchor::TopRight)
            .offset(px(6.))
            .open(open)
            .on_open_change(cx.listener(move |this, open: &bool, _, cx| {
                this.menu = open.then(|| key.clone());
                cx.notify();
            }))
            .trigger(trigger)
            .w(px(288.))
            .p(px(12.))
            .rounded(px(10.))
            .content(move |_, window, cx| match &tile {
                Tile::Person(person) => window.use_keyed_state("person", cx, |_, cx| PersonPanel::new(chat.clone(), person.id.clone(), cx)).into_any_element(),
                Tile::Stream { stream, .. } => {
                    let view = view.clone();
                    let close = move |_: &mut Window, cx: &mut App| {
                        let _ = view.update(cx, |this, cx| {
                            this.menu = None;
                            cx.notify();
                        });
                    };
                    window.use_keyed_state("stream", cx, |_, cx| StreamMenu::new(chat.clone(), stream.owner.clone(), cx, close)).into_any_element()
                }
                Tile::Ringing(_) => div().into_any_element(),
            });
        div()
            .id("more-box")
            .absolute()
            .top(px(8.))
            .right(px(8.))
            .on_click(|_, _, cx| cx.stop_propagation())
            .when(!open && self.only.is_none(), |this| this.invisible().group_hover(group.clone(), |this| this.visible()))
            .child(popover)
            .into_any_element()
    }

    fn frame(&self, tile: &Tile, width: f32, height: f32, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let key = tile.key();
        let group = SharedString::from(format!("tile-{key}"));
        let parts = match tile {
            Tile::Stream { .. } => self.stream(tile, width, height, &group, cx),
            Tile::Person(person) => self.person(person, height, cx),
            Tile::Ringing(user) => vec![
                ringing("waiting", user, (height * 0.38).min(96.), (height * 0.12).min(24.), c.muted, cx).into_any_element(),
                Self::name_tag(user.name().to_owned(), false).into_any_element(),
            ],
        };
        let has_menu = !matches!(tile, Tile::Ringing(_));
        let (click, menu) = (key.clone(), key.clone());
        div()
            .id(key)
            .group(group.clone())
            .relative()
            .flex_shrink_0()
            .w(px(width))
            .h(px(height))
            .flex()
            .items_center()
            .justify_center()
            .overflow_hidden()
            .when(self.only.is_none(), |this| this.rounded(px(8.)).cursor_pointer())
            .bg(if matches!(tile, Tile::Stream { .. }) { black() } else { c.muted })
            .on_click(cx.listener(move |this, _, _, cx| this.toggle(click.clone(), cx)))
            .when(has_menu, |this| {
                this.on_mouse_down(MouseButton::Right, cx.listener(move |this, _, _, cx| {
                    this.menu = Some(menu.clone());
                    cx.notify();
                }))
            })
            .children(parts)
            .when(has_menu, |this| this.child(self.more(tile, &group, cx)))
            .into_any_element()
    }

    /// Reports what is drawn at which size, so only that is received and converted.
    fn report(&self, shown: impl Iterator<Item = (Id, bool, f32, f32)>, window: &Window, cx: &mut Context<Self>) {
        let factor = window.scale_factor();
        let shown: Shown = shown
            .map(|(id, watched, width, height)| {
                let scale = if watched { factor * self.zooms.get(&id).map_or(1., |zoom| zoom.scale) } else { 1. / 20. };
                (id, ((width * scale).ceil().max(2.) as u32, (height * scale).ceil().max(2.) as u32))
            })
            .collect();
        let id = cx.entity_id();
        self.chat.update(cx, |chat, _| chat.place(id, shown));
    }
}

pub fn live_tag() -> Div {
    div().flex_shrink_0().rounded(px(2.)).bg(rgb(RED_600)).px(px(4.)).text_size(px(10.)).line_height(px(16.)).font_weight(FontWeight::BOLD).text_color(white()).child("LIVE")
}

fn bar_button(id: &'static str, label: impl Into<SharedString>, cx: &App) -> Button {
    tinted(id, label, black().opacity(0.6), black().opacity(0.8), white(), cx).rounded(px(6.))
}

impl Render for Stage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let tiles = self.tiles(cx);
        let (width, height) = (f32::from(self.area.size.width).floor(), f32::from(self.area.size.height).floor());
        let focus = tiles.iter().position(|tile| Some(tile.key()) == self.focused);
        let watched = |tile: &Tile| matches!(tile, Tile::Stream { stream, watching, .. } if stream.local || *watching);
        let mut placed: Vec<(usize, f32, f32)> = Vec::new();
        let mut body = None;
        if width > 0. && height > 0. && !tiles.is_empty() {
            if self.only.is_some() {
                placed.push((0, width, height));
                body = Some(self.frame(&tiles[0], width, height, cx));
            } else if let Some(index) = focus {
                let alone = tiles.len() == 1;
                let strip = if alone { 0. } else { (height * 0.18).clamp(56., 120.).round() };
                let room = if alone { height } else { (height - strip - GAP).max(0.) };
                let aspect = match &tiles[index] {
                    Tile::Stream { stream, .. } if watched(&tiles[index]) => {
                        let size = self.chat.read(cx).videos.read(cx).frames.get(&stream.owner).map(|frame| frame.size(0));
                        size.map_or(ASPECT, |size| size.width.0 as f32 / (size.height.0 as f32).max(1.))
                    }
                    _ => ASPECT,
                };
                let (main_width, main_height) = fit(aspect, width, room);
                placed.push((index, main_width, main_height));
                let others = (0..tiles.len()).filter(|other| *other != index);
                placed.extend(others.map(|other| (other, (strip * ASPECT).round(), strip)));
                let mut frames = placed.iter().map(|(index, width, height)| self.frame(&tiles[*index], *width, *height, cx)).collect::<Vec<_>>().into_iter();
                let main = frames.next();
                body = Some(
                    div()
                        .size_full()
                        .flex()
                        .flex_col()
                        .items_center()
                        .gap(px(GAP))
                        .children(main)
                        .when(!alone, |this| this.child(super::scroll::SmoothArea::new("stage-strip", div().id("strip").max_w_full().h(px(strip)).flex().gap(px(GAP)).children(frames)).horizontal()))
                        .into_any_element(),
                );
            } else {
                let layout = grid(tiles.len(), width, height, GAP);
                placed.extend((0..tiles.len()).map(|index| (index, layout.tile_width, layout.tile_height)));
                let frames: Vec<_> = tiles.iter().map(|tile| self.frame(tile, layout.tile_width, layout.tile_height, cx)).collect();
                body = Some(
                    div()
                        .size_full()
                        .flex()
                        .flex_wrap()
                        .content_center()
                        .items_center()
                        .justify_center()
                        .gap(px(GAP))
                        .children(frames)
                        .into_any_element(),
                );
            }
        }
        let shown = placed.iter().filter_map(|(index, width, height)| match &tiles[*index] {
            tile @ Tile::Stream { stream, .. } => Some((stream.owner.clone(), watched(tile), *width, *height)),
            _ => None,
        });
        self.report(shown, window, cx);
        let this = cx.entity();
        div()
            .relative()
            .size_full()
            .overflow_hidden()
            .child(
                canvas(
                    move |bounds, _, cx| {
                        this.update(cx, |this, cx| {
                            if this.area.size != bounds.size {
                                this.area = bounds;
                                cx.notify();
                            }
                        });
                    },
                    |_, _, _, _| {},
                )
                .absolute()
                .size_full(),
            )
            .children(body)
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn pictures_keep_their_shape() {
        assert_eq!(fit(ASPECT, 1600., 600.), (1066., 600.));
        assert_eq!(fit(ASPECT, 800., 600.), (800., 450.));
        assert_eq!(fit(0.5, 800., 600.), (300., 600.));
    }
}
