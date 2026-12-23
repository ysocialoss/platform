//! Capturing a screen or window, and showing video.

use std::{
    sync::{
        Arc,
        atomic::{AtomicBool, AtomicU64, Ordering},
        mpsc,
    },
    time::{Duration, Instant},
};

use futures::channel::mpsc as channel;
use livekit::webrtc::{
    desktop_capturer::{CaptureError, DesktopCaptureSourceType, DesktopCapturer, DesktopCapturerOptions, DesktopFrame},
    native::yuv_helper,
    prelude::{I420Buffer, VideoBuffer, VideoFrame, VideoRotation},
    video_source::native::NativeVideoSource,
};
use parking_lot::Mutex;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Quality {
    pub id: &'static str,
    pub label: &'static str,
    pub hint: &'static str,
    pub width: u32,
    pub height: u32,
    pub fps: u32,
    pub bitrate: u64,
}

pub const QUALITIES: [Quality; 5] = [
    Quality { id: "1080p30", label: "1080p 30 FPS", hint: "Sharpest text", width: 1920, height: 1080, fps: 30, bitrate: 6_000_000 },
    Quality { id: "720p60", label: "720p 60 FPS", hint: "Smooth motion for games and video", width: 1280, height: 720, fps: 60, bitrate: 5_000_000 },
    Quality { id: "720p30", label: "720p 30 FPS", hint: "Good for most things", width: 1280, height: 720, fps: 30, bitrate: 3_000_000 },
    Quality { id: "480p30", label: "480p 30 FPS", hint: "Uses less bandwidth", width: 854, height: 480, fps: 30, bitrate: 1_500_000 },
    Quality { id: "360p15", label: "360p 15 FPS", hint: "Data saver", width: 640, height: 360, fps: 15, bitrate: 600_000 },
];

pub fn quality(id: Option<&str>) -> Quality {
    let find = |id: &str| QUALITIES.into_iter().find(|quality| quality.id == id);
    id.and_then(find).or_else(|| find("720p30")).unwrap_or(QUALITIES[0])
}

pub fn format_bitrate(bits: u64) -> String {
    if bits >= 1_000_000 {
        let text = format!("{:.1}", bits as f64 / 1e6);
        format!("{} Mbps", text.trim_end_matches(".0"))
    } else {
        format!("{} kbps", (bits as f64 / 1000.).round())
    }
}

/// The largest even size inside the quality's limits that keeps the picture's shape.
pub fn capture_size(width: u32, height: u32, quality: Quality) -> (u32, u32) {
    let scale = (quality.width as f64 / width as f64).min(quality.height as f64 / height as f64).min(1.);
    let even = |value: u32| ((value as f64 * scale) as u32 & !1).max(2);
    (even(width), even(height))
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Grid {
    pub columns: usize,
    pub rows: usize,
    pub tile_width: f32,
    pub tile_height: f32,
}

/// Fits as large tiles as possible, all in the same 16:9 shape.
pub fn grid(count: usize, width: f32, height: f32, gap: f32) -> Grid {
    const ASPECT: f32 = 16. / 9.;
    let mut best = Grid { columns: 1, rows: count.max(1), tile_width: 0., tile_height: 0. };
    for columns in 1..=count {
        let rows = count.div_ceil(columns);
        let by_width = (width - gap * (columns - 1) as f32) / columns as f32;
        let by_height = (height - gap * (rows - 1) as f32) / rows as f32 * ASPECT;
        let tile = by_width.min(by_height).max(0.).floor();
        if tile > best.tile_width {
            best = Grid { columns, rows, tile_width: tile, tile_height: (tile / ASPECT).floor() };
        }
    }
    best
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Zoom {
    pub scale: f32,
    pub x: f32,
    pub y: f32,
}

impl Zoom {
    pub const NONE: Self = Self { scale: 1., x: 0., y: 0. };
    const MAX: f32 = 8.;

    pub fn clamp(self, width: f32, height: f32) -> Self {
        let scale = self.scale.clamp(1., Self::MAX);
        if scale <= 1. {
            return Self::NONE;
        }
        Self { scale, x: self.x.max(width - width * scale).min(0.), y: self.y.max(height - height * scale).min(0.) }
    }

    /// Zooms around a point, so what is under the pointer stays there.
    pub fn at(self, delta: f32, (px, py): (f32, f32), width: f32, height: f32) -> Self {
        let scale = (self.scale * (-delta * 0.002).exp()).clamp(1., Self::MAX);
        let ratio = scale / self.scale;
        Self { scale, x: px - (px - self.x) * ratio, y: py - (py - self.y) * ratio }.clamp(width, height)
    }
}

/// A picture ready to draw, as BGRA.
pub struct Picture {
    pub width: u32,
    pub height: u32,
    pub data: Vec<u8>,
}

struct SlotInner {
    picture: Mutex<Option<Picture>>,
    version: AtomicU64,
    changed: channel::UnboundedSender<()>,
    announced: AtomicBool,
    /// The size it is drawn at. Converting more pixels than that is wasted.
    wanted: AtomicU64,
}

/// Holds the newest picture of one video. Older ones are simply replaced.
#[derive(Clone)]
pub struct Slot(Arc<SlotInner>);

impl Slot {
    /// `changed` hears about new pictures, at most once until [`Slot::take`].
    pub fn new(changed: channel::UnboundedSender<()>) -> Self {
        Self(Arc::new(SlotInner {
            picture: Mutex::default(),
            version: AtomicU64::new(0),
            changed,
            announced: AtomicBool::new(false),
            wanted: AtomicU64::new(0),
        }))
    }

    pub fn set_wanted(&self, width: u32, height: u32) {
        self.0.wanted.store((width as u64) << 32 | height as u64, Ordering::Relaxed);
    }

    pub fn take(&self) -> Option<Picture> {
        self.0.announced.store(false, Ordering::Release);
        self.0.picture.lock().take()
    }

    pub fn put(&self, frame: &I420Buffer) {
        // The window hasn't shown the last one yet, so it can't keep up; skip the conversion.
        if self.0.announced.load(Ordering::Acquire) {
            return;
        }
        let (width, height) = (frame.width(), frame.height());
        let wanted = self.0.wanted.load(Ordering::Relaxed);
        let (max_width, max_height) = ((wanted >> 32) as u32, wanted as u32);
        let scale = if wanted == 0 { 1. } else { (max_width as f32 / width as f32).max(max_height as f32 / height as f32).min(1.) };
        // Small savings aren't worth the softer picture.
        let picture = if scale < 0.75 {
            let (small_width, small_height) = (((width as f32 * scale) as u32 & !1).max(2), ((height as f32 * scale) as u32 & !1).max(2));
            to_picture(&copy(frame).scale(small_width as i32, small_height as i32))
        } else {
            to_picture(frame)
        };
        *self.0.picture.lock() = Some(picture);
        self.0.version.fetch_add(1, Ordering::Relaxed);
        if !self.0.announced.swap(true, Ordering::AcqRel) {
            let _ = self.0.changed.unbounded_send(());
        }
    }

    #[cfg(test)]
    pub fn frames(&self) -> u64 {
        self.0.version.load(Ordering::Relaxed)
    }
}

fn copy(frame: &I420Buffer) -> I420Buffer {
    let (stride_y, stride_u, stride_v) = frame.strides();
    let mut out = I420Buffer::with_strides(frame.width(), frame.height(), stride_y, stride_u, stride_v);
    let (y, u, v) = frame.data();
    let (out_y, out_u, out_v) = out.data_mut();
    out_y.copy_from_slice(y);
    out_u.copy_from_slice(u);
    out_v.copy_from_slice(v);
    out
}

fn to_picture(frame: &I420Buffer) -> Picture {
    let (width, height) = (frame.width(), frame.height());
    let (stride_y, stride_u, stride_v) = frame.strides();
    let (y, u, v) = frame.data();
    let mut data = vec![0; (width * height * 4) as usize];
    // libyuv names formats by register order: its "ARGB" is BGRA in memory.
    yuv_helper::i420_to_argb(y, stride_y, u, stride_u, v, stride_v, &mut data, width * 4, width as i32, height as i32);
    Picture { width, height, data }
}

#[derive(Debug, Clone, PartialEq)]
pub enum CaptureEvent {
    /// The first picture arrived, so something was picked.
    Started,
    /// The picker was closed, or what was shared is gone.
    Stopped,
}

/// Something to share, for systems without their own picker.
#[derive(Debug, Clone, PartialEq)]
pub struct Target {
    pub id: u64,
    pub title: String,
    pub window: bool,
}

/// Wayland and macOS show their own picker; elsewhere the app lists screens and windows itself.
pub fn has_system_picker() -> bool {
    cfg!(target_os = "macos") || (cfg!(target_os = "linux") && std::env::var_os("WAYLAND_DISPLAY").is_some())
}

fn capturer(window: Option<bool>) -> Option<DesktopCapturer> {
    let kind = match window {
        Some(true) => DesktopCaptureSourceType::Window,
        Some(false) => DesktopCaptureSourceType::Screen,
        #[cfg(any(target_os = "macos", target_os = "linux"))]
        None => DesktopCaptureSourceType::Generic,
        #[cfg(not(any(target_os = "macos", target_os = "linux")))]
        None => DesktopCaptureSourceType::Screen,
    };
    let mut options = DesktopCapturerOptions::new(kind);
    options.set_include_cursor(true);
    DesktopCapturer::new(options)
}

/// Screens and windows that can be shared. Slow, so call it off the main thread.
pub fn targets() -> Vec<Target> {
    [false, true]
        .into_iter()
        .filter_map(|window| Some((window, capturer(Some(window))?.get_source_list())))
        .flat_map(|(window, sources)| {
            sources.into_iter().enumerate().map(move |(index, source)| Target {
                id: source.id(),
                title: if window || !source.title().is_empty() { source.title() } else { format!("Screen {}", index + 1) },
                window,
            })
        })
        .filter(|target| !target.title.is_empty())
        .collect()
}

struct Shared {
    quality: Mutex<Quality>,
    output: Mutex<Option<NativeVideoSource>>,
    /// The size of what is captured, before scaling.
    size: Mutex<(u32, u32)>,
}

/// A running capture. Dropping it stops the capture.
pub struct Capture {
    pub slot: Slot,
    shared: Arc<Shared>,
    stop: mpsc::Sender<()>,
}

impl Drop for Capture {
    fn drop(&mut self) {
        let _ = self.stop.send(());
    }
}

impl Capture {
    /// Starts capturing `target`, or whatever is chosen in the system's picker.
    pub fn start(target: Option<Target>, quality: Quality, changed: channel::UnboundedSender<()>) -> (Self, channel::UnboundedReceiver<CaptureEvent>) {
        let (events, received) = channel::unbounded();
        let slot = Slot::new(changed);
        let (stop, stopped) = mpsc::channel();
        let shared = Arc::new(Shared { quality: Mutex::new(quality), output: Mutex::default(), size: Mutex::default() });
        let (pictures, sizes) = (slot.clone(), shared.clone());
        std::thread::Builder::new()
            .name("screen-capture".into())
            .spawn(move || run(target, pictures, sizes, events, stopped))
            .expect("threads can be started");
        (Self { slot, shared, stop }, received)
    }

    /// A moving test picture, for tests without a screen.
    #[cfg(test)]
    pub fn test_pattern(changed: channel::UnboundedSender<()>) -> Self {
        let slot = Slot::new(changed);
        let (stop, stopped) = mpsc::channel();
        let shared = Arc::new(Shared { quality: Mutex::new(quality(None)), output: Mutex::default(), size: Mutex::new((1280, 720)) });
        let (pictures, inner) = (slot.clone(), shared.clone());
        std::thread::spawn(move || {
            let begun = Instant::now();
            while stopped.recv_timeout(Duration::from_millis(33)).is_err_and(|error| error == mpsc::RecvTimeoutError::Timeout) {
                let mut frame = I420Buffer::new(1280, 720);
                let shift = begun.elapsed().as_millis() as usize / 10;
                let (y, u, v) = frame.data_mut();
                y.chunks_mut(1280).enumerate().for_each(|(row, line)| line.iter_mut().enumerate().for_each(|(at, value)| *value = if ((at + row + shift) / 40).is_multiple_of(2) { 210 } else { 60 }));
                u.fill(90);
                v.fill(200);
                pictures.put(&frame);
                if let Some(output) = &*inner.output.lock() {
                    let mut video = VideoFrame::new(VideoRotation::VideoRotation0, frame);
                    video.timestamp_us = begun.elapsed().as_micros() as i64;
                    output.capture_frame(&video);
                }
            }
        });
        Self { slot, shared, stop }
    }

    pub fn set_quality(&self, quality: Quality) {
        *self.shared.quality.lock() = quality;
    }

    /// The size the stream will have.
    pub fn size(&self, quality: Quality) -> (u32, u32) {
        let (width, height) = *self.shared.size.lock();
        if width == 0 { (quality.width, quality.height) } else { capture_size(width, height, quality) }
    }

    /// Starts sending pictures to a published track.
    pub fn publish(&self, source: NativeVideoSource) {
        *self.shared.output.lock() = Some(source);
    }
}

fn run(target: Option<Target>, slot: Slot, shared: Arc<Shared>, events: channel::UnboundedSender<CaptureEvent>, stopped: mpsc::Receiver<()>) {
    let Some(mut capturer) = capturer(target.as_ref().map(|target| target.window)) else {
        tracing::warn!("screen capture is not available");
        let _ = events.unbounded_send(CaptureEvent::Stopped);
        return;
    };
    let source = target.and_then(|target| capturer.get_source_list().into_iter().find(|source| source.id() == target.id));
    let started = Arc::new(AtomicBool::new(false));
    let failed = Arc::new(AtomicBool::new(false));
    let (ready, gone, inner, begun) = (started.clone(), failed.clone(), shared.clone(), Instant::now());
    let mut frame_buffer = FrameBuffer::default();
    capturer.start_capture(source, move |result| match result {
        Ok(frame) if frame.width() > 1 && frame.height() > 1 => {
            let quality = *inner.quality.lock();
            *inner.size.lock() = (frame.width() as u32, frame.height() as u32);
            let buffer = frame_buffer.convert(&frame, quality);
            slot.put(&buffer);
            if let Some(output) = &*inner.output.lock() {
                let mut video = VideoFrame::new(VideoRotation::VideoRotation0, buffer);
                video.timestamp_us = begun.elapsed().as_micros() as i64;
                output.capture_frame(&video);
            }
            ready.store(true, Ordering::Relaxed);
        }
        Ok(_) | Err(CaptureError::Temporary) => {}
        Err(CaptureError::Permanent) => gone.store(true, Ordering::Relaxed),
    });
    let mut announced = false;
    let mut next = Instant::now();
    loop {
        pump();
        if Instant::now() >= next {
            next = (next + Duration::from_secs_f64(1. / shared.quality.lock().fps as f64)).max(Instant::now() - Duration::from_millis(50));
            capturer.capture_frame();
        }
        if !announced && started.load(Ordering::Relaxed) {
            announced = true;
            let _ = events.unbounded_send(CaptureEvent::Started);
        }
        if failed.load(Ordering::Relaxed) {
            break;
        }
        let pause = next.saturating_duration_since(Instant::now()).min(Duration::from_millis(10));
        if !matches!(stopped.recv_timeout(pause), Err(mpsc::RecvTimeoutError::Timeout)) {
            break;
        }
    }
    drop(capturer);
    // Lets GLib finish closing the portal session, which takes the "sharing" indicator away.
    for _ in 0..if cfg!(target_os = "linux") { 20 } else { 0 } {
        pump();
        std::thread::sleep(Duration::from_millis(5));
    }
    let _ = events.unbounded_send(CaptureEvent::Stopped);
}

#[derive(Default)]
struct FrameBuffer {
    full: Option<I420Buffer>,
}

impl FrameBuffer {
    fn convert(&mut self, frame: &DesktopFrame, quality: Quality) -> I420Buffer {
        let (width, height) = ((frame.width() as u32 & !1).max(2), (frame.height() as u32 & !1).max(2));
        let mut full = self.full.take().filter(|full| full.width() == width && full.height() == height).unwrap_or_else(|| I420Buffer::new(width, height));
        let (stride_y, stride_u, stride_v) = full.strides();
        let (y, u, v) = full.data_mut();
        yuv_helper::argb_to_i420(frame.data(), frame.stride(), y, stride_y, u, stride_u, v, stride_v, width as i32, height as i32);
        let (small_width, small_height) = capture_size(width, height, quality);
        if (small_width, small_height) == (width, height) {
            return full;
        }
        let small = full.scale(small_width as i32, small_height as i32);
        self.full = Some(full);
        small
    }
}

/// Delivers what D-Bus has sent, which GLib only does while its main context runs.
#[cfg(target_os = "linux")]
fn pump() {
    #[link(name = "glib-2.0")]
    unsafe extern "C" {
        fn g_main_context_iteration(context: *mut std::ffi::c_void, may_block: i32) -> i32;
    }
    // SAFETY: a null context is the default one, and not blocking is always allowed.
    while unsafe { g_main_context_iteration(std::ptr::null_mut(), 0) } != 0 {}
}

#[cfg(not(target_os = "linux"))]
fn pump() {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pictures_fit_the_quality() {
        let quality = quality(Some("720p30"));
        assert_eq!(capture_size(2560, 1440, quality), (1280, 720));
        assert_eq!(capture_size(1000, 3001, quality), (238, 720));
        assert_eq!(capture_size(801, 601, quality), (800, 600));
        assert_eq!(super::quality(Some("nope")).id, "720p30");
        assert_eq!((format_bitrate(1_500_000), format_bitrate(3_000_000), format_bitrate(600_000)), ("1.5 Mbps".into(), "3 Mbps".into(), "600 kbps".into()));
    }

    #[test]
    fn tiles_use_the_space() {
        assert_eq!(grid(2, 1000., 300., 8.).columns, 2);
        assert_eq!(grid(2, 400., 800., 8.).columns, 1);
        assert_eq!((grid(5, 1600., 900., 8.).columns, grid(5, 1600., 900., 8.).rows), (3, 2));
    }

    #[test]
    fn zooming_keeps_the_point_and_the_edges() {
        let zoom = Zoom::NONE.at(-400., (100., 50.), 800., 450.);
        assert!(zoom.scale > 2.);
        let before = (100., 50.);
        assert!(((100. - zoom.x) / zoom.scale - before.0).abs() < 1e-3);
        assert_eq!(zoom.at(10_000., (0., 0.), 800., 450.), Zoom::NONE);
    }

    #[test]
    fn slots_convert_and_skip() {
        let (send, mut changed) = channel::unbounded();
        let slot = Slot::new(send);
        let mut frame = I420Buffer::new(64, 36);
        let (y, u, v) = frame.data_mut();
        y.fill(235);
        u.fill(128);
        v.fill(128);
        slot.put(&frame);
        slot.put(&frame);
        assert_eq!(slot.frames(), 1);
        assert!(changed.try_recv().is_ok() && changed.try_recv().is_err());
        let picture = slot.take().unwrap();
        assert_eq!((picture.width, picture.height, picture.data.len()), (64, 36, 64 * 36 * 4));
        assert!(picture.data[..3].iter().all(|value| *value > 250));
    }
}
