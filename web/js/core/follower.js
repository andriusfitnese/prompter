// Voice following: moves the prompt forward to match what the recogniser heard.
// Mirrored in android/core/src/main/kotlin/app/prompter/core/Follower.kt.
//
// Rules (the same on both platforms):
//  - It only ever moves forward, never backwards on its own.
//  - It looks at most MAX_AHEAD words past the next expected word, so it can't jump far.
//  - The further ahead a match is, the more heard words must agree before it moves.
//  - Words that aren't in the script (ad-libs, "um") simply don't match, so it waits.

import { normalizeWord } from './text.js';

export const FOLLOW = Object.freeze({
  maxAhead: 12,      // furthest it may jump past the next expected word
  tail: 5,           // how many of the most recent heard words are compared
  window: 8,         // script words considered for one alignment
  minSim: 0.6,       // a word pair counts as a match from this similarity up
  gapCost: 0.35,     // cost of a skipped script word or an extra heard word
  mismatchCost: 0.5, // cost of aligning two different words
  distanceCost: 0.08,// per word ahead, prefer the nearest match
  needNear: 0.9,     // score needed 0-1 words ahead (one clear word)
  needMid: 1.5,      // 2-4 words ahead (about two words agreeing)
  needFar: 2.3,      // 5+ words ahead (about three words agreeing)
});

function levenshtein(a, b, max) {
  if (Math.abs(a.length - b.length) > max) return max + 1;
  let prev = new Array(b.length + 1);
  for (let j = 0; j <= b.length; j++) prev[j] = j;
  for (let i = 1; i <= a.length; i++) {
    const cur = [i];
    let rowMin = i;
    for (let j = 1; j <= b.length; j++) {
      const v = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
      cur.push(v);
      if (v < rowMin) rowMin = v;
    }
    if (rowMin > max) return max + 1;
    prev = cur;
  }
  return prev[b.length];
}

function commonPrefix(a, b) {
  const n = Math.min(a.length, b.length);
  let i = 0;
  while (i < n && a[i] === b[i]) i++;
  return i;
}

/** Similarity of two normalised words, 0..1. Tolerates small recognition errors and word endings. */
export function similarity(a, b) {
  if (!a || !b) return 0;
  if (a === b) return 1;
  if (a.length >= 4 && b.length >= 4 && (a.startsWith(b) || b.startsWith(a))) return 0.8;
  if (a.length >= 6 && b.length >= 6 && commonPrefix(a, b) >= 5) return 0.7; // inflected endings
  if (Math.min(a.length, b.length) >= 4 && levenshtein(a, b, 1) <= 1) return 0.7;
  if (Math.min(a.length, b.length) >= 6 && levenshtein(a, b, 2) <= 2) return 0.6;
  return 0;
}

/**
 * Best alignment score of the heard tail ending exactly on script word `end`
 * (the last heard word must match script[end]). Returns -Infinity when it doesn't.
 */
export function alignScore(heard, script, end) {
  const m = heard.length;
  const anchor = similarity(heard[m - 1], script[end]);
  if (anchor < FOLLOW.minSim) return -Infinity;
  const start = Math.max(0, end - FOLLOW.window + 1);
  const S = script.slice(start, end); // words before the anchor
  const H = heard.slice(0, m - 1);
  // Local alignment (Smith-Waterman) that must finish at the end of both H and S.
  const rows = H.length + 1, cols = S.length + 1;
  const dp = Array.from({ length: rows }, () => new Array(cols).fill(0));
  for (let a = 1; a < rows; a++) {
    for (let b = 1; b < cols; b++) {
      const s = similarity(H[a - 1], S[b - 1]);
      const diag = dp[a - 1][b - 1] + (s >= FOLLOW.minSim ? s : -FOLLOW.mismatchCost);
      dp[a][b] = Math.max(0, diag, dp[a - 1][b] - FOLLOW.gapCost, dp[a][b - 1] - FOLLOW.gapCost);
    }
  }
  return anchor + dp[rows - 1][cols - 1];
}

/** Score needed to move `ahead` words past the next expected word. */
export function requiredScore(ahead) {
  if (ahead <= 1) return FOLLOW.needNear;
  if (ahead <= 4) return FOLLOW.needMid;
  return FOLLOW.needFar;
}

/**
 * Given the script's normalised words, the current position (index of the next
 * word to say) and the recogniser's latest words, returns the new position.
 * Never returns less than `pos`.
 */
export function follow(script, pos, heardWords) {
  const heard = heardWords.map(normalizeWord).filter((w) => w.length > 0).slice(-FOLLOW.tail);
  if (heard.length === 0 || pos >= script.length) return pos;
  let best = -1;
  let bestValue = -Infinity;
  const last = Math.min(script.length - 1, pos + FOLLOW.maxAhead);
  for (let j = pos; j <= last; j++) {
    const score = alignScore(heard, script, j);
    const ahead = j - pos;
    if (score < requiredScore(ahead)) continue;
    const value = score - ahead * FOLLOW.distanceCost;
    if (value > bestValue) { bestValue = value; best = j; }
  }
  return best >= 0 ? best + 1 : pos;
}

/** Stateful helper used by the apps: keeps the position for one take. */
export class Follower {
  constructor(displayWords) {
    this.words = displayWords.map(normalizeWord);
    this.pos = 0;
  }
  /** Feed the recogniser's current text (partial or final). Returns the new position. */
  hear(text) {
    const heard = String(text ?? '').split(/\s+/).filter(Boolean);
    this.pos = follow(this.words, this.pos, heard);
    return this.pos;
  }
  setPosition(p) { this.pos = Math.max(0, Math.min(this.words.length, Math.floor(p))); }
}
