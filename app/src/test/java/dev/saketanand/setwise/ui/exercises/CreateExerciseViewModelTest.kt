package dev.saketanand.setwise.ui.exercises

import androidx.lifecycle.SavedStateHandle
import dev.saketanand.setwise.domain.ai.ExerciseAssistant
import dev.saketanand.setwise.domain.ai.ModelAvailability
import dev.saketanand.setwise.domain.ai.SuggestionSource
import dev.saketanand.setwise.domain.model.CreateExerciseResult
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.NewExercise
import dev.saketanand.setwise.domain.model.RecentExercise
import dev.saketanand.setwise.domain.repository.ExerciseRepository
import dev.saketanand.setwise.testing.FakeExerciseEditor
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import dev.saketanand.setwise.ui.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateExerciseViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = FakeExerciseRepository()
    private val model = FakeOnDeviceModel()
    private val editor = FakeExerciseEditor()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(name: String = "", handle: SavedStateHandle = SavedStateHandle(), exerciseId: Long = Route.NEW_EXERCISE_ID) =
        CreateExerciseViewModel(name, repository, ExerciseAssistant(model), handle, editor, exerciseId).also { vm ->
            backgroundScope.launch { vm.state.collect {} }
            advanceUntilIdle()
        }

    @Test
    fun `starts with the picker's search and its suggested details`() = runTest(dispatcher) {
        val vm = viewModel(name = "zercher squat")
        assertEquals("zercher squat", vm.state.value.name)
        // No model here: the keywords suggest Quads, so it can be created as is.
        assertEquals("Quads", vm.state.value.muscleGroup)
        assertEquals(SuggestionSource.Keywords, vm.state.value.suggestionSource)
        assertTrue(vm.state.value.canCreate)

        vm.onAction(CreateExerciseAction.OnCreateClick)
        advanceUntilIdle()
        assertEquals(CreateExerciseEvent.Done(99), vm.events.first())
        assertEquals(NewExercise("zercher squat", ExerciseType.STRENGTH, false, "Quads", "Barbell", 120), repository.created.single())
    }

    @Test
    fun `a name nothing is known about needs a muscle group`() = runTest(dispatcher) {
        val vm = viewModel(name = "jefferson thing")
        assertEquals(null, vm.state.value.suggestionSource)
        assertFalse(vm.state.value.canCreate)

        vm.onAction(CreateExerciseAction.OnMuscleGroupClick("Back"))
        advanceUntilIdle()
        assertTrue(vm.state.value.canCreate)
    }

    @Test
    fun `suggestions never change a field the user picked`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(CreateExerciseAction.OnEquipmentClick("Dumbbell"))
        vm.onAction(CreateExerciseAction.OnNameChange("cable curl"))
        advanceUntilIdle()

        assertEquals("Dumbbell", vm.state.value.equipment) // kept
        assertEquals("Biceps", vm.state.value.muscleGroup) // suggested
    }

    @Test
    fun `a new name drops what was suggested for the old one`() = runTest(dispatcher) {
        val vm = viewModel(name = "side plank with a dumbbell")
        assertEquals(listOf(ExerciseKindOption.Timed, "Core", "Dumbbell"), vm.state.value.run { listOf(kind, muscleGroup, equipment) })

        vm.onAction(CreateExerciseAction.OnNameChange("zercher squat")) // says nothing about equipment
        advanceUntilIdle()
        assertEquals(listOf(ExerciseKindOption.WeightReps, "Quads", "Barbell"), vm.state.value.run { listOf(kind, muscleGroup, equipment) })

        vm.onAction(CreateExerciseAction.OnNameChange("jefferson thing")) // says nothing at all
        advanceUntilIdle()
        assertEquals(null, vm.state.value.muscleGroup)
        assertEquals(null, vm.state.value.suggestionSource)
        assertFalse("with a muscle group from another name", vm.state.value.canCreate)
    }

    @Test
    fun `a new name keeps what the user picked and the rest they set`() = runTest(dispatcher) {
        val vm = viewModel(name = "db bench press")
        vm.onAction(CreateExerciseAction.OnMuscleGroupClick("Triceps"))
        vm.onAction(CreateExerciseAction.OnKindClick(ExerciseKindOption.Bodyweight))
        vm.onAction(CreateExerciseAction.OnRestChange(+1))
        advanceUntilIdle()
        val rest = vm.state.value.restSec

        vm.onAction(CreateExerciseAction.OnNameChange("jefferson thing"))
        advanceUntilIdle()

        assertEquals(listOf(ExerciseKindOption.Bodyweight, "Triceps", rest), vm.state.value.run { listOf(kind, muscleGroup, restSec) })
    }

    @Test
    fun `a rest set by hand stays when a new name changes the type`() = runTest(dispatcher) {
        val vm = viewModel(name = "side plank with a dumbbell") // a timed hold: 1:00
        vm.onAction(CreateExerciseAction.OnRestChange(+2))
        vm.onAction(CreateExerciseAction.OnNameChange("jefferson thing")) // says nothing, as when typing a new name
        advanceUntilIdle()
        assertEquals(ExerciseKindOption.WeightReps to 90, vm.state.value.run { kind to restSec })

        vm.onAction(CreateExerciseAction.OnNameChange("treadmill thing"))
        advanceUntilIdle()
        assertEquals(ExerciseKindOption.Cardio to 0, vm.state.value.run { kind to restSec }) // no rest to see or set

        vm.onAction(CreateExerciseAction.OnNameChange("side plank with a dumbbell"))
        advanceUntilIdle()
        assertEquals(ExerciseKindOption.Timed to 90, vm.state.value.run { kind to restSec })

        // A type picked by hand brings its own, and that one isn't the user's.
        vm.onAction(CreateExerciseAction.OnKindClick(ExerciseKindOption.Bodyweight))
        advanceUntilIdle()
        assertEquals(90, vm.state.value.restSec)
        vm.onAction(CreateExerciseAction.OnKindClick(ExerciseKindOption.WeightReps))
        advanceUntilIdle()
        assertEquals(120, vm.state.value.restSec)
    }

    @Test
    fun `a rest set by hand doesn't hide where the suggestion is from, picking all of it does`() = runTest(dispatcher) {
        val vm = viewModel(name = "zercher squat")
        vm.onAction(CreateExerciseAction.OnRestChange(+1))
        vm.onAction(CreateExerciseAction.OnKindClick(ExerciseKindOption.WeightReps))
        vm.onAction(CreateExerciseAction.OnRestChange(+1))
        vm.onAction(CreateExerciseAction.OnMuscleGroupClick("Back"))
        advanceUntilIdle()
        assertEquals(SuggestionSource.Keywords, vm.state.value.suggestionSource) // the equipment still is

        vm.onAction(CreateExerciseAction.OnEquipmentClick("Dumbbell"))
        advanceUntilIdle()
        assertEquals(null, vm.state.value.suggestionSource)
    }

    @Test
    fun `with the model, its details are suggested`() = runTest(dispatcher) {
        model.availability = ModelAvailability.Ready
        model.answer = { """{"muscleGroup": "Shoulders", "logging": "timed hold", "equipment": "Bodyweight"}""" }

        val vm = viewModel(name = "landmine thing") // nothing the keywords know

        assertEquals(ExerciseKindOption.Timed, vm.state.value.kind)
        assertEquals("Shoulders", vm.state.value.muscleGroup)
        assertEquals(SuggestionSource.Model, vm.state.value.suggestionSource)
    }

    @Test
    fun `a similar library exercise is offered, and the same name can't be created`() = runTest(dispatcher) {
        val vm = viewModel(name = "bench")
        assertEquals("Bench Press (Barbell)", vm.state.value.match?.name)
        assertFalse(vm.state.value.isNameTaken)

        vm.onAction(CreateExerciseAction.OnNameChange("bench press (barbell)"))
        advanceUntilIdle()
        vm.onAction(CreateExerciseAction.OnMuscleGroupClick("Chest"))
        advanceUntilIdle()
        assertTrue(vm.state.value.isNameTaken)
        assertFalse(vm.state.value.canCreate)

        vm.onAction(CreateExerciseAction.OnUseMatchClick)
        assertEquals(CreateExerciseEvent.Done(1), vm.events.first())
    }

    @Test
    fun `changing how it's logged brings its usual equipment and rest`() = runTest(dispatcher) {
        val vm = viewModel(name = "Dead hang")

        vm.onAction(CreateExerciseAction.OnKindClick(ExerciseKindOption.Timed))
        advanceUntilIdle()
        assertEquals("Bodyweight", vm.state.value.equipment)
        assertEquals(60, vm.state.value.restSec)

        vm.onAction(CreateExerciseAction.OnRestChange(+2))
        advanceUntilIdle()
        assertEquals(90, vm.state.value.restSec)

        vm.onAction(CreateExerciseAction.OnKindClick(ExerciseKindOption.Cardio))
        advanceUntilIdle()
        assertTrue(vm.state.value.canCreate) // cardio needs no muscle group
    }

    @Test
    fun `editing starts from the exercise, keeps how it's logged, and saves`() = runTest(dispatcher) {
        val vm = viewModel(exerciseId = TYPO.id)
        val state = vm.state.value
        assertTrue(state.isEditing)
        assertEquals("Bnech press", state.name)
        assertEquals("Dumbbell", state.equipment)
        assertEquals(90, state.restSec)
        assertEquals(null, state.suggestionSource) // nothing suggested over its details
        assertEquals(null, state.match) // nor "Already in your library?"

        vm.onAction(CreateExerciseAction.OnKindClick(ExerciseKindOption.Cardio)) // can't change
        vm.onAction(CreateExerciseAction.OnNameChange("Bench Press (Barbell)"))
        advanceUntilIdle()
        assertTrue(vm.state.value.isNameTaken)
        assertFalse(vm.state.value.canCreate)

        vm.onAction(CreateExerciseAction.OnNameChange("Bench press"))
        vm.onAction(CreateExerciseAction.OnMuscleGroupClick("Quads"))
        advanceUntilIdle()
        vm.onAction(CreateExerciseAction.OnCreateClick)
        advanceUntilIdle()

        assertEquals(CreateExerciseEvent.Done(TYPO.id), vm.events.first())
        assertEquals(TYPO.id to NewExercise("Bench press", ExerciseType.STRENGTH, false, "Quads", "Dumbbell", 90), editor.edited.single())
        assertTrue(repository.created.isEmpty())
    }

    private companion object {
        val TYPO = Exercise(5, "Bnech press", ExerciseType.STRENGTH, "Chest", "Dumbbell", 90, false, true, null, null, null)
    }

    private class FakeExerciseRepository : ExerciseRepository {
        private val library = listOf(exercise(1, "Bench Press (Barbell)"), exercise(2, "Bench Press (Dumbbell)"))
        val created = mutableListOf<NewExercise>()

        override fun observeExercises(query: String, muscleGroup: String?): Flow<List<Exercise>> =
            flowOf(library.filter { it.name.contains(query, ignoreCase = true) })
        override fun observeMuscleGroups(): Flow<List<String>> = flowOf(listOf("Chest", "Quads", "Cardio"))
        override fun observeRecentExercises(limit: Int): Flow<List<RecentExercise>> = flowOf(emptyList())
        override fun observeExerciseCount(): Flow<Int> = flowOf(library.size)
        override suspend fun createExercise(exercise: NewExercise): CreateExerciseResult {
            created += exercise
            return CreateExerciseResult.Created(99)
        }
        override suspend fun getExercises(ids: List<Long>): List<Exercise> = emptyList()
        override fun observeExercise(id: Long): Flow<Exercise?> = flowOf(TYPO.takeIf { it.id == id })

        private companion object {
            fun exercise(id: Long, name: String) =
                Exercise(id, name, ExerciseType.STRENGTH, "Chest", "Barbell", 120, false, false, null, null, null)
        }
    }
}
