package dev.saketanand.setwise.data.seed

import dev.saketanand.setwise.data.mapper.toDomain
import dev.saketanand.setwise.data.mapper.toEntity
import dev.saketanand.setwise.domain.ai.ExerciseAssistant
import dev.saketanand.setwise.domain.ai.QuickLogInterpreter
import dev.saketanand.setwise.domain.ai.QuickLogResult
import dev.saketanand.setwise.domain.ai.WorkoutImporter
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseNames
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.repository.ExerciseRepository
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import dev.saketanand.setwise.testing.StubWorkoutRepository
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The real library (assets/exercises.json) against names as people bring them: Strong's (from
 * a shared workout) and as typed in the quick log. Without the model: code's matching only.
 */
class LibraryMatchingTest {

    private val library: List<Exercise> = Json { ignoreUnknownKeys = true }
        .decodeFromString<ExerciseSeedFile>(File("src/main/assets/exercises.json").readText())
        .exercises.mapIndexed { i, dto -> dto.toEntity().copy(id = i + 1L).toDomain() }
        .sortedBy { it.name.lowercase() } // as the app gets it: Bench Dip before Bench Press

    private val model = FakeOnDeviceModel()
    private val assistant = ExerciseAssistant(model)

    @Test
    fun `a workout shared from Strong maps onto the library's own names`() = runTest {
        val shared = """
            Evening Workout
            Wednesday, 30 September 2026 at 8:01 pm

            Bicep Curl (Barbell)
            Set 1: 10 kg × 15 reps
            Preacher Curl (Barbell)
            Set 1: 10 kg × 15 reps
            Hammer Curl (Dumbbell)
            Set 1: 7.5 kg × 15 reps
            Triceps Extension (Dumbbell)
            Set 1: 10 kg × 15 reps
            Triceps Pushdown (Cable - Straight Bar)
            Set 1: 25 kg × 15 reps
            Skullcrusher (Barbell)
            Set 1: 20 kg × 14 reps
            Lat Pulldown (Cable)
            Set 1: 50 kg × 12 reps
            Seated Row (Cable)
            Set 1: 50 kg × 12 reps
            Incline Bench Press (Dumbbell)
            Set 1: 22 kg × 10 reps
        """.trimIndent()
        val importer = WorkoutImporter(assistant, NoRepository, StubWorkoutRepository())

        val plan = importer.plan(shared, library, done = emptyList(), ZoneId.of("Asia/Kolkata"))

        assertEquals(
            listOf(
                "Bicep Curl (Barbell)", "Preacher Curl (Barbell)", "Hammer Curl (Dumbbell)",
                "Overhead Triceps Extension (Dumbbell)", "Triceps Pushdown (Cable - Straight Bar)", "Skull Crusher (Barbell)",
                "Lat Pulldown (Wide Grip)", "Seated Cable Row (V-Bar)", "Incline Bench Press (Dumbbell)",
            ),
            plan.workouts.single().exercises.map { it.match?.name },
        )
    }

    @Test
    fun `short names mean the exercise people say them for`() = runTest {
        val expected = mapOf(
            "bench" to "Bench Press (Barbell)",
            "flat bench" to "Bench Press (Barbell)",
            "db bench" to "Bench Press (Dumbbell)",
            "dumbbell press" to "Bench Press (Dumbbell)",
            "incline press" to "Incline Bench Press (Barbell)",
            "squats" to "Back Squat (Barbell)",
            "split squat" to "Bulgarian Split Squat (Dumbbell)",
            "lunges" to "Walking Lunge (Dumbbell)",
            "hamstring curl" to "Lying Leg Curl",
            "calf raise" to "Standing Calf Raise (Machine)",
            "standing calf raises" to "Standing Calf Raise (Machine)",
            "rows" to "Bent-over Row (Barbell)",
            "Barbell Row" to "Bent-over Row (Barbell)",
            "Row (Barbell)" to "Bent-over Row (Barbell)",
            "Dumbbell Row" to "Single-arm Row (Dumbbell)",
            "one arm row" to "Single-arm Row (Dumbbell)",
            "pulldown" to "Lat Pulldown (Wide Grip)",
            "hyperextension" to "Back Extension",
            "hyperextensions" to "Back Extension",
            "dips" to "Chest Dip",
            "fly" to "Chest Fly (Dumbbell)",
            "side raise" to "Lateral Raise (Dumbbell)",
            "cable pushdown" to "Triceps Pushdown (Cable - Straight Bar)",
            "overhead extension" to "Overhead Triceps Extension (Dumbbell)",
            "kickback" to "Triceps Kickback (Dumbbell)",
            "farmer's walk" to "Farmer's Carry",
            "farmers walk" to "Farmer's Carry",
            "farmers carry" to "Farmer's Carry",
            "bike" to "Stationary Bike",
            "air bike" to "Assault Bike",
            "rower" to "Rowing Machine",
            "stairmaster" to "Stair Climber",
            "stair master" to "Stair Climber",
            "jogging" to "Outdoor Run",
            // Said with something else, it's another exercise, or none.
            "bench dips" to "Bench Dip",
            "upright row" to "Upright Row (Barbell)",
            "nordic curl" to "Nordic Hamstring Curl",
            "smith machine squat" to "Squat (Smith Machine)",
            "seated calf raise" to "Seated Calf Raise (Machine)",
            "Row (Band)" to null,
        )
        assertEquals(expected, expected.mapValues { (typed, _) -> assistant.findMatch(ExerciseNames.soundAlikeFixed(typed, library), library)?.name })
    }

    @Test
    fun `the quick log's own example is the bench press, also the first time`() = runTest {
        val empty = WorkoutSession(1, "Workout", null, Instant.EPOCH, null, emptyList())
        val result = QuickLogInterpreter(model, assistant).interpret("bench 3x8 at 60", empty, null, recent = emptyList(), library)
        assertEquals("Bench Press (Barbell)", (result as QuickLogResult.Sets).target.exercise.name)
    }

    @Test
    fun `Strong's names for what's called something else here`() = runTest {
        val expected = mapOf(
            "Running (Treadmill)" to "Treadmill",
            "Running" to "Outdoor Run",
            "Walking" to "Outdoor Walk",
            "Cycling (Indoor)" to "Stationary Bike",
            "Elliptical Machine" to "Elliptical",
            "Rowing (Machine)" to "Rowing Machine",
            "Stair Machine" to "Stair Climber",
            "Face Pull (Cable)" to "Face Pull (Rope)",
            "Reverse Fly (Dumbbell)" to "Rear Delt Fly (Dumbbell)",
            "Reverse Fly (Cable)" to "Rear Delt Fly (Cable)",
            "Reverse Fly (Machine)" to "Rear Delt Fly (Machine)",
            "Bent Over One Arm Row (Dumbbell)" to "Single-arm Row (Dumbbell)",
            "Seated Overhead Press (Dumbbell)" to "Overhead Press (Dumbbell)",
            "Strict Military Press (Barbell)" to "Overhead Press (Barbell)",
            "Seated Calf Raise (Plate Loaded)" to "Seated Calf Raise (Machine)",
            "Squat (Barbell)" to "Back Squat (Barbell)",
            "Pull Up" to "Pull-up",
            "Pull Up (Assisted)" to "Assisted Pull-up (Machine)",
            "Pec Deck (Machine)" to "Chest Fly (Machine)",
            "Hip Abductor (Machine)" to "Hip Abduction (Machine)",
            "Leg Extension (Machine)" to "Leg Extension",
            "Trap Bar Deadlift" to "Deadlift (Trap Bar)",
            // Done with something else than the library's: kept apart.
            "Standing Calf Raise (Barbell)" to null,
            "Standing Calf Raise (Bodyweight)" to null,
            "Bench Press (Cable)" to null,
            "Iso-Lateral Row (Machine)" to null,
            // The library's name doesn't say what it's done with: its equipment does.
            "Pendlay Row (Barbell)" to "Pendlay Row",
            "Inverted Row (Bodyweight)" to "Inverted Row",
            "Crunch (Machine)" to null,
            "Back Extension (Machine)" to null,
            "Thruster (Kettlebell)" to null,
            "Lat Pulldown (Band)" to null, // on a cable
            // No library exercise is done with a band.
            "Bent Over Row (Band)" to null,
            "Chest Press (Band)" to null,
            "Lateral Raise (Band)" to null,
            "Pull Up (Band)" to null,
            "Banded Squat" to null,
            "Squat with bands" to null,
            // Nor is another word taken for a band, or for one only Strong uses.
            "Bend over row" to "Bent-over Row (Barbell)", // no equipment: the usual one
            "Bend Over Row (Barbell)" to "Bent-over Row (Barbell)",
            "Rucking" to null,
            // An attachment the library's name doesn't mention.
            "Lat Pulldown (Bar)" to "Lat Pulldown (Wide Grip)",
            "Leg Press (Plate Loaded)" to "Leg Press",
            "Pallof Press (Handle)" to "Pallof Press",
            "Seated Row (Rope)" to "Seated Cable Row (Rope)",
            "Pull Up (Bar)" to "Pull-up",
            "Goblet Squat (Handle)" to null, // a dumbbell or a kettlebell
            "Bent Over Row (Bar)" to "Bent-over Row (Barbell)",
            "Upright Row (Cable - Straight Bar)" to "Upright Row (Cable)",
            "Bicep Curl (Cable - Bar)" to "Bicep Curl (Cable - Straight Bar)",
        )
        val found = expected.keys.associateWith { name -> assistant.findMatch(ExerciseNames.soundAlikeFixed(name, library), library)?.name }
        assertEquals(expected, found)
    }

    @Test
    fun `quick-log names pick the variant that was said`() = runTest {
        val interpreter = QuickLogInterpreter(model, assistant)
        val empty = WorkoutSession(0, "", null, Instant.EPOCH, null, emptyList())
        suspend fun matched(line: String) = (interpreter.interpret(line, empty, null, emptyList(), library) as QuickLogResult.Sets).target.exercise.name

        assertEquals("Preacher Curl (Dumbbell)", matched("dumbbell preacher curl 3x10 at 12"))
        assertEquals("Triceps Pushdown (Cable - Rope)", matched("rope pushdown 3x12 at 25"))
        assertEquals("Bicep Curl (Barbell)", matched("barbell curl 3x10 at 30"))
    }

    @Test
    fun `every renamed library name still finds the exercise it became`() = runTest {
        val seed = Json { ignoreUnknownKeys = true }.decodeFromString<ExerciseSeedFile>(File("src/main/assets/exercises.json").readText())
        val misses = seed.renames.mapNotNull { rename ->
            assistant.findMatch(rename.from, library)?.name.takeIf { it != rename.to }.let { found ->
                if (assistant.findMatch(rename.from, library)?.name == rename.to) null else "${rename.from} → $found"
            }
        }
        assertEquals(emptyList<String>(), misses)
    }

    private object NoRepository : ExerciseRepository by unused()
}

@Suppress("UNCHECKED_CAST")
private fun <T> unused(): T = java.lang.reflect.Proxy.newProxyInstance(
    ExerciseRepository::class.java.classLoader, arrayOf(ExerciseRepository::class.java),
) { _, method, _ -> error("not used: ${method.name}") } as T
