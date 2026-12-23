//! Reads the audio people send and writes voice messages as Opus in WebM, like browsers record them.

use anyhow::{Context, bail};
use symphonia::core::{
    codecs::audio::{AudioDecoderOptions, well_known::CODEC_ID_OPUS},
    errors::Error,
    formats::{FormatOptions, TrackType, probe::Hint},
    io::MediaSourceStream,
    meta::MetadataOptions,
};
#[allow(clippy::unsafe_removed_from_name)]
use unsafe_libopus as opus;

use crate::audio::{FRAME, Pcm, RATE};

const OPUS_FRAME: usize = FRAME * 2;

struct Decoder(*mut opus::OpusDecoder);

impl Decoder {
    fn new(channels: usize) -> anyhow::Result<Self> {
        let mut error = 0;
        // SAFETY: the arguments are valid and the result is checked before use.
        let decoder = unsafe { opus::opus_decoder_create(RATE as i32, channels as i32, &mut error) };
        if decoder.is_null() || error != 0 {
            bail!("no Opus decoder ({error})");
        }
        Ok(Self(decoder))
    }

    fn decode(&mut self, packet: &[u8], channels: usize, out: &mut Vec<i16>) {
        let mut pcm = vec![0i16; 5760 * channels];
        // SAFETY: `pcm` holds the 120 ms a packet can have at most, and `packet` is `len` bytes long.
        let frames = unsafe { opus::opus_decode(self.0, packet.as_ptr(), packet.len() as i32, pcm.as_mut_ptr(), 5760, 0) };
        if frames > 0 {
            out.extend(&pcm[..frames as usize * channels]);
        }
    }
}

impl Drop for Decoder {
    fn drop(&mut self) {
        // SAFETY: created by `opus_decoder_create` and destroyed once.
        unsafe { opus::opus_decoder_destroy(self.0) }
    }
}

/// Decodes a whole file to 48 kHz.
pub fn decode(bytes: Vec<u8>) -> anyhow::Result<Pcm> {
    let source = MediaSourceStream::new(Box::new(std::io::Cursor::new(bytes)), Default::default());
    let mut format = symphonia::default::get_probe().probe(&Hint::new(), source, FormatOptions::default(), MetadataOptions::default())?;
    let track = format.default_track(TrackType::Audio).context("no audio track")?;
    let id = track.id;
    let params = track.codec_params.as_ref().and_then(|params| params.audio()).context("unknown audio")?.clone();
    let mut samples: Vec<i16> = Vec::new();
    let mut channels = params.channels.as_ref().map_or(1, |channels| channels.count()).max(1);
    let mut rate = params.sample_rate.unwrap_or(RATE);
    if params.codec == CODEC_ID_OPUS {
        channels = channels.min(2);
        rate = RATE;
        let mut decoder = Decoder::new(channels)?;
        while let Ok(Some(packet)) = format.next_packet() {
            if packet.track_id == id {
                decoder.decode(&packet.data, channels, &mut samples);
            }
        }
    } else {
        let mut decoder = symphonia::default::get_codecs().make_audio_decoder(&params, &AudioDecoderOptions::default())?;
        let mut part: Vec<i16> = Vec::new();
        while let Ok(Some(packet)) = format.next_packet() {
            if packet.track_id != id {
                continue;
            }
            match decoder.decode(&packet) {
                Ok(decoded) => {
                    channels = decoded.spec().channels().count().max(1);
                    rate = decoded.spec().rate();
                    decoded.copy_to_vec_interleaved(&mut part);
                    samples.extend(&part);
                }
                Err(Error::DecodeError(_) | Error::IoError(_)) => {}
                Err(error) => return Err(error.into()),
            }
        }
    }
    if samples.is_empty() {
        bail!("the audio is empty");
    }
    if channels > 2 {
        samples = samples.chunks_exact(channels).flat_map(|frame| [frame[0], frame[1]]).collect();
        channels = 2;
    }
    if rate != RATE {
        samples = resample(&samples, channels, rate);
    }
    Ok(Pcm { channels, samples })
}

fn resample(samples: &[i16], channels: usize, rate: u32) -> Vec<i16> {
    let frames = samples.len() / channels;
    let step = rate as f64 / RATE as f64;
    let count = (frames as f64 / step) as usize;
    let mut out = Vec::with_capacity(count * channels);
    for frame in 0..count {
        let position = frame as f64 * step;
        let index = position as usize;
        let part = position - index as f64;
        for channel in 0..channels {
            let before = samples[index * channels + channel] as f64;
            let after = samples[(index + 1).min(frames - 1) * channels + channel] as f64;
            out.push((before + (after - before) * part) as i16);
        }
    }
    out
}

/// Encodes a mono recording at 32 kbit/s.
pub struct VoiceEncoder {
    encoder: *mut opus::OpusEncoder,
    waiting: Vec<i16>,
    packets: Vec<Vec<u8>>,
}

// SAFETY: the encoder is only reached through `&mut self`.
unsafe impl Send for VoiceEncoder {}

impl Drop for VoiceEncoder {
    fn drop(&mut self) {
        // SAFETY: created by `opus_encoder_create` and destroyed once.
        unsafe { opus::opus_encoder_destroy(self.encoder) }
    }
}

impl VoiceEncoder {
    pub fn new() -> anyhow::Result<Self> {
        let mut error = 0;
        // SAFETY: the arguments are valid and the result is checked before use.
        let encoder = unsafe { opus::opus_encoder_create(RATE as i32, 1, opus::OPUS_APPLICATION_VOIP, &mut error) };
        if encoder.is_null() || error != 0 {
            bail!("no Opus encoder ({error})");
        }
        // SAFETY: the encoder is valid and the request takes one i32.
        unsafe { opus::opus_encoder_ctl!(encoder, opus::OPUS_SET_BITRATE_REQUEST, 32_000) };
        Ok(Self { encoder, waiting: Vec::new(), packets: Vec::new() })
    }

    pub fn push(&mut self, data: &[i16]) {
        self.waiting.extend(data);
        while self.waiting.len() >= OPUS_FRAME {
            let mut packet = vec![0u8; 1275];
            // SAFETY: `waiting` holds a whole 20 ms frame and `packet` is as long as stated.
            let size = unsafe { opus::opus_encode(self.encoder, self.waiting.as_ptr(), OPUS_FRAME as i32, packet.as_mut_ptr(), packet.len() as i32) };
            self.waiting.drain(..OPUS_FRAME);
            if size > 0 {
                packet.truncate(size as usize);
                self.packets.push(packet);
            }
        }
    }

    /// The finished file.
    pub fn finish(mut self) -> Vec<u8> {
        if !self.waiting.is_empty() {
            let missing = OPUS_FRAME - self.waiting.len();
            self.push(&vec![0; missing]);
        }
        webm(&self.packets)
    }
}

fn element(id: &[u8], body: &[u8]) -> Vec<u8> {
    let mut out = id.to_vec();
    // An eight byte size keeps the writer simple.
    out.extend((body.len() as u64 | 1 << 56).to_be_bytes());
    out.extend(body);
    out
}

fn number(id: &[u8], value: u64) -> Vec<u8> {
    let bytes = value.to_be_bytes();
    let skip = bytes.iter().take_while(|byte| **byte == 0).count().min(7);
    element(id, &bytes[skip..])
}

fn webm(packets: &[Vec<u8>]) -> Vec<u8> {
    const PRE_SKIP: u16 = 312;
    let mut head = b"OpusHead\x01\x01".to_vec();
    head.extend(PRE_SKIP.to_le_bytes());
    head.extend(RATE.to_le_bytes());
    head.extend([0, 0, 0]);
    let header = [
        number(&[0x42, 0x86], 1),
        number(&[0x42, 0xF7], 1),
        number(&[0x42, 0xF2], 4),
        number(&[0x42, 0xF3], 8),
        element(&[0x42, 0x82], b"webm"),
        number(&[0x42, 0x87], 4),
        number(&[0x42, 0x85], 2),
    ]
    .concat();
    let info = [
        number(&[0x2A, 0xD7, 0xB1], 1_000_000),
        element(&[0x44, 0x89], &(packets.len() as f64 * 20.).to_be_bytes()),
        element(&[0x4D, 0x80], b"ysocial"),
        element(&[0x57, 0x41], b"ysocial"),
    ]
    .concat();
    let sound = [element(&[0xB5], &(RATE as f64).to_be_bytes()), number(&[0x9F], 1)].concat();
    let track = [
        number(&[0xD7], 1),
        number(&[0x73, 0xC5], 1),
        number(&[0x83], 2),
        element(&[0x86], b"A_OPUS"),
        element(&[0x63, 0xA2], &head),
        number(&[0x56, 0xAA], PRE_SKIP as u64 * 1_000_000_000 / RATE as u64),
        number(&[0x56, 0xBB], 80_000_000),
        element(&[0xE1], &sound),
    ]
    .concat();
    let mut segment = [element(&[0x15, 0x49, 0xA9, 0x66], &info), element(&[0x16, 0x54, 0xAE, 0x6B], &element(&[0xAE], &track))].concat();
    // Block times are 16 bit offsets into their cluster, so each covers five seconds.
    for (index, group) in packets.chunks(250).enumerate() {
        let mut cluster = number(&[0xE7], index as u64 * 5000);
        for (position, packet) in group.iter().enumerate() {
            let mut block = vec![0x81];
            block.extend((position as i16 * 20).to_be_bytes());
            block.push(0x80);
            block.extend(packet);
            cluster.extend(element(&[0xA3], &block));
        }
        segment.extend(element(&[0x1F, 0x43, 0xB6, 0x75], &cluster));
    }
    [element(&[0x1A, 0x45, 0xDF, 0xA3], &header), element(&[0x18, 0x53, 0x80, 0x67], &segment)].concat()
}

/// Shrinks a recording's levels to the bars a voice message carries, from 0 to 1.
pub fn wave(levels: &[f32], count: usize) -> Vec<f32> {
    let peak = levels.iter().copied().fold(0.001, f32::max);
    let count = count.min(levels.len());
    (0..count)
        .map(|index| {
            let part = &levels[index * levels.len() / count..((index + 1) * levels.len() / count).max(index * levels.len() / count + 1)];
            (part.iter().copied().fold(0., f32::max) / peak * 100.).round() / 100.
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_recording_survives_the_round_trip() {
        let mut encoder = VoiceEncoder::new().unwrap();
        let tone: Vec<i16> = (0..RATE as usize * 6).map(|at| ((at as f32 / RATE as f32 * 440. * std::f32::consts::TAU).sin() * 12_000.) as i16).collect();
        for part in tone.chunks(FRAME) {
            encoder.push(part);
        }
        let file = encoder.finish();
        if let Ok(path) = std::env::var("YSOCIAL_VOICE_OUT") {
            std::fs::write(path, &file).unwrap();
        }
        assert!(file.len() < 6 * 6000, "{}", file.len());
        let pcm = decode(file).unwrap();
        assert_eq!(pcm.channels, 1);
        assert!((pcm.seconds() - 6.).abs() < 0.05, "{}", pcm.seconds());
        let crossings = pcm.samples[RATE as usize..RATE as usize * 2].windows(2).filter(|pair| pair[0] < 0 && pair[1] >= 0).count();
        assert!(crossings.abs_diff(440) <= 2, "{crossings}");
    }

    #[test]
    fn reads_the_app_sounds() {
        let pcm = decode(include_bytes!("../../web/public/sounds/bloom.wav").to_vec()).unwrap();
        assert!(pcm.seconds() > 0.3 && pcm.samples.iter().any(|sample| sample.abs() > 1000));
    }

    #[test]
    fn waves_fit_the_payload() {
        assert_eq!(wave(&[0.1, 0.2, 0.4, 0.2], 2), [0.5, 1.]);
        assert_eq!(wave(&[], 40), Vec::<f32>::new());
    }
}
