//! The window: signing in, the navigation around the chats, and quitting.

use std::time::Duration;

use futures::StreamExt;
use gpui_kit::component::TitleBar;
use gpui_kit::component::WindowExt as _;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::{Chat, Notice};
use super::devices::{DevicesEvent, DevicesView};
use super::dock::Dock;
use super::kit::*;
use super::list::{ListEvent, ListView, list_skeleton};
use super::login::{LoginView, SignedIn};
use super::sidebar::{Sidebar, SidebarEvent};
use super::theme::{self, colors};
use super::thread::{Thread, ThreadEvent};
use super::{attempt, body, compose, go_in, media, overlay, settings, share};
use crate::api::Api;
use crate::dm::{Dm, Enrollment, active_recovery};
use crate::store::{Prefs, Store};
use crate::types::*;
use crate::{audio, auth};

const PRODUCTION: &str = "https://ysocial.cc";
/// How many opened chats keep their place, draft and unsent messages.
const OPEN_CHATS: usize = 20;

actions!(ysocial, [Quit]);

pub fn run() {
    tracing_subscriber::fmt()
        .with_writer(std::io::stderr)
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_env("YSOCIAL_LOG").unwrap_or_else(|_| "warn,livekit=error,libwebrtc=off,pulseaudio::client::reactor=off,symphonia_core::formats::probe=error".into()),
        )
        .init();
    let link = std::env::args().nth(1).filter(|argument| argument.starts_with("ysocial://"));
    if auth::hand_over(link.as_deref()) {
        return;
    }
    if let Err(error) = auth::register_scheme() {
        tracing::warn!(%error, "could not register for sign-in links");
    }
    let server = std::env::var("YSOCIAL_SERVER").unwrap_or_else(|_| PRODUCTION.into());
    let server = server.trim_end_matches('/').to_owned();
    gpui_kit::application().with_assets(Assets).with_quit_mode(QuitMode::Explicit).run(move |cx| {
        gpui_kit::init(cx);
        theme::load_fonts(cx);
        let prefs = Prefs::load();
        theme::apply(prefs.theme, cx.window_appearance(), cx);
        audio::set_speaker(Some(prefs.output_device.clone()).filter(|id| !id.is_empty()));
        let store = match Store::open(&server) {
            Ok(store) => store,
            Err(error) => {
                eprintln!("ysocial could not open its data: {error}");
                std::process::exit(1);
            }
        };
        let api = Api::new(&server, store.token());
        media::install(api.clone(), cx);
        cx.bind_keys([KeyBinding::new(if cfg!(target_os = "macos") { "cmd-q" } else { "ctrl-q" }, Quit, None)]);
        let options = WindowOptions {
            window_bounds: Some(WindowBounds::centered(None, size(px(1280.), px(800.)), cx)),
            window_min_size: Some(size(px(760.), px(480.))),
            titlebar: Some(TitlebarOptions { title: Some("ysocial".into()), ..Default::default() }),
            window_decorations: Some(WindowDecorations::Server),
            app_id: Some("ysocial".into()),
            ..Default::default()
        };
        let opened = gpui_kit::open_window(options, cx, move |window, cx| cx.new(|cx| Main::new(api, store, prefs, window, cx)));
        cx.spawn(async move |cx| {
            let (window, main) = match opened.await {
                Ok(opened) => opened,
                Err(error) => {
                    eprintln!("ysocial could not open a window: {error}");
                    cx.update(|cx| cx.quit());
                    return;
                }
            };
            cx.update(|cx| {
                let view = main.clone();
                cx.on_window_closed(move |cx, _| {
                    if cx.windows().is_empty() {
                        quit(&view, cx);
                    }
                })
                .detach();
                let view = main.clone();
                cx.on_action(move |_: &Quit, cx| quit(&view, cx));
                let view = main.clone();
                cx.on_system_notification_response(move |response, cx| {
                    let tag = response.tag.to_string();
                    let view = view.clone();
                    let _ = window.update(cx, |_, window, cx| {
                        window.activate_window();
                        view.update(cx, |main, cx| main.notification(&tag, window, cx));
                    });
                });
            });
            let mut links = match auth::listen() {
                Ok(links) => links,
                Err(error) => {
                    tracing::warn!(%error, "sign-in links from the browser won't arrive");
                    return;
                }
            };
            while let Some(link) = links.next().await {
                let delivered = window.update(cx, |_, window, cx| {
                    window.activate_window();
                    main.update(cx, |main, cx| main.link(&link, cx));
                });
                if delivered.is_err() {
                    return;
                }
            }
        })
        .detach();
        cx.activate(true);
    });
}

/// Leaves the call before the process ends, so the others see it at once.
fn quit(main: &Entity<Main>, cx: &mut App) {
    let leaving = main.update(cx, |main, cx| match &main.screen {
        Screen::Shell(shell) => Some(shell.read(cx).chat.clone()),
        _ => None,
    });
    let leaving = leaving.map(|chat| chat.update(cx, |chat, _| chat.hang_up()));
    cx.spawn(async move |cx| {
        if let Some(leaving) = leaving {
            leaving.await;
        }
        cx.update(|cx| cx.quit());
    })
    .detach();
}

enum Screen {
    Loading { stuck: bool },
    Login(Entity<LoginView>),
    /// Signed in, but the account can't use messages yet.
    Waiting,
    Shell(Entity<Shell>),
}

struct Main {
    api: Api,
    store: Store,
    prefs: Prefs,
    used_before: bool,
    screen: Screen,
    overlay: Entity<overlay::Overlay>,
}

impl Main {
    fn new(api: Api, store: Store, prefs: Prefs, window: &mut Window, cx: &mut Context<Self>) -> Self {
        cx.observe_window_appearance(window, |this, window, cx| {
            let choice = match &this.screen {
                Screen::Shell(shell) => shell.read(cx).chat.read(cx).prefs.theme,
                _ => this.prefs.theme,
            };
            theme::apply(choice, window.appearance(), cx);
        })
        .detach();
        cx.observe_window_activation(window, |this, window, cx| {
            let active = window.is_window_active();
            if let Screen::Shell(shell) = &this.screen {
                shell.read(cx).chat.clone().update(cx, |chat, cx| chat.set_focused(active, cx));
            }
        })
        .detach();
        let used_before = store.token().is_some();
        let mut main = Self { api, store, prefs, used_before, screen: Screen::Loading { stuck: false }, overlay: overlay::install(cx) };
        if used_before {
            main.load(Duration::ZERO, window, cx);
        } else {
            main.login("", window, cx);
        }
        main
    }

    fn login(&mut self, error: &'static str, window: &mut Window, cx: &mut Context<Self>) {
        let (api, used) = (self.api.clone(), self.used_before);
        let view = cx.new(|cx| LoginView::new(api, error, used, window, cx));
        cx.subscribe_in(&view, window, |this, _, SignedIn(token), window, cx| {
            this.used_before = true;
            if let Err(error) = this.store.set_token(Some(token.clone())) {
                tracing::warn!(%error, "could not save the sign-in");
            }
            this.api.set_token(Some(token.clone()));
            this.load(Duration::ZERO, window, cx);
        })
        .detach();
        self.screen = Screen::Login(view);
        cx.notify();
    }

    /// Finds out who is signed in, for as long as it takes to reach the server.
    fn load(&mut self, after: Duration, window: &mut Window, cx: &mut Context<Self>) {
        self.screen = Screen::Loading { stuck: !after.is_zero() };
        cx.notify();
        let api = self.api.clone();
        let work = async move {
            tokio::time::sleep(after).await;
            auth::session(&api).await
        };
        go_in(window, cx, work, move |this, result, window, cx| match result {
            Ok(session) if !session.authenticated => this.sign_out(window, cx),
            Ok(session) => match session.viewer() {
                Some(me) => this.open(me, window, cx),
                None => {
                    this.screen = Screen::Waiting;
                    cx.notify();
                }
            },
            Err(error) if error.status() == Some(401) => this.sign_out(window, cx),
            Err(error) => {
                tracing::debug!(%error, "could not load the session");
                this.load((after * 2).clamp(Duration::from_secs(2), Duration::from_secs(30)), window, cx);
            }
        });
    }

    fn open(&mut self, me: User, window: &mut Window, cx: &mut Context<Self>) {
        let dm = Dm::new(self.api.clone(), self.store.clone());
        let prefs = self.prefs.clone();
        let chat = cx.new(|cx| Chat::new(dm, me, prefs, cx));
        chat.update(cx, |chat, cx| chat.set_focused(window.is_window_active(), cx));
        cx.subscribe_in(&chat, window, |this, chat, notice, window, cx| {
            if let Notice::SignedOut = notice {
                this.prefs = chat.read(cx).prefs.clone();
                this.sign_out(window, cx);
            }
        })
        .detach();
        body::install(&chat, cx);
        let shell = cx.new(|cx| Shell::new(chat, window, cx));
        cx.subscribe_in(&shell, window, |this, shell, _: &Leave, window, cx| {
            let chat = shell.read(cx).chat.clone();
            this.prefs = chat.read(cx).prefs.clone();
            chat.update(cx, |chat, cx| chat.stop(cx));
            let api = this.api.clone();
            // The token is needed for this, so it's only forgotten afterwards.
            go_in(window, cx, async move { auth::logout(&api).await }, |this, _, window, cx| this.sign_out(window, cx));
        })
        .detach();
        self.screen = Screen::Shell(shell);
        cx.notify();
    }

    fn sign_out(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if let Err(error) = self.store.set_token(None) {
            tracing::warn!(%error, "could not forget the sign-in");
        }
        self.api.set_token(None);
        window.close_all_dialogs(cx);
        self.login("", window, cx);
    }

    fn link(&mut self, link: &str, cx: &mut Context<Self>) {
        if let Screen::Login(login) = &self.screen {
            login.update(cx, |login, cx| login.finish(link, cx));
        }
    }

    fn notification(&mut self, tag: &str, window: &mut Window, cx: &mut Context<Self>) {
        let Screen::Shell(shell) = &self.screen else { return };
        shell.update(cx, |shell, cx| {
            let id = match tag.strip_prefix("message:") {
                Some(id) => Some(id.to_owned()),
                None => shell.chat.read(cx).incoming().map(|call| call.conversation.clone()),
            };
            if let Some(id) = id {
                shell.open(&id, window, cx);
            }
        });
    }

    fn waiting(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let site = self.api.base().to_owned();
        div()
            .size_full()
            .flex()
            .flex_col()
            .items_center()
            .justify_center()
            .gap(px(16.))
            .text_center()
            .child(round_icon("mail", cx))
            .child(
                div()
                    .max_w(px(384.))
                    .child(div().text_size(px(20.)).line_height(px(28.)).font_weight(FontWeight::SEMIBOLD).child("Messages"))
                    .child(
                        div()
                            .mt(px(4.))
                            .text_size(px(14.))
                            .line_height(px(20.))
                            .text_color(c.muted_foreground)
                            .child("Messages are available to approved accounts in good standing."),
                    ),
            )
            .child(
                div()
                    .flex()
                    .gap(px(8.))
                    .child(button("website", "Open the website", Look::Primary, Dim::Normal, cx).on_click(move |_, _, cx| cx.open_url(&site)))
                    .child(button("again", "Try again", Look::Outline, Dim::Normal, cx).on_click(cx.listener(|this, _, window, cx| {
                        this.load(Duration::ZERO, window, cx);
                    })))
                    .child(button("sign-out", "Sign out", Look::Ghost, Dim::Normal, cx).on_click(cx.listener(|this, _, window, cx| {
                        let api = this.api.clone();
                        go_in(window, cx, async move { auth::logout(&api).await }, |this, _, window, cx| this.sign_out(window, cx));
                    }))),
            )
    }
}

impl Render for Main {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let own_frame = matches!(window.window_decorations(), Decorations::Client { .. });
        let screen = match &self.screen {
            Screen::Loading { stuck } => div()
                .size_full()
                .flex()
                .flex_col()
                .items_center()
                .justify_center()
                .gap(px(16.))
                .text_color(c.muted_foreground)
                .text_size(px(14.))
                .child(img("logo.png").size(px(64.)))
                .when(*stuck, |this| this.child("Can’t reach ysocial. Trying again…"))
                .into_any_element(),
            Screen::Login(view) => view.clone().into_any_element(),
            Screen::Waiting => self.waiting(cx).into_any_element(),
            Screen::Shell(view) => view.clone().into_any_element(),
        };
        theme::color_emoji(div())
            .size_full()
            .flex()
            .flex_col()
            .bg(c.background)
            .text_color(c.foreground)
            .font_family(theme::SANS)
            .text_size(px(16.))
            .line_height(px(24.))
            .when(own_frame, |this| this.child(TitleBar::new()))
            .child(div().flex_1().min_h_0().child(screen))
            .child(self.overlay.clone())
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Page {
    Messages,
    Devices,
}

struct Leave;

pub struct Shell {
    pub chat: Entity<Chat>,
    sidebar: Entity<Sidebar>,
    list: Entity<ListView>,
    dock: Entity<Dock>,
    devices: Entity<DevicesView>,
    threads: Vec<(Id, Entity<Thread>)>,
    page: Page,
    banner: bool,
    enabling: bool,
    enable_error: SharedString,
}

impl EventEmitter<Leave> for Shell {}

impl Shell {
    fn new(chat: Entity<Chat>, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let sidebar = cx.new(|cx| Sidebar::new(chat.clone(), cx));
        cx.subscribe_in(&sidebar, window, |this, _, event, window, cx| match event {
            SidebarEvent::Messages => this.show(Page::Messages, cx),
            SidebarEvent::Settings => settings::open(&this.chat, window, cx),
            SidebarEvent::SignOut => cx.emit(Leave),
        })
        .detach();
        let list = cx.new(|cx| ListView::new(chat.clone(), cx));
        let dock = cx.new(|cx| Dock::new(chat.clone(), cx));
        list.update(cx, |list, _| list.dock = Some(dock.clone().into()));
        cx.subscribe_in(&list, window, |this, _, event, window, cx| match event {
            ListEvent::Open(id) => this.open(id, window, cx),
            ListEvent::Close(id) => this.ask_close(id, window, cx),
            ListEvent::New => compose::open(&this.chat, window, cx),
            ListEvent::Devices => this.show(Page::Devices, cx),
        })
        .detach();
        let devices = cx.new(|cx| DevicesView::new(chat.clone(), cx));
        cx.subscribe(&devices, |this, _, DevicesEvent::Back, cx| this.show(Page::Messages, cx)).detach();
        cx.subscribe_in(&chat, window, |this, _, notice, window, cx| {
            match notice {
                Notice::Open(id) => this.open(id, window, cx),
                Notice::Share => share::open(&this.chat, window, cx),
                _ => {}
            }
        })
        .detach();
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        cx.spawn(async move |this, cx| {
            cx.background_executor().timer(Duration::from_secs(4)).await;
            let _ = this.update(cx, |this, cx| {
                this.banner = !this.chat.read(cx).prefs.recovery_banner_dismissed;
                cx.notify();
            });
        })
        .detach();
        Self {
            chat,
            sidebar,
            list,
            dock,
            devices,
            threads: Vec::new(),
            page: Page::Messages,
            banner: false,
            enabling: false,
            enable_error: SharedString::default(),
        }
    }

    fn show(&mut self, page: Page, cx: &mut Context<Self>) {
        self.page = page;
        let open = match page {
            Page::Messages => self.threads.last().map(|(id, _)| id.clone()),
            Page::Devices => None,
        };
        self.chat.update(cx, |chat, _| chat.open = open);
        cx.notify();
    }

    /// Shows a conversation, keeping the ones before it as they were.
    pub fn open(&mut self, id: &str, window: &mut Window, cx: &mut Context<Self>) {
        self.page = Page::Messages;
        let known = self.threads.iter().position(|(open, _)| open == id);
        if (known.is_none() || known != Some(self.threads.len() - 1) || self.chat.read(cx).open.as_deref() != Some(id))
            && let Some((_, current)) = self.threads.last() {
                current.clone().update(cx, |thread, cx| thread.hide(cx));
            }
        let thread = match known {
            Some(index) => self.threads.remove(index).1,
            None => {
                let thread = cx.new(|cx| Thread::new(self.chat.clone(), id.to_owned(), window, cx));
                cx.subscribe_in(&thread, window, |this, _, event: &ThreadEvent, window, cx| match event {
                    ThreadEvent::Close(id) => this.ask_close(id, window, cx),
                    ThreadEvent::Closed(id) => this.forget(id, cx),
                })
                .detach();
                thread
            }
        };
        self.threads.push((id.to_owned(), thread.clone()));
        // Unsent messages must not disappear with the chat they were written in.
        while self.threads.len() > OPEN_CHATS {
            let Some(index) = self.threads[..self.threads.len() - 1].iter().position(|(_, thread)| thread.read(cx).disposable(cx)) else { break };
            self.threads.remove(index);
        }
        self.chat.update(cx, |chat, cx| {
            chat.open = Some(id.to_owned());
            cx.dismiss_system_notification(&format!("message:{id}")).detach();
            cx.notify();
        });
        thread.update(cx, |thread, cx| thread.show(window, cx));
        cx.notify();
    }

    fn forget(&mut self, id: &str, cx: &mut Context<Self>) {
        let was_open = self.chat.read(cx).open.as_deref() == Some(id);
        self.threads.retain(|(open, _)| open != id);
        self.chat.update(cx, |chat, cx| {
            if was_open {
                chat.open = None;
            }
            chat.conversations.iter_mut().for_each(|list| list.retain(|entry| entry.id != id));
            chat.refresh(cx);
            cx.notify();
        });
        cx.notify();
    }

    /// Groups can't be hidden; closing one means leaving it.
    fn ask_close(&mut self, id: &str, window: &mut Window, cx: &mut Context<Self>) {
        let chat = self.chat.read(cx);
        let Some(conversation) = chat.conversation(id) else { return };
        let (group, owner) = (conversation.kind == Kind::Group, conversation.role == crate::types::Role::Owner);
        let question = if group {
            Question {
                title: "Leave this group?".into(),
                description: if owner {
                    "You’ll stop getting its messages. If you’re the only owner, someone else in the group becomes the owner at random.".into()
                } else {
                    "You’ll stop getting its messages. Someone in the group can add you back.".into()
                },
                confirm: "Leave group".into(),
                destructive: true,
            }
        } else {
            Question {
                title: "Close this conversation?".into(),
                description: "This hides the conversation from your inbox. Your messages will still be there when you reopen it.".into(),
                confirm: "Close conversation".into(),
                destructive: false,
            }
        };
        let (view, id) = (cx.entity(), id.to_owned());
        confirm(question, window, cx, move |_, cx| {
            let chat = view.read(cx).chat.read(cx);
            let Some(device) = chat.device.clone().map(|device| (*device).clone()) else { return Task::ready(Ok(())) };
            let (dm, target) = (chat.dm.clone(), id.clone());
            let work = attempt(cx, async move { if group { dm.leave(&target, &device).await } else { dm.close(&target, &device).await } });
            let (view, id) = (view.clone(), id.clone());
            cx.spawn(async move |cx| {
                work.await?;
                view.update(cx, |shell, cx| shell.forget(&id, cx));
                Ok(())
            })
        });
    }

    fn needs_backup(&self, cx: &App) -> bool {
        self.banner
            && self.page != Page::Devices
            && matches!(&self.chat.read(cx).enrollment, Some(Enrollment::Ready { devices, .. }) if active_recovery(devices).is_none())
    }

    fn backup_banner(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        div()
            .relative()
            .flex_shrink_0()
            .flex()
            .items_center()
            .justify_center()
            .gap(px(4.))
            .border_b_1()
            .border_color(c.primary.opacity(0.2))
            .bg(c.primary.opacity(0.1))
            .px(px(40.))
            .py(px(8.))
            .text_size(px(14.))
            .line_height(px(20.))
            .child("Back up your chats with a recovery key.")
            .child(
                div()
                    .id("set-up")
                    .font_weight(FontWeight::MEDIUM)
                    .underline()
                    .cursor_pointer()
                    .hover(|this| this.text_color(c.primary))
                    .child("Set it up")
                    .on_click(cx.listener(|this, _, _, cx| {
                        this.banner = false;
                        this.show(Page::Devices, cx);
                    })),
            )
            .child(
                div()
                    .id("dismiss")
                    .absolute()
                    .right(px(8.))
                    .rounded(px(4.))
                    .p(px(4.))
                    .text_color(c.muted_foreground)
                    .cursor_pointer()
                    .hover(|this| this.bg(c.primary.opacity(0.1)).text_color(c.foreground))
                    .child(icon("x", 16.))
                    .on_click(cx.listener(|this, _, _, cx| {
                        this.banner = false;
                        this.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.recovery_banner_dismissed = true, cx));
                        cx.notify();
                    })),
            )
    }

    fn turned_off(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        div()
            .size_full()
            .flex()
            .flex_col()
            .items_center()
            .justify_center()
            .gap(px(16.))
            .px(px(24.))
            .text_center()
            .child(round_icon("message-square-off", cx))
            .child(
                div()
                    .max_w(px(384.))
                    .flex()
                    .flex_col()
                    .gap(px(4.))
                    .child(div().text_size(px(20.)).line_height(px(28.)).font_weight(FontWeight::SEMIBOLD).child("Messages are turned off"))
                    .child(div().text_size(px(14.)).line_height(px(20.)).text_color(c.muted_foreground).child(
                        "Nobody can message you and you can’t message anyone. Your conversations and devices are kept as they were.",
                    )),
            )
            .when(!self.enable_error.is_empty(), |this| {
                this.child(div().text_size(px(14.)).text_color(c.destructive).child(self.enable_error.clone()))
            })
            .child(
                div()
                    .flex()
                    .gap(px(8.))
                    .child(disabled(button("enable", "Turn Messages back on", Look::Primary, Dim::Normal, cx), self.enabling).on_click(cx.listener(
                        |this, _, _, cx| {
                            this.enabling = true;
                            this.enable_error = SharedString::default();
                            let change = this.chat.update(cx, |chat, cx| chat.set_messaging(true, cx));
                            cx.spawn(async move |this, cx| {
                                let result = change.await;
                                let _ = this.update(cx, |this, cx| {
                                    this.enabling = false;
                                    this.enable_error = result.err().unwrap_or_default().into();
                                    cx.notify();
                                });
                            })
                            .detach();
                            cx.notify();
                        },
                    )))
                    .child(button("devices", "Chat devices", Look::Ghost, Dim::Normal, cx).on_click(cx.listener(|this, _, _, cx| this.show(Page::Devices, cx)))),
            )
    }

    fn nothing_open(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        div()
            .size_full()
            .flex()
            .flex_col()
            .items_center()
            .justify_center()
            .gap(px(12.))
            .p(px(24.))
            .text_size(px(14.))
            .line_height(px(20.))
            .child(icon("message-square-plus", 32.).text_color(c.muted_foreground))
            .child(
                div()
                    .flex()
                    .flex_col()
                    .items_center()
                    .gap(px(4.))
                    .child(div().font_weight(FontWeight::MEDIUM).child("Your messages"))
                    .child(div().text_color(c.muted_foreground).child("Pick a conversation, or start a new one.")),
            )
            .child(
                button("compose", "New message", Look::Primary, Dim::Sm, cx)
                    .on_click(cx.listener(|this, _, window, cx| compose::open(&this.chat, window, cx))),
            )
    }

    fn aside(window: &Window, cx: &App) -> Div {
        let wide = window.viewport_size().width >= px(1280.);
        div().flex_shrink_0().h_full().w(px(if wide { 320. } else { 288. })).border_r_1().border_color(colors(cx).border)
    }

    /// Whether the chat list is on screen.
    fn listed(&self, cx: &App) -> bool {
        let chat = self.chat.read(cx);
        self.page == Page::Messages
            && matches!(chat.enrollment, Some(Enrollment::Ready { .. }))
            && chat.preferences.as_ref().is_none_or(|preferences| preferences.enabled)
    }

    fn content(&self, window: &Window, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        match &chat.enrollment {
            Some(Enrollment::Ready { .. }) => {}
            None if chat.enroll_error.is_empty() => {
                let header = div()
                    .flex()
                    .flex_col()
                    .gap(px(12.))
                    .border_b_1()
                    .border_color(c.border)
                    .px(px(16.))
                    .pt(px(16.))
                    .pb(px(12.))
                    .child(div().h(px(36.)).flex().items_center().font_weight(FontWeight::SEMIBOLD).child("Messages"))
                    .child(
                        div()
                            .flex()
                            .gap(px(6.))
                            .children([40., 76., 64.].map(|width| skeleton(cx).h(px(28.)).w(px(width)).rounded_full())),
                    );
                return Self::aside(window, cx).child(header).child(div().p(px(8.)).child(list_skeleton(cx))).into_any_element();
            }
            _ => return self.devices.clone().into_any_element(),
        }
        if self.page == Page::Devices {
            return self.devices.clone().into_any_element();
        }
        if chat.preferences.as_ref().is_some_and(|preferences| !preferences.enabled) {
            return self.turned_off(cx).into_any_element();
        }
        let open = chat.open.as_ref().and_then(|id| self.threads.iter().find(|(open, _)| open == id)).map(|(_, thread)| thread.clone());
        div()
            .size_full()
            .flex()
            .child(Self::aside(window, cx).child(self.list.clone()))
            .child(div().flex_1().min_w_0().h_full().child(match open {
                Some(thread) => thread.into_any_element(),
                None => self.nothing_open(cx).into_any_element(),
            }))
            .into_any_element()
    }
}

impl Render for Shell {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let wide = window.viewport_size().width >= px(1024.);
        let content = self.content(window, cx);
        // Without the chat list there is nothing to dock the call under.
        let floating = !self.listed(cx);
        self.dock.update(cx, |dock, _| dock.floating = floating);
        div()
            .relative()
            .size_full()
            .flex()
            .flex_col()
            .when(self.needs_backup(cx), |this| this.child(self.backup_banner(cx)))
            .child(
                div()
                    .flex_1()
                    .min_h_0()
                    .flex()
                    .child(
                        div()
                            .flex_shrink_0()
                            .h_full()
                            .w(px(if wide { 208. } else { 64. }))
                            .border_r_1()
                            .border_color(c.border)
                            .child(self.sidebar.clone()),
                    )
                    .child(div().flex_1().min_w_0().h_full().child(content)),
            )
            .when(floating, |this| {
                let side = if wide { 208. } else { 64. };
                this.child(div().absolute().left(px(side)).right_0().bottom(px(24.)).flex().justify_center().child(self.dock.clone()))
            })
    }
}
