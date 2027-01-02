package dev.saketanand.setwise.domain.ai

import dev.saketanand.setwise.domain.model.CardioValues
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseNames
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.QuickLogParse
import dev.saketanand.setwise.domain.model.QuickLogParser
import dev.saketanand.setwise.domain.model.namesAnExercise
import java.util.Locale

/**
 * Where a quick-log line goes on to another exercise: "bench 3x8 at 60, treadmill 30 min".
 *
 * @param exerciseOf the exercise a name means, or null.
 */
internal class QuickLogSplitter(private val library: List<Exercise>, private val exerciseOf: suspend (String) -> Exercise?) {

    /** [line] up to its second exercise, and the rest of it (null if it's about one exercise). */
    suspend fun split(line: String): Pair<String, String?> =
        QuickLogParser.splits(line).firstOrNull { (first, next) ->
            isAboutOneExercise(QuickLogParser.parse(first)) && isForAnother(next) && !isForWhatsBefore(first, next) &&
                QuickLogParser.parse(ownPart(next)).let { !isOneCardioEntry(first, it) && !isCardiosIncline(first, it) }
        } ?: (line to null)

    /** [next], where a lone "incline" says which: after push-ups it's the "incline push-up", if the library has one. */
    suspend fun afterExercise(next: String, exercise: Exercise): String {
        val slope = QuickLogParser.parse(next).exercisePhrase?.takeIf { it in SLOPES } ?: return next
        val name = exercise.name.lowercase(Locale.ROOT).replace(Regex("\\b(?:${SLOPES.joinToString("|")}) "), "")
        // "incline bench press dumbbell" before any "incline bench press".
        val said = listOf(name.replace(Regex("[()]"), ""), name.substringBefore(" (")).map { "$slope $it" }
            .firstOrNull { slope in ExerciseNames.words(exerciseOf(it)?.name.orEmpty()) }
        return if (said == null) next else next.replaceFirst(slope, said)
    }

    /** Numbers alone are only sets for a bodyweight exercise: "pull ups 10, 8", but not the "45" of "db 45 bench 3x8". */
    private suspend fun isAboutOneExercise(first: QuickLogParse): Boolean =
        first.hasSomething || first.exercisePhrase?.let { exerciseOf(it) }?.type == ExerciseType.BODYWEIGHT

    /** It names an exercise, and has something to log for one of its kind. The name is before any comma: not "on the smith machine, squat 3x5". */
    private suspend fun isForAnother(next: String): Boolean {
        val name = QuickLogParser.parse(firstPart(next)).exercisePhrase ?: return false
        if (!namesAnExercise(name, QuickLogParser.nameWords(name), library)) return false
        val parse = QuickLogParser.parse(next)
        return when (parse.exercisePhrase?.let { exerciseOf(it) }?.type) {
            null -> false
            ExerciseType.CARDIO -> parse.cardio != null
            ExerciseType.BODYWEIGHT -> parse.hasNumbers
            ExerciseType.STRENGTH -> parse.sets.isNotEmpty() || parse.sameAsLastTime
        }
    }

    /** "3x8 bench, 3x5 squat": the bench's sets are before its name, so the ones after it aren't its own. */
    private suspend fun isForWhatsBefore(first: String, next: String): Boolean {
        val before = QuickLogParser.parse(lastPart(first))
        return before.exercisePhrase == null && before.hasNumbers && !isForAnother(firstPart(next))
    }

    /** [next] without the exercises after its own: their times aren't this one's. */
    private suspend fun ownPart(next: String): String =
        QuickLogParser.splits(next).firstOrNull { (_, after) -> isForAnother(after) }?.first ?: next

    /**
     * "30 min treadmill 6% incline": what's before the name is that entry's too. So is "run 30 min" after
     * "treadmill 5 km", or "on the treadmill" after "run 5 km". Not what's given twice, or what an exercise
     * before it says ("plank 2 min").
     */
    private suspend fun isOneCardioEntry(line: String, next: QuickLogParse): Boolean {
        val first = QuickLogParser.parse(if (line.endsAPart()) line else lastPart(line))
        val before = first.cardio ?: return false
        val after = next.cardio ?: return false
        val phrase = next.exercisePhrase?.takeIf { exerciseOf(it)?.type == ExerciseType.CARDIO } ?: return false
        val name = first.exercisePhrase ?: first.leftover.joinToString(" ").ifEmpty { return !(line.endsAPart() && first.sets.isNotEmpty()) }
        return !isItsOwn(first, exerciseOf(name), line, phrase) && !before.saysSameAs(after)
    }

    /** The values in [first], at the end of [line], are those of [named], not of the cardio exercise [next] after them. */
    private fun isItsOwn(first: QuickLogParse, named: Exercise?, line: String, next: String): Boolean = when {
        named == null -> false
        named.type == ExerciseType.CARDIO -> {
            val saysWhere = !line.endsAPart() && (next.startsWith("on ") || ON.containsMatchIn(line))
            val saysHow = named.isTreadmill && next.split(" ").all { it in MOVING }
            !saysWhere && !saysHow
        }
        // "bench 3x8, rest 2 min, bike 5 km" and "plank 2 min bike 5 km", but "plank 3x45s 30 min treadmill 6%".
        else -> line.endsAPart() || (named.isTimed && first.sets.isEmpty() && first.replaced.isEmpty())
    }

    /** "treadmill 30 min, incline 6": the treadmill's, not an incline push-up. */
    private suspend fun isCardiosIncline(line: String, next: QuickLogParse): Boolean =
        next.exercisePhrase in SLOPES && next.sets.isEmpty() &&
            QuickLogParser.parse(line).exercisePhrase?.let { exerciseOf(it) }?.type == ExerciseType.CARDIO
}

/** Between two parts of a line. Not the comma of "37,5". */
private val SEPARATOR = Regex("(?<!\\d)[,;]|[,;](?!\\d)|\\b(?:then|and)\\b")

private val ON = Regex("\\bon(?: (?:the|a|my))?$")

private fun String.endsAPart() = SEPARATOR.findAll(this).lastOrNull()?.range?.last == lastIndex

private fun firstPart(next: String) = next.substring(0, SEPARATOR.find(next)?.range?.first ?: next.length)

private fun lastPart(first: String) = first.substring(SEPARATOR.findAll(first).lastOrNull()?.let { it.range.last + 1 } ?: 0)

private val SLOPES = setOf("incline", "decline")

/** On a treadmill, how it was used; otherwise an exercise of its own. */
internal val MOVING = setOf("run", "running", "walk", "walking", "jog", "jogging")

internal val Exercise.isTreadmill get() = "treadmill" in ExerciseNames.words(name)

/** Both give a time, or a distance, …: two entries, not one. */
private fun CardioValues.saysSameAs(other: CardioValues): Boolean =
    listOf(durationSec to other.durationSec, distanceKm to other.distanceKm, inclinePct to other.inclinePct, speedMinKmh to other.speedMinKmh, level to other.level)
        .any { (mine, others) -> mine != null && others != null }
