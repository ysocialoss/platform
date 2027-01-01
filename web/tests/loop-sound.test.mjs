import assert from "node:assert/strict";
import test from "node:test";
import { createLoopSound } from "../src/lib/loop-sound.ts";

globalThis.fetch = async () => ({ ok: true, arrayBuffer: async () => new ArrayBuffer(8) });

const settle = () => new Promise((resolve) => setTimeout(resolve, 0));

function fakeContext() {
  const sources = [];
  return {
    sources,
    state: "suspended",
    currentTime: 0,
    destination: {},
    async resume() {
      this.state = "running";
    },
    async decodeAudioData() {
      return {};
    },
    createGain: () => ({ gain: { value: 1 }, connect() {} }),
    createBufferSource() {
      const source = {
        started: false,
        stopped: false,
        connect: (node) => node,
        disconnect() {},
        start() {
          source.started = true;
        },
        stop() {
          source.stopped = true;
        },
      };
      sources.push(source);
      return source;
    },
  };
}

test("rings in a loop until stopped and reports how long it has rung", async () => {
  const context = fakeContext();
  const sound = createLoopSound("/ring.wav", () => context);
  sound.start(0.7);
  await settle();
  assert.equal(context.sources.length, 1);
  assert.equal(context.sources[0].loop, true);
  assert.equal(context.sources[0].started, true);
  context.currentTime = 6;
  assert.equal(sound.elapsed(), 6);
  sound.stop();
  assert.equal(context.sources[0].stopped, true);
  assert.equal(sound.elapsed(), 0);
});

test("stopping while the sound still loads never starts it", async () => {
  const context = fakeContext();
  const sound = createLoopSound("/ring.wav", () => context);
  sound.start(0.7);
  sound.stop();
  await settle();
  assert.equal(context.sources.length, 0);
});

test("a gesture unlocks the audio without playing anything", async () => {
  const listeners = new Map();
  const target = {
    addEventListener: (name, listener) => listeners.set(name, listener),
    removeEventListener: (name) => listeners.delete(name),
  };
  const context = fakeContext();
  createLoopSound("/ring.wav", () => context).unlock(target);
  listeners.get("click")();
  await settle();
  assert.equal(context.state, "running");
  assert.equal(context.sources.length, 0);
  assert.equal(listeners.size, 0);
});
