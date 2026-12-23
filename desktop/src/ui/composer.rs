//! Writing a message: text, replies, files, voice, GIFs and polls.

use std::path::{Path, PathBuf};
use std::sync::Arc;

use futures::StreamExt;
use futures::channel::mpsc;
use gpui_kit::component::menu::{DropdownMenu as _, PopupMenuItem};
use gpui_kit::component::progress::Progress;
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;

use super::chat::Chat;
use super::emoji::INDEX;
use super::files::{Picked, attachment, format_bytes, mime_of, prepare};
use super::kit::*;
use super::media::drawable;
use super::mention::{MentionEvent, MentionInput};
use super::theme::colors;
use super::voice::{Recorded, Recorder, RecorderEvent};
use super::{RUNTIME, gifs};
use crate::api::Error;
use crate::crypto::{FILE_BYTE_LIMIT, MESSAGE_BYTE_LIMIT, encrypt_file, file_binding};
use crate::dm::error_text;
use crate::payload::{FilePart, Payload, VoicePart, clean_file_name};
use crate::types::*;

const VOICE_MIME: &str = "audio/webm";

pub struct Reply {
    pub id: Id,
    pub author: User,
    pub snippet: String,
}

enum Upload {
    Running(f32),
    Failed(SharedString),
    Done(Box<FilePart>),
}

struct FileDraft {
    picked: Picked,
    upload: Upload,
    preview: Option<Arc<Image>>,
    epoch: usize,
}

pub enum ComposerEvent {
    /// Everything but the reply and the id is filled in.
    Send(Box<Payload>),
    Typing,
    EditLast,
    Failed(String),
}

pub struct Composer {
    chat: Entity<Chat>,
    conversation: Id,
    pub field: Entity<MentionInput>,
    reply: Option<Reply>,
    file: Option<FileDraft>,
    recorder: Option<Entity<Recorder>>,
    /// Encrypting and uploading a voice message.
    sending_voice: bool,
    epoch: usize,
    can_send: bool,
}

impl EventEmitter<ComposerEvent> for Composer {}

impl Composer {
    pub fn new(chat: Entity<Chat>, conversation: Id, window: &mut Window, cx: &mut Context<Self>) -> Self {
        let field = cx.new(|cx| MentionInput::new(chat.clone(), "", window, cx));
        cx.subscribe_in(&field, window, |this, field, event, window, cx| match event {
            MentionEvent::Change => {
                if !field.read(cx).text(cx).trim().is_empty() {
                    cx.emit(ComposerEvent::Typing);
                }
                cx.notify();
            }
            MentionEvent::Submit => this.submit(window, cx),
            MentionEvent::Up if this.file.is_none() => cx.emit(ComposerEvent::EditLast),
            MentionEvent::Up => {}
            MentionEvent::Escape => this.set_reply(None, cx),
        })
        .detach();
        Self { chat, conversation, field, reply: None, file: None, recorder: None, sending_voice: false, epoch: 0, can_send: false }
    }

    pub fn focus(&self, window: &mut Window, cx: &mut Context<Self>) {
        self.field.update(cx, |field, cx| field.focus(window, cx));
    }

    pub fn set_reply(&mut self, reply: Option<Reply>, cx: &mut Context<Self>) {
        self.reply = reply;
        cx.notify();
    }

    pub fn replying_to(&self) -> Option<&str> {
        self.reply.as_ref().map(|reply| reply.id.as_str())
    }

    /// Nothing here would be lost by closing the chat.
    pub fn is_empty(&self, cx: &App) -> bool {
        self.field.read(cx).text(cx).is_empty() && self.file.is_none() && self.recorder.is_none() && !self.sending_voice
    }

    pub fn update_for(&mut self, can_send: bool, placeholder: &str, people: Vec<User>, window: &mut Window, cx: &mut Context<Self>) {
        self.can_send = can_send;
        self.field.update(cx, |field, cx| {
            field.set_enabled(can_send, placeholder, window, cx);
            field.people = people;
        });
        if !can_send {
            self.recorder = None;
        }
    }

    fn draft(&self, cx: &App) -> Payload {
        let text = INDEX.render(self.field.read(cx).text(cx).trim());
        let file = match &self.file {
            Some(FileDraft { upload: Upload::Done(file), .. }) => Some((**file).clone()),
            _ => None,
        };
        Payload { text, file, reply: self.reply.as_ref().map(|reply| reply.id.clone()), ..Payload::default() }
    }

    fn too_long(&self, cx: &App) -> bool {
        self.draft(cx).encode().len() > MESSAGE_BYTE_LIMIT
    }

    fn ready(&self, cx: &App) -> bool {
        self.can_send
            && !self.sending_voice
            && !self.too_long(cx)
            && match &self.file {
                Some(file) => matches!(file.upload, Upload::Done(_)),
                None => !self.field.read(cx).text(cx).trim().is_empty(),
            }
    }

    fn submit(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        if !self.ready(cx) {
            return;
        }
        let draft = self.draft(cx);
        self.file = None;
        self.field.update(cx, |field, cx| field.set_text("", window, cx));
        self.send(draft, cx);
    }

    fn send(&mut self, mut payload: Payload, cx: &mut Context<Self>) {
        payload.reply = self.reply.take().map(|reply| reply.id);
        cx.emit(ComposerEvent::Send(Box::new(payload)));
        cx.notify();
    }

    // Files

    pub fn attach_path(&mut self, path: &Path, cx: &mut Context<Self>) {
        if !self.can_send {
            return;
        }
        let name = path.file_name().map(|name| name.to_string_lossy().into_owned()).unwrap_or_else(|| "file".into());
        let mime = mime_of(&name).to_owned();
        let path: PathBuf = path.to_owned();
        let work = RUNTIME.spawn_blocking(move || std::fs::read(path));
        cx.spawn(async move |this, cx| {
            let result = work.await;
            let _ = this.update(cx, |this, cx| match result {
                Ok(Ok(data)) => this.attach(Picked { name, mime, data: Arc::new(data) }, cx),
                _ => cx.emit(ComposerEvent::Failed("This file couldn’t be read.".into())),
            });
        })
        .detach();
    }

    /// Encrypts and uploads a file while the person writes a caption.
    pub fn attach(&mut self, picked: Picked, cx: &mut Context<Self>) {
        if !self.can_send {
            return;
        }
        self.epoch += 1;
        let epoch = self.epoch;
        self.file = Some(FileDraft { picked: picked.clone(), upload: Upload::Running(0.), preview: None, epoch });
        cx.notify();
        let Some(device) = self.chat.read(cx).device.clone().map(|device| (*device).clone()) else { return };
        let (dm, conversation) = (self.chat.read(cx).dm.clone(), self.conversation.clone());
        let (progress, mut steps) = mpsc::unbounded::<f32>();
        let preparing = RUNTIME.spawn_blocking(move || {
            let (file, meta) = prepare(picked);
            let preview = meta.is_some().then(|| drawable(file.data.to_vec())).flatten().map(Arc::new);
            (file, meta, preview)
        });
        cx.spawn(async move |this, cx| {
            let Ok((file, meta, preview)) = preparing.await else { return };
            let current = this.update(cx, |this, cx| {
                let draft = this.file.as_mut().filter(|draft| draft.epoch == epoch)?;
                draft.preview = preview;
                draft.picked = file.clone();
                if file.data.len() > FILE_BYTE_LIMIT {
                    draft.upload = Upload::Failed("Files can be up to 25 MB.".into());
                }
                cx.notify();
                (file.data.len() <= FILE_BYTE_LIMIT).then_some(())
            });
            if !matches!(current, Ok(Some(()))) {
                return;
            }
            let id = uuid::Uuid::new_v4().to_string();
            let work = RUNTIME.spawn(async move {
                let (data, binding) = (file.data.clone(), file_binding(&conversation, &id));
                let sealed = tokio::task::spawn_blocking(move || encrypt_file(&data, &binding))
                    .await
                    .map_err(|_| Error::plain("The file could not be encrypted."))??;
                dm.upload(&conversation, &device, &id, sealed.data, move |done| {
                    let _ = progress.unbounded_send(done);
                })
                .await?;
                Ok::<_, Error>(FilePart {
                    id,
                    key: sealed.key,
                    iv: sealed.iv,
                    mime: file.mime,
                    name: clean_file_name(&file.name),
                    size: file.data.len() as u64,
                    width: meta.as_ref().map(|meta| meta.width),
                    height: meta.as_ref().map(|meta| meta.height),
                    blurhash: meta.map(|meta| meta.blurhash).filter(|hash| !hash.is_empty()),
                })
            });
            while let Some(done) = steps.next().await {
                let kept = this.update(cx, |this, cx| {
                    let Some(draft) = this.file.as_mut().filter(|draft| draft.epoch == epoch) else { return false };
                    draft.upload = Upload::Running(done);
                    cx.notify();
                    true
                });
                if !matches!(kept, Ok(true)) {
                    return work.abort();
                }
            }
            let result = work.await;
            let _ = this.update(cx, |this, cx| {
                let Some(draft) = this.file.as_mut().filter(|draft| draft.epoch == epoch) else { return };
                draft.upload = match result {
                    Ok(Ok(file)) => Upload::Done(Box::new(file)),
                    Ok(Err(error)) => Upload::Failed(error_text(&error).into()),
                    Err(_) => Upload::Failed("Something went wrong. Try again.".into()),
                };
                cx.notify();
            });
        })
        .detach();
    }

    fn pick_file(&mut self, cx: &mut Context<Self>) {
        let answer = cx.prompt_for_paths(PathPromptOptions { files: true, directories: false, multiple: false, prompt: None });
        cx.spawn(async move |this, cx| {
            if let Ok(Ok(Some(paths))) = answer.await
                && let Some(path) = paths.first()
            {
                let _ = this.update(cx, |this, cx| this.attach_path(path, cx));
            }
        })
        .detach();
    }

    /// Takes a picture or file from the clipboard, or leaves the paste to the text field.
    fn paste(&mut self, cx: &mut Context<Self>) -> bool {
        let Some(item) = cx.read_from_clipboard() else { return false };
        for entry in item.entries() {
            match entry {
                ClipboardEntry::Image(image) if !image.bytes.is_empty() => {
                    let mime = image.format.mime_type().to_owned();
                    let name = format!("image.{}", mime.rsplit('/').next().unwrap_or("png").split('+').next().unwrap_or("png"));
                    self.attach(Picked { name, mime, data: Arc::new(image.bytes.clone()) }, cx);
                    return true;
                }
                ClipboardEntry::ExternalPaths(paths) => {
                    if let Some(path) = paths.paths().first().filter(|path| path.is_file()) {
                        self.attach_path(path, cx);
                        return true;
                    }
                }
                _ => {}
            }
        }
        false
    }

    // Voice

    fn record(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let chat = self.chat.clone();
        let recorder = cx.new(|cx| Recorder::new(&chat, cx));
        cx.subscribe_in(&recorder, window, |this, _, event: &RecorderEvent, window, cx| {
            this.recorder = None;
            cx.notify();
            cx.defer_in(window, |this, window, cx| this.focus(window, cx));
            if let RecorderEvent::Done(recorded) = event {
                this.send_voice(Recorded { data: recorded.data.clone(), seconds: recorded.seconds, wave: recorded.wave.clone() }, cx);
            }
        })
        .detach();
        self.recorder = Some(recorder);
        cx.notify();
    }

    fn send_voice(&mut self, recorded: Recorded, cx: &mut Context<Self>) {
        let Some(device) = self.chat.read(cx).device.clone().map(|device| (*device).clone()) else { return };
        let (dm, conversation) = (self.chat.read(cx).dm.clone(), self.conversation.clone());
        self.sending_voice = true;
        let work = async move {
            let id = uuid::Uuid::new_v4().to_string();
            let sealed = encrypt_file(&recorded.data, &[])?;
            dm.upload(&conversation, &device, &id, sealed.data, |_| {}).await?;
            Ok::<_, Error>(VoicePart { id, key: sealed.key, iv: sealed.iv, mime: VOICE_MIME.into(), seconds: recorded.seconds, wave: Some(recorded.wave) })
        };
        super::go(cx, work, |this, result, cx| {
            this.sending_voice = false;
            match result {
                Ok(voice) => this.send(Payload { voice: Some(voice), ..Payload::default() }, cx),
                Err(error) => cx.emit(ComposerEvent::Failed(error_text(&error))),
            }
            cx.notify();
        });
        cx.notify();
    }

    fn file_chip(&self, draft: &FileDraft, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let c = colors(cx);
        let failed = matches!(draft.upload, Upload::Failed(_));
        let tile = match (&draft.upload, &draft.preview) {
            (Upload::Running(_), _) => spinner(16.).into_any_element(),
            (Upload::Failed(_), _) => icon("triangle-alert", 16.).into_any_element(),
            (_, Some(image)) => img(image.clone()).size(px(32.)).rounded(px(10.)).object_fit(ObjectFit::Cover).into_any_element(),
            _ => icon("file", 16.).into_any_element(),
        };
        let detail: SharedString = match &draft.upload {
            Upload::Running(done) => format!("Encrypting and uploading · {:.0}%", done * 100.).into(),
            Upload::Failed(error) => error.clone(),
            Upload::Done(file) => format_bytes(file.size).into(),
        };
        let mut actions = Vec::new();
        if failed && draft.picked.data.len() <= FILE_BYTE_LIMIT {
            let picked = draft.picked.clone();
            actions.push(
                icon_button("retry-upload", "rotate-ccw", "Retry upload", 24., Look::Ghost, cx)
                    .on_click(cx.listener(move |this, _, _, cx| this.attach(picked.clone(), cx)))
                    .into_any_element(),
            );
        }
        actions.push(
            icon_button("remove-file", "x", "Remove file", 24., Look::Ghost, cx)
                .on_click(cx.listener(|this, _, _, cx| {
                    this.file = None;
                    cx.notify();
                }))
                .into_any_element(),
        );
        let progress = if let Upload::Running(done) = draft.upload { Some(done) } else { None };
        div()
            .border_b_1()
            .border_color(c.border.opacity(0.7))
            .px(px(8.))
            .py(px(6.))
            .flex()
            .flex_col()
            .items_start()
            .gap(px(4.))
            .child(attachment(tile, draft.picked.name.clone(), detail, failed, actions, cx))
            .when_some(progress, |this, done| this.child(Progress::new("upload").value(done * 100.).h(px(4.)).w(px(220.))))
    }

    fn attach_menu(&self, cx: &mut Context<Self>) -> impl IntoElement + use<> {
        let this = cx.entity();
        disabled(icon_button("attach", "plus", "Add to message", 36., Look::Ghost, cx), !self.can_send || self.sending_voice).dropdown_menu_with_anchor(
            Anchor::BottomLeft,
            move |menu, _, _| {
                let on = |work: fn(&mut Composer, &mut Window, &mut Context<Composer>)| {
                    let this = this.clone();
                    move |_: &ClickEvent, window: &mut Window, cx: &mut App| this.update(cx, |this, cx| work(this, window, cx))
                };
                menu.min_w(px(200.))
                    .item(PopupMenuItem::new("Voice message").icon(icon("mic", 16.)).on_click(on(|this, window, cx| this.record(window, cx))))
                    .item(PopupMenuItem::new("GIF").icon(icon("image", 16.)).on_click(on(|this, window, cx| {
                        let (chat, me) = (this.chat.clone(), cx.entity());
                        window.defer(cx, move |window, cx| {
                            gifs::choose_gif(&chat, window, cx, move |gif, _, cx| {
                                me.update(cx, |this, cx| this.send(Payload { gif: Some(gif), ..Payload::default() }, cx));
                            });
                        });
                    })))
                    .item(PopupMenuItem::new("Poll").icon(icon("list-checks", 16.)).on_click(on(|_, window, cx| {
                        let me = cx.entity();
                        window.defer(cx, move |window, cx| {
                            gifs::create_poll(window, cx, move |poll, _, cx| {
                                me.update(cx, |this, cx| this.send(Payload { poll: Some(poll), ..Payload::default() }, cx));
                            });
                        });
                    })))
                    .item(PopupMenuItem::new("Upload a file").icon(icon("paperclip", 16.)).on_click(on(|this, _, cx| this.pick_file(cx))))
            },
        )
    }
}

impl Render for Composer {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let c = colors(cx);
        let focused = self.field.read(cx).is_focused(window, cx);
        let ready = self.ready(cx);
        let reply = self.reply.as_ref().map(|reply| {
            div()
                .flex()
                .items_center()
                .gap(px(8.))
                .border_b_1()
                .border_color(c.border.opacity(0.7))
                .px(px(12.))
                .py(px(6.))
                .text_size(px(12.))
                .line_height(px(16.))
                .text_color(c.muted_foreground)
                .child(icon("corner-up-left", 14.))
                .child(
                    div()
                        .flex_1()
                        .min_w_0()
                        .flex()
                        .overflow_hidden()
                        .child(div().flex_shrink_0().whitespace_nowrap().child("Replying to\u{a0}"))
                        .child(div().flex_shrink_0().whitespace_nowrap().font_weight(FontWeight::MEDIUM).text_color(c.foreground).child(name(&reply.author)))
                        .when(!reply.snippet.is_empty(), |this| this.child(div().min_w_0().truncate().child(format!("\u{a0}· {}", reply.snippet)))),
                )
                .child(icon_button("cancel-reply", "x", "Cancel reply", 24., Look::Ghost, cx).on_click(cx.listener(|this, _, _, cx| this.set_reply(None, cx))))
        });
        let chip = self.file.as_ref().filter(|_| self.recorder.is_none()).map(|draft| self.file_chip(draft, cx).into_any_element());
        let row = div().flex().items_end().gap(px(4.)).p(px(4.)).map(|this| match self.recorder.clone() {
            Some(recorder) => this.child(div().flex_1().min_w_0().child(recorder)),
            None => this.child(self.attach_menu(cx)).child(self.field.clone()).child(
                disabled(icon_button("send", "send-horizontal", "Send message", 36., Look::Primary, cx), !ready)
                    .on_click(cx.listener(|this, _, window, cx| this.submit(window, cx))),
            ),
        });
        div()
            .capture_action(cx.listener(|this, _: &gpui_kit::component::input::Paste, _, cx| {
                if this.can_send && this.paste(cx) {
                    cx.stop_propagation();
                }
            }))
            .when(self.too_long(cx), |this| {
                this.child(div().px(px(4.)).pb(px(4.)).text_size(px(12.)).text_color(c.destructive).child("This message is too long."))
            })
            .child(
                div()
                    .rounded(px(14.))
                    .border_1()
                    .border_color(if focused { c.ring } else { c.input })
                    .bg(c.muted.opacity(0.3))
                    .drag_over::<ExternalPaths>(move |this, _, _, _| this.border_color(c.ring).border_dashed())
                    .children(chip)
                    .children(reply)
                    .child(row),
            )
    }
}
