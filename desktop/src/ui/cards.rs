//! Cards for the links in a message: websites, posts, profiles and media.

use std::collections::HashMap;
use std::rc::Rc;

use chrono::{DateTime, Local};
use gpui_kit::prelude::FluentBuilder as _;
use gpui_kit::*;
use serde::Deserialize;

use super::body::{follow, open_profile};
use super::kit::{Dim, Look, avatar, button, icon, name, skeleton, spinner};
use super::media::{fitted, gif_url, picture};
use super::theme::{GREEN_500, colors};
use super::{RUNTIME, media};
use crate::api::{Api, Request, encode};
use crate::dm::{Dm, parse_time};
use crate::links::Embed;
use crate::payload::GifPart;
use crate::types::*;

#[derive(Deserialize)]
struct PollTitle {
    title: String,
}

#[derive(Deserialize)]
struct Sound {
    kind: Option<String>,
    name: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Post {
    author: User,
    content: String,
    created_at: String,
    likes: u64,
    replies: u64,
    reposts: u64,
    #[serde(default)]
    liked: bool,
    #[serde(default)]
    reposted: bool,
    #[serde(default)]
    poll: Option<PollTitle>,
    #[serde(default)]
    voice: Option<Sound>,
    #[serde(default)]
    gif: Option<GifPart>,
    #[serde(default)]
    image_ids: Vec<Id>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Profile {
    #[serde(flatten)]
    user: User,
    follower_count: u64,
    following_count: u64,
    post_count: u64,
}

enum Card {
    Loading,
    Failed,
    Post(Box<Post>),
    Profile(Box<Profile>),
    Link(LinkPreview),
}

/// Everything fetched for cards, kept while the app runs.
#[derive(Default)]
struct Cards(HashMap<String, Rc<Card>>);
impl Global for Cards {}

async fn fetch(api: Api, embed: Embed) -> Option<Card> {
    #[derive(Deserialize)]
    struct PostAnswer {
        post: Post,
    }
    #[derive(Deserialize)]
    struct ProfileAnswer {
        profile: Profile,
    }
    #[derive(Deserialize)]
    struct Previews {
        previews: Vec<LinkPreview>,
    }
    Some(match embed {
        Embed::Post(url) => {
            let id = url.path_segments()?.nth(1)?.to_owned();
            Card::Post(Box::new(api.send::<PostAnswer>(Request::get(&format!("/api/posts/{}", encode(&id)))).await.ok()?.post))
        }
        Embed::Profile(handle) => {
            Card::Profile(Box::new(api.send::<ProfileAnswer>(Request::get(&format!("/api/profiles/{}/card", encode(&handle)))).await.ok()?.profile))
        }
        Embed::Website(url) => {
            let path = format!("/api/dms/link-preview?url={}", encode(url.as_str()));
            Card::Link(api.send::<Previews>(Request::get(&path)).await.ok()?.previews.into_iter().next()?)
        }
        Embed::Youtube(_) | Embed::Image(_) => return None,
    })
}

fn card(embed: &Embed, cx: &mut App) -> Rc<Card> {
    let key = format!("{embed:?}");
    if let Some(card) = cx.default_global::<Cards>().0.get(&key) {
        return card.clone();
    }
    let loading = Rc::new(Card::Loading);
    cx.global_mut::<Cards>().0.insert(key.clone(), loading.clone());
    if let Some(api) = media::api(cx) {
        let work = RUNTIME.spawn(fetch(api, embed.clone()));
        cx.spawn(async move |cx| {
            let card = work.await.ok().flatten().unwrap_or(Card::Failed);
            cx.update(|cx| {
                cx.global_mut::<Cards>().0.insert(key, Rc::new(card));
                cx.refresh_windows();
            });
        })
        .detach();
    }
    loading
}

/// "3 hours ago", as the website writes it.
fn ago(time: DateTime<Local>) -> String {
    let elapsed = (Local::now() - time).num_seconds().max(0);
    for (seconds, one, many) in [(86_400, "a day", "days"), (3600, "an hour", "hours"), (60, "a minute", "minutes")] {
        match elapsed / seconds {
            0 => continue,
            1 => return format!("{one} ago"),
            count => return format!("{count} {many} ago"),
        }
    }
    "now".into()
}

/// 1250 as "1.3K".
fn compact(count: u64) -> String {
    let (value, unit) = match count {
        0..1000 => return count.to_string(),
        1000..999_950 => (count as f64 / 1e3, "K"),
        _ => (count as f64 / 1e6, "M"),
    };
    let text = format!("{:.1}", (value * 10.).round() / 10.);
    format!("{}{unit}", text.strip_suffix(".0").unwrap_or(&text))
}

fn frame(id: impl Into<ElementId>, cx: &App) -> Stateful<Div> {
    let c = colors(cx);
    div()
        .id(id)
        .w_full()
        .max_w(px(448.))
        .overflow_hidden()
        .rounded(px(14.))
        .border_1()
        .border_color(c.border)
        .bg(c.card)
        .text_size(px(14.))
        .line_height(px(20.))
        .cursor_pointer()
        .hover(|this| this.bg(c.card.blend(c.muted.opacity(0.5))))
}

fn arrow(cx: &App) -> impl IntoElement + use<> {
    icon("arrow-up-right", 16.).text_color(colors(cx).muted_foreground)
}

fn small(text: impl Into<SharedString>, cx: &App) -> Div {
    div().text_size(px(12.)).line_height(px(16.)).text_color(colors(cx).muted_foreground).truncate().child(text.into())
}

fn post_card(url: &url::Url, state: &Card, cx: &mut App) -> AnyElement {
    let c = colors(cx);
    let href = url.to_string();
    let outer = frame(SharedString::from(format!("post-{href}")), cx).on_click(move |_, _, cx| follow(&href, cx));
    let body = div().px(px(14.)).py(px(12.)).flex().flex_col();
    let post = match state {
        Card::Post(post) => post,
        Card::Loading => {
            return outer
                .child(
                    body.gap(px(10.))
                        .child(div().flex().items_center().gap(px(10.)).child(skeleton(cx).size(px(32.)).rounded_full()).child(skeleton(cx).h(px(14.)).w(px(128.))))
                        .child(skeleton(cx).h(px(14.)).w_full())
                        .child(skeleton(cx).h(px(14.)).w(relative(0.66))),
                )
                .into_any_element();
        }
        _ => {
            return outer
                .child(
                    body.flex_row()
                        .items_center()
                        .justify_between()
                        .gap(px(8.))
                        .child(div().child(div().font_weight(FontWeight::SEMIBOLD).child("View post")).child(small("Preview unavailable", cx)))
                        .child(arrow(cx)),
                )
                .into_any_element();
        }
    };
    let count = |name: &str, value: u64, active: Option<u32>| {
        div()
            .flex()
            .items_center()
            .gap(px(4.))
            .when_some(active, |this, color| this.text_color(rgb(color)))
            .child(icon(name, 14.))
            .child(compact(value))
    };
    let note = |name: &str, text: String| {
        div().flex().gap(px(6.)).text_color(c.muted_foreground).child(icon(name, 16.).mt(px(2.))).child(div().min_w_0().line_clamp(2).child(text))
    };
    let images: Vec<_> = post.image_ids.iter().take(4).filter_map(|id| picture(&format!("/api/post-images/{}", encode(id)), cx)).collect();
    let gif = post.gif.as_ref().and_then(|gif| picture(&gif_url(&gif.url), cx));
    outer
        .child(
            body.gap(px(8.))
                .child(
                    div()
                        .flex()
                        .items_center()
                        .gap(px(10.))
                        .child(avatar(&post.author, 32.))
                        .child(
                            div()
                                .flex_1()
                                .min_w_0()
                                .line_height(px(17.5))
                                .child(div().truncate().font_weight(FontWeight::SEMIBOLD).child(name(&post.author)))
                                .child(small(format!("@{} · {}", post.author.handle, ago(parse_time(&post.created_at))), cx)),
                        )
                        .child(arrow(cx)),
                )
                .when(!post.content.is_empty(), |this| this.child(div().line_height(px(22.75)).line_clamp(7).child(post.content.clone())))
                .when_some(post.poll.as_ref(), |this, poll| this.child(note("list-checks", poll.title.clone())))
                .when_some(post.voice.as_ref(), |this, voice| {
                    this.child(if voice.kind.as_deref() == Some("audio") {
                        note("music", voice.name.clone().filter(|name| !name.is_empty()).unwrap_or_else(|| "Audio".into()))
                    } else {
                        note("mic", "Voice note".into())
                    })
                })
                .children(gif.map(|gif| fitted("gif", gif, 208., 10.)))
                .when(!images.is_empty(), |this| {
                    this.child(div().mt(px(8.)).max_w(px(576.)).grid().grid_cols(if images.len() > 1 { 2 } else { 1 }).gap(px(8.)).children(images.into_iter().enumerate().map(|(index, image)| fitted(("image", index), image, 160., 14.))))
                })
                .child(
                    div()
                        .flex()
                        .items_center()
                        .gap(px(16.))
                        .pt(px(2.))
                        .text_size(px(12.))
                        .text_color(c.muted_foreground)
                        .child(count("heart", post.likes, post.liked.then_some(0xef4444)))
                        .child(count("message-circle", post.replies, None))
                        .child(count("repeat-2", post.reposts, post.reposted.then_some(GREEN_500))),
                ),
        )
        .into_any_element()
}

fn profile_card(handle: &str, state: &Card, cx: &mut App) -> AnyElement {
    let c = colors(cx);
    let target = handle.to_owned();
    let profile = if let Card::Profile(profile) = state { Some(profile) } else { None };
    let loading = matches!(state, Card::Loading);
    let shown = profile.map_or_else(|| User { handle: handle.to_owned(), ..User::default() }, |profile| profile.user.clone());
    let named = !shown.display_name.trim().is_empty();
    let stat = |label: &'static str, value: u64| {
        div().flex().gap(px(4.)).child(div().font_weight(FontWeight::SEMIBOLD).child(compact(value))).child(div().text_color(c.muted_foreground).child(label))
    };
    frame(SharedString::from(format!("profile-{handle}")), cx)
        .on_click(move |_, _, cx| open_profile(&target, cx))
        .child(
            div()
                .px(px(14.))
                .py(px(12.))
                .flex()
                .flex_col()
                .gap(px(8.))
                .child(
                    div()
                        .flex()
                        .items_center()
                        .gap(px(10.))
                        .child(avatar(&shown, 40.))
                        .child(
                            div()
                                .flex_1()
                                .min_w_0()
                                .line_height(px(17.5))
                                .when(loading, |this| this.child(skeleton(cx).h(px(17.5)).w(px(90.))))
                                .when(named, |this| this.child(div().truncate().font_weight(FontWeight::SEMIBOLD).child(name(&shown))))
                                .child(if named || loading {
                                    small(format!("@{handle}"), cx)
                                } else {
                                    div().truncate().font_weight(FontWeight::SEMIBOLD).child(format!("@{handle}"))
                                })
                                .when(matches!(state, Card::Failed), |this| this.child(small("Preview unavailable", cx))),
                        )
                        .child(arrow(cx)),
                )
                .when(loading, |this| this.child(div().h(px(40.)).child(skeleton(cx).h(px(16.)).w(px(230.)))).child(skeleton(cx).h(px(16.)).w(px(190.))))
                .when_some(profile, |this, profile| {
                    this.child(div().min_h(px(40.)).line_clamp(2).child(profile.user.bio.clone().unwrap_or_default().trim().to_owned())).child(
                        div()
                            .flex()
                            .gap(px(16.))
                            .text_size(px(12.))
                            .line_height(px(16.))
                            .child(stat("Followers", profile.follower_count))
                            .child(stat("Following", profile.following_count))
                            .child(stat("Posts", profile.post_count)),
                    )
                }),
        )
        .into_any_element()
}

fn link_card(url: &url::Url, state: &Card, cx: &mut App) -> AnyElement {
    let c = colors(cx);
    let preview = match state {
        Card::Link(preview) => preview,
        Card::Loading => {
            return frame(SharedString::from(format!("link-{url}")), cx)
                .child(skeleton(cx).w_full().h(px(234.)).rounded(px(0.)))
                .child(div().px(px(14.)).py(px(12.)).flex().flex_col().gap(px(8.)).child(skeleton(cx).h(px(12.)).w(px(96.))).child(skeleton(cx).h(px(16.)).w(relative(0.8))))
                .into_any_element();
        }
        _ => return Empty.into_any_element(),
    };
    let asset = |kind: &str, key: &Option<String>| key.as_ref().map(|key| Dm::link_preview_asset(kind, url.as_str(), key));
    let image = asset("image", &preview.image_key).and_then(|path| picture(&path, cx));
    let href = preview.href.clone();
    if preview.kind.as_deref() == Some("image") {
        return div()
            .id(SharedString::from(format!("link-{url}")))
            .cursor_pointer()
            .on_click(move |_, _, cx| follow(&href, cx))
            .children(image.map(|image| fitted("image", image, 320., 14.).child(div().absolute().inset_0().rounded(px(14.)).border_1().border_color(c.border))))
            .into_any_element();
    }
    let sign = asset("icon", &preview.icon_key).and_then(|path| picture(&path, cx));
    let site = preview.site_name.clone().filter(|name| !name.is_empty()).unwrap_or_else(|| url.host_str().unwrap_or_default().to_owned());
    frame(SharedString::from(format!("link-{url}")), cx)
        .on_click(move |_, _, cx| follow(&href, cx))
        .children(image.map(|image| img(image).w_full().h(px(234.)).bg(c.muted).object_fit(ObjectFit::Cover).rounded_t(px(13.))))
        .child(
            div()
                .px(px(14.))
                .py(px(12.))
                .flex()
                .flex_col()
                .gap(px(4.))
                .child(
                    div()
                        .flex()
                        .items_center()
                        .gap(px(6.))
                        .text_color(c.muted_foreground)
                        .child(match sign {
                            Some(sign) => img(sign).size(px(14.)).rounded(px(4.)).into_any_element(),
                            None => icon("globe", 14.).into_any_element(),
                        })
                        .child(small(site, cx)),
                )
                .child(div().font_weight(FontWeight::MEDIUM).line_clamp(2).child(preview.title.clone()))
                .when_some(preview.description.clone(), |this, text| this.child(div().text_color(c.muted_foreground).line_clamp(2).child(text))),
        )
        .into_any_element()
}

/// Images and videos from elsewhere, which only load when asked.
fn media_card(url: &url::Url, video: bool, window: &mut Window, cx: &mut App) -> AnyElement {
    let c = colors(cx);
    let href = url.to_string();
    let shown = window.use_keyed_state(SharedString::from(format!("shown-{href}")), cx, |_, _| false);
    let image = (*shown.read(cx) && !video).then(|| picture(&href, cx));
    let (open, action) = (href.clone(), href.clone());
    div()
        .overflow_hidden()
        .rounded(px(14.))
        .border_1()
        .border_color(c.border)
        .bg(c.card)
        .text_size(px(14.))
        .child(
            div()
                .flex()
                .items_center()
                .gap(px(8.))
                .px(px(12.))
                .py(px(8.))
                .child(icon("globe", 16.).text_color(c.muted_foreground))
                .child(
                    div()
                        .id(SharedString::from(format!("host-{href}")))
                        .flex_1()
                        .min_w_0()
                        .truncate()
                        .font_weight(FontWeight::MEDIUM)
                        .cursor_pointer()
                        .hover(|this| this.underline())
                        .child(url.host_str().unwrap_or_default().to_owned())
                        .on_click(move |_, _, cx| follow(&open, cx)),
                )
                .when(image.is_none(), |this| {
                    this.child(button(SharedString::from(format!("show-{href}")), if video { "Watch video" } else { "Show image" }, Look::Ghost, Dim::Sm, cx).on_click(
                        move |_, _, cx| {
                            if video {
                                cx.open_url(&action);
                            } else {
                                shown.update(cx, |shown, cx| {
                                    *shown = true;
                                    cx.notify();
                                });
                            }
                        },
                    ))
                }),
        )
        .when_some(image, |this, image| {
            this.child(div().border_t_1().border_color(c.border).flex().justify_center().map(|this| match image {
                Some(image) => this.child(fitted("image", image, 320., 0.)),
                None => this.py(px(12.)).text_color(c.muted_foreground).child(spinner(16.)),
            }))
        })
        .into_any_element()
}

pub fn embed(embed: &Embed, window: &mut Window, cx: &mut App) -> AnyElement {
    match embed {
        Embed::Post(url) => {
            let state = card(embed, cx);
            post_card(url, &state, cx)
        }
        Embed::Profile(handle) => {
            let state = card(embed, cx);
            profile_card(handle, &state, cx)
        }
        Embed::Website(url) => {
            let state = card(embed, cx);
            link_card(url, &state, cx)
        }
        Embed::Youtube(url) => media_card(url, true, window, cx),
        Embed::Image(url) => media_card(url, false, window, cx),
    }
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn counts_and_times_read_like_the_website() {
        assert_eq!([compact(999), compact(1000), compact(1250), compact(2_400_000)], ["999", "1K", "1.3K", "2.4M"]);
        assert_eq!(ago(Local::now() - chrono::TimeDelta::minutes(61)), "an hour ago");
        assert_eq!(ago(Local::now() - chrono::TimeDelta::days(3)), "3 days ago");
    }
}
