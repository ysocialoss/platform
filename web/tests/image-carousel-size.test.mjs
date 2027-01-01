import assert from "node:assert/strict";
import test from "node:test";
import { slideHeight } from "../src/features/feed/image-carousel-size.ts";

const image = (width, height) => ({ width, height });

test("slides take the shape of the first image that has a size", () => {
  assert.equal(slideHeight([null, image(600, 300), image(100, 400)], 384), "clamp(160px, calc(86cqw / 2), 384px)");
});

test("very wide and very tall images are limited", () => {
  assert.equal(slideHeight([image(5000, 500)], 384), "clamp(160px, calc(86cqw / 2.4), 384px)");
  assert.equal(slideHeight([image(100, 900)], 160), "clamp(160px, calc(86cqw / 0.6), 160px)");
});

test("images without a size use four to three", () => {
  assert.equal(slideHeight([undefined, image(null, null)], 384), `clamp(160px, calc(86cqw / ${4 / 3}), 384px)`);
});
