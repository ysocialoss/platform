//! Pieces every view of a call shares: avatars that light up, the control buttons and their menus.

use std::time::{Duration, Instant};

use gpui_kit::component::button::Button;
use gpui_kit::component::checkbox::Checkbox;
use gpui_kit::component::popover::Popover;
use gpui_kit::component::slider::{Slider, SliderEvent, SliderState};
use gpui_kit::component::switch::Switch;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::RUNTIME;
use super::body::open_profile;
use super::chat::Chat;
use super::kit::*;
use super::theme::{GREEN_500, GREEN_600, colors};
use crate::audio::{self, Device, Microphone, NoiseFilter};
use crate::call::{MAX_PERSON_VOLUME, Person, Status};
use crate::store::{Prefs, Volume};
use crate::types::{Id, User};

/// How far the microphone can be turned up.
pub const MAX_INPUT_GAIN: f32 = 2.;

pub fn as_user(person: &Person) -> User {
    User { id: person.id.clone(), handle: person.handle.clone(), display_name: person.name.clone(), avatar_url: person.avatar_url.clone(), ..Default::default() }
}

pub fn own_name(person: &Person) -> String {
    if person.local { format!("{} (you)", person.name) } else { person.name.clone() }
}

pub fn muted_for_me(prefs: &Prefs, id: &str) -> bool {
    prefs.muted_people.iter().any(|muted| muted == id)
}

pub fn volume_of(prefs: &Prefs, id: &str) -> f32 {
    prefs.people.get(id).copied().unwrap_or(1.)
}

/// Someone in the call. A green ring shows who is talking right now.
pub fn speaker(person: &Person, size: f32, text: f32, behind: Hsla, prefs: &Prefs) -> Div {
    let talking = person.speaking && !person.muted && !muted_for_me(prefs, &person.id);
    div()
        .relative()
        .flex_shrink_0()
        .size(px(size))
        .when(person.deafened, |this| this.opacity(0.6))
        .when(talking, |this| this.child(ring(size, 4., 0., rgb(GREEN_500).into())))
        .child(avatar(&as_user(person), size).text(text).ring(2., behind))
}

/// A filled shape `out` pixels larger than an avatar, or only its edge.
fn ring(size: f32, out: f32, edge: f32, color: Hsla) -> Div {
    let shape = div().absolute().inset(px(-out)).rounded(px((size + out * 2.) * CORNER));
    if edge > 0. { shape.border(px(edge)).border_color(color) } else { shape.bg(color) }
}

fn ripple(size: f32, t: f32, strength: f32, color: Hsla) -> Div {
    ring(size, size * 0.35 * t, 2., color.opacity(strength * (1. - t)))
}

fn ease_out(t: f32) -> f32 {
    1. - (1. - t.clamp(0., 1.)).powf(1.9)
}

/// Someone who hasn't picked up yet.
pub fn ringing(id: &str, user: &User, size: f32, text: f32, behind: Hsla, cx: &App) -> impl IntoElement + use<> {
    let color = colors(cx).muted_foreground;
    let id = SharedString::from(id.to_owned());
    let face = avatar(user, size).absent().text(text).ring(2., behind);
    let clock = Animation::new(Duration::from_millis(1800)).repeat_synced();
    div()
        .relative()
        .flex_shrink_0()
        .size(px(size))
        .child(div().absolute().inset_0().with_animation(id, clock, move |this, t| {
            this.child(ripple(size, ease_out(t), 0.42, color)).child(ripple(size, ease_out((t + 0.5).fract()), 0.42, color))
        }))
        .child(ring(size, 4., 0., color.opacity(0.4)))
        .child(face)
}

/// The website's ring pulse: twice per ringtone, right on its beats.
fn pulse(t: f32) -> Option<f32> {
    match t.rem_euclid(1.) {
        t if t < 0.25 => Some(ease_out(t / 0.25)),
        t if (0.35..0.6).contains(&t) => Some(ease_out((t - 0.35) / 0.25)),
        _ => None,
    }
}

/// Someone calling us, pulsing with the ringtone.
pub fn caller(id: &str, user: &User, size: f32, text: f32, behind: Hsla, since: Instant) -> impl IntoElement + use<> {
    let green: Hsla = rgb(GREEN_500).into();
    let id = SharedString::from(id.to_owned());
    let face = avatar(user, size).text(text).ring(2., behind);
    div()
        .relative()
        .flex_shrink_0()
        .size(px(size))
        .child(div().absolute().inset_0().with_animation(id, Animation::new(Duration::from_secs(4)).repeat(), move |this, _| {
            let at = since.elapsed().as_secs_f32() / 4.;
            this.children([(at, 0.8), (at + 0.0625, 0.56)].into_iter().filter_map(|(at, strength)| Some(ripple(size, pulse(at)?, strength, green))))
        }))
        .child(ring(size, 4., 0., green.opacity(0.6)))
        .child(face)
}

pub fn flagged(person: &Person, prefs: &Prefs) -> bool {
    person.muted || person.deafened || muted_for_me(prefs, &person.id)
}

/// Small state icons next to a person: muted for me, deafened, muted.
pub fn badges(person: &Person, size: f32, prefs: &Prefs) -> Div {
    div()
        .flex()
        .flex_shrink_0()
        .items_center()
        .gap(px(4.))
        .when(muted_for_me(prefs, &person.id), |this| this.child(icon("volume-x", size)))
        .when(person.deafened, |this| this.child(icon("headphone-off", size)))
        .when(person.muted, |this| this.child(icon("mic-off", size)))
}

/// The bordered box around related controls.
pub fn control_group(cx: &App) -> Div {
    let c = colors(cx);
    div().flex().flex_shrink_0().items_center().gap(px(4.)).rounded(px(10.)).border_1().border_color(c.border).bg(c.card).p(px(4.))
}

pub fn leave_control(chat: &Entity<Chat>, label: &'static str, compact: bool, cx: &App) -> Div {
    let c = colors(cx);
    let (width, height) = if compact { (40., 32.) } else { (56., 40.) };
    let chat = chat.clone();
    control_group(cx).border_color(c.destructive).bg(c.destructive).child(
        tinted("leave", label, transparent_black(), white().opacity(0.15), white(), cx)
            .w(px(width))
            .h(px(height))
            .child(icon("phone-off", 16.))
            .on_click(move |_, _, cx| chat.update(cx, |chat, cx| chat.leave_call(cx))),
    )
}

/// A round of colours for controls that are on or off.
fn switched(id: &'static str, label: &'static str, name: &str, on: Option<Hsla>, compact: bool, cx: &App) -> Button {
    let c = colors(cx);
    let quiet = if c.dark { c.muted.opacity(0.5) } else { c.muted };
    let (rest, hover, ink) = match on {
        Some(color) => (color.opacity(0.15), color.opacity(0.25), color),
        None => (transparent_black(), quiet, c.foreground),
    };
    tinted(id, label, rest, hover, ink, cx).size(px(if compact { 32. } else { 40. })).child(icon(name, 16.))
}

/// A mute button, with its device menu next to it where there is room.
fn split(chat: &Entity<Chat>, input: bool, compact: bool, cx: &App) -> Div {
    let c = colors(cx);
    let state = &chat.read(cx).call_state;
    let live = state.status == Status::Live;
    let on = if input { state.muted } else { state.deafened };
    let (id, label, name, menu) = match (input, on) {
        (true, false) => ("mute", "Mute", "mic", "Input settings"),
        (true, true) => ("mute", "Unmute", "mic-off", "Input settings"),
        (false, false) => ("deafen", "Deafen", "headphones", "Output settings"),
        (false, true) => ("deafen", "Undeafen", "headphone-off", "Output settings"),
    };
    let toggle = chat.clone();
    let button = disabled(switched(id, label, name, on.then_some(c.destructive), compact, cx), !live).on_click(move |_, _, cx| {
        if let Some(call) = &toggle.read(cx).call {
            if input { call.toggle_mute() } else { call.toggle_deafen() }
        }
    });
    let quiet = if c.dark { c.muted.opacity(0.5) } else { c.muted };
    let chat = chat.clone();
    div().flex().items_center().child(button).when(!compact, |this| {
        let trigger = tinted("settings", menu, transparent_black(), quiet, c.muted_foreground, cx).w(px(24.)).h(px(40.)).child(icon("chevron-up", 14.));
        this.child(
            Popover::new(menu)
                .anchor(Anchor::BottomCenter)
                .offset(px(12.))
                .trigger(trigger)
                .w(px(288.))
                .p(px(8.))
                .rounded(px(10.))
                .content(move |_, window, cx| window.use_keyed_state(menu, cx, |_, cx| AudioMenu::new(chat.clone(), input, cx))),
        )
    })
}

pub fn mic_control(chat: &Entity<Chat>, compact: bool, cx: &App) -> Div {
    split(chat, true, compact, cx)
}

pub fn deafen_control(chat: &Entity<Chat>, compact: bool, cx: &App) -> Div {
    split(chat, false, compact, cx)
}

pub fn share_control(chat: &Entity<Chat>, compact: bool, cx: &App) -> Button {
    let state = &chat.read(cx).call_state;
    let sharing = state.sharing;
    let green = rgb(if colors(cx).dark { GREEN_500 } else { GREEN_600 }).into();
    let (label, name) = if sharing { ("Stop streaming", "screen-share-off") } else { ("Share your screen", "screen-share") };
    let live = state.status == Status::Live;
    let chat = chat.clone();
    disabled(switched("share", label, name, sharing.then_some(green), compact, cx), !live).on_click(move |_, _, cx| {
        chat.update(cx, |chat, cx| if sharing { chat.stop_sharing(cx) } else { chat.request_share(cx) });
    })
}

/// Moves a slider that something else changed.
fn follow(slider: &Entity<SliderState>, shown: f32, window: &mut Window, cx: &mut App) {
    if (slider.read(cx).value().end() - shown).abs() > 0.5 {
        slider.update(cx, |slider, cx| slider.set_value(shown, window, cx));
    }
}

fn slider<T: 'static>(max: f32, step: f32, shown: f32, cx: &mut Context<T>, moved: impl Fn(&mut T, f32, &mut Context<T>) + 'static) -> Entity<SliderState> {
    let slider = cx.new(|_| SliderState::new().min(0.).max(max).step(step).default_value(shown));
    cx.subscribe(&slider, move |this, _, event: &SliderEvent, cx| {
        let (SliderEvent::Change(value) | SliderEvent::Release(value)) = event;
        moved(this, value.end(), cx);
    })
    .detach();
    slider
}

fn menu_line(id: impl Into<ElementId>, cx: &App) -> Stateful<Div> {
    let c = colors(cx);
    div()
        .id(id)
        .w_full()
        .flex()
        .items_center()
        .justify_between()
        .gap(px(12.))
        .rounded(px(8.))
        .px(px(8.))
        .py(px(6.))
        .text_size(px(14.))
        .line_height(px(20.))
        .cursor_pointer()
        .hover(|this| this.bg(c.muted))
}

/// Which microphone or speaker to use, and how loud.
pub struct AudioMenu {
    chat: Entity<Chat>,
    input: bool,
    picking: bool,
    devices: Vec<Device>,
    default_name: String,
    slider: Entity<SliderState>,
    level: f32,
    /// Ours while no call has one open.
    microphone: Option<(String, Option<Microphone>)>,
    heard: std::sync::Arc<std::sync::atomic::AtomicU32>,
}

impl AudioMenu {
    pub fn new(chat: Entity<Chat>, input: bool, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        let prefs = &chat.read(cx).prefs;
        let (max, shown) = if input { (MAX_INPUT_GAIN * 100., prefs.input_gain * 100.) } else { (100., prefs.call_volume.gain() * 100.) };
        let slider = slider(max, 1., shown, cx, move |this: &mut Self, value, cx| {
            let level = value / 100.;
            this.chat.update(cx, |chat, cx| {
                chat.save(|prefs| if input { prefs.input_gain = level } else { prefs.call_volume = Volume { level, muted: false } }, cx);
            });
        });
        let find = RUNTIME.spawn_blocking(move || {
            let (microphone, speaker) = audio::default_names();
            if input { (audio::microphones(), microphone) } else { (audio::speakers(), speaker) }
        });
        cx.spawn(async move |this, cx| {
            if let Ok((devices, default_name)) = find.await {
                let _ = this.update(cx, |this, cx| {
                    (this.devices, this.default_name) = (devices, default_name);
                    cx.notify();
                });
            }
        })
        .detach();
        if input {
            cx.spawn(async move |this, cx| {
                loop {
                    cx.background_executor().timer(Duration::from_millis(40)).await;
                    if this.update(cx, |this, cx| this.listen(cx)).is_err() {
                        return;
                    }
                }
            })
            .detach();
        }
        Self { chat, input, picking: false, devices: Vec::new(), default_name: String::new(), slider, level: 0., microphone: None, heard: Default::default() }
    }

    /// Follows how loud the microphone is.
    fn listen(&mut self, cx: &mut Context<Self>) {
        let chat = self.chat.read(cx);
        let level = match chat.call.as_ref().filter(|_| chat.call_state.status.active()) {
            Some(call) => {
                self.microphone = None;
                call.level()
            }
            None => {
                let (wanted, gain, filter) = (chat.prefs.input_device.clone(), chat.prefs.input_gain, chat.prefs.filter());
                match &self.microphone {
                    Some((open, microphone)) if *open == wanted => {
                        if let Some(microphone) = microphone {
                            microphone.set_gain(gain);
                            microphone.set_filter(filter);
                        }
                    }
                    _ => {
                        self.microphone = None;
                        let heard = self.heard.clone();
                        let sink = move |frame: &[i16]| heard.store(audio::loudness(frame).to_bits(), std::sync::atomic::Ordering::Relaxed);
                        let device = Some(wanted.clone()).filter(|id| !id.is_empty());
                        self.microphone = Some((wanted, Microphone::open(device, gain, filter, sink).ok()));
                    }
                }
                f32::from_bits(self.heard.load(std::sync::atomic::Ordering::Relaxed))
            }
        };
        if (level - self.level).abs() > 0.001 {
            self.level = level;
            cx.notify();
        }
    }

    fn system_default(&self) -> String {
        if self.default_name.is_empty() { "System default".into() } else { format!("System default ({})", self.default_name) }
    }

    fn chosen<'a>(&self, prefs: &'a Prefs) -> &'a str {
        if self.input { &prefs.input_device } else { &prefs.output_device }
    }

    fn choose(&mut self, id: String, cx: &mut Context<Self>) {
        let input = self.input;
        self.chat.update(cx, |chat, cx| chat.save(|prefs| if input { prefs.input_device = id } else { prefs.output_device = id }, cx));
        self.picking = false;
        cx.notify();
    }

    fn picker(&self, title: &'static str, cx: &mut Context<Self>) -> Div {
        let chosen = self.chosen(&self.chat.read(cx).prefs).to_owned();
        let default = Device { id: String::new(), name: self.system_default() };
        let rows = std::iter::once(&default).chain(&self.devices).enumerate().map(|(index, device)| {
            let id = device.id.clone();
            menu_line(("device", index), cx)
                .child(div().min_w_0().truncate().child(device.name.clone()))
                .when(chosen == device.id, |this| this.child(icon("check", 16.)))
                .on_click(cx.listener(move |this, _, _, cx| this.choose(id.clone(), cx)))
        });
        let rows: Vec<_> = rows.collect();
        div()
            .flex()
            .flex_col()
            .gap(px(4.))
            .child(menu_line("back", cx).justify_start().font_weight(FontWeight::MEDIUM).child(icon("chevron-left", 16.)).child(title).on_click(cx.listener(
                |this, _, _, cx| {
                    this.picking = false;
                    cx.notify();
                },
            )))
            .child(super::scroll::SmoothArea::new("call-devices", div().id("devices").flex().flex_col().max_h(px(240.)).children(rows)))
    }

    fn denoise(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let prefs = &self.chat.read(cx).prefs;
        let (on, current) = (prefs.denoise, prefs.noise_filter);
        let filters = [
            (NoiseFilter::Performance, "Performance", "Light on the processor, for fans and hum"),
            (NoiseFilter::Quality, "Quality", "Removes the most, typing and clicks too"),
        ]
        .map(|(filter, name, hint)| {
            div()
                .id(name)
                .flex_1()
                .h(px(32.))
                .flex()
                .items_center()
                .justify_center()
                .rounded(px(8.))
                .border_1()
                .border_color(c.input)
                .text_size(px(12.8))
                .font_weight(FontWeight::MEDIUM)
                .cursor_pointer()
                .when(filter == current, |this| this.bg(c.muted))
                .hover(|this| this.bg(c.muted))
                .tooltip(tip(hint))
                .child(name)
                .on_click(cx.listener(move |this, _, _, cx| this.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.noise_filter = filter, cx))))
        });
        div()
            .flex()
            .flex_col()
            .gap(px(8.))
            .px(px(8.))
            .py(px(6.))
            .child(
                div()
                    .flex()
                    .items_center()
                    .justify_between()
                    .gap(px(12.))
                    .child(div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child("Noise suppression"))
                    .child(Switch::new("denoise").checked(on).accessibility_label("Noise suppression").on_change(cx.listener(|this, on: &bool, _, cx| {
                        let on = *on;
                        this.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.denoise = on, cx));
                    }))),
            )
            .when(on, |this| this.child(div().flex().gap(px(4.)).children(filters)))
    }

    fn meter(&self, cx: &App) -> Div {
        const CELLS: usize = 28;
        let c = colors(cx);
        let lit = ((self.level * 5.).min(1.) * CELLS as f32).round() as usize;
        div()
            .flex()
            .flex_col()
            .gap(px(8.))
            .px(px(8.))
            .py(px(6.))
            .child(div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child("Input level"))
            .child(div().flex().h(px(20.)).gap(px(2.)).children((0..CELLS).map(|cell| {
                div().flex_1().rounded(px(2.)).bg(if cell < lit { rgb(GREEN_500).into() } else { c.foreground.opacity(0.15) })
            })))
    }
}

impl Render for AudioMenu {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let (device_title, volume_title) = if self.input { ("Input device", "Input volume") } else { ("Output device", "Output volume") };
        if self.picking {
            return self.picker(device_title, cx);
        }
        let prefs = &self.chat.read(cx).prefs;
        let shown = (if self.input { prefs.input_gain } else { prefs.call_volume.gain() } * 100.).round();
        let chosen = self.chosen(prefs);
        let name = self.devices.iter().find(|device| device.id == chosen).map_or_else(|| self.system_default(), |device| device.name.clone());
        follow(&self.slider, shown, window, cx);
        div()
            .flex()
            .flex_col()
            .gap(px(4.))
            .child(
                menu_line("device", cx)
                    .child(
                        div()
                            .min_w_0()
                            .child(div().font_weight(FontWeight::MEDIUM).child(device_title))
                            .child(div().truncate().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(name)),
                    )
                    .child(icon("chevron-right", 16.).text_color(c.muted_foreground))
                    .on_click(cx.listener(|this, _, _, cx| {
                        this.picking = true;
                        cx.notify();
                    })),
            )
            .child(
                div()
                    .flex()
                    .flex_col()
                    .gap(px(8.))
                    .px(px(8.))
                    .py(px(6.))
                    .child(
                        div()
                            .flex()
                            .items_center()
                            .justify_between()
                            .text_size(px(14.))
                            .line_height(px(20.))
                            .child(div().font_weight(FontWeight::MEDIUM).child(volume_title))
                            .child(div().text_size(px(12.)).text_color(c.muted_foreground).child(format!("{shown}%"))),
                    )
                    .child(div().h(px(12.)).flex().items_center().child(Slider::new(&self.slider).accessibility_label(volume_title))),
            )
            .when(self.input, |this| this.child(self.denoise(cx)).child(self.meter(cx)))
    }
}

/// A number next to a slider, always as wide.
fn reading(text: String, width: f32, cx: &App) -> Div {
    div().w(px(width)).flex_shrink_0().text_right().whitespace_nowrap().text_size(px(12.)).line_height(px(16.)).text_color(colors(cx).muted_foreground).child(text)
}

/// Everything you can do about one person in the call.
pub struct PersonPanel {
    chat: Entity<Chat>,
    id: Id,
    slider: Entity<SliderState>,
}

impl PersonPanel {
    pub fn new(chat: Entity<Chat>, id: Id, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        let prefs = &chat.read(cx).prefs;
        let shown = if muted_for_me(prefs, &id) { 0. } else { volume_of(prefs, &id) * 100. };
        let slider = slider(MAX_PERSON_VOLUME * 100., 5., shown, cx, |this: &mut Self, value, cx| {
            let id = this.id.clone();
            this.chat.update(cx, |chat, cx| {
                chat.save(
                    |prefs| {
                        if value > 0. {
                            prefs.muted_people.retain(|muted| *muted != id);
                        }
                        prefs.people.insert(id, value / 100.);
                    },
                    cx,
                );
            });
        });
        Self { chat, id, slider }
    }

    fn action(&self, id: &'static str, name: &str, label: &'static str, hint: Option<&'static str>, on: bool, cx: &App) -> Stateful<Div> {
        let c = colors(cx);
        div()
            .id(id)
            .w_full()
            .flex()
            .items_center()
            .gap(px(12.))
            .rounded(px(10.))
            .p(px(8.))
            .text_size(px(14.))
            .line_height(px(20.))
            .cursor_pointer()
            .when(on, |this| this.bg(c.muted))
            .hover(|this| this.bg(c.muted))
            .child(icon(name, 16.))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(div().font_weight(FontWeight::MEDIUM).child(label))
                    .children(hint.map(|hint| div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child(hint))),
            )
    }
}

impl Render for PersonPanel {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let state = &chat.call_state;
        let Some(person) = state.people.iter().find(|person| person.id == self.id).cloned() else {
            return div().text_size(px(14.)).text_color(c.muted_foreground).child("They left the call.");
        };
        let (muted, deafened) = (state.muted, state.deafened);
        let silent = muted_for_me(&chat.prefs, &self.id);
        let percent = (volume_of(&chat.prefs, &self.id) * 100.).round();
        let handle = person.handle.clone();
        let header = div()
            .flex()
            .items_center()
            .gap(px(12.))
            .child(speaker(&person, 40., 14., c.card, &chat.prefs))
            .child(
                div()
                    .flex_1()
                    .min_w_0()
                    .child(div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(own_name(&person)))
                    .when(!handle.is_empty(), |this| {
                        let link = handle.clone();
                        this.child(
                            div()
                                .id("profile")
                                .truncate()
                                .text_size(px(12.))
                                .line_height(px(16.))
                                .text_color(c.muted_foreground)
                                .cursor_pointer()
                                .hover(|this| this.underline())
                                .child(format!("@{handle}"))
                                .on_click(move |_, _, cx| open_profile(&link, cx)),
                        )
                    }),
            )
            .child(badges(&person, 16., &chat.prefs).text_color(c.muted_foreground));
        follow(&self.slider, if silent { 0. } else { percent }, window, cx);
        let body = if person.local {
            let (mute, mute_icon) = if muted { ("Unmute", "mic-off") } else { ("Mute", "mic") };
            let (deafen, deafen_icon) = if deafened { ("Undeafen", "headphone-off") } else { ("Deafen", "headphones") };
            div()
                .mx(px(-4.))
                .flex()
                .flex_col()
                .gap(px(2.))
                .child(self.action("mute", mute_icon, mute, None, muted, cx).on_click(cx.listener(|this, _, _, cx| {
                    if let Some(call) = &this.chat.read(cx).call {
                        call.toggle_mute();
                    }
                })))
                .child(self.action("deafen", deafen_icon, deafen, Some("Stop hearing everyone and mute yourself"), deafened, cx).on_click(cx.listener(
                    |this, _, _, cx| {
                        if let Some(call) = &this.chat.read(cx).call {
                            call.toggle_deafen();
                        }
                    },
                )))
        } else {
            let label = if silent { format!("Unmute {} for you", person.name) } else { format!("Mute {} for you", person.name) };
            let glyph = if silent || percent == 0. { "volume-x" } else { "volume-2" };
            div()
                .flex()
                .items_center()
                .gap(px(8.))
                .child(
                    icon_button("silence", glyph, label, 32., Look::Ghost, cx)
                        .ml(px(-4.))
                        .rounded_full()
                        .text_color(if silent { c.destructive } else { c.muted_foreground })
                        .on_click(cx.listener(|this, _, _, cx| {
                            let id = this.id.clone();
                            this.chat.update(cx, |chat, cx| {
                                chat.save(
                                    |prefs| match prefs.muted_people.iter().position(|muted| *muted == id) {
                                        Some(index) => drop(prefs.muted_people.remove(index)),
                                        None => prefs.muted_people.push(id),
                                    },
                                    cx,
                                );
                            });
                        })),
                )
                .child(Slider::new(&self.slider).accessibility_label(format!("Volume for {}", person.name)))
                .child(reading(if silent { "Muted".into() } else { format!("{percent}%") }, 40., cx))
        };
        div().flex().flex_col().gap(px(12.)).child(header).child(body)
    }
}

type Close = Box<dyn Fn(&mut Window, &mut App)>;

/// How loud streams are, and whether to keep watching this one.
pub struct StreamMenu {
    chat: Entity<Chat>,
    owner: Id,
    slider: Entity<SliderState>,
    close: Close,
}

impl StreamMenu {
    pub fn new(chat: Entity<Chat>, owner: Id, cx: &mut Context<Self>, close: impl Fn(&mut Window, &mut App) + 'static) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        let shown = chat.read(cx).prefs.stream_volume.gain() * 100.;
        let slider = slider(100., 1., shown, cx, |this: &mut Self, value, cx| {
            this.chat.update(cx, |chat, cx| {
                chat.save(|prefs| prefs.stream_volume = Volume { level: value / 100., muted: value == 0. && prefs.stream_volume.muted }, cx);
            });
        });
        Self { chat, owner, slider, close: Box::new(close) }
    }

    fn stop(&self, label: &'static str, ink: Hsla, cx: &mut Context<Self>, act: impl Fn(&Self, &mut Context<Self>) + 'static) -> Stateful<Div> {
        menu_line("stop", cx)
            .mx(px(-4.))
            .w_auto()
            .justify_start()
            .gap(px(8.))
            .h(px(36.))
            .font_weight(FontWeight::MEDIUM)
            .text_color(ink)
            .child(icon("monitor-off", 16.))
            .child(label)
            .on_click(cx.listener(move |this, _, window, cx| {
                act(this, cx);
                (this.close)(window, cx);
            }))
    }
}

impl Render for StreamMenu {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let state = &chat.call_state;
        let person = state.people.iter().find(|person| person.id == self.owner);
        let local = person.is_some_and(|person| person.local);
        let watching = state.watching.contains(&self.owner);
        let title = if local { "Your stream".into() } else { format!("{}'s stream", person.map_or("Someone", |person| person.name.as_str())) };
        let volume = chat.prefs.stream_volume;
        let percent = (volume.level * 100.).round();
        follow(&self.slider, if volume.muted { 0. } else { percent }, window, cx);
        let panel = div()
            .flex()
            .flex_col()
            .gap(px(12.))
            .text_size(px(14.))
            .line_height(px(20.))
            .child(div().truncate().font_weight(FontWeight::MEDIUM).child(title));
        if local {
            return panel.child(self.stop("Stop sharing", c.destructive, cx, |this, cx| this.chat.update(cx, |chat, cx| chat.stop_sharing(cx))));
        }
        let silent = volume.muted || percent == 0.;
        panel
            .child(Checkbox::new("mute-streams").checked(volume.muted).label("Mute all stream audio").on_change(cx.listener(|this, muted: &bool, _, cx| {
                let muted = *muted;
                this.chat.update(cx, |chat, cx| chat.save(|prefs| prefs.stream_volume.muted = muted, cx));
            })))
            .child(
                div()
                    .flex()
                    .items_center()
                    .gap(px(8.))
                    .child(icon(if silent { "volume-x" } else { "volume-2" }, 16.).text_color(c.muted_foreground))
                    .child(Slider::new(&self.slider).accessibility_label("Stream volume"))
                    .child(reading(if volume.muted { "Muted".into() } else { format!("{percent}%") }, 40., cx)),
            )
            .when(watching, |this| {
                this.child(self.stop("Stop watching", c.foreground, cx, |this, cx| {
                    if let Some(call) = &this.chat.read(cx).call {
                        call.watch(&this.owner, false);
                    }
                }))
            })
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn the_caller_pulses_twice_per_ringtone() {
        assert_eq!(pulse(0.), Some(0.));
        assert!(pulse(0.2).is_some_and(|t| t > 0.9));
        assert_eq!((pulse(0.3), pulse(0.7)), (None, None));
        assert_eq!(pulse(1.35).map(|t| t < 0.01), Some(true));
    }
}
