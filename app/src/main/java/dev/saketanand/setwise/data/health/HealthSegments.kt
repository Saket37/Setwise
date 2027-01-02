package dev.saketanand.setwise.data.health

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import dev.saketanand.setwise.domain.model.CalorieFormula
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.WorkoutSet
import dev.saketanand.setwise.domain.model.speedKmh
import java.time.Instant

/** Strength once anything was lifted; only cardio: what it was, if it was all the same. */
internal fun WorkoutSession.sessionType(): Int {
    val done = exercises.filter { exercise -> exercise.sets.any { it.isCompleted } }
    if (done.any { it.exercise.type != ExerciseType.CARDIO }) return ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
    return done.flatMap { exercise -> exercise.sets.filter { it.isCompleted }.map { cardioKind(exercise.exercise, it).session } }
        .distinct().singleOrNull() ?: ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
}

/**
 * When each set was done: it was ticked off at its end, and took its own time, or a typical set's.
 * Sets logged at one moment (quick log) are one segment with all their reps. Those ticked off
 * outside the workout's times (added later) are only in the notes. In order, never overlapping:
 * Health Connect refuses the whole workout otherwise.
 */
internal fun WorkoutSession.segments(sessionType: Int, end: Instant): List<ExerciseSegment> {
    var free = startedAt
    return exercises
        .flatMap { exercise -> exercise.sets.filter { it.isCompleted }.map { exercise.exercise to it } }
        .groupBy { (exercise, set) -> exercise to set.completedAt }
        .mapNotNull { (key, sets) -> key.second?.let { at -> Triple(key.first, at, sets.map { it.second }) } }
        .sortedBy { (_, at, _) -> at }
        .mapNotNull { (exercise, at, sets) ->
            val seconds = sets.sumOf { it.cardio?.durationSec ?: it.durationSec ?: TYPICAL_SET_SECONDS }.toLong()
            val from = maxOf(free, at.minusSeconds(seconds))
            if (at > end || from >= at) return@mapNotNull null
            free = at
            ExerciseSegment(from, at, segmentType(exercise, sets.first(), sessionType), repetitions = sets.sumOf { it.reps ?: 0 })
        }
}

private data class CardioKind(val session: Int, val segment: Int)

private fun cardioKind(exercise: Exercise, set: WorkoutSet): CardioKind {
    val name = exercise.name.lowercase()
    val isWalk = set.cardio?.speedKmh()?.let { it < CalorieFormula.RUN_FROM_KMH } ?: false
    return when {
        "treadmill" in name && !isWalk ->
            CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL, ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING_TREADMILL)
        "treadmill" in name || "walk" in name -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_WALKING, ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING)
        "run" in name -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING)
        "bike" in name -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY, ExerciseSegment.EXERCISE_SEGMENT_TYPE_BIKING_STATIONARY)
        "rowing" in name -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE, ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE)
        "elliptical" in name -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL, ExerciseSegment.EXERCISE_SEGMENT_TYPE_ELLIPTICAL)
        "stair" in name -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE, ExerciseSegment.EXERCISE_SEGMENT_TYPE_STAIR_CLIMBING_MACHINE)
        "swim" in name -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_OTHER)
        else -> CardioKind(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT)
    }
}

/** Health Connect refuses a cardio segment in a strength workout, but "other" goes anywhere. */
private fun segmentType(exercise: Exercise, set: WorkoutSet, sessionType: Int): Int {
    if (exercise.type != ExerciseType.CARDIO) return liftingSegment(exercise.name.lowercase())
    val kind = cardioKind(exercise, set)
    val fits = kind.session == sessionType || sessionType == ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
    return if (fits) kind.segment else ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT
}

/** The first that the name contains; Health Connect knows few exercises, the rest are weightlifting. */
private fun liftingSegment(name: String): Int =
    LIFTING_SEGMENTS.firstOrNull { (word, _) -> word in name }?.second ?: ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING

private val LIFTING_SEGMENTS: List<Pair<String, Int>> = listOf(
    // Before the shorter words they contain.
    "calf" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING,
    "wrist curl" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING,
    "leg curl" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_CURL,
    "hamstring curl" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_CURL,
    "bench press" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS,
    "deadlift" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_DEADLIFT,
    "squat" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT,
    "lunge" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LUNGE,
    "leg press" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_PRESS,
    "leg extension" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_EXTENSION,
    "leg raise" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_RAISE,
    "hip thrust" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_HIP_THRUST,
    "kettlebell swing" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_KETTLEBELL_SWING,
    "lat pulldown" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LAT_PULL_DOWN,
    "pull-up" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP,
    "chin-up" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP,
    "back extension" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BACK_EXTENSION,
    "overhead press" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS,
    "shoulder press" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS,
    "arnold press" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS,
    "lateral raise" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LATERAL_RAISE,
    "front raise" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_FRONT_RAISE,
    "curl" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_ARM_CURL,
    "triceps extension" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_DOUBLE_ARM_TRICEPS_EXTENSION,
    "plank" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK,
    "crunch" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_CRUNCH,
    "burpee" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BURPEE,
    "mountain climber" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_MOUNTAIN_CLIMBER,
)

/** A set's work, as the calorie formula counts it. */
private const val TYPICAL_SET_SECONDS = 40
