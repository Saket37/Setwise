package dev.saketanand.setwise.domain.health

import android.util.Log
import dev.saketanand.setwise.domain.repository.WorkoutRepository
import dev.saketanand.setwise.util.DateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Keeps Health Connect and the app in step, app-wide, for the features the user turned on. Started
 * once, in SetwiseApp. Whatever fails (no permission any more, Health Connect busy or updating) is
 * tried again on the next change or the next [refresh].
 */
class HealthSync(
    private val store: HealthStore,
    private val preferences: HealthPreferences,
    private val workoutRepository: WorkoutRepository,
    dateProvider: DateProvider,
) {
    private val workoutSaver = HealthWorkoutSaver(store, preferences, workoutRepository, dateProvider)
    private val refreshes = MutableStateFlow(0)

    fun start(scope: CoroutineScope) {
        scope.launch { run() }
    }

    /**
     * Looks again: the app is back on screen, or a switch or permission changed.
     */
    fun refresh() = refreshes.update { it + 1 }

    /**
     * For restoring a backup: runs [replace], which swaps the whole history, with no saving going on.
     * A backup brings its own workout ids, so afterwards one may belong to a different workout.
     */
    suspend fun whileHistoryIsReplaced(replace: suspend () -> Unit) = workoutSaver.whileHistoryIsReplaced(replace)

    /** Runs until cancelled. Separate from [start] for tests. */
    suspend fun run() = coroutineScope {
        launch { keepWorkoutsSaved() }
    }

    private suspend fun keepWorkoutsSaved() = whileOn(HealthFeature.SaveWorkouts) { workoutRepository.observeFinishedStamps() }
        .eachPass("Saving workouts") { stamps -> workoutSaver.bringInStep(stamps) }

    /** [source], again on each [refresh], while [feature] is turned on. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> whileOn(feature: HealthFeature, source: () -> Flow<T>): Flow<Pair<HealthFeature, T>> =
        preferences.settings.map { settings -> feature in settings.on }.distinctUntilChanged()
            .flatMapLatest { on -> if (on) combine(source(), refreshes) { value, _ -> feature to value } else emptyFlow() }

    /** One [pass] at a time and never cancelled midway; changes meanwhile give one more. Skipped while not allowed. */
    private suspend fun <T> Flow<Pair<HealthFeature, T>>.eachPass(what: String, pass: suspend (T) -> Unit) = conflate()
        .onEach { (feature, value) ->
            attempt(what) { if (store.availability() == HealthAvailability.Available && feature in store.allowed()) pass(value) }
        }
        .catch { e -> Log.e(TAG, "$what stopped", e) }
        .collect()

    private companion object {
        const val TAG = "HealthSync"
    }
}

/** Runs [block]; a failure is only logged. Health Connect and Room don't narrow what they throw. */
@Suppress("TooGenericExceptionCaught")
internal suspend fun attempt(what: String, block: suspend () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("HealthSync", "$what failed; tried again later", e)
    }
}
