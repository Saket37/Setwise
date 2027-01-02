package dev.saketanand.setwise.data.seed

import dev.saketanand.setwise.data.mapper.toDomain
import dev.saketanand.setwise.data.mapper.toEntity
import dev.saketanand.setwise.domain.ai.ExerciseAssistant
import dev.saketanand.setwise.domain.ai.QuickLogInterpreter
import dev.saketanand.setwise.domain.ai.QuickLogResult
import dev.saketanand.setwise.domain.model.CardioValues
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** Quick-log lines against the real library (assets/exercises.json), without the on-device model. */
class QuickLogLinesTest {

    private val library: List<Exercise> = Json { ignoreUnknownKeys = true }
        .decodeFromString<ExerciseSeedFile>(File("src/main/assets/exercises.json").readText())
        .exercises.mapIndexed { i, dto -> dto.toEntity().copy(id = i + 1L).toDomain() }

    private val interpreter = FakeOnDeviceModel().let { QuickLogInterpreter(it, ExerciseAssistant(it)) }
    private val emptyWorkout = WorkoutSession(1, "Workout", null, Instant.EPOCH, null, emptyList())

    private suspend fun next(line: String): String? =
        when (val result = interpreter.interpret(line, emptyWorkout, null, emptyList(), library)) {
            is QuickLogResult.Sets -> result.next
            is QuickLogResult.Cardio -> result.next
            is QuickLogResult.NotUnderstood -> error("$line: $result")
        }

    @Test
    fun `what's said about the sets isn't another exercise`() = runTest {
        val said = listOf(
            "drop set", "dropset", "warm up", "warmup", "backoff", "back off set", "easy", "felt heavy", "to failure", "paused", "pause reps", "tempo",
            "slow", "each side", "per side", "each arm", "per arm", "left", "right", "each leg", "amrap", "rest pause", "super set", "heavier", "lighter",
            "more", "working sets", "top set", "cluster", "partials", "last set", "rpe", "close grip", "wide", "dumbbells", "cable", "low", "good", "felt good", "one arm",
            "with belt", "no belt", "assisted", "unassisted", "strict", "cheat",
            "bodyweight", "just bodyweight", "half reps", "top half", "full reps", "full rom", "pr", "best", "bad", "no", "once", "stop", "later",
            "touch and go", "with chains", "straps", "added weight", "higher weight", "two plates", "pin height", "single handle", "v bar", "plate loaded", "lying",
            "pace", "rested", "raised", "pulled", "lower", "last", "underhand", "knees", "on knees", "bent knees", "legs bent", "from the floor", "to chest", "stiff",
            "hanging", "inverted", "supported", "upright", "power", "hip width", "over", "rear", "bumped",
        )
        val lines = said.flatMap { words ->
            listOf(
                "bench press 3x8 at 60, $words 40 for 12", "lat pulldown 3x10 at 50 $words 2x10 at 40",
                "pull ups 3x8 at 10, $words 2x10", "treadmill 30 min, $words 5 min", "barbell row 3x8 at 60, $words 2x8 at 60", "push ups 3x10, $words 2x10",
            )
        }
        val split = lines.filter { next(it) != null }
        assertEquals(emptyList<String>(), split)
    }

    @Test
    fun `running or walking on the treadmill is one entry, unless it's said twice`() = runTest {
        suspend fun read(line: String) = (interpreter.interpret(line, emptyWorkout, null, emptyList(), library) as QuickLogResult.Cardio)
            .let { listOf(it.target.exercise.name, it.values, it.unread, it.next) }
        assertEquals(listOf("Treadmill", CardioValues(1_800, distanceKm = 5.0), null, null), read("treadmill 5 km run 30 min"))
        assertEquals(listOf("Treadmill", CardioValues(1_800, inclinePct = 6.0), null, null), read("treadmill 30 min walk 6% incline"))

        // Also with another exercise after it, which has a time of its own.
        assertEquals(listOf("Treadmill", CardioValues(1_800, inclinePct = 6.0), null, "bike 20 min"), read("treadmill 30 min walk 6% incline, bike 20 min"))
        assertEquals(listOf("Treadmill", CardioValues(1_800, inclinePct = 6.0), null, "plank 1 min"), read("treadmill 30 min walk 6% incline, plank 1 min"))

        // "on the treadmill" says where.
        assertEquals(listOf("Outdoor Run", CardioValues(1_800, distanceKm = 5.0), "treadmill", null), read("run 5 km on the treadmill in 30 min"))
        assertEquals(listOf("Outdoor Walk", CardioValues(1_800, inclinePct = 6.0), "treadmill", null), read("walk 30 min on the treadmill at 6%"))
        assertEquals(listOf("Rowing Machine", CardioValues(480, distanceKm = 2.0), null, null), read("rowing 2 km on the rowing machine in 8 min"))

        assertEquals(listOf("Outdoor Run", CardioValues(null, distanceKm = 5.0), null, "treadmill 30 min"), read("run 5 km, treadmill 30 min"))
        assertEquals(listOf("Outdoor Run", CardioValues(null, distanceKm = 5.0), null, "on the treadmill 30 min"), read("run 5 km, then on the treadmill 30 min"))
        assertEquals(listOf("Treadmill", CardioValues(1_800), null, "run 20 min"), read("treadmill 30 min, run 20 min"))
        assertEquals(listOf("Treadmill", CardioValues(1_800), null, "outdoor run 5 km"), read("treadmill 30 min, outdoor run 5 km"))
        assertEquals(listOf("Elliptical", CardioValues(1_200), null, "run 5 km"), read("elliptical 20 min, run 5 km"))
    }

    @Test
    fun `a hold's minutes are its seconds, however they're said`() = runTest {
        suspend fun read(line: String) = (interpreter.interpret(line, emptyWorkout, null, emptyList(), library) as QuickLogResult.Sets)
            .let { result -> Triple(result.sets.map { it.seconds }, result.unread, result.next) }
        val lines = mapOf(
            "plank 2 min" to listOf(120),
            "plank 3x2 min" to listOf(120, 120, 120),
            "plank 3 sets of 2 minutes" to listOf(120, 120, 120),
            "3 sets of plank at 2 min" to listOf(120, 120, 120),
            "plank 2 min x 3" to listOf(120, 120, 120),
            "plank two minutes three times" to listOf(120, 120, 120),
            "plank 2 min twice" to listOf(120, 120),
            "plank 45s x3" to listOf(45, 45, 45),
            "plank 2 min 30 sec" to listOf(150),
            "plank two minutes and thirty seconds" to listOf(150),
            "plank 3x1 min 30 sec" to listOf(90, 90, 90),
            "plank 1:30" to listOf(90),
            "plank 3x1:30" to listOf(90, 90, 90),
            "plank one and a half minutes" to listOf(90),
            "plank 1 min, 45s, 1 min" to listOf(60, 45, 60),
            "mountain climbers 3x1 min" to listOf(60, 60, 60),
        )
        assertEquals(lines.mapValues { (_, seconds) -> Triple(seconds, null, null) }, lines.mapValues { (line, _) -> read(line) })

        assertEquals(Triple(listOf(120), "felt easy", null), read("plank 2 min felt easy"))
        assertEquals(Triple(listOf(120), "5 km", null), read("plank 2 min 5 km"))
        // Another exercise's time isn't a hold.
        assertEquals(Triple(listOf(45, 45, 45), "30 min treadmill", null), read("plank 3x45s 30 min treadmill"))
        assertEquals(Triple(listOf(120, 120, 120), null, "bike 5 km"), read("plank 3x2 min, bike 5 km"))
        assertEquals(Triple(listOf(120), null, "bike 5 km"), read("plank 2 min bike 5 km"))
        assertEquals(Triple(listOf(45, 60), null, "bike 5 km"), read("plank 45s, 1 min, bike 5 km"))
        assertEquals(Triple(listOf(60, 60), null, "plank 2 min"), read("side plank 2x1 min, plank 2 min"))
    }

    @Test
    fun `cardio takes its values by name, and names the ones it doesn't log`() = runTest {
        val inclinePushUp = library.single { it.name == "Incline Push-up" }
        suspend fun read(line: String) = listOf(emptyList(), listOf(inclinePushUp)).map { recent ->
            (interpreter.interpret(line, emptyWorkout, null, recent, library) as QuickLogResult.Cardio).let { Triple(it.values, it.unread, it.next) }
        }.distinct().single() // the same for someone who does incline push-ups
        assertEquals(Triple(CardioValues(1_800, inclinePct = 6.0), null, null), read("treadmill 30 min incline 6%"))
        assertEquals(Triple(CardioValues(1_800, inclinePct = 6.0), null, null), read("treadmill 30 min, incline of 6 percent"))
        assertEquals(Triple(CardioValues(1_800, speedMinKmh = 10.0, speedMaxKmh = 10.0), null, null), read("treadmill 30 min speed 10 km/h"))
        assertEquals(Triple(CardioValues(1_800, distanceKm = 5.0), null, null), read("treadmill distance 5 km time 30 min"))
        assertEquals(Triple(CardioValues(1_845), null, null), read("bike 30 min 45 sec"))

        assertEquals(Triple(CardioValues(1_800), "incline 6", null), read("treadmill 30 min incline 6"))
        assertEquals(Triple(CardioValues(1_800), "incline 6", "bike 5 km"), read("treadmill 30 min incline 6, bike 5 km"))
        assertEquals(Triple(CardioValues(1_200, speedMinKmh = 8.0, speedMaxKmh = 8.0), "5 min warm up", null), read("treadmill 5 min warm up, 20 min at 8 km/h"))
        assertEquals(Triple(CardioValues(1_800), "5 x 30 s sprints", null), read("treadmill 30 min with 5x30s sprints"))
        assertEquals(Triple(CardioValues(1_800), null, "incline 3x8 at 60"), read("treadmill 30 min, incline 3x8 at 60"))
    }

    @Test
    fun `a name takes the values in its own part of the line`() = runTest {
        assertEquals("squat 3x5 at 100", next("bench 3x8 at 60 on the smith machine, squat 3x5 at 100"))
        assertEquals("row 3x5 at 50", next("bench 3x8 at 60 row 3x5 at 50"))
        assertEquals("squat, 3x5 at 100", next("bench 3x8 at 60 squat, 3x5 at 100"))
        assertEquals("squat 3x5 at 100", next("bench 3x8 at 60, 55 for 10 squat 3x5 at 100"))
        assertEquals("dips 12", next("pull ups 10, 8 dips 12"))
        assertEquals("bike 5 km", next("plank 45s, 1 min then bike 5 km"))
        assertEquals("bike 5 km", next("bench 3x8 at 60, rest 2 min, bike 5 km"))
        assertEquals("run 5 km", next("bench 3x8 at 60 in 10 min, run 5 km"))
        assertEquals("bike level 8", next("pull ups 10, 8 in 5 min, bike level 8"))
        assertEquals("squat 3x5 100kg", next("bench 60kg 3x8, squat 3x5 100kg"))
        assertEquals("squat 100kg x 5", next("bench 60kg x 8, squat 100kg x 5"))
        assertEquals("clean and press 3x5 at 40", next("bench 3x8 at 37,5 clean and press 3x5 at 40"))
        // The values before the name are its own, so the next ones aren't.
        assertEquals(null, next("bench 3x8 at 60, 30 min treadmill, 20 min bike"))
        assertEquals(null, next("bench 3x8 at 60, 3x5 squat at 100, 2x10 row at 50"))
        assertEquals(null, next("bench 3x8 at 60, 30 min treadmill then 20 min bike level 8"))
        assertEquals(null, next("treadmill 30 min then 20 min bike level 8"))
    }

    private suspend fun exercises(line: String): List<String> = buildList {
        var rest: String? = line
        while (rest != null) {
            val result = interpreter.interpret(rest, emptyWorkout, null, emptyList(), library)
            add((result as? QuickLogResult.Sets)?.target?.exercise?.name ?: (result as QuickLogResult.Cardio).target.exercise.name)
            rest = (result as? QuickLogResult.Sets)?.next ?: (result as? QuickLogResult.Cardio)?.next
        }
    }

    @Test
    fun `incline alone is the first exercise's incline, if there's one`() = runTest {
        assertEquals("incline push-up 2x10", next("push ups 3x10, incline 2x10"))
        assertEquals(listOf("Push-up", "Incline Push-up"), exercises("push ups 3x10, incline 2x10"))
        assertEquals(listOf("Push-up", "Incline Push-up", "Decline Push-up"), exercises("push ups 3x10, incline 2x10, decline 2x8"))
        assertEquals(listOf("Bench Press (Dumbbell)", "Incline Bench Press (Dumbbell)"), exercises("db bench 3x8 at 30, incline 3x8 at 25"))
        assertEquals(listOf("Bicep Curl (Barbell)", "Incline Curl (Dumbbell)"), exercises("curl 3x10 at 30, incline 3x10 at 10"))
        assertEquals(listOf("Back Squat (Barbell)", "Incline Bench Press (Barbell)"), exercises("squat 3x5 at 100, incline 3x8 at 50"))
    }

    @Test
    fun `one arm row keeps its one, and a hold keeps its time`() = runTest {
        assertEquals("one arm row 3x10 at 30", next("bench 3x8 at 60, one arm row 3x10 at 30"))
        assertEquals("one arm row 3x10 at 30", next("bench 3x8 at 60, 1 arm row 3x10 at 30"))
        assertEquals(listOf("Bench Press (Barbell)", "Single-arm Row (Dumbbell)"), exercises("bench 3x8 at 60, one arm row 3x10 at 30"))
        assertEquals(listOf("Bench Press (Barbell)", "Lat Pulldown (Single Arm)"), exercises("bench 3x8 at 60, one arm pulldown 3x10 at 20"))
        assertEquals("bike 5 km", next("plank 2 min, bike 5 km"))
    }

    @Test
    fun `short and misheard names are another exercise`() = runTest {
        val names = listOf(
            "squat", "squad", "ohp", "rdl", "bench", "incline bench", "dips", "pull ups", "lat pulldown", "close grip bench press",
            "side plank", "db row", "hammer curls", "pendlay", "goblet", "arnolds", "preacher", "incline", "trap bar", "t bar", "hamer curls", "shoulders", "deadlifts",
            "hyperextensions", "triceps",
        )
        val missed = names.filter { next("leg press 3x8 at 100 felt good, $it 3x8 at 20") != "$it 3x8 at 20" }
        assertEquals(emptyList<String>(), missed)
    }

    @Test
    fun `every library exercise is found as the second one`() = runTest {
        val missed = library.mapNotNull { exercise ->
            val name = exercise.name.lowercase()
            val rest = "$name ${if (exercise.type == ExerciseType.CARDIO) "20 min" else "3x8"}"
            val found = next("leg press 3x8 at 100, $rest")
            "$rest -> $found".takeIf { found != rest }
        }
        assertEquals(emptyList<String>(), missed)
    }
}
