import { test } from "node:test";
import assert from "node:assert/strict";
import { activeCelebrations } from "../src/celebrations.ts";

const utc = (iso) => new Date(`${iso}Z`);

test("the anniversary covers December 17 in Berlin time", () => {
  assert.equal(activeCelebrations(utc("2026-12-16T22:59:59")).anniversary, false);
  assert.equal(activeCelebrations(utc("2026-12-16T23:00:00")).anniversary, true);
  assert.equal(activeCelebrations(utc("2026-12-17T22:59:59")).anniversary, true);
  assert.equal(activeCelebrations(utc("2026-12-17T23:00:00")).anniversary, false);
  assert.equal(activeCelebrations(utc("2027-12-17T12:00:00")).anniversary, false);
});

test("Christmas flags follow the Berlin date", () => {
  assert.equal(activeCelebrations(utc("2026-11-30T22:59:59")).christmasSeason, false);
  assert.equal(activeCelebrations(utc("2026-11-30T23:00:00")).christmasSeason, true);
  assert.equal(activeCelebrations(utc("2026-12-24T12:00:00")).christmasEve, true);
  assert.equal(activeCelebrations(utc("2026-12-24T23:00:00")).christmasSeason, false);
  assert.equal(activeCelebrations(utc("2026-12-26T22:59:59")).giftSeason, true);
  assert.equal(activeCelebrations(utc("2026-12-26T23:00:00")).giftSeason, false);
});

test("the Eve star stays visible until the end of January", () => {
  assert.equal(activeCelebrations(utc("2027-01-31T22:59:59")).eveStarSince, 2026);
  assert.equal(activeCelebrations(utc("2027-01-31T23:00:00")).eveStarSince, 2027);
});

test("the server reports its own time", () => {
  assert.equal(activeCelebrations(utc("2026-12-17T12:00:00")).now, "2026-12-17T12:00:00.000Z");
});

test("awareness days pick the matching logo", () => {
  assert.equal(activeCelebrations(utc("2026-06-10T12:00:00")).branding, "pride-month");
  assert.equal(activeCelebrations(utc("2026-02-04T12:00:00")).branding, "world-cancer-day");
  assert.equal(activeCelebrations(utc("2026-04-22T12:00:00")).branding, "earth-day");
  assert.equal(activeCelebrations(utc("2026-03-10T12:00:00")).branding, null);
});

test("the New Year season runs from December 27 to January 1", () => {
  const at = (iso) => activeCelebrations(utc(iso)).newYear;
  assert.equal(at("2026-12-26T22:59:59"), null);
  assert.deepEqual(at("2026-12-26T23:00:00"), {
    active: false,
    builder: true,
    countdownFrom: "2026-12-31T22:00:00.000Z",
    midnight: "2026-12-31T23:00:00.000Z",
    until: "2027-01-01T23:00:00.000Z",
  });
  assert.equal(at("2026-12-30T22:59:59").active, false);
  assert.equal(at("2026-12-30T23:00:00").active, true);
  assert.equal(at("2026-12-31T22:54:59").builder, true);
  assert.equal(at("2026-12-31T22:55:00").builder, false);
  assert.equal(at("2026-12-31T23:30:00").midnight, "2026-12-31T23:00:00.000Z");
  assert.equal(at("2027-01-01T22:59:59").active, true);
  assert.equal(at("2027-01-01T23:00:00"), null);
  assert.equal(at("2027-06-01T12:00:00"), null);
});

test("clients are told when to ask again", () => {
  const next = (iso) => activeCelebrations(utc(iso)).nextChange;
  assert.equal(next("2026-12-30T12:00:00"), "2026-12-30T23:00:00.000Z");
  assert.equal(next("2026-12-31T12:00:00"), "2026-12-31T22:55:00.000Z");
  assert.equal(next("2026-12-31T22:55:00"), "2026-12-31T23:00:00.000Z");
  assert.equal(next("2026-07-01T12:00:00"), "2026-07-01T22:00:00.000Z");
  assert.equal(next("2026-07-01T22:30:00"), "2026-07-02T22:00:00.000Z");
  // The days the clocks change.
  assert.equal(next("2026-03-28T23:30:00"), "2026-03-29T22:00:00.000Z");
  assert.equal(next("2026-10-25T12:00:00"), "2026-10-25T23:00:00.000Z");
});
