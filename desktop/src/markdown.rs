//! The message markdown grammar, a port of web/src/lib/markdown.ts.

use std::sync::LazyLock;

use regex::Regex;

/// Stands in for a link while the text around it is parsed.
pub const OBJECT: char = '\u{FFFC}';

#[derive(Debug, Clone, PartialEq)]
pub enum Node {
    Text(String),
    Code(String),
    Strong(Vec<Node>),
    Em(Vec<Node>),
    Del(Vec<Node>),
    Spoiler(Vec<Node>),
}

#[derive(Debug, Clone, PartialEq)]
pub enum Block {
    Inline(Vec<Node>),
    Fence(String),
    Quote(Vec<Block>),
    List { ordered: bool, start: u64, items: Vec<Vec<Node>> },
    Heading { level: usize, nodes: Vec<Node> },
}

macro_rules! pattern {
    ($name:ident, $source:literal) => {
        static $name: LazyLock<Regex> = LazyLock::new(|| Regex::new($source).expect("valid pattern"));
    };
}
pattern!(FENCE, r"^```([\w+-]*)\s*$");
pattern!(FENCE_END, r"^```\s*$");
pattern!(QUOTE, r"^>\s?");
pattern!(HEADING, r"^(#{1,3})\s+(\S.*)$");
pattern!(LIST, r"^[ \t]{0,3}(?:([-*+])|(\d{1,9})[.)])[ \t]+(\S.*)$");

fn is_space(char: Option<&char>) -> bool {
    char.is_none_or(|char| char.is_whitespace())
}

fn is_word(char: Option<&char>) -> bool {
    char.is_some_and(|char| char.is_alphanumeric())
}

fn run_length(source: &[char], at: usize) -> usize {
    source[at..].iter().take_while(|char| **char == source[at]).count()
}

fn find_code_end(source: &[char], from: usize, size: usize) -> Option<usize> {
    let mut at = from;
    while at < source.len() {
        if source[at] == '`' {
            let length = run_length(source, at);
            if length == size {
                return Some(at);
            }
            at += length;
        } else {
            at += 1;
        }
    }
    None
}

fn find_closer(source: &[char], from: usize, char: char, size: usize) -> Option<usize> {
    let mut at = from;
    while at < source.len() {
        let current = source[at];
        if current == '\\' {
            at += 2;
        } else if current == '`' {
            let length = run_length(source, at);
            at = find_code_end(source, at + length, length).unwrap_or(at) + length;
        } else if current == char {
            let length = run_length(source, at);
            if length == size && at > from && !is_space(source.get(at - 1)) && (char != '_' || !is_word(source.get(at + size))) {
                return Some(at);
            }
            at += length;
        } else {
            at += 1;
        }
    }
    None
}

pub fn parse_inline(source: &str) -> Vec<Node> {
    inline(&source.chars().collect::<Vec<_>>())
}

fn inline(source: &[char]) -> Vec<Node> {
    let mut nodes = Vec::new();
    let mut text = String::new();
    let flush = |text: &mut String, nodes: &mut Vec<Node>| {
        if !text.is_empty() {
            nodes.push(Node::Text(std::mem::take(text)));
        }
    };
    let mut at = 0;
    while at < source.len() {
        let char = source[at];
        if char == '\\'
            && let Some(next) = source.get(at + 1).filter(|next| "\\`*_~|".contains(**next))
        {
            text.push(*next);
            at += 2;
            continue;
        }
        if char == '`' {
            let size = run_length(source, at);
            if let Some(end) = find_code_end(source, at + size, size) {
                let mut inner = &source[at + size..end];
                if inner.iter().any(|char| !char.is_whitespace()) {
                    flush(&mut text, &mut nodes);
                    if inner.len() > 2 && inner[0] == ' ' && inner[inner.len() - 1] == ' ' && inner.iter().any(|char| *char != ' ') {
                        inner = &inner[1..inner.len() - 1];
                    }
                    nodes.push(Node::Code(inner.iter().collect()));
                    at = end + size;
                    continue;
                }
            }
            text.extend(std::iter::repeat_n('`', size));
            at += size;
            continue;
        }
        if matches!(char, '*' | '_' | '~' | '|') {
            let size = run_length(source, at);
            let opens = (if matches!(char, '*' | '_') { size <= 3 } else { size == 2 })
                && !is_space(source.get(at + size))
                && (char != '_' || !is_word(at.checked_sub(1).and_then(|before| source.get(before))));
            if opens && let Some(end) = find_closer(source, at + size, char, size) {
                flush(&mut text, &mut nodes);
                let children = inline(&source[at + size..end]);
                nodes.push(match (char, size) {
                    ('~', _) => Node::Del(children),
                    ('|', _) => Node::Spoiler(children),
                    (_, 1) => Node::Em(children),
                    (_, 2) => Node::Strong(children),
                    _ => Node::Strong(vec![Node::Em(children)]),
                });
                at = end + size;
                continue;
            }
            text.extend(std::iter::repeat_n(char, size));
            at += size;
            continue;
        }
        text.push(char);
        at += 1;
    }
    flush(&mut text, &mut nodes);
    nodes
}

pub fn parse(source: &str) -> Vec<Block> {
    let lines: Vec<&str> = source.split('\n').collect();
    let mut blocks = Vec::new();
    let mut pending: Vec<&str> = Vec::new();
    let flush = |pending: &mut Vec<&str>, blocks: &mut Vec<Block>| {
        if !pending.is_empty() {
            blocks.push(Block::Inline(parse_inline(&pending.join("\n"))));
            pending.clear();
        }
    };
    let mut row = 0;
    while row < lines.len() {
        let line = lines[row];
        if FENCE.is_match(line)
            && let Some(close) = (row + 1..lines.len()).find(|index| FENCE_END.is_match(lines[*index]))
        {
            flush(&mut pending, &mut blocks);
            blocks.push(Block::Fence(lines[row + 1..close].join("\n")));
            row = close + 1;
        } else if QUOTE.is_match(line) {
            flush(&mut pending, &mut blocks);
            let end = (row..lines.len()).find(|index| !QUOTE.is_match(lines[*index])).unwrap_or(lines.len());
            let inner: Vec<_> = lines[row..end].iter().map(|line| QUOTE.replace(line, "")).collect();
            blocks.push(Block::Quote(parse(&inner.join("\n"))));
            row = end;
        } else if let Some(heading) = HEADING.captures(line) {
            flush(&mut pending, &mut blocks);
            blocks.push(Block::Heading { level: heading[1].len(), nodes: parse_inline(heading[2].trim()) });
            row += 1;
        } else if let Some(item) = LIST.captures(line) {
            flush(&mut pending, &mut blocks);
            let number = item.get(2).map(|number| number.as_str());
            let ordered = number.is_some();
            let start = number.and_then(|number| number.parse().ok()).unwrap_or(1);
            let mut items = Vec::new();
            while let Some(next) = lines.get(row).and_then(|line| LIST.captures(line)).filter(|next| next.get(2).is_some() == ordered) {
                items.push(parse_inline(&next[3]));
                row += 1;
            }
            blocks.push(Block::List { ordered, start, items });
        } else {
            pending.push(line);
            row += 1;
        }
    }
    flush(&mut pending, &mut blocks);
    blocks
}

#[cfg(test)]
mod tests {
    use super::*;

    fn text(value: &str) -> Node {
        Node::Text(value.into())
    }

    #[test]
    fn wraps_only_where_the_web_does() {
        assert_eq!(parse_inline("a *b* c"), [text("a "), Node::Em(vec![text("b")]), text(" c")]);
        assert_eq!(parse_inline("***x***"), [Node::Strong(vec![Node::Em(vec![text("x")])])]);
        assert_eq!(parse_inline("snake_case_name"), [text("snake_case_name")]);
        assert_eq!(parse_inline("2 * 3 * 4"), [text("2 * 3 * 4")]);
        assert_eq!(parse_inline("~x~ ||y||"), [text("~x~ "), Node::Spoiler(vec![text("y")])]);
        assert_eq!(parse_inline(r"\*x\*"), [text("*x*")]);
        assert_eq!(parse_inline("`` a`b ``"), [Node::Code("a`b".into())]);
        assert_eq!(parse_inline("*a `*` b*"), [Node::Em(vec![text("a "), Node::Code("*".into()), text(" b")])]);
    }

    #[test]
    fn splits_blocks() {
        let blocks = parse("hi\n> a\n> b\n3. x\n4) y\n- z\n# T\n```rs\nlet *a*\n```\n```open");
        assert_eq!(
            blocks,
            [
                Block::Inline(vec![text("hi")]),
                Block::Quote(vec![Block::Inline(vec![text("a\nb")])]),
                Block::List { ordered: true, start: 3, items: vec![vec![text("x")], vec![text("y")]] },
                Block::List { ordered: false, start: 1, items: vec![vec![text("z")]] },
                Block::Heading { level: 1, nodes: vec![text("T")] },
                Block::Fence("let *a*".into()),
                Block::Inline(vec![text("```open")]),
            ]
        );
    }
}
