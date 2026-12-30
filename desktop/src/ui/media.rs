//! Pictures from the server, loaded once and shared.

use std::collections::HashMap;
use std::collections::hash_map::Entry;
use std::io::Cursor;
use std::sync::Arc;
use std::time::{Duration, Instant};

use gpui_kit::*;
use image::codecs::png::{CompressionType, FilterType, PngEncoder};
use image::{DynamicImage, ImageReader, RgbaImage, imageops};

use super::chat::render_image;
use super::files::{is_animated, upright};
use super::{RUNTIME, go};
use crate::api::{Api, Request};
use crate::screen;

/// How long a picture that couldn't be loaded rests before the next try.
const RETRY: Duration = Duration::from_secs(30);
/// Larger pictures are refused, as a small file can claim any size.
const MAX_PIXELS: u64 = 64_000_000;

/// Avatars are kept at most this large, which covers the biggest one on a double-scale screen.
const FACE: u32 = 256;

enum Loaded<T> {
    Loading,
    Failed(Instant),
    /// Not a picture we can draw.
    Unreadable,
    Ready(T),
}

/// Whether to fetch what's in this place of the cache.
fn wanted<T>(known: Option<&Loaded<T>>) -> bool {
    known.is_none_or(|known| matches!(known, Loaded::Failed(at) if at.elapsed() >= RETRY))
}

/// An avatar, with a copy for each size it's shown at: gpui skips pixels when it shrinks a picture, which looks grainy.
enum Face {
    Moving(Arc<Image>),
    /// Its colors are multiplied by their opacity, so that see-through pixels don't bleed into their neighbors.
    Still(DynamicImage, HashMap<(u32, u32), Arc<RenderImage>>),
}

pub struct Media {
    api: Api,
    images: HashMap<String, Loaded<Arc<Image>>>,
    faces: HashMap<String, Loaded<Face>>,
}

struct Slot(Entity<Media>);
impl Global for Slot {}

/// Guesses the format from the first bytes, as servers often mislabel pictures.
fn sniff(bytes: &[u8]) -> Option<ImageFormat> {
    Some(match bytes {
        [0x89, b'P', b'N', b'G', ..] => ImageFormat::Png,
        [0xff, 0xd8, ..] => ImageFormat::Jpeg,
        [b'G', b'I', b'F', b'8', ..] => ImageFormat::Gif,
        [b'R', b'I', b'F', b'F', _, _, _, _, b'W', b'E', b'B', b'P', ..] => ImageFormat::Webp,
        [b'B', b'M', ..] => ImageFormat::Bmp,
        [0, 0, 1, 0, ..] => ImageFormat::Ico,
        [b'I', b'I', 42, 0, ..] | [b'M', b'M', 0, 42, ..] => ImageFormat::Tiff,
        _ if bytes.starts_with(b"<svg") || bytes.starts_with(b"<?xml") => ImageFormat::Svg,
        _ => return None,
    })
}

/// Reads AVIF, which the server stores nearly every picture as, and HEIC. Neither gpui nor `image` can.
pub fn decode_heif(bytes: &[u8]) -> Option<RgbaImage> {
    if bytes.get(4..8) != Some(b"ftyp") {
        return None;
    }
    let options = heifer::Options::new().with_max_threads(4).with_max_pixels(MAX_PIXELS);
    let image = heifer::decode_srgb_rgba8(bytes, &options).inspect_err(|error| tracing::warn!(%error, "unreadable picture")).ok()?;
    RgbaImage::from_raw(image.width, image.height, image.data)
}

/// A picture gpui can draw. This may have to convert it, so it belongs on a background thread.
pub fn drawable(bytes: Vec<u8>) -> Option<Image> {
    if let Some(format) = sniff(&bytes) {
        return Some(Image::from_bytes(format, bytes));
    }
    let mut png = Vec::new();
    decode_heif(&bytes)?.write_with_encoder(PngEncoder::new_with_quality(&mut png, CompressionType::Fast, FilterType::Adaptive)).ok()?;
    Some(Image::from_bytes(ImageFormat::Png, png))
}

pub fn install(api: Api, cx: &mut App) {
    let media = cx.new(|_| Media { api, images: HashMap::new(), faces: HashMap::new() });
    cx.set_global(Slot(media));
}

/// The picture behind a server path or web address, or `None` until it has loaded.
pub fn picture(url: &str, cx: &mut App) -> Option<Arc<Image>> {
    let media = cx.try_global::<Slot>()?.0.clone();
    if let Some(Loaded::Ready(image)) = media.read(cx).images.get(url) {
        return Some(image.clone());
    }
    if wanted(media.read(cx).images.get(url)) {
        let read = |bytes| drawable(bytes).map(Arc::new);
        media.update(cx, |media, cx| media.load(url.to_owned(), read, |media| &mut media.images, cx));
    }
    None
}

/// The avatar behind an address, cut to the size it's shown at, or `None` until it has loaded.
pub fn face(url: &str, size: Size<Pixels>, window: &Window, cx: &mut App) -> Option<ImageSource> {
    let media = cx.try_global::<Slot>()?.0.clone();
    if wanted(media.read(cx).faces.get(url)) {
        media.update(cx, |media, cx| media.load(url.to_owned(), read_face, |media| &mut media.faces, cx));
    }
    let dots = |length: Pixels| (f32::from(length) * window.scale_factor()).round().max(1.) as u32;
    let size = (dots(size.width), dots(size.height));
    media.update(cx, |media, _| match media.faces.get_mut(url)? {
        Loaded::Ready(Face::Moving(image)) => Some(image.clone().into()),
        Loaded::Ready(Face::Still(face, copies)) => {
            if let Entry::Vacant(place) = copies.entry(size) {
                place.insert(render_image(cut(face, size))?);
            }
            Some(copies[&size].clone().into())
        }
        _ => None,
    })
}

fn read_face(bytes: Vec<u8>) -> Option<Face> {
    if bytes.starts_with(b"GIF8") || (bytes.starts_with(b"RIFF") && is_animated("image/webp", &bytes)) {
        return Some(Face::Moving(Arc::new(drawable(bytes)?)));
    }
    let Some(picture) = upright(&bytes) else {
        // The formats only gpui reads, like SVG.
        return Some(Face::Moving(Arc::new(drawable(bytes)?)));
    };
    let mut pixels = picture.into_rgba8();
    for pixel in pixels.pixels_mut() {
        let alpha = pixel.0[3] as u32;
        pixel.0[..3].iter_mut().for_each(|color| *color = ((*color as u32 * alpha + 127) / 255) as u8);
    }
    let mut face = DynamicImage::from(pixels);
    if face.width().min(face.height()) > FACE {
        face = face.resize_to_fill(FACE, FACE, imageops::FilterType::Triangle);
    }
    Some(Face::Still(face, HashMap::new()))
}

/// An avatar at exactly this size, as the BGRA gpui wants.
fn cut(face: &DynamicImage, (width, height): (u32, u32)) -> screen::Picture {
    let mut pixels = face.resize_to_fill(width, height, imageops::FilterType::Triangle).into_rgba8();
    for pixel in pixels.pixels_mut() {
        let alpha = (pixel.0[3] as u32).max(1);
        pixel.0[..3].iter_mut().for_each(|color| *color = (*color as u32 * 255 / alpha).min(255) as u8);
        pixel.0.swap(0, 2);
    }
    screen::Picture { width, height, data: pixels.into_raw() }
}

/// Supplies the frame height after layout has constrained its width.
struct PictureHeight {
    width: Pixels,
    ratio: f32,
}

impl Element for PictureHeight {
    type RequestLayoutState = ();
    type PrepaintState = ();

    fn id(&self) -> Option<ElementId> { None }

    fn source_location(&self) -> Option<&'static core::panic::Location<'static>> { None }

    fn request_layout(&mut self, _: Option<&GlobalElementId>, _: Option<&InspectorElementId>, window: &mut Window, _: &mut App) -> (LayoutId, ()) {
        let Self { width, ratio } = *self;
        let layout = window.request_measured_layout(Style::default(), move |known, available, _, _| {
            let width = known.width.unwrap_or_else(|| match available.width {
                AvailableSpace::Definite(available) => width.min(available),
                _ => width,
            });
            size(width, width / ratio)
        });
        (layout, ())
    }

    fn prepaint(&mut self, _: Option<&GlobalElementId>, _: Option<&InspectorElementId>, _: Bounds<Pixels>, _: &mut (), _: &mut Window, _: &mut App) {}

    fn paint(&mut self, _: Option<&GlobalElementId>, _: Option<&InspectorElementId>, _: Bounds<Pixels>, _: &mut (), _: &mut (), _: &mut Window, _: &mut App) {}
}

/// A box of a picture's own shape: at most this tall, and never wider than what it's in.
pub fn shape(width: f32, height: f32, tallest: f32) -> Div {
    let (width, height) = if width.is_finite() && height.is_finite() && width > 0. && height > 0. {
        (width, height)
    } else {
        (4., 3.)
    };
    let ratio = width / height;
    let width = px(width.min(tallest * ratio));
    div().relative().w(width).max_w_full().child(PictureHeight { width, ratio })
}

/// A picture at its own size, shrunk to fit. gpui would keep the full height next to a limited width.
pub fn fitted(id: impl Into<ElementId>, image: Arc<Image>, tallest: f32, radius: f32) -> Div {
    let size = ImageReader::new(Cursor::new(image.bytes())).with_guessed_format().ok().and_then(|reader| reader.into_dimensions().ok());
    let (width, height) = size.filter(|(width, height)| *width > 0 && *height > 0).unwrap_or((4, 3));
    let picture = img(image).id(id).absolute().inset_0().size_full().rounded(px(radius)).object_fit(ObjectFit::Contain);
    shape(width as f32, height as f32, tallest).child(picture)
}

pub fn api(cx: &App) -> Option<Api> {
    Some(cx.try_global::<Slot>()?.0.read(cx).api.clone())
}

/// A full address on our server.
pub fn site(path: &str, cx: &App) -> Option<String> {
    Some(cx.try_global::<Slot>()?.0.read(cx).api.url(path))
}

/// GIFs come through our server so their host never sees who watches them.
pub fn gif_url(url: &str) -> String {
    let relayed = url::Url::parse(url).ok().and_then(|parsed| parsed.host_str().map(str::to_owned)).is_some_and(|host| {
        host.strip_prefix("static").and_then(|rest| rest.strip_suffix(".klipy.com")).is_some_and(|digits| digits.bytes().all(|byte| byte.is_ascii_digit()))
    });
    if relayed { format!("/api/gifs/media?u={}", crate::api::encode(url)) } else { url.to_owned() }
}

impl Media {
    /// Fetches a picture and reads it in the background, into the cache that `place` picks.
    fn load<T: Send + 'static>(
        &mut self,
        url: String,
        read: fn(Vec<u8>) -> Option<T>,
        place: fn(&mut Self) -> &mut HashMap<String, Loaded<T>>,
        cx: &mut Context<Self>,
    ) {
        place(self).insert(url.clone(), Loaded::Loading);
        let (api, target) = (self.api.clone(), url.clone());
        let work = async move {
            let Ok(bytes) = api.bytes(Request::get(&target)).await else { return Loaded::Failed(Instant::now()) };
            RUNTIME.spawn_blocking(move || read(bytes)).await.ok().flatten().map_or(Loaded::Unreadable, Loaded::Ready)
        };
        go(cx, work, move |media, loaded, cx| {
            let ready = matches!(loaded, Loaded::Ready(_));
            place(media).insert(url, loaded);
            if ready {
                cx.refresh_windows();
            }
        });
    }
}

#[cfg(test)]
mod tests {
    use super::{Face, ImageFormat, cut, drawable, read_face};

    #[test]
    fn draws_avif_and_heic() {
        for bytes in [&include_bytes!("../../tests/red-blue.avif")[..], include_bytes!("../../tests/red-blue.heic")] {
            let image = drawable(bytes.to_vec()).unwrap();
            assert_eq!(image.format(), ImageFormat::Png);
            let pixels = image::load_from_memory(image.bytes()).unwrap().to_rgba8();
            assert_eq!(pixels.dimensions(), (64, 32));
            let near = |x, want: [u8; 3]| pixels.get_pixel(x, 16).0.iter().zip(want).all(|(got, want)| got.abs_diff(want) < 12);
            assert!(near(8, [255, 0, 0]) && near(56, [0, 0, 255]));
        }
    }

    #[test]
    fn refuses_what_is_no_picture() {
        assert!(drawable(b"<html>".to_vec()).is_none());
        let whole = include_bytes!("../../tests/red-blue.avif");
        for length in 0..whole.len() - 1 {
            drawable(whole[..length].to_vec());
        }
        assert!(drawable(whole[..whole.len() / 2].to_vec()).is_none());
    }

    #[test]
    fn avatars_shrink_smoothly() {
        // A fine black and white pattern has to become an even gray, and see-through pixels must not darken an edge.
        let pattern = image::RgbaImage::from_fn(512, 512, |x, y| if (x + y) % 2 == 0 { image::Rgba([255; 4]) } else { image::Rgba([0, 0, 0, 255]) });
        let edge = image::RgbaImage::from_fn(512, 512, |x, _| if x < 250 { image::Rgba([200, 100, 50, 255]) } else { image::Rgba([0; 4]) });
        let shrink = |picture: image::RgbaImage| {
            let mut png = Vec::new();
            picture.write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
            let Some(Face::Still(face, _)) = read_face(png) else { panic!() };
            let picture = cut(&face, (32, 32));
            assert_eq!((picture.width, picture.height, picture.data.len()), (32, 32, 32 * 32 * 4));
            picture.data
        };
        assert!(shrink(pattern).as_chunks::<4>().0.iter().all(|[blue, _, _, alpha]| blue.abs_diff(127) < 4 && *alpha == 255));
        let solid = |[blue, green, red, alpha]: &[u8; 4]| *alpha < 32 || (blue.abs_diff(50) < 8 && green.abs_diff(100) < 8 && red.abs_diff(200) < 8);
        assert!(shrink(edge).as_chunks::<4>().0.iter().all(solid));
    }
}

#[cfg(all(test, feature = "driver"))]
mod layout_tests {
    use super::*;
    use core::prelude::v1::test;

    struct Preview(Pixels);

    impl Render for Preview {
        fn render(&mut self, _: &mut Window, _: &mut Context<Self>) -> impl IntoElement {
            div()
                .w(self.0)
                .flex()
                .child(div().w(px(40.)).flex_shrink_0())
                .child(
                    div().flex_1().min_w_0().flex().flex_col().child(
                        shape(1600., 400., 280.).debug_selector(|| "attachment-frame".to_owned()),
                    ),
                )
        }
    }

    #[gpui_kit::test]
    fn attachment_height_follows_the_message_column_width(cx: &mut TestAppContext) {
        let (preview, cx) = cx.add_window_view(|_, _| Preview(px(280.)));
        cx.update(|window, cx| window.draw(cx).clear(cx));
        assert_eq!(cx.debug_bounds("attachment-frame").unwrap().size, size(px(240.), px(60.)));
        preview.update(cx, |preview, cx| {
            preview.0 = px(440.);
            cx.notify();
        });
        cx.update(|window, cx| window.draw(cx).clear(cx));
        assert_eq!(cx.debug_bounds("attachment-frame").unwrap().size, size(px(400.), px(100.)));
    }
}
