mod api;
mod audio;
mod auth;
mod call;
mod codec;
mod crypto;
mod dm;
#[cfg(test)]
mod e2e;
mod links;
mod live;
mod markdown;
mod payload;
mod screen;
mod store;
mod system_audio;
mod types;
mod ui;

fn main() {
    ui::run();
}
