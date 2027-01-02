package dev.saketanand.setwise.ui.workout

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.saketanand.setwise.data.local.SetwiseDatabase
import dev.saketanand.setwise.data.local.entity.ExerciseEntity
import dev.saketanand.setwise.data.repository.ExerciseRepositoryImpl
import dev.saketanand.setwise.data.repository.WorkoutRepositoryImpl
import dev.saketanand.setwise.domain.ai.ExerciseAssistant
import dev.saketanand.setwise.domain.ai.ModelAvailability
import dev.saketanand.setwise.domain.ai.QuickLogInterpreter
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import dev.saketanand.setwise.testing.FakeRestTimer
import dev.saketanand.setwise.testing.FakeSpeechInput
import dev.saketanand.setwise.testing.FakeUserSettingsRepository
import dev.saketanand.setwise.ui.designsystem.theme.SetwiseTheme
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Editing a finished workout from the screen to the database and back. The row, the ViewModel and
 * the repository each did their part right when #202 lost a set's reps between them.
 */
@RunWith(RobolectricTestRunner::class)
class EditFinishedWorkoutFlowTest {

    @get:Rule val compose = createComposeRule()

    private val writeThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val writeScope = CoroutineScope(SupervisorJob() + writeThread)
    private lateinit var db: SetwiseDatabase
    private lateinit var workouts: WorkoutRepositoryImpl
    private lateinit var vm: ActiveWorkoutViewModel
    private var workoutId = 0L
    private var saved = false
    private var closed = false

    /** A finished workout: one set of bench, 60 kg × 5. */
    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SetwiseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        workouts = WorkoutRepositoryImpl(db, db.workoutDao(), db.templateDao())
        val bench = db.exerciseDao().insert(ExerciseEntity(0, "Bench Press", ExerciseType.STRENGTH, "Chest", "Barbell", 120))
        workoutId = workouts.startWorkout(templateId = null, startedAt = Instant.ofEpochMilli(1_000))
        workouts.addExercises(workoutId, listOf(bench))
        workouts.setCompleted(storedSets().first().id, Instant.ofEpochMilli(2_000), 60.0, 5, null)
        workouts.finishWorkout(workoutId, Instant.ofEpochMilli(3_000))
        Unit
    }

    @After
    fun tearDown() {
        writeScope.cancel()
        writeThread.close()
        db.close()
    }

    @Test
    fun aSetAddedFromItsHintsKeepsItsRepsWhenTheWeightChanges() {
        open()
        compose.onNodeWithText("Add set").performScrollTo().performClick()
        until("the new row") { compose.onAllNodesWithContentDescription("Weight in kg, set 2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Set 2 done").performClick()
        until("set 2 ticked") { storedSets().last().isCompleted }
        until("its row filled") { vm.state.value.exercises.single().sets.last().isCompleted }

        compose.onNodeWithContentDescription("Weight in kg, set 2").performTextReplacement("62.5")
        until("the weight saved") { storedSets().last().weightKg == 62.5 }
        save()

        assertEquals(listOf(60.0 to 5, 62.5 to 5), storedSets().map { it.weightKg to it.reps })
    }

    @Test
    fun savingWithAnEmptiedRepsFieldKeepsTheLoggedReps() {
        open()
        compose.onNodeWithContentDescription("Reps, set 1").performTextReplacement("1")
        until("1 saved") { storedSets().single().reps == 1 }
        compose.onNodeWithContentDescription("Reps, set 1").performTextClearance()
        until("the logged reps back") { storedSets().single().reps == 5 }
        save()

        assertEquals(listOf(60.0 to 5), storedSets().map { it.weightKg to it.reps })
    }

    @Test
    fun savingWithOnlyADotForTheWeightKeepsTheLoggedWeight() {
        open()
        compose.onNodeWithContentDescription("Weight in kg, set 1").performTextReplacement("62.5")
        until("62.5 saved and shown") { vm.state.value.exercises.single().sets.single().weight == "62.5" }
        compose.onNodeWithContentDescription("Weight in kg, set 1").performTextReplacement(".")
        save()

        // Not 62.5: like an emptied field, it means what was logged, the number the field shows in grey.
        assertEquals(listOf(60.0 to 5), storedSets().map { it.weightKg to it.reps })
    }

    @Test
    fun aWeightTypedByMistakeCanBeClearedFromASetLoggedWithoutOne() {
        runBlocking { workouts.setCompleted(storedSets().single().id, Instant.ofEpochMilli(2_000), null, 5, null) }
        open()
        compose.onNodeWithContentDescription("Weight in kg, set 1").performTextReplacement("60")
        until("60 saved and shown") { vm.state.value.exercises.single().sets.single().weight == "60" }
        compose.onNodeWithContentDescription("Weight in kg, set 1").performTextClearance()
        save()

        assertEquals(listOf(null to 5), storedSets().map { it.weightKg to it.reps })
    }

    @Test
    fun repsTypedDownToZeroGoBackToTheLoggedReps() {
        open()
        compose.onNodeWithContentDescription("Reps, set 1").performTextReplacement("1")
        until("1 saved and shown") { vm.state.value.exercises.single().sets.single().reps == "1" }
        compose.onNodeWithContentDescription("Reps, set 1").performTextReplacement("0")
        save()

        assertEquals(listOf(60.0 to 5), storedSets().map { it.weightKg to it.reps })
    }

    @Test
    fun savingWithAnOpenSetAsksAboutSavingNotFinishing() {
        open()
        compose.onNodeWithText("Add set").performScrollTo().performClick()
        until("the new row") { compose.onAllNodesWithContentDescription("Weight in kg, set 2").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Save changes?").assertExists()
        compose.onNodeWithText("1 set isn't ticked off and will be removed.").assertExists()
        compose.onNodeWithText("Finish").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals("nothing removed yet", 2, storedSets().size)

        compose.onNodeWithText("Save").performClick()
        compose.onAllNodesWithText("Save").onLast().performClick() // the dialog's
        until("saved") { saved }
        assertEquals(listOf(60.0 to 5), storedSets().map { it.weightKg to it.reps })
    }

    @Test
    fun savingWithEverythingUntickedKeepsEditingOrDeletesTheWorkout() {
        open()
        compose.onNodeWithContentDescription("Set 1 done").performClick()
        until("unticked") { vm.state.value.completedSets == 0 }

        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Keep editing").performClick()
        compose.waitForIdle()
        assertEquals("still there, as it was", 60.0 to 5, storedSets().single().let { it.weightKg to it.reps })

        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Delete workout").performClick()
        until("closed") { closed }
        assertEquals(null, runBlocking { workouts.observeSession(workoutId).first() })
    }

    private fun open() {
        val model = FakeOnDeviceModel()
        vm = ActiveWorkoutViewModel(
            workoutId = workoutId,
            workoutRepository = workouts,
            dateProvider = Dates,
            savedStateHandle = SavedStateHandle(),
            writeScope = writeScope,
            restTimer = FakeRestTimer(),
            restNotifications = { },
            quickLogInterpreter = QuickLogInterpreter(model, ExerciseAssistant(model)),
            exerciseRepository = ExerciseRepositoryImpl(db.exerciseDao()),
            speechInput = FakeSpeechInput(availability = ModelAvailability.Unavailable),
            userSettings = FakeUserSettingsRepository(),
            isEditingFinished = true,
        )
        compose.setContent {
            SetwiseTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) {
                    vm.events.collect { event ->
                        if (event is ActiveWorkoutEvent.Finished) saved = true
                        if (event == ActiveWorkoutEvent.Closed) closed = true
                    }
                }
                ActiveWorkoutScreen(uiState = state, onAction = vm::onAction)
            }
        }
        until("the workout") { compose.onAllNodesWithContentDescription("Reps, set 1").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun save() {
        compose.onNodeWithText("Save").performClick()
        until("saved") { saved }
    }

    private fun storedSets() = runBlocking { workouts.observeSession(workoutId).first()!!.exercises.single().sets }

    /** Room and the write queue run on their own threads, so wait for what they do. */
    private fun until(what: String, condition: () -> Boolean) = compose.waitUntil(what, 10_000) {
        ShadowLooper.idleMainLooper()
        condition()
    }

    private object Dates : DateProvider {
        override val zone: ZoneId = ZoneId.of("Asia/Kolkata")
        override fun now(): Instant = Instant.ofEpochMilli(10_000)
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(1970, 1, 1))
    }
}
