// Trim timing: where to pre-place the handles, frame snapping and nudging.
// Mirrored in android/core/src/main/kotlin/app/prompter/core/Trim.kt.

export const TRIM = Object.freeze({
  fps: 30,
  preRoll: 0.25,     // seconds kept before the first speech
  postRoll: 0.45,    // seconds kept after the last speech
  runSec: 0.2,       // speech must last this long to count (filters taps and clicks)
  runFill: 0.7,      // share of that window that must be loud
  minDynamic: 10,    // dB between noise floor and speech, below this we don't guess
  minLength: 0.5,    // shortest clip the handles allow
});

function percentile(sorted, p) {
  if (sorted.length === 0) return 0;
  const i = Math.min(sorted.length - 1, Math.max(0, Math.round((sorted.length - 1) * p)));
  return sorted[i];
}

export function snapDown(t, fps = TRIM.fps) { return Math.floor(t * fps + 1e-6) / fps; }
export function snapUp(t, fps = TRIM.fps) { return Math.ceil(t * fps - 1e-6) / fps; }
export function snapNearest(t, fps = TRIM.fps) { return Math.round(t * fps) / fps; }

/**
 * Finds where speech starts and ends from audio levels (dBFS, one value per hop)
 * and returns pre-placed handles { start, end, found } in seconds, snapped to frames.
 */
export function planTrim(levelsDb, hopSec, durationSec, fps = TRIM.fps) {
  const full = { start: 0, end: durationSec, found: false };
  const n = levelsDb.length;
  const win = Math.max(1, Math.round(TRIM.runSec / hopSec));
  if (n < win * 2 || durationSec <= TRIM.minLength) return full;
  const sorted = [...levelsDb].sort((a, b) => a - b);
  const noise = percentile(sorted, 0.1);
  const loud = percentile(sorted, 0.95);
  if (loud - noise < TRIM.minDynamic) return full;
  const threshold = noise + Math.max(TRIM.minDynamic, (loud - noise) * 0.35);
  const active = levelsDb.map((v) => (v >= threshold ? 1 : 0));
  const need = Math.ceil(win * TRIM.runFill);
  let first = -1;
  let last = -1;
  let count = 0;
  for (let i = 0; i < n; i++) {
    count += active[i];
    if (i >= win) count -= active[i - win];
    if (i >= win - 1 && count >= need) {
      // window [i-win+1, i] is speech: its first loud frame starts speech
      if (first < 0) {
        let k = i - win + 1;
        while (!active[k]) k++;
        first = k;
      }
      let k = i;
      while (!active[k]) k--;
      last = k;
    }
  }
  if (first < 0) return full;
  let start = Math.max(0, first * hopSec - TRIM.preRoll);
  let end = Math.min(durationSec, (last + 1) * hopSec + TRIM.postRoll);
  start = snapDown(start, fps);
  end = Math.min(durationSec, snapUp(end, fps));
  if (end - start < TRIM.minLength) return full;
  return { start, end, found: true };
}

/** Moves a handle by whole frames, keeping it inside [min, max]. */
export function nudge(t, frames, min, max, fps = TRIM.fps) {
  const v = snapNearest(t, fps) + frames / fps;
  return Math.min(max, Math.max(min, Math.round(v * fps) / fps));
}

/** Keeps handles ordered, inside the clip and at least minLength apart. */
export function clampHandles(start, end, durationSec, moving = 'start') {
  const gap = Math.min(TRIM.minLength, durationSec);
  let s = Math.max(0, Math.min(start, durationSec));
  let e = Math.max(0, Math.min(end, durationSec));
  if (e - s < gap) {
    if (moving === 'start') s = Math.max(0, e - gap);
    else e = Math.min(durationSec, s + gap);
  }
  return { start: s, end: e };
}

/** "12.4 s" style label. */
export function formatSeconds(t) {
  return (Math.round(t * 10) / 10).toFixed(1) + ' s';
}
