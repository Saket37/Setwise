package dev.saketanand.setwise.testing

import dev.saketanand.setwise.domain.model.ActiveWorkout
import dev.saketanand.setwise.domain.model.CalorieEstimate
import dev.saketanand.setwise.domain.model.CardioEntry
import dev.saketanand.setwise.domain.model.CardioValues
import dev.saketanand.setwise.domain.model.ExerciseSession
import dev.saketanand.setwise.domain.model.FinishedWorkout
import dev.saketanand.setwise.domain.model.FinishedWorkoutStamp
import dev.saketanand.setwise.domain.model.LoggedSetRecord
import dev.saketanand.setwise.domain.model.RemovedSet
import dev.saketanand.setwise.domain.model.SetFact
import dev.saketanand.setwise.domain.model.SharedSet
import dev.saketanand.setwise.domain.model.WorkoutHistoryItem
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.WorkoutStats
import dev.saketanand.setwise.domain.repository.WorkoutRepository
import java.time.Instant
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * WorkoutRepository that does nothing. Test fakes extend it and override only what their test
 * uses, so adding a repository method doesn't break every fake.
 */
open class StubWorkoutRepository : WorkoutRepository {
    override fun observeLastFinishedWorkout(): Flow<FinishedWorkout?> = flowOf(null)
    override fun observeActiveWorkout(): Flow<ActiveWorkout?> = flowOf(null)
    override fun observeHistory(): Flow<List<WorkoutHistoryItem>> = flowOf(emptyList())
    override fun observeExerciseSessions(exerciseId: Long): Flow<List<ExerciseSession>> = flowOf(emptyList())
    override suspend fun renameWorkout(workoutId: Long, name: String) = Unit
    override fun observeWorkoutsWithoutCalories(): Flow<List<Long>> = flowOf(emptyList())
    override suspend fun setCalories(workoutId: Long, estimate: CalorieEstimate, source: String) = Unit
    override fun observeFinishedStamps(): Flow<List<FinishedWorkoutStamp>> = flowOf(emptyList())
    override suspend fun getFinishedContents(from: Instant): Map<Long, String> = emptyMap()
    override suspend fun setInsight(workoutId: Long, insight: String) = Unit
    override suspend fun logSets(workoutId: Long, workoutExerciseId: Long?, exerciseId: Long, sets: List<SetFact>, completedAt: Instant): Long =
        workoutExerciseId ?: 0
    override suspend fun deleteFinishedWorkout(workoutId: Long, exerciseIds: Collection<Long>): Boolean = false
    override fun observeCardioEntry(workoutExerciseId: Long): Flow<CardioEntry?> = flowOf(null)
    override suspend fun logCardio(workoutExerciseId: Long, values: CardioValues, completedAt: Instant) = Unit
    override fun observeStats(from: Instant, to: Instant): Flow<WorkoutStats> =
        flowOf(WorkoutStats(workouts = 0, timeTrained = Duration.ZERO, prs = 0))
    override suspend fun startWorkout(templateId: Long?, startedAt: Instant, discardRunningWorkoutId: Long?): Long = 0
    override fun observeSession(workoutId: Long): Flow<WorkoutSession?> = flowOf(null)
    override suspend fun addExercises(workoutId: Long, exerciseIds: List<Long>): List<Long> = emptyList()
    override suspend fun removeExercise(workoutExerciseId: Long) = Unit
    override suspend fun addSet(workoutExerciseId: Long) = Unit
    override suspend fun updateSetValues(setId: Long, weightKg: Double?, reps: Int?, durationSec: Int?) = Unit
    override suspend fun setCompleted(setId: Long, completedAt: Instant?, weightKg: Double?, reps: Int?, durationSec: Int?) = Unit
    override suspend fun deleteSet(setId: Long): RemovedSet? = null
    override suspend fun restoreSet(set: RemovedSet) = Unit
    override suspend fun updateStartTime(workoutId: Long, startedAt: Instant) = Unit
    override suspend fun finishWorkout(workoutId: Long, endedAt: Instant): Boolean = true
    override suspend fun updateFinishedTimes(workoutId: Long, startedAt: Instant, endedAt: Instant): Boolean = true
    override suspend fun refreshPersonalRecords(workoutId: Long) = Unit
    override suspend fun discardWorkout(workoutId: Long) = Unit
    override suspend fun getTrainingLog(): List<LoggedSetRecord> = emptyList()
    override suspend fun importWorkout(name: String, startedAt: Instant, endedAt: Instant, exercises: List<Pair<Long, List<SharedSet>>>): Long = 0
    override suspend fun hasWorkoutStartedAt(startedAt: Instant): Boolean = false
    override suspend fun finishEditing(workoutId: Long, exerciseIds: Collection<Long>, keepOpenSets: Boolean): Boolean = true
}
