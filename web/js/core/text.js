// Script text handling. Mirrored in android/core/src/main/kotlin/app/prompter/core/Text.kt:
// keep both in step, and add a case to shared/test-vectors when behaviour changes.

const BLANK_LINE = /\n[ \t ]*\n/;
const WORD_SPLIT = /[\s ]+/;

/** Splits a script into takes: a blank line separates takes. */
export function splitTakes(script) {
  return String(script ?? '')
    .replace(/\r\n?/g, '\n')
    .split(BLANK_LINE)
    .map((t) => t.trim())
    .filter((t) => t.length > 0);
}

/** Splits one take into display words (punctuation stays attached). */
export function splitWords(take) {
  return String(take ?? '').split(WORD_SPLIT).filter((w) => w.length > 0);
}

/**
 * Normalises a word for matching: lower case, accents removed (so Lithuanian
 * "ąčęėįšųūž" match a recogniser that drops them), punctuation removed.
 */
export function normalizeWord(word) {
  return String(word ?? '')
    .toLowerCase()
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .replace(/[^\p{L}\p{N}]/gu, '');
}

/** First line of a script, used as its title in the list. */
export function scriptTitle(script, fallback = 'Untitled script') {
  const first = String(script ?? '').split(/\r?\n/).map((l) => l.trim()).find((l) => l.length > 0);
  if (!first) return fallback;
  return first.length > 60 ? first.slice(0, 57).trimEnd() + '…' : first;
}
