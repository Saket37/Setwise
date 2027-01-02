package dev.saketanand.setwise.ui.workout

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The quick log from the bar to the database, with the real screen, ViewModel and repositories. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp")
class QuickLogFlowTest {

    @get:Rule val compose = createComposeRule()

    private val writeThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val writeScope = CoroutineScope(SupervisorJob() + writeThread)
    private lateinit var db: SetwiseDatabase
    private lateinit var workouts: WorkoutRepositoryImpl
    private var workoutId = 0L

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SetwiseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        workouts = WorkoutRepositoryImpl(db, db.workoutDao(), db.templateDao())
        db.exerciseDao().insert(ExerciseEntity(0, "Bench Press", ExerciseType.STRENGTH, "Chest", "Barbell", 120))
        db.exerciseDao().insert(ExerciseEntity(0, "Back Squat", ExerciseType.STRENGTH, "Quads", "Barbell", 120))
        db.exerciseDao().insert(ExerciseEntity(0, "Treadmill", ExerciseType.CARDIO, "Cardio", "Machine", 0))
        workoutId = workouts.startWorkout(templateId = null, startedAt = Dates.now())
    }

    @After
    fun tearDown() {
        writeScope.cancel()
        writeThread.close()
        db.close()
    }

    @Test
    fun eachExerciseOfALineIsLoggedUnderItsOwnName() {
        open()
        type("bench 3x8 at 60 felt easy, squat 2x5 at 100, treadmill 30 min 5 km")
        until("the bench card") { isShown("Next: “squat 2x5 at 100, treadmill 30 min 5 km”") }
        compose.onNodeWithText("Not read: “felt easy”").assertExists()

        compose.onNodeWithText("Add 3 sets").performClick()
        until("the squat card") { isShown("Next: “treadmill 30 min 5 km”") }
        assertEquals("squat 2x5 at 100, treadmill 30 min 5 km", bar())
        compose.onNodeWithText("Add 2 sets").performClick()
        until("the treadmill card") { isShown("Matched from “treadmill” · adds it to this workout") }
        assertEquals("treadmill 30 min 5 km", bar())
        compose.onNodeWithText("Log cardio").performClick()
        until("all three logged") { logged().size == 3 }

        assertEquals(
            listOf("Bench Press" to List(3) { "60.0x8" }, "Back Squat" to List(2) { "100.0x5" }, "Treadmill" to listOf("1800s 5.0km")),
            logged(),
        )
        until("an empty bar") { bar().isEmpty() }
        assertEquals(false, isShown("Understood as"))
    }

    @Test
    fun theRestStaysInTheBarWhenItsCardIsDropped() {
        open()
        type("bench 3x8 at 60, squat 2x5 at 100")
        until("the bench card") { isShown("Add 3 sets") }
        compose.onNodeWithText("Add 3 sets").performClick()
        until("the squat card") { isShown("Add 2 sets") }

        compose.onNodeWithText("Edit").performClick()
        until("no card") { !isShown("Understood as") }

        assertEquals("squat 2x5 at 100", bar())
        assertEquals(listOf("Bench Press" to List(3) { "60.0x8" }), logged())
    }

    @Test
    fun warmUpAndCoolDownOnTheSameMachineAreBothKept() {
        open()
        type("treadmill 5 min")
        until("the warm-up's card") { isShown("Log cardio") }
        compose.onNodeWithText("Log cardio").performClick()
        until("the warm-up") { logged().size == 1 }

        type("treadmill 20 min 3 km")
        until("the cool-down's card") { isShown("Matched from “treadmill” · adds it to this workout") }
        compose.onNodeWithText("Log cardio").performClick()
        until("both") { logged().size == 2 }

        assertEquals(listOf("Treadmill" to listOf("300s nullkm"), "Treadmill" to listOf("1200s 3.0km")), logged())
    }

    private fun open() {
        val model = FakeOnDeviceModel()
        val vm = ActiveWorkoutViewModel(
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
        )
        compose.setContent {
            SetwiseTheme {
                ActiveWorkoutScreenRoot(
                    pickedExerciseIds = null,
                    onPickedExercisesConsumed = {},
                    onAddExercises = {},
                    onFindExercise = {},
                    onOpenCardioEntry = {},
                    onOpenExercise = {},
                    onFinished = {},
                    onMinimize = {},
                    viewModel = vm,
                )
            }
        }
        until("the workout") { isShown("Discard workout") }
    }

    private fun type(line: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(line)
        compose.onNodeWithContentDescription("Read it").performClick()
    }

    private fun bar(): String =
        compose.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun isShown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** Each exercise with its done sets, as stored. */
    private fun logged() = runBlocking {
        workouts.observeSession(workoutId).first()!!.exercises.map { item ->
            item.exercise.name to item.sets.filter { it.isCompleted }.map { set ->
                set.reps?.let { "${set.weightKg}x$it" } ?: "${set.cardio?.durationSec}s ${set.cardio?.distanceKm}km"
            }
        }.filter { it.second.isNotEmpty() }
    }

    /** Room and the write queue run on their own threads, so wait for what they do. */
    private fun until(what: String, condition: () -> Boolean) = compose.waitUntil(what, 10_000) {
        ShadowLooper.idleMainLooper()
        condition()
    }

    private object Dates : DateProvider {
        override val zone: ZoneId = ZoneId.of("Asia/Kolkata")
        override fun now(): Instant = LocalDate.of(2026, 10, 3).atTime(18, 30).atZone(zone).toInstant()
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(2026, 10, 3))
    }
}
