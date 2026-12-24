import { useEffect, useRef, useState } from "react";
import { AnimatePresence } from "motion/react";
import * as m from "motion/react-m";
import { toast } from "@/components/ui/toast-manager";
import { errorMessage } from "@/lib/api";
import { serverNow, useCelebrations } from "@/lib/celebrations";
import { cn } from "@/lib/utils";
import { ink, star } from "./confetti-art";
import { fusePoint, fuseLength, fusePath, type FuseShape } from "./fuse";
import { drawStillRocket, fitCanvas } from "./rocket-art";
import { startShow, useMidnight, useNewYearState, type Rocket } from "./store";
import { throwConfettiFrom } from "./throw-from";
import type { Room } from "./use-room";

/** `w` is null where the card fills its column. Text sizes in pixels, like the card itself. */
const sizes: Record<Room, { w: number | null; h: number; text: number }> = {
  wide: { w: null, h: 104, text: 58 },
  narrow: { w: 172, h: 52, text: 31 },
  phone: { w: 150, h: 46, text: 27 },
};
const EASE = "ease-[cubic-bezier(0.22,1,0.36,1)]";
const INSET = 5;
const SPARK = 52;
const FRAME_MS = 1000 / 30;

type Ember = {
  x: number;
  y: number;
  vx: number;
  vy: number;
  age: number;
  tone: string;
};

/**
 * A fuse around the card. It burns down over the hour, and once more over the last minute.
 * Only the small spark is redrawn, and only while it can be seen.
 */
function Fuse({
  midnight,
  width,
  height,
  radius,
}: {
  midnight: string;
  width: number;
  height: number;
  radius: number;
}) {
  const rope = useRef<SVGPathElement>(null);
  const spark = useRef<HTMLCanvasElement>(null);
  const shape: FuseShape = {
    x: INSET,
    y: INSET,
    w: width - INSET * 2,
    h: height - INSET * 2,
    r: Math.min(radius - INSET, height / 2 - INSET),
  };
  const path = fusePath(shape);
  useEffect(() => {
    const canvas = spark.current;
    const line = rope.current;
    if (!canvas || !line) return;
    const shape: FuseShape = {
      x: INSET,
      y: INSET,
      w: width - INSET * 2,
      h: height - INSET * 2,
      r: Math.min(radius - INSET, height / 2 - INSET),
    };
    const around = fuseLength(shape);
    const end = Date.parse(midnight);
    const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
    let embers: Ember[] = [];
    let shown = -1;
    let drawn = -1;
    let last = 0;
    let raf = 0;
    let visible = true;
    const draw = (time: number) => {
      raf = visible ? requestAnimationFrame(draw) : 0;
      if (time - last < (still ? 1000 : FRAME_MS - 2)) return;
      const seconds = Math.min(0.05, (time - last) / 1000);
      last = time;
      const left = Math.max(0, end - serverNow()) / 1000;
      const want = left > 60 ? left / 3600 : left / 60;
      // Glides to where it belongs, also when the last minute lights it again.
      shown =
        shown < 0 || still
          ? want
          : shown + (want - shown) * Math.min(1, seconds * 5);
      const length = around * Math.min(1, shown);
      if (Math.abs(length - drawn) > 0.2) {
        drawn = length;
        line.style.strokeDasharray = `${length} ${around}`;
        const [x, y] = fusePoint(shape, length);
        canvas.style.transform = `translate(${x - SPARK / 2}px, ${y - SPARK / 2}px)`;
      }
      const heat = left <= 10 ? 1.7 : left <= 60 ? 1.25 : 1;
      const { c } = fitCanvas(canvas);
      c.translate(SPARK / 2, SPARK / 2);
      if (!still && Math.random() < seconds * 34 * heat) {
        const angle = Math.random() * Math.PI * 2;
        embers.push({
          x: 0,
          y: 0,
          vx: Math.cos(angle) * 26 * heat,
          vy: Math.sin(angle) * 26 * heat - 8,
          age: 0,
          tone: [ink.spark, ink.gold, ink.coral][Math.floor(Math.random() * 3)],
        });
      }
      embers = embers.filter((ember) => (ember.age += seconds) < 0.6);
      for (const ember of embers) {
        ember.x += ember.vx * seconds;
        ember.y += ember.vy * seconds;
        c.globalAlpha = 1 - ember.age / 0.6;
        c.fillStyle = ember.tone;
        c.fillRect(ember.x - 1.2, ember.y - 1.2, 2.4, 2.4);
      }
      c.globalAlpha = 0.25;
      c.fillStyle = ink.spark;
      c.beginPath();
      c.arc(0, 0, 8 * heat, 0, Math.PI * 2);
      c.fill();
      c.globalAlpha = 1;
      c.rotate(time / 300);
      star(c, 0, 0, (7 + Math.sin(time / 45) * 1.6) * heat, ink.spark);
      c.rotate(Math.PI / 4);
      star(c, 0, 0, 4.5 * heat, "#fff");
    };
    const observer = new IntersectionObserver(([entry]) => {
      visible = entry.isIntersecting;
      if (visible && !raf) raf = requestAnimationFrame(draw);
    });
    observer.observe(canvas.parentElement!);
    raf = requestAnimationFrame(draw);
    return () => {
      visible = false;
      cancelAnimationFrame(raf);
      observer.disconnect();
    };
  }, [midnight, width, height, radius]);
  return (
    <div aria-hidden="true" className="pointer-events-none absolute inset-0">
      <svg
        width={width}
        height={height}
        className="absolute inset-0"
        fill="none"
        strokeWidth={2.5}
      >
        <path d={path} stroke="rgb(255 255 255 / .09)" />
        <path ref={rope} d={path} stroke={ink.gold} strokeDasharray="0 9999" />
      </svg>
      <canvas
        ref={spark}
        className="absolute top-0 left-0 will-change-transform"
        style={{ width: SPARK, height: SPARK }}
      />
    </div>
  );
}

function Cell({
  value,
  width,
  color,
}: {
  value: string;
  width: number;
  color?: string;
}) {
  return (
    <span
      className={cn(
        "relative inline-block h-[1.2em] overflow-hidden transition-[width,opacity] duration-700 [mask-image:linear-gradient(transparent,black_18%,black_82%,transparent)]",
        EASE,
      )}
      style={{ width: `${width}em`, opacity: width ? 1 : 0 }}
    >
      <AnimatePresence initial={false}>
        <m.span
          key={value}
          className="absolute inset-0 grid place-items-center"
          style={{ color }}
          initial={{ y: "75%", opacity: 0, scale: 0.7, filter: "blur(5px)" }}
          animate={{ y: "0%", opacity: 1, scale: 1, filter: "blur(0px)" }}
          exit={{ y: "-75%", opacity: 0, scale: 0.7, filter: "blur(5px)" }}
          transition={{ type: "spring", stiffness: 260, damping: 26 }}
        >
          {value}
        </m.span>
      </AnimatePresence>
    </span>
  );
}

const finalTones = [ink.spark, ink.coral, ink.gold, ink.pink, ink.green];

function Digits({ left, year }: { left: number; year: string | null }) {
  const last = year === null && left <= 10;
  const short = year === null && left < 60;
  // After midnight the four digits settle on the new year.
  const [a, b, c, d] =
    year ??
    String(Math.floor(left / 60)).padStart(2, "0") +
      String(left % 60).padStart(2, "0");
  const tone = last ? finalTones[left % finalTones.length] : undefined;
  return (
    <span
      className={cn("inline-flex transition-transform duration-700", EASE)}
      style={{ transform: `scale(${last ? 1.28 : short ? 1.14 : 1})` }}
    >
      <Cell value={a} width={short ? 0 : 0.63} />
      <Cell value={b} width={short ? 0 : 0.63} />
      <Cell value=":" width={short || year !== null ? 0 : 0.32} />
      <Cell value={c} width={last && left < 10 ? 0 : 0.63} color={tone} />
      <Cell value={d} width={0.63} color={tone} />
    </span>
  );
}

const plain: Rocket = {
  length: "short",
  shape: "classic",
  color: "white",
  trail: "sparks",
};

function LittleRocket({ size }: { size: number }) {
  const ref = useRef<HTMLCanvasElement>(null);
  const { mine } = useNewYearState();
  const { shape, color } = mine?.rocket ?? plain;
  useEffect(() => {
    if (!ref.current) return;
    const { c, w, h } = fitCanvas(ref.current);
    drawStillRocket(
      c,
      { ...plain, shape, color },
      w * 0.36,
      h * 0.76,
      size / 66,
      0.62,
      true,
    );
  }, [shape, color, size]);
  return (
    <canvas
      ref={ref}
      aria-hidden="true"
      className={cn(
        "transition-transform duration-500 group-hover:translate-x-1 group-hover:-translate-y-1.5",
        EASE,
      )}
      style={{ width: size, height: size }}
    />
  );
}

const newYearFormat = new Intl.DateTimeFormat("en", {
  timeZone: "Europe/Berlin",
  year: "numeric",
});

/** The countdown, then the turn of the year, then the way into the show, all in one card. */
export default function MidnightCard({
  room,
  className,
}: {
  room: Room;
  className?: string;
}) {
  const { newYear } = useCelebrations();
  const { phase, left } = useMidnight();
  const { cast } = useNewYearState();
  const card = useRef<HTMLDivElement>(null);
  const before = useRef({ phase, left });
  const [turning, setTurning] = useState(false);
  const [starting, setStarting] = useState(false);
  const [columnWidth, setColumnWidth] = useState(0);
  const shown = phase !== "off" && newYear !== null;

  useEffect(() => {
    const was = before.current;
    before.current = { phase, left };
    // Only for those who watched it happen.
    if (phase !== "celebrate" || was.phase !== "countdown" || was.left > 3)
      return;
    setTurning(true);
    if (card.current) throwConfettiFrom(card.current, "midnight");
  }, [phase, left]);
  useEffect(() => {
    if (!turning) return;
    const timer = window.setTimeout(() => setTurning(false), 3600);
    return () => window.clearTimeout(timer);
  }, [turning]);
  useEffect(() => {
    if (room !== "wide" || !shown || !card.current) return;
    const observer = new ResizeObserver(([entry]) =>
      setColumnWidth(Math.round(entry.contentRect.width)),
    );
    observer.observe(card.current);
    return () => observer.disconnect();
  }, [room, shown]);

  async function celebrate() {
    setStarting(true);
    try {
      await startShow();
    } catch (reason) {
      toast.add({ title: errorMessage(reason) });
    } finally {
      setStarting(false);
    }
  }

  const { w, h, text } = sizes[room];
  const ready = phase === "celebrate" && !turning;
  const radius = room === "wide" ? 20 : h / 2;
  const width = w ?? columnWidth;
  return (
    <AnimatePresence>
      {shown && (
        <m.div
          data-midnight={ready ? "celebrate" : "countdown"}
          initial={{ opacity: 0, y: 24, scale: 0.92 }}
          animate={{ opacity: 1, y: 0, scale: 1 }}
          exit={{ opacity: 0, y: 24, scale: 0.92 }}
          transition={{ type: "spring", stiffness: 220, damping: 24 }}
          className={cn("relative shrink-0", className)}
          style={w === null ? { height: h } : { width: h, height: w }}
        >
          <div
            ref={card}
            className="group absolute top-1/2 left-1/2"
            style={{
              width: w ?? "100%",
              height: h,
              transform: `translate(-50%, -50%)${w === null ? "" : " rotate(90deg)"}`,
            }}
          >
            <div
              className={cn(
                "absolute inset-0 shadow-lg shadow-black/25 transition-[background-color,transform] duration-700",
                EASE,
                ready
                  ? "bg-[#16DB65] group-hover:scale-[1.02] group-active:scale-[0.98]"
                  : "bg-[#0b1a12] ring-1 ring-white/10",
              )}
              style={{ borderRadius: radius }}
            />
            {phase === "countdown" && width > 0 && (
              <Fuse
                midnight={newYear.midnight}
                width={width}
                height={h}
                radius={radius}
              />
            )}
            <div
              role="timer"
              aria-label="Time until the new year"
              aria-hidden={ready}
              className={cn(
                "absolute inset-0 grid place-items-center font-extrabold tracking-[-0.03em] text-[#F4FBF5] tabular-nums transition-[opacity,transform,filter] duration-600",
                EASE,
                ready && "-translate-y-4 scale-75 opacity-0 blur-sm",
              )}
              style={{ fontSize: text, lineHeight: 1 }}
            >
              <Digits
                left={left}
                year={
                  phase === "celebrate"
                    ? newYearFormat.format(Date.parse(newYear.midnight))
                    : null
                }
              />
            </div>
            <button
              type="button"
              disabled={!ready || starting || cast !== null}
              aria-hidden={!ready}
              tabIndex={ready ? 0 : -1}
              onClick={celebrate}
              className={cn(
                "absolute inset-0 flex cursor-pointer items-center justify-center font-extrabold tracking-tight text-[#062612] outline-none transition-[opacity,transform,filter] duration-600 focus-visible:ring-4 focus-visible:ring-ring",
                EASE,
                !ready &&
                  "pointer-events-none translate-y-4 scale-75 opacity-0 blur-sm",
              )}
              style={{
                borderRadius: radius,
                fontSize: room === "wide" ? 30 : 18,
                gap: room === "wide" ? 6 : 2,
              }}
            >
              <LittleRocket size={room === "wide" ? 58 : 34} />
              Celebrate
            </button>
          </div>
        </m.div>
      )}
    </AnimatePresence>
  );
}
