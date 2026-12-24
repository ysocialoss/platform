import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogTitle,
} from "@/components/ui/dialog";
import { toast } from "@/components/ui/toast-manager";
import { errorMessage } from "@/lib/api";
import { cn } from "@/lib/utils";
import { drawConfettiPiece, ink } from "./confetti-art";
import {
  defaultRocket,
  drawRocket,
  drawStillRocket,
  drawTrail,
  fitCanvas,
  paintRocket,
  palettes,
  rocketHeight,
} from "./rocket-art";
import {
  answerInvite,
  closeRocket,
  loadRocket,
  openRocket,
  saveRocket,
  useNewYearState,
  type Rocket,
} from "./store";

const stars = Array.from({ length: 34 }, (_, i) => ({
  x: Math.random(),
  y: Math.random(),
  r: 0.5 + ((i * 7) % 5) * 0.22,
}));

/** The rocket flying past a night sky. With confetti it's the picture on the invitation. */
function Flight({
  rocket,
  confetti = false,
  className,
}: {
  rocket: Rocket;
  confetti?: boolean;
  className?: string;
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  const live = useRef({
    rocket,
    picture: null as ReturnType<typeof paintRocket> | null,
    since: 0,
  });
  useEffect(() => {
    live.current = {
      rocket,
      picture: paintRocket(rocket, 1.6 * Math.min(2, devicePixelRatio)),
      since: performance.now(),
    };
  }, [rocket]);
  useEffect(() => {
    const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
    let raf = 0;
    const draw = (time: number) => {
      const { rocket: r, picture, since } = live.current;
      if (!ref.current || !picture) return;
      const { c, w, h } = fitCanvas(ref.current);
      const t = still ? 1 : time / 1000;
      for (const s of stars) {
        const y = ((s.y + t * 0.05 * s.r) % 1) * h;
        c.globalAlpha = 0.25 + s.r * 0.35;
        c.fillStyle = ink.snow;
        c.beginPath();
        c.arc(s.x * w, y, s.r, 0, 7);
        c.fill();
      }
      c.globalAlpha = 1;
      const age = Math.min(1, (time - since) / 420);
      const bounce = 1 + Math.sin(age * Math.PI) * 0.07 * (1 - age);
      const scale = (confetti ? 1.3 : 1) * bounce * Math.min(1.15, h / 215);
      const x = w / 2 + Math.sin(t * 1.3) * 3,
        tilt = confetti ? 0.3 : Math.sin(t * 1.3) * 0.035;
      const y =
        h * (confetti ? 0.64 : 0.45) +
        (rocketHeight(r) / 2) * scale * (confetti ? 0.6 : 1) +
        Math.sin(t * 2) * 3;
      if (confetti) {
        for (let i = 0; i < 26; i++) {
          const a = i * 2.4,
            d = 0.55 + ((i * 0.37) % 0.45);
          drawConfettiPiece(
            c,
            i,
            w / 2 + Math.cos(a) * w * 0.46 * d + Math.sin(t + i) * 3,
            h * 0.46 + Math.sin(a) * h * 0.46 * d + Math.cos(t * 0.8 + i) * 4,
            1,
            a + Math.sin(t * 0.6 + i) * 0.3,
          );
        }
      }
      c.save();
      c.translate(x, y);
      c.rotate(tilt);
      drawTrail(c, r, 0, 0, scale, t, confetti ? 90 : 130);
      c.restore();
      drawRocket(c, picture, x, y, scale, t, tilt);
      if (!still) raf = requestAnimationFrame(draw);
    };
    draw(performance.now());
    if (still) {
      const id = window.setInterval(() => draw(performance.now()), 200);
      return () => clearInterval(id);
    }
    return () => cancelAnimationFrame(raf);
  }, [confetti]);
  return (
    <canvas
      ref={ref}
      aria-hidden="true"
      className={cn(
        "block w-full rounded-lg bg-[linear-gradient(#08110d,#0d2818)]",
        className,
      )}
    />
  );
}

function Tile({
  rocket: { length, shape, color, trail },
  kind,
}: {
  rocket: Rocket;
  kind: "length" | "shape" | "trail";
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    if (!ref.current) return;
    const rocket: Rocket = { length, shape, color, trail };
    const { c, w, h } = fitCanvas(ref.current);
    if (kind === "trail") {
      c.save();
      c.translate(w / 2, -4);
      drawTrail(c, rocket, 0, 0, 0.66, 2.2, h * 1.5);
      c.restore();
    } else
      drawStillRocket(
        c,
        rocket,
        w / 2,
        h - (h - rocketHeight(rocket) * (kind === "length" ? 0.4 : 0.48)) / 2,
        kind === "length" ? 0.4 : 0.48,
      );
  }, [length, shape, color, trail, kind]);
  return <canvas ref={ref} aria-hidden="true" className="h-12 w-full" />;
}

const rows = [
  {
    key: "length",
    label: "Length",
    options: [
      ["short", "Short"],
      ["medium", "Medium"],
      ["long", "Long"],
    ],
  },
  {
    key: "shape",
    label: "Shape",
    options: [
      ["classic", "Classic"],
      ["hat", "Party hat"],
      ["bottle", "Bottle rocket"],
      ["bulb", "Bulb"],
    ],
  },
  {
    key: "color",
    label: "Color",
    options: [
      ["gold", "Gold"],
      ["green", "Green"],
      ["coral", "Coral"],
      ["pink", "Pink"],
      ["white", "White"],
      ["forest", "Forest"],
    ],
  },
  {
    key: "trail",
    label: "Trail",
    options: [
      ["sparks", "Sparks"],
      ["ribbon", "Ribbons"],
      ["stars", "Stars"],
      ["bubbles", "Bubbles"],
    ],
  },
] as const;

const inviteRocket: Rocket = {
  length: "medium",
  shape: "hat",
  color: "gold",
  trail: "ribbon",
};

function Builder() {
  const { mine } = useNewYearState();
  const [rocket, setRocket] = useState<Rocket>(mine?.rocket ?? defaultRocket);
  const [busy, setBusy] = useState(false);
  async function save() {
    setBusy(true);
    try {
      await saveRocket(rocket);
      toast.add({ type: "success", title: "Rocket ready for midnight" });
      closeRocket();
    } catch (reason) {
      toast.add({ title: errorMessage(reason) });
      setBusy(false);
      // It may have been locked meanwhile.
      void loadRocket().catch(() => undefined);
    }
  }
  return (
    <>
      <DialogTitle className="max-md:text-center">Your rocket</DialogTitle>
      <DialogDescription className="sr-only">
        Choose its length, shape, color and trail.
      </DialogDescription>
      <Flight rocket={rocket} className="h-52" />
      <div className="grid gap-2.5">
        {rows.map(({ key, label, options }) => (
          <div
            key={key}
            role="radiogroup"
            aria-label={label}
            className="grid grid-cols-[3.75rem_minmax(0,1fr)] items-center"
          >
            <span className="text-sm font-medium">{label}</span>
            <div className="flex gap-1.5">
              {options.map(([value, name]) => {
                const on = rocket[key] === value;
                return (
                  <button
                    key={value}
                    type="button"
                    role="radio"
                    aria-checked={on}
                    aria-label={name}
                    title={name}
                    onClick={() =>
                      setRocket({ ...rocket, [key]: value } as Rocket)
                    }
                    className={cn(
                      "min-w-0 flex-1 overflow-hidden rounded-lg outline-none transition-[background-color,box-shadow,transform] duration-200 active:scale-95 focus-visible:ring-3 focus-visible:ring-ring/50",
                      key === "color"
                        ? "grid h-10 place-items-center"
                        : "bg-[#0d2018]",
                      on &&
                        (key === "color"
                          ? "bg-muted"
                          : "shadow-[inset_0_0_0_2px_#16DB65]"),
                    )}
                  >
                    {key === "color" ? (
                      <span
                        className={cn(
                          "size-7 rounded-full ring-1 ring-foreground/15 transition-transform duration-200",
                          on && "scale-115",
                        )}
                        style={{
                          background: `linear-gradient(135deg, ${palettes[value as Rocket["color"]].a} 50%, ${palettes[value as Rocket["color"]].b} 50%)`,
                        }}
                      />
                    ) : (
                      <Tile
                        kind={key}
                        rocket={
                          {
                            ...(key === "trail" ? defaultRocket : rocket),
                            color: rocket.color,
                            ...(key === "shape" ? { length: "short" } : {}),
                            [key]: value,
                          } as Rocket
                        }
                      />
                    )}
                  </button>
                );
              })}
            </div>
          </div>
        ))}
      </div>
      <Button
        className="h-10 w-full max-md:h-12 max-md:text-base"
        disabled={busy}
        onClick={save}
      >
        Save rocket
      </Button>
    </>
  );
}

export default function RocketDialog() {
  const { dialog } = useNewYearState();
  // Keeps showing the last step while the dialog closes.
  const [step, setStep] = useState<"invite" | "build">(dialog ?? "invite");
  if (dialog && dialog !== step) setStep(dialog);
  return (
    <Dialog
      open={dialog !== null}
      onOpenChange={(open) => {
        if (!open) closeRocket();
      }}
    >
      <DialogContent
        key={step}
        showCloseButton={step === "build"}
        className="md:max-w-[25rem]"
      >
        {step === "build" ? (
          <Builder />
        ) : (
          <>
            <Flight rocket={inviteRocket} confetti className="h-56" />
            <div className="grid gap-1.5 text-center">
              <DialogTitle className="text-xl leading-tight font-semibold">
                Build your rocket
              </DialogTitle>
              <DialogDescription className="text-sm max-md:text-base">
                It launches with everyone else's at midnight.
              </DialogDescription>
            </div>
            <div className="grid grid-cols-2 gap-2">
              <Button
                variant="outline"
                className="h-10 max-md:h-12 max-md:text-base"
                onClick={closeRocket}
              >
                Dismiss
              </Button>
              <Button
                className="h-10 max-md:h-12 max-md:text-base"
                onClick={() => {
                  answerInvite();
                  openRocket("build");
                }}
              >
                Start
              </Button>
            </div>
          </>
        )}
      </DialogContent>
    </Dialog>
  );
}
