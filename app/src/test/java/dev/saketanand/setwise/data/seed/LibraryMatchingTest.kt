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
            "deadlift" to "Deadlift (Barbell)",
            "deadlifts" to "Deadlift (Barbell)",
            "trap bar deadlifts" to "Deadlift (Trap Bar)",
            "dumbbell deadlifts" to "Deadlift (Dumbbell)",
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
            "one arm pulldown" to "Lat Pulldown (Single Arm)",
            "one leg calf raise" to "Single-leg Calf Raise",
            "pulldown" to "Lat Pulldown (Wide Grip)",
            "rope pulldown" to "Straight-arm Pulldown (Rope)",
            "cable rope pulldown" to "Straight-arm Pulldown (Rope)",
            "bench press" to "Bench Press (Barbell)",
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
            "farmers" to "Farmer's Carry",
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
            "smith machine calf raise" to "Standing Calf Raise (Smith Machine)",
            "seated calf raise" to "Seated Calf Raise (Machine)",
            "Row (Band)" to null,
        )
        assertEquals(expected, expected.mapValues { (typed, _) -> assistant.findMatch(ExerciseNames.soundAlikeFixed(typed, library), library)?.name })
    }

    @Test
    fun `a Smith machine or a rope counts for more than what else is said, whatever was done before`() = runTest {
        val expected = mapOf(
            "smith machine barbell squat" to "Squat (Smith Machine)",
            "barbell bench press on smith machine" to "Bench Press (Smith Machine)",
            "smith machine barbell shrug" to "Shrug (Smith Machine)",
            "cable rope pushdown" to "Triceps Pushdown (Cable - Rope)",
            "rope cable pushdown" to "Triceps Pushdown (Cable - Rope)",
        )
        val usual = setOf("Back Squat (Barbell)", "Bench Press (Barbell)", "Shrug (Barbell)", "Triceps Pushdown (Cable - Straight Bar)")
        for (done in listOf(emptyList(), library.filter { it.name in usual })) {
            assertEquals(expected, expected.mapValues { (typed, _) -> assistant.findMatch(typed, listOf(done), library)?.name })
        }
    }

    @Test
    fun `a typo as close to a word as to its plural is still corrected`() = runTest {
        val expected = mapOf(
            "hip thruts" to "Hip Thrust (Barbell)",
            "lat pulldows" to "Lat Pulldown (Wide Grip)",
            "triceps pushdows" to "Triceps Pushdown (Cable - Straight Bar)",
            "db shrus" to "Shrug (Dumbbell)",
            "thrusers" to "Thruster",
            "bent ove row" to "Bent-over Row (Barbell)", // over, not one
            "hanging kne raise" to "Hanging Knee Raise",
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
            // A Smith machine isn't any machine, and the name goes before the equipment.
            "Seated Calf Raise (Smith Machine)" to null,
            "Chest Press (Smith Machine)" to null,
            "Hip Thrust (Smith Machine)" to "Hip Thrust (Smith Machine)",
            "EZ Preacher Curl" to "Preacher Curl (EZ Bar)", // the barbell one's equipment is an EZ bar too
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

        // The one that was said, not the similar one they've done.
        val incline = listOf(library.first { it.name == "Incline Bench Press (Barbell)" })
        val said = interpreter.interpret("barbell bench press 3x8 at 60", empty, null, incline, library) as QuickLogResult.Sets
        assertEquals("Bench Press (Barbell)", said.target.exercise.name)
    }

    /** New exercise looks a name up as it's typed, without putting misheard words right first. */
    @Test
    fun `short names in the plural`() = runTest {
        val expected = mapOf(
            "dips" to "Chest Dip",
            "pulldowns" to "Lat Pulldown (Wide Grip)",
            "pushdowns" to "Triceps Pushdown (Cable - Straight Bar)",
            "kickbacks" to "Triceps Kickback (Dumbbell)",
            "crunches" to "Crunch",
            "shrugs" to "Shrug (Barbell)",
            "thrusts" to "Hip Thrust (Barbell)",
            "barbell shrugs" to "Shrug (Barbell)",
            "barbell hip thrusts" to "Hip Thrust (Barbell)",
        )
        assertEquals(expected, expected.mapValues { (typed, _) -> assistant.findMatch(typed, library)?.name })
        assertEquals(expected, expected.mapValues { (typed, _) -> assistant.findMatch(ExerciseNames.soundAlikeFixed(typed, library), library)?.name })
    }

    @Test
    fun `a full name is that exercise, whatever they've done`() = runTest {
        val wrong = library.flatMap { exercise ->
            ExerciseNames.candidates(exercise.name, library - exercise, max = 8).mapNotNull { (similar, _) ->
                val found = assistant.findMatch(exercise.name, listOf(emptyList(), listOf(similar)), library)
                // Not by id: the library has the kettlebell goblet squat twice (#251).
                if (found != null && ExerciseNames.sameName(found.name, exercise.name)) null else "${exercise.name}, having done ${similar.name} → ${found?.name}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `a name without its variant is the variant they do`() = runTest {
        val names = library.map { it.name }.toSet()
        val wrong = library.filter { it.name.substringBefore(" (") !in names }.mapNotNull { exercise ->
            val typed = exercise.name.substringBefore(" (").lowercase()
            val found = assistant.findMatch(typed, listOf(listOf(exercise)), library)
            if (found == exercise) null else "$typed, doing ${exercise.name} → ${found?.name}"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `a name that could mean several is the one they've done`() = runTest {
        fun exercise(name: String) = library.first { it.name == name }
        suspend fun matched(typed: String, today: List<String>, earlier: List<String> = emptyList()) =
            assistant.findMatch(typed, listOf(today.map(::exercise), earlier.map(::exercise)), library)?.name

        assertEquals("Leg Press", matched("press", today = listOf("Leg Press")))
        assertEquals("Leg Press", matched("press", today = emptyList(), earlier = listOf("Leg Press")))
        assertEquals("Leg Press", matched("press", today = listOf("Leg Press"), earlier = listOf("Shoulder Press (Machine)")))
        assertEquals("Chest Fly (Cable)", matched("chest fly", today = emptyList(), earlier = listOf("Chest Fly (Cable)")))
        assertEquals("Hammer Curl (Dumbbell)", matched("curl", today = emptyList(), earlier = listOf("Hammer Curl (Dumbbell)")))
        // Today's before an earlier one that fits better.
        assertEquals("Hammer Curl (Dumbbell)", matched("curl", today = listOf("Hammer Curl (Dumbbell)"), earlier = listOf("Bicep Curl (Barbell)")))
        assertEquals("Back Squat (Barbell)", matched("squat", today = listOf("Back Squat (Barbell)"), earlier = listOf("Bodyweight Squat")))
        assertEquals("Romanian Deadlift (Barbell)", matched("deadlift", today = listOf("Romanian Deadlift (Barbell)"), earlier = listOf("Deadlift (Barbell)")))
        assertEquals("Lat Pulldown (Close Grip)", matched("lat pulldown", today = listOf("Lat Pulldown (Close Grip)"), earlier = listOf("Lat Pulldown (Wide Grip)")))
        val bothGrips = listOf("Lat Pulldown (Close Grip)", "Lat Pulldown (Wide Grip)")
        assertEquals("Lat Pulldown (Wide Grip)", matched("lat pulldown", today = emptyList(), earlier = bothGrips)) // the usual one
        assertEquals("Seated Cable Row (Wide Bar)", matched("seated row", today = listOf("Seated Cable Row (Wide Bar)")))
        assertEquals("Seated Row (Machine)", matched("seated row machine", today = listOf("Seated Cable Row (Wide Bar)")))
        // Not when they name another attachment than it has.
        val vBar = listOf("Triceps Pushdown (Cable - V-Bar)")
        val straightBar = "Triceps Pushdown (Cable - Straight Bar)"
        assertEquals(straightBar, matched("triceps pushdown straight bar", today = vBar))
        assertEquals(straightBar, matched("triceps pushdown straight bar", today = vBar, earlier = listOf(straightBar)))
        assertEquals("Triceps Pushdown (Cable - V-Bar)", matched("triceps pushdown", today = vBar, earlier = listOf(straightBar)))
        assertEquals("Triceps Pushdown (Cable - V-Bar)", matched("triceps pushdown v bar", today = emptyList(), earlier = listOf(straightBar) + vBar))
        assertEquals("Bicep Curl (Barbell)", matched("straight bar curl", today = listOf("Bicep Curl (EZ Bar)")))
        assertEquals("Bicep Curl (Cable - Straight Bar)", matched("cable curl bar", today = listOf("Bicep Curl (Cable - Rope)")))
        // One that doesn't say its attachment may have any.
        assertEquals("Lat Pulldown (Close Grip)", matched("lat pulldown bar", today = listOf("Lat Pulldown (Close Grip)")))
        // Nor a special form of one that the library also has plain.
        val singleLeg = listOf("Leg Extension (Single Leg)", "Leg Press (Single Leg)")
        assertEquals("Leg Extension", matched("leg extension machine", today = singleLeg))
        assertEquals("Leg Extension", matched("Leg Extension (Machine)", today = emptyList(), earlier = singleLeg))
        assertEquals("Leg Extension", matched("leg extension machine", today = singleLeg, earlier = listOf("Leg Extension")))
        assertEquals("Leg Press", matched("Leg Press (Machine)", today = singleLeg))
        assertEquals("Leg Press", matched("Leg Press (Plate Loaded)", today = emptyList(), earlier = singleLeg))
        assertEquals("Leg Press (Single Leg)", matched("single leg press machine", today = singleLeg))
        assertEquals("Glute Bridge (Barbell)", matched("glute bridge bar", today = listOf("Glute Bridge (Barbell)"))) // only says with what
        // But an exercise's own name isn't another one that merely has its words.
        assertEquals("Chest Fly (Dumbbell)", matched("chest fly", today = emptyList(), earlier = listOf("Incline Chest Fly (Cable)")))
        assertEquals("Bench Press (Barbell)", matched("bench press", today = listOf("Incline Bench Press (Barbell)")))
        assertEquals("Bench Press (Dumbbell)", matched("bench press", today = listOf("Bench Press (Dumbbell)")))
        // A pec deck is a machine, so it isn't the fly they do with something else.
        assertEquals("Chest Fly (Machine)", matched("pec deck", today = listOf("Chest Fly (Dumbbell)")))
        assertEquals("Rear Delt Fly (Machine)", matched("reverse pec deck", today = emptyList(), earlier = listOf("Rear Delt Fly (Cable)")))
        assertEquals("Overhead Press (Barbell)", matched("overhead press", today = emptyList(), earlier = listOf("Seated Overhead Press (Barbell)")))
        // Nor is the barbell one the EZ bar's.
        assertEquals("Preacher Curl (EZ Bar)", matched("ez preacher curl", today = listOf("Preacher Curl (Barbell)")))
        // Someone's own exercise with the library's name: theirs.
        val own = exercise("Pull-up").copy(id = 9_000, name = "Pull up")
        assertEquals(9_000L, assistant.findMatch("pull up", listOf(listOf(own)), library + own)?.id)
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
