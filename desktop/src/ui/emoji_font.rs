//! Lets the text engine use the system's coloured emoji on Linux.
//!
//! It only accepts fonts that have a letter "m", which emoji fonts don't, and otherwise falls back to
//! plain outlines from whichever text font has some. So the emoji font gets an "m" of its own here.

use std::borrow::Cow;
use std::process::Command;

const CMAP: &[u8; 4] = b"cmap";
const LETTER: u32 = 'm' as u32;

fn u16_at(data: &[u8], at: usize) -> Option<usize> {
    Some(u16::from_be_bytes(data.get(at..at + 2)?.try_into().ok()?).into())
}

fn u32_at(data: &[u8], at: usize) -> Option<u32> {
    Some(u32::from_be_bytes(data.get(at..at + 4)?.try_into().ok()?))
}

/// The same font, in which "m" is some glyph.
fn with_letter(mut font: Vec<u8>) -> Option<Vec<u8>> {
    let record = (0..u16_at(&font, 4)?).map(|index| 12 + index * 16).find(|at| font.get(*at..at + 4) == Some(CMAP))?;
    let table = u32_at(&font, record + 8)? as usize;
    let maps = (0..u16_at(&font, table + 2)?).map(|index| table + 4 + index * 8);
    let subtables: Vec<_> = maps.filter_map(|at| Some((font.get(at..at + 4)?.to_vec(), table + u32_at(&font, at + 4)? as usize))).collect();
    let format = |wanted: usize| subtables.iter().find(|(_, at)| u16_at(&font, *at) == Some(wanted));
    let (full, variations) = (format(12)?, format(14));

    let count = u32_at(&font, full.1 + 12)? as usize;
    let mut groups: Vec<[u32; 3]> = (0..count)
        .map(|index| full.1 + 16 + index * 12)
        .map(|at| Some([u32_at(&font, at)?, u32_at(&font, at + 4)?, u32_at(&font, at + 8)?]))
        .collect::<Option<_>>()?;
    if groups.iter().any(|[first, last, _]| (*first..=*last).contains(&LETTER)) {
        return Some(font);
    }
    let glyph = groups.first()?[2];
    groups.insert(groups.partition_point(|[first, ..]| *first < LETTER), [LETTER, LETTER, glyph]);

    let variations = variations.and_then(|(_, at)| font.get(*at..at + u32_at(&font, at + 2)? as usize)).map(<[u8]>::to_vec);
    let mut map = Vec::new();
    map.extend_from_slice(&0u16.to_be_bytes());
    map.extend_from_slice(&(if variations.is_some() { 2u16 } else { 1 }).to_be_bytes());
    let start = if variations.is_some() { 20u32 } else { 12 };
    let length = 16 + groups.len() as u32 * 12;
    if variations.is_some() {
        map.extend_from_slice(&[0, 0, 0, 5]);
        map.extend_from_slice(&(start + length).to_be_bytes());
    }
    map.extend_from_slice(&[0, 3, 0, 10]);
    map.extend_from_slice(&start.to_be_bytes());
    map.extend_from_slice(&[0, 12, 0, 0]);
    for value in [length, 0, groups.len() as u32].into_iter().chain(groups.into_iter().flatten()) {
        map.extend_from_slice(&value.to_be_bytes());
    }
    map.extend(variations.into_iter().flatten());

    font.resize(font.len().next_multiple_of(4), 0);
    let place = (font.len() as u32).to_be_bytes();
    font[record + 8..record + 12].copy_from_slice(&place);
    font[record + 12..record + 16].copy_from_slice(&(map.len() as u32).to_be_bytes());
    font.extend(map);
    Some(font)
}

/// The system's emoji font and its name.
pub fn load() -> Option<(String, Cow<'static, [u8]>)> {
    let found = Command::new("fc-match").args(["--format=%{file}\n%{family[0]}", "emoji"]).output().ok()?;
    let found = String::from_utf8(found.stdout).ok()?;
    let (path, family) = found.split_once('\n')?;
    Some((family.to_owned(), with_letter(std::fs::read(path).ok()?)?.into()))
}

#[cfg(test)]
mod tests {
    use core::prelude::v1::test;

    use super::*;

    #[test]
    fn adds_a_letter() {
        // One table: a cmap with a single format 12 map of U+1F600 to glyph 7.
        let mut font = vec![0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0];
        font.extend_from_slice(b"cmap\0\0\0\0\0\0\0\x1c\0\0\0\x28");
        font.extend_from_slice(&[0, 0, 0, 1, 0, 3, 0, 10, 0, 0, 0, 12]);
        for value in [0x000c_0000u32, 28, 0, 1, 0x1f600, 0x1f600, 7] {
            font.extend_from_slice(&value.to_be_bytes());
        }
        let font = with_letter(font).unwrap();
        let table = u32_at(&font, 20).unwrap() as usize;
        let map = table + u32_at(&font, table + 8).unwrap() as usize;
        let words: Vec<_> = (0..font[map..].len() / 4).map(|index| u32_at(&font, map + index * 4).unwrap()).collect();
        assert_eq!(words, [0x000c_0000, 40, 0, 2, LETTER, LETTER, 7, 0x1f600, 0x1f600, 7]);
        assert_eq!(with_letter(font.clone()).unwrap(), font);
    }
}
