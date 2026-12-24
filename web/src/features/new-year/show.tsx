import { useCallback, useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { X } from "lucide-react";
import { cn } from "@/lib/utils";
import {
  drawExplosion,
  drawRocket,
  drawTrail,
  fitCanvas,
  paintGlow,
  paintRocket,
  palettes,
  rocketHeight,
} from "./rocket-art";
import { planShow, type Flyer } from "./show-plan";
import { endShow, type ShowCast } from "./store";

const FADE_IN_MS = 1500;
const FADE_OUT_MS = 1200;
// Explosions and long trails are soft, so they don't need every pixel of a dense screen.
const MOST_PIXELS = 3_600_000;
const SLOW_FRAME = 1 / 42;

const ease = (k: number) => 1 - (1 - k) ** 3;
const smooth = (from: number, to: number, value: number) => {
  const k = Math.min(1, Math.max(0, (value - from) / (to - from)));
  return k * k * (3 - 2 * k);
};

const layers = [0.18, 0.4, 0.85];

function Sky({ cast, onEnd }: { cast: ShowCast; onEnd: () => void }) {
  const ref = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const canvas = ref.current;
    if (!canvas) return;
    const [w0, h0] = [canvas.clientWidth, canvas.clientHeight];
    const plan = planShow(cast, w0, h0);
    const calm = matchMedia("(prefers-reduced-motion: reduce)").matches
      ? 0.12
      : 1;
    const density = plan.flyers.length > 16 ? 0.65 : 1;
    let quality = Math.min(
      1.5,
      devicePixelRatio,
      Math.sqrt(MOST_PIXELS / (w0 * h0)),
    );

    const pictures = plan.flyers.map(({ rocket, scale }) =>
      paintRocket(rocket, scale * 1.2 * quality),
    );
    const glows = new Map(
      Object.entries(palettes).map(([color, { a }]) => [color, paintGlow(a)]),
    );
    const stars = layers.map((depth, layer) => ({
      depth,
      dots: Array.from(
        { length: Math.min(110, Math.round((w0 * h0) / 9000 / (layer + 1))) },
        () => [Math.random(), Math.random()],
      ),
    }));
    // Handles are measured once; their outline is what's slow to draw.
    const names = plan.flyers.map(({ handle, own }) =>
      paintName(`@${handle}`, own ? 16 : 13, quality),
    );

    let raf = 0;
    let last = performance.now();
    let time = 0;
    let climbed = 0;
    let average = 1 / 60;
    let done = false;

    const place = (flyer: Flyer, at: number, w: number, h: number) => {
      const k = Math.min(1, Math.max(0, (at - flyer.start) / flyer.travel));
      const below = h + rocketHeight(flyer.rocket) * flyer.scale + 20;
      const idle = smooth(0.5, 1, k);
      return {
        x: (flyer.x * w) / w0 + Math.sin(at * 0.9 + flyer.seed) * 7 * idle,
        y:
          below +
          ((flyer.y * h) / h0 - below) * ease(k) +
          Math.sin(at * 1.3 + flyer.seed * 2) * 8 * idle,
      };
    };

    const draw = (now: number) => {
      raf = requestAnimationFrame(draw);
      const passed = Math.max(0, now - last) / 1000;
      last = now;
      time += Math.min(0.05, passed);
      // Draws fewer pixels on devices that can't keep up.
      if (passed < 0.25) average += (passed - average) * 0.04;
      if (average > SLOW_FRAME && quality > 0.6) {
        quality *= 0.8;
        average = 1 / 60;
      }
      const { c, w, h } = fitCanvas(canvas, quality);

      const seen = smooth(1.4, 4.5, time);
      const climb =
        smooth(plan.ownStart, plan.ownStart + 5, time) *
        (1 - smooth(plan.ownBoom, plan.ownBoom + 2.5, time) * 0.92) *
        calm;
      climbed += Math.min(0.05, passed) * climb * 210;
      c.lineCap = "round";
      c.strokeStyle = "#e9f2ff";
      for (const { depth, dots } of stars) {
        c.globalAlpha = seen * (0.2 + depth * 0.45);
        c.lineWidth = 0.9 + depth * 1.2;
        c.beginPath();
        for (const [starX, starY] of dots) {
          const y = ((starY * (h + 60) + climbed * depth) % (h + 60)) - 30;
          c.moveTo(starX * w, y - climb * depth * 13);
          c.lineTo(starX * w, y + 0.01);
        }
        c.stroke();
      }

      for (const flyer of plan.flyers) {
        const age = time - flyer.boom;
        if (age < 0 || age > 5) continue;
        const { x, y } = place(flyer, flyer.boom, w, h);
        const middle = y - (rocketHeight(flyer.rocket) / 2) * flyer.scale;
        const radius =
          (flyer.own ? 0.29 : 0.21) *
          Math.min(w, h) *
          (0.75 + flyer.scale * 0.35) *
          (w < 600 ? 1.35 : 1);
        const glow = glows.get(flyer.rocket.color);
        if (age < 0.7 && glow) {
          c.globalAlpha = 0.2 * (1 - age / 0.7);
          c.drawImage(
            glow,
            x - radius * 3,
            middle - radius * 3,
            radius * 6,
            radius * 6,
          );
        }
        drawExplosion(
          c,
          flyer.explosion,
          flyer.rocket.color,
          x,
          middle,
          radius,
          age,
        );
      }
      c.globalAlpha = 1;
      plan.flyers.forEach((flyer, index) => {
        if (time < flyer.start || time >= flyer.boom) return;
        const { x, y } = place(flyer, time, w, h);
        const swell = 1 + smooth(flyer.boom - 0.35, flyer.boom, time) * 0.18;
        drawTrail(
          c,
          flyer.rocket,
          x,
          y,
          flyer.scale,
          time + flyer.seed,
          135,
          smooth(flyer.start, flyer.start + 0.6, time),
          density,
        );
        drawRocket(
          c,
          pictures[index],
          x,
          y,
          flyer.scale * swell,
          time + flyer.seed,
          Math.cos(time * 0.9 + flyer.seed) * 0.04,
        );
      });
      plan.flyers.forEach((flyer, index) => {
        const shown =
          smooth(flyer.label, flyer.label + 0.9, time) *
          (1 - smooth(flyer.label + 4.6, flyer.label + 5.8, time));
        if (!shown || time >= flyer.boom) return;
        const { x, y } = place(flyer, time, w, h);
        const name = names[index];
        const left = Math.min(w - name.w, Math.max(0, x - name.w / 2));
        const top = Math.min(
          h - name.h - 4,
          y + 26 * flyer.scale + 5 + (1 - shown) * 6,
        );
        c.globalAlpha = shown;
        c.drawImage(name.canvas, left, top, name.w, name.h);
      });
      c.globalAlpha = 1;
      if (time >= plan.end && !done) {
        done = true;
        onEnd();
      }
    };
    raf = requestAnimationFrame(draw);
    return () => cancelAnimationFrame(raf);
  }, [cast, onEnd]);
  return (
    <canvas
      ref={ref}
      aria-hidden="true"
      className="absolute inset-0 size-full"
    />
  );
}

function paintName(text: string, size: number, quality: number) {
  const canvas = document.createElement("canvas");
  const c = canvas.getContext("2d")!;
  const font = `600 ${size}px "Inter Variable", sans-serif`;
  const sharp = Math.max(2, quality);
  c.font = font;
  const w = Math.ceil(c.measureText(text).width) + 12;
  const h = size + 12;
  canvas.width = w * sharp;
  canvas.height = h * sharp;
  c.scale(sharp, sharp);
  c.font = font;
  c.textAlign = "center";
  c.textBaseline = "middle";
  c.lineJoin = "round";
  c.lineWidth = 4;
  c.strokeStyle = "rgb(8 13 24 / .75)";
  c.fillStyle = "#fff";
  c.strokeText(text, w / 2, h / 2);
  c.fillText(text, w / 2, h / 2);
  return { canvas, w, h };
}

export default function NewYearShow({ cast }: { cast: ShowCast }) {
  const [dark, setDark] = useState(false);
  const close = useRef<HTMLButtonElement>(null);
  const [leaving, setLeaving] = useState(false);
  const leave = useCallback(() => setLeaving(true), []);

  useEffect(() => {
    const before = document.activeElement;
    const app = document.getElementById("root");
    const frame = requestAnimationFrame(() => {
      setDark(true);
      app?.setAttribute("inert", "");
      close.current?.focus({ preventScroll: true });
    });
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") leave();
    };
    window.addEventListener("keydown", onKey);
    return () => {
      cancelAnimationFrame(frame);
      window.removeEventListener("keydown", onKey);
      app?.removeAttribute("inert");
      if (before instanceof HTMLElement) before.focus({ preventScroll: true });
    };
  }, [leave]);
  useEffect(() => {
    if (!leaving) return;
    const timer = window.setTimeout(endShow, FADE_OUT_MS + 100);
    return () => window.clearTimeout(timer);
  }, [leaving]);

  const shown = dark && !leaving;
  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-label="New Year's fireworks"
      className={cn(
        "fixed inset-0 z-[100] bg-[linear-gradient(#070b16,#0f1d2b)] transition-opacity ease-in-out",
        shown ? "opacity-100" : "opacity-0",
      )}
      style={{ transitionDuration: `${shown ? FADE_IN_MS : FADE_OUT_MS}ms` }}
    >
      <Sky cast={cast} onEnd={leave} />
      <button
        ref={close}
        type="button"
        onClick={leave}
        aria-label="Close"
        className="absolute top-[max(1rem,env(safe-area-inset-top))] right-4 grid size-11 place-items-center rounded-full text-white/45 outline-none transition-colors hover:bg-white/10 hover:text-white focus-visible:text-white focus-visible:ring-2 focus-visible:ring-white/60"
      >
        <X className="size-5" />
      </button>
    </div>,
    document.body,
  );
}
