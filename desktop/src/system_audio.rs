//! What other programs play, for sharing a screen with sound.
//!
//! Recording the whole output would send people their own voices back. So on Linux every other
//! program's stream is recorded on its own and mixed here, leaving out what this app plays.

use crate::audio::FRAME;

/// Stops recording when dropped.
pub struct SystemAudio {
    _stop: std::sync::mpsc::Sender<()>,
}

pub const fn supported() -> bool {
    cfg!(target_os = "linux")
}

#[cfg(not(target_os = "linux"))]
impl SystemAudio {
    pub fn start(_: impl FnMut(&[i16]) + Send + 'static) -> anyhow::Result<Self> {
        anyhow::bail!("sharing sound is not supported on this system")
    }
}

#[cfg(target_os = "linux")]
impl SystemAudio {
    /// Calls `sink` with 10 ms of stereo at 48 kHz at a time, silence included.
    pub fn start(sink: impl FnMut(&[i16]) + Send + 'static) -> anyhow::Result<Self> {
        let lister = linux::Lister::connect()?;
        let client = pulseaudio::Client::from_env(c"ysocial")?;
        let (stop, stopped) = std::sync::mpsc::channel();
        std::thread::Builder::new().name("system-audio".into()).spawn(move || linux::run(lister, client, sink, stopped))?;
        Ok(Self { _stop: stop })
    }
}

/// Adds `samples` to `out`, keeping loud mixes from wrapping around.
fn mix_into(out: &mut [i16], samples: impl Iterator<Item = i16>) {
    for (out, sample) in out.iter_mut().zip(samples) {
        *out = out.saturating_add(sample);
    }
}

#[cfg(target_os = "linux")]
mod linux {
    use std::{
        collections::{HashMap, VecDeque},
        io::BufReader,
        os::unix::net::UnixStream,
        sync::{Arc, mpsc},
        time::{Duration, Instant},
    };

    use parking_lot::Mutex;
    use pulseaudio::{Client, RecordStream, protocol};

    use super::{FRAME, mix_into};
    use crate::audio::RATE;

    /// The client library can't list what is playing, so this asks over a connection of its own.
    pub struct Lister {
        socket: BufReader<UnixStream>,
        version: u16,
        sequence: u32,
    }

    pub struct Playing {
        index: u32,
        sink: u32,
        ours: bool,
    }

    impl Lister {
        pub fn connect() -> anyhow::Result<Self> {
            let path = pulseaudio::socket_path_from_env().ok_or_else(|| anyhow::anyhow!("PulseAudio is not running"))?;
            let stream = UnixStream::connect(path)?;
            stream.set_read_timeout(Some(Duration::from_secs(2)))?;
            let mut socket = BufReader::new(stream);
            let cookie = pulseaudio::cookie_path_from_env().and_then(|path| std::fs::read(path).ok()).unwrap_or_default();
            let auth = protocol::AuthParams { version: protocol::MAX_VERSION, supports_shm: false, supports_memfd: false, cookie };
            protocol::write_command_message(socket.get_mut(), 0, &protocol::Command::Auth(auth), protocol::MAX_VERSION)?;
            let (_, reply) = protocol::read_reply_message::<protocol::AuthReply>(&mut socket, protocol::MAX_VERSION)?;
            let version = reply.version.min(protocol::MAX_VERSION);
            let mut props = protocol::Props::new();
            props.set(protocol::Prop::ApplicationName, c"ysocial");
            protocol::write_command_message(socket.get_mut(), 1, &protocol::Command::SetClientName(props), version)?;
            protocol::read_reply_message::<protocol::SetClientNameReply>(&mut socket, version)?;
            Ok(Self { socket, version, sequence: 1 })
        }

        fn ask<T: protocol::CommandReply>(&mut self, command: &protocol::Command) -> anyhow::Result<T> {
            self.sequence += 1;
            protocol::write_command_message(self.socket.get_mut(), self.sequence, command, self.version)?;
            Ok(protocol::read_reply_message::<T>(&mut self.socket, self.version)?.1)
        }

        pub fn playing(&mut self) -> anyhow::Result<Vec<Playing>> {
            let pid = std::process::id().to_string();
            let ours = |props: &protocol::Props| {
                props
                    .get(protocol::Prop::ApplicationProcessId)
                    .is_some_and(|value| String::from_utf8_lossy(value).trim_end_matches('\0') == pid)
            };
            let inputs: protocol::SinkInputInfoList = self.ask(&protocol::Command::GetSinkInputInfoList)?;
            let clients: protocol::ClientInfoList = self.ask(&protocol::Command::GetClientInfoList)?;
            let mine: Vec<u32> = clients.iter().filter(|client| ours(&client.props)).map(|client| client.index).collect();
            Ok(inputs
                .into_iter()
                .map(|input| Playing {
                    index: input.index,
                    sink: input.sink_index,
                    ours: ours(&input.props) || input.client_index.is_some_and(|client| mine.contains(&client)),
                })
                .collect())
        }
    }

    type Queue = Arc<Mutex<VecDeque<i16>>>;

    async fn record(client: &Client, input: &Playing, queue: Queue) -> anyhow::Result<RecordStream> {
        let monitor = client.sink_info(input.sink).await?.monitor_source_index;
        let mut odd: Option<u8> = None;
        let params = protocol::RecordStreamParams {
            sample_spec: protocol::SampleSpec { format: protocol::SampleFormat::S16Le, channels: 2, sample_rate: RATE },
            channel_map: protocol::ChannelMap::stereo(),
            source_index: monitor,
            direct_on_input_index: Some(input.index),
            buffer_attr: protocol::stream::BufferAttr { fragment_size: (FRAME * 4) as u32, ..Default::default() },
            flags: protocol::stream::StreamFlags { adjust_latency: true, ..Default::default() },
            cvolume: Some(protocol::ChannelVolume::norm(2)),
            ..Default::default()
        };
        let sink = move |bytes: &[u8]| {
            let mut queue = queue.lock();
            let mut bytes = bytes.iter().copied();
            if let Some(low) = odd.take()
                && let Some(high) = bytes.next()
            {
                queue.push_back(i16::from_le_bytes([low, high]));
            }
            while let Some(low) = bytes.next() {
                match bytes.next() {
                    Some(high) => queue.push_back(i16::from_le_bytes([low, high])),
                    None => odd = Some(low),
                }
            }
            // 200 ms at most, in whole stereo frames.
            let extra = queue.len().saturating_sub(FRAME * 2 * 20) & !1;
            queue.drain(..extra);
        };
        Ok(client.create_record_stream(params, sink).await?)
    }

    pub fn run(mut lister: Lister, client: Client, mut sink: impl FnMut(&[i16]), stopped: mpsc::Receiver<()>) {
        let mut streams: HashMap<u32, (Option<RecordStream>, Queue, bool)> = HashMap::new();
        let mut looked = None::<Instant>;
        let mut next = Instant::now();
        let mut out = [0i16; FRAME * 2];
        loop {
            if looked.is_none_or(|time| time.elapsed() > Duration::from_millis(500)) {
                looked = Some(Instant::now());
                match lister.playing() {
                    Ok(playing) => {
                        for gone in streams.extract_if(|index, _| !playing.iter().any(|input| input.index == *index)) {
                            if let (_, (Some(stream), ..)) = gone {
                                let _ = futures::executor::block_on(stream.delete());
                            }
                        }
                        for input in playing.iter().filter(|input| !input.ours) {
                            streams.entry(input.index).or_insert_with(|| {
                                let queue = Queue::default();
                                let stream = futures::executor::block_on(record(&client, input, queue.clone()))
                                    .inspect_err(|error| tracing::debug!(%error, "a program's sound can't be recorded"))
                                    .ok();
                                (stream, queue, false)
                            });
                        }
                    }
                    Err(error) => {
                        tracing::warn!(%error, "sharing sound stopped");
                        return;
                    }
                }
            }
            out.fill(0);
            for (_, queue, primed) in streams.values_mut() {
                let mut queue = queue.lock();
                // Starts 30 ms behind, so small gaps between deliveries stay inaudible.
                if !*primed && queue.len() < FRAME * 2 * 3 {
                    continue;
                }
                *primed = queue.len() >= out.len();
                let count = queue.len().min(out.len());
                mix_into(&mut out, queue.drain(..count));
            }
            sink(&out);
            next = (next + Duration::from_millis(10)).max(Instant::now() - Duration::from_millis(100));
            if !matches!(stopped.recv_timeout(next.saturating_duration_since(Instant::now())), Err(mpsc::RecvTimeoutError::Timeout)) {
                return;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn loud_mixes_do_not_wrap() {
        let mut out = [30_000i16, -30_000, 5];
        mix_into(&mut out, [10_000, -10_000, 1].into_iter());
        assert_eq!(out, [i16::MAX, i16::MIN, 6]);
    }

    /// Needs a running PulseAudio or PipeWire and something playing:
    /// `cargo test hears_other_programs -- --ignored`
    #[test]
    #[ignore]
    fn hears_other_programs() {
        let (send, receive) = std::sync::mpsc::channel();
        let audio = SystemAudio::start(move |frame| {
            let _ = send.send(frame.to_vec());
        })
        .unwrap();
        std::thread::sleep(std::time::Duration::from_secs(3));
        drop(audio);
        let samples: Vec<i16> = receive.try_iter().flatten().collect();
        assert!(samples.len().abs_diff(3 * 96_000) < 9_600, "{}", samples.len());
        let left: Vec<i16> = samples.iter().step_by(2).skip(72_000).copied().collect();
        let crossings = left.windows(2).filter(|pair| pair[0] < 0 && pair[1] >= 0).count() as f32 / (left.len() as f32 / 48_000.);
        println!("peak {} at {crossings} Hz", left.iter().copied().max().unwrap_or_default());
        assert!((crossings - 440.).abs() < 5., "{crossings}");
    }
}
