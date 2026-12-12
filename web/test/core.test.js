// Runs the shared test vectors against the web app's core logic.
// The Android app runs the same files in android/core/src/test.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

import { splitTakes, splitWords, normalizeWord, scriptTitle } from '../js/core/text.js';
import { Follower, similarity } from '../js/core/follower.js';
import { planTrim, nudge, clampHandles } from '../js/core/trim.js';
import { advance } from '../js/core/scroll.js';

const here = dirname(fileURLToPath(import.meta.url));
const vectors = (name) => JSON.parse(readFileSync(join(here, '../../shared/test-vectors', name), 'utf8'));
const close = (a, b, msg) => assert.ok(Math.abs(a - b) < 1e-4, `${msg}: got ${a}, expected ${b}`);

const text = vectors('text.json');
for (const c of text.takes) test(`takes: ${c.name}`, () => assert.deepEqual(splitTakes(c.script), c.expect));
for (const c of text.words) test(`words: ${JSON.stringify(c.take)}`, () => assert.deepEqual(splitWords(c.take), c.expect));
for (const c of text.normalize) test(`normalize: ${c.word}`, () => assert.equal(normalizeWord(c.word), c.expect));
for (const c of text.titles) test(`title: ${JSON.stringify(c.script)}`, () => assert.equal(scriptTitle(c.script), c.expect));

for (const c of vectors('follow.json').cases) {
  test(`follow: ${c.name}`, () => {
    const f = new Follower(splitWords(c.script));
    c.steps.forEach((s, i) => {
      if (s.setPos !== undefined) { f.setPosition(s.setPos); return; }
      assert.equal(f.hear(s.heard), s.expect, `step ${i} "${s.heard}"`);
    });
  });
}

test('similarity basics', () => {
  assert.equal(similarity('planner', 'planner'), 1);
  assert.ok(similarity('telefonas', 'telefona') >= 0.6);
  assert.equal(similarity('the', 'they'), 0);
  assert.equal(similarity('', 'a'), 0);
});

export function expandSegments(segments, hop) {
  const levels = [];
  let duration = 0;
  for (const s of segments) {
    const n = Math.round(s.sec / hop);
    for (let i = 0; i < n; i++) levels.push(s.db);
    duration += s.sec;
  }
  return { levels, duration };
}

const trim = vectors('trim.json');
for (const c of trim.plan) {
  test(`trim plan: ${c.name}`, () => {
    const { levels, duration } = expandSegments(c.segments, c.hop);
    const r = planTrim(levels, c.hop, duration);
    close(r.start, c.expect.start, 'start');
    close(r.end, c.expect.end, 'end');
    assert.equal(r.found, c.expect.found);
  });
}
for (const c of trim.nudge) {
  test(`nudge ${c.t} by ${c.frames}`, () => close(nudge(c.t, c.frames, c.min, c.max), c.expect, 'nudge'));
}

test('clampHandles keeps a minimum gap', () => {
  assert.deepEqual(clampHandles(4.9, 5.0, 10, 'start'), { start: 4.5, end: 5.0 });
  assert.deepEqual(clampHandles(2, 2.1, 10, 'end'), { start: 2, end: 2.5 });
});

test('set-speed advance', () => {
  close(advance(0, 1, 150, 100), 2.5, 'one second at 150 wpm');
  close(advance(99, 1, 150, 100), 100, 'stops at the end');
  close(advance(0, 5, 150, 100), 2.5, 'long frame gap is capped at one second');
});
