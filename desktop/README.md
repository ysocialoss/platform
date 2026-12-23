# ysocial desktop

> _The desktop client for ysocial: direct messages, calls and screen sharing._

This is a native app built with Rust and [GPUI](https://www.gpui.rs), using the ready-made controls of [gpui-component](https://github.com/longbridge/gpui-component). It looks and works like the Messages page of the [web client](../web), and talks to the same [API](../api). There is no feed and there are no posts: links to them open in the browser.

Full documentation lives at [docs.ysocial.cc](https://docs.ysocial.cc).

## Highlights

- End-to-end encrypted messages with files, voice messages, GIFs, polls, reactions and groups, compatible with the web client
- Voice calls in chats and groups over LiveKit
- Screen sharing with the sound of other programs, without sending callers their own voices back
- Noise suppression for the microphone, with [RNNoise](https://jmvalin.ca/demo/rnnoise/) (Performance) or [DeepFilterNet3](https://github.com/Rikorose/DeepFilterNet) (Quality)
- Keeps running calls and messages next to each other: the call floats as a dock over the chats

## Overview

The app is written for Linux and has been tested on Wayland with PipeWire. X11 and PulseAudio should work too. Nobody has built it on macOS or Windows yet, and two things are missing there: sharing sound, and signing in through the browser, because nothing registers `ysocial://` links.

| Path | What is in it |
| --- | --- |
| `src/api.rs`, `src/auth.rs`, `src/live.rs` | Requests, sign-in and the event stream |
| `src/dm.rs`, `src/crypto.rs`, `src/payload.rs` | Conversations and their encryption |
| `src/call.rs`, `src/audio.rs`, `src/screen.rs`, `src/system_audio.rs` | Calls, sound and screen sharing |
| `src/ui` | Everything on screen |

## Usage

Needs a current stable Rust and clang 21 or newer, because LiveKit's WebRTC build doesn't compile with GCC or older versions of clang.

```sh
# Arch
sudo pacman -S --needed clang pkgconf alsa-lib glib2 libxkbcommon libxkbcommon-x11 libxcb libva

# Ubuntu 24.04, with clang from https://apt.llvm.org
sudo apt install pkg-config libasound2-dev libglib2.0-dev libxkbcommon-dev libxkbcommon-x11-dev libxcb1-dev libva-dev
```

```sh
cargo run
```

`libva` is optional and turns on hardware video encoding. The first build downloads WebRTC and takes a few minutes.

| Command | What it does |
| --- | --- |
| `cargo run` | Build and start the app |
| `cargo build --release` | Build `target/release/desktop` |
| `cargo test` | Run the tests |
| `cargo clippy --all-targets` | Run the linter |

| Variable | Default | Purpose |
| --- | --- | --- |
| `YSOCIAL_SERVER` | `https://ysocial.cc` | The server to use, such as `http://localhost:3000` |
| `YSOCIAL_DATA_DIR` | `~/.local/share/ysocial` | Where the session, chat keys and settings are kept |
| `YSOCIAL_LOG` | `warn` | How much to log, in the format of `RUST_LOG` |

On Linux the app adds `ysocial.desktop` to `~/.local/share/applications` when it starts, so that the browser can hand the sign-in back to it.

## Testing

`tests/web-vectors.json` holds messages and files encrypted by the web client's own code, which `cargo test` opens. After a change to the encryption on either side, check both directions (needs Node 24):

```sh
node tests/web-vectors.ts
YSOCIAL_VECTORS_OUT=/tmp/vectors.json cargo test crypto
node tests/web-vectors.ts check /tmp/vectors.json
```

More tests sign in to a staging server as its personas, send messages and hold a call. They change data on that server, so they only run when asked for:

```sh
YSOCIAL_TEST_SERVER=http://localhost:3100 YSOCIAL_TEST_PASSWORD=... cargo test e2e -- --ignored --test-threads 1
```

`cargo run --features driver` lets a script click, type and take screenshots.

## Contributing

Open an issue or a pull request. CI runs on every pull request, so run `cargo clippy --all-targets` and `cargo test` before you push.
