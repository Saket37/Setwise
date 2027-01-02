package dev.saketanand.setwise.domain.health

import android.util.Log
import dev.saketanand.setwise.domain.model.BodyRules
import dev.saketanand.setwise.domain.model.CalorieEstimate
import dev.saketanand.setwise.domain.model.CalorieFormula
import dev.saketanand.setwise.domain.model.FinishedWorkoutStamp
import dev.saketanand.setwise.domain.repository.BodyRepository
import dev.saketanand.setwise.domain.repository.UserSettingsRepository
import dev.saketanand.setwise.domain.repository.WorkoutRepository
import dev.saketanand.setwise.util.DateProvider
import java.time.Duration
import kotlin.math.roundToInt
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
import kotlinx.coroutines.flow.first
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
    private val userSettings: UserSettingsRepository,
    private val bodyRepository: BodyRepository,
    private val dateProvider: DateProvider,
) {
    private val workoutSaver = HealthWorkoutSaver(store, preferences, workoutRepository, dateProvider)
    private val refreshes = MutableStateFlow(0)

    fun start(scope: CoroutineScope) {
        scope.launch { run() }
    }

    /**
     * Looks again: the app is back on screen (a watch may have sent its heart rate meanwhile; apps
     * can only read while on screen), or a switch or permission changed.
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
        launch { keepCaloriesFromHeartRate() }
        launch { keepBodyWeight() }
    }

    private suspend fun keepWorkoutsSaved() = whileOn(HealthFeature.SaveWorkouts) { workoutRepository.observeFinishedStamps() }
        .eachPass("Saving workouts") { stamps -> workoutSaver.bringInStep(stamps) }

    private suspend fun keepCaloriesFromHeartRate() = whileOn(HealthFeature.HeartRate) {
        combine(
            // Once a workout has the app's own estimate, so the two don't write over each other.
            workoutRepository.observeFinishedStamps()
                .map { stamps -> stamps.filter { it.calories != null && it.hasLength } }
                .distinctUntilChanged(),
            userSettings.settings.map { listOf(it.sex, it.birthYear, it.bodyWeightKg) }.distinctUntilChanged(),
        ) { stamps, _ -> stamps }
    }.eachPass("Calories from heart rate") { stamps ->
        val person = person() ?: return@eachPass
        val now = dateProvider.now()
        stamps.filter { it.endedAt > now - if (it.caloriesSource == HeartRateCalories.SOURCE) SETTLED_AFTER else HEART_RATE_WINDOW }.forEach { stamp ->
            attempt("Heart rate of workout ${stamp.id}") { estimate(stamp, person) }
        }
    }

    private suspend fun estimate(stamp: FinishedWorkoutStamp, person: HeartRateCalories.Person) {
        val measured = store.heartRate(stamp.startedAt, stamp.endedAt)
            .mapNotNull { HeartRateCalories.estimate(it, stamp.startedAt, stamp.endedAt, person) }
            .maxByOrNull { it.coverage } ?: return
        val session = workoutRepository.observeSession(stamp.id).first() ?: return
        if (session.startedAt != stamp.startedAt || session.endedAt != stamp.endedAt) return // corrected meanwhile: comes again
        val formula = CalorieFormula.estimate(session, person.weightKg, (person.restingKcalPerMinute * MINUTES_PER_DAY).roundToInt()) ?: return
        // Far off: these weren't the workout's real times (it was logged afterwards), or the watch misread.
        if (measured.kcal < formula.kcal * PLAUSIBLE.start || measured.kcal > formula.kcal * PLAUSIBLE.endInclusive) {
            Log.i(TAG, "Workout ${stamp.id}: its heart rate doesn't fit what was logged, so it isn't used")
            return
        }
        if (session.caloriesSource == HeartRateCalories.SOURCE && session.calories == measured.kcal) return // nothing new
        workoutRepository.setCalories(stamp.id, CalorieEstimate(measured.kcal, session.intensity ?: formula.intensity), HeartRateCalories.SOURCE)
    }

    /** Null while the profile lacks the age, sex or weight the equation needs. */
    private suspend fun person(): HeartRateCalories.Person? {
        val settings = userSettings.settings.first()
        val today = dateProvider.now().atZone(dateProvider.zone).toLocalDate()
        val weight = settings.bodyWeightKg ?: return null
        val bmr = BodyRules.bmr(bodyRepository.observeMeasurements().first(), settings, today)?.kcal
        return HeartRateCalories.Person(
            sex = settings.sex ?: return null,
            ageYears = settings.ageOn(today) ?: return null,
            weightKg = weight,
            restingKcalPerMinute = CalorieFormula.kcalPerMetHour(weight, bmr) / MINUTES_PER_HOUR,
        )
    }

    private suspend fun keepBodyWeight() = whileOn(HealthFeature.BodyWeight) { MutableStateFlow(Unit) }
        .eachPass("Body weight") {
            val newest = store.latestBodyWeight(since = dateProvider.now() - READABLE_HISTORY) ?: return@eachPass
            val last = preferences.settings.first().lastBodyWeightAt
            if (last != null && newest.at <= last) return@eachPass
            // One typed in or checked in the app later counts for more than an older scale reading.
            val typedLater = userSettings.settings.first().bodyWeightAt?.isBefore(newest.at) == false
            val day = newest.at.atZone(dateProvider.zone).toLocalDate()
            val checkedLater = bodyRepository.observeMeasurements().first().any { check -> check.weightKg != null && check.measuredOn > day }
            if (!typedLater && !checkedLater) userSettings.setBodyWeightKg((newest.kg * TENTHS).roundToInt() / TENTHS, newest.at)
            preferences.setLastBodyWeightAt(newest.at)
        }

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

        /** A watch can take days to send its readings; older workouts keep the estimate they have. */
        val HEART_RATE_WINDOW: Duration = Duration.ofDays(7)

        /** It can also send them in parts: what the first gave is worked out again until then. */
        val SETTLED_AFTER: Duration = Duration.ofDays(1)

        /** Apps may read only what was recorded in the 30 days before they were allowed to. */
        val READABLE_HISTORY: Duration = Duration.ofDays(30)

        /** The heart rate's calories may be this much of the formula's, which only knows sets and times. */
        val PLAUSIBLE = 0.5..3.0
        const val TENTHS = 10.0
        const val MINUTES_PER_HOUR = 60.0
        const val MINUTES_PER_DAY = 1440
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
