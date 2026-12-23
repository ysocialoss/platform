//! Sound in and out: one mixer for everything the app plays, and the microphone.
//!
//! Everything runs at 48 kHz. Remote voices arrive as 10 ms frames and wait in a short queue; the
//! mixer's output is also fed back to the echo canceller, so other people don't hear themselves.

use std::{
    collections::VecDeque,
    sync::{
        Arc, LazyLock, Weak,
        atomic::{AtomicBool, AtomicU32, AtomicUsize, Ordering},
    },
    time::{Duration, Instant},
};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use livekit::webrtc::native::apm::AudioProcessingModule;
use nnnoiseless::DenoiseState;
use parking_lot::Mutex;
use serde::{Deserialize, Serialize};

pub const RATE: u32 = 48_000;
/// Samples of one channel in 10 ms.
pub const FRAME: usize = RATE as usize / 100;

/// A frame waits for this many samples per channel, which hides small delays.
const PRIMED: usize = FRAME * 3;
/// More than this is only delay, so the oldest part is dropped.
const LATE: usize = FRAME * 20;

pub struct Pcm {
    pub channels: usize,
    pub samples: Vec<i16>,
}

impl Pcm {
    pub fn frames(&self) -> usize {
        self.samples.len() / self.channels
    }

    #[cfg(test)]
    pub fn seconds(&self) -> f32 {
        self.frames() as f32 / RATE as f32
    }
}

enum Feed {
    Live { channels: usize, queue: Mutex<(VecDeque<i16>, bool)> },
    Clip { pcm: Arc<Pcm>, position: AtomicUsize, repeat: bool },
}

struct Source {
    feed: Feed,
    gain: AtomicU32,
    playing: AtomicBool,
}

impl Source {
    fn mix(&self, out: &mut [f32]) {
        let gain = f32::from_bits(self.gain.load(Ordering::Relaxed)) / i16::MAX as f32;
        if !self.playing.load(Ordering::Relaxed) {
            return;
        }
        match &self.feed {
            Feed::Live { channels, queue } => {
                let mut queue = queue.lock();
                let (samples, primed) = &mut *queue;
                if !*primed {
                    if samples.len() < PRIMED * channels {
                        return;
                    }
                    *primed = true;
                }
                for frame in out.as_chunks_mut::<2>().0 {
                    if samples.len() < *channels {
                        *primed = false;
                        break;
                    }
                    let left = samples.pop_front().unwrap_or_default() as f32;
                    let right = if *channels == 2 { samples.pop_front().unwrap_or_default() as f32 } else { left };
                    frame[0] += left * gain;
                    frame[1] += right * gain;
                }
            }
            Feed::Clip { pcm, position, repeat } => {
                let mut at = position.load(Ordering::Relaxed);
                let frames = pcm.frames();
                for frame in out.as_chunks_mut::<2>().0 {
                    if at >= frames {
                        if !repeat || frames == 0 {
                            self.playing.store(false, Ordering::Relaxed);
                            break;
                        }
                        at = 0;
                    }
                    let left = pcm.samples[at * pcm.channels] as f32;
                    let right = if pcm.channels > 1 { pcm.samples[at * pcm.channels + 1] as f32 } else { left };
                    frame[0] += left * gain;
                    frame[1] += right * gain;
                    at += 1;
                }
                position.store(at, Ordering::Relaxed);
            }
        }
    }
}

/// Something the mixer plays until this is dropped.
#[derive(Clone)]
pub struct Playing(Arc<Source>);

impl Playing {
    pub fn set_gain(&self, gain: f32) {
        self.0.gain.store(gain.to_bits(), Ordering::Relaxed);
    }

    /// Queues 16 bit samples of a live source.
    pub fn push(&self, data: &[i16]) {
        if let Feed::Live { channels, queue } = &self.0.feed {
            let mut queue = queue.lock();
            queue.0.extend(data);
            if queue.0.len() > LATE * channels {
                let extra = queue.0.len() - PRIMED * channels;
                queue.0.drain(..extra);
            }
        }
    }

    pub fn is_playing(&self) -> bool {
        self.0.playing.load(Ordering::Relaxed)
    }

    pub fn set_playing(&self, playing: bool) {
        self.0.playing.store(playing, Ordering::Relaxed);
        ENGINE.wake();
    }

    /// Where a clip is, from 0 to 1.
    pub fn progress(&self) -> f32 {
        match &self.0.feed {
            Feed::Clip { pcm, position, .. } => position.load(Ordering::Relaxed) as f32 / pcm.frames().max(1) as f32,
            Feed::Live { .. } => 0.,
        }
    }

    pub fn seek(&self, progress: f32) {
        if let Feed::Clip { pcm, position, .. } = &self.0.feed {
            position.store((progress.clamp(0., 1.) * pcm.frames() as f32) as usize, Ordering::Relaxed);
        }
    }
}

struct Engine {
    sources: Mutex<Vec<Weak<Source>>>,
    /// Short sounds nobody holds on to; removed once they end.
    loose: Mutex<Vec<Playing>>,
    /// What was just played, in mono, for the echo canceller.
    reverse: Mutex<VecDeque<i16>>,
    listening: AtomicUsize,
    device: Mutex<Option<String>>,
    wake: std::sync::mpsc::Sender<Wake>,
}

enum Wake {
    Check,
    Reopen,
}

static ENGINE: LazyLock<Engine> = LazyLock::new(|| {
    let (wake, woken) = std::sync::mpsc::channel();
    std::thread::Builder::new().name("audio-out".into()).spawn(move || output_thread(woken)).expect("threads can be started");
    Engine {
        sources: Mutex::default(),
        loose: Mutex::default(),
        reverse: Mutex::default(),
        listening: AtomicUsize::new(0),
        device: Mutex::default(),
        wake,
    }
});

impl Engine {
    fn wake(&self) {
        let _ = self.wake.send(Wake::Check);
    }

    fn add(&self, feed: Feed, gain: f32, playing: bool) -> Playing {
        let source = Arc::new(Source { feed, gain: AtomicU32::new(gain.to_bits()), playing: AtomicBool::new(playing) });
        self.sources.lock().push(Arc::downgrade(&source));
        self.wake();
        Playing(source)
    }

    /// Fills interleaved stereo at 48 kHz.
    fn render(&self, out: &mut [f32]) {
        out.fill(0.);
        self.sources.lock().retain(|source| source.upgrade().map(|source| source.mix(out)).is_some());
        for sample in out.iter_mut() {
            *sample = sample.clamp(-1., 1.);
        }
        if self.listening.load(Ordering::Relaxed) > 0 {
            let mut reverse = self.reverse.lock();
            reverse.extend(out.as_chunks::<2>().0.iter().map(|frame| ((frame[0] + frame[1]) * 0.5 * i16::MAX as f32) as i16));
            let extra = reverse.len().saturating_sub(FRAME * 50);
            reverse.drain(..extra);
        }
    }

    fn active(&self) -> bool {
        self.loose.lock().retain(Playing::is_playing);
        self.sources
            .lock()
            .iter()
            .filter_map(Weak::upgrade)
            .any(|source| source.playing.load(Ordering::Relaxed))
    }
}

/// Owns the output device, which is only open while there is something to play.
fn output_thread(woken: std::sync::mpsc::Receiver<Wake>) {
    let mut stream: Option<cpal::Stream> = None;
    let mut last_active = Instant::now();
    let failed = Arc::new(AtomicBool::new(false));
    loop {
        let wake = match woken.recv_timeout(if stream.is_some() { Duration::from_secs(1) } else { Duration::from_secs(3600) }) {
            Ok(wake) => Some(wake),
            Err(std::sync::mpsc::RecvTimeoutError::Timeout) => None,
            Err(_) => return,
        };
        if matches!(wake, Some(Wake::Reopen)) || failed.swap(false, Ordering::Relaxed) {
            stream = None;
        }
        if ENGINE.active() {
            last_active = Instant::now();
            if stream.is_none() {
                stream = open_output(ENGINE.device.lock().clone(), failed.clone())
                    .inspect_err(|error| tracing::warn!(%error, "no sound output"))
                    .ok();
            }
        } else if last_active.elapsed() > Duration::from_secs(3) {
            stream = None;
        }
    }
}

fn host() -> cpal::Host {
    #[cfg(target_os = "linux")]
    if let Ok(host) = cpal::host_from_id(cpal::HostId::PulseAudio)
        && host.default_output_device().is_some()
    {
        return host;
    }
    cpal::default_host()
}

fn open_output(wanted: Option<String>, failed: Arc<AtomicBool>) -> anyhow::Result<cpal::Stream> {
    let host = host();
    let chosen = wanted.and_then(|id| host.output_devices().ok()?.find(|device| device.id().is_ok_and(|found| found.to_string() == id)));
    let device = chosen.or_else(|| host.default_output_device()).ok_or_else(|| anyhow::anyhow!("there is no output device"))?;
    let (rate, channels) = device.default_output_config().map_or((RATE, 2), |config| (config.sample_rate(), config.channels()));
    let same = device
        .supported_output_configs()
        .is_ok_and(|mut configs| configs.any(|config| config.channels() == 2 && (config.min_sample_rate()..=config.max_sample_rate()).contains(&RATE)));
    let (rate, channels) = if same { (RATE, 2) } else { (rate, channels) };
    let config = cpal::StreamConfig { channels, sample_rate: rate, buffer_size: buffer_size(&device, rate) };
    let mut mixed: Vec<f32> = Vec::new();
    let mut resampler = Resampler::new(RATE, rate, 2);
    let mut ready: VecDeque<f32> = VecDeque::new();
    let stream = device.build_output_stream(
        config,
        move |out: &mut [f32], _: &cpal::OutputCallbackInfo| {
            let frames = out.len() / channels as usize;
            while ready.len() < frames * 2 {
                mixed.resize(FRAME * 2, 0.);
                ENGINE.render(&mut mixed);
                resampler.push(&mixed, &mut ready);
            }
            for frame in out.chunks_exact_mut(channels as usize) {
                let (left, right) = (ready.pop_front().unwrap_or_default(), ready.pop_front().unwrap_or_default());
                match frame {
                    [mono] => *mono = (left + right) * 0.5,
                    [first, second, rest @ ..] => {
                        (*first, *second) = (left, right);
                        rest.fill(0.);
                    }
                    [] => {}
                }
            }
        },
        move |error| {
            tracing::warn!(%error, "sound output stopped");
            failed.store(true, Ordering::Relaxed);
            ENGINE.wake();
        },
        None,
    )?;
    stream.play()?;
    Ok(stream)
}

/// Asks for about 20 ms where the device allows choosing.
fn buffer_size(device: &cpal::Device, rate: u32) -> cpal::BufferSize {
    let wanted = rate / 50;
    match device.default_output_config().or_else(|_| device.default_input_config()).map(|config| *config.buffer_size()) {
        Ok(cpal::SupportedBufferSize::Range { min, max }) => cpal::BufferSize::Fixed(wanted.clamp(min, max.max(min))),
        _ => cpal::BufferSize::Default,
    }
}

/// Linear interpolation between sample rates; only used for devices that can't do 48 kHz.
struct Resampler {
    step: f64,
    position: f64,
    channels: usize,
    last: Vec<f32>,
}

impl Resampler {
    fn new(from: u32, to: u32, channels: usize) -> Self {
        Self { step: from as f64 / to as f64, position: 0., channels, last: vec![0.; channels] }
    }

    fn push(&mut self, input: &[f32], out: &mut VecDeque<f32>) {
        if self.step == 1. {
            out.extend(input);
            return;
        }
        let frames = input.len() / self.channels;
        // Position 0 is the last frame of the previous call.
        while self.position < frames as f64 {
            let index = self.position as usize;
            let part = (self.position - index as f64) as f32;
            for channel in 0..self.channels {
                let before = if index == 0 { self.last[channel] } else { input[(index - 1) * self.channels + channel] };
                let after = input[index * self.channels + channel];
                out.push_back(before + (after - before) * part);
            }
            self.position += self.step;
        }
        self.position -= frames as f64;
        if frames > 0 {
            self.last.copy_from_slice(&input[(frames - 1) * self.channels..frames * self.channels]);
        }
    }
}

/// A live source, such as someone's voice.
pub fn live(channels: usize, gain: f32) -> Playing {
    ENGINE.add(Feed::Live { channels, queue: Mutex::default() }, gain, true)
}

/// A clip that starts paused.
pub fn clip(pcm: Arc<Pcm>, gain: f32) -> Playing {
    ENGINE.add(Feed::Clip { pcm, position: AtomicUsize::new(0), repeat: false }, gain, false)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Sound {
    Message,
    Join,
    Leave,
    Mute,
    Unmute,
    Deafen,
    Undeafen,
    Ring,
}

impl Sound {
    fn pcm(self) -> Option<Arc<Pcm>> {
        static LOADED: LazyLock<Mutex<std::collections::HashMap<Sound, Arc<Pcm>>>> = LazyLock::new(Mutex::default);
        macro_rules! file {
            ($name:literal) => {
                include_bytes!(concat!("../../web/public/sounds/", $name, ".wav")).as_slice()
            };
        }
        let mut loaded = LOADED.lock();
        if let Some(pcm) = loaded.get(&self) {
            return Some(pcm.clone());
        }
        let bytes = match self {
            Self::Message => file!("bloom"),
            Self::Join => file!("call_join"),
            Self::Leave => file!("call_leave"),
            Self::Mute => file!("mute"),
            Self::Unmute => file!("unmute"),
            Self::Deafen => file!("deafen"),
            Self::Undeafen => file!("undeafen"),
            Self::Ring => file!("ringtone_loop"),
        };
        let pcm = Arc::new(crate::codec::decode(bytes.to_vec()).inspect_err(|error| tracing::error!(%error, "a sound is unreadable")).ok()?);
        loaded.insert(self, pcm.clone());
        Some(pcm)
    }

    pub fn play(self, gain: f32) {
        if gain <= 0. {
            return;
        }
        std::thread::spawn(move || {
            if let Some(pcm) = self.pcm() {
                let playing = clip(pcm, gain);
                // Paused sounds are cleared out of the list, so this one starts first.
                playing.set_playing(true);
                ENGINE.loose.lock().push(playing);
            }
        });
    }

    /// Repeats until dropped.
    pub fn repeat(self, gain: f32) -> Option<Playing> {
        Some(ENGINE.add(Feed::Clip { pcm: self.pcm()?, position: AtomicUsize::new(0), repeat: true }, gain, true))
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Device {
    pub id: String,
    pub name: String,
}

fn describe(devices: impl Iterator<Item = cpal::Device>) -> Vec<Device> {
    devices
        .filter_map(|device| Some(Device { id: device.id().ok()?.to_string(), name: device.description().ok()?.name().to_owned() }))
        // Monitors record what the computer plays; nobody means them when picking a microphone.
        .filter(|device| !device.id.ends_with(".monitor"))
        .collect()
}

pub fn microphones() -> Vec<Device> {
    host().input_devices().map(describe).unwrap_or_default()
}

pub fn speakers() -> Vec<Device> {
    host().output_devices().map(describe).unwrap_or_default()
}

/// What the system calls its default microphone and speaker.
pub fn default_names() -> (String, String) {
    let name = |device: Option<cpal::Device>| device.and_then(|device| Some(device.description().ok()?.name().to_owned())).unwrap_or_default();
    let host = host();
    (name(host.default_input_device()), name(host.default_output_device()))
}

/// The root mean square of some samples, from 0 to 1.
pub fn loudness(data: &[i16]) -> f32 {
    let energy: f32 = data.iter().map(|sample| (*sample as f32 / i16::MAX as f32).powi(2)).sum();
    (energy / data.len().max(1) as f32).sqrt()
}

pub fn set_speaker(device: Option<String>) {
    let mut current = ENGINE.device.lock();
    if *current != device {
        *current = device;
        let _ = ENGINE.wake.send(Wake::Reopen);
    }
}

/// Tells when someone is talking, with the same thresholds as the web client.
pub struct Activity {
    energy: f32,
    samples: usize,
    loud: u32,
    quiet: u32,
    speaking: bool,
}

impl Activity {
    const WINDOW: usize = FRAME * 4;

    pub fn new() -> Self {
        Self { energy: 0., samples: 0, loud: 0, quiet: 0, speaking: false }
    }

    pub fn push(&mut self, data: &[i16], channels: usize) -> bool {
        for sample in data.iter().step_by(channels.max(1)) {
            let sample = *sample as f32 / i16::MAX as f32;
            self.energy += sample * sample;
            self.samples += 1;
        }
        if self.samples >= Self::WINDOW {
            let level = (self.energy / self.samples as f32).sqrt();
            (self.energy, self.samples) = (0., 0);
            if level >= if self.speaking { 0.007 } else { 0.012 } {
                self.loud += 1;
                self.quiet = 0;
                self.speaking |= self.loud >= 2;
            } else {
                self.quiet += 1;
                self.loud = 0;
                // Pauses between words are shorter than 240 ms.
                self.speaking &= self.quiet < 6;
            }
        }
        self.speaking
    }
}

/// How noise is taken out of the microphone. Either replaces the milder noise suppression of
/// WebRTC, since two in a row make voices sound hollow.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum NoiseFilter {
    /// RNNoise: about a third of the work and 20 ms less delay.
    Performance,
    /// DeepFilterNet3: removes far more, typing and clicks included.
    #[default]
    Quality,
}

enum Denoiser {
    Performance(Box<DenoiseState<'static>>),
    Quality(Box<dfn3_rs::Denoiser>),
}

impl Denoiser {
    fn new(filter: NoiseFilter) -> Self {
        match filter {
            NoiseFilter::Performance => Self::Performance(DenoiseState::new()),
            NoiseFilter::Quality => {
                let mut state = Box::<dfn3_rs::Denoiser>::default();
                // By default it mutes frames that are mostly noise and skips steps in clear ones.
                // Typing while talking makes it jump between those many times a second, which
                // sounds like a robot. These limits are out of reach, so it always does the same.
                state.set_thresholds(-100., 100., 100.);
                Self::Quality(state)
            }
        }
    }

    fn clean(&mut self, frame: &mut [i16; FRAME]) {
        match self {
            // RNNoise wants the range of 16-bit samples.
            Self::Performance(state) => {
                let mut quiet = [0.; FRAME];
                state.process_frame(&mut quiet, &frame.map(f32::from));
                *frame = quiet.map(|sample| sample as i16);
            }
            Self::Quality(state) => {
                let mut samples = frame.map(|sample| f32::from(sample) / 32768.);
                state.process_frame(&mut samples);
                *frame = samples.map(|sample| (sample * 32768.) as i16);
            }
        }
    }
}

/// Takes echo and noise out of what the microphone hears and evens out its volume.
struct Cleaner {
    processing: AudioProcessingModule,
    filter: Option<NoiseFilter>,
    denoiser: Option<Denoiser>,
}

impl Cleaner {
    fn new(filter: Option<NoiseFilter>) -> Self {
        Self { processing: AudioProcessingModule::new(true, true, true, filter.is_none()), filter, denoiser: filter.map(Denoiser::new) }
    }

    /// `played` is what came out of the speakers meanwhile, in whole frames.
    fn clean(&mut self, frame: &mut [i16; FRAME], played: &mut [i16]) {
        if !played.is_empty() {
            let _ = self.processing.process_reverse_stream(played, RATE as i32, 1);
        }
        let _ = self.processing.set_stream_delay_ms(40);
        let _ = self.processing.process_stream(frame, RATE as i32, 1);
        // Last, because the echo canceller needs the untouched signal.
        if let Some(denoiser) = &mut self.denoiser {
            denoiser.clean(frame);
        }
    }
}

/// The open microphone. It closes when this is dropped.
pub struct Microphone {
    gain: Arc<AtomicU32>,
    filter: Arc<Mutex<Option<NoiseFilter>>>,
    stop: Arc<AtomicBool>,
    _stream: cpal::Stream,
}

impl Drop for Microphone {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        ENGINE.listening.fetch_sub(1, Ordering::Relaxed);
    }
}

impl Microphone {
    /// Calls `sink` with 10 ms of cleaned mono audio at a time, on its own thread.
    pub fn open(wanted: Option<String>, gain: f32, filter: Option<NoiseFilter>, mut sink: impl FnMut(&[i16]) + Send + 'static) -> anyhow::Result<Self> {
        let host = host();
        let chosen = wanted.and_then(|id| host.input_devices().ok()?.find(|device| device.id().is_ok_and(|found| found.to_string() == id)));
        let device = chosen.or_else(|| host.default_input_device()).ok_or_else(|| anyhow::anyhow!("there is no microphone"))?;
        let (rate, channels) = device.default_input_config().map_or((RATE, 1), |config| (config.sample_rate(), config.channels()));
        let same = device
            .supported_input_configs()
            .is_ok_and(|mut configs| configs.any(|config| config.channels() == 1 && (config.min_sample_rate()..=config.max_sample_rate()).contains(&RATE)));
        let (rate, channels) = if same { (RATE, 1) } else { (rate, channels) };
        let config = cpal::StreamConfig { channels, sample_rate: rate, buffer_size: buffer_size(&device, rate) };
        let (send, receive) = std::sync::mpsc::sync_channel::<Vec<f32>>(64);
        let stream = device.build_input_stream(
            config,
            move |data: &[f32], _: &cpal::InputCallbackInfo| {
                let mono = data.chunks_exact(channels as usize).map(|frame| frame.iter().sum::<f32>() / channels as f32).collect();
                let _ = send.try_send(mono);
            },
            |error| tracing::warn!(%error, "the microphone stopped"),
            None,
        )?;
        stream.play()?;
        ENGINE.listening.fetch_add(1, Ordering::Relaxed);
        ENGINE.reverse.lock().clear();
        let gain = Arc::new(AtomicU32::new(gain.to_bits()));
        let stop = Arc::new(AtomicBool::new(false));
        let filter = Arc::new(Mutex::new(filter));
        let (volume, wanted, stopped) = (gain.clone(), filter.clone(), stop.clone());
        std::thread::Builder::new().name("microphone".into()).spawn(move || {
            let mut cleaner = Cleaner::new(*wanted.lock());
            let mut resampler = Resampler::new(rate, RATE, 1);
            let mut waiting: VecDeque<f32> = VecDeque::new();
            let mut frame = [0i16; FRAME];
            while let Ok(data) = receive.recv() {
                if stopped.load(Ordering::Relaxed) {
                    return;
                }
                let filter = *wanted.lock();
                if filter != cleaner.filter {
                    cleaner = Cleaner::new(filter);
                }
                resampler.push(&data, &mut waiting);
                while waiting.len() >= FRAME {
                    let gain = f32::from_bits(volume.load(Ordering::Relaxed));
                    for (sample, value) in frame.iter_mut().zip(waiting.drain(..FRAME)) {
                        *sample = (value * i16::MAX as f32).clamp(i16::MIN as f32, i16::MAX as f32) as i16;
                    }
                    let mut played: Vec<i16> = {
                        let mut reverse = ENGINE.reverse.lock();
                        let whole = reverse.len() / FRAME * FRAME;
                        reverse.drain(..whole).collect()
                    };
                    cleaner.clean(&mut frame, &mut played);
                    if gain != 1. {
                        for sample in &mut frame {
                            *sample = (*sample as f32 * gain).clamp(i16::MIN as f32, i16::MAX as f32) as i16;
                        }
                    }
                    sink(&frame);
                }
            }
        })?;
        Ok(Self { gain, filter, stop, _stream: stream })
    }

    pub fn set_gain(&self, gain: f32) {
        self.gain.store(gain.to_bits(), Ordering::Relaxed);
    }

    pub fn set_filter(&self, filter: Option<NoiseFilter>) {
        *self.filter.lock() = filter;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resampling_keeps_pitch_and_length() {
        let wave = |rate: f32| -> Vec<f32> { (0..rate as usize / 10).map(|at| (at as f32 / rate * 440. * std::f32::consts::TAU).sin()).collect() };
        let mut resampler = Resampler::new(44_100, 48_000, 1);
        let mut out = VecDeque::new();
        for part in wave(44_100.).chunks(441) {
            resampler.push(part, &mut out);
        }
        assert!(out.len().abs_diff(4800) <= 2, "{}", out.len());
        let error = out.iter().skip(2).zip(wave(48_000.).iter().skip(1)).map(|(a, b)| (a - b).abs()).fold(0., f32::max);
        assert!(error < 0.08, "{error}");
    }

    #[test]
    fn live_sources_wait_then_play_and_never_lag() {
        let source = Playing(Arc::new(Source {
            feed: Feed::Live { channels: 1, queue: Mutex::default() },
            gain: AtomicU32::new(1f32.to_bits()),
            playing: AtomicBool::new(true),
        }));
        let mut out = vec![0.; FRAME * 2];
        source.push(&[i16::MAX; FRAME]);
        source.0.mix(&mut out);
        assert_eq!(out[0], 0.);
        source.push(&[i16::MAX; FRAME * 2]);
        source.0.mix(&mut out);
        assert!((out[0] - 1.).abs() < 1e-3 && (out[1] - 1.).abs() < 1e-3);
        for _ in 0..100 {
            source.push(&[0; FRAME]);
        }
        let Feed::Live { queue, .. } = &source.0.feed else { unreachable!() };
        assert!(queue.lock().0.len() <= LATE);
    }

    #[test]
    fn speaking_needs_more_than_a_click() {
        let mut activity = Activity::new();
        let (loud, silent) = ([2000i16; FRAME], [0i16; FRAME]);
        for _ in 0..4 {
            assert!(!activity.push(&loud, 1));
        }
        for _ in 0..4 {
            activity.push(&loud, 1);
        }
        assert!(activity.push(&silent, 1));
        for _ in 0..30 {
            activity.push(&silent, 1);
        }
        assert!(!activity.push(&silent, 1));
    }

    #[test]
    fn noise_filters_silence_a_fan() {
        for (filter, least) in [(NoiseFilter::Performance, 10.), (NoiseFilter::Quality, 30.)] {
            let reduction = fan_reduction(filter);
            assert!(reduction > least, "{filter:?}: {reduction}");
        }
    }

    /// How many times quieter steady noise gets.
    fn fan_reduction(filter: NoiseFilter) -> f32 {
        let mut seed = 1u32;
        let mut noise = || {
            [0; FRAME].map(|_| {
                seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                (seed >> 16) as i16 / 32
            })
        };
        let mut cleaner = Cleaner::new(Some(filter));
        let mut left = 0f32;
        for at in 0..500 {
            let mut frame = noise();
            cleaner.clean(&mut frame, &mut []);
            // RNNoise takes a few seconds to get used to steady noise.
            if at >= 400 {
                left = left.max(loudness(&frame));
            }
        }
        loudness(&noise()) / left.max(1e-6)
    }

    /// `cargo test lists_devices -- --ignored --nocapture`
    #[test]
    #[ignore]
    fn lists_devices() {
        println!("microphones {:#?}\nspeakers {:#?}", microphones(), speakers());
        for device in host().input_devices().unwrap() {
            println!("{}", device.id().unwrap());
        }
    }
}
