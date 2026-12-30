//! The website's colours and type (`web/src/index.css`) as a gpui-component theme.

use std::borrow::Cow;
use std::sync::OnceLock;

use gpui_kit::component::scroll::ScrollbarMode;
use gpui_kit::component::{Theme, ThemeMode, ThemeRegistry};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use crate::store::ThemeChoice;

pub const SANS: &str = "Inter";
pub const HEADING: &str = "Source Sans 3";

/// Colours the component library has no slot for.
#[derive(Clone, Copy)]
pub struct Palette {
    pub dark: bool,
    pub background: Hsla,
    pub foreground: Hsla,
    pub card: Hsla,
    pub primary: Hsla,
    pub primary_foreground: Hsla,
    pub secondary: Hsla,
    pub secondary_foreground: Hsla,
    pub muted: Hsla,
    pub muted_foreground: Hsla,
    pub destructive: Hsla,
    pub border: Hsla,
    pub input: Hsla,
    pub ring: Hsla,
    pub mention: Hsla,
    pub mention_surface: Hsla,
}

impl Global for Palette {}

pub fn oklch(l: f32, c: f32, h: f32) -> Hsla {
    let (sin, cos) = h.to_radians().sin_cos();
    let (a, b) = (c * cos, c * sin);
    let long = (l + 0.396_337_78 * a + 0.215_803_76 * b).powi(3);
    let medium = (l - 0.105_561_346 * a - 0.063_854_17 * b).powi(3);
    let short = (l - 0.089_484_18 * a - 1.291_485_5 * b).powi(3);
    let encode = |x: f32| {
        let x = x.clamp(0., 1.);
        if x <= 0.003_130_8 { 12.92 * x } else { 1.055 * x.powf(1. / 2.4) - 0.055 }
    };
    Rgba {
        r: encode(4.076_741_7 * long - 3.307_711_6 * medium + 0.230_969_94 * short),
        g: encode(-1.268_438 * long + 2.609_757_4 * medium - 0.341_319_38 * short),
        b: encode(-0.004_196_086_3 * long - 0.703_418_6 * medium + 1.707_614_7 * short),
        a: 1.,
    }
    .into()
}

fn gray(l: f32) -> Hsla {
    oklch(l, 0., 0.)
}

impl Palette {
    const fn choose(choice: ThemeChoice, system_dark: bool) -> bool {
        match choice {
            ThemeChoice::System => system_dark,
            ThemeChoice::Light => false,
            ThemeChoice::Dark => true,
        }
    }

    fn new(dark: bool) -> Self {
        if dark {
            Self {
                dark,
                background: gray(0.1776),
                foreground: gray(0.985),
                card: gray(0.205),
                primary: oklch(0.7801, 0.214, 149.42),
                primary_foreground: gray(0.2393),
                secondary: oklch(0.2503, 0.0452, 155.17),
                secondary_foreground: gray(0.985),
                muted: gray(0.269),
                muted_foreground: gray(0.708),
                destructive: oklch(0.704, 0.191, 22.216),
                border: white().opacity(0.1),
                input: white().opacity(0.2),
                ring: gray(0.65),
                mention: oklch(0.82, 0.2, 150.),
                mention_surface: oklch(0.78, 0.21, 150.).opacity(0.16),
            }
        } else {
            Self {
                dark,
                background: gray(1.),
                foreground: gray(0.145),
                card: gray(1.),
                primary: gray(0.205),
                primary_foreground: gray(0.985),
                secondary: gray(0.97),
                secondary_foreground: gray(0.205),
                muted: gray(0.955),
                muted_foreground: gray(0.49),
                destructive: oklch(0.577, 0.245, 27.325),
                border: gray(0.922),
                input: gray(0.84),
                ring: gray(0.6),
                mention: oklch(0.52, 0.17, 150.),
                mention_surface: oklch(0.72, 0.19, 150.).opacity(0.14),
            }
        }
    }
}

/// Where coloured emoji come from, if the text engine has to be told.
static EMOJI_FONT: OnceLock<String> = OnceLock::new();

/// Prefers coloured emoji over the plain ones some text fonts have.
pub fn color_emoji<E: Styled>(mut element: E) -> E {
    if let Some(font) = EMOJI_FONT.get() {
        element.text_style().font_fallbacks = Some(FontFallbacks::from_fonts(vec![font.clone()]));
    }
    element
}

/// The font for text that is nothing but emoji.
pub fn emoji_font() -> Option<SharedString> {
    EMOJI_FONT.get().map(|font| font.clone().into())
}

/// A box for a single emoji.
pub fn emoji(text: impl Into<SharedString>) -> Div {
    div().when_some(emoji_font(), |this, font| this.font_family(font)).child(text.into())
}

/// Shorthand for the colours in effect.
pub fn colors(cx: &App) -> Palette {
    *cx.global::<Palette>()
}

/// Flattens a translucent colour onto the one behind it.
pub fn over(top: Hsla, bottom: Hsla) -> Hsla {
    bottom.blend(top)
}

pub const GREEN_500: u32 = 0x00c950;
pub const GREEN_600: u32 = 0x00a63e;
pub const RED_600: u32 = 0xe7000b;
pub const AMBER_300: u32 = 0xffd230;

fn load_fonts(cx: &App) {
    let mut fonts: Vec<Cow<'static, [u8]>> = vec![
        Cow::Borrowed(include_bytes!("../../assets/fonts/Inter-400.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/Inter-500.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/Inter-600.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/Inter-700.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/Inter-400i.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/Inter-600i.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/SourceSans3-500.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/SourceSans3-600.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/SourceSans3-700.ttf")),
        Cow::Borrowed(include_bytes!("../../assets/fonts/SourceSans3-900.ttf")),
    ];
    if cfg!(target_os = "linux") && let Some((family, font)) = super::emoji_font::load() {
        fonts.push(font);
        let _ = EMOJI_FONT.set(family);
    }
    if let Err(error) = cx.text_system().add_fonts(fonts) {
        tracing::warn!(%error, "could not load the bundled fonts");
    }
}

pub fn init(cx: &mut App) {
    load_fonts(cx);
    // GPUI Kit probes the default monospace family using a deliberately missing font.
    // Configure an installed alternative before init so the startup probe is unnecessary.
    let families = cx.text_system().all_font_names();
    let mut theme = Theme::default();
    theme.font_family = SANS.into();
    theme.mono_font_family = [
        "JetBrains Mono", "Adwaita Mono", "Menlo", "SF Mono", "Consolas", "Cascadia Mono", "DejaVu Sans Mono",
        "Noto Sans Mono", "Liberation Mono", "Ubuntu Mono", "Courier New",
    ]
    .into_iter()
    .find(|candidate| *candidate != theme.mono_font_family.as_ref() && families.iter().any(|family| family == candidate))
    .unwrap_or(".SystemUIFont")
    .into();
    cx.set_global(theme);
    gpui_kit::init(cx);

    let registry = ThemeRegistry::global(cx);
    let (light, dark) = (registry.default_light_theme().clone(), registry.default_dark_theme().clone());
    let theme = Theme::global_mut(cx);
    theme.light_theme = light;
    theme.dark_theme = dark;
}

pub fn apply(choice: ThemeChoice, appearance: WindowAppearance, cx: &mut App) {
    let system = matches!(appearance, WindowAppearance::Dark | WindowAppearance::VibrantDark);
    let p = Palette::new(Palette::choose(choice, system));
    cx.set_global(p);
    Theme::change(if p.dark { ThemeMode::Dark } else { ThemeMode::Light }, None, cx);
    Theme::update(cx, |theme| {
        theme.font_family = SANS.into();
        theme.font_size = px(16.);
        theme.radius = px(8.);
        theme.radius_lg = px(10.);
        theme.shadow = true;
        theme.scrollbar_mode = ScrollbarMode::Hover;
        let c = &mut theme.colors;
        c.background = p.background;
        c.foreground = p.foreground;
        c.border = p.border;
        c.input = p.input;
        c.ring = p.ring;
        c.caret = p.foreground;
        c.selection = p.primary.opacity(0.35);
        c.muted = p.muted;
        c.muted_foreground = p.muted_foreground;
        c.accent = p.muted;
        c.accent_foreground = p.foreground;
        c.popover = p.card;
        c.popover_foreground = p.foreground;
        c.primary = p.primary;
        c.primary_hover = p.primary.opacity(0.8);
        c.primary_active = p.primary.opacity(0.8);
        c.primary_foreground = p.primary_foreground;
        c.button_primary = p.primary;
        c.button_primary_hover = p.primary.opacity(0.8);
        c.button_primary_active = p.primary.opacity(0.8);
        c.button_primary_foreground = p.primary_foreground;
        c.secondary = p.secondary;
        c.secondary_hover = p.secondary.blend(p.foreground.opacity(0.05));
        c.secondary_active = c.secondary_hover;
        c.secondary_foreground = p.secondary_foreground;
        c.danger = p.destructive;
        c.danger_hover = p.destructive.opacity(0.85);
        c.danger_active = p.destructive.opacity(0.85);
        c.link = p.primary;
        c.link_hover = p.primary;
        c.link_active = p.primary;
        c.sidebar = p.background;
        c.sidebar_border = p.border;
        c.sidebar_foreground = p.foreground;
        c.title_bar = p.background;
        c.title_bar_border = p.border;
        c.scrollbar = transparent_black();
        c.scrollbar_thumb = p.foreground.opacity(0.18);
        c.scrollbar_thumb_hover = p.foreground.opacity(0.3);
        c.skeleton = p.muted;
        c.slider_bar = p.primary;
        c.slider_thumb = white();
        c.switch = p.input;
        c.switch_thumb = p.background;
        c.progress_bar = p.primary;
        c.overlay = black().opacity(0.4);
        c.window_border = p.border;
    });
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn oklch_matches_the_browser() {
        let green: Rgba = oklch(0.7801, 0.214, 149.42).into();
        // Chromium paints --primary as #17dd66 give or take rounding.
        assert!((green.r * 255. - 22.).abs() < 6. && (green.g * 255. - 221.).abs() < 6. && (green.b * 255. - 102.).abs() < 6., "{green:?}");
        let gray: Rgba = oklch(0.1776, 0., 0.).into();
        assert!((gray.r * 255. - 17.).abs() < 1., "{gray:?}");
    }
}
