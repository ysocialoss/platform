import type { ShowCast, ShowRocket } from "./store";

/** Seconds until a figure has burned out. */
export const explosionSeconds: Record<ShowRocket["explosion"], number> = {
  burst: 2.6,
  willow: 4,
  heart: 3.4,
  cat: 3.9,
};

export type Flyer = ShowRocket & {
  own: boolean;
  /** Where it hovers once it caught up, and how big it is drawn. */
  x: number;
  y: number;
  scale: number;
  /** Seconds: when it enters from below, how long it takes, when its handle fades in and when it explodes. */
  start: number;
  travel: number;
  label: number;
  boom: number;
  /** Keeps rockets from swaying in step. */
  seed: number;
};

const OWN_START = 2.4;
const FIRST_GUEST = 8.5;
const TRAVEL = 9.5;

/** Who flies where and when. Everything after this is a function of time. */
export function planShow(
  { own, others }: ShowCast,
  w: number,
  h: number,
  random = Math.random,
) {
  const count = others.length;
  const unit = Math.min(
    1.15,
    Math.max(0.42, Math.sqrt((w * h) / (count + 2)) / 205),
  );
  const spots = [{ x: w / 2, y: h * 0.56 }];
  const edge = Math.max(30, w * 0.06);
  // Each takes the emptiest of a few random spots, with extra room around the viewer's own.
  for (let guest = 0; guest < count; guest++) {
    let best = spots[0];
    let farthest = -1;
    for (let attempt = 0; attempt < 40; attempt++) {
      const spot = {
        x: edge + random() * (w - edge * 2),
        y: h * (0.2 + random() * 0.62),
      };
      const near = Math.min(
        ...spots.map(
          (s, index) =>
            Math.hypot(s.x - spot.x, (s.y - spot.y) * 0.8) * (index ? 1 : 0.72),
        ),
      );
      if (near > farthest) [farthest, best] = [near, spot];
    }
    spots.push(best);
  }
  // Hearts and cats need room around them to be readable.
  others.forEach(({ explosion }, index) => {
    if (explosion !== "heart" && explosion !== "cat") return;
    const room = 0.25 * Math.min(w, h);
    const spot = spots[index + 1];
    spot.x = Math.min(w - room * 1.2, Math.max(room * 1.2, spot.x));
    spot.y = Math.min(h - room * 0.8, Math.max(room * 1.4, spot.y));
  });
  const joinGap = count ? Math.min(5, 34 / count) : 0;
  const boomGap = count ? Math.min(2.3, 25 / count) : 0;
  const lastArrival = count
    ? FIRST_GUEST + joinGap * (count - 1) + TRAVEL
    : OWN_START + 10;
  const firstBoom = lastArrival + 3;
  const order = others.map((_, index) => index);
  for (let index = order.length - 1; index > 0; index--) {
    const other = Math.floor(random() * (index + 1));
    [order[index], order[other]] = [order[other], order[index]];
  }
  const flyers = others.map((guest, index): Flyer => {
    const start =
      FIRST_GUEST +
      index * joinGap +
      (index ? (random() - 0.5) * joinGap * 0.7 : 0);
    return {
      ...guest,
      ...spots[index + 1],
      own: false,
      scale: unit * (0.8 + random() * 0.25),
      start,
      travel: TRAVEL * (0.9 + random() * 0.2),
      label: start + TRAVEL * 0.45 + random() * 1.8,
      boom: firstBoom + order[index] * boomGap + random() * boomGap * 0.6,
      seed: index * 1.7,
    };
  });
  const ownBoom = firstBoom + count * boomGap + 2.4;
  // Last, so it's drawn in front.
  flyers.push({
    ...own,
    ...spots[0],
    own: true,
    scale: unit * (count > 12 ? 1.45 : 1.25),
    start: OWN_START,
    travel: 6,
    label: OWN_START + 4,
    boom: ownBoom,
    seed: 0.4,
  });
  return {
    flyers,
    ownStart: OWN_START,
    ownBoom,
    end: ownBoom + explosionSeconds[own.explosion] + 1.6,
  };
}
