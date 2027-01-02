package dev.saketanand.setwise.domain.health

import dev.saketanand.setwise.domain.model.WorkoutSession
import java.time.Instant

/** What Health Connect can do for the user. Each has its own switch, and its own permissions. */
enum class HealthFeature {
    /** Finished workouts are saved there, for other health apps. */
    SaveWorkouts,

    /** A watch's heart rate during a workout gives its calories. */
    HeartRate,

    /** A newer body weight (a smart scale) becomes the profile's. */
    BodyWeight,
}

enum class HealthAvailability {
    Available,

    /** Android 9–13: the Health Connect app is missing or too old. */
    NeedsInstall,
    NotSupported,
}

/** Health Connect on this phone. Calls throw when it can't be reached, or a permission was taken away. */
interface HealthStore {

    fun availability(): HealthAvailability

    /** The Android permissions to ask for. */
    fun permissionsFor(feature: HealthFeature): Set<String>

    /** The features whose permissions are granted right now: they can be taken away at any time. */
    suspend fun allowed(): Set<HealthFeature>

    /** Adds the workout, or replaces the one saved before with the same [WorkoutToSave.recordId]. */
    suspend fun save(workout: WorkoutToSave)

    suspend fun delete(recordId: String)

    /** Readings between the two times, a list for each app or device that recorded them. */
    suspend fun heartRate(from: Instant, to: Instant): List<List<HeartRateReading>>

    /** The newest body weight measured after [since]. */
    suspend fun latestBodyWeight(since: Instant): BodyWeightReading?
}

/** @param version higher than the last time this record was saved, or Health Connect ignores it. */
data class WorkoutToSave(val recordId: String, val version: Long, val session: WorkoutSession)

data class HeartRateReading(val at: Instant, val bpm: Int)

data class BodyWeightReading(val at: Instant, val kg: Double)
