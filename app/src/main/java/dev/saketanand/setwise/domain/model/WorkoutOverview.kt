package dev.saketanand.setwise.domain.model

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.toKotlinDuration

/** A finished workout, as shown in overviews ("Last session: Pull Day"). */
data class FinishedWorkout(
    val id: Long,
    val name: String,
    val startedAt: Instant,
    val endedAt: Instant,
)

/** What [dev.saketanand.setwise.domain.health.HealthSync] needs to know of each finished workout. */
data class FinishedWorkoutStamp(
    val id: Long,
    val startedAt: Instant,
    val endedAt: Instant,
    /** Null until calories are estimated. */
    val calories: Int?,
    val caloriesSource: String?,
) {
    /** False for one that "ends" before it starts (the phone's clock was changed during it). */
    val hasLength: Boolean get() = endedAt > startedAt
}

/** A workout that was started and not finished yet. */
data class ActiveWorkout(
    val id: Long,
    val name: String,
    val startedAt: Instant,
    /** Ticked-off sets; cardio entries are counted apart, in [cardioEntries]. */
    val completedSets: Int,
    val cardioEntries: Int = 0,
)

/** A finished workout in the History list, with its totals (ticked-off sets only). */
data class WorkoutHistoryItem(
    val id: Long,
    val name: String,
    val startedAt: Instant,
    val endedAt: Instant,
    val completedSets: Int,
    val volumeKg: Double,
    val distanceKm: Double,
    val personalRecords: Int,
    /** Null until calories are estimated (AI milestone). */
    val calories: Int?,
) {
    val duration: Duration get() = java.time.Duration.between(startedAt, endedAt).toKotlinDuration()
}

/** Totals over a time window, e.g. this week. */
data class WorkoutStats(
    val workouts: Int,
    val timeTrained: Duration,
    val prs: Int,
)
