import { env } from "./config.ts";

const format = new Intl.DateTimeFormat("en-CA", {
  timeZone: "Europe/Berlin",
  year: "numeric",
  month: "numeric",
  day: "numeric",
});

export function berlinDate(at: Date) {
  const parts = Object.fromEntries(format.formatToParts(at).map((part) => [part.type, Number(part.value)]));
  return { year: parts.year, month: parts.month - 1, day: parts.day };
}

/** When the next day begins in Berlin. */
export function nextBerlinMidnight(at: Date) {
  const today = berlinDate(at);
  // Berlin is one or two hours ahead of UTC, so its midnight is one of these.
  const utc = Date.UTC(today.year, today.month, today.day + 1);
  const early = new Date(utc - 2 * 60 * 60_000);
  return berlinDate(early).day === today.day ? new Date(utc - 60 * 60_000) : early;
}

const testStart = env.CELEBRATIONS_TEST_NOW ? env.CELEBRATIONS_TEST_NOW.getTime() - Date.now() : 0;

/** The time that decides what is celebrated: the server's, unless it's moved for testing. */
export const celebrationsNow = () => new Date(Date.now() + testStart);
