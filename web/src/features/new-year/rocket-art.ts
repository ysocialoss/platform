// Rockets, trails and explosions. Everything is a function of time, so nothing is simulated or stored.
// What looks the same in every frame is drawn once and kept as a picture.
import { ink, star } from "./confetti-art";
import { explosionSeconds } from "./show-plan";
import type { Rocket, ShowRocket } from "./store";

export const defaultRocket: Rocket = {
  length: "medium",
  shape: "classic",
  color: "gold",
  trail: "sparks",
};

type Palette = { a: string; b: string; c: string; dark: string };
export const palettes: Record<Rocket["color"], Palette> = {
  gold: { a: ink.gold, b: ink.coral, c: ink.pink, dark: ink.amber },
  green: { a: ink.green, b: ink.snow, c: ink.gold, dark: ink.forest },
  coral: { a: ink.coral, b: ink.spark, c: ink.snow, dark: ink.brick },
  pink: { a: ink.pink, b: ink.snow, c: ink.coral, dark: "#E5748C" },
  white: { a: ink.snow, b: ink.green, c: ink.coral, dark: ink.mist },
  forest: { a: "#138A49", b: ink.gold, c: ink.pink, dark: ink.forest },
};
const heights = { short: 38, medium: 58, long: 84 };
type C = CanvasRenderingContext2D;
const rand = (n: number) => {
  const v = Math.sin(n * 127.1 + 11.7) * 43758.5453;
  return v - Math.floor(v);
};

export const rocketHeight = (r: Rocket) =>
  heights[r.length] + (r.shape === "hat" ? 22 : 24);

function bodyPath(shape: Rocket["shape"], h: number) {
  const p = new Path2D();
  if (shape === "hat") {
    p.moveTo(-19, 0);
    p.quadraticCurveTo(0, 5, 19, 0);
    p.lineTo(3, -h - 14);
    p.quadraticCurveTo(0, -h - 18, -3, -h - 14);
  } else if (shape === "bulb") {
    const w = 21;
    p.moveTo(-9, 0);
    p.bezierCurveTo(-w - 5, -h * 0.35, -w, -h * 0.95, 0, -h - 16);
    p.bezierCurveTo(w, -h * 0.95, w + 5, -h * 0.35, 9, 0);
  } else if (shape === "bottle") p.roundRect(-10, -h, 20, h, 3);
  else {
    p.moveTo(-10, 0);
    p.bezierCurveTo(-14, -h * 0.3, -14, -h * 0.7, -12, -h);
    p.lineTo(12, -h);
    p.bezierCurveTo(14, -h * 0.7, 14, -h * 0.3, 10, 0);
  }
  p.closePath();
  return p;
}

/** The rocket without its flame, standing on 0, 0. */
function drawBody(c: C, r: Rocket) {
  const h = heights[r.length];
  const p = palettes[r.color];
  c.save();
  if (r.shape === "bottle") {
    c.fillStyle = ink.amber;
    c.fillRect(3, -h * 0.6, 3.4, h * 0.6 + 30 + h * 0.35);
  }
  if (r.shape === "classic" || r.shape === "bulb") {
    const out = r.shape === "bulb" ? 19 : 22,
      up = r.shape === "bulb" ? 20 : 24;
    for (const s of [-1, 1]) {
      c.beginPath();
      c.moveTo(s * 9, -up);
      c.quadraticCurveTo(s * out, -up * 0.6, s * out, 7);
      c.quadraticCurveTo(s * 13, 0, s * 8, -1);
      c.closePath();
      c.fillStyle = p.c;
      c.fill();
      if (s > 0) {
        c.fillStyle = "rgb(0 0 0 / .14)";
        c.fill();
      }
    }
  }
  const body = bodyPath(r.shape, h);
  c.save();
  c.clip(body);
  c.fillStyle = p.a;
  c.fillRect(-32, -h - 24, 64, h + 34);
  c.strokeStyle = p.b;
  c.lineWidth = 9;
  for (let band = 10; band < h + 12; band += 21) {
    c.beginPath();
    c.moveTo(-30, -band - 5);
    c.quadraticCurveTo(0, -band + 7, 30, -band - 5);
    c.stroke();
  }
  if (r.shape === "hat" || r.shape === "bulb") {
    c.fillStyle = ink.snow;
    for (let i = 0; i < h / 13; i++) {
      c.beginPath();
      c.arc((i % 2 ? 6 : -4) * (1 - i / (h / 8)), -12 - i * 14, 2.3, 0, 7);
      c.fill();
    }
  }
  c.fillStyle = "rgb(0 0 0 / .13)";
  c.fillRect(4, -h - 24, 32, h + 34);
  c.restore();
  // The hat's soft highlight.
  c.strokeStyle = "rgb(255 255 255 / .55)";
  c.lineWidth = 3.2;
  c.lineCap = "round";
  c.beginPath();
  if (r.shape === "hat") {
    c.moveTo(-10, -10);
    c.lineTo(-4, -h * 0.72);
  } else if (r.shape === "bulb") {
    c.moveTo(-11, -h * 0.3);
    c.quadraticCurveTo(-13, -h * 0.55, -9, -h * 0.75);
  } else {
    c.moveTo(-6.5, -8);
    c.lineTo(-6.5, -h + 8);
  }
  c.stroke();
  if (r.shape === "classic" || r.shape === "bottle") {
    const w = r.shape === "bottle" ? 16 : 12.2,
      n = r.shape === "bottle" ? 25 : 24;
    const nose = new Path2D();
    nose.moveTo(-w, -h + 0.5);
    if (r.shape === "bottle") {
      nose.lineTo(-1.5, -h - n);
      nose.quadraticCurveTo(0, -h - n - 2, 1.5, -h - n);
      nose.lineTo(w, -h + 0.5);
    } else {
      nose.quadraticCurveTo(-w + 1, -h - n * 0.65, 0, -h - n);
      nose.quadraticCurveTo(w - 1, -h - n * 0.65, w, -h + 0.5);
    }
    nose.closePath();
    c.fillStyle = p.c;
    c.fill(nose);
    c.save();
    c.clip(nose);
    c.fillStyle = "rgb(0 0 0 / .13)";
    c.fillRect(4, -h - 30, 20, 34);
    c.restore();
  }
  if (r.shape === "hat" || r.shape === "bottle") {
    // Scalloped trim, as on the wordmark's hat.
    const reach = r.shape === "hat" ? 19 : 10,
      at = r.shape === "hat" ? 0 : -h;
    c.fillStyle = r.color === "white" ? ink.mist : ink.snow;
    const n = r.shape === "hat" ? 8 : 6;
    for (let i = 0; i <= n; i++) {
      const k = (i / n) * 2 - 1;
      c.beginPath();
      c.arc(
        k * (reach + (r.shape === "hat" ? 0 : 4)),
        at + (1 - k * k) * (r.shape === "hat" ? 2.5 : 1),
        r.shape === "hat" ? 4 : 2.8,
        0,
        7,
      );
      c.fill();
    }
  }
  if (r.shape === "hat") {
    c.fillStyle = p.c;
    for (let i = 0; i < 9; i++) {
      const a = (i / 9) * 6.283;
      c.beginPath();
      c.arc(Math.cos(a) * 5.4, -h - 18 + Math.sin(a) * 5.4, 2.6, 0, 7);
      c.fill();
    }
    c.beginPath();
    c.arc(0, -h - 18, 6, 0, 7);
    c.fill();
    c.fillStyle = "rgb(255 255 255 / .7)";
    c.beginPath();
    c.arc(-2, -h - 20, 1.7, 0, 7);
    c.fill();
  }
  c.restore();
}

// Room around the body for fins, the pompom and the bottle rocket's stick.
const HALF = 34;
const ABOVE = 30;
const BELOW = 62;

/** Draws the still rocket: x, y is the middle of its bottom edge. */
export function drawStillRocket(
  c: C,
  rocket: Rocket,
  x: number,
  y: number,
  scale: number,
  tilt = 0,
  flame = false,
) {
  c.save();
  c.translate(x, y);
  c.rotate(tilt);
  c.scale(scale, scale);
  if (flame) drawFlame(c, 0);
  drawBody(c, rocket);
  c.restore();
}

function drawFlame(c: C, t: number) {
  const reach = 15 + Math.sin(t * 31) * 3 + Math.sin(t * 47) * 2;
  for (const [w, l, fill] of [
    [7, reach + 5, ink.coral],
    [5, reach - 1, ink.spark],
    [2.6, reach - 7, "#fff"],
  ] as const) {
    c.beginPath();
    c.moveTo(-w, -1);
    c.quadraticCurveTo(-w * 0.9, l * 0.55, 0, l);
    c.quadraticCurveTo(w * 0.9, l * 0.55, w, -1);
    c.fillStyle = fill;
    c.fill();
  }
}

export type RocketPicture = { canvas: HTMLCanvasElement; height: number };

/** Draws the body once, sharp up to `size` canvas pixels per unit. */
export function paintRocket(rocket: Rocket, size: number): RocketPicture {
  const height = heights[rocket.length];
  const canvas = document.createElement("canvas");
  canvas.width = Math.ceil(HALF * 2 * size);
  canvas.height = Math.ceil((ABOVE + height + BELOW) * size);
  const c = canvas.getContext("2d");
  if (c) {
    c.setTransform(size, 0, 0, size, HALF * size, (ABOVE + height) * size);
    drawBody(c, rocket);
  }
  return { canvas, height };
}

export function drawRocket(
  c: C,
  picture: RocketPicture,
  x: number,
  y: number,
  scale: number,
  t: number,
  tilt: number,
) {
  c.save();
  c.translate(x, y);
  c.rotate(tilt);
  c.scale(scale, scale);
  drawFlame(c, t);
  c.drawImage(
    picture.canvas,
    -HALF,
    -picture.height - ABOVE,
    HALF * 2,
    ABOVE + picture.height + BELOW,
  );
  c.restore();
}

const SPRITE = 64;
const sprites = new Map<string, HTMLCanvasElement>();

/** A star, or a glowing dot that takes up the middle fifth of its picture. */
function sprite(kind: "star" | "dot", color: string) {
  const key = kind + color;
  let canvas = sprites.get(key);
  if (canvas) return canvas;
  canvas = document.createElement("canvas");
  canvas.width = canvas.height = SPRITE;
  const c = canvas.getContext("2d");
  if (c) {
    c.translate(SPRITE / 2, SPRITE / 2);
    if (kind === "star") star(c, 0, 0, SPRITE / 2, color);
    else {
      for (const [radius, alpha] of [
        [0.5, 0.1],
        [0.34, 0.12],
        [0.2, 1],
      ]) {
        c.globalAlpha = alpha;
        c.fillStyle = color;
        c.beginPath();
        c.arc(0, 0, SPRITE * radius, 0, Math.PI * 2);
        c.fill();
      }
    }
  }
  sprites.set(key, canvas);
  return canvas;
}
const stamp = (
  c: C,
  picture: HTMLCanvasElement,
  x: number,
  y: number,
  radius: number,
) => c.drawImage(picture, x - radius, y - radius, radius * 2, radius * 2);

/** A soft light in one color that fades out towards its edge. */
export function paintGlow(color: string) {
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = 128;
  const c = canvas.getContext("2d");
  if (c) {
    const light = c.createRadialGradient(64, 64, 0, 64, 64, 64);
    light.addColorStop(0, color);
    light.addColorStop(1, `${color}00`);
    c.fillStyle = light;
    c.fillRect(0, 0, 128, 128);
  }
  return canvas;
}

/** Falls away below x, y for `reach` units. `density` thins it out when many are in the air. */
export function drawTrail(
  c: C,
  rocket: Rocket,
  x: number,
  y: number,
  scale: number,
  t: number,
  reach: number,
  strength = 1,
  density = 1,
) {
  const p = palettes[rocket.color];
  const base = c.globalAlpha * strength;
  c.save();
  c.translate(x, y);
  c.scale(scale, scale);
  if (rocket.trail === "ribbon") {
    const steps = 30;
    for (const side of [0, Math.PI]) {
      const at = (k: number) =>
        Math.sin(k * reach * 0.045 - t * 5 + side) * (4 + k * 15);
      for (let step = 0; step < steps; step++) {
        const k = step / steps;
        const next = k + 1.25 / steps;
        const twist = Math.cos(k * reach * 0.045 - t * 5 + side);
        c.globalAlpha = base * (1 - k) ** 0.8;
        c.strokeStyle = twist > 0 ? (side ? p.b : p.a) : side ? p.c : p.dark;
        c.lineWidth = (1.4 + Math.abs(twist) * 4.6) * (1 - k * 0.5);
        c.beginPath();
        c.moveTo(at(k), 14 + k * reach);
        c.lineTo(at(next), 14 + next * reach);
        c.stroke();
      }
    }
    c.restore();
    return;
  }
  const count = Math.round(
    (rocket.trail === "sparks" ? 48 : rocket.trail === "stars" ? 20 : 18) *
      density,
  );
  const tones = [p.a, p.b, p.c, ink.spark];
  for (let index = 0; index < count; index++) {
    const k = (rand(index) + t * (0.75 + rand(index + 50) * 0.35)) % 1;
    const px =
      (rand(index + 99) - 0.5) * 2 * (4 + k * 22) +
      Math.sin(t * 3 + index) * 2 * k;
    const py = 14 + k * reach;
    const tone = tones[index % 4];
    c.globalAlpha = base * (1 - k) * Math.min(1, k * 14);
    if (rocket.trail === "stars") {
      stamp(
        c,
        sprite("star", tone),
        px,
        py,
        (4 + rand(index + 7) * 5) * (0.65 + 0.35 * Math.sin(t * 9 + index * 2)),
      );
    } else if (rocket.trail === "bubbles") {
      c.beginPath();
      c.arc(px, py, 2.4 + k * 6.5 * (0.5 + rand(index + 3)), 0, Math.PI * 2);
      if (index % 3) {
        c.strokeStyle = tone;
        c.lineWidth = 1.5;
        c.stroke();
      } else {
        c.fillStyle = tone;
        c.fill();
      }
    } else {
      const width = 1.2 + rand(index + 5) * 1.6;
      c.fillStyle = index % 3 ? ink.spark : tone;
      c.fillRect(px - width / 2, py, width, 5 + rand(index) * 9);
    }
  }
  c.restore();
}

type Dot = { x: number; y: number; tone: 0 | 1 | 2 | 3; size: number };
const line = (
  x1: number,
  y1: number,
  x2: number,
  y2: number,
  n: number,
  tone: Dot["tone"],
  size = 1,
): Dot[] =>
  Array.from({ length: n }, (_, i) => {
    const k = n === 1 ? 0 : i / (n - 1);
    return { x: x1 + (x2 - x1) * k, y: y1 + (y2 - y1) * k, tone, size };
  });
const arc = (
  cx: number,
  cy: number,
  rx: number,
  ry: number,
  from: number,
  to: number,
  n: number,
  tone: Dot["tone"],
  size = 1,
): Dot[] =>
  Array.from({ length: n }, (_, i) => {
    const a = from + ((to - from) * i) / (n - 1);
    return { x: cx + Math.cos(a) * rx, y: cy + Math.sin(a) * ry, tone, size };
  });
const heart = (k: number, n: number, tone: Dot["tone"]): Dot[] =>
  Array.from({ length: n }, (_, i) => {
    const a = (i / n) * Math.PI * 2;
    return {
      x: (k * 16 * Math.sin(a) ** 3) / 17,
      y:
        (-k *
          (13 * Math.cos(a) -
            5 * Math.cos(2 * a) -
            2 * Math.cos(3 * a) -
            Math.cos(4 * a))) /
        17,
      tone,
      size: 1,
    };
  });
const dots: Record<ShowRocket["explosion"], Dot[]> = {
  burst: [
    [14, 0.38],
    [26, 0.7],
    [40, 1],
  ].flatMap(([n, r], ring) =>
    Array.from({ length: n }, (_, i) => {
      const a = ((i + rand(i + ring * 90) * 0.5) / n) * Math.PI * 2,
        d = r * (0.9 + rand(i + ring * 40) * 0.2);
      return {
        x: Math.cos(a) * d,
        y: Math.sin(a) * d,
        tone: ((i + ring) % 4) as Dot["tone"],
        size: 1,
      };
    }),
  ),
  willow: Array.from({ length: 46 }, (_, i) => {
    const a = -Math.PI / 2 + (rand(i) - 0.5) * Math.PI * 1.5,
      d = 0.35 + rand(i + 60) * 0.65;
    return {
      x: Math.cos(a) * d,
      y: Math.sin(a) * d * 0.85,
      tone: (i % 5 ? 3 : 0) as Dot["tone"],
      size: 0.9,
    };
  }),
  heart: [...heart(1, 46, 0), ...heart(0.62, 26, 1), ...heart(0.28, 10, 2)],
  cat: [
    ...arc(0, 0.12, 0.86, 0.72, -0.62, Math.PI + 0.62, 44, 0),
    ...arc(0, 0.12, 0.86, 0.72, -Math.PI / 2 - 0.42, -Math.PI / 2 + 0.42, 9, 0),
    ...line(-0.7, -0.32, -0.66, -0.98, 8, 0),
    ...line(-0.6, -0.9, -0.32, -0.56, 6, 0),
    ...line(0.7, -0.32, 0.66, -0.98, 8, 0),
    ...line(0.6, -0.9, 0.32, -0.56, 6, 0),
    { x: -0.34, y: 0.02, tone: 3, size: 2.6 },
    { x: 0.34, y: 0.02, tone: 3, size: 2.6 },
    { x: 0, y: 0.27, tone: 2, size: 2 },
    ...arc(-0.13, 0.36, 0.13, 0.11, 0, Math.PI, 5, 1, 0.8),
    ...arc(0.13, 0.36, 0.13, 0.11, 0, Math.PI, 5, 1, 0.8),
    ...[-0.12, 0.02, 0.16].flatMap((dy) => [
      ...line(-0.55, 0.28 + dy * 0.5, -1.2, 0.22 + dy * 1.5, 6, 1, 0.7),
      ...line(0.55, 0.28 + dy * 0.5, 1.2, 0.22 + dy * 1.5, 6, 1, 0.7),
    ]),
  ],
};

export function drawExplosion(
  c: C,
  shape: ShowRocket["explosion"],
  color: Rocket["color"],
  x: number,
  y: number,
  radius: number,
  age: number,
) {
  const total = explosionSeconds[shape];
  if (age < 0 || age > total) return;
  const p = palettes[color];
  const tones = [p.a, p.b, p.c, ink.spark];
  const figure = shape === "heart" || shape === "cat";
  const reach = (time: number) =>
    1 - Math.exp(-(figure ? 4.2 : 3) * Math.max(0, time));
  const drop = (time: number) =>
    shape === "willow"
      ? 0.2 * time * time
      : figure
        ? 0.05 * Math.max(0, time - 1.7) ** 2
        : 0.07 * time * time;
  const flash = 1 - age / 0.35;
  if (flash > 0) {
    c.globalAlpha = flash * 0.85;
    stamp(c, white(), x, y, radius * 0.8);
  }

  const size = Math.max(1.5, radius * 0.019);
  const tail = figure
    ? 0.16 * Math.exp(-age * 1.5)
    : shape === "willow"
      ? 0.75
      : 0.26;
  const visible = Math.min(1, (total * 0.92 - age) / (total * 0.35));
  // One stroke per color and piece of tail, instead of one for each dot.
  if (visible > 0 && tail * radius > 4) {
    c.lineCap = "round";
    c.lineWidth = size * 0.9;
    for (let piece = 0; piece < 3; piece++) {
      const [from, to] = [
        age - (tail * piece) / 3,
        age - (tail * (piece + 1)) / 3,
      ];
      const [out, back, down, up] = [
        reach(from),
        reach(to),
        drop(Math.max(0, from)),
        drop(Math.max(0, to)),
      ];
      c.globalAlpha = visible * 0.5 * (1 - piece / 3.5);
      tones.forEach((tone, index) => {
        c.beginPath();
        for (const dot of dots[shape]) {
          if (dot.tone !== index) continue;
          c.moveTo(x + dot.x * out * radius, y + (dot.y * out + down) * radius);
          c.lineTo(x + dot.x * back * radius, y + (dot.y * back + up) * radius);
        }
        c.strokeStyle = tone;
        c.stroke();
      });
    }
  }

  const [out, down] = [reach(age), drop(age)];
  const scatter = figure ? Math.max(0, age - 2) * 0.2 : 0;
  dots[shape].forEach((dot, index) => {
    const end = total * (0.82 + rand(index + 5) * 0.18);
    const fade = Math.min(1, (end - age) / (total * 0.35));
    if (fade <= 0) return;
    c.globalAlpha =
      fade *
      (age > total * 0.55 ? 0.55 + 0.45 * Math.sin(age * 26 + index * 1.7) : 1);
    const dotX = x + (dot.x * out + (rand(index) - 0.5) * scatter) * radius;
    const dotY = y + (dot.y * out + down) * radius;
    if (index % 4 === 0 && !figure)
      stamp(
        c,
        sprite("star", tones[dot.tone]),
        dotX,
        dotY,
        size * dot.size * 2.8,
      );
    else
      stamp(
        c,
        sprite("dot", tones[dot.tone]),
        dotX,
        dotY,
        size * dot.size * 2.5,
      );
  });
  c.globalAlpha = 1;
}

let whiteGlow: HTMLCanvasElement | undefined;
const white = () => (whiteGlow ??= paintGlow("#ffffff"));

/** Matches the canvas to its size on the page and clears it. */
export function fitCanvas(canvas: HTMLCanvasElement, most = 2) {
  const ratio = Math.min(most, devicePixelRatio);
  const w = canvas.clientWidth;
  const h = canvas.clientHeight;
  if (
    canvas.width !== Math.round(w * ratio) ||
    canvas.height !== Math.round(h * ratio)
  ) {
    canvas.width = Math.round(w * ratio);
    canvas.height = Math.round(h * ratio);
  }
  const c = canvas.getContext("2d")!;
  c.setTransform(ratio, 0, 0, ratio, 0, 0);
  c.clearRect(0, 0, w, h);
  return { c, w, h, ratio };
}
