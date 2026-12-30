//! Encrypted files: preparing them for upload, showing them in messages, and the picture viewer.

use std::collections::{HashMap, VecDeque};
use std::io::Cursor;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use image::{DynamicImage, GenericImageView, ImageDecoder, ImageReader};

use super::chat::Chat;
use super::kit::*;
use super::media::{decode_heif, drawable, shape};
use super::theme::colors;
use super::{RUNTIME, overlay};
use crate::crypto::{decrypt_file, file_binding};
use crate::payload::FilePart;
use crate::screen::Zoom;

const PREVIEWABLE: [&str; 5] = ["image/png", "image/jpeg", "image/webp", "image/gif", "image/avif"];
const MAX_HEIGHT: f32 = 288.;
const MAX_EDGE: u32 = 2560;
const QUALITY: f32 = 85.;
/// Decrypted files kept for reopening.
const KEPT: usize = 24;

pub fn format_bytes(size: u64) -> String {
    match size {
        0..1024 => format!("{size} B"),
        1024..10_240 => format!("{:.1} KB", size as f64 / 1024.),
        10_240..1_048_576 => format!("{:.0} KB", size as f64 / 1024.),
        _ => format!("{:.1} MB", size as f64 / 1_048_576.),
    }
}

pub fn mime_of(name: &str) -> &'static str {
    match name.rsplit_once('.').map(|(_, end)| end.to_lowercase()).unwrap_or_default().as_str() {
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "webp" => "image/webp",
        "gif" => "image/gif",
        "avif" => "image/avif",
        "bmp" => "image/bmp",
        "heic" => "image/heic",
        "heif" => "image/heif",
        "svg" => "image/svg+xml",
        "pdf" => "application/pdf",
        "txt" | "log" => "text/plain",
        "md" => "text/markdown",
        "csv" => "text/csv",
        "html" | "htm" => "text/html",
        "json" => "application/json",
        "zip" => "application/zip",
        "mp3" => "audio/mpeg",
        "ogg" | "opus" => "audio/ogg",
        "wav" => "audio/wav",
        "flac" => "audio/flac",
        "m4a" => "audio/mp4",
        "mp4" => "video/mp4",
        "webm" => "video/webm",
        "mkv" => "video/x-matroska",
        "mov" => "video/quicktime",
        _ => "application/octet-stream",
    }
}

/// A file someone picked, dropped or pasted.
#[derive(Clone)]
pub struct Picked {
    pub name: String,
    pub mime: String,
    pub data: Arc<Vec<u8>>,
}

/// Animated pictures would lose every frame but the first.
pub fn is_animated(mime: &str, data: &[u8]) -> bool {
    let head = &data[..data.len().min(256 * 1024)];
    let find = |bytes: &[u8], word: &[u8]| bytes.windows(word.len()).position(|part| part == word);
    match mime {
        "image/webp" => head.len() > 20 && &head[12..16] == b"VP8X" && head[20] & 2 != 0,
        "image/png" => find(head, b"acTL").is_some_and(|control| find(head, b"IDAT").is_none_or(|data| control < data)),
        "image/avif" => find(&head[..head.len().min(64)], b"avis").is_some(),
        _ => false,
    }
}

/// A picture as it should be seen, with its rotation applied.
pub fn upright(data: &[u8]) -> Option<DynamicImage> {
    if let Some(picture) = decode_heif(data) {
        return Some(picture.into());
    }
    let mut decoder = ImageReader::new(Cursor::new(data)).with_guessed_format().ok()?.into_decoder().ok()?;
    let orientation = decoder.orientation().ok()?;
    let mut picture = DynamicImage::from_decoder(decoder).ok()?;
    picture.apply_orientation(orientation);
    Some(picture)
}

pub struct ImageMeta {
    pub width: u32,
    pub height: u32,
    pub blurhash: String,
}

/// Shrinks photos to WebP without their metadata, as the website does; other files stay as they are.
pub fn prepare(mut file: Picked) -> (Picked, Option<ImageMeta>) {
    let convertible = matches!(file.mime.as_str(), "image/jpeg" | "image/png" | "image/webp" | "image/avif" | "image/bmp" | "image/heic" | "image/heif");
    let picture = if convertible || PREVIEWABLE.contains(&file.mime.as_str()) { upright(&file.data) } else { None };
    let Some(mut picture) = picture else { return (file, None) };
    if convertible && !is_animated(&file.mime, &file.data) {
        let large = picture.width().max(picture.height()) > MAX_EDGE;
        if large {
            picture = picture.resize(MAX_EDGE, MAX_EDGE, image::imageops::FilterType::CatmullRom);
        }
        let pixels = picture.to_rgba8();
        let encoded = webp::Encoder::from_rgba(&pixels, pixels.width(), pixels.height()).encode(QUALITY).to_vec();
        if !encoded.is_empty() && (file.mime != "image/webp" || large || encoded.len() < file.data.len()) {
            let stem = file.name.rsplit_once('.').map_or(file.name.as_str(), |(stem, _)| stem);
            file.name = format!("{}.webp", if stem.is_empty() { "image" } else { stem });
            file.mime = "image/webp".into();
            file.data = Arc::new(encoded);
        }
    }
    let (width, height) = picture.dimensions();
    let small = picture.thumbnail(32, 32).to_rgba8();
    let (across, down) = if width >= height { (4, 3) } else { (3, 4) };
    let blurhash = blurhash::encode(across, down, small.width(), small.height(), small.as_raw()).unwrap_or_default();
    (file, Some(ImageMeta { width, height, blurhash }))
}

#[derive(Clone)]
pub struct Opened {
    pub data: Arc<Vec<u8>>,
    pub image: Option<(Arc<Image>, f32, f32)>,
}

#[derive(Clone)]
enum State {
    Loading,
    Failed,
    Ready(Opened),
}

#[derive(Default)]
struct Files {
    states: HashMap<String, State>,
    order: VecDeque<String>,
    blurs: HashMap<String, Option<Arc<RenderImage>>>,
}
impl Global for Files {}

impl Files {
    fn put(&mut self, key: String, state: State) {
        self.order.retain(|known| *known != key);
        self.order.push_back(key.clone());
        self.states.insert(key, state);
        while self.order.len() > KEPT {
            if let Some(oldest) = self.order.pop_front() {
                self.states.remove(&oldest);
            }
        }
    }
}

fn opened(data: Vec<u8>, previewable: bool) -> Opened {
    let image = previewable.then(|| drawable(data.clone())).flatten().and_then(|image| {
        let (width, height) = ImageReader::new(Cursor::new(image.bytes())).with_guessed_format().ok()?.into_dimensions().ok()?;
        Some((Arc::new(image), width as f32, height as f32))
    });
    Opened { data: Arc::new(data), image }
}

/// Fetches and decrypts a file unless that already happened, then runs `done`.
fn open(chat: &Entity<Chat>, conversation: &str, file: &FilePart, cx: &mut App, done: impl FnOnce(Opened, &mut App) + 'static) {
    let key = format!("{conversation}:{}", file.id);
    match cx.default_global::<Files>().states.get(&key) {
        Some(State::Ready(opened)) => {
            let opened = opened.clone();
            return done(opened, cx);
        }
        Some(State::Loading) => return,
        _ => {}
    }
    cx.global_mut::<Files>().put(key.clone(), State::Loading);
    cx.refresh_windows();
    let (dm, conversation, file) = (chat.read(cx).dm.clone(), conversation.to_owned(), file.clone());
    let work = RUNTIME.spawn(async move {
        let data = dm.download(&conversation, &file.id).await.ok()?;
        let plain = decrypt_file(&data, &file.key, &file.iv, &file_binding(&conversation, &file.id)).ok()?;
        Some(opened(plain, PREVIEWABLE.contains(&file.mime.as_str())))
    });
    cx.spawn(async move |cx| {
        let result = work.await.ok().flatten();
        cx.update(|cx| {
            let state = result.clone().map_or(State::Failed, State::Ready);
            cx.global_mut::<Files>().put(key, state);
            cx.refresh_windows();
            if let Some(opened) = result {
                done(opened, cx);
            }
        });
    })
    .detach();
}

/// Asks where to save a file, then writes it there.
pub fn save(name: &str, data: Arc<Vec<u8>>, cx: &mut App) {
    let folder = dirs::download_dir().or_else(dirs::home_dir).unwrap_or_else(|| PathBuf::from("/"));
    let answer = cx.prompt_for_new_path(&folder, Some(name));
    cx.spawn(async move |_| {
        if let Ok(Ok(Some(path))) = answer.await {
            let written = RUNTIME.spawn_blocking(move || std::fs::write(path, data.as_slice())).await;
            if !matches!(written, Ok(Ok(()))) {
                tracing::warn!("the file could not be saved");
            }
        }
    })
    .detach();
}

fn blur(hash: &str, cx: &mut App) -> Option<Arc<RenderImage>> {
    let files = cx.default_global::<Files>();
    if let Some(known) = files.blurs.get(hash) {
        return known.clone();
    }
    let height = 32;
    let image = blurhash::decode(hash, 32, height, 1.).ok().and_then(|mut data| {
        data.as_chunks_mut::<4>().0.iter_mut().for_each(|pixel| pixel.swap(0, 2));
        super::chat::render_image(crate::screen::Picture { width: 32, height, data })
    });
    files.blurs.insert(hash.to_owned(), image.clone());
    image
}

/// The small card for a file: a tile, its name, a line about it, and buttons.
pub fn attachment(tile: AnyElement, title: impl Into<SharedString>, detail: impl Into<SharedString>, failed: bool, actions: Vec<AnyElement>, cx: &App) -> Div {
    let c = colors(cx);
    div()
        .flex()
        .items_center()
        .min_w(px(160.))
        .max_w_full()
        .rounded(px(14.))
        .border_1()
        .border_color(if failed { c.destructive.opacity(0.3) } else { c.border })
        .bg(c.card)
        .text_size(px(12.))
        .line_height(px(15.))
        .child(
            div().p(px(6.)).child(
                div()
                    .size(px(32.))
                    .rounded(px(10.))
                    .overflow_hidden()
                    .flex()
                    .items_center()
                    .justify_center()
                    .bg(if failed { c.destructive.opacity(0.1) } else { c.muted })
                    .when(failed, |this| this.text_color(c.destructive))
                    .child(tile),
            ),
        )
        .child(
            div()
                .flex_1()
                .min_w_0()
                .px(px(8.))
                .py(px(6.))
                .child(div().truncate().font_weight(FontWeight::MEDIUM).child(title.into()))
                .child(div().mt(px(2.)).truncate().text_color(if failed { c.destructive.opacity(0.8) } else { c.muted_foreground }).child(detail.into())),
        )
        .child(div().flex().flex_shrink_0().items_center().pr(px(6.)).children(actions))
}

/// A file inside a message. Pictures load on their own and open in the viewer.
pub fn file_message(chat: &Entity<Chat>, conversation: &str, file: &FilePart, cx: &mut App) -> AnyElement {
    let c = colors(cx);
    let key = format!("{conversation}:{}", file.id);
    let picture = PREVIEWABLE.contains(&file.mime.as_str());
    let mut state = cx.default_global::<Files>().states.get(&key).cloned();
    if picture && state.is_none() {
        open(chat, conversation, file, cx, |_, _| {});
        state = Some(State::Loading);
    }
    let size = match (&state, file.width, file.height) {
        (Some(State::Ready(Opened { image: Some((_, width, height)), .. })), ..) => Some((*width, *height)),
        (_, Some(width), Some(height)) => Some((width as f32, height as f32)),
        _ => None,
    };
    let again = {
        let (chat, conversation, file) = (chat.clone(), conversation.to_owned(), file.clone());
        move |cx: &mut App| open(&chat, &conversation, &file, cx, |_, _| {})
    };
    if picture && let Some((width, height)) = size {
        let frame = shape(width, height, MAX_HEIGHT).id(SharedString::from(format!("file-{}", file.id))).rounded(px(10.)).overflow_hidden();
        let blurred = file.blurhash.as_deref().and_then(|hash| blur(hash, cx));
        if let Some(State::Ready(Opened { image: Some((image, ..)), data })) = &state {
            let (name, view, data) = (file.name.clone(), image.clone(), data.clone());
            let image = image.clone();
            return frame
                .cursor_pointer()
                .child(
                    div().absolute().inset_0().with_animation(
                        "image-reveal",
                        Animation::new(Duration::from_millis(300)).with_easing(|t| css_easing(t, 0.4, 0., 0.2, 1.)),
                        move |layer, opacity| {
                            layer
                                .children(blurred.clone().filter(|_| opacity < 1.).map(|image| {
                                    div().absolute().inset_0().opacity(1. - opacity)
                                        .child(img(image).size_full().rounded(px(10.)).object_fit(ObjectFit::Fill))
                                }))
                                .child(div().absolute().inset_0().opacity(opacity).child(
                                    img(image.clone()).id("picture").size_full().rounded(px(10.)).object_fit(ObjectFit::Contain),
                                ))
                        },
                    ),
                )
                .on_click(move |_, window, cx| view_picture(Shown { image: view.clone(), width, height, name: name.clone(), data: data.clone() }, window, cx))
                .into_any_element();
        }
        let failed = matches!(state, Some(State::Failed));
        return frame
            .bg(c.muted)
            .children(blurred.map(|image| img(image).absolute().inset_0().size_full().rounded(px(10.)).object_fit(ObjectFit::Fill)))
            .child(div().absolute().inset_0().flex().items_center().justify_center().child(if failed {
                div()
                    .id("retry")
                    .flex()
                    .items_center()
                    .gap(px(6.))
                    .rounded_full()
                    .bg(black().opacity(0.45))
                    .hover(|this| this.bg(black().opacity(0.6)))
                    .px(px(12.))
                    .py(px(8.))
                    .text_size(px(14.))
                    .font_weight(FontWeight::MEDIUM)
                    .text_color(white())
                    .cursor_pointer()
                    .child(icon("rotate-ccw", 16.))
                    .child("Retry")
                    .on_click(move |_, _, cx| again(cx))
                    .into_any_element()
            } else {
                div()
                    .size(px(40.))
                    .rounded_full()
                    .bg(black().opacity(0.45))
                    .text_color(white())
                    .flex()
                    .items_center()
                    .justify_center()
                    .child(spinner(20.))
                    .into_any_element()
            }))
            .into_any_element();
    }
    let loading = matches!(state, Some(State::Loading));
    let failed = matches!(state, Some(State::Failed));
    let tile = if loading {
        spinner(16.).into_any_element()
    } else {
        icon(if failed { "triangle-alert" } else { "file" }, 16.).into_any_element()
    };
    let (chat, conversation, part) = (chat.clone(), conversation.to_owned(), file.clone());
    let action = disabled(
        icon_button(SharedString::from(format!("download-{}", file.id)), if failed { "rotate-ccw" } else { "download" }, format!("Download {}", file.name), 24., Look::Ghost, cx),
        loading,
    )
    .on_click(move |_, _, cx| {
        let name = part.name.clone();
        open(&chat, &conversation, &part, cx, move |opened, cx| save(&name, opened.data, cx));
    });
    div()
        .flex()
        .child(
            attachment(
                tile,
                file.name.clone(),
                if failed { "Couldn’t open this file.".into() } else { format_bytes(file.size) },
                failed,
                vec![action.into_any_element()],
                cx,
            )
            .max_w(px(MAX_HEIGHT)),
        )
        .into_any_element()
}

struct Shown {
    image: Arc<Image>,
    width: f32,
    height: f32,
    name: String,
    data: Arc<Vec<u8>>,
}

struct Viewer {
    shown: Shown,
    zoom: Zoom,
    drag: Option<Point<Pixels>>,
    moved: bool,
    focus: FocusHandle,
    area: Bounds<Pixels>,
}

fn view_picture(shown: Shown, window: &mut Window, cx: &mut App) {
    let view = cx.new(|cx| Viewer { shown, zoom: Zoom::NONE, drag: None, moved: false, focus: cx.focus_handle(), area: Bounds::default() });
    let focus = view.read(cx).focus.clone();
    overlay::show(view, window, cx);
    window.focus(&focus, cx);
}

impl Viewer {
    /// The picture at rest, as large as fits.
    fn fitted(&self) -> (f32, f32) {
        let (width, height) = (f32::from(self.area.size.width), f32::from(self.area.size.height));
        let scale = (width / self.shown.width).min(height / self.shown.height).min(1.);
        (self.shown.width * scale, self.shown.height * scale)
    }

    fn zoom_by(&mut self, factor: f32, at: Option<Point<Pixels>>, cx: &mut Context<Self>) {
        let at = at.unwrap_or(self.area.center()) - self.area.origin;
        let (width, height) = (f32::from(self.area.size.width), f32::from(self.area.size.height));
        self.zoom = self.zoom.at(factor.ln() / -0.002, (f32::from(at.x), f32::from(at.y)), width, height);
        cx.notify();
    }
}

fn control(id: &'static str, name: &str, label: &'static str, off: bool) -> Stateful<Div> {
    div()
        .id(id)
        .size(px(40.))
        .rounded_full()
        .flex()
        .items_center()
        .justify_center()
        .bg(white().opacity(0.1))
        .text_color(white())
        .when(off, |this| this.opacity(0.4))
        .when(!off, |this| this.cursor_pointer().hover(|this| this.bg(white().opacity(0.2))))
        .tooltip(tip(label))
        .child(icon(name, 20.))
}

impl Render for Viewer {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let zoomed = self.zoom.scale > 1.01;
        let (width, height) = self.fitted();
        let scale = self.zoom.scale;
        let x = (f32::from(self.area.size.width) - width) / 2. * scale + self.zoom.x;
        let y = (f32::from(self.area.size.height) - height) / 2. * scale + self.zoom.y;
        let (width, height) = (width * scale, height * scale);
        let this = cx.entity();
        div()
            .track_focus(&self.focus)
            .size_full()
            .flex()
            .flex_col()
            .relative()
            .child(div().absolute().inset_0().bg(black().opacity(0.95)).with_animation(
                "viewer-backdrop",
                Animation::new(Duration::from_millis(200)).with_easing(|t| css_easing(t, 0.4, 0., 0.2, 1.)),
                |backdrop, opacity| backdrop.opacity(opacity),
            ))
            .on_key_down(cx.listener(|this, event: &KeyDownEvent, window, cx| match event.keystroke.key.as_str() {
                "escape" => overlay::hide(window, cx),
                "+" | "=" => this.zoom_by(1.5, None, cx),
                "-" => this.zoom_by(1. / 1.5, None, cx),
                "0" => {
                    this.zoom = Zoom::NONE;
                    cx.notify();
                }
                _ => {}
            }))
            .child(
                div()
                    .flex()
                    .justify_end()
                    .gap(px(8.))
                    .px(px(12.))
                    .pt(px(12.))
                    .pb(px(8.))
                    .child(
                        control("download", "download", "Download image", false)
                            .on_click(cx.listener(|this, _, _, cx| save(&this.shown.name, this.shown.data.clone(), cx))),
                    )
                    .child(control("out", "minus", "Zoom out", !zoomed).on_click(cx.listener(|this, _, _, cx| this.zoom_by(1. / 1.5, None, cx))))
                    .child(control("in", "plus", "Zoom in", false).on_click(cx.listener(|this, _, _, cx| this.zoom_by(1.5, None, cx))))
                    .child(control("reset", "rotate-ccw", "Reset zoom", !zoomed).on_click(cx.listener(|this, _, _, cx| {
                        this.zoom = Zoom::NONE;
                        cx.notify();
                    })))
                    .child(control("close", "x", "Close image", false).on_click(|_, window, cx| overlay::hide(window, cx))),
            )
            .child(
                div()
                    .id("picture")
                    .relative()
                    .flex_1()
                    .min_h_0()
                    .mx(px(8.))
                    .mb(px(12.))
                    .overflow_hidden()
                    .cursor(if zoomed { CursorStyle::OpenHand } else { CursorStyle::PointingHand })
                    .child(canvas(move |bounds, _, cx| {
                        this.update(cx, |this, cx| {
                            if this.area != bounds {
                                this.area = bounds;
                                cx.notify();
                            }
                        });
                    }, |_, _, _, _| {}).absolute().size_full())
                    .child(img(self.shown.image.clone()).id("full").absolute().left(px(x)).top(px(y)).w(px(width)).h(px(height)).object_fit(ObjectFit::Contain))
                    .on_scroll(cx.listener(|this, event: &ScrollEvent, _, cx| {
                        let lines = f32::from(event.delta.pixel_delta(px(20.)).y);
                        this.zoom_by((lines * 0.01).exp(), Some(event.position), cx);
                    }))
                    .on_mouse_down(MouseButton::Left, cx.listener(|this, event: &MouseDownEvent, _, cx| {
                        this.drag = Some(event.position);
                        this.moved = false;
                        cx.notify();
                    }))
                    .on_mouse_move(cx.listener(|this, event: &MouseMoveEvent, _, cx| {
                        let Some(from) = this.drag.filter(|_| event.dragging()) else { return };
                        let (dx, dy) = (f32::from(event.position.x - from.x), f32::from(event.position.y - from.y));
                        this.moved |= dx.abs() + dy.abs() > 3.;
                        this.drag = Some(event.position);
                        let moved = Zoom { x: this.zoom.x + dx, y: this.zoom.y + dy, ..this.zoom };
                        this.zoom = moved.clamp(f32::from(this.area.size.width), f32::from(this.area.size.height));
                        cx.notify();
                    }))
                    .on_mouse_up(MouseButton::Left, cx.listener(|this, event: &MouseUpEvent, window, cx| {
                        this.drag = None;
                        if this.moved {
                            return;
                        }
                        let (width, height) = this.fitted();
                        let offset = event.position - this.area.center();
                        let outside = f32::from(offset.x).abs() > width / 2. || f32::from(offset.y).abs() > height / 2.;
                        if this.zoom.scale > 1.01 {
                            this.zoom = Zoom::NONE;
                            cx.notify();
                        } else if outside {
                            overlay::hide(window, cx);
                        } else {
                            this.zoom_by(2.5, Some(event.position), cx);
                        }
                    })),
            )
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn photos_shrink_to_webp() {
        let mut data = Cursor::new(Vec::new());
        DynamicImage::ImageRgb8(image::RgbImage::from_fn(3000, 1500, |x, y| image::Rgb([x as u8, y as u8, 90]))).write_to(&mut data, image::ImageFormat::Png).unwrap();
        let (file, meta) = prepare(Picked { name: "me.at.sea.png".into(), mime: "image/png".into(), data: Arc::new(data.into_inner()) });
        let meta = meta.unwrap();
        assert_eq!((file.name.as_str(), file.mime.as_str(), meta.width, meta.height), ("me.at.sea.webp", "image/webp", 2560, 1280));
        assert_eq!(upright(&file.data).unwrap().dimensions(), (2560, 1280));
        assert_eq!(meta.blurhash.len(), 4 + 2 * 12);
    }

    #[test]
    fn other_files_stay_untouched() {
        let (file, meta) = prepare(Picked { name: "a.txt".into(), mime: mime_of("a.txt").into(), data: Arc::new(b"hello".to_vec()) });
        assert!(meta.is_none() && *file.data == b"hello");
        assert_eq!([format_bytes(900), format_bytes(1536), format_bytes(20_480), format_bytes(1_572_864)], ["900 B", "1.5 KB", "20 KB", "1.5 MB"]);
    }
}
