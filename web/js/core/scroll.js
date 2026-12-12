// Set-speed scrolling. Mirrored in android/core/src/main/kotlin/app/prompter/core/Scroll.kt.

export const SPEED = Object.freeze({ min: 80, max: 240, step: 5, default: 150 });

/** Advances a fractional word position by elapsed seconds at a words-per-minute rate. */
export function advance(pos, dtSec, wpm, wordCount) {
  if (dtSec <= 0) return pos;
  const dt = Math.min(dtSec, 1); // a long frame gap (tab hidden, GC) never jumps far
  return Math.min(wordCount, pos + (dt * wpm) / 60);
}

/** Estimated reading time of a take at a given speed, in seconds. */
export function estimateSeconds(wordCount, wpm) {
  return wpm > 0 ? (wordCount * 60) / wpm : 0;
}
