"""Draws the rotated stickers of the login page (`web/src/features/auth/auth-page.css`) as SVG.

GPUI can't rotate elements or outline text, so this bakes both in. Needs fonttools:
    python scripts/stickers.py
"""
import re
from pathlib import Path

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

root = Path(__file__).resolve().parent.parent
out = root / "assets/login"
public = root.parent / "web/public"
font = TTFont(root / "assets/fonts/SourceSans3-900.ttf")
glyphs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm


def text(value, size, spacing, x=0.0, baseline=0.0):
    """The outline of `value` and where it ends."""
    scale, parts = size / upm, []
    for character in value:
        name = cmap[ord(character)]
        pen = SVGPathPen(glyphs, ntos=lambda n: f"{n:.2f}".rstrip("0").rstrip("."))
        glyphs[name].draw(TransformPen(pen, (scale, 0, 0, -scale, x, baseline)))
        parts.append(pen.getCommands())
        x += glyphs[name].width * scale + spacing * size
    return "".join(parts), x


def tag(name, value, size, fill, ink, pad_x, pad_y, cut, radius, corner, angle):
    path, end = text(value, size, -0.02)
    width, height = end + 2 * pad_x + 2 * cut, size * 0.95 + 2 * pad_y + 2 * cut
    outline, _ = text(value, size, -0.02, pad_x + cut, cut + pad_y + size * 0.72)

    def box(inset, r, c):
        w, h, i = width - inset, height - inset, inset
        return (f"M{i + r},{i}H{w - r}Q{w},{i} {w},{i + r}V{h - r}Q{w},{h} {w - r},{h}"
                f"H{i + c}Q{i},{h} {i},{h - c}V{i + r}Q{i},{i} {i + r},{i}Z")

    room = 14
    w, h = width + 2 * room, height + 2 * room
    (out / f"{name}.svg").write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{w:.1f}" height="{h:.1f}" viewBox="0 0 {w:.1f} {h:.1f}">'
        f'<g transform="rotate({angle} {w / 2:.1f} {h / 2:.1f}) translate({room} {room})">'
        f'<path transform="translate(0 3)" fill="#000" fill-opacity=".18" d="{box(-1, radius + 1, corner + 1)}"/>'
        f'<path transform="translate(0 2)" fill="#c9c9c4" d="{box(0, radius, corner)}"/>'
        f'<path fill="#fff" d="{box(0, radius, corner)}"/>'
        f'<path fill="{fill}" d="{box(cut, radius - cut, max(corner - cut, 1))}"/>'
        f'<path fill="{ink}" d="{outline}"/></g></svg>\n'
    )


sky = dict(size=16, fill="#73c4ff", ink="#08263a", pad_x=13.6, pad_y=8.8, cut=3, radius=19.2, corner=4.8, angle=8)
tag("say-why", "say why", **sky)
tag("staging", "staging", **sky)
tag("last-used", "Last used", 13.12, "#fff", "#121212", 9.6, 5.6, 3, 9.6, 9.6, 7)

# The echo behind the card, one colour so it can be tinted.
size, paths = 141, []
for row, line in enumerate(["say why", "your feed your rules", "say why", "built with you"]):
    whole, end = text(f"{line} " * 9, size, -0.04, 0, row * (size * 0.9 + 3.2) + size * 0.75)
    paths.append(f'<path transform="translate({-0.18 * end if row % 2 else 0:.1f} 0)" d="{whole}"/>')
width, height = 2560, 1600
(out / "echo.svg").write_text(
    f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}">'
    f'<g transform="translate({width / 2} {height / 2}) rotate(-8) scale(1.25) translate({-width / 2} {-(4 * size * 0.9) / 2:.1f})">'
    + "".join(paths) + "</g></svg>\n"
)

# The hat: a white cut-out behind the green hat, tilted.
inner = lambda name: re.sub(r"^.*?<svg[^>]*>|</svg>\s*$", "", re.sub(r' fill="[^"]*"', '', (public / f"share/{name}.svg").read_text()), flags=re.S)
(out / "hat.svg").write_text(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="98 -14 144.6 112" width="144.6" height="112">'
    '<g transform="rotate(-18 170.3 41.2)">'
    f'<g transform="translate(0 4.5)" fill="#c9c9c4">{inner("hat-outline")}</g>'
    f'<g transform="translate(0 3)" fill="#e6e6e3">{inner("hat-outline")}</g>'
    f'<g fill="#fff">{inner("hat-outline")}</g><g fill="#16db65">{inner("hat")}</g></g></svg>\n'
)
santa = (public / "santa-hat.svg").read_text()
santa = re.sub(r"<svg[^>]*>", '<svg viewBox="30 -3 82 68" width="82" height="68" fill="none" xmlns="http://www.w3.org/2000/svg"><g transform="rotate(10 71 31)">', santa, count=1)
(root / "assets/santa-hat.svg").write_text(santa.replace("</svg>", "</g></svg>"))
