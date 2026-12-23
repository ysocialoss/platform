//! Setting up this device's keys, managing the account's devices, and the recovery key.

use gpui_kit::component::checkbox::Checkbox;
use gpui_kit::component::input::{InputEvent, InputState};
use gpui_kit::component::scroll::ScrollableElement as _;
use gpui_kit::component::{Disableable as _, WindowExt as _};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::Chat;
use super::kit::*;
use super::theme::colors;
use super::{attempt, go};
use crate::api::Error;
use crate::crypto::{LocalDevice, fingerprint, format_code, pairing_code};
use crate::dm::{Enrollment, active_recovery, error_text, parse_time};
use crate::types::*;

const KEY_FILE: &str = "ysocial-chat-recovery-key.json";

pub enum DevicesEvent {
    Back,
}

pub struct DevicesView {
    chat: Entity<Chat>,
    busy: bool,
    error: SharedString,
    restore_error: SharedString,
    resetting: bool,
    /// A device that just got approved, with the code to compare.
    approved: Option<(String, String)>,
    renaming: Option<(Id, Entity<InputState>)>,
    setup: Option<Entity<RecoverySetup>>,
}

impl EventEmitter<DevicesEvent> for DevicesView {}

fn section(title: &'static str) -> Div {
    div().flex().flex_col().gap(px(8.)).child(div().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::SEMIBOLD).child(title))
}

fn muted(text: impl Into<SharedString>, cx: &App) -> Div {
    div().text_size(px(14.)).line_height(px(20.)).text_color(colors(cx).muted_foreground).child(text.into())
}

fn device_tile(kind: Option<&str>, cx: &App) -> Div {
    let glyph = match kind {
        Some("phone") => "smartphone",
        Some("tablet") => "tablet",
        Some("desktop") => "monitor",
        _ => "monitor-smartphone",
    };
    glyph_tile(glyph, cx)
}

fn glyph_tile(glyph: &str, cx: &App) -> Div {
    let c = colors(cx);
    div()
        .size(px(36.))
        .flex_shrink_0()
        .flex()
        .items_center()
        .justify_center()
        .rounded(px(10.))
        .bg(c.muted)
        .text_color(c.muted_foreground)
        .child(icon(glyph, 18.))
}

/// The narrow centred column every setup step uses.
fn setup_column() -> Div {
    div().w_full().max_w(px(448.)).mx_auto().flex().flex_col().gap(px(20.)).px(px(24.)).py(px(32.))
}

fn setup_title(glyph: &str, title: &'static str, cx: &App) -> Div {
    div()
        .flex()
        .flex_col()
        .items_center()
        .gap(px(12.))
        .child(round_icon(glyph, cx))
        .child(div().text_size(px(20.)).line_height(px(28.)).font_weight(FontWeight::SEMIBOLD).child(title))
}

impl DevicesView {
    pub fn new(chat: Entity<Chat>, cx: &mut Context<Self>) -> Self {
        cx.observe(&chat, |_, _, cx| cx.notify()).detach();
        Self {
            chat,
            busy: false,
            error: SharedString::default(),
            restore_error: SharedString::default(),
            resetting: false,
            approved: None,
            renaming: None,
            setup: None,
        }
    }

    fn act(
        &mut self,
        work: impl Future<Output = Result<(), Error>> + Send + 'static,
        done: impl FnOnce(&mut Self, &mut Context<Self>) + 'static,
        cx: &mut Context<Self>,
    ) {
        self.busy = true;
        self.error = SharedString::default();
        cx.notify();
        go(cx, work, move |this, result, cx| {
            this.busy = false;
            match result {
                Ok(()) => {
                    done(this, cx);
                    this.chat.update(cx, |chat, cx| chat.enroll(cx));
                }
                Err(error) => this.error = error_text(&error).into(),
            }
            cx.notify();
        });
    }

    fn restore(&mut self, device: LocalDevice, cx: &mut Context<Self>) {
        let options = PathPromptOptions { files: true, directories: false, multiple: false, prompt: Some("Use recovery key".into()) };
        let answer = cx.prompt_for_paths(options);
        cx.spawn(async move |this, cx| {
            let Ok(Ok(Some(paths))) = answer.await else { return };
            let Some(path) = paths.into_iter().next() else { return };
            let _ = this.update(cx, |this, cx| {
                this.busy = true;
                this.restore_error = SharedString::default();
                cx.notify();
                let chat = this.chat.read(cx);
                let (dm, id) = (chat.dm.clone(), chat.me.id.clone());
                let work = async move {
                    let unreadable = || Error::plain("This is not a recovery key file.");
                    let size = tokio::fs::metadata(&path).await.map_err(|_| unreadable())?.len();
                    if size > 20_000 {
                        return Err(unreadable());
                    }
                    let text = tokio::fs::read_to_string(&path).await.map_err(|_| unreadable())?;
                    dm.restore(&id, &device, text).await
                };
                go(cx, work, |this, result, cx| {
                    this.busy = false;
                    match result {
                        Ok(()) => this.chat.update(cx, |chat, cx| chat.enroll(cx)),
                        Err(error) => this.restore_error = error_text(&error).into(),
                    }
                    cx.notify();
                });
            });
        })
        .detach();
    }

    fn reset(&mut self, device: LocalDevice, root: DeviceKeys, cx: &mut Context<Self>) {
        let chat = self.chat.read(cx);
        let (dm, id) = (chat.dm.clone(), chat.me.id.clone());
        let work = async move {
            let previous = dm.store.root_status(&id, &root).known;
            dm.reset(&device, &root.id).await?;
            dm.store.confirm_root(&id, &device.keys, previous.as_deref())
        };
        self.act(work, |this, _| this.resetting = false, cx);
    }

    /// Everything before this device may read messages.
    fn gate(&self, cx: &mut Context<Self>) -> AnyElement {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let refresh_error: SharedString = chat.enroll_error.clone().into();
        let user = chat.me.id.clone();
        let dm = chat.dm.clone();
        let enrollment = chat.enrollment.clone();
        let (glyph, title) = match &enrollment {
            None => ("key-round", "Messages"),
            Some(Enrollment::Revoked { .. }) => ("shield-alert", "This device was removed"),
            Some(Enrollment::Full { .. }) => ("shield-alert", "Device limit reached"),
            Some(Enrollment::Confirm { local_root: true, .. }) => ("key-round", "Confirm your chat identity"),
            _ => ("key-round", "Verify this device"),
        };
        let centred = |text: String, cx: &App| muted(text, cx).text_center();
        let error = if self.error.is_empty() { refresh_error.clone() } else { self.error.clone() };
        let mut column = setup_column()
            .child(setup_title(glyph, title, cx))
            .when(!error.is_empty(), |this| this.child(alert(error, cx)))
            .when(!refresh_error.is_empty(), |this| {
                this.child(div().flex().justify_center().child(button("retry", "Retry", Look::Outline, Dim::Normal, cx).on_click(cx.listener(
                    |this, _, _, cx| {
                        this.chat.update(cx, |chat, cx| chat.enroll(cx));
                    },
                ))))
            });
        let mut reset = None;
        match enrollment {
            Some(Enrollment::Revoked { device }) => {
                column = column
                    .child(centred("Setting it up again requires approval from one of your other devices and starts a new message history here.".into(), cx))
                    .child(div().flex().justify_center().child(
                        disabled(button("again", "Set up again", Look::Primary, Dim::Normal, cx), self.busy).on_click(cx.listener(move |this, _, _, cx| {
                            let (store, device) = (this.chat.read(cx).dm.store.clone(), device.clone());
                            this.act(async move { store.clear_revoked_device(&device) }, |_, _| {}, cx);
                        })),
                    ));
            }
            Some(Enrollment::Pending { device, root, code, label }) => {
                let restoring = device.clone();
                column = column
                    .child(centred(format!("On a verified device, open Messages → Chat devices and compare the code for {label}."), cx))
                    .child(CodeBlock::new("code", format_code(&code)))
                    .child(centred("If the codes match, approve this device on your verified device.".into(), cx))
                    .child(
                        div()
                            .flex()
                            .flex_col()
                            .items_start()
                            .gap(px(8.))
                            .rounded(px(14.))
                            .border_1()
                            .border_color(c.border)
                            .p(px(12.))
                            .text_size(px(14.))
                            .line_height(px(20.))
                            .child(div().font_weight(FontWeight::MEDIUM).child("Have a recovery key?"))
                            .child(muted("Load your recovery key file to verify this device and get your messages back.", cx))
                            .child(
                                disabled(
                                    icon_label("restore", if self.busy { "loader-circle" } else { "upload" }, "Use recovery key", Look::Outline, Dim::Sm, cx),
                                    self.busy,
                                )
                                .on_click(cx.listener(move |this, _, _, cx| this.restore(restoring.clone(), cx))),
                            )
                            .when(!self.restore_error.is_empty(), |this| this.child(div().text_color(c.destructive).child(self.restore_error.clone()))),
                    );
                reset = Some((device, root));
            }
            Some(Enrollment::Confirm { root, code, label, expected, local_root }) => {
                let text = if local_root {
                    "This device holds the new chat identity. Confirm its security code to continue.".into()
                } else {
                    format!("On a verified device, open Messages → Chat devices and compare the code for {label}.")
                };
                let off = self.busy || !refresh_error.is_empty();
                column = column.child(centred(text, cx)).child(CodeBlock::new("code", format_code(&code))).child(
                    div().flex().justify_center().child(
                        disabled(button("confirm", "Confirm code matches", Look::Primary, Dim::Normal, cx), off).on_click(cx.listener(move |this, _, _, cx| {
                            let (dm, user, root, expected) = (dm.clone(), user.clone(), root.clone(), expected.clone());
                            this.act(async move { dm.store.confirm_root(&user, &root, expected.as_deref()) }, |_, _| {}, cx);
                        })),
                    ),
                );
            }
            Some(Enrollment::Full { device, root }) => {
                column = column.child(centred(
                    "This account already has the maximum number of verified devices. Remove one from a device that is still verified.".into(),
                    cx,
                ));
                reset = Some((device, root));
            }
            _ => {}
        }
        if let Some((device, root)) = reset {
            column = column.child(
                div()
                    .rounded(px(14.))
                    .border_1()
                    .border_color(c.border)
                    .p(px(12.))
                    .text_size(px(14.))
                    .line_height(px(20.))
                    .child(
                        div()
                            .id("lost")
                            .font_weight(FontWeight::MEDIUM)
                            .cursor_pointer()
                            .hover(|this| this.underline())
                            .child("Lost access to your verified devices?")
                            .on_click(cx.listener(|this, _, _, cx| {
                                this.resetting = !this.resetting;
                                cx.notify();
                            })),
                    )
                    .when(self.resetting, |this| {
                        this.child(
                            div()
                                .mt(px(12.))
                                .flex()
                                .flex_col()
                                .gap(px(12.))
                                .child(muted("Reset only if you’ve lost access to every verified device. This retires all previous chat devices and starts a new message history here. Your contacts will need to verify your new security code.", cx))
                                .child(
                                    div()
                                        .flex()
                                        .gap(px(8.))
                                        .child(disabled(button("keep", "Cancel", Look::Outline, Dim::Sm, cx), self.busy).on_click(cx.listener(|this, _, _, cx| {
                                            this.resetting = false;
                                            cx.notify();
                                        })))
                                        .child(
                                            disabled(button("reset", "Reset chat identity", Look::Destructive, Dim::Sm, cx), self.busy).on_click(
                                                cx.listener(move |this, _, _, cx| this.reset(device.clone(), root.clone(), cx)),
                                            ),
                                        ),
                                ),
                        )
                    }),
            );
        }
        centred_page(column)
    }

    fn device_name(&self, device: &OwnDevice, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let id = device.id().to_owned();
        if let Some((renaming, input)) = &self.renaming
            && *renaming == id
        {
            let empty = input.read(cx).value().trim().is_empty();
            return div()
                .flex()
                .min_w_0()
                .items_center()
                .gap(px(4.))
                .child(div().flex_1().min_w_0().child(text_input(input, cx).h(px(32.))))
                .child(disabled(icon_button("save-name", "check", "Save name", 32., Look::Ghost, cx), empty).on_click(cx.listener(|this, _, _, cx| this.rename(cx))))
                .child(icon_button("cancel-name", "x", "Cancel rename", 32., Look::Ghost, cx).on_click(cx.listener(|this, _, _, cx| {
                    this.renaming = None;
                    cx.notify();
                })));
        }
        let label = device.label.clone();
        let start = label.clone();
        div()
            .flex()
            .min_w_0()
            .items_center()
            .gap(px(2.))
            .child(div().truncate().text_size(px(14.)).line_height(px(20.)).font_weight(FontWeight::MEDIUM).child(label.clone()))
            .child(
                disabled(
                    icon_button_sized(SharedString::from(format!("rename-{id}")), "pencil", format!("Rename {label}"), 24., 14., Look::Ghost, cx),
                    self.busy,
                )
                .text_color(c.muted_foreground)
                .on_click(cx.listener(move |this, _, window, cx| {
                    let start = start.clone();
                    let input = cx.new(|cx| InputState::new(window, cx).default_value(start));
                    input.update(cx, |input, cx| input.focus(window, cx));
                    cx.subscribe(&input, |this, input, event, cx| match event {
                        InputEvent::PressEnter { .. } => this.rename(cx),
                        InputEvent::Change => {
                            let text = input.read(cx).value();
                            if text.chars().count() > 60 {
                                this.error = "Device names can have up to 60 characters.".into();
                            }
                            cx.notify();
                        }
                        _ => {}
                    })
                    .detach();
                    this.renaming = Some((id.clone(), input));
                    cx.notify();
                })),
            )
    }

    fn rename(&mut self, cx: &mut Context<Self>) {
        let Some((id, input)) = self.renaming.take() else { return };
        let label: String = input.read(cx).value().trim().chars().take(60).collect();
        cx.notify();
        let chat = self.chat.read(cx);
        let Some(Enrollment::Ready { device, devices, .. }) = &chat.enrollment else { return };
        if label.is_empty() || devices.iter().any(|entry| entry.id() == id && entry.label == label) {
            return;
        }
        let (dm, device) = (chat.dm.clone(), device.clone());
        self.act(async move { dm.rename_device(&device, &id, &label).await }, |_, _| {}, cx);
    }

    fn open_setup(&mut self, replacing: Option<Id>, window: &mut Window, cx: &mut Context<Self>) {
        let Some(actor) = self.chat.read(cx).device.clone() else { return };
        let replaces = replacing.is_some();
        let setup = cx.new(|cx| RecoverySetup::new(self.chat.clone(), (*actor).clone(), replacing, true, cx));
        window.open_dialog(cx, move |dialog, _, cx| {
            let (title, description) = if replaces {
                ("Replace your recovery key", "The previous file stops working once the new key is on.")
            } else {
                ("Create a recovery key", "Save the file before you continue.")
            };
            styled_dialog(dialog, 448., cx).child(
                div()
                    .flex()
                    .flex_col()
                    .gap(px(16.))
                    .child(div().flex().flex_col().gap(px(8.)).child(dialog_title(title)).child(muted(description, cx)))
                    .child(setup.clone()),
            )
        });
    }

    fn settings(&self, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        let chat = self.chat.read(cx);
        let Some(Enrollment::Ready { device, root, devices, requests }) = chat.enrollment.clone() else { return div() };
        let (syncing, shared) = (chat.backfill.running, chat.backfill.shared);
        let enabled = chat.preferences.as_ref().map(|preferences| preferences.enabled);
        let recovery = active_recovery(&devices).cloned();
        let card = || div().rounded(px(14.)).border_1().border_color(c.border);

        let requests: Vec<_> = requests
            .into_iter()
            .enumerate()
            .map(|(index, (request, code))| {
                let (keys, label, shown) = (request.device.keys.clone(), request.label.clone(), code.clone());
                let actor = device.clone();
                card()
                    .p(px(16.))
                    .flex()
                    .flex_col()
                    .items_start()
                    .gap(px(12.))
                    .child(
                        div()
                            .flex()
                            .w_full()
                            .items_center()
                            .gap(px(10.))
                            .child(device_tile(request.kind.as_deref(), cx))
                            .child(div().flex_1().min_w_0().child(self.device_name(&request, cx))),
                    )
                    .child(div().w_full().child(CodeBlock::new(("request-code", index), format_code(&code))))
                    .child(div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child("Approve only if this code matches the one on the new device."))
                    .child(disabled(button(("approve", index), "Approve device", Look::Primary, Dim::Sm, cx), self.busy).on_click(cx.listener(
                        move |this, _, _, cx| {
                            let (dm, actor, keys) = (this.chat.read(cx).dm.clone(), actor.clone(), keys.clone());
                            let approved = (label.clone(), shown.clone());
                            this.act(async move { dm.approve(&actor, &keys).await }, move |this, _| this.approved = Some(approved), cx);
                        },
                    )))
            })
            .collect();

        let verified: Vec<_> = devices.iter().filter(|entry| entry.trusted() && !entry.revoked() && !entry.recovery).cloned().collect();
        let rows: Vec<_> = verified
            .into_iter()
            .enumerate()
            .map(|(index, entry)| {
                let current = entry.id() == device.keys.id;
                let (label, keys, root, id) = (entry.label.clone(), entry.device.keys.clone(), root.clone(), entry.id().to_owned());
                let removing = label.clone();
                div()
                    .flex()
                    .items_center()
                    .gap(px(12.))
                    .px(px(12.))
                    .py(px(10.))
                    .when(index > 0, |this| this.border_t_1().border_color(c.border))
                    .hover(|this| this.bg(c.muted.opacity(0.4)))
                    .child(device_tile(entry.kind.as_deref(), cx))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(
                                div().flex().flex_wrap().items_center().gap_x(px(8.)).child(self.device_name(&entry, cx)).when(current, |this| {
                                    this.child(
                                        div()
                                            .h(px(20.))
                                            .flex()
                                            .items_center()
                                            .rounded_full()
                                            .bg(c.secondary)
                                            .text_color(c.secondary_foreground)
                                            .px(px(8.))
                                            .text_size(px(12.))
                                            .font_weight(FontWeight::MEDIUM)
                                            .child("This device"),
                                    )
                                }),
                            )
                            .child(
                                div()
                                    .flex()
                                    .items_center()
                                    .gap(px(4.))
                                    .text_size(px(12.))
                                    .line_height(px(16.))
                                    .text_color(c.muted_foreground)
                                    .child(icon("shield-check", 12.))
                                    .child(if entry.device.root { "Verified · identity" } else { "Verified" }),
                            ),
                    )
                    .when(!current, |this| {
                        this.child(
                            div()
                                .flex()
                                .flex_shrink_0()
                                .items_center()
                                .gap(px(2.))
                                .when(entry.device.approval.is_some(), |this| {
                                    this.child(
                                        disabled(icon_button(("show-code", index), "key-round", "Show verification code", 32., Look::Ghost, cx), self.busy)
                                            .on_click(cx.listener(move |this, _, _, cx| {
                                                this.approved = Some((label.clone(), pairing_code(&root, &keys)));
                                                cx.notify();
                                            })),
                                    )
                                })
                                .child(
                                    button(("remove", index), "Remove", Look::Ghost, Dim::Sm, cx).text_color(c.destructive).on_click(cx.listener(
                                        move |this, _, window, cx| this.ask_removal(id.clone(), &removing, window, cx),
                                    )),
                                ),
                        )
                    })
            })
            .collect();

        let (replacing, removing) = (recovery.as_ref().map(|entry| entry.id().to_owned()), recovery.as_ref().map(|entry| entry.id().to_owned()));
        let actor = device.clone();
        let recovery_card = card()
            .p(px(16.))
            .flex()
            .flex_col()
            .gap(px(12.))
            .child(
                div()
                    .flex()
                    .items_start()
                    .gap(px(12.))
                    .child(glyph_tile(if recovery.is_some() { "shield-check" } else { "key-round" }, cx))
                    .child(
                        div()
                            .flex_1()
                            .min_w_0()
                            .child(
                                div()
                                    .text_size(px(14.))
                                    .line_height(px(20.))
                                    .font_weight(FontWeight::MEDIUM)
                                    .child(if recovery.is_some() { "Recovery key is on" } else { "No recovery key yet" }),
                            )
                            .child(muted(
                                match &recovery {
                                    Some(entry) => format!(
                                        "Created {}. Use the file on a new device if you lose every verified one.",
                                        parse_time(&entry.created_at).format("%x")
                                    ),
                                    None => "Without it, losing every verified device means starting over with an empty message history.".into(),
                                },
                                cx,
                            )),
                    ),
            )
            .child(
                div()
                    .flex()
                    .gap(px(8.))
                    .child(
                        disabled(
                            button("recovery", if recovery.is_some() { "Replace key" } else { "Create recovery key" }, Look::Primary, Dim::Sm, cx),
                            self.busy,
                        )
                        .on_click(cx.listener(move |this, _, window, cx| this.open_setup(replacing.clone(), window, cx))),
                    )
                    .when_some(removing, |this, id| {
                        this.child(
                            disabled(button("remove-recovery", "Remove key", Look::Ghost, Dim::Sm, cx), self.busy).text_color(c.destructive).on_click(
                                cx.listener(move |this, _, _, cx| {
                                    let (dm, actor, id) = (this.chat.read(cx).dm.clone(), actor.clone(), id.clone());
                                    this.act(async move { dm.revoke(&actor, &id).await }, |_, _| {}, cx);
                                }),
                            ),
                        )
                    }),
            );

        let body = div()
            .w_full()
            .max_w(px(672.))
            .mx_auto()
            .flex()
            .flex_col()
            .gap(px(24.))
            .px(px(24.))
            .py(px(20.))
            .child(muted("A new device gets your older messages from a device that can already read them. If you lose access to every verified device, you can’t add another one.", cx))
            .when(syncing, |this| this.child(muted("Syncing older messages between your devices…", cx)))
            .when(!syncing && shared > 0, |this| {
                let noun = if shared == 1 { "message" } else { "messages" };
                this.child(muted(format!("Shared {shared} older {noun} with your other devices."), cx))
            })
            .when(!self.error.is_empty(), |this| this.child(alert(self.error.clone(), cx)))
            .when_some(self.approved.clone(), |this, (label, code)| {
                this.child(
                    card()
                        .bg(c.muted.opacity(0.4))
                        .p(px(16.))
                        .flex()
                        .flex_col()
                        .gap(px(8.))
                        .child(div().text_size(px(14.)).line_height(px(20.)).child(format!("Confirm the matching code on {label} to finish verification.")))
                        .child(CodeBlock::new("approved-code", format_code(&code))),
                )
            })
            .when(!requests.is_empty(), |this| this.child(section("Verification requests").children(requests)))
            .child(section("Verified devices").child(card().overflow_hidden().children(rows)))
            .child(section("Recovery key").child(recovery_card))
            .child(
                section("Your security code")
                    .child(muted("Share this with a contact outside this app so they can check your identity.", cx))
                    .child(CodeBlock::new("security-code", format_code(&fingerprint(&root)))),
            )
            .when_some(enabled, |this, enabled| this.child(section("Messaging").child(self.messaging(enabled, cx))));

        div()
            .size_full()
            .flex()
            .flex_col()
            .child(
                div()
                    .flex()
                    .flex_shrink_0()
                    .items_center()
                    .gap(px(8.))
                    .border_b_1()
                    .border_color(c.border)
                    .px(px(16.))
                    .py(px(8.))
                    .child(
                        icon_button_sized("back", "arrow-left", "Back to messages", 40., 20., Look::Ghost, cx).on_click(cx.listener(|_, _, _, cx| cx.emit(DevicesEvent::Back))),
                    )
                    .child(
                        div()
                            .min_w_0()
                            .child(div().text_size(px(16.)).line_height(px(24.)).font_weight(FontWeight::SEMIBOLD).child("Chat devices"))
                            .child(div().text_size(px(12.)).line_height(px(16.)).text_color(c.muted_foreground).child("Devices that can read your messages")),
                    ),
            )
            .child(div().flex_1().min_h_0().child(div().size_full().overflow_y_scrollbar().child(body)))
    }

    fn messaging(&self, enabled: bool, cx: &mut Context<Self>) -> Div {
        let c = colors(cx);
        div()
            .flex()
            .items_center()
            .justify_between()
            .gap(px(12.))
            .rounded(px(14.))
            .border_1()
            .border_color(c.border)
            .p(px(16.))
            .child(
                div()
                    .min_w_0()
                    .child(
                        div()
                            .text_size(px(14.))
                            .line_height(px(20.))
                            .font_weight(FontWeight::MEDIUM)
                            .child(if enabled { "Messages are on" } else { "Messages are off" }),
                    )
                    .child(muted(
                        if enabled { "Turn them off to stop receiving messages and requests from anyone." } else { "Turn them back on to send and receive messages again." },
                        cx,
                    )),
            )
            .child(if enabled {
                icon_label("messaging", "power", "Turn off", Look::Outline, Dim::Normal, cx).text_color(c.destructive).flex_shrink_0().on_click(cx.listener(
                    |this, _, window, cx| {
                        let chat = this.chat.clone();
                        let question = Question {
                            title: "Turn off Messages?".into(),
                            description: "Nobody will be able to message you or send you requests, and you won’t be able to write to anyone, including people you already talk to. Pending requests stay where they are. Your conversations, devices and security codes are kept, and you can turn Messages back on here at any time.".into(),
                            confirm: "Turn off Messages".into(),
                            destructive: true,
                        };
                        confirm(question, window, cx, move |_, cx| chat.update(cx, |chat, cx| chat.set_messaging(false, cx)));
                    },
                ))
            } else {
                button("messaging", "Turn on", Look::Primary, Dim::Normal, cx).flex_shrink_0().on_click(cx.listener(|this, _, _, cx| {
                    let change = this.chat.update(cx, |chat, cx| chat.set_messaging(true, cx));
                    cx.spawn(async move |this, cx| {
                        if let Err(error) = change.await {
                            let _ = this.update(cx, |this, cx| {
                                this.error = error.into();
                                cx.notify();
                            });
                        }
                    })
                    .detach();
                }))
            })
    }

    fn ask_removal(&mut self, id: Id, label: &str, window: &mut Window, cx: &mut Context<Self>) {
        let chat = self.chat.clone();
        let question = Question {
            title: format!("Remove {label}?").into(),
            description: "It will stop receiving new messages and has to be verified again to come back.".into(),
            confirm: "Remove".into(),
            destructive: true,
        };
        confirm(question, window, cx, move |_, cx| {
            let (dm, device, id) = (chat.read(cx).dm.clone(), chat.read(cx).device.clone(), id.clone());
            let Some(device) = device.map(|device| (*device).clone()) else { return Task::ready(Ok(())) };
            let work = attempt(cx, async move { dm.revoke(&device, &id).await });
            let chat = chat.clone();
            cx.spawn(async move |cx| {
                work.await?;
                chat.update(cx, |chat, cx| chat.enroll(cx));
                Ok(())
            })
        });
    }
}

/// Centres a column that may be taller than the window.
fn centred_page(column: Div) -> AnyElement {
    div()
        .size_full()
        .overflow_y_scrollbar()
        .child(div().min_h_full().flex().flex_col().justify_center().child(column))
        .into_any_element()
}

impl Render for DevicesView {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let enrollment = self.chat.read(cx).enrollment.clone();
        match enrollment {
            Some(Enrollment::Ready { .. }) => {
                self.setup = None;
                self.settings(cx).into_any_element()
            }
            Some(Enrollment::RecoverySetup { device }) => {
                let chat = self.chat.clone();
                let setup = self.setup.get_or_insert_with(|| cx.new(|cx| RecoverySetup::new(chat, device, None, false, cx))).clone();
                centred_page(setup_column().child(setup_title("key-round", "Save your recovery key", cx)).child(setup))
            }
            _ => self.gate(cx),
        }
    }
}

/// Creates a recovery key and makes sure it was saved before turning it on.
pub struct RecoverySetup {
    chat: Entity<Chat>,
    actor: LocalDevice,
    replacing: Option<Id>,
    in_dialog: bool,
    draft: Option<(LocalDevice, String, String)>,
    saved: bool,
    confirmed: bool,
    copied: bool,
    busy: bool,
    error: SharedString,
}

impl RecoverySetup {
    fn new(chat: Entity<Chat>, actor: LocalDevice, replacing: Option<Id>, in_dialog: bool, cx: &mut Context<Self>) -> Self {
        let user = actor.keys.user_id.clone();
        let work = async move {
            let made = tokio::task::spawn_blocking(move || {
                let device = LocalDevice::generate(&user)?;
                let file = serde_json::to_string(&device.export()?).map_err(|_| Error::plain("Could not create the key."))?;
                let code = fingerprint(&device.keys);
                Ok::<_, Error>((device, file, format_code(&code[..12])))
            });
            made.await.unwrap_or_else(|_| Err(Error::plain("Could not create the key.")))
        };
        go(cx, work, |this: &mut Self, result, cx| {
            match result {
                Ok(draft) => this.draft = Some(draft),
                Err(error) => this.error = error_text(&error).into(),
            }
            cx.notify();
        });
        Self {
            chat,
            actor,
            replacing,
            in_dialog,
            draft: None,
            saved: false,
            confirmed: false,
            copied: false,
            busy: false,
            error: SharedString::default(),
        }
    }

    fn download(&mut self, cx: &mut Context<Self>) {
        let Some((_, file, _)) = self.draft.clone() else { return };
        let folder = dirs::download_dir().or_else(dirs::home_dir).unwrap_or_default();
        let answer = cx.prompt_for_new_path(&folder, Some(KEY_FILE));
        cx.spawn(async move |this, cx| {
            let result = match answer.await {
                Ok(Ok(Some(path))) => crate::store::write_private(&path, file.as_bytes()).map_err(|error| format!("Could not save the key: {error}")),
                Ok(Ok(None)) | Err(_) => return,
                Ok(Err(_)) => Err("Could not open the save dialog. Copy the key instead.".to_owned()),
            };
            let _ = this.update(cx, |this, cx| {
                match result {
                    Ok(()) => {
                        this.saved = true;
                        this.error = SharedString::default();
                    }
                    Err(error) => this.error = error.into(),
                }
                cx.notify();
            });
        })
        .detach();
    }

    fn finish(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some((device, ..)) = self.draft.clone() else { return };
        self.busy = true;
        self.error = SharedString::default();
        cx.notify();
        let (dm, actor, replacing) = (self.chat.read(cx).dm.clone(), self.actor.clone(), self.replacing.clone());
        super::go_in(window, cx, async move { dm.turn_on_recovery(&actor, &device, replacing.as_deref()).await }, |this, result, window, cx| {
            this.busy = false;
            match result {
                Ok(()) => {
                    this.chat.update(cx, |chat, cx| chat.enroll(cx));
                    if this.in_dialog {
                        window.close_dialog(cx);
                    }
                }
                Err(error) => this.error = error_text(&error).into(),
            }
            cx.notify();
        });
    }
}

impl Render for RecoverySetup {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let ready = self.draft.is_some() && self.confirmed && !self.busy;
        div()
            .flex()
            .flex_col()
            .gap(px(16.))
            .child(muted("This file is the only way to get your chats back if you lose every verified device. Keep it somewhere safe, like a password manager. Anyone who has it and can sign in to your account can read your messages, and we can't recover it for you.", cx))
            .when(self.draft.is_none() && self.error.is_empty(), |this| {
                this.child(muted("", cx).flex().items_center().gap(px(8.)).child(spinner(16.)).child("Creating your recovery key…"))
            })
            .when_some(self.draft.as_ref().map(|draft| draft.2.clone()), |this, id| {
                this.child(
                    div()
                        .rounded(px(14.))
                        .border_1()
                        .border_color(c.border)
                        .bg(c.muted.opacity(0.4))
                        .p(px(12.))
                        .child(div().text_size(px(12.)).line_height(px(16.)).font_weight(FontWeight::MEDIUM).text_color(c.muted_foreground).child("Recovery key ID"))
                        .child(div().mt(px(4.)).font_family(mono(cx)).text_size(px(14.)).line_height(px(20.)).child(id)),
                )
                .child(
                    div()
                        .flex()
                        .flex_wrap()
                        .gap(px(8.))
                        .child(
                            icon_label("download", "download", "Download recovery key", Look::Primary, Dim::Normal, cx)
                                .on_click(cx.listener(|this, _, _, cx| this.download(cx))),
                        )
                        .child(
                            icon_label("copy-key", if self.copied { "check" } else { "copy" }, "Copy key", Look::Outline, Dim::Normal, cx).on_click(cx.listener(
                                |this, _, _, cx| {
                                    let Some((_, file, _)) = &this.draft else { return };
                                    cx.write_to_clipboard(ClipboardItem::new_string(file.clone()));
                                    this.copied = true;
                                    this.saved = true;
                                    cx.notify();
                                },
                            )),
                        ),
                )
                .child(
                    div()
                        .flex()
                        .items_center()
                        .gap(px(10.))
                        .text_size(px(14.))
                        .line_height(px(20.))
                        .when(!self.saved, |this| this.text_color(c.muted_foreground))
                        .child(Checkbox::new("saved").checked(self.confirmed).disabled(!self.saved).on_change(cx.listener(|this, checked: &bool, _, cx| {
                            this.confirmed = *checked;
                            cx.notify();
                        })))
                        .child("I saved my recovery key somewhere safe."),
                )
            })
            .when(!self.error.is_empty(), |this| this.child(alert(self.error.clone(), cx)))
            .child(
                div()
                    .flex()
                    .flex_wrap()
                    .justify_end()
                    .gap(px(8.))
                    .when(self.in_dialog, |this| {
                        this.child(disabled(button("cancel-setup", "Cancel", Look::Outline, Dim::Normal, cx), self.busy).on_click(|_, window, cx| window.close_dialog(cx)))
                    })
                    .child(
                        disabled(button("turn-on", "Turn on recovery key", Look::Primary, Dim::Normal, cx), !ready)
                            .loading(self.busy)
                            .on_click(cx.listener(|this, _, window, cx| this.finish(window, cx))),
                    ),
            )
    }
}
