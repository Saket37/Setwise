package dev.saketanand.setwise.data.seed

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import dev.saketanand.setwise.data.local.SetwiseDatabase
import dev.saketanand.setwise.data.local.entity.ExerciseEntity
import dev.saketanand.setwise.data.local.entity.SetEntity
import dev.saketanand.setwise.data.local.entity.TemplateEntity
import dev.saketanand.setwise.data.local.entity.TemplateExerciseEntity
import dev.saketanand.setwise.data.local.entity.WorkoutEntity
import dev.saketanand.setwise.data.local.entity.WorkoutExerciseEntity
import dev.saketanand.setwise.domain.model.ExerciseType
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The real exercises.json (version 3: 203 exercises, 43 renames) into an in-memory database. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ExerciseSeederTest {

    @get:Rule val folder = TemporaryFolder()

    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, SetwiseDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.exerciseDao()
    private val preferences by lazy {
        SeedPreferences(PreferenceDataStoreFactory.create(produceFile = { File(folder.root, "seed.preferences_pb") }))
    }

    @After fun tearDown() = db.close()

    private fun TestScope.seeder() =
        ExerciseSeeder(context, dao, preferences, Json { ignoreUnknownKeys = true }, UnconfinedTestDispatcher(testScheduler))

    @Test
    fun `a first launch seeds the whole library and remembers its version`() = runTest {
        seeder().seedIfNeeded()

        assertEquals(203, dao.count())
        assertEquals(3, preferences.exerciseSeedVersion())
    }

    @Test
    fun `the same version isn't seeded again`() = runTest {
        preferences.setExerciseSeedVersion(3)

        seeder().seedIfNeeded()

        assertEquals(0, dao.count())
    }

    @Test
    fun `an older library's exercises are renamed in place, keeping their history`() = runTest {
        preferences.setExerciseSeedVersion(1)
        val dumbbellPress = dao.insert(builtIn("Incline Dumbbell Press"))
        val mine = dao.insert(builtIn("Dumbbell Fly").copy(isCustom = true)) // someone's own: left alone

        seeder().seedIfNeeded()

        assertEquals(dumbbellPress, dao.findByNameIgnoringCase("Incline Bench Press (Dumbbell)")?.id) // same id: same history
        assertNull(dao.findByNameIgnoringCase("Incline Dumbbell Press"))
        assertEquals(mine, dao.findByNameIgnoringCase("Dumbbell Fly")?.id)
        assertEquals(204, dao.count()) // the library, plus their own
        assertEquals(3, preferences.exerciseSeedVersion())
    }

    @Test
    fun `an exercise that was there twice becomes one, with the workouts and templates of both`() = runTest {
        preferences.setExerciseSeedVersion(2)
        val old = dao.insert(builtIn("Kettlebell Goblet Squat"))
        val kept = dao.insert(builtIn("Goblet Squat (Kettlebell)"))
        val other = dao.insert(builtIn("Bench Press (Barbell)"))
        val workouts = db.workoutDao()
        listOf(old, kept, other).forEachIndexed { i, exercise ->
            val workout = workouts.insertWorkout(WorkoutEntity(name = "W$i", startedAt = 1_000L * (i + 1), endedAt = 1_000L * (i + 1) + 500))
            val item = workouts.insertWorkoutExercise(WorkoutExerciseEntity(workoutId = workout, exerciseId = exercise, position = 0))
            workouts.insertSets(listOf(SetEntity(workoutExerciseId = item, setNumber = 1, weightKg = 16.0 + i, reps = 10, isCompleted = true)))
        }
        val templates = db.templateDao()
        val both = templates.insertTemplate(TemplateEntity(name = "Both", createdAt = 1))
        val one = templates.insertTemplate(TemplateEntity(name = "One", createdAt = 2))
        templates.insertTemplateExercises(
            listOf(both to kept, both to old, one to old).mapIndexed { i, (template, exercise) ->
                TemplateExerciseEntity(templateId = template, exerciseId = exercise, position = i, targetSets = 3)
            },
        )

        seeder().seedIfNeeded()

        assertNull(dao.getByName("Kettlebell Goblet Squat"))
        assertEquals(kept, dao.getByName("Goblet Squat (Kettlebell)")?.id)
        assertEquals(listOf(other to 18.0, kept to 17.0, kept to 16.0), workouts.getTrainingLog().map { it.exerciseId to it.weightKg })
        // Once in a template that had both.
        assertEquals(listOf(both to kept, one to kept), templateExercises())
        assertEquals(203, dao.count())
    }

    @Test
    fun `someone's own exercise isn't merged with a built-in one`() = runTest {
        preferences.setExerciseSeedVersion(2)
        val own = dao.insert(builtIn("Goblet Squat (Kettlebell)").copy(isCustom = true))
        val builtIn = dao.insert(builtIn("Kettlebell Goblet Squat"))

        seeder().seedIfNeeded()

        assertEquals(own, dao.getByName("Goblet Squat (Kettlebell)")?.id)
        assertEquals(builtIn, dao.getByName("Kettlebell Goblet Squat")?.id)
    }

    @Test
    fun `a seed that fails is tried again next launch`() = runTest {
        db.close() // the insert fails

        seeder().seedIfNeeded() // logged, not thrown

        assertEquals(0, preferences.exerciseSeedVersion())
    }

    private fun templateExercises(): List<Pair<Long, Long>> =
        db.query("SELECT templateId, exerciseId FROM template_exercises ORDER BY position", null).use { rows ->
            generateSequence { if (rows.moveToNext()) rows.getLong(0) to rows.getLong(1) else null }.toList()
        }

    private fun builtIn(name: String) =
        ExerciseEntity(name = name, type = ExerciseType.STRENGTH, muscleGroup = "Chest", equipment = "Dumbbell", defaultRestSec = 90)
}
