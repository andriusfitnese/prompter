package app.prompter.core

import java.text.Normalizer

/**
 * Script text handling. Mirrors web/js/core/text.js: keep both in step, and add a
 * case to shared/test-vectors/text.json when behaviour changes.
 */
object Text {
    private val LINE_ENDINGS = Regex("\\r\\n?")
    private val BLANK_LINE = Regex("\\n[ \\t\\u00A0]*\\n")
    private val WORD_SPLIT = Regex("[\\s\\u00A0]+")
    private val MARKS = Regex("\\p{M}")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]")

    /** Splits a script into takes: a blank line separates takes. */
    fun splitTakes(script: String): List<String> =
        script.replace(LINE_ENDINGS, "\n")
            .split(BLANK_LINE)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** Splits one take into display words (punctuation stays attached). */
    fun splitWords(take: String): List<String> =
        take.split(WORD_SPLIT).filter { it.isNotEmpty() }

    /**
     * Normalises a word for matching: lower case, accents removed (so Lithuanian
     * "ąčęėįšųūž" match a recogniser that drops them), punctuation removed.
     */
    fun normalizeWord(word: String): String =
        Normalizer.normalize(word.lowercase(), Normalizer.Form.NFD)
            .replace(MARKS, "")
            .replace(NOT_WORD, "")

    /** First line of a script, used as its title in the list. */
    fun scriptTitle(script: String, fallback: String = "Untitled script"): String {
        val first = script.split(Regex("\\r?\\n")).map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return fallback
        return if (first.length > 60) first.substring(0, 57).trimEnd() + "…" else first
    }
}
