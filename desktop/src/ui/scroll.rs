//! Eases discrete mouse-wheel steps using the same handle as the scrollbar.

use std::{cell::Cell, rc::Rc, time::Instant};

use gpui_kit::component::scroll::{ScrollableElement as _, ScrollbarHandle};
use gpui_kit::*;

#[derive(Clone, Copy)]
struct ScrollStep {
    position: Pixels,
    target: Pixels,
    minimum: Pixels,
    frame: Instant,
}

impl ScrollStep {
    fn target_at(self, position: Pixels, minimum: Pixels, virtualized: bool) -> Option<Pixels> {
        if position == self.position {
            Some(self.target)
        } else if virtualized && minimum != self.minimum {
            // Measuring rows or prepending a page changes the pixel offset of
            // the same visible message. Carry only the remaining wheel distance.
            Some(position + (self.target - self.position))
        } else {
            None
        }
    }
}

#[derive(Default)]
struct Wheel {
    step: Cell<Option<ScrollStep>>,
    frame_pending: Cell<bool>,
}

fn next_frame<H: ScrollbarHandle + Clone>(
    wheel: Rc<Wheel>,
    handle: H,
    horizontal: bool,
    virtualized: bool,
    changed: Rc<dyn Fn(&mut App)>,
    window: &Window,
) {
    wheel.frame_pending.set(true);
    window.on_next_frame(move |window, cx| {
        wheel.frame_pending.set(false);
        let Some(step) = wheel.step.take() else {
            return;
        };
        let mut offset = handle.offset();
        let current = if horizontal {
            &mut offset.x
        } else {
            &mut offset.y
        };
        let minimum = minimum_offset(&handle, horizontal);
        let Some(target) = step.target_at(*current, minimum, virtualized) else {
            return;
        };
        let target = target.clamp(minimum, px(0.));
        let now = Instant::now();
        let progress = 1. - (-now.duration_since(step.frame).as_secs_f32() / 0.045).exp();
        *current += (target - *current) * progress;
        if (target - *current).abs() <= px(0.5) {
            *current = target;
        } else {
            wheel.step.set(Some(ScrollStep {
                position: *current,
                target,
                minimum,
                frame: now,
            }));
            next_frame(
                wheel,
                handle.clone(),
                horizontal,
                virtualized,
                changed.clone(),
                window,
            );
        }
        handle.set_offset(offset);
        changed(cx);
    });
}

fn minimum_offset(handle: &impl ScrollbarHandle, horizontal: bool) -> Pixels {
    let content = handle.content_size();
    let viewport = handle.viewport_bounds().size;
    if horizontal {
        (viewport.width - content.width).min(px(0.))
    } else {
        (viewport.height - content.height).min(px(0.))
    }
}

#[derive(IntoElement)]
pub struct SmoothWheel<H: ScrollbarHandle + Clone> {
    handle: H,
    horizontal: bool,
    virtualized: bool,
    changed: Option<Rc<dyn Fn(&mut App)>>,
}

pub fn smooth_wheel<H: ScrollbarHandle + Clone>(handle: &H) -> SmoothWheel<H> {
    SmoothWheel {
        handle: handle.clone(),
        horizontal: false,
        virtualized: false,
        changed: None,
    }
}

impl<H: ScrollbarHandle + Clone> SmoothWheel<H> {
    pub fn virtualized(mut self) -> Self {
        self.virtualized = true;
        self
    }

    pub fn on_change(mut self, changed: impl Fn(&mut App) + 'static) -> Self {
        self.changed = Some(Rc::new(changed));
        self
    }
}

impl<H: ScrollbarHandle + Clone> RenderOnce for SmoothWheel<H> {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let handle = self.handle;
        let horizontal = self.horizontal;
        let virtualized = self.virtualized;
        let id = window.current_view();
        let changed = self
            .changed
            .unwrap_or_else(|| Rc::new(move |cx| cx.notify(id)));
        let wheel = window
            .use_keyed_state("smooth-wheel", cx, |_, _| Rc::new(Wheel::default()))
            .read(cx)
            .clone();
        let bounds_handle = handle.clone();
        canvas(
            move |_, window, _| {
                window.insert_hitbox(bounds_handle.viewport_bounds(), HitboxBehavior::Normal)
            },
            move |_, hitbox, window, _| {
                let pointer_wheel = wheel.clone();
                let pointer_hitbox = hitbox.clone();
                window.on_mouse_event(move |_: &MouseDownEvent, phase, window, _| {
                    if phase == DispatchPhase::Capture
                        && pointer_hitbox.should_handle_scroll(window)
                    {
                        pointer_wheel.step.set(None);
                    }
                });
                window.on_mouse_event(move |event: &ScrollEvent, phase, window, cx| {
                    if phase != DispatchPhase::Bubble || !hitbox.should_handle_scroll(window) {
                        return;
                    }
                    let ScrollDelta::Lines(delta) = event.delta else {
                        wheel.step.set(None);
                        return;
                    };
                    let delta = if horizontal {
                        if delta.x == 0. { delta.y } else { delta.x }
                    } else {
                        delta.y
                    };
                    if delta == 0. {
                        return;
                    }
                    let offset = handle.offset();
                    let current = if horizontal { offset.x } else { offset.y };
                    let minimum = minimum_offset(&handle, horizontal);
                    let base = wheel
                        .step
                        .get()
                        .and_then(|step| step.target_at(current, minimum, virtualized))
                        .unwrap_or(current);
                    let target = (base + window.line_height() * delta).clamp(minimum, px(0.));
                    if target == current && base == current {
                        return;
                    }
                    cx.stop_propagation();
                    wheel.step.set(Some(ScrollStep {
                        position: current,
                        target,
                        minimum,
                        frame: Instant::now(),
                    }));
                    if !wheel.frame_pending.get() {
                        next_frame(
                            wheel.clone(),
                            handle.clone(),
                            horizontal,
                            virtualized,
                            changed.clone(),
                            window,
                        );
                    }
                });
            },
        )
        .absolute()
        .size_0()
    }
}

/// Keep the sidebar thumb in the fixed viewport, outside the scrolling children.
pub fn fixed_vertical(handle: &ScrollHandle, content: impl IntoElement) -> Div {
    div()
        .relative()
        .size_full()
        .child(
            div()
                .id("scroll-viewport")
                .size_full()
                .overflow_y_scroll()
                .track_scroll(handle)
                .child(content),
        )
        .child(smooth_wheel(handle))
        .child(gpui_kit::component::scroll::Scrollbar::vertical(handle))
}

#[derive(IntoElement)]
pub struct SmoothArea {
    id: ElementId,
    content: Stateful<Div>,
    horizontal: bool,
}

impl SmoothArea {
    pub fn new(id: impl Into<ElementId>, content: Stateful<Div>) -> Self {
        Self {
            id: id.into(),
            content,
            horizontal: false,
        }
    }

    pub fn horizontal(mut self) -> Self {
        self.horizontal = true;
        self
    }
}

impl RenderOnce for SmoothArea {
    fn render(self, window: &mut Window, cx: &mut App) -> impl IntoElement {
        let handle = window
            .use_keyed_state(self.id, cx, |_, _| ScrollHandle::new())
            .read(cx)
            .clone();
        let wheel = SmoothWheel {
            horizontal: self.horizontal,
            ..smooth_wheel(&handle)
        };
        if self.horizontal {
            self.content
                .overflow_x_scroll()
                .track_scroll(&handle)
                .child(wheel)
                .horizontal_scrollbar(&handle)
        } else {
            self.content
                .overflow_y_scroll()
                .track_scroll(&handle)
                .child(wheel)
                .vertical_scrollbar(&handle)
        }
    }
}

#[cfg(test)]
mod pagination_tests {
    use super::*;
    use core::prelude::v1::test;

    #[test]
    fn keeps_remaining_wheel_distance_when_history_is_prepended() {
        let step = ScrollStep {
            position: px(-60.),
            target: px(-20.),
            minimum: px(-600.),
            frame: Instant::now(),
        };
        assert_eq!(step.target_at(px(-460.), px(-1000.), true), Some(px(-420.)));
        assert_eq!(step.target_at(px(-460.), px(-600.), true), None);
        assert_eq!(step.target_at(px(-460.), px(-1000.), false), None);
    }
}

#[cfg(all(test, feature = "driver"))]
mod tests {
    use super::*;
    use core::prelude::v1::test;
    use gpui_kit::component::{Theme, scroll::ScrollbarMode};

    struct ScrollProbe(ScrollHandle);

    impl Render for ScrollProbe {
        fn render(&mut self, _: &mut Window, _: &mut Context<Self>) -> impl IntoElement {
            div().w(px(200.)).h(px(100.)).child(fixed_vertical(
                &self.0,
                div().h(px(500.)).w_full().flex_shrink_0(),
            ))
        }
    }

    #[gpui_kit::test]
    fn wheel_defers_movement_and_thumb_drag_updates_the_same_offset(cx: &mut TestAppContext) {
        cx.update(|cx| {
            gpui_kit::init(cx);
            Theme::update(cx, |theme| theme.scrollbar_mode = ScrollbarMode::Always);
        });
        let handle = ScrollHandle::new();
        let scroll = handle.clone();
        let (_, cx) = cx.add_window_view(move |_, _| ScrollProbe(scroll));
        cx.update(|window, cx| window.draw(cx).clear(cx));
        let position = point(px(30.), px(40.));
        cx.simulate_event(ScrollEvent {
            position,
            delta: ScrollDelta::Lines(point(0., -3.)),
            ..Default::default()
        });
        assert!(
            handle.offset().y > px(-30.),
            "wheel movement should ease in"
        );

        let rendered = cx.update(|window, cx| window.simulate_next_frame(cx));
        assert!(rendered > 0, "the wheel should request an animation frame");
        assert!(
            handle.offset().y < px(0.),
            "the animation should move the content"
        );

        cx.simulate_event(ScrollEvent {
            position,
            delta: ScrollDelta::Pixels(point(px(0.), px(5.))),
            ..Default::default()
        });
        cx.update(|window, cx| window.draw(cx).clear(cx));
        let initial = handle.offset().y;
        let thumb = point(px(195.), px(10.));
        let dragged = point(px(195.), px(45.));
        cx.simulate_mouse_move(thumb, None, Modifiers::default());
        cx.update(|window, cx| window.draw(cx).clear(cx));
        cx.simulate_mouse_down(thumb, MouseButton::Left, Modifiers::default());
        cx.simulate_mouse_move(dragged, MouseButton::Left, Modifiers::default());
        cx.simulate_mouse_up(dragged, MouseButton::Left, Modifiers::default());
        assert!(handle.offset().y < initial - px(30.));
        let scrolled = handle.offset().y;
        cx.update(|window, cx| window.draw(cx).clear(cx));
        cx.simulate_mouse_down(dragged, MouseButton::Left, Modifiers::default());
        cx.simulate_mouse_move(thumb, MouseButton::Left, Modifiers::default());
        cx.simulate_mouse_up(thumb, MouseButton::Left, Modifiers::default());
        assert!(handle.offset().y > scrolled + px(30.));
    }
}
