import { confettiKinds, drawConfettiPiece } from "./confetti-art";

type Piece = {
  kind: number;
  x: number;
  y: number;
  vx: number;
  vy: number;
  turn: number;
  spin: number;
  flip: number;
  flutter: number;
  scale: number;
  age: number;
  life: number;
  drag: number;
  fall: number;
};

const LIKE_REACH = 150;

/** Throws confetti from a point of the page. Each throw has a canvas of its own that goes when it's over. */
export function throwConfetti(x: number, y: number, size: "like" | "midnight") {
  if (document.hidden || matchMedia("(prefers-reduced-motion: reduce)").matches)
    return;
  const like = size === "like";
  // A like only needs the pixels around its button.
  const left = like ? x - LIKE_REACH : 0;
  const top = like ? y - LIKE_REACH : 0;
  const width = like ? LIKE_REACH * 2 : innerWidth;
  const height = like ? LIKE_REACH * 2 : innerHeight;
  const ratio = Math.min(like ? 2 : 1.5, devicePixelRatio);
  const canvas = document.createElement("canvas");
  canvas.setAttribute("aria-hidden", "true");
  canvas.dataset.newYearConfetti = size;
  canvas.width = Math.round(width * ratio);
  canvas.height = Math.round(height * ratio);
  canvas.style.cssText = `position:fixed;left:${left}px;top:${top}px;width:${width}px;height:${height}px;pointer-events:none;z-index:90`;
  const context = canvas.getContext("2d");
  if (!context) return;

  const first = Math.floor(Math.random() * confettiKinds);
  const count = like ? 13 : 130;
  let pieces = Array.from({ length: count }, (_, index): Piece => {
    const angle = (index / count) * Math.PI * 2 + Math.random() * 0.5;
    const speed = like ? 90 + Math.random() * 90 : 160 + Math.random() * 900;
    return {
      kind: first + index,
      x: x - left,
      y: y - top,
      vx: Math.cos(angle) * speed,
      vy: Math.sin(angle) * speed - (like ? 45 : 330),
      turn: Math.random() * 7,
      spin: (Math.random() - 0.5) * (like ? 6 : 9),
      flip: Math.random() * 7,
      flutter: 3 + Math.random() * 5,
      scale: like ? 0.5 + Math.random() * 0.25 : 0.9 + Math.random() * 0.7,
      age: 0,
      life: like ? 0.8 + Math.random() * 0.5 : 3 + Math.random() * 2,
      drag: like ? 3.2 : 1.7,
      fall: like ? 190 : 420,
    };
  });
  document.body.append(canvas);
  let last = performance.now();
  const frame = (time: number) => {
    const seconds = Math.min(0.04, Math.max(0, time - last) / 1000);
    last = time;
    context.setTransform(ratio, 0, 0, ratio, 0, 0);
    context.clearRect(0, 0, width, height);
    pieces = pieces.filter(
      (piece) => piece.age < piece.life && piece.y < height + 30,
    );
    if (pieces.length === 0) return canvas.remove();
    for (const piece of pieces) {
      piece.age += seconds;
      const slow = Math.exp(-piece.drag * seconds);
      piece.vx *= slow;
      piece.vy = piece.vy * slow + piece.fall * seconds;
      piece.x +=
        (piece.vx + Math.sin(piece.age * 5 + piece.flip) * 14 * piece.scale) *
        seconds;
      piece.y += piece.vy * seconds;
      piece.turn += piece.spin * seconds;
      context.globalAlpha = Math.max(
        0,
        Math.min(1, (piece.life - piece.age) / 0.35),
      );
      const grown = piece.scale * Math.min(1, 0.3 + piece.age * 7);
      drawConfettiPiece(
        context,
        piece.kind,
        piece.x,
        piece.y,
        grown,
        piece.turn,
        Math.cos(piece.flip + piece.age * piece.flutter) * 0.75 + 0.25,
      );
    }
    requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
}
