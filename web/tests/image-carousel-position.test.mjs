import assert from "node:assert/strict";
import test from "node:test";
import { dragTarget, glide, slideIndex } from "../src/features/feed/image-carousel-position.ts";

test("the nearest slide is current and the end belongs to the last one", () => {
  assert.equal(slideIndex(0, 500, 300, 3), 0);
  assert.equal(slideIndex(290, 500, 300, 3), 1);
  assert.equal(slideIndex(500, 500, 300, 3), 2);
});

test("a short drag moves one slide and a tiny one returns", () => {
  assert.equal(dragTarget(0, 60, 500, 300, 3), 300);
  assert.equal(dragTarget(0, 20, 500, 300, 3), 0);
  assert.equal(dragTarget(500, 440, 500, 300, 3), 300);
});

test("a long drag lands on the slide it reached", () => {
  assert.equal(dragTarget(0, 500, 500, 300, 3), 500);
});

test("a fast flick carries over more slides than a slow drag", () => {
  assert.equal(dragTarget(0, 100, 900, 300, 4, glide(0.2, 10)), 300);
  assert.equal(dragTarget(0, 100, 900, 300, 4, glide(3, 10)), 600);
  assert.equal(dragTarget(0, 100, 900, 300, 4, glide(8, 10)), 900);
});

test("holding still before letting go does not glide", () => {
  assert.equal(glide(8, 200), 0);
});
