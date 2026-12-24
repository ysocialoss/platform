import { berlinDate } from "./berlin-time.ts";

const hour = 60 * 60_000;
/** Wall clock time in Berlin, which is always UTC+1 around New Year. */
const winter = (year: number, month: number, day: number, hours = 0, minutes = 0) =>
  Date.UTC(year, month, day, hours, minutes) - hour;

/** Everything that happens around New Year's Eve of `year`, as Berlin times. */
export function newYearTimes(year: number) {
  return {
    year,
    builderFrom: winter(year, 11, 27),
    brandingFrom: winter(year, 11, 31),
    countdownFrom: winter(year, 11, 31, 23),
    builderUntil: winter(year, 11, 31, 23, 55),
    midnight: winter(year + 1, 0, 1),
    until: winter(year + 1, 0, 2),
  };
}

export type NewYearTimes = ReturnType<typeof newYearTimes>;

/** The season `at` is in, or null outside of it. */
export function newYearSeason(at: Date): NewYearTimes | null {
  const { year, month } = berlinDate(at);
  const times = newYearTimes(month === 0 ? year - 1 : year);
  return at.getTime() >= times.builderFrom && at.getTime() < times.until ? times : null;
}

export const builderOpen = (times: NewYearTimes | null, at: Date): times is NewYearTimes =>
  times !== null && at.getTime() < times.builderUntil;
export const showOpen = (times: NewYearTimes | null, at: Date): times is NewYearTimes =>
  times !== null && at.getTime() >= times.midnight;
