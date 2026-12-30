//! Everything on screen.

mod app;
mod body;
mod call_banner;
mod call_kit;
mod call_screen;
mod cards;
mod chat;
mod compose;
mod composer;
mod devices;
mod dock;
mod emoji;
mod emoji_font;
mod files;
mod gifs;
mod info;
mod kit;
mod list;
mod login;
mod media;
mod mention;
mod name_paint;
mod overlay;
mod report;
mod row;
mod scroll;
mod search;
mod settings;
mod share;
mod sidebar;
mod stage;
mod theme;
mod thread;
mod thread_view;
mod voice;

use std::sync::LazyLock;

use gpui_kit::*;
use tokio::runtime::Runtime;

use crate::api::Error;
use crate::dm::error_text;

pub use app::run;

/// Network, crypto and audio work runs here so the interface never waits for it.
static RUNTIME: LazyLock<Runtime> = LazyLock::new(|| {
    tokio::runtime::Builder::new_multi_thread().enable_all().thread_name("ysocial").build().expect("the async runtime starts")
});

/// Runs `work` in the background, then `done` back on the entity unless it is gone.
fn go<T: 'static, R: Send + 'static>(
    cx: &mut Context<T>,
    work: impl Future<Output = R> + Send + 'static,
    done: impl FnOnce(&mut T, R, &mut Context<T>) + 'static,
) {
    let work = RUNTIME.spawn(work);
    cx.spawn(async move |this, cx| {
        if let Ok(result) = work.await {
            let _ = this.update(cx, |this, cx| done(this, result, cx));
        }
    })
    .detach();
}

/// Like [`go`], for results that need the window too.
fn go_in<T: 'static, R: Send + 'static>(
    window: &Window,
    cx: &mut Context<T>,
    work: impl Future<Output = R> + Send + 'static,
    done: impl FnOnce(&mut T, R, &mut Window, &mut Context<T>) + 'static,
) {
    let work = RUNTIME.spawn(work);
    cx.spawn_in(window, async move |this, cx| {
        if let Ok(result) = work.await {
            let _ = this.update_in(cx, |this, window, cx| done(this, result, window, cx));
        }
    })
    .detach();
}

/// Runs `work` in the background for a caller that waits, with errors in the website's words.
fn attempt<R: Send + 'static>(cx: &App, work: impl Future<Output = std::result::Result<R, Error>> + Send + 'static) -> Task<std::result::Result<R, String>> {
    let work = RUNTIME.spawn(work);
    cx.foreground_executor().spawn(async move {
        match work.await {
            Ok(result) => result.map_err(|error| error_text(&error)),
            Err(_) => Err("Something went wrong. Try again.".into()),
        }
    })
}

/// A short time of day in the system's style: "14:05" or "2:05 PM".
fn clock(time: &chrono::DateTime<chrono::Local>) -> String {
    static TWELVE: LazyLock<bool> = LazyLock::new(|| {
        let locale = ["LC_ALL", "LC_TIME", "LANG"].iter().find_map(|name| std::env::var(name).ok().filter(|value| !value.is_empty())).unwrap_or_default();
        ["en_US", "en_CA", "en_AU", "en_NZ", "en_IN", "en_PH"].iter().any(|twelve| locale.starts_with(twelve))
    });
    time.format(if *TWELVE { "%-I:%M %p" } else { "%H:%M" }).to_string()
}
