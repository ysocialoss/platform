//! Message text: selectable, with links, mentions and spoilers that react to clicks.

use std::cell::{Cell, RefCell};
use std::collections::HashSet;
use std::ops::Range;
use std::rc::Rc;

use gpui_kit::base::{TextSelection, TextSelectionHandle, TextSelectionRegistration, TextSelectionRun};
use gpui_kit::*;
use unicode_segmentation::UnicodeSegmentation as _;

use super::cards;
use super::chat::{Chat, Notice};
use super::kit::mono;
use super::media;
use super::theme::{emoji_font, Palette, colors};
use crate::links::{Body, Rich, Shape};

/// The signed-in session that links inside messages open conversations in.
struct Session(WeakEntity<Chat>);
impl Global for Session {}

pub fn install(chat: &Entity<Chat>, cx: &mut App) {
    cx.set_global(Session(chat.downgrade()));
}

/// Opens a link: conversations here, everything else in the browser.
pub fn follow(url: &str, cx: &mut App) {
    let conversation = media::site("/messages/", cx).and_then(|prefix| url.strip_prefix(prefix.as_str()).map(|rest| rest.split(['?', '#', '/']).next().unwrap_or_default().to_owned()));
    if let Some(id) = conversation
        && let Some(chat) = cx.try_global::<Session>().and_then(|session| session.0.upgrade())
        && chat.read(cx).conversation(&id).is_some()
    {
        return chat.update(cx, |_, cx| cx.emit(Notice::Open(id)));
    }
    cx.open_url(url);
}

pub fn open_profile(handle: &str, cx: &mut App) {
    if let Some(url) = media::site(&format!("/@{handle}"), cx) {
        cx.open_url(&url);
    }
}

#[derive(Clone)]
enum Target {
    Link(String),
    Profile(String),
    Reveal(usize),
}

type Revealed = Entity<HashSet<usize>>;

struct RichText {
    id: ElementId,
    text: SharedString,
    styled: StyledText,
    targets: Rc<Vec<(Range<usize>, Target)>>,
    plates: Vec<Plate>,
    revealed: Revealed,
}

/// The rounded background of code, a mention or a spoiler.
struct Plate {
    range: Range<usize>,
    color: Hsla,
    radius: f32,
    height: f32,
}

/// Plates reach this far into the space around their text.
const REACH: Pixels = px(3.);

/// Characters that are only emoji because they ask for it, such as a heart or a keycap.
fn emoji_sequences(text: &str) -> impl Iterator<Item = Range<usize>> {
    text.grapheme_indices(true).filter(|(_, cluster)| cluster.contains('\u{fe0f}')).map(|(at, cluster)| at..at + cluster.len())
}

/// Gives `part` an entry of its own, looking as it did before; fonts only change for whole entries.
fn break_out<T: Clone + Default>(entries: &mut Vec<(Range<usize>, T)>, part: &Range<usize>) {
    let at = entries.partition_point(|(range, _)| range.end <= part.start);
    match entries.get(at).cloned().filter(|(range, _)| range.contains(&part.start)) {
        Some((range, look)) => {
            let pieces = [range.start..part.start, part.clone(), part.end..range.end];
            entries.splice(at..=at, pieces.into_iter().filter(|piece| !piece.is_empty()).map(|piece| (piece, look.clone())));
        }
        None => entries.insert(at, (part.clone(), T::default())),
    }
}

impl RichText {
    fn new(id: ElementId, rich: &Rich, c: Palette, mono: &SharedString, revealed: &Revealed, cx: &App) -> Self {
        let shown = revealed.read(cx);
        let mut highlights = Vec::with_capacity(rich.runs.len());
        let mut fonts = Vec::new();
        let mut targets = Vec::new();
        let mut plates = Vec::new();
        for (range, style) in &rich.runs {
            let hidden = style.spoiler.filter(|spoiler| !shown.contains(spoiler));
            let mut look = HighlightStyle::default();
            if style.strong {
                look.font_weight = Some(FontWeight::SEMIBOLD);
            }
            if style.em {
                look.font_style = Some(FontStyle::Italic);
            }
            if style.del {
                look.strikethrough = Some(StrikethroughStyle { thickness: px(1.), color: Some(c.muted_foreground) });
                look.color = Some(c.muted_foreground);
            }
            if style.code {
                plates.push(Plate { range: range.clone(), color: c.muted, radius: 6., height: 19. });
                fonts.push((range.clone(), mono.clone()));
            }
            if style.spoiler.is_some() {
                let color = if hidden.is_some() { c.muted_foreground.opacity(0.35) } else { c.muted };
                plates.push(Plate { range: range.clone(), color, radius: 6., height: 17. });
            }
            if style.link.is_some() {
                look.color = Some(c.primary);
                look.underline = Some(UnderlineStyle { thickness: px(1.), color: Some(c.primary), wavy: false });
            }
            if style.mention.is_some() {
                look.color = Some(c.mention);
                plates.push(Plate { range: range.clone(), color: c.mention_surface, radius: 6., height: 21. });
                look.font_weight = Some(look.font_weight.unwrap_or(FontWeight::MEDIUM));
            }
            if hidden.is_some() {
                look.color = Some(transparent_black());
                look.underline = None;
                look.strikethrough = None;
            }
            let target = match (hidden, &style.link, &style.mention) {
                (Some(spoiler), ..) => Some(Target::Reveal(spoiler)),
                (None, Some(link), _) => Some(Target::Link(link.to_string())),
                (None, None, Some(handle)) => Some(Target::Profile(handle.clone())),
                _ => None,
            };
            if let Some(target) = target {
                targets.push((range.clone(), target));
            }
            highlights.push((range.clone(), look));
        }
        let text: SharedString = rich.text.clone().into();
        if let Some(font) = emoji_font() {
            for found in emoji_sequences(&text) {
                if !fonts.iter().any(|(range, _): &(Range<usize>, _)| range.contains(&found.start)) {
                    break_out(&mut highlights, &found);
                    fonts.push((found, font.clone()));
                }
            }
            fonts.sort_by_key(|(range, _)| range.start);
        }
        let mut styled = StyledText::new(text.clone()).with_highlights(highlights);
        if !fonts.is_empty() {
            styled = styled.with_font_family_overrides(fonts);
        }
        Self { id, text, styled, targets: Rc::new(targets), plates, revealed: revealed.clone() }
    }
}

struct Kept {
    handle: TextSelectionHandle,
    pressed: Rc<Cell<Option<usize>>>,
    over: Rc<Cell<bool>>,
    selected: Rc<RefCell<Vec<Option<Range<usize>>>>>,
    _refresh: Subscription,
}

pub struct RichState {
    handle: TextSelectionHandle,
    pressed: Rc<Cell<Option<usize>>>,
    over: Rc<Cell<bool>>,
    selected: Rc<RefCell<Vec<Option<Range<usize>>>>>,
}

/// The boxes behind a selection that may span several lines.
fn selection_boxes(layout: &TextLayout, range: &Range<usize>) -> Vec<Bounds<Pixels>> {
    let (Some(start), Some(end)) = (layout.position_for_index(range.start), layout.position_for_index(range.end)) else { return Vec::new() };
    let (bounds, line) = (layout.bounds(), layout.line_height());
    if start.y == end.y {
        return vec![Bounds::from_corners(start, point(end.x, end.y + line))];
    }
    let mut boxes = vec![Bounds::from_corners(start, point(bounds.right(), start.y + line))];
    if end.y > start.y + line {
        boxes.push(Bounds::from_corners(point(bounds.left(), start.y + line), point(bounds.right(), end.y)));
    }
    boxes.push(Bounds::from_corners(point(bounds.left(), end.y), point(end.x, end.y + line)));
    boxes
}

impl Element for RichText {
    type RequestLayoutState = RichState;
    type PrepaintState = Hitbox;

    fn id(&self) -> Option<ElementId> {
        Some(self.id.clone())
    }

    fn source_location(&self) -> Option<&'static std::panic::Location<'static>> {
        None
    }

    fn request_layout(&mut self, id: Option<&GlobalElementId>, inspector: Option<&InspectorElementId>, window: &mut Window, cx: &mut App) -> (LayoutId, RichState) {
        let state = window.with_element_state(id.expect("message text has an id"), |kept: Option<Kept>, window| {
            let kept = kept.unwrap_or_else(|| {
                let handle = TextSelectionHandle::new(self.text.clone(), cx);
                let refresh = handle.refresh_window_on_change(window, cx);
                Kept { handle, pressed: Rc::default(), over: Rc::default(), selected: Rc::default(), _refresh: refresh }
            });
            (RichState { handle: kept.handle.clone(), pressed: kept.pressed.clone(), over: kept.over.clone(), selected: kept.selected.clone() }, kept)
        });
        let (layout, ()) = self.styled.request_layout(id, inspector, window, cx);
        (layout, state)
    }

    fn prepaint(
        &mut self, id: Option<&GlobalElementId>, inspector: Option<&InspectorElementId>, bounds: Bounds<Pixels>, _: &mut RichState, window: &mut Window,
        cx: &mut App,
    ) -> Hitbox {
        self.styled.prepaint(id, inspector, bounds, &mut (), window, cx);
        window.insert_hitbox(bounds, HitboxBehavior::Normal)
    }

    fn paint(
        &mut self, id: Option<&GlobalElementId>, inspector: Option<&InspectorElementId>, bounds: Bounds<Pixels>, state: &mut RichState, hitbox: &mut Hitbox,
        window: &mut Window, cx: &mut App,
    ) {
        let handle = &state.handle;
        handle.register(
            TextSelectionRegistration::new(hitbox.clone(), bounds).with_text_bounds(vec![bounds]).with_rendered_element(handle, window, cx).in_paint_order(),
            window,
            cx,
        );
        let layout = self.styled.layout().clone();
        let projection = handle.update_runs(&[TextSelectionRun::new(self.text.clone(), layout.clone(), bounds)], cx);
        // What gets copied follows from the runs, so draw again once they settle.
        if *state.selected.borrow() != projection.ranges() {
            state.selected.replace(projection.ranges().to_vec());
            window.refresh();
        }
        for plate in &self.plates {
            for bounds in selection_boxes(&layout, &plate.range) {
                let inset = (bounds.size.height - px(plate.height)) / 2.;
                window.paint_quad(fill(bounds.extend(Edges { top: -inset, bottom: -inset, left: REACH, right: REACH }), plate.color).corner_radii(px(plate.radius)));
            }
        }
        let color = gpui_kit::base::Theme::global(cx).tokens.colors.selection;
        for range in projection.ranges().iter().flatten() {
            for bounds in selection_boxes(&layout, range) {
                window.paint_quad(fill(bounds, color));
            }
        }
        self.styled.paint(id, inspector, bounds, &mut (), &mut (), window, cx);
        window.set_cursor_style(if state.over.get() { CursorStyle::PointingHand } else { CursorStyle::IBeam }, hitbox);
        if self.targets.is_empty() {
            return;
        }
        let find = |targets: &[(Range<usize>, Target)], layout: &TextLayout, position: Point<Pixels>| {
            let index = layout.index_for_position(position).ok()?;
            targets.iter().position(|(range, _)| range.contains(&index))
        };
        let (hit, spot, targets, pressed) = (hitbox.clone(), layout.clone(), self.targets.clone(), state.pressed.clone());
        window.on_mouse_event(move |event: &MouseDownEvent, phase, window, _| {
            if phase == DispatchPhase::Capture && event.button == MouseButton::Left {
                pressed.set(hit.is_hovered(window).then(|| find(&targets, &spot, event.position)).flatten());
            }
        });
        let (hit, spot, targets, pressed, revealed) = (hitbox.clone(), layout.clone(), self.targets.clone(), state.pressed.clone(), self.revealed.clone());
        window.on_mouse_event(move |event: &MouseUpEvent, phase, window, cx| {
            if phase != DispatchPhase::Bubble || event.button != MouseButton::Left {
                return;
            }
            let Some(index) = pressed.take() else { return };
            if !hit.is_hovered(window) || find(&targets, &spot, event.position) != Some(index) || TextSelection::has_selection(window, cx) {
                return;
            }
            match &targets[index].1 {
                Target::Link(url) => follow(url, cx),
                Target::Profile(handle) => open_profile(handle, cx),
                Target::Reveal(spoiler) => revealed.update(cx, |shown, cx| {
                    shown.insert(*spoiler);
                    cx.notify();
                }),
            }
        });
        let (hit, targets, over) = (hitbox.clone(), self.targets.clone(), state.over.clone());
        window.on_mouse_event(move |event: &MouseMoveEvent, phase, window, _| {
            if phase == DispatchPhase::Bubble {
                let now = hit.is_hovered(window) && find(&targets, &layout, event.position).is_some();
                if over.replace(now) != now {
                    window.refresh();
                }
            }
        });
    }
}

struct Painter {
    id: ElementId,
    next: usize,
    colors: Palette,
    mono: SharedString,
    revealed: Revealed,
}

impl Painter {
    fn rich(&mut self, rich: &Rich, cx: &App) -> RichText {
        self.next += 1;
        RichText::new(ElementId::NamedChild(std::sync::Arc::new(self.id.clone()), self.next.to_string().into()), rich, self.colors, &self.mono, &self.revealed, cx)
    }

    fn shape(&mut self, shape: &Shape, cx: &App) -> Div {
        let c = self.colors;
        match shape {
            Shape::Text(rich) if rich.text.is_empty() => div().h(px(22.75)),
            Shape::Text(rich) => div().child(self.rich(rich, cx)),
            Shape::Fence(rich) => div()
                .my(px(6.))
                .rounded(px(10.))
                .bg(c.muted)
                .px(px(12.))
                .py(px(8.))
                .font_family(self.mono.clone())
                .text_size(px(11.9))
                .line_height(px(16.4))
                .child(self.rich(&Rich { text: rich.text.clone(), runs: Vec::new() }, cx)),
            Shape::Quote(shapes) => {
                div().my(px(4.)).border_l_2().border_color(c.mention.opacity(0.5)).pl(px(12.)).text_color(c.foreground.opacity(0.8)).children(self.shapes(shapes, cx))
            }
            Shape::List(items) => {
                div().my(px(4.)).children(items.iter().map(|(mark, rich)| {
                    div()
                        .flex()
                        .child(div().w(px(24.)).pr(px(6.)).flex_shrink_0().flex().justify_end().text_color(c.muted_foreground).child(mark.clone()))
                        .child(div().flex_1().min_w_0().child(self.rich(rich, cx)))
                }))
            }
            Shape::Heading(level, rich) => {
                let size = match level {
                    1 => 1.35,
                    2 => 1.18,
                    _ => 1.06,
                } * 14.;
                div().mt(px(4.)).font_weight(FontWeight::SEMIBOLD).text_size(px(size)).line_height(px(size * 1.375)).child(self.rich(rich, cx))
            }
        }
    }

    fn shapes(&mut self, shapes: &[Shape], cx: &App) -> Vec<Div> {
        shapes.iter().map(|shape| self.shape(shape, cx)).collect()
    }
}

/// A message's text and the cards for its links.
pub fn message_body(id: impl Into<ElementId>, body: &Body, window: &mut Window, cx: &mut App) -> Div {
    let id = id.into();
    let revealed = window.use_keyed_state(ElementId::NamedChild(std::sync::Arc::new(id.clone()), "spoilers".into()), cx, |_, _| HashSet::new());
    let mut painter = Painter { id, next: 0, colors: colors(cx), mono: mono(cx), revealed };
    let mut out = div().min_w_0().text_size(px(14.)).line_height(px(22.75));
    if !body.only_card {
        out = out.children(painter.shapes(&body.shapes, cx));
    }
    if !body.embeds.is_empty() {
        let cards: Vec<_> = body.embeds.iter().map(|embed| cards::embed(embed, window, cx)).collect();
        out = out.child(div().mt(px(8.)).max_w(px(448.)).flex().flex_col().gap(px(8.)).children(cards));
    }
    out
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn breaks_emoji_out_of_styled_text() {
        assert_eq!(emoji_sequences("a ❤️ b 😀").map(|range| (range.start, range.end)).collect::<Vec<_>>(), [(2, 8)]);
        let mut entries = vec![(0..4, 1), (6..12, 2)];
        break_out(&mut entries, &(4..5));
        break_out(&mut entries, &(8..10));
        break_out(&mut entries, &(14..15));
        assert_eq!(entries, [(0..4, 1), (4..5, 0), (6..8, 2), (8..10, 2), (10..12, 2), (14..15, 0)]);
    }
}
