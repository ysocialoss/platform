//! Something that covers the whole window: a picture or a call in full screen.

use gpui_kit::*;

pub struct Overlay {
    /// The last one is on top, with what had the focus before it.
    views: Vec<(AnyView, Option<FocusHandle>)>,
}

struct Slot(Entity<Overlay>);
impl Global for Slot {}

pub fn install(cx: &mut App) -> Entity<Overlay> {
    let overlay = cx.new(|_| Overlay { views: Vec::new() });
    cx.set_global(Slot(overlay.clone()));
    overlay
}

/// Covers the window with `view`, remembering what had the focus.
pub fn show(view: impl Into<AnyView>, window: &mut Window, cx: &mut App) {
    let Some(overlay) = cx.try_global::<Slot>().map(|slot| slot.0.clone()) else { return };
    let before = window.focused(cx);
    overlay.update(cx, |overlay, cx| {
        overlay.views.push((view.into(), before));
        cx.notify();
    });
}

/// Whether something covers the window.
pub fn covered(cx: &App) -> bool {
    cx.try_global::<Slot>().is_some_and(|slot| !slot.0.read(cx).views.is_empty())
}

pub fn hide(window: &mut Window, cx: &mut App) {
    let Some(overlay) = cx.try_global::<Slot>().map(|slot| slot.0.clone()) else { return };
    let before = overlay.update(cx, |overlay, cx| {
        cx.notify();
        overlay.views.pop().and_then(|(_, before)| before)
    });
    if let Some(before) = before {
        window.focus(&before, cx);
    }
}

impl Render for Overlay {
    fn render(&mut self, _: &mut Window, _: &mut Context<Self>) -> impl IntoElement {
        match self.views.last() {
            Some((view, _)) => div().absolute().inset_0().occlude().child(view.clone()),
            None => div(),
        }
    }
}
