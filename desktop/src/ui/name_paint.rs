//! Paints the web's name gradients through the native shaped glyph masks.

use std::{
    collections::{HashMap, VecDeque, hash_map::DefaultHasher},
    hash::{Hash, Hasher},
    sync::Arc,
    time::Instant,
};

use gpui_kit::*;

use super::{chat::render_image, kit::css_easing, theme::colors};
use crate::{
    screen::Picture,
    types::{PaintDefinition, User},
};

const PHASES: u8 = 96;
const CACHE_SIZE: usize = 96;

pub struct PaintRenderer {
    platform: Arc<dyn PlatformTextSystem>,
    animation_epoch: Instant,
    paints_disabled: bool,
    animations_disabled: bool,
    images: VecDeque<(u64, Arc<RenderImage>)>,
    glyphs: HashMap<RenderGlyphParams, (Bounds<DevicePixels>, Vec<u8>)>,
}

impl Global for PaintRenderer {}

pub fn install(platform: Arc<dyn PlatformTextSystem>, cx: &mut App) {
    cx.set_global(PaintRenderer {
        platform,
        animation_epoch: Instant::now(),
        paints_disabled: false,
        animations_disabled: false,
        images: VecDeque::new(),
        glyphs: HashMap::new(),
    });
}

pub fn set_preferences(user: &User, cx: &mut App) {
    if cx.has_global::<PaintRenderer>() {
        let renderer = cx.global_mut::<PaintRenderer>();
        renderer.paints_disabled = user.name_paints_disabled;
        renderer.animations_disabled = user.name_paint_animations_disabled;
    }
}

#[derive(Clone, Copy, Hash)]
enum Shape {
    Linear { angle: u32, stepped: bool },
    Circle,
    Ellipse,
}

struct Gradient {
    shape: Shape,
    stops: Vec<(f32, Rgba)>,
}

impl Gradient {
    fn new(definition: &PaintDefinition) -> Option<Self> {
        let (shape, stops) = match definition {
            PaintDefinition::Linear {
                angle,
                interpolation,
                stops,
            } => {
                if !angle.is_finite() {
                    return None;
                }
                (
                    Shape::Linear {
                        angle: angle.to_bits(),
                        stepped: interpolation.as_deref() == Some("step"),
                    },
                    stops,
                )
            }
            PaintDefinition::Radial { shape, stops } => (
                if shape == "circle" {
                    Shape::Circle
                } else {
                    Shape::Ellipse
                },
                stops,
            ),
        };
        let mut stops: Vec<_> = stops
            .iter()
            .filter_map(|stop| {
                let rgba = Rgba::try_from(stop.color.as_str()).ok()?;
                stop.at.is_finite().then_some((stop.at, rgba))
            })
            .collect();
        if stops.is_empty() {
            return None;
        }
        if stops.iter().any(|(at, _)| *at > 1.) {
            for (at, _) in &mut stops {
                *at /= 100.;
            }
        }
        let mut previous = 0_f32;
        for (at, _) in &mut stops {
            *at = at.clamp(previous, 1.);
            previous = *at;
        }
        Some(Self { shape, stops })
    }

    fn stepped(&self) -> bool {
        matches!(self.shape, Shape::Linear { stepped: true, .. })
    }

    fn offset(&self, x: f32, y: f32, w: f32, h: f32) -> f32 {
        match self.shape {
            Shape::Linear { angle, .. } => {
                let (dx, cos) = f32::from_bits(angle).to_radians().sin_cos();
                let dy = -cos;
                0.5 + ((x - w / 2.) * dx + (y - h / 2.) * dy) / (dx.abs() * w + dy.abs() * h)
            }
            Shape::Circle => (x - w / 2.).hypot(y - h / 2.) / (w.hypot(h) / 2.),
            Shape::Ellipse => ((2. * x / w - 1.).hypot(2. * y / h - 1.)) / 2_f32.sqrt(),
        }
    }

    fn sample(&self, at: f32, stops: &[(f32, Rgba)]) -> Rgba {
        let after = stops.partition_point(|(offset, _)| *offset <= at);
        match (
            after.checked_sub(1).and_then(|i| stops.get(i)),
            stops.get(after),
        ) {
            (None, _) => stops[0].1,
            (Some((_, color)), _) if self.stepped() => *color,
            (Some((a, first)), Some((b, last))) => mix(*first, *last, (at - a) / (b - a)),
            (Some((_, color)), None) => *color,
        }
    }
}

fn mix(a: Rgba, b: Rgba, t: f32) -> Rgba {
    let mix = |left, right| left * (1. - t) + right * t;
    Rgba {
        r: mix(a.r, b.r),
        g: mix(a.g, b.g),
        b: mix(a.b, b.b),
        a: mix(a.a, b.a),
    }
}

fn mix_oklab(first: Rgba, last: Rgba, t: f32) -> Rgba {
    let lab = |color: Rgba| {
        let linear = |channel: f32| {
            if channel <= 0.04045 {
                channel / 12.92
            } else {
                ((channel + 0.055) / 1.055).powf(2.4)
            }
        };
        let [r, g, b] = [color.r, color.g, color.b].map(linear);
        let l = (0.412_221_46 * r + 0.536_332_55 * g + 0.051_445_995 * b).cbrt();
        let m = (0.211_903_5 * r + 0.680_699_5 * g + 0.107_396_96 * b).cbrt();
        let s = (0.088_302_46 * r + 0.281_718_85 * g + 0.629_978_7 * b).cbrt();
        [
            0.210_454_26 * l + 0.793_617_8 * m - 0.004_072_047 * s,
            1.977_998_5 * l - 2.428_592_2 * m + 0.450_593_7 * s,
            0.025_904_037 * l + 0.782_771_77 * m - 0.808_675_77 * s,
        ]
    };
    let [l, a, b] = lab(first);
    let [other_l, other_a, other_b] = lab(last);
    let [l, a, b] = [
        l + (other_l - l) * t,
        a + (other_a - a) * t,
        b + (other_b - b) * t,
    ];
    super::theme::oklch(l, a.hypot(b), b.atan2(a).to_degrees()).into()
}

pub fn name(user: &User) -> PaintedName {
    PaintedName {
        text: StyledText::new(user.name().to_owned()),
        gradient: user
            .paint
            .as_ref()
            .and_then(|paint| Gradient::new(&paint.definition)),
    }
}

pub struct PaintedName {
    text: StyledText,
    gradient: Option<Gradient>,
}

fn line_is_visible(line: Bounds<Pixels>, clip: Bounds<Pixels>) -> bool {
    let visible = line.intersect(&clip);
    visible.size.width > px(0.) && visible.size.height > px(0.)
}

impl Element for PaintedName {
    type RequestLayoutState = ();
    type PrepaintState = ();

    fn id(&self) -> Option<ElementId> {
        None
    }

    fn source_location(&self) -> Option<&'static core::panic::Location<'static>> {
        None
    }

    fn request_layout(
        &mut self,
        id: Option<&GlobalElementId>,
        inspector: Option<&InspectorElementId>,
        window: &mut Window,
        cx: &mut App,
    ) -> (LayoutId, Self::RequestLayoutState) {
        self.text.request_layout(id, inspector, window, cx)
    }

    fn prepaint(
        &mut self,
        id: Option<&GlobalElementId>,
        inspector: Option<&InspectorElementId>,
        bounds: Bounds<Pixels>,
        _: &mut Self::RequestLayoutState,
        window: &mut Window,
        cx: &mut App,
    ) {
        self.text
            .prepaint(id, inspector, bounds, &mut (), window, cx);
    }

    fn paint(
        &mut self,
        id: Option<&GlobalElementId>,
        inspector: Option<&InspectorElementId>,
        bounds: Bounds<Pixels>,
        _: &mut Self::RequestLayoutState,
        _: &mut Self::PrepaintState,
        window: &mut Window,
        cx: &mut App,
    ) {
        let Some(gradient) = self.gradient.as_ref() else {
            return self
                .text
                .paint(id, inspector, bounds, &mut (), &mut (), window, cx);
        };
        let layout = self.text.layout();
        let lines = layout.line_layouts();
        if cx
            .try_global::<PaintRenderer>()
            .is_none_or(|renderer| renderer.paints_disabled)
            || lines.iter().any(|line| !line.wrap_boundaries.is_empty())
        {
            return self
                .text
                .paint(id, inspector, bounds, &mut (), &mut (), window, cx);
        }

        let viewport = Bounds {
            origin: point(px(0.), px(0.)),
            size: window.viewport_size(),
        };
        let clip = window.content_mask().bounds.intersect(&viewport);
        let renderer = cx.global::<PaintRenderer>();
        let reduced = cx.reduce_motion() || renderer.animations_disabled;
        let animate = !reduced && window.is_window_active();
        let phase = if animate {
            ((renderer.animation_epoch.elapsed().as_secs_f32() % 4.) / 4. * f32::from(PHASES)) as u8
        } else {
            0
        };

        let mut painted = false;
        let mut origin = layout.bounds().origin;
        let line_height = layout.line_height();
        for wrapped in lines {
            let line = &wrapped.unwrapped_layout;
            let spare = layout.bounds().size.width - line.width;
            let x = match window.text_style().text_align {
                TextAlign::Left => px(0.),
                TextAlign::Center => spare / 2.,
                TextAlign::Right => spare,
            };
            let line_origin = origin + point(x, px(0.));
            if line_is_visible(
                Bounds {
                    origin: line_origin,
                    size: size(line.width, line_height),
                },
                clip,
            ) {
                painted = true;
                paint_line(
                    gradient,
                    line,
                    line_origin,
                    line_height,
                    reduced,
                    phase,
                    window,
                    cx,
                );
            }
            origin.y += line_height;
        }
        if painted && animate {
            window.request_animation_frame();
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn paint_line(
    gradient: &Gradient,
    line: &LineLayout,
    origin: Point<Pixels>,
    height: Pixels,
    reduced: bool,
    phase: u8,
    window: &mut Window,
    cx: &mut App,
) {
    let scale = window.scale_factor();
    let w = f32::from(line.width) * scale;
    let h = f32::from(height) * scale;
    if w <= 0. || h <= 0. {
        return;
    }
    let baseline = (height - line.ascent - line.descent) / 2. + line.ascent;
    let foreground: Rgba = colors(cx).foreground.into();
    let renderer = cx.global_mut::<PaintRenderer>();
    let mut key = DefaultHasher::new();
    gradient.shape.hash(&mut key);
    reduced.hash(&mut key);
    phase.hash(&mut key);
    [
        w,
        h,
        f32::from(line.font_size),
        f32::from(baseline),
        scale,
        foreground.r,
        foreground.g,
        foreground.b,
    ]
    .map(f32::to_bits)
    .hash(&mut key);
    for (offset, color) in &gradient.stops {
        [*offset, color.r, color.g, color.b, color.a]
            .map(f32::to_bits)
            .hash(&mut key);
    }
    for run in &line.runs {
        run.font_id.hash(&mut key);
        for glyph in run.glyphs.iter().filter(|glyph| !glyph.is_emoji) {
            glyph.id.hash(&mut key);
            glyph.position.hash(&mut key);
        }
    }
    let key = key.finish();
    let mut dropped = None;
    let image = if let Some(index) = renderer.images.iter().position(|(id, _)| *id == key) {
        let entry = renderer.images.remove(index).unwrap();
        let image = entry.1.clone();
        renderer.images.push_back(entry);
        Some(image)
    } else {
        let image = rasterize(
            renderer, gradient, line, baseline, w, h, scale, foreground, reduced, phase,
        );
        if let Some(image) = &image {
            if renderer.images.len() >= CACHE_SIZE {
                dropped = renderer.images.pop_front().map(|(_, image)| image);
            }
            renderer.images.push_back((key, image.clone()));
        }
        image
    };
    if let Some(image) = dropped {
        cx.drop_image(image, Some(window));
    }
    if let Some(image) = image {
        let dimensions = image.size(0);
        let pad = (4. * scale).ceil() / scale;
        let bounds = Bounds {
            origin: origin - point(px(pad), px(pad)),
            size: size(
                px(dimensions.width.0 as f32 / scale),
                px(dimensions.height.0 as f32 / scale),
            ),
        };
        let _ = window.paint_image(bounds, bounds, Corners::default(), image, 0, false);
    } else {
        for run in &line.runs {
            for glyph in run.glyphs.iter().filter(|glyph| !glyph.is_emoji) {
                let _ = window.paint_glyph(
                    origin + point(glyph.position.x, baseline + glyph.position.y),
                    run.font_id,
                    glyph.id,
                    line.font_size,
                    foreground.into(),
                );
            }
        }
    }
    for run in &line.runs {
        for glyph in run.glyphs.iter().filter(|glyph| glyph.is_emoji) {
            let _ = window.paint_emoji(
                origin + point(glyph.position.x, baseline + glyph.position.y),
                run.font_id,
                glyph.id,
                line.font_size,
            );
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn rasterize(
    renderer: &mut PaintRenderer,
    gradient: &Gradient,
    line: &LineLayout,
    baseline: Pixels,
    w: f32,
    h: f32,
    scale: f32,
    foreground: Rgba,
    reduced: bool,
    phase: u8,
) -> Option<Arc<RenderImage>> {
    let pad = (4. * scale).ceil() as i32;
    let width = w.ceil() as i32 + pad * 2;
    let height = h.ceil() as i32 + pad * 2;
    if width > 4096 || height > 256 {
        return None;
    }
    let mut pixels = vec![0_u8; width as usize * height as usize * 4];
    let stops: Vec<_> = gradient
        .stops
        .iter()
        .map(|(at, color)| {
            (
                *at,
                if gradient.stepped() {
                    mix_oklab(*color, foreground, 0.4)
                } else {
                    *color
                },
            )
        })
        .collect();
    let phase = f32::from(phase) / f32::from(PHASES);
    let sweep = css_easing(phase, 0.42, 0., 0.58, 1.);
    let stripe = f32::from(line.font_size) * scale * 3.;
    for run in &line.runs {
        for glyph in run.glyphs.iter().filter(|glyph| !glyph.is_emoji) {
            let params = RenderGlyphParams {
                font_id: run.font_id,
                glyph_id: glyph.id,
                font_size: line.font_size,
                subpixel_variant: point(0, 0),
                scale_factor: scale,
                is_emoji: false,
                subpixel_rendering: false,
                dilation: 0,
            };
            if renderer.glyphs.len() >= 2048 {
                renderer.glyphs.clear();
            }
            let glyphs = &mut renderer.glyphs;
            if !glyphs.contains_key(&params) {
                let Ok(bounds) = renderer.platform.glyph_raster_bounds(&params) else {
                    continue;
                };
                if bounds.size.width.0 <= 0 || bounds.size.height.0 <= 0 {
                    continue;
                }
                let Ok((size, data)) = renderer.platform.rasterize_glyph(&params, bounds) else {
                    continue;
                };
                if data.len() != (size.width.0 * size.height.0) as usize {
                    continue;
                }
                glyphs.insert(params.clone(), (Bounds { size, ..bounds }, data));
            }
            let (bounds, alpha) = &glyphs[&params];
            let left =
                pad + (f32::from(glyph.position.x) * scale).round() as i32 + bounds.origin.x.0;
            let top = pad
                + (f32::from(baseline + glyph.position.y) * scale).round() as i32
                + bounds.origin.y.0;
            for (i, coverage) in alpha
                .iter()
                .copied()
                .enumerate()
                .filter(|(_, alpha)| *alpha != 0)
            {
                let x = left + i as i32 % bounds.size.width.0;
                let y = top + i as i32 / bounds.size.width.0;
                if x < 0 || x >= width || y < 0 || y >= height {
                    continue;
                }
                let (sx, sy) = (x as f32 - pad as f32 + 0.5, y as f32 - pad as f32 + 0.5);
                let mut color = if gradient.stepped() && !reduced {
                    let x = (sx - stripe * phase).rem_euclid(stripe);
                    gradient.sample(gradient.offset(x, sy, stripe, h), &stops)
                } else {
                    gradient.sample(gradient.offset(sx, sy, w, h), &stops)
                };
                if !gradient.stepped() && phase > 0. {
                    let position = (sx / w + 1.5 * (1. - sweep)) / 2.5;
                    let highlight = (1. - (position - 0.5).abs() / 0.08).clamp(0., 1.);
                    color = mix(color, white().into(), highlight * 0.22);
                }
                let pixel = ((y * width + x) * 4) as usize;
                let a = (f32::from(coverage) * color.a) as u16;
                let previous = u16::from(pixels[pixel + 3]);
                pixels[pixel..pixel + 4].copy_from_slice(&[
                    (color.b * 255.).round() as u8,
                    (color.g * 255.).round() as u8,
                    (color.r * 255.).round() as u8,
                    (a + previous * (255 - a) / 255) as u8,
                ]);
            }
        }
    }
    if !pixels.chunks_exact(4).any(|pixel| pixel[3] != 0) {
        return None;
    }
    render_image(Picture {
        width: width as u32,
        height: height as u32,
        data: pixels,
    })
}

#[cfg(all(test, target_os = "linux"))]
mod tests {
    use super::*;
    use core::prelude::v1::test;
    use std::borrow::Cow;

    #[test]
    fn clipped_names_stop_painting_at_the_scroll_viewport_edges() {
        let viewport = Bounds {
            origin: point(px(0.), px(40.)),
            size: size(px(260.), px(200.)),
        };
        let name_at = |y| Bounds {
            origin: point(px(16.), px(y)),
            size: size(px(80.), px(20.)),
        };
        assert!(!line_is_visible(name_at(20.), viewport));
        assert!(line_is_visible(name_at(21.), viewport));
        assert!(line_is_visible(name_at(239.), viewport));
        assert!(!line_is_visible(name_at(240.), viewport));
    }

    #[test]
    fn native_glyph_mask_contains_multiple_gradient_colors_in_one_letter() {
        let platform = gpui_kit::platform::current_platform(true);
        let text = platform.text_system();
        text.add_fonts(vec![Cow::Borrowed(include_bytes!(
            "../../assets/fonts/Inter-400.ttf"
        ))])
        .unwrap();
        let font_id = text.font_id(&font("Inter")).unwrap();
        let line = text.layout_line("H", px(22.), &[FontRun { len: 1, font_id }]);
        let mut renderer = PaintRenderer {
            platform: text,
            animation_epoch: Instant::now(),
            paints_disabled: false,
            animations_disabled: false,
            images: VecDeque::new(),
            glyphs: HashMap::new(),
        };
        let paint = Gradient {
            shape: Shape::Linear {
                angle: 180_f32.to_bits(),
                stepped: false,
            },
            stops: vec![(0., rgb(0xff0000)), (1., rgb(0x0000ff))],
        };
        let image = rasterize(
            &mut renderer,
            &paint,
            &line,
            px(21.),
            f32::from(line.width),
            28.,
            1.,
            white().into(),
            true,
            0,
        )
        .unwrap();
        let pixels = image.as_bytes(0).unwrap();
        assert!(pixels.chunks_exact(4).any(|p| p[3] > 128 && p[2] > p[0]));
        assert!(pixels.chunks_exact(4).any(|p| p[3] > 128 && p[0] > p[2]));
        assert!(pixels.chunks_exact(4).any(|p| p[3] == 0));
    }
}
