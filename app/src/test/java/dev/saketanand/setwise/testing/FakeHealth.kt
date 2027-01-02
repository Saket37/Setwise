package dev.saketanand.setwise.testing

import dev.saketanand.setwise.domain.health.BodyWeightReading
import dev.saketanand.setwise.domain.health.HealthAvailability
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.domain.health.HealthPreferences
import dev.saketanand.setwise.domain.health.HealthSettings
import dev.saketanand.setwise.domain.health.HealthStore
import dev.saketanand.setwise.domain.health.HeartRateReading
import dev.saketanand.setwise.domain.health.SavedWorkout
import dev.saketanand.setwise.domain.health.WorkoutToSave
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Health Connect in memory, with its rules: an older version is ignored, and nothing works without permission. */
class FakeHealthStore(
    var availability: HealthAvailability = HealthAvailability.Available,
    var allowed: Set<HealthFeature> = HealthFeature.entries.toSet(),
) : HealthStore {
    val workouts = mutableMapOf<String, WorkoutToSave>()
    var heartRate: List<List<HeartRateReading>> = emptyList()
    var bodyWeight: BodyWeightReading? = null

    /** Thrown by the next calls, e.g. Health Connect updating itself. */
    var failure: Exception? = null

    /** A workout it refuses. */
    var refusedId: Long? = null
    var refusesDeletions = false
    var saves = 0
    var heartRateReads = 0

    override fun availability() = availability
    override fun permissionsFor(feature: HealthFeature) = setOf("allow ${feature.name}")
    override suspend fun allowed(): Set<HealthFeature> = failure?.let { throw it } ?: allowed

    override suspend fun save(workout: WorkoutToSave) {
        check(HealthFeature.SaveWorkouts)
        require(workout.session.id != refusedId) { "refused" }
        saves++
        if (workout.version > (workouts[workout.recordId]?.version ?: -1)) workouts[workout.recordId] = workout
    }

    override suspend fun delete(recordId: String) {
        check(HealthFeature.SaveWorkouts)
        check(!refusesDeletions) { "refused" }
        workouts.remove(recordId)
    }

    override suspend fun heartRate(from: Instant, to: Instant): List<List<HeartRateReading>> {
        check(HealthFeature.HeartRate)
        heartRateReads++
        return heartRate.map { source -> source.filter { it.at >= from && it.at < to } }
    }

    override suspend fun latestBodyWeight(since: Instant): BodyWeightReading? {
        check(HealthFeature.BodyWeight)
        return bodyWeight?.takeIf { it.at > since }
    }

    private fun check(feature: HealthFeature) {
        failure?.let { throw it }
        if (feature !in allowed) throw SecurityException("not allowed")
    }
}

class FakeHealthPreferences(initial: HealthSettings = HealthSettings()) : HealthPreferences {
    override val settings = MutableStateFlow(initial)
    val saved = mutableMapOf<Long, SavedWorkout>()

    /** Thrown when a saved workout is noted down or forgotten. */
    var failure: Exception? = null

    override suspend fun setOn(feature: HealthFeature, on: Boolean) =
        settings.update { it.copy(on = if (on) it.on + feature else it.on - feature) }
    override suspend fun setSavingSince(since: Instant) = settings.update { it.copy(savingSince = since) }
    override suspend fun setLastBodyWeightAt(at: Instant) = settings.update { it.copy(lastBodyWeightAt = at) }
    override suspend fun savedWorkouts(): Map<Long, SavedWorkout> = saved.toMap()
    override suspend fun remember(workoutId: Long, saved: SavedWorkout) {
        failure?.let { throw it }
        this.saved[workoutId] = saved
    }
    override suspend fun forget(workoutId: Long) {
        failure?.let { throw it }
        saved.remove(workoutId)
    }
}
