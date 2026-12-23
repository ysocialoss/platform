//! The website's small shared pieces: buttons, avatars, badges, dialogs.

use std::borrow::Cow;
use std::cell::RefCell;
use std::rc::Rc;
use std::time::Duration;

use gpui_kit::component::button::{Button, ButtonCustomVariant, ButtonVariants as _};
use gpui_kit::component::dialog::Dialog;
use gpui_kit::component::input::{Input, InputState};
use gpui_kit::component::tooltip::Tooltip;
use gpui_kit::component::{Disableable as _, Icon, WindowExt as _};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::Chat;
use super::media::face;
use super::theme::{self, HEADING, colors};
use crate::types::*;

/// Icons and artwork, some of it shared with the website.
pub struct Assets;

macro_rules! embedded {
    ($($name:literal => $path:literal),* $(,)?) => {
        fn embedded(path: &str) -> Option<&'static [u8]> {
            match path {
                $($name => Some(include_bytes!($path)),)*
                _ => None,
            }
        }
    };
}

embedded! {
    "icons/smile-plus.svg" => "../../assets/icons/smile-plus.svg",
    "klipy.svg" => "../../../web/public/klipy/powered-by-klipy.svg",
    "wordmark.svg" => "../../../web/public/wordmark.svg",
    "logo.png" => "../../../web/public/favicon.png",
    "providers/cns.svg" => "../../../web/public/providers/cns.svg",
    "providers/discord.svg" => "../../../web/public/providers/discord.svg",
    "providers/github.svg" => "../../../web/public/providers/github.svg",
    "providers/google.svg" => "../../../web/public/providers/google.svg",
    "santa-hat.svg" => "../../assets/santa-hat.svg",
    "login/echo.svg" => "../../assets/login/echo.svg",
    "login/hat.svg" => "../../assets/login/hat.svg",
    "login/last-used.svg" => "../../assets/login/last-used.svg",
    "login/say-why.svg" => "../../assets/login/say-why.svg",
    "login/staging.svg" => "../../assets/login/staging.svg",
    "status/online.svg" => "../../assets/status/online.svg",
    "status/mobile.svg" => "../../assets/status/mobile.svg",
    "status/idle.svg" => "../../assets/status/idle.svg",
    "status/dnd.svg" => "../../assets/status/dnd.svg",
    "status/offline.svg" => "../../assets/status/offline.svg",
}

impl AssetSource for Assets {
    fn load(&self, path: &str) -> Result<Option<Cow<'static, [u8]>>> {
        match embedded(path) {
            Some(bytes) => Ok(Some(Cow::Borrowed(bytes))),
            None => gpui_kit::assets::AllAssets.load(path),
        }
    }

    fn list(&self, path: &str) -> Result<Vec<SharedString>> {
        gpui_kit::assets::AllAssets.list(path)
    }
}

/// A Lucide icon by its website name, in the colour of the text around it.
pub fn icon(name: &str, size: f32) -> Icon {
    Icon::empty().path(format!("icons/{name}.svg")).size(px(size)).flex_shrink_0()
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Look {
    Primary,
    Outline,
    Ghost,
    Destructive,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Dim {
    Xs,
    Sm,
    Normal,
}

fn variant(look: Look, cx: &App) -> (ButtonCustomVariant, Hsla, Hsla, Hsla) {
    let c = colors(cx);
    let (rest, hover, ink, edge) = match look {
        Look::Primary => (c.primary, theme::over(c.primary.opacity(0.8), c.background), c.primary_foreground, transparent_black()),
        Look::Outline if c.dark => (c.input.opacity(0.3), c.input.opacity(0.5), c.foreground, c.input),
        Look::Outline => (c.background, c.muted, c.foreground, c.input),
        Look::Ghost => (transparent_black(), if c.dark { c.muted.opacity(0.5) } else { c.muted }, c.foreground, transparent_black()),
        Look::Destructive => {
            let (rest, hover) = if c.dark { (0.2, 0.3) } else { (0.1, 0.2) };
            (c.destructive.opacity(rest), c.destructive.opacity(hover), c.destructive, transparent_black())
        }
    };
    (ButtonCustomVariant::new(cx).color(rest).foreground(ink).hover(hover).active(hover), rest, ink, edge)
}

fn dressed(id: impl Into<ElementId>, look: Look, cx: &App) -> Button {
    let (custom, rest, ink, edge) = variant(look, cx);
    Button::new(id)
        .custom(custom)
        .bg(rest)
        .text_color(ink)
        .border_1()
        .border_color(edge)
        .font_weight(FontWeight::MEDIUM)
        .cursor_pointer()
}

/// A square-cornered icon button in any colours, for places with a look of their own.
pub fn tinted(id: impl Into<ElementId>, label: impl Into<SharedString>, rest: Hsla, hover: Hsla, ink: Hsla, cx: &App) -> Button {
    let label: SharedString = label.into();
    let button = Button::new(id)
        .custom(ButtonCustomVariant::new(cx).color(rest).foreground(ink).hover(hover).active(hover))
        .bg(rest)
        .text_color(ink)
        .p_0()
        .rounded(px(8.))
        .font_weight(FontWeight::MEDIUM)
        .cursor_pointer()
        .accessibility_label(label.clone());
    explained(button, label)
}

thread_local! {
    /// The label of the button that was clicked and still has the pointer over it.
    static PRESSED: RefCell<Option<SharedString>> = const { RefCell::new(None) };
}

/// Says what a button does, in the website's colours rather than the component library's.
/// Like there, it goes away with a click and stays away until the pointer comes back.
fn explained(mut button: Button, label: SharedString) -> Button {
    let (press, leave, show) = (label.clone(), label.clone(), tip(label.clone()));
    button.interactivity().on_any_mouse_down(move |_, _, _| PRESSED.set(Some(press.clone())));
    button.interactivity().on_hover(move |inside, _, _| {
        if !inside && PRESSED.with_borrow(|pressed| pressed.as_ref() == Some(&leave)) {
            PRESSED.set(None);
        }
    });
    button.interactivity().tooltip(move |window, cx| {
        if PRESSED.with_borrow(|pressed| pressed.as_ref() == Some(&label)) { cx.new(|_| Empty).into() } else { show(window, cx) }
    });
    button.interactivity().tooltip_show_delay(Duration::ZERO);
    button
}

pub fn button(id: impl Into<ElementId>, label: impl Into<SharedString>, look: Look, size: Dim, cx: &App) -> Button {
    let label: SharedString = label.into();
    shaped(dressed(id, look, cx), size, label.clone(), div().child(label))
}

/// The component library sets the text size of what's inside a button, so ours goes in there too.
fn shaped(button: Button, size: Dim, label: SharedString, inside: Div) -> Button {
    let button = match size {
        Dim::Xs => button.h(px(24.)).px(px(8.)).rounded(px(8.)),
        Dim::Sm => button.h(px(32.)).px(px(10.)).rounded(px(8.)),
        Dim::Normal => button.h(px(36.)).px(px(12.)).rounded(px(10.)),
    };
    let text = match size {
        Dim::Xs => 12.,
        Dim::Sm => 12.8,
        Dim::Normal => 14.,
    };
    button.accessibility_label(label).child(inside.text_size(px(text)))
}

/// A button with a leading icon.
pub fn icon_label(id: impl Into<ElementId>, name: &str, label: impl Into<SharedString>, look: Look, size: Dim, cx: &App) -> Button {
    let inner = match size {
        Dim::Xs => 12.,
        Dim::Sm => 14.,
        _ => 16.,
    };
    let label: SharedString = label.into();
    let inside = div().flex().items_center().gap(px(if size == Dim::Xs || size == Dim::Sm { 4. } else { 6. })).child(icon(name, inner)).child(label.clone());
    shaped(dressed(id, look, cx), size, label, inside)
}

/// A square button that explains itself on hover.
pub fn icon_button(id: impl Into<ElementId>, name: &str, label: impl Into<SharedString>, size: f32, look: Look, cx: &App) -> Button {
    let inner = if size <= 24. { 12. } else { 16. };
    icon_button_sized(id, name, label, size, inner, look, cx)
}

pub fn icon_button_sized(
    id: impl Into<ElementId>, name: &str, label: impl Into<SharedString>, size: f32, inner: f32, look: Look, cx: &App,
) -> Button {
    let label: SharedString = label.into();
    let button = dressed(id, look, cx)
        .size(px(size))
        .p_0()
        .rounded(px(if size <= 32. { 8. } else { 10. }))
        .accessibility_label(label.clone())
        .child(if name == "ellipsis" { div().text_size(px(18.)).line_height(px(18.)).font_weight(FontWeight::NORMAL).child("⋯").into_any_element() } else { icon(name, inner).into_any_element() });
    explained(button, label)
}

pub fn disabled(button: Button, off: bool) -> Button {
    button.disabled(off).when(off, |button| button.opacity(0.5).cursor_default())
}

pub fn tip(text: impl Into<SharedString>) -> impl Fn(&mut Window, &mut App) -> AnyView + 'static {
    let text: SharedString = text.into();
    move |window, cx| {
        let c = colors(cx);
        Tooltip::new(text.clone())
            .bg(c.foreground)
            .text_color(c.background)
            .text_size(px(12.))
            .border_0()
            .px(px(12.))
            .py(px(6.))
            .rounded(px(8.))
            .max_w(px(320.))
            .build(window, cx)
    }
}

pub fn spinner(size: f32) -> impl IntoElement {
    icon("loader-circle", size).with_animation("spin", Animation::new(Duration::from_secs(1)).repeat(), |icon, delta| {
        icon.rotate(percentage(delta))
    })
}

pub fn skeleton(cx: &App) -> Div {
    div().bg(colors(cx).muted).rounded(px(8.)).flex_shrink_0()
}

pub fn text_input(state: &Entity<InputState>, cx: &App) -> Input {
    let c = colors(cx);
    Input::new(state)
        .h(px(36.))
        .text_size(px(14.))
        .rounded(px(10.))
        .bg(if c.dark { c.input.opacity(0.3) } else { c.background })
        .border_color(c.input)
}

pub fn alert(text: impl Into<SharedString>, cx: &App) -> Div {
    let c = colors(cx);
    div()
        .rounded(px(10.))
        .border_1()
        .border_color(c.destructive.opacity(0.3))
        .bg(c.destructive.opacity(0.05))
        .px(px(12.))
        .py(px(8.))
        .text_size(px(14.))
        .line_height(px(20.))
        .text_color(c.destructive)
        .child(text.into())
}

/// "99+" past ninety-nine.
pub fn count_label(count: u32) -> String {
    if count > 99 { "99+".into() } else { count.to_string() }
}

/// The small round counter on icons.
pub fn small_count(label: impl Into<SharedString>, cx: &App) -> Div {
    let c = colors(cx);
    div()
        .flex()
        .items_center()
        .justify_center()
        .h(px(16.))
        .min_w(px(16.))
        .px(px(4.))
        .rounded_full()
        .bg(c.primary)
        .text_color(c.primary_foreground)
        .text_size(px(10.4))
        .line_height(px(10.4))
        .font_weight(FontWeight::BOLD)
        .child(label.into())
}

fn parse_color(text: &str) -> Option<Hsla> {
    Rgba::try_from(text).ok().map(Into::into)
}

/// The colour of a gradient at `at` (0 to 1).
fn sample(stops: &[(Hsla, f32)], at: f32) -> Hsla {
    let Some(first) = stops.first() else { return white() };
    let mut previous = *first;
    for stop in stops {
        if at <= stop.1 {
            let span = stop.1 - previous.1;
            let t = if span <= 0. { 1. } else { ((at - previous.1) / span).clamp(0., 1.) };
            let (a, b): (Rgba, Rgba) = (previous.0.into(), stop.0.into());
            return Rgba { r: a.r + (b.r - a.r) * t, g: a.g + (b.g - a.g) * t, b: a.b + (b.b - a.b) * t, a: a.a + (b.a - a.a) * t }.into();
        }
        previous = *stop;
    }
    previous.0
}

/// A person's name in their own paint. Gradients are drawn letter by letter.
pub fn name(user: &User) -> StyledText {
    let text: SharedString = user.name().to_owned().into();
    let styled = StyledText::new(text.clone());
    let Some(paint) = &user.paint else { return styled };
    let (PaintDefinition::Linear { stops, .. } | PaintDefinition::Radial { stops, .. }) = &paint.definition;
    let mut stops: Vec<_> = stops.iter().filter_map(|stop| Some((parse_color(&stop.color)?, stop.at))).collect();
    if stops.iter().any(|(_, at)| *at > 1.) {
        stops.iter_mut().for_each(|(_, at)| *at /= 100.);
    }
    if let PaintDefinition::Linear { angle, .. } = &paint.definition
        && (180. ..360.).contains(&angle.rem_euclid(360.))
    {
        stops = stops.into_iter().rev().map(|(color, at)| (color, 1. - at)).collect();
    }
    if stops.is_empty() {
        return styled;
    }
    let radial = matches!(paint.definition, PaintDefinition::Radial { .. });
    let count = text.chars().count().max(1) as f32;
    let runs = text.char_indices().enumerate().map(|(index, (start, letter))| {
        let x = (index as f32 + 0.5) / count;
        let at = if radial { (x - 0.5).abs() * 2. } else { x };
        (start..start + letter.len_utf8(), HighlightStyle { color: Some(sample(&stops, at)), ..Default::default() })
    });
    let runs: Vec<_> = runs.collect();
    styled.with_highlights(runs)
}

pub fn initials(user: &User) -> String {
    user.name().chars().take(2).collect()
}

/// A rounded picture or the first letters of a name.
/// The website rounds avatars by 30% as a "squircle". An arc this large passes through the same corner.
pub const CORNER: f32 = 0.163;
/// How large initials are next to the picture they stand in for.
const INITIALS: f32 = 0.38;

#[derive(IntoElement)]
pub struct Avatar {
    user: User,
    size: Pixels,
    ring: Option<(f32, Hsla)>,
    badge: Option<(Option<Status>, Hsla)>,
    hat: bool,
    /// Grey and faint, for someone who isn't there yet.
    absent: bool,
    text: Option<Pixels>,
}

pub fn avatar(user: &User, size: f32) -> Avatar {
    Avatar { user: user.clone(), size: px(size), ring: None, badge: None, hat: false, absent: false, text: None }
}

impl Avatar {
    pub fn ring(mut self, width: f32, color: Hsla) -> Self {
        self.ring = Some((width, color));
        self
    }

    /// The status dot in the corner, cut out of `behind`.
    pub fn status(mut self, status: Option<Status>, behind: Hsla) -> Self {
        self.badge = Some((status, behind));
        self
    }

    pub fn hat(mut self, hat: bool) -> Self {
        self.hat = hat;
        self
    }

    pub fn absent(mut self) -> Self {
        self.absent = true;
        self
    }

    pub fn text(mut self, size: f32) -> Self {
        self.text = Some(px(size));
        self
    }

}

pub fn status_icon(status: Status, size: Pixels, cx: &App) -> Svg {
    let (file, color): (_, Hsla) = match status {
        Status::Online => ("online", rgb(theme::GREEN_500).into()),
        Status::Mobile => ("mobile", rgb(theme::GREEN_500).into()),
        Status::Idle => ("idle", rgb(theme::AMBER_300).into()),
        Status::Dnd => ("dnd", rgb(0xb9484a).into()),
        Status::Offline => ("offline", rgb(if colors(cx).dark { 0x71717a } else { 0xa1a1aa }).into()),
    };
    svg().path(format!("status/{file}.svg")).size(size).flex_shrink_0().text_color(color)
}

pub fn status_label(status: Status) -> &'static str {
    match status {
        Status::Online => "Online",
        Status::Mobile => "Online on mobile",
        Status::Idle => "Idle",
        Status::Dnd => "Do Not Disturb",
        Status::Offline => "Offline",
    }
}

impl RenderOnce for Avatar {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let c = colors(cx);
        let size = self.size;
        let radius = size * CORNER;
        let picture = self.user.avatar_url.as_deref().and_then(|url| face(url, gpui_kit::size(size, size), window, cx));
        let text = self.text.unwrap_or(if size <= px(24.) { px(12.) } else if size < px(32.) { px(10.) } else { px(14.) });
        let absent = self.absent;
        div()
            .relative()
            .flex_shrink_0()
            .size(size)
            .when_some(self.ring, |this, (width, color)| {
                this.child(div().absolute().inset(px(-width)).rounded(radius + px(width)).bg(color))
            })
            .child(match picture {
                Some(image) => img(image).size(size).rounded(radius).object_fit(ObjectFit::Cover).grayscale(absent).when(absent, |this| this.opacity(0.6)).into_any_element(),
                None => div()
                    .size(size)
                    .rounded(radius)
                    .bg(c.muted)
                    .text_color(c.muted_foreground)
                    .flex()
                    .items_center()
                    .justify_center()
                    .overflow_hidden()
                    .text_size(text)
                    .line_height(text * 1.4)
                    .child(div().when(absent, |this| this.opacity(0.6)).child(initials(&self.user)))
                    .into_any_element(),
            })
            .child(div().absolute().inset_0().rounded(radius).border_1().border_color(c.border))
            .when(self.hat, |this| this.child(hat(size)))
            .when_some(self.badge, |this, (status, behind)| {
                let Some(status) = status else { return this };
                let dot = (size * 0.37).max(px(10.));
                this.child(
                    div()
                        .absolute()
                        .right(size * -0.06)
                        .bottom(size * -0.06)
                        .size(dot)
                        .flex()
                        .items_center()
                        .justify_center()
                        .bg(behind)
                        .rounded(if status == Status::Mobile { dot * 0.3 } else { dot })
                        .child(status_icon(status, dot * 0.74, cx)),
                )
            })
    }
}

/// The hat on a corner of an avatar of this size.
pub fn hat(size: Pixels) -> Div {
    div().absolute().top(size * -0.5).left(size * 0.46).w(size).h(size * 0.83).child(img("santa-hat.svg").size_full())
}

/// A person's avatar as chats show it: with their status, and our own hat.
pub fn person_avatar(user: &User, size: f32, chat: &Chat) -> Avatar {
    avatar(user, size).text(size * INITIALS).hat(chat.christmas && user.id == chat.me.id)
}

/// One tile split into the other members' pictures.
#[derive(IntoElement)]
pub struct GroupAvatar {
    people: Vec<User>,
    size: f32,
}

pub fn group_avatar(members: &[Member], self_id: &str, size: f32) -> GroupAvatar {
    let mut people: Vec<_> = members.iter().map(|member| &member.user).filter(|user| user.id != self_id).cloned().collect();
    if people.is_empty() {
        people.extend(members.first().map(|member| member.user.clone()));
    }
    GroupAvatar { people, size }
}

/// Where each of `count` cells starts and how wide it is, with a 1px line between them.
fn cells(size: f32, count: usize) -> impl Fn(usize) -> (f32, f32) {
    let edge = move |index: usize| ((size + 1.) * index as f32 / count as f32).round();
    move |index| (edge(index), edge(index + 1) - edge(index) - 1.)
}

fn rounded<E: Styled>(element: E, [top_left, top_right, bottom_left, bottom_right]: [Pixels; 4]) -> E {
    element.rounded_tl(top_left).rounded_tr(top_right).rounded_bl(bottom_left).rounded_br(bottom_right)
}

impl RenderOnce for GroupAvatar {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let c = colors(cx);
        let columns = match self.people.len() {
            0 | 1 => 1,
            2..=4 => 2,
            _ => 3,
        };
        let rows = if self.people.len() == 2 { 1 } else { columns };
        let (across, down) = (cells(self.size, columns), cells(self.size, rows));
        let radius = px(self.size * CORNER);
        // A rounded box doesn't clip what's inside it here, so the outer tiles are rounded themselves.
        let tiles: Vec<_> = self
            .people
            .iter()
            .take(columns * rows)
            .enumerate()
            .map(|(index, user)| {
                let (column, row) = (index % columns, index / columns);
                let ((x, width), (y, height)) = (across(column), down(row));
                let (left, right, top, bottom) = (column == 0, column + 1 == columns, row == 0, row + 1 == rows);
                let corner = |outer: bool| if outer { radius } else { px(0.) };
                let corners = [corner(left && top), corner(right && top), corner(left && bottom), corner(right && bottom)];
                let tile = rounded(div().absolute().left(px(x)).top(px(y)).w(px(width)).h(px(height)).overflow_hidden(), corners);
                match user.avatar_url.as_deref().and_then(|url| face(url, size(px(width), px(height)), window, cx)) {
                    Some(image) => tile.child(rounded(img(image).size_full().object_fit(ObjectFit::Cover), corners)),
                    None => tile
                        .bg(c.muted)
                        .text_color(c.muted_foreground)
                        .flex()
                        .items_center()
                        .justify_center()
                        .text_size(px(width * INITIALS))
                        .line_height(px(width * INITIALS * 1.4))
                        .child(div().flex_shrink_0().child(initials(user))),
                }
            })
            .collect();
        div().relative().flex_shrink_0().size(px(self.size)).rounded(radius).bg(black()).children(tiles)
    }
}

/// Overlapping avatars with a "+N" for anyone past the first few.
pub fn people_avatars(people: &[User], size: f32, max: usize, cx: &App) -> Div {
    let c = colors(cx);
    let shown = if people.len() > max { max - 1 } else { people.len() };
    let hidden = people.len() - shown;
    div()
        .flex()
        .children(people[..shown].iter().enumerate().map(|(index, user)| {
            div().when(index > 0, |this| this.ml(px(-8.))).child(avatar(user, size).ring(2., c.background))
        }))
        .when(hidden > 0, |this| {
            this.child(
                div()
                    .ml(px(-8.))
                    .size(px(size))
                    .rounded(px(size * CORNER))
                    .border_2()
                    .border_color(c.background)
                    .bg(c.muted)
                    .text_color(c.muted_foreground)
                    .text_size(px(12.))
                    .flex()
                    .items_center()
                    .justify_center()
                    .child(format!("+{hidden}")),
            )
        })
}

pub fn round_icon(name: &str, cx: &App) -> Div {
    let c = colors(cx);
    div()
        .size(px(48.))
        .rounded_full()
        .bg(c.muted)
        .text_color(c.muted_foreground)
        .flex()
        .items_center()
        .justify_center()
        .child(icon(name, 24.))
}

/// Copies text and shows a tick for a moment.
pub struct CopyButton {
    text: SharedString,
    copied: bool,
}

impl CopyButton {
    pub fn new(text: impl Into<SharedString>) -> Self {
        Self { text: text.into(), copied: false }
    }

    pub fn copy(&mut self, cx: &mut Context<Self>) {
        cx.write_to_clipboard(ClipboardItem::new_string(self.text.to_string()));
        self.copied = true;
        cx.notify();
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(Duration::from_millis(1500)).await;
            let _ = this.update(cx, |this, cx| {
                this.copied = false;
                cx.notify();
            });
        })
        .detach();
    }
}

impl Render for CopyButton {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let (name, label) = if self.copied { ("check", "Copied") } else { ("copy", "Copy code") };
        icon_button("copy", name, label, 32., Look::Ghost, cx).on_click(cx.listener(|this, _, _, cx| this.copy(cx)))
    }
}

/// A security code with its copy button.
#[derive(IntoElement)]
pub struct CodeBlock {
    id: ElementId,
    code: SharedString,
}

impl CodeBlock {
    pub fn new(id: impl Into<ElementId>, code: impl Into<SharedString>) -> Self {
        Self { id: id.into(), code: code.into() }
    }
}

impl RenderOnce for CodeBlock {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let c = colors(cx);
        let code = self.code;
        let copy = window.use_keyed_state(self.id, cx, |_, _| CopyButton::new(code.clone()));
        copy.update(cx, |copy, _| copy.text = code.clone());
        div()
            .flex()
            .items_start()
            .gap(px(8.))
            .rounded(px(14.))
            .border_1()
            .border_color(c.border)
            .bg(c.muted.opacity(0.4))
            .py(px(8.))
            .pr(px(6.))
            .pl(px(14.))
            .child(div().flex_1().min_w_0().py(px(4.)).font_family(mono(cx)).text_size(px(14.)).line_height(px(22.75)).child(code))
            .child(copy)
    }
}

/// The website's dialog frame.
pub fn styled_dialog(dialog: Dialog, width: f32, cx: &App) -> Dialog {
    theme::color_emoji(dialog).w(px(width)).centered().rounded(px(14.)).bg(colors(cx).card)
}

pub fn mono(cx: &App) -> SharedString {
    gpui_kit::component::Theme::global(cx).mono_font_family.clone()
}

/// What a confirmation asks, in the website's words.
pub struct Question {
    pub title: SharedString,
    pub description: SharedString,
    pub confirm: SharedString,
    pub destructive: bool,
}

type Action = Rc<dyn Fn(&mut Window, &mut App) -> Task<std::result::Result<(), String>>>;

struct Confirmation {
    question: Question,
    action: Action,
    pending: bool,
    error: SharedString,
}

/// Asks before doing something; stays open and explains when it fails.
pub fn confirm(
    question: Question,
    window: &mut Window,
    cx: &mut App,
    action: impl Fn(&mut Window, &mut App) -> Task<std::result::Result<(), String>> + 'static,
) {
    let view = cx.new(|_| Confirmation { question, action: Rc::new(action), pending: false, error: SharedString::default() });
    window.open_dialog(cx, move |dialog, _, cx| {
        let c = colors(cx);
        theme::color_emoji(dialog).w(px(384.)).p_0().gap_0().centered().close_button(false).rounded(px(14.)).bg(c.card).child(view.clone())
    });
}

impl Render for Confirmation {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let look = if self.question.destructive { Look::Destructive } else { Look::Primary };
        div()
            .child(
                div()
                    .p(px(16.))
                    .flex()
                    .flex_col()
                    .gap(px(6.))
                    .child(dialog_title(self.question.title.clone()))
                    .child(div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(self.question.description.clone()))
                    .when(!self.error.is_empty(), |this| {
                        this.child(div().pt(px(8.)).text_size(px(14.)).text_color(c.destructive).child(self.error.clone()))
                    }),
            )
            .child(
                dialog_footer(cx)
                    .child(disabled(button("cancel", "Cancel", Look::Outline, Dim::Normal, cx), self.pending).on_click(|_, window, cx| window.close_dialog(cx)))
                    .child(disabled(button("confirm", self.question.confirm.clone(), look, Dim::Normal, cx), self.pending).on_click(cx.listener(
                        |this, _, window, cx| {
                            this.pending = true;
                            this.error = SharedString::default();
                            cx.notify();
                            let work = (this.action.clone())(window, cx);
                            cx.spawn_in(window, async move |this, cx| {
                                let result = work.await;
                                let _ = this.update_in(cx, |this, window, cx| {
                                    this.pending = false;
                                    match result {
                                        Ok(()) => window.close_dialog(cx),
                                        Err(error) => this.error = error.into(),
                                    }
                                    cx.notify();
                                });
                            })
                            .detach();
                        },
                    ))),
            )
    }
}

pub fn dialog_title(text: impl Into<SharedString>) -> Div {
    div().font_family(HEADING).text_size(px(16.)).line_height(px(16.)).font_weight(FontWeight::MEDIUM).child(text.into())
}

pub fn dialog_footer(cx: &App) -> Div {
    let c = colors(cx);
    div()
        .flex()
        .justify_end()
        .gap(px(8.))
        .p(px(16.))
        .border_t_1()
        .border_color(c.border)
        .bg(c.muted.opacity(0.5))
        .rounded_b(px(13.))
}

/// A row in the account menu.
pub fn menu_row(id: impl Into<ElementId>, name: &str, label: impl Into<SharedString>, destructive: bool, cx: &App) -> Stateful<Div> {
    let c = colors(cx);
    div()
        .id(id)
        .flex()
        .items_center()
        .gap(px(12.))
        .h(px(40.))
        .w_full()
        .px(px(12.))
        .rounded(px(10.))
        .text_size(px(14.))
        .font_weight(FontWeight::MEDIUM)
        .cursor_pointer()
        .when(destructive, |this| this.text_color(c.destructive))
        .hover(|this| this.bg(if destructive { c.destructive.opacity(0.1) } else { c.muted }))
        .child(icon(name, 16.).text_color(if destructive { c.destructive } else { c.muted_foreground }))
        .child(label.into())
}

/// A borderless button around any small element.
pub fn icon_only(id: impl Into<ElementId>, child: impl IntoElement, label: impl Into<SharedString>, cx: &App) -> Button {
    dressed(id, Look::Ghost, cx).size(px(36.)).p_0().border_0().rounded(px(10.8)).accessibility_label(label).child(child)
}
