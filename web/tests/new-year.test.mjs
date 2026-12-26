import assert from "node:assert/strict";
import test from "node:test";
import { fuseLength, fusePoint } from "../src/features/new-year/fuse.ts";
import { midnightAt } from "../src/features/new-year/midnight.ts";
import { planShow } from "../src/features/new-year/show-plan.ts";

const times = { countdownFrom: "2026-12-31T22:00:00Z", midnight: "2026-12-31T23:00:00Z", until: "2027-01-01T23:00:00Z" };
const at = (iso) => midnightAt(times, Date.parse(iso));

test("the countdown runs for an hour and turns into the celebration", () => {
  assert.deepEqual(at("2026-12-31T21:59:59Z"), { phase: "off", left: 0, next: 1000 });
  assert.deepEqual(at("2026-12-31T22:00:00Z"), { phase: "countdown", left: 3600, next: 1000 });
  assert.deepEqual(at("2026-12-31T22:59:59.250Z"), { phase: "countdown", left: 1, next: 750 });
  assert.equal(at("2026-12-31T23:00:00Z").phase, "celebrate");
  assert.equal(at("2027-01-01T23:00:00Z").phase, "off");
});

test("the fuse burns once around the card", () => {
  const shape = { x: 5, y: 5, w: 200, h: 80, r: 15 };
  const near = ([x, y], [a, b]) => assert.ok(Math.hypot(x - a, y - b) < 0.01, `${x},${y}`);
  near(fusePoint(shape, 0), [20, 5]);
  near(fusePoint(shape, fuseLength(shape) / 2), [190, 85]);
  near(fusePoint(shape, fuseLength(shape)), [20, 5]);
});

const rocket = (handle, explosion = "burst") => ({
  handle, explosion, rocket: { length: "long", shape: "classic", color: "gold", trail: "sparks" },
});

test("everyone in the show arrives, is named and explodes, the viewer last", () => {
  for (const [count, w, h] of [[0, 390, 844], [1, 390, 844], [39, 390, 844], [39, 1920, 1080]]) {
    const others = Array.from({ length: count }, (_, index) => rocket(`user_${index}`, index % 9 ? "burst" : "cat"));
    const plan = planShow({ own: rocket("me"), others }, w, h);
    assert.equal(plan.flyers.length, count + 1);
    for (const flyer of plan.flyers) {
      assert.ok(flyer.x > 0 && flyer.x < w && flyer.y > 0 && flyer.y < h);
      assert.ok(flyer.start + flyer.travel < flyer.boom && flyer.label < flyer.boom);
      assert.ok(flyer.own || flyer.boom < plan.ownBoom);
    }
    assert.ok(plan.end < 120, `${plan.end}s`);
    if (count) assert.ok(plan.end > 25);
  }
});
