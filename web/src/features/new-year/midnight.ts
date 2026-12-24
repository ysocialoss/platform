export type Midnight = {
  phase: "off" | "countdown" | "celebrate";
  left: number;
};

/** What is shown at `now`, and how many milliseconds until that changes. */
export function midnightAt(
  times: { countdownFrom: string; midnight: string; until: string },
  now: number,
): Midnight & { next: number } {
  const [from, midnight, until] = [
    times.countdownFrom,
    times.midnight,
    times.until,
  ].map(Date.parse);
  if (now < from) return { phase: "off", left: 0, next: from - now };
  if (now < midnight)
    return {
      phase: "countdown",
      left: Math.ceil((midnight - now) / 1000),
      next: (midnight - now) % 1000 || 1000,
    };
  if (now < until) return { phase: "celebrate", left: 0, next: until - now };
  return { phase: "off", left: 0, next: Infinity };
}
