package dev.saketanand.setwise.domain.ai

import android.util.Log
import com.google.mlkit.genai.schema.annotations.Generable
import com.google.mlkit.genai.schema.annotations.Guide
import dev.saketanand.setwise.domain.model.CardioValues
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseNames
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.QuickLogParse
import dev.saketanand.setwise.domain.model.QuickLogParser
import dev.saketanand.setwise.domain.model.SetFact
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.namesAnExercise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.Serializable

/** The exercise a quick-log line is about: in the workout already ([workoutExerciseId]) or not. */
data class QuickLogTarget(
    val exercise: Exercise,
    val workoutExerciseId: Long?,
    /** The words it was matched from ("ohp"); null when it's the open exercise. */
    val matchedFrom: String?,
)

/** What a quick-log line means, for the "Understood as" card; nothing is logged until confirmed. */
sealed interface QuickLogResult {
    /**
     * @param unread words of the line that aren't in [sets] ("felt easy"), to say so.
     * @param next the rest of the line, about another exercise ("treadmill 30 min"), to read next.
     */
    data class Sets(
        val target: QuickLogTarget,
        val sets: List<SetFact>,
        val source: SuggestionSource,
        val unread: String? = null,
        val next: String? = null,
    ) : QuickLogResult

    /** [unread] and [next] as in [Sets]. */
    data class Cardio(val target: QuickLogTarget, val values: CardioValues, val unread: String? = null, val next: String? = null) : QuickLogResult

    /**
     * [exerciseWords]: the name it couldn't match ("zercher"); [rest]: the line without it
     * ("3x5"), to log once an exercise is picked or created (#138).
     */
    data class NotUnderstood(val reason: Reason, val exerciseWords: String? = null, val rest: String? = null) : QuickLogResult

    enum class Reason {
        /** No exercise named, and none open. */
        NoExercise,

        /** An exercise was named, but none like it is in the library. */
        UnknownExercise,

        /** An exercise, but no sets, cardio or "same as last time" in it. */
        NothingToLog,

        /** "Same as last time" for an exercise not done before. */
        NoLastTime,
    }
}

/**
 * Reads a quick-log line ("ohp 3 sets of 6 at 40, last one 37.5 for 8"). Code first:
 * [QuickLogParser] reads the usual forms, [ExerciseAssistant] finds the exercise (today's workout
 * first, then ones done before, then the library). Only a line the parser can't fully read goes
 * to the on-device model, which lists the sets; every weight, rep count and time it gives must
 * be one of the line's numbers, and it must keep what the parser did read ([acceptSets]).
 */
class QuickLogInterpreter(
    private val model: OnDeviceModel,
    private val assistant: ExerciseAssistant,
) {
    private val codeOnly by lazy { QuickLogInterpreter(NoModel, ExerciseAssistant(NoModel)) }

    /**
     * A line about two exercises ("bench 3x8 at 60, treadmill 30 min") is read up to the second
     * one; the result's `next` is the rest.
     *
     * @param openWorkoutExerciseId the exercise card that's open: the target when no exercise is
     *   named ("60 for 8").
     * @param recent exercises from finished workouts: "bench" is the bench press they do, before
     *   any other in the [library].
     */
    suspend fun interpret(
        text: String,
        session: WorkoutSession,
        openWorkoutExerciseId: Long?,
        recent: List<Exercise>,
        library: List<Exercise>,
    ): QuickLogResult {
        // Spoken numbers as digits, so the model's numbers can be checked against the line's.
        val line = QuickLogParser.withDigits(text)
        // Code alone says where the line goes on to another exercise: no model call per word.
        val exerciseOf: suspend (String) -> Exercise? = { codeOnly.target(it, session, null, recent, library)?.exercise }
        val (first, next) = QuickLogParser.splits(line).firstOrNull { split ->
            val (before, after) = split.toList().map { QuickLogParser.parse(it) }
            isAboutOneExercise(before, exerciseOf) && isForAnother(after, library, exerciseOf) && !isOneCardioEntry(before, after, exerciseOf)
        } ?: (line to null)
        return when (val result = read(first, session, openWorkoutExerciseId, recent, library)) {
            is QuickLogResult.Sets -> result.copy(next = next)
            is QuickLogResult.Cardio -> result.copy(next = next)
            // Its exercise is picked first; then the sets, and what comes after them.
            is QuickLogResult.NotUnderstood -> result.copy(rest = result.rest?.let { listOfNotNull(it, next).joinToString(" ") })
        }
    }

    /** Numbers alone are only sets for a bodyweight exercise: "pull ups 10, 8", but not the "45" of "db 45 bench 3x8". */
    private suspend fun isAboutOneExercise(first: QuickLogParse, exerciseOf: suspend (String) -> Exercise?): Boolean =
        first.hasSomething || first.exercisePhrase?.let { exerciseOf(it) }?.type == ExerciseType.BODYWEIGHT

    /** It names an exercise, and has something to log for one of its kind. */
    private suspend fun isForAnother(next: QuickLogParse, library: List<Exercise>, exerciseOf: suspend (String) -> Exercise?): Boolean {
        val phrase = next.exercisePhrase ?: return false
        if (!namesAnExercise(phrase, QuickLogParser.nameWords(phrase), library)) return false
        return when (exerciseOf(phrase)?.type) {
            null -> false
            ExerciseType.CARDIO -> next.cardio != null
            ExerciseType.BODYWEIGHT -> next.hasNumbers
            ExerciseType.STRENGTH -> next.sets.isNotEmpty() || next.sameAsLastTime
        }
    }

    /**
     * "30 min treadmill 6% incline": what's before the name is that entry's too. So is "run 30 min" after
     * "treadmill 5 km". Not what's given twice, or another exercise's before it.
     */
    private suspend fun isOneCardioEntry(first: QuickLogParse, next: QuickLogParse, exerciseOf: suspend (String) -> Exercise?): Boolean {
        val before = first.cardio ?: return false
        val after = next.cardio ?: return false
        if (next.exercisePhrase?.let { exerciseOf(it) }?.type != ExerciseType.CARDIO) return false
        val name = first.exercisePhrase ?: first.leftover.joinToString(" ").ifEmpty { return true }
        val named = exerciseOf(name)
        val onlySaysHow = named?.isTreadmill == true && next.exercisePhrase.split(" ").all { it in MOVING }
        return (named?.type != ExerciseType.CARDIO || onlySaysHow) && !before.saysSameAs(after)
    }

    private suspend fun read(line: String, session: WorkoutSession, openId: Long?, recent: List<Exercise>, library: List<Exercise>): QuickLogResult {
        val parse = QuickLogParser.parse(line)
        val target = target(parse.exercisePhrase, session, openId, recent, library)
            ?: return notFound(parse.exercisePhrase, line)
        if (target.exercise.type == ExerciseType.CARDIO) {
            val cardio = parse.cardio ?: return QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog)
            val said = ExerciseNames.words(target.exercise.name) + if (target.exercise.isTreadmill) MOVING else emptySet()
            return QuickLogResult.Cardio(target, cardio, unread = parse.leftover.filterNot { said.containsAll(ExerciseNames.words(it)) }.asText())
        }
        return readSets(line, parse, target, session)
    }

    private suspend fun readSets(line: String, parse: QuickLogParse, target: QuickLogTarget, session: WorkoutSession): QuickLogResult {
        if (parse.isCardioOnly) return readHold(parse, target)
        val exercise = target.exercise
        // Minutes and kilometres aren't a lift's: said, not dropped.
        val leftover = if (parse.cardio == null) parse.leftover else QuickLogParser.parse(line, readsCardio = false).leftover
        fun result(sets: List<SetFact>, unread: List<String>, source: SuggestionSource = SuggestionSource.Keywords) =
            QuickLogResult.Sets(target, sets, source, unread = unread.asText())

        if (parse.sameAsLastTime) {
            val previous = session.exercises.firstOrNull { it.id == target.workoutExerciseId }?.previousSets.orEmpty()
            if (previous.isEmpty()) return QuickLogResult.NotUnderstood(QuickLogResult.Reason.NoLastTime)
            return result(previous.map { SetFact(it.weightKg, it.reps, it.durationSec) }, leftover)
        }
        if (parse.isComplete && parse.sets.isNotEmpty()) return result(parse.sets.fitTo(exercise), leftover)
        parse.numbersAlone(exercise)?.let { return result(it, emptyList()) }

        // Words the parser couldn't place ("last one", "twice"): the model, if it's there.
        modelSets(line, exercise, parse.sets)?.let { sets ->
            return result(sets.fitTo(exercise), leftover.filterNot { it.isPlacedIn(sets) }, SuggestionSource.Model)
        }
        return if (parse.sets.isNotEmpty()) result(parse.sets.fitTo(exercise), leftover) else QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog)
    }

    /** "plank 2 min" is a hold; "bench 30 min" says nothing about sets. */
    private fun readHold(parse: QuickLogParse, target: QuickLogTarget): QuickLogResult {
        val seconds = parse.cardio?.durationSec?.takeIf { target.exercise.isTimed } ?: return QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog)
        return QuickLogResult.Sets(target, listOf(SetFact(null, null, seconds)), SuggestionSource.Keywords, unread = parse.leftover.asText())
    }

    /** No exercise: none named (and none open), or a name the library doesn't have. */
    private fun notFound(phrase: String?, line: String): QuickLogResult.NotUnderstood {
        if (phrase.isNullOrBlank()) return QuickLogResult.NotUnderstood(QuickLogResult.Reason.NoExercise)
        val rest = line.replaceFirst(Regex(Regex.escape(phrase), RegexOption.IGNORE_CASE), " ").replace(Regex("\\s+"), " ").trim()
        return QuickLogResult.NotUnderstood(QuickLogResult.Reason.UnknownExercise, exerciseWords = phrase.trim(), rest = rest)
    }

    private suspend fun target(
        phrase: String?,
        session: WorkoutSession,
        openId: Long?,
        recent: List<Exercise>,
        library: List<Exercise>,
    ): QuickLogTarget? {
        if (phrase == null) {
            val open = session.exercises.firstOrNull { it.id == openId }
                ?: session.exercises.firstOrNull { exercise -> exercise.sets.any { !it.isCompleted } }
                ?: return null
            return QuickLogTarget(open.exercise, open.id, matchedFrom = null)
        }
        // Today's workout, then what they've done, then the library; the model only judges the whole
        // library (one call at most). Words speech-to-text misheard ("squad") are put right against
        // exercise names first.
        val heard = ExerciseNames.soundAlikeFixed(phrase, library).ifEmpty { phrase }
        val exercise = assistant.findMatch(heard, listOf(session.exercises.map { it.exercise }, recent), library) ?: return null
        // In today's workout (however it was found): its open card, not a second one.
        val items = session.exercises.filter { it.exercise.id == exercise.id }
        val item = items.firstOrNull { item -> item.sets.any { !it.isCompleted } } ?: items.firstOrNull()
        return QuickLogTarget(exercise, item?.id, matchedFrom = phrase)
    }

    private suspend fun modelSets(text: String, exercise: Exercise, parsed: List<SetFact>): List<SetFact>? {
        if (model.availability() != ModelAvailability.Ready) return null
        val startedAt = System.nanoTime()
        val answer = try {
            model.generate(prompt(text, exercise), ModelQuickLog.OUTPUT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "The model couldn't read '$text'", e)
            null
        }
        val sets = answer?.let { acceptSets(it, text, parsed, statedSets(text)) }
        Log.d(TAG, "'$text': ${if (sets != null) "used" else "rejected"} $answer (${(System.nanoTime() - startedAt) / 1_000_000} ms)")
        return sets
    }

    companion object {
        private const val TAG = "QuickLogInterpreter"

        /**
         * The model's sets, or null if any number in them isn't in [text] (no invented weights or
         * reps), one the parser read is missing ([parsed]: nothing dropped), there are none, or a
         * set has neither reps nor seconds.
         */
        fun acceptSets(answer: ModelQuickLog, text: String, parsed: List<SetFact>, statedSets: Int? = null): List<SetFact>? {
            if (statedSets != null && answer.sets.size != statedSets) return null
            val numbers = Regex("\\d+(?:[.,]\\d+)?").findAll(text).map { it.value.replace(',', '.').toDouble() }.toSet()
            val sets = answer.sets.map { set ->
                SetFact(
                    weightKg = set.weightKg.takeIf { it > 0 },
                    reps = set.reps.takeIf { it > 0 },
                    seconds = set.seconds.takeIf { it > 0 },
                )
            }
            if (sets.isEmpty()) return null
            val ok = sets.all { set ->
                (set.reps != null || set.seconds != null) && set.values().all { it in numbers }
            }
            val kept = sets.flatMap { it.values() }.toSet().containsAll(parsed.flatMap { it.values() })
            return sets.takeIf { ok && kept }
        }

        /** "3 sets": the one set count the line states, if it states exactly one (no "more", no "last one"). */
        fun statedSets(text: String): Int? {
            val lower = text.lowercase()
            if (Regex("\\b(more|last|final|then|and)\\b").containsMatchIn(lower)) return null
            return Regex("(\\d+) sets?\\b").findAll(lower).map { it.groupValues[1].toInt() }.toList().singleOrNull()
        }

        fun prompt(text: String, exercise: Exercise): ModelRequest = ModelRequest(
            system = SYSTEM,
            prompt = "## Examples\n$EXAMPLES\n\n## Log\n<exercise>${exercise.name}, ${exercise.logging()}</exercise>\n<line>$text</line>",
            temperature = 0.1f,
            maxOutputTokens = 200,
        )

        private fun Exercise.logging() = when {
            isTimed -> "timed hold"
            type == ExerciseType.BODYWEIGHT -> "bodyweight reps"
            else -> "weight and reps"
        }

        private const val SYSTEM =
            "You turn one gym log line into the list of sets done, in order. Use every number from the line and no others. " +
                "Reps listed after a weight are sets at that weight. Use 0 for what a set doesn't have."

        // What still reaches the model: the parser reads "last one", "twice" and "3x8 at 60" itself.
        private val EXAMPLES = """
            <exercise>Barbell Curl, weight and reps</exercise>
            <line>curl 30 for 10, 10, 9</line>
            {"sets": [{"weightKg": 30, "reps": 10, "seconds": 0}, {"weightKg": 30, "reps": 10, "seconds": 0}, {"weightKg": 30, "reps": 9, "seconds": 0}]}

            <exercise>Barbell Row, weight and reps</exercise>
            <line>row 2x10 at 50 then dropped to 40 for 12</line>
            {"sets": [{"weightKg": 50, "reps": 10, "seconds": 0}, {"weightKg": 50, "reps": 10, "seconds": 0}, {"weightKg": 40, "reps": 12, "seconds": 0}]}
        """.trimIndent()
    }
}

/** Bare numbers up to this are reps (or seconds of a hold). */
private const val MAX_BARE = 300

/** Bodyweight, numbers alone ("pull ups 10, 8, 6"): a set each, reps (or a hold's seconds). */
private fun QuickLogParse.numbersAlone(exercise: Exercise): List<SetFact>? {
    val onlyNumbers = sets.isEmpty() && bare.isNotEmpty() && leftover.all { it.toIntOrNull() != null } && bare.all { it in 1..MAX_BARE }
    if (exercise.type != ExerciseType.BODYWEIGHT || !onlyNumbers) return null
    return bare.map { if (exercise.isTimed) SetFact(null, null, it) else SetFact(null, it, null) }
}

private fun SetFact.values() = listOfNotNull(weightKg, reps?.toDouble(), seconds?.toDouble())

/** A word the model used for [sets]: a number in them, how many there are, or which they are ("dropped to 40"). */
private fun String.isPlacedIn(sets: List<SetFact>): Boolean {
    val number = toDoubleOrNull() ?: return this in ABOUT_WHICH_SET
    return number.toInt() == sets.size || sets.any { number in it.values() }
}

private val ABOUT_WHICH_SET = setOf(
    "drop", "dropped", "dropping", "dropset", "went", "go", "going", "up", "down", "back", "off", "backoff", "increased", "reduced", "added", "lowered",
    "first", "second", "third", "last", "next", "final", "finished", "started", "before", "after", "until", "another", "again", "more", "other", "same", "weight",
    "each", "every", "all", "both", "twice", "thrice", "times", "one", "two", "three", "from", "by", "it", "that", "were",
)

private fun List<String>.asText(): String? = joinToString(" ").ifEmpty { null }

/** On a treadmill, how it was used; otherwise an exercise of its own. */
private val MOVING = setOf("run", "running", "walk", "walking", "jog", "jogging")

private val Exercise.isTreadmill get() = "treadmill" in ExerciseNames.words(name)

/** Both give a time, or a distance, …: two entries, not one. */
private fun CardioValues.saysSameAs(other: CardioValues): Boolean =
    listOf(durationSec to other.durationSec, distanceKm to other.distanceKm, inclinePct to other.inclinePct, speedMinKmh to other.speedMinKmh, level to other.level)
        .any { (mine, others) -> mine != null && others != null }

/** For what code decides alone. */
private object NoModel : OnDeviceModel {
    override suspend fun availability() = ModelAvailability.Unavailable
    override fun download(): Flow<ModelDownload> = emptyFlow()
    override suspend fun generate(request: ModelRequest): String = error("No model")
    override suspend fun <T : Any> generate(request: ModelRequest, output: ModelOutput<T>): T? = null
}

/** Sets fitted to how the exercise is logged: a timed hold's lone number is seconds, not reps. */
private fun List<SetFact>.fitTo(exercise: Exercise): List<SetFact> =
    if (exercise.isTimed) map { if (it.seconds == null && it.reps != null) SetFact(it.weightKg, null, it.reps) else it } else this

/** The model's answer: structured output on phones with it (KSP schema), else read from JSON. */
@Generable("The sets someone did, in order")
@Serializable
data class ModelQuickLog(
    @Guide(description = "Each set in the order it was done", minItems = 1, maxItems = 20)
    val sets: List<ModelLoggedSet>,
) {
    companion object {
        val OUTPUT = ModelOutput(
            ModelQuickLog::class,
            serializer(),
            """{"sets": [{"weightKg": <kg or 0>, "reps": <reps or 0>, "seconds": <seconds or 0>}]}""",
        )
    }
}

@Generable("One set")
@Serializable
data class ModelLoggedSet(
    @Guide(description = "Weight in kg, 0 if none", minimum = 0.0, maximum = 500.0)
    val weightKg: Double,
    @Guide(description = "Reps, 0 for a timed hold", minimum = 0.0, maximum = 100.0)
    val reps: Int,
    @Guide(description = "Seconds held, 0 unless it's a timed hold", minimum = 0.0, maximum = 3600.0)
    val seconds: Int,
)
