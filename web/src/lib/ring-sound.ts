import { createLoopSound } from "./loop-sound";
import { isDoNotDisturb } from "./presence";

const LEVEL = 0.7;
const CYCLE = 4;
const ringtone = createLoopSound("/sounds/ringtone_loop.wav", () => (typeof AudioContext === "undefined" ? null : new AudioContext()));

export function unlockRingtone() {
  return ringtone.unlock();
}

export function startRinging() {
  if (isDoNotDisturb()) return;
  ringtone.start(LEVEL);
}

export function stopRinging() {
  ringtone.stop();
}

export function ringPhase() {
  return ringtone.elapsed() % CYCLE;
}
