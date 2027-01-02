package dev.saketanand.setwise.ui.workout

import androidx.lifecycle.SavedStateHandle
import dev.saketanand.setwise.domain.ai.ExerciseAssistant
import dev.saketanand.setwise.domain.ai.Heard
import dev.saketanand.setwise.domain.ai.ModelAvailability
import dev.saketanand.setwise.domain.ai.QuickLogInterpreter
import dev.saketanand.setwise.domain.model.CreateExerciseResult
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.NewExercise
import dev.saketanand.setwise.domain.model.RecentExercise
import dev.saketanand.setwise.domain.model.SessionExercise
import dev.saketanand.setwise.domain.model.SetFact
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.WorkoutSet
import dev.saketanand.setwise.domain.repository.ExerciseRepository
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import dev.saketanand.setwise.testing.FakeRestTimer
import dev.saketanand.setwise.testing.FakeSpeechInput
import dev.saketanand.setwise.testing.FakeUserSettingsRepository
import dev.saketanand.setwise.testing.StubWorkoutRepository
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The quick log while the on-device model takes its time over a line. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickLogReadingTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val repository = Workouts()
    private val model = FakeOnDeviceModel()
    private val speech = FakeSpeechInput(availability = ModelAvailability.Unavailable)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel() = ActiveWorkoutViewModel(
        WORKOUT_ID, repository, Noon, SavedStateHandle(),
        writeScope = backgroundScope,
        restTimer = FakeRestTimer(),
        restNotifications = {},
        quickLogInterpreter = QuickLogInterpreter(model, ExerciseAssistant(model)),
        exerciseRepository = Library,
        speechInput = speech,
        userSettings = FakeUserSettingsRepository(),
    ).also { vm -> backgroundScope.launch { vm.state.collect {} } }

    @Test
    fun `a set can be ticked off while the model reads the rest of a line`() = runTest(dispatcher) {
        val vm = viewModel()
        model.availability = ModelAvailability.Ready
        model.thinkingMs = 2_000
        vm.onAction(ActiveWorkoutAction.OnQuickLogSubmit("bench 3x8 at 60, $REST"))
        assertEquals(REST, vm.state.value.quickLog.preview?.next)
        assertEquals(0, model.requests.size) // code alone finds where the press begins
        vm.onAction(ActiveWorkoutAction.OnQuickLogConfirm)
        assertEquals(1, model.requests.size) // about the press, and still thinking
        assertEquals(1, repository.loggedSets.size)

        vm.onAction(ActiveWorkoutAction.OnSetDoneToggle(1, "60", "8"))
        assertEquals(1, repository.completions.size)
    }

    /** "bench 3x8 at 60" is added, and the model is thinking about the press for two seconds. */
    private fun TestScope.readingTheRest(): ActiveWorkoutViewModel {
        val vm = viewModel()
        model.availability = ModelAvailability.Ready
        model.thinkingMs = 2_000
        model.answer = { """{"sets": [{"weightKg": 40, "reps": 6, "seconds": 0}, {"weightKg": 40, "reps": 6, "seconds": 0}, {"weightKg": 40, "reps": 5, "seconds": 0}]}""" }
        vm.onAction(ActiveWorkoutAction.OnQuickLogSubmit("bench 3x8 at 60, $REST"))
        vm.onAction(ActiveWorkoutAction.OnQuickLogConfirm)
        vm.onAction(ActiveWorkoutAction.OnQuickLogEdited(REST)) // as the bar says when it's filled
        return vm
    }

    @Test
    fun `reading the rest of a line shows, and sending it meanwhile doesn't read it twice`() = runTest(dispatcher) {
        val vm = readingTheRest()
        assertEquals(QuickLogUi(isReading = true), vm.state.value.quickLog)

        advanceTimeBy(1_000)
        vm.onAction(ActiveWorkoutAction.OnQuickLogSubmit(REST))
        advanceTimeBy(1_001)
        assertEquals(listOf(6, 6, 5), vm.state.value.quickLog.preview?.sets?.map { it.reps })
        vm.onAction(ActiveWorkoutAction.OnQuickLogConfirm)
        advanceTimeBy(5_000)

        assertEquals(QuickLogUi(), vm.state.value.quickLog) // the card doesn't come back
        assertEquals(1, model.requests.size)
        assertEquals(2, repository.loggedSets.size)
    }

    @Test
    fun `speaking while the rest is read shows what's heard, not the rest's card`() = runTest(dispatcher) {
        speech.availability = ModelAvailability.Ready
        speech.script = listOf(Heard.Partial("one"), Heard.Partial("one two"))
        val vm = readingTheRest()

        vm.onAction(ActiveWorkoutAction.OnStartListening)
        advanceTimeBy(2_500)

        assertEquals(QuickLogUi(isListening = true, heard = "one two"), vm.state.value.quickLog)
    }

    @Test
    fun `typing something else while the rest is read drops it`() = runTest(dispatcher) {
        val vm = readingTheRest()

        vm.onAction(ActiveWorkoutAction.OnQuickLogEdited("treadmill 30 min"))
        assertEquals(QuickLogUi(), vm.state.value.quickLog)
        advanceTimeBy(5_000)
        assertEquals(QuickLogUi(), vm.state.value.quickLog)

        vm.onAction(ActiveWorkoutAction.OnQuickLogSubmit("treadmill 30 min"))
        assertEquals("Treadmill", vm.state.value.quickLog.preview?.exerciseName)
    }

    @Test
    fun `the rest can be sent again when adding the first exercise failed`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(ActiveWorkoutAction.OnQuickLogSubmit("bench 3x8 at 60, treadmill 30 min"))
        repository.failWrites = true
        vm.onAction(ActiveWorkoutAction.OnQuickLogConfirm)
        assertEquals(QuickLogUi(), vm.state.value.quickLog)

        repository.failWrites = false
        vm.onAction(ActiveWorkoutAction.OnQuickLogSubmit("treadmill 30 min"))
        assertEquals("Treadmill", vm.state.value.quickLog.preview?.exerciseName)
    }

    @Test
    fun `sets can be ticked off while the line is read for an exercise just picked`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(ActiveWorkoutAction.OnQuickLogSubmit("zercher 60 for 6, 6, 5"))
        vm.onAction(ActiveWorkoutAction.OnQuickLogFindExercise)
        model.availability = ModelAvailability.Ready
        model.thinkingMs = 2_000
        vm.onAction(ActiveWorkoutAction.OnExercisesPicked(listOf(99L)))
        // Coming back from the picker, the bar says its text again: still about the same line.
        vm.onAction(ActiveWorkoutAction.OnQuickLogEdited("zercher 60 for 6, 6, 5"))
        assertEquals(QuickLogUi(isReading = true), vm.state.value.quickLog)

        vm.onAction(ActiveWorkoutAction.OnSetDoneToggle(1, "60", "8"))
        assertEquals(1, repository.completions.size)
    }

    /** One workout with an open bench press and overhead press. */
    private class Workouts : StubWorkoutRepository() {
        val session = MutableStateFlow<WorkoutSession?>(
            WorkoutSession(WORKOUT_ID, "Push Day", null, Noon.now(), null, listOf(item(1, BENCH_PRESS), item(2, OVERHEAD_PRESS))),
        )
        val loggedSets = mutableListOf<List<SetFact>>()
        val completions = mutableListOf<Long>()
        var failWrites = false

        override fun observeSession(workoutId: Long): Flow<WorkoutSession?> = session

        override suspend fun logSets(workoutId: Long, workoutExerciseId: Long?, exerciseId: Long, sets: List<SetFact>, completedAt: Instant): Long {
            if (failWrites) error("Disk full")
            loggedSets += sets
            return checkNotNull(workoutExerciseId)
        }

        override suspend fun setCompleted(setId: Long, completedAt: Instant?, weightKg: Double?, reps: Int?, durationSec: Int?) {
            completions += setId
        }

        override suspend fun addExercises(workoutId: Long, exerciseIds: List<Long>): List<Long> {
            session.value = session.value?.let { it.copy(exercises = it.exercises + item(ADDED, exercise(exerciseIds.single(), "Zercher Squat"))) }
            return listOf(ADDED)
        }
    }

    private object Library : ExerciseRepository {
        private val exercises = listOf(BENCH_PRESS, OVERHEAD_PRESS, exercise(13, "Treadmill", ExerciseType.CARDIO))
        override fun observeExercises(query: String, muscleGroup: String?): Flow<List<Exercise>> = flowOf(exercises)
        override fun observeMuscleGroups(): Flow<List<String>> = flowOf(emptyList())
        override fun observeRecentExercises(limit: Int): Flow<List<RecentExercise>> = flowOf(emptyList())
        override fun observeExerciseCount(): Flow<Int> = flowOf(exercises.size)
        override suspend fun createExercise(exercise: NewExercise): CreateExerciseResult = CreateExerciseResult.Created(0)
        override suspend fun getExercises(ids: List<Long>): List<Exercise> = emptyList()
        override fun observeExercise(id: Long): Flow<Exercise?> = flowOf(null)
    }

    private object Noon : DateProvider {
        override val zone: ZoneId = ZoneId.of("Asia/Kolkata")
        override fun now(): Instant = LocalDate.of(2026, 10, 3).atTime(12, 0).atZone(zone).toInstant()
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(2026, 10, 3))
    }

    private companion object {
        const val WORKOUT_ID = 7L
        const val ADDED = 500L
        const val REST = "overhead press 40 for 6, 6, 5"
        val BENCH_PRESS = exercise(10, "Bench Press")
        val OVERHEAD_PRESS = exercise(11, "Overhead Press")

        /** With one open set, which has the item's id. */
        fun item(id: Long, exercise: Exercise) = SessionExercise(id, exercise, listOf(WorkoutSet(id, 1, null, null, null, isCompleted = false, isPr = false)), emptyList())

        fun exercise(id: Long, name: String, type: ExerciseType = ExerciseType.STRENGTH) =
            Exercise(id, name, type, "Chest", "Barbell", 120, isTimed = false, isCustom = false, metrics = null, calorieMethod = null, met = null)
    }
}
