package dev.saketanand.setwise.domain.model

import java.util.Locale

/**
 * What's typed into an exercise search: every word of it has to be in the name, in any order.
 * Hyphens, brackets and spaces don't matter ("pull up" and "pullup" find Pull-up), gym shorthand
 * counts as what it stands for ("ohp", "db curl"), and a word may be unfinished, as it's typed.
 */
class ExerciseSearch(query: String) {

    private val typed = words(query)

    /** Nothing but punctuation was typed: only names that have it. */
    private val symbols = query.trim().takeIf { typed.isEmpty() }.orEmpty()

    /**
     * The [exercises] found, in the order they came in, except that the typed words together and in
     * order go first: "t-bar" means T-Bar Row, before a (Straight Bar) exercise that starts with a T.
     */
    fun <T> find(exercises: List<T>, name: (T) -> String): List<T> {
        // Without a plural's s: "squats" isn't in "Squat (Smith Machine)".
        val together = (typed.dropLast(1) + typed.takeLast(1).map { it.singular() }).joinToString("")
        return exercises.filter { matches(name(it)) }.sortedByDescending { together.isPartOf(words(name(it))) }
    }

    fun matches(name: String): Boolean {
        if (typed.isEmpty()) return symbols in name
        val words = words(name)
        // The user's own exercises may be named in shorthand ("DB Fly").
        val spelledOut = words.flatMap { ExerciseNames.MEANINGS[it] ?: listOf(it) }
        return typed.all { it.isIn(words) || it.isIn(spelledOut) }
    }

    private fun String.isIn(words: List<String>): Boolean {
        // "dl" is a deadlift, not the middle of "handle".
        val meaning = ExerciseNames.MEANINGS[this] ?: return isPartOf(words) || singular().isPartOf(words)
        return words.any { it.startsWith(this) } || meaning.all { it.isPartOf(words) }
    }

    private fun String.singular() = if (length > SHORTEST_PLURAL) removeSuffix("s") else this

    /**
     * Inside one word, or from the start of one on into the next ("tbar" in T-Bar). One or two
     * letters only at the start: the "t" of "t-bar" isn't the one in "squat". Not in scripts
     * without spaces, where two are often a word.
     */
    private fun String.isPartOf(words: List<String>): Boolean {
        val onlyAtStart = length < SHORTEST_INSIDE && all { it.code <= LAST_ASCII }
        return words.any { if (onlyAtStart) it.startsWith(this) else this in it } ||
            words.indices.any { from -> words.drop(from).joinToString("").startsWith(this) }
    }

    private companion object {
        const val SHORTEST_PLURAL = 3
        const val SHORTEST_INSIDE = 3
        const val LAST_ASCII = 127
        val NOT_A_WORD = Regex("[^\\p{L}\\p{M}\\p{N}]+")

        fun words(text: String) = text.lowercase(Locale.ROOT).split(NOT_A_WORD).filter { it.isNotEmpty() }
    }
}
