//! Finds links and mentions in messages and lays the markdown out as styled runs of text.

use std::{ops::Range, sync::LazyLock};

use regex::Regex;
use url::Url;

use crate::markdown::{self, Block, Node, OBJECT};

const OWNED_HOST: &str = "ysocial.cns-preview.de";

#[derive(Debug, Clone, PartialEq)]
pub struct Link {
    pub text: String,
    pub href: Url,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Embed {
    Post(Url),
    Profile(String),
    Youtube(Url),
    Image(Url),
    Website(Url),
}

/// Links as byte ranges of `text`, only http and https.
pub fn find_links(text: &str) -> Vec<(Range<usize>, Link)> {
    let mut finder = linkify::LinkFinder::new();
    finder.url_must_have_scheme(false);
    finder
        .links(text)
        .filter(|link| *link.kind() == linkify::LinkKind::Url)
        .filter_map(|link| {
            let shown = link.as_str();
            let href = if shown.contains("://") { Url::parse(shown) } else { Url::parse(&format!("https://{shown}")) }.ok()?;
            if !matches!(href.scheme(), "http" | "https") {
                return None;
            }
            // "e.g." and "main.rs" look like bare domains; only real endings count.
            let host = href.host_str()?;
            if !shown.contains("://") && !psl::suffix(host.as_bytes()).is_some_and(|suffix| suffix.is_known() && suffix.as_bytes().len() < host.len()) {
                return None;
            }
            Some((link.start()..link.end(), Link { text: shown.to_owned(), href }))
        })
        .collect()
}

fn youtube_id(url: &Url) -> Option<String> {
    let path = url.path();
    let id = match url.host_str()? {
        "youtu.be" => path.trim_matches('/').to_owned(),
        "youtube.com" | "www.youtube.com" | "m.youtube.com" => {
            if path == "/watch" {
                url.query_pairs().find(|(key, _)| key == "v")?.1.into_owned()
            } else {
                ["/shorts/", "/live/", "/embed/"].iter().find_map(|prefix| path.strip_prefix(prefix))?.trim_end_matches('/').to_owned()
            }
        }
        _ => return None,
    };
    (id.len() == 11 && id.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'_' || byte == b'-')).then_some(id)
}

fn embed_for(url: &Url, origin: &Url) -> Option<Embed> {
    static POST: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)^/posts/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}/?$").unwrap());
    static PROFILE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^/@([a-z0-9_]{3,32})/?$").unwrap());
    static IMAGE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\.(?:png|jpe?g|gif|webp|avif)$").unwrap());
    static PRIVATE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)\.(?:local|localhost|internal)$").unwrap());
    if !url.username().is_empty() || url.password().is_some() {
        return None;
    }
    let ours = url.origin() == origin.origin();
    if ours || (url.host_str() == Some(OWNED_HOST) && url.port().is_none()) {
        if POST.is_match(url.path()) {
            return Some(Embed::Post(url.clone()));
        }
        return PROFILE.captures(url.path()).filter(|_| ours).map(|found| Embed::Profile(found[1].to_owned()));
    }
    let host = url.host_str()?.trim_end_matches('.');
    if url.scheme() != "https" || !matches!(url.host(), Some(url::Host::Domain(_))) || !host.contains('.') || url.port().is_some() || PRIVATE.is_match(host) {
        return None;
    }
    Some(if youtube_id(url).is_some() {
        Embed::Youtube(url.clone())
    } else if IMAGE.is_match(url.path()) {
        Embed::Image(url.clone())
    } else {
        Embed::Website(url.clone())
    })
}

/// `@handle` mentions as byte ranges with the lowercase handle.
pub fn find_mentions(text: &str) -> Vec<(Range<usize>, String)> {
    static MENTION: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)@([a-z0-9_]+)").unwrap());
    let joins = |char: char| char.is_alphanumeric() || char == '_';
    MENTION
        .captures_iter(text)
        .filter_map(|found| {
            let (whole, handle) = (found.get(0)?, &found[1]);
            let before = text[..whole.start()].chars().next_back();
            let after = text[whole.end()..].chars().next();
            let free = !before.is_some_and(|char| joins(char) || "@/.".contains(char)) && !after.is_some_and(joins);
            (free && (3..=32).contains(&handle.len())).then(|| (whole.range(), handle.to_ascii_lowercase()))
        })
        .collect()
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Style {
    pub strong: bool,
    pub em: bool,
    pub del: bool,
    pub code: bool,
    /// Index of the spoiler this run belongs to.
    pub spoiler: Option<usize>,
    pub link: Option<Url>,
    pub mention: Option<String>,
}

/// One paragraph: its text and the runs in it that aren't plain.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Rich {
    pub text: String,
    pub runs: Vec<(Range<usize>, Style)>,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Shape {
    Text(Rich),
    Fence(Rich),
    Quote(Vec<Shape>),
    List(Vec<(String, Rich)>),
    Heading(usize, Rich),
}

#[derive(Debug, Clone, PartialEq)]
pub struct Body {
    pub shapes: Vec<Shape>,
    pub embeds: Vec<Embed>,
    /// The message is nothing but a link that is shown as a card.
    pub only_card: bool,
}

struct Layout<'a> {
    links: std::vec::IntoIter<Link>,
    mentions: &'a dyn Fn(&str) -> bool,
    spoilers: usize,
}

impl Layout<'_> {
    fn leaf(&mut self, rich: &mut Rich, text: &str, style: &Style) {
        let push = |rich: &mut Rich, text: &str, style: &Style| {
            if text.is_empty() {
                return;
            }
            let start = rich.text.len();
            rich.text.push_str(text);
            if *style != Style::default() {
                rich.runs.push((start..rich.text.len(), style.clone()));
            }
        };
        for (position, piece) in text.split(OBJECT).enumerate() {
            if position > 0
                && let Some(link) = self.links.next()
            {
                let plain = style.code || !link.href.username().is_empty() || link.href.password().is_some();
                push(rich, &link.text, &Style { link: (!plain).then_some(link.href), ..style.clone() });
            }
            let mut end = 0;
            if !style.code {
                for (range, handle) in find_mentions(piece) {
                    if (self.mentions)(&handle) {
                        push(rich, &piece[end..range.start], style);
                        push(rich, &piece[range.clone()], &Style { mention: Some(handle), ..style.clone() });
                        end = range.end;
                    }
                }
            }
            push(rich, &piece[end..], style);
        }
    }

    fn inline(&mut self, rich: &mut Rich, nodes: &[Node], style: &Style) {
        for node in nodes {
            match node {
                Node::Text(text) => self.leaf(rich, text, style),
                Node::Code(text) => self.leaf(rich, text, &Style { code: true, ..style.clone() }),
                Node::Strong(children) => self.inline(rich, children, &Style { strong: true, ..style.clone() }),
                Node::Em(children) => self.inline(rich, children, &Style { em: true, ..style.clone() }),
                Node::Del(children) => self.inline(rich, children, &Style { del: true, ..style.clone() }),
                Node::Spoiler(children) => {
                    let spoiler = style.spoiler.or(Some(self.spoilers));
                    self.spoilers += 1;
                    self.inline(rich, children, &Style { spoiler, ..style.clone() });
                }
            }
        }
    }

    fn rich(&mut self, nodes: &[Node]) -> Rich {
        let mut rich = Rich::default();
        self.inline(&mut rich, nodes, &Style::default());
        rich
    }

    fn blocks(&mut self, blocks: &[Block]) -> Vec<Shape> {
        blocks
            .iter()
            .map(|block| match block {
                Block::Inline(nodes) => Shape::Text(self.rich(nodes)),
                Block::Fence(text) => {
                    let mut rich = Rich::default();
                    self.leaf(&mut rich, text, &Style { code: true, ..Style::default() });
                    Shape::Fence(rich)
                }
                Block::Quote(blocks) => Shape::Quote(self.blocks(blocks)),
                Block::Heading { level, nodes } => Shape::Heading(*level, self.rich(nodes)),
                Block::List { ordered, start, items } => Shape::List(
                    items
                        .iter()
                        .enumerate()
                        .map(|(index, item)| (if *ordered { format!("{}.", start + index as u64) } else { "•".into() }, self.rich(item)))
                        .collect(),
                ),
            })
            .collect()
    }
}

/// Lays out a message. `mentions` says which handles belong to someone in the chat.
pub fn layout(text: &str, origin: &Url, mentions: &dyn Fn(&str) -> bool) -> Body {
    let mut masked = String::with_capacity(text.len());
    let mut links = Vec::new();
    let mut embeds: Vec<Embed> = Vec::new();
    let mut end = 0;
    for (range, link) in find_links(text) {
        masked.push_str(&text[end..range.start]);
        masked.push(OBJECT);
        end = range.end;
        if embeds.len() < 3
            && let Some(embed) = embed_for(&link.href, origin)
            && !embeds.contains(&embed)
        {
            embeds.push(embed);
        }
        links.push(link);
    }
    masked.push_str(&text[end..]);
    let only_card = matches!(embeds.first(), Some(Embed::Post(_) | Embed::Profile(_))) && links.len() == 1 && masked.trim() == OBJECT.to_string();
    let mut layout = Layout { links: links.into_iter(), mentions, spoilers: 0 };
    Body { shapes: layout.blocks(&markdown::parse(&masked)), embeds, only_card }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn origin() -> Url {
        Url::parse("https://ysocial.cc").unwrap()
    }

    fn found(text: &str) -> Vec<String> {
        find_links(text).into_iter().map(|(_, link)| link.href.to_string()).collect()
    }

    #[test]
    fn finds_the_links_the_web_finds() {
        assert_eq!(found("see https://a.example/x_(y), or example.com."), ["https://a.example/x_(y)", "https://example.com/"]);
        assert!(found("edit main.zzz, i.e. not me@example.com or ftp://a.com").is_empty());
    }

    #[test]
    fn mentions_need_clear_edges() {
        let handles = |text| find_mentions(text).into_iter().map(|(_, handle)| handle).collect::<Vec<_>>();
        assert_eq!(handles("hi @Anna, @bob_1!"), ["anna", "bob_1"]);
        assert!(handles("a@anna @@anna /@anna @ab @annaé").is_empty());
    }

    #[test]
    fn lays_out_links_inside_markdown() {
        let body = layout("**go https://a.example/_x_** @anna", &origin(), &|handle| handle == "anna");
        let [Shape::Text(rich)] = &body.shapes[..] else { panic!("{body:?}") };
        assert_eq!(rich.text, "go https://a.example/_x_ @anna");
        assert!(rich.runs.iter().any(|(range, style)| &rich.text[range.clone()] == "https://a.example/_x_" && style.strong && style.link.is_some()));
        assert!(rich.runs.iter().any(|(_, style)| style.mention.as_deref() == Some("anna")));
        assert_eq!(body.embeds, [Embed::Website(Url::parse("https://a.example/_x_").unwrap())]);
    }

    #[test]
    fn recognises_cards() {
        let post = "https://ysocial.cc/posts/11111111-1111-4111-8111-111111111111";
        assert!(layout(post, &origin(), &|_| false).only_card);
        assert!(!layout(&format!("look {post}"), &origin(), &|_| false).only_card);
        assert_eq!(layout("https://ysocial.cc/@anna", &origin(), &|_| false).embeds, [Embed::Profile("anna".into())]);
        assert!(matches!(layout("https://youtu.be/dQw4w9WgXcQ", &origin(), &|_| false).embeds[..], [Embed::Youtube(_)]));
        assert!(layout("http://10.0.0.1/a.png https://nas.local/", &origin(), &|_| false).embeds.is_empty());
    }
}
