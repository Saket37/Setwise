package dev.saketanand.setwise.domain.health

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * The Health Connect switches, and what was already exchanged. About this phone only: kept out of
 * Android's backup and the app's own, as another phone has other permissions and other records.
 */
interface HealthPreferences {
    val settings: Flow<HealthSettings>

    suspend fun setOn(feature: HealthFeature, on: Boolean)

    /** Only workouts from then on are saved ([HealthFeature.SaveWorkouts]). */
    suspend fun setSavingSince(since: Instant)

    suspend fun setLastBodyWeightAt(at: Instant)

    /** What's in Health Connect, by workout id. */
    suspend fun savedWorkouts(): Map<Long, SavedWorkout>

    suspend fun remember(workoutId: Long, saved: SavedWorkout)

    suspend fun forget(workoutId: Long)
}

data class HealthSettings(
    val on: Set<HealthFeature> = emptySet(),
    val savingSince: Instant? = null,
    /** When the last body weight taken over was measured: only newer ones are. */
    val lastBodyWeightAt: Instant? = null,
)

/**
 * A workout as it was last saved. [recordId] never changes, though the workout's times may;
 * [content] tells whether the workout has changed since.
 */
data class SavedWorkout(val recordId: String, val version: Long, val content: Int)
