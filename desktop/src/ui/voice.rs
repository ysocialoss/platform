//! Voice messages: playing them and recording new ones.

use std::sync::Arc;
use std::time::{Duration, Instant};

use futures::StreamExt;
use futures::channel::mpsc;
use gpui_kit::component::slider::{Slider, SliderEvent, SliderState};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::RUNTIME;
use super::chat::Chat;
use super::kit::*;
use super::theme::colors;
use crate::audio::{self, Microphone, Pcm, Playing};
use crate::codec::{VoiceEncoder, decode, wave};
use crate::crypto::decrypt_file;
use crate::payload::VoicePart;
use crate::store::Volume;
use crate::types::Id;

const BARS: usize = 40;
const LONGEST: u64 = 180;

pub fn minutes(seconds: f64) -> String {
    let seconds = seconds.max(0.) as u64;
    format!("{}:{:02}", seconds / 60, seconds % 60)
}

fn fit(levels: &[f32]) -> Vec<f32> {
    if levels.len() <= BARS {
        return levels.to_vec();
    }
    (0..BARS)
        .map(|bar| {
            let from = bar * levels.len() / BARS;
            let to = ((bar + 1) * levels.len() / BARS).max(from + 1);
            levels[from..to].iter().copied().fold(0., f32::max)
        })
        .collect()
}

#[derive(PartialEq)]
enum State {
    Idle,
    Loading,
    Ready,
    Failed,
}

pub struct VoiceMessage {
    chat: Entity<Chat>,
    conversation: Id,
    voice: VoicePart,
    bars: Vec<f32>,
    state: State,
    pcm: Option<Arc<Pcm>>,
    playing: Option<Playing>,
    /// Start as soon as it has loaded.
    wanted: bool,
    progress: f32,
    track: Bounds<Pixels>,
    scrubbing: bool,
    volume: Option<Entity<SliderState>>,
}

/// The voice message that is playing; starting another pauses it.
#[derive(Default)]
struct Current(Option<WeakEntity<VoiceMessage>>);
impl Global for Current {}

impl VoiceMessage {
    pub fn new(chat: Entity<Chat>, conversation: Id, voice: VoicePart, cx: &mut Context<Self>) -> Self {
        let bars = match &voice.wave {
            Some(wave) if !wave.is_empty() => fit(wave),
            _ => (0..36).map(|index| 0.35 + 0.3 * (index as f32 * 1.7).sin().abs()).collect(),
        };
        cx.observe(&chat, |this, chat, cx| {
            if let Some(playing) = &this.playing {
                playing.set_gain(chat.read(cx).prefs.voice_volume.gain());
            }
        })
        .detach();
        Self {
            chat,
            conversation,
            voice,
            bars,
            state: State::Idle,
            pcm: None,
            playing: None,
            wanted: false,
            progress: 0.,
            track: Bounds::default(),
            scrubbing: false,
            volume: None,
        }
    }

    pub fn is_playing(&self) -> bool {
        self.playing.as_ref().is_some_and(Playing::is_playing)
    }

    fn load(&mut self, cx: &mut Context<Self>) {
        if self.state == State::Loading {
            return;
        }
        self.state = State::Loading;
        let (dm, id, voice) = (self.chat.read(cx).dm.clone(), self.conversation.clone(), self.voice.clone());
        let work = RUNTIME.spawn(async move {
            let data = dm.download(&id, &voice.id).await?;
            let plain = decrypt_file(&data, &voice.key, &voice.iv, &[])?;
            anyhow::Ok(tokio::task::spawn_blocking(move || decode(plain)).await??)
        });
        cx.spawn(async move |this, cx| {
            let result = work.await.map_err(anyhow::Error::from).flatten();
            let _ = this.update(cx, |this, cx| {
                match result {
                    Ok(pcm) => {
                        this.pcm = Some(Arc::new(pcm));
                        this.state = State::Ready;
                        if std::mem::take(&mut this.wanted) {
                            this.play(cx);
                        }
                    }
                    Err(error) => {
                        tracing::warn!(%error, "a voice message could not be opened");
                        this.wanted = false;
                        this.state = State::Failed;
                    }
                }
                cx.notify();
            });
        })
        .detach();
        cx.notify();
    }

    fn play(&mut self, cx: &mut Context<Self>) {
        let Some(pcm) = self.pcm.clone() else { return };
        let me = cx.weak_entity();
        if let Some(other) = cx.default_global::<Current>().0.replace(me.clone()).filter(|other| *other != me).and_then(|other| other.upgrade()) {
            other.update(cx, |other, cx| other.pause(cx));
        }
        if self.progress >= 1. {
            self.progress = 0.;
        }
        let playing = audio::clip(pcm, self.chat.read(cx).prefs.voice_volume.gain());
        if self.progress > 0. {
            playing.seek(self.progress);
        }
        playing.set_playing(true);
        self.playing = Some(playing);
        cx.spawn(async move |this, cx| {
            loop {
                cx.background_executor().timer(Duration::from_millis(50)).await;
                let going = this.update(cx, |this, cx| {
                    let Some(playing) = &this.playing else { return false };
                    if !this.scrubbing {
                        this.progress = playing.progress();
                    }
                    let going = playing.is_playing();
                    if !going {
                        this.playing = None;
                        if this.progress >= 0.999 {
                            this.progress = 0.;
                        }
                    }
                    cx.notify();
                    going
                });
                if !matches!(going, Ok(true)) {
                    return;
                }
            }
        })
        .detach();
        cx.notify();
    }

    fn pause(&mut self, cx: &mut Context<Self>) {
        if let Some(playing) = self.playing.take() {
            self.progress = playing.progress();
            playing.set_playing(false);
        }
        self.wanted = false;
        cx.notify();
    }

    fn toggle(&mut self, cx: &mut Context<Self>) {
        if self.is_playing() {
            return self.pause(cx);
        }
        match self.state {
            State::Ready => self.play(cx),
            State::Loading => self.wanted = true,
            State::Idle | State::Failed => {
                self.wanted = true;
                self.load(cx);
            }
        }
        cx.notify();
    }

    fn scrub(&mut self, x: Pixels, cx: &mut Context<Self>) {
        self.progress = ((x - self.track.left()) / self.track.size.width.max(px(1.))).clamp(0., 1.);
        cx.notify();
    }

    fn scrubbed(&mut self, cx: &mut Context<Self>) {
        if std::mem::take(&mut self.scrubbing) {
            if let Some(playing) = &self.playing {
                playing.seek(self.progress);
            } else if matches!(self.state, State::Idle | State::Failed) {
                self.load(cx);
            }
            cx.notify();
        }
    }

    fn toggle_volume(&mut self, cx: &mut Context<Self>) {
        self.volume = match self.volume.take() {
            Some(_) => None,
            None => {
                let shown = self.chat.read(cx).prefs.voice_volume.gain() * 100.;
                let slider = cx.new(|_| SliderState::new().min(0.).max(100.).step(1.).default_value(shown));
                cx.subscribe(&slider, |this, _, event: &SliderEvent, cx| {
                    let (SliderEvent::Change(value) | SliderEvent::Release(value)) = event;
                    let level = value.start() / 100.;
                    this.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.voice_volume = Volume { level, muted: false }, cx));
                })
                .detach();
                Some(slider)
            }
        };
        cx.notify();
    }
}

/// The speaker icon for a volume.
pub fn volume_icon(gain: f32) -> &'static str {
    match gain {
        0. => "volume-x",
        gain if gain < 0.5 => "volume-1",
        _ => "volume-2",
    }
}

impl Render for VoiceMessage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let playing = self.is_playing();
        let failed = self.state == State::Failed;
        let busy = self.state == State::Loading;
        let gain = self.chat.read(cx).prefs.voice_volume.gain();
        let progress = self.progress;
        let count = self.bars.len() as f32;
        let bars = self.bars.iter().enumerate().map(|(index, level)| {
            div()
                .flex_1()
                .min_w(px(1.))
                .max_w(px(3.))
                .h(px((level * 32.).clamp(32. * 0.12, 32.)))
                .rounded_full()
                .bg(if index as f32 / count < progress { c.primary } else { c.muted_foreground.opacity(0.35) })
        });
        let this = cx.entity();
        let time = if playing || progress > 0. { progress as f64 * self.voice.seconds } else { self.voice.seconds };
        let glyph = if failed { "mic" } else if playing { "pause" } else { "play" };
        div()
            .w(px(320.))
            .max_w_full()
            .rounded(px(18.))
            .border_1()
            .border_color(c.border)
            .bg(c.card)
            .px(px(12.))
            .py(px(10.))
            .child(
                div()
                    .flex()
                    .items_center()
                    .gap(px(12.))
                    .child(
                        div()
                            .id("play")
                            .size(px(36.))
                            .flex_shrink_0()
                            .rounded_full()
                            .bg(c.primary)
                            .text_color(c.primary_foreground)
                            .flex()
                            .items_center()
                            .justify_center()
                            .cursor_pointer()
                            .when(busy, |this| this.opacity(0.65))
                            .child(icon(glyph, 16.))
                            .on_click(cx.listener(|this, _, _, cx| this.toggle(cx))),
                    )
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(
                                div()
                                    .id("track")
                                    .relative()
                                    .h(px(32.))
                                    .flex()
                                    .items_center()
                                    .gap(px(2.))
                                    .overflow_hidden()
                                    .cursor_pointer()
                                    .child(canvas(move |bounds, _, cx| this.update(cx, |this, _| this.track = bounds), |_, _, _, _| {}).absolute().size_full())
                                    .children(bars)
                                    .on_mouse_down(MouseButton::Left, cx.listener(|this, event: &MouseDownEvent, _, cx| {
                                        cx.stop_propagation();
                                        this.scrubbing = true;
                                        this.scrub(event.position.x, cx);
                                    }))
                                    .on_mouse_move(cx.listener(|this, event: &MouseMoveEvent, _, cx| {
                                        if this.scrubbing && event.dragging() {
                                            this.scrub(event.position.x, cx);
                                        }
                                    }))
                                    .on_mouse_up(MouseButton::Left, cx.listener(|this, _, _, cx| this.scrubbed(cx)))
                                    .on_mouse_up_out(MouseButton::Left, cx.listener(|this, _, _, cx| this.scrubbed(cx))),
                            )
                            .child(
                                div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(if failed {
                                    "Couldn’t load. Tap to retry.".to_owned()
                                } else {
                                    minutes(time)
                                }),
                            ),
                    )
                    .child(
                        div()
                            .id("volume")
                            .mr(px(-4.))
                            .size(px(32.))
                            .flex_shrink_0()
                            .rounded_full()
                            .flex()
                            .items_center()
                            .justify_center()
                            .cursor_pointer()
                            .text_color(c.muted_foreground)
                            .when(self.volume.is_some(), |this| this.bg(c.muted).text_color(c.foreground))
                            .hover(|this| this.bg(c.muted).text_color(c.foreground))
                            .child(icon(volume_icon(gain), 16.))
                            .on_click(cx.listener(|this, _, _, cx| this.toggle_volume(cx))),
                    ),
            )
            .when_some(self.volume.clone(), |this, slider| {
                this.child(
                    div()
                        .mt(px(4.))
                        .pl(px(48.))
                        .flex()
                        .items_center()
                        .gap(px(10.))
                        .child(div().flex_1().py(px(8.)).child(Slider::new(&slider)))
                        .child(div().w(px(32.)).flex().justify_end().text_size(px(12.)).text_color(c.muted_foreground).child(format!("{:.0}", gain * 100.))),
                )
            })
    }
}

/// A finished recording, ready to encrypt.
pub struct Recorded {
    pub data: Vec<u8>,
    pub seconds: f64,
    pub wave: Vec<f32>,
}

pub enum RecorderEvent {
    Cancel,
    Done(Recorded),
}

struct Tape {
    encoder: VoiceEncoder,
    levels: Vec<f32>,
    sum: f64,
    count: usize,
}

pub struct Recorder {
    microphone: Option<Microphone>,
    tape: Arc<parking_lot::Mutex<Option<Tape>>>,
    started: Instant,
    level: f32,
    error: SharedString,
}

impl EventEmitter<RecorderEvent> for Recorder {}

impl Recorder {
    pub fn new(chat: &Entity<Chat>, cx: &mut Context<Self>) -> Self {
        let prefs = &chat.read(cx).prefs;
        let tape = Arc::new(parking_lot::Mutex::new(None));
        let mut this = Self { microphone: None, tape: tape.clone(), started: Instant::now(), level: 0., error: SharedString::default() };
        let encoder = match VoiceEncoder::new() {
            Ok(encoder) => encoder,
            Err(error) => {
                tracing::error!(%error, "the voice encoder could not start");
                this.error = "Couldn’t start recording. Check your microphone and try again.".into();
                return this;
            }
        };
        *tape.lock() = Some(Tape { encoder, levels: Vec::new(), sum: 0., count: 0 });
        let (levels, mut heard) = mpsc::unbounded();
        let sink = move |data: &[i16]| {
            let mut tape = tape.lock();
            let Some(tape) = tape.as_mut() else { return };
            tape.encoder.push(data);
            for sample in data {
                tape.sum += (f64::from(*sample) / 32768.).powi(2);
                tape.count += 1;
                // One level for every tenth of a second, scaled like the website's meter.
                if tape.count == audio::RATE as usize / 10 {
                    let level = ((tape.sum / tape.count as f64).sqrt() as f32 * 3.).min(1.);
                    (tape.sum, tape.count) = (0., 0);
                    tape.levels.push(level);
                    let _ = levels.unbounded_send(level);
                }
            }
        };
        let wanted = Some(prefs.input_device.clone()).filter(|id| !id.is_empty());
        match Microphone::open(wanted, prefs.input_gain, prefs.filter(), sink) {
            Ok(microphone) => this.microphone = Some(microphone),
            Err(error) => {
                tracing::warn!(%error, "no microphone");
                this.error = "No microphone found. Connect a microphone and try again.".into();
            }
        }
        cx.spawn(async move |this, cx| {
            while let Some(level) = heard.next().await {
                let going = this.update(cx, |this: &mut Self, cx| {
                    this.level = level;
                    if this.started.elapsed().as_secs() >= LONGEST {
                        this.finish(cx);
                    }
                    cx.notify();
                });
                if going.is_err() {
                    return;
                }
            }
        })
        .detach();
        this
    }

    pub fn finish(&mut self, cx: &mut Context<Self>) {
        self.microphone = None;
        let Some(tape) = self.tape.lock().take() else { return };
        let seconds = self.started.elapsed().as_secs_f64().round().max(1.);
        cx.emit(RecorderEvent::Done(Recorded { wave: wave(&tape.levels, BARS), data: tape.encoder.finish(), seconds }));
    }
}

impl Render for Recorder {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let seconds = self.started.elapsed().as_secs();
        let failed = !self.error.is_empty();
        let level = self.level;
        let bars = (0..32).map(|index| {
            let height = (level * (0.4 + 0.6 * (index as f32 * 0.9 + seconds as f32).sin().abs())).clamp(0.14, 1.) * 24.;
            div().w(px(3.)).flex_shrink_0().h(px(height)).rounded_full().bg(c.muted_foreground.opacity(0.5))
        });
        div()
            .flex_1()
            .min_w_0()
            .h(px(36.))
            .flex()
            .items_center()
            .gap(px(8.))
            .px(px(4.))
            .child(
                icon_button("discard", "trash", "Discard recording", 32., Look::Ghost, cx)
                    .text_color(c.muted_foreground)
                    .on_click(cx.listener(|this, _, _, cx| {
                        this.microphone = None;
                        this.tape.lock().take();
                        cx.emit(RecorderEvent::Cancel);
                    })),
            )
            .map(|this| {
                if failed {
                    return this.child(div().flex_1().min_w_0().text_size(px(12.)).text_color(c.destructive).child(self.error.clone()));
                }
                this.child(
                    div().size(px(8.)).flex_shrink_0().rounded_full().bg(c.destructive).with_animation(
                        "recording",
                        Animation::new(Duration::from_secs(2)).repeat(),
                        |dot, at| dot.opacity(0.5 + 0.5 * (at * std::f32::consts::TAU).cos().abs()),
                    ),
                )
                .child(div().w(px(40.)).flex_shrink_0().text_size(px(14.)).child(minutes(seconds as f64)))
                .child(div().flex_1().min_w_0().h(px(24.)).flex().items_center().gap(px(3.)).overflow_hidden().children(bars))
            })
            .child(
                disabled(icon_button("send-voice", "send-horizontal", "Send voice message", 36., Look::Ghost, cx), failed || seconds < 1)
                    .on_click(cx.listener(|this, _, _, cx| this.finish(cx))),
            )
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn long_waves_are_squeezed() {
        assert_eq!(fit(&[0.2; 10]).len(), 10);
        let mut wide = vec![0.1; 100];
        wide[99] = 1.;
        assert_eq!((fit(&wide).len(), fit(&wide)[39]), (BARS, 1.));
        assert_eq!(minutes(65.4), "1:05");
    }
}
