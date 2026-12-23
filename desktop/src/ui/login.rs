//! Signing in: through the website in the browser, or as a persona on staging servers.

use gpui_kit::component::input::{InputEvent, InputState};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::go;
use super::kit::{Dim, Look, button, disabled, icon, spinner, text_input, tip};
use super::theme::{HEADING, colors};
use crate::api::{Api, Error};
use crate::auth::{self, Login, Persona};

pub struct SignedIn(pub String);

pub struct LoginView {
    api: Api,
    personas: Option<Vec<Persona>>,
    persona: usize,
    password: Entity<InputState>,
    pending: Option<Login>,
    error: SharedString,
    busy: bool,
    used_before: bool,
}

impl EventEmitter<SignedIn> for LoginView {}

const PROVIDERS: [(&str, &str, bool); 4] =
    [("google", "Google", false), ("discord", "Discord", false), ("cns", "CNS", true), ("github", "GitHub", false)];

impl LoginView {
    pub fn new(api: Api, error: impl Into<SharedString>, used_before: bool, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let password = cx.new(|cx| InputState::new(window, cx).masked(true));
        cx.subscribe_in(&password, window, |this, _, event, _, cx| match event {
            InputEvent::PressEnter { .. } => this.sign_in_as_persona(cx),
            InputEvent::Change => cx.notify(),
            _ => {}
        })
        .detach();
        let source = api.clone();
        go(cx, async move { auth::personas(&source).await }, |this: &mut Self, personas, cx| {
            this.personas = personas.filter(|list| !list.is_empty());
            cx.notify();
        });
        Self { api, personas: None, persona: 0, password, pending: None, error: error.into(), busy: false, used_before }
    }

    fn open_browser(&mut self, cx: &mut Context<Self>) {
        let login = auth::start(self.api.base());
        cx.open_url(&login.url);
        self.pending = Some(login);
        self.error = SharedString::default();
        cx.notify();
    }

    /// Finishes the sign-in the browser sent back. Links nobody asked for are ignored.
    pub fn finish(&mut self, link: &str, cx: &mut Context<Self>) {
        let Some(redirect) = auth::parse_redirect(link) else { return };
        let Some(login) = self.pending.take() else { return };
        cx.notify();
        match redirect {
            Ok(code) => {
                self.busy = true;
                let api = self.api.clone();
                go(cx, async move { auth::exchange(&api, &code, &login.verifier).await }, Self::signed_in);
            }
            Err(code) => self.error = auth::login_error(&code).into(),
        }
    }

    fn sign_in_as_persona(&mut self, cx: &mut Context<Self>) {
        let password = self.password.read(cx).value().to_string();
        let Some(persona) = self.personas.as_ref().and_then(|list| list.get(self.persona)) else { return };
        if self.busy || password.is_empty() {
            return;
        }
        self.busy = true;
        self.error = SharedString::default();
        cx.notify();
        let (api, name) = (self.api.clone(), persona.name.clone());
        go(cx, async move { auth::persona_login(&api, &name, &password).await }, Self::signed_in);
    }

    fn signed_in(&mut self, result: Result<String, Error>, cx: &mut Context<Self>) {
        self.busy = false;
        match result {
            Ok(token) => cx.emit(SignedIn(token)),
            Err(Error::Plain(message)) => self.error = message.into(),
            Err(_) => self.error = auth::login_error("").into(),
        }
        cx.notify();
    }

    fn row(&self, id: impl Into<ElementId>, cx: &App) -> Stateful<Div> {
        let c = colors(cx);
        div()
            .id(id)
            .relative()
            .flex()
            .flex_shrink_0()
            .items_center()
            .gap(px(13.6))
            .w_full()
            .h(px(54.4))
            .px(px(17.6))
            .rounded(px(17.6))
            .bg(c.foreground.opacity(if c.dark { 0.07 } else { 0.05 }))
            .font_family(HEADING)
            .font_weight(FontWeight::BOLD)
            .text_size(px(16.8))
    }

    fn providers(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let rows = PROVIDERS.map(|(id, name, ready)| {
            let logo = |dim: f32| {
                svg().path(format!("providers/{id}.svg")).w(px(28.)).h(px(20.8)).flex_shrink_0().text_color(if ready { c.foreground } else { c.muted_foreground.opacity(dim) })
            };
            let row = self.row(id, cx).child(logo(0.6)).child(format!("Continue with {name}"));
            if ready {
                row.cursor_pointer()
                    .hover(|this| this.bg(c.foreground.opacity(0.1)))
                    .on_click(cx.listener(|this, _, _, cx| this.open_browser(cx)))
                    .when(self.used_before, |this| {
                        this.child(img("login/last-used.svg").absolute().top(px(-27.)).right(px(-25.)).w(px(110.)).h(px(58.)))
                    })
            } else {
                row.text_color(c.muted_foreground)
                    .cursor_not_allowed()
                    .child(div().ml_auto().text_size(px(12.8)).font_weight(FontWeight::SEMIBOLD).font_family(super::theme::SANS).child("Soon"))
                    .tooltip(tip("Coming soon"))
            }
        });
        div().mt(px(25.6)).flex().flex_col().gap(px(8.8)).children(rows)
    }

    fn waiting(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        div()
            .mt(px(25.6))
            .flex()
            .flex_col()
            .gap(px(20.))
            .child(
                div()
                    .flex()
                    .items_center()
                    .gap(px(12.))
                    .text_color(c.muted_foreground)
                    .child(spinner(18.))
                    .child(if self.busy { "Signing you in…" } else { "Finish signing in in your browser, then come back here." }),
            )
            .when(!self.busy, |this| {
                this.child(
                    div()
                        .flex()
                        .gap(px(8.))
                        .child(button("again", "Open it again", Look::Primary, Dim::Normal, cx).on_click(cx.listener(|this, _, _, cx| this.open_browser(cx))))
                        .child(button("cancel", "Cancel", Look::Ghost, Dim::Normal, cx).on_click(cx.listener(|this, _, _, cx| {
                            this.pending = None;
                            cx.notify();
                        }))),
                )
            })
    }

    fn persona_form(&self, personas: &[Persona], cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let chosen = personas.get(self.persona).map(|persona| persona.name.clone()).unwrap_or_default();
        let empty = self.password.read(cx).value().is_empty();
        let label = if self.busy { "Signing in...".into() } else { format!("Continue as @{chosen}") };
        div()
            .flex()
            .flex_col()
            .gap(px(8.))
            .child(div().mt(px(25.6)).flex().flex_col().gap(px(8.8)).children(personas.iter().enumerate().map(|(index, persona)| {
                self.row(SharedString::from(persona.name.clone()), cx)
                    .cursor_pointer()
                    .when(index == self.persona, |this| this.border_2().border_color(c.foreground))
                    .on_click(cx.listener(move |this, _, _, cx| {
                        this.persona = index;
                        cx.notify();
                    }))
                    .child(
                        div()
                            .size(px(48.))
                            .flex_shrink_0()
                            .rounded_full()
                            .border_3()
                            .border_color(white())
                            .bg(c.muted)
                            .flex()
                            .items_center()
                            .justify_center()
                            .child(persona.name.chars().take(1).collect::<String>().to_uppercase()),
                    )
                    .child(format!("@{}", persona.name))
                    .child(div().text_size(px(12.8)).font_weight(FontWeight::SEMIBOLD).font_family(super::theme::SANS).text_color(c.muted_foreground).child(persona.description.clone()))
            })))
            .child(div().mt(px(4.8)).text_color(c.muted_foreground).child("Persona password"))
            .child(text_input(&self.password, cx))
            .child(
                disabled(button("continue", label, Look::Primary, Dim::Normal, cx), self.busy || empty)
                    .mt(px(12.))
                    .w_full()
                    .on_click(cx.listener(|this, _, _, cx| this.sign_in_as_persona(cx))),
            )
    }
}

impl Render for LoginView {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let staging = self.personas.is_some();
        let base = self.api.base().to_owned();
        let view = window.viewport_size();
        let deck = c.background.blend(c.foreground.opacity(if c.dark { 0.025 } else { 0. }));
        let card = div()
            .flex()
            .flex_col()
            .justify_center()
            .w_full()
            .min_h(px(580.))
            .border(px(6.))
            .border_color(white())
            .rounded(px(32.))
            .bg(deck)
            .pt(px(38.4))
            .px(px(33.6))
            .pb(px(30.4))
            .shadow(vec![BoxShadow { color: black().opacity(0.45), offset: point(px(0.), px(32.)), blur_radius: px(64.), spread_radius: px(-19.), inset: false }])
            .child(
                div()
                    .mt(px(4.8))
                    .font_family(HEADING)
                    .font_weight(FontWeight::BLACK)
                    .text_size(px(43.2))
                    .line_height(relative(0.95))
                    .child(if staging { "Pick a test persona" } else { "Log in or register" }),
            )
            .when(!self.error.is_empty(), |this| this.child(div().mt(px(16.)).text_size(px(14.4)).text_color(c.destructive).child(self.error.clone())))
            .map(|this| match &self.personas {
                Some(personas) => this.child(self.persona_form(&personas.clone(), cx)),
                None if self.pending.is_some() || self.busy => this.child(self.waiting(cx)),
                None => this.child(self.providers(cx)),
            });
        // Borders are drawn over children, so the stickers sit beside the card to end up on top of it.
        let card = div()
            .relative()
            .w(px(576.))
            .max_w_full()
            .child(card)
            .child(img("login/hat.svg").absolute().top(px(-74.)).left(px(-56.)).w(px(152.)).h(px(118.)))
            .child(
                img(if staging { "login/staging.svg" } else { "login/say-why.svg" })
                    .absolute()
                    .top(px(-35.))
                    .right(px(-37.))
                    .w(px(if staging { 112. } else { 111. }))
                    .h(px(67.)),
            );
        let footer = [("Privacy", "/legal/privacy?lang=en"), ("Terms", "/legal/terms?lang=en"), ("Imprint", "/legal/imprint?lang=en"), ("Source code", "https://github.com/ysocialoss")];
        let site = base.clone();
        div()
            .relative()
            .size_full()
            .overflow_hidden()
            .bg(c.background)
            .child(
                svg()
                    .path("login/echo.svg")
                    .absolute()
                    .w(px(2560.))
                    .h(px(1600.))
                    .left(view.width / 2. - px(1280.))
                    .top(view.height / 2. - px(800.))
                    .text_color(c.background.blend(c.foreground.opacity(0.04))),
            )
            .child(
                div()
                    .size_full()
                    .flex()
                    .flex_col()
                    .child(
                        div()
                            .flex()
                            .flex_shrink_0()
                            .items_center()
                            .justify_between()
                            .px(px(24.))
                            .py(px(17.6))
                            .child(svg().path("wordmark.svg").w(px(89.6)).h(px(33.8)).text_color(c.foreground))
                            .child(
                                div()
                                    .id("website")
                                    .flex()
                                    .items_center()
                                    .gap(px(6.4))
                                    .px(px(14.4))
                                    .py(px(8.))
                                    .rounded_full()
                                    .text_size(px(14.4))
                                    .font_weight(FontWeight::SEMIBOLD)
                                    .text_color(c.muted_foreground)
                                    .cursor_pointer()
                                    .hover(|this| this.text_color(c.foreground).bg(c.foreground.opacity(0.07)))
                                    .child("Open the website")
                                    .child(icon("arrow-up-right", 14.))
                                    .on_click(move |_, _, cx| cx.open_url(&site)),
                            ),
                    )
                    .child(
                        div().flex_1().min_h_0().overflow_y_scrollbar().child(
                            div().w_full().min_h(view.height - px(150.)).flex().items_center().justify_center().pt(px(90.)).pb(px(32.)).px(px(64.)).child(card),
                        ),
                    )
                    .child(
                        div()
                            .flex()
                            .flex_shrink_0()
                            .justify_center()
                            .gap(px(19.2))
                            .pt(px(16.))
                            .pb(px(24.))
                            .text_size(px(12.8))
                            .text_color(c.muted_foreground)
                            .children(footer.map(|(label, path)| {
                                let url = if path.starts_with('/') { format!("{base}{path}") } else { path.into() };
                                div().id(label).cursor_pointer().hover(|this| this.text_color(c.foreground)).child(label).on_click(move |_, _, cx| cx.open_url(&url))
                            })),
                    ),
            )
    }
}
