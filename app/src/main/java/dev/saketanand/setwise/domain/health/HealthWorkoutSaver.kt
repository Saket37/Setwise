package dev.saketanand.setwise.domain.health

import dev.saketanand.setwise.domain.model.FinishedWorkoutStamp
import dev.saketanand.setwise.domain.repository.WorkoutRepository
import dev.saketanand.setwise.util.DateProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Part of [HealthSync]: makes Health Connect's copy of the workouts match the app's. */
internal class HealthWorkoutSaver(
    private val store: HealthStore,
    private val preferences: HealthPreferences,
    private val workoutRepository: WorkoutRepository,
    private val dateProvider: DateProvider,
) {
    /** Held while workouts are saved, and while the history is replaced. */
    private val history = Mutex()

    /** @param stamps every finished workout. */
    suspend fun bringInStep(stamps: List<FinishedWorkoutStamp>) = history.withLock {
        val saved = preferences.savedWorkouts()
        deleteMissing(stamps, saved)
        saveChanges(stamps, saved)
    }

    /** See [HealthSync.whileHistoryIsReplaced]. */
    suspend fun whileHistoryIsReplaced(replace: suspend () -> Unit) = history.withLock {
        val before = starts()
        replace()
        val after = starts()
        val saved = preferences.savedWorkouts()
        // Kept under an id no workout has, so the next pass deletes them, however long that takes.
        var spare = minOf(0, saved.keys.minOrNull() ?: 0)
        saved.filterKeys { it in after && after[it] != before[it] }.forEach { (id, workout) ->
            preferences.remember(--spare, workout)
            preferences.forget(id)
        }
    }

    private suspend fun starts() = workoutRepository.observeFinishedStamps().first().associate { it.id to it.startedAt }

    /** Deleted here: deleted there too. */
    private suspend fun deleteMissing(stamps: List<FinishedWorkoutStamp>, saved: Map<Long, SavedWorkout>) {
        val present = stamps.mapTo(HashSet()) { it.id }
        saved.filterKeys { it !in present }.forEach { (id, workout) ->
            attempt("Deleting workout $id") {
                store.delete(workout.recordId)
                preferences.forget(id)
            }
        }
    }

    /** Each on its own, so one that Health Connect refuses doesn't hold up the others. */
    private suspend fun saveChanges(stamps: List<FinishedWorkoutStamp>, saved: Map<Long, SavedWorkout>) {
        val since = preferences.settings.first().savingSince ?: return
        // One saved before stays in step, also when its start was moved to before then.
        val ours = stamps.filter { it.hasLength && (it.startedAt >= since || it.id in saved) }
        val contents = workoutRepository.getFinishedContents(from = ours.minOfOrNull { it.startedAt } ?: return)
        ours.forEach { stamp ->
            val content = contents[stamp.id]?.hashCode() ?: return@forEach
            val before = saved[stamp.id]
            if (before?.content == content) return@forEach
            attempt("Saving workout ${stamp.id}") {
                val session = workoutRepository.observeSession(stamp.id).first() ?: return@attempt
                if (session.startedAt != stamp.startedAt) return@attempt // changed meanwhile: comes again
                val record = SavedWorkout(
                    // Not just the id: after a reinstall ids start over, and would overwrite older workouts there.
                    recordId = before?.recordId ?: "workout-${stamp.id}-${stamp.startedAt.epochSecond}",
                    // Not just the time: after the clock is set back, changes would be ignored.
                    version = maxOf(dateProvider.now().toEpochMilli(), (before?.version ?: 0) + 1),
                    content = content,
                )
                store.save(WorkoutToSave(record.recordId, record.version, session))
                preferences.remember(stamp.id, record)
            }
        }
    }
}
