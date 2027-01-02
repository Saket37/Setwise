package dev.saketanand.setwise.domain.ai

import dev.saketanand.setwise.domain.model.CardioMetric
import dev.saketanand.setwise.domain.model.CardioValues
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.PreviousSet
import dev.saketanand.setwise.domain.model.SessionExercise
import dev.saketanand.setwise.domain.model.SetFact
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.WorkoutSet
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickLogInterpreterTest {

    private val ohp = exercise(1, "Overhead Press (Barbell)")
    private val bench = exercise(2, "Bench Press (Barbell)")
    private val plank = exercise(3, "Plank", ExerciseType.BODYWEIGHT, timed = true)
    private val treadmill = exercise(4, "Treadmill", ExerciseType.CARDIO)
    private val row = exercise(5, "Bent-over Row (Barbell)")
    private val library = listOf(ohp, bench, plank, treadmill, row)
    private val recent = listOf(bench, ohp)

    private val session = WorkoutSession(
        7, "Push Day", null, Instant.EPOCH, null,
        listOf(
            item(11, bench, previous = listOf(PreviousSet(60.0, 8), PreviousSet(62.5, 6))),
            item(12, ohp),
            item(13, plank),
            item(14, treadmill),
        ),
    )
    private val model = FakeOnDeviceModel()
    private val interpreter = QuickLogInterpreter(model, ExerciseAssistant(model))

    @Test
    fun `a line the parser reads fully needs no model`() = runTest {
        model.availability = ModelAvailability.Ready

        val result = interpreter.interpret("ohp 3x6 at 40", session, openWorkoutExerciseId = null, recent, library)

        assertEquals(
            QuickLogResult.Sets(QuickLogTarget(ohp, 12, "ohp"), List(3) { SetFact(40.0, 6, null) }, SuggestionSource.Keywords),
            result,
        )
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun `no exercise named means the open one, and a library exercise can be added`() = runTest {
        assertEquals(
            QuickLogResult.Sets(QuickLogTarget(bench, 11, null), listOf(SetFact(60.0, 8, null)), SuggestionSource.Keywords),
            interpreter.interpret("60 for 8", session, openWorkoutExerciseId = 11, recent, library),
        )
        val rowResult = interpreter.interpret("barbell row 3x10 at 50", session, openWorkoutExerciseId = 11, recent, library) as QuickLogResult.Sets
        assertEquals(QuickLogTarget(row, null, "barbell row"), rowResult.target) // not in today's workout
    }

    @Test
    fun `same as last time, a timed hold, and cardio`() = runTest {
        assertEquals(
            listOf(SetFact(60.0, 8, null), SetFact(62.5, 6, null)),
            (interpreter.interpret("bench same as last time", session, null, recent, library) as QuickLogResult.Sets).sets,
        )
        assertEquals(
            List(3) { SetFact(null, null, 45) }, // "3x45" on a timed hold: seconds
            (interpreter.interpret("plank 3x45", session, null, recent, library) as QuickLogResult.Sets).sets,
        )
        assertEquals(
            QuickLogResult.Cardio(QuickLogTarget(treadmill, 14, "treadmill"), CardioValues(1_800, inclinePct = 6.0)),
            interpreter.interpret("treadmill 30 min 6% incline", session, null, recent, library),
        )
    }

    @Test
    fun `a line with words the parser can't place goes to the model, held to its numbers`() = runTest {
        model.availability = ModelAvailability.Ready
        model.answer = { setsJson(60.0 to 8, 60.0 to 8, 60.0 to 7) }

        val result = interpreter.interpret("bench 60 for 8, 8, 7", session, null, recent, library) as QuickLogResult.Sets

        assertEquals(listOf(SetFact(60.0, 8, null), SetFact(60.0, 8, null), SetFact(60.0, 7, null)), result.sets)
        assertEquals(SuggestionSource.Model, result.source)
        assertTrue(model.requests.single().prompt.endsWith("<exercise>Bench Press (Barbell), weight and reps</exercise>\n<line>bench 60 for 8, 8, 7</line>"))

        // An invented number (62.5): the parser's reading instead.
        model.answer = { setsJson(60.0 to 8, 62.5 to 8) }
        val fallback = interpreter.interpret("bench 60 for 8, 8, 7", session, null, recent, library) as QuickLogResult.Sets
        assertEquals(SuggestionSource.Keywords, fallback.source)
        assertEquals(listOf(SetFact(60.0, 8, null)), fallback.sets) // the user checks before adding
    }

    private suspend fun read(line: String, open: Long? = null) = interpreter.interpret(line, session, open, recent, library)

    @Test
    fun `a second exercise in the line isn't logged under the first, it comes next`() = runTest {
        val benchSets = List(3) { SetFact(60.0, 8, null) }
        val next = mapOf(
            "bench 3x8 at 60, row 3x5 at 100" to "row 3x5 at 100",
            "bench 3x8 at 60 then treadmill 30 min 5 km" to "treadmill 30 min 5 km",
            "Bench: 3x8 at 60; Plank: 3x45s, Treadmill 10 min" to "plank: 3x45s, treadmill 10 min",
            "bench three sets of eight at sixty and row three sets of five at seventy" to "row 3 sets of 5 at 70",
            "bench 3x8 at 60, row same as last time" to "row same as last time",
            "bench 3x8 at 60, bench 50 for 12" to "bench 50 for 12",
        )
        next.forEach { (line, rest) ->
            assertEquals(line, QuickLogResult.Sets(QuickLogTarget(bench, 11, "bench"), benchSets, SuggestionSource.Keywords, next = rest), read(line))
        }
        // Cardio first, "same as last time" first, the open exercise first.
        assertEquals(
            QuickLogResult.Cardio(QuickLogTarget(treadmill, 14, "treadmill"), CardioValues(600), next = "bench 3x8 at 60"),
            read("treadmill 10 min, bench 3x8 at 60"),
        )
        val again = read("bench same as last time, row 3x5 at 100") as QuickLogResult.Sets
        assertEquals(listOf(SetFact(60.0, 8, null), SetFact(62.5, 6, null)) to "row 3x5 at 100", again.sets to again.next)
        assertEquals(
            QuickLogResult.Sets(QuickLogTarget(bench, 11, null), benchSets, SuggestionSource.Keywords, next = "row 3x5 at 100"),
            read("3x8 at 60, row 3x5 at 100", open = 11),
        )
    }

    @Test
    fun `a cardio line that starts with the time stays one entry`() = runTest {
        val both = CardioValues(1_800, inclinePct = 6.0)
        // The open treadmill: its own name isn't a word that wasn't read.
        assertEquals(QuickLogResult.Cardio(QuickLogTarget(treadmill, 14, null), both), read("30 min treadmill 6% incline", open = 14))
        // A lift is open: nothing to log for it, rather than a card with no sets.
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog), read("30 min treadmill 6% incline", open = 11))
        // After a lift: the time isn't dropped silently.
        val lift = read("bench 3x8 at 60, 30 min treadmill 6% incline") as QuickLogResult.Sets
        assertEquals(listOf(3, "30 min treadmill 6 % incline", null), listOf(lift.sets.size, lift.unread, lift.next))
        // A time of its own on both sides: two exercises. So is what follows the open one's time.
        assertEquals("treadmill 30 min", (read("bench 3x8 at 60 in 10 min, treadmill 30 min") as QuickLogResult.Sets).next)
        assertEquals(
            QuickLogResult.Cardio(QuickLogTarget(treadmill, 14, null), CardioValues(1_800), next = "bench 3x8 at 60"),
            read("30 min, bench 3x8 at 60", open = 14),
        )
        assertEquals("bench 3x8 at 60", (read("30 min treadmill then bench 3x8 at 60", open = 14) as QuickLogResult.Cardio).next)
        val bike = exercise(6, "Stationary Bike", ExerciseType.CARDIO)
        val first = interpreter.interpret("treadmill 30 min, bike level 8", session, null, recent, library + bike) as QuickLogResult.Cardio
        assertEquals(CardioValues(1_800) to "bike level 8", first.values to first.next)
    }

    @Test
    fun `cardio goes to a card that has no entry yet`() = runTest {
        suspend fun target(line: String, vararg treadmills: Pair<Long, Boolean>): QuickLogTarget {
            val items = treadmills.sortedBy { it.first }.map { (id, isLogged) ->
                item(id, treadmill).let { item -> item.copy(sets = item.sets.map { it.copy(isCompleted = isLogged) }) }
            }
            val withTreadmills = session.copy(exercises = listOf(item(11, bench)) + items)
            return (interpreter.interpret(line, withTreadmills, treadmills.first().first, recent, library) as QuickLogResult.Cardio).target
        }
        assertEquals(QuickLogTarget(treadmill, 14, "treadmill"), target("treadmill 20 min", 14L to false))
        assertEquals(QuickLogTarget(treadmill, null, "treadmill"), target("treadmill 20 min", 14L to true))
        assertEquals(QuickLogTarget(treadmill, 15, "treadmill"), target("treadmill 20 min", 14L to true, 15L to false))
        // Without a name, with a logged one open.
        assertEquals(QuickLogTarget(treadmill, 14, null), target("20 min", 14L to false))
        assertEquals(QuickLogTarget(treadmill, null, null), target("20 min", 14L to true))
        assertEquals(QuickLogTarget(treadmill, 15, null), target("20 min", 14L to true, 15L to false))
        // Two without an entry: the open one, not the first.
        assertEquals(QuickLogTarget(treadmill, 15, null), target("20 min", 15L to false, 14L to false))
    }

    @Test
    fun `a time is a hold's seconds, and nothing for a lift`() = runTest {
        assertEquals(listOf(SetFact(null, null, 120)), (read("plank 2 min") as QuickLogResult.Sets).sets)
        assertEquals("plank 2 min", (read("bench 3x8 at 60, plank 2 min") as QuickLogResult.Sets).next)
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog), read("bench 30 min"))
        assertEquals("10 min", (read("bench 3x8 at 60 in 10 min") as QuickLogResult.Sets).unread)
        // With the plank open, a time alone is its hold. A cardio exercise's time isn't.
        suspend fun openPlank(line: String) = interpreter.interpret(line, session, openWorkoutExerciseId = 13, recent, library)
        assertEquals(listOf(SetFact(null, null, 120)), (openPlank("2 min") as QuickLogResult.Sets).sets)
        assertEquals(listOf(SetFact(null, null, 120)) to "felt easy", (openPlank("2 min felt easy") as QuickLogResult.Sets).let { it.sets to it.unread })
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog), openPlank("30 min treadmill"))
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog), openPlank("30 min treadmill 6% incline"))
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog), openPlank("30 min 6% incline"))
        // The model isn't asked: it could make them 30 reps.
        model.availability = ModelAvailability.Ready
        model.answer = { setsJson(0.0 to 30) }
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog), read("bench 30 min"))
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun `sets before the names go to none of them`() = runTest {
        suspend fun openRow(line: String): Pair<String?, String?> {
            val withRow = session.copy(exercises = session.exercises + item(15, row))
            val result = interpreter.interpret(line, withRow, openWorkoutExerciseId = 15, recent, library) as QuickLogResult.Sets
            assertEquals(row, result.target.exercise)
            return result.unread to result.next
        }
        assertEquals("bench ohp" to null, openRow("3x8 bench, 3x5 ohp"))
        assertEquals("bench ohp" to null, openRow("3x8 at 60 bench then 3x5 at 40 ohp"))
        assertEquals(null to "bench 3x5 at 50", openRow("3x8 at 60, bench 3x5 at 50"))
        assertEquals(null to "bench 3x5 at 50", openRow("3x8 at 60 bench 3x5 at 50"))
    }

    @Test
    fun `numbers alone go to the bodyweight exercise before them`() = runTest {
        val pullUp = exercise(8, "Pull-up", ExerciseType.BODYWEIGHT)
        val dip = exercise(9, "Dip", ExerciseType.BODYWEIGHT)
        suspend fun sets(line: String) = interpreter.interpret(line, session, null, recent, library + pullUp + dip) as QuickLogResult.Sets

        val two = sets("pull ups 10, 8, dips 12")
        assertEquals(pullUp to listOf(SetFact(null, 10, null), SetFact(null, 8, null)), two.target.exercise to two.sets)
        assertEquals("dips 12", two.next)
        assertEquals(listOf(10, 8) to "5 min", sets("pull ups 10, 8 in 5 min").let { result -> result.sets.map { it.reps } to result.unread })
        // For a weighted one they're no sets, so the line isn't split there.
        val one = sets("barbell 45 bench 3x8")
        assertEquals(List(3) { SetFact(null, 8, null) } to null, one.sets to one.next)
        assertEquals(null, sets("bench 3x8 at 60 row 70").next)
        // Nor sets for cardio: the name is said not to be read, and the sets show.
        assertEquals("treadmill" to null, sets("bench 3x8 at 60, treadmill 2x10").let { it.unread to it.next })
    }

    @Test
    fun `a second exercise needs no model, and isn't given to it`() = runTest {
        model.availability = ModelAvailability.Ready
        model.answer = { setsJson(60.0 to 8, 100.0 to 5) }

        assertEquals("row 3x5 at 100", (read("bench 3x8 at 60, row 3x5 at 100") as QuickLogResult.Sets).next)
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun `words that aren't in the sets are named`() = runTest {
        suspend fun unread(line: String) = when (val result = read(line)) {
            is QuickLogResult.Sets -> result.unread to result.next
            is QuickLogResult.Cardio -> result.unread to result.next
            is QuickLogResult.NotUnderstood -> error("$line: $result")
        }
        assertEquals("felt easy" to null, unread("bench 3x8 at 60, felt easy"))
        assertEquals("65" to null, unread("bench same as last time but 65"))
        assertEquals("outside" to null, unread("treadmill 30 min outside"))
        // Numbers before the first set too.
        assertEquals("60" to null, unread("bench 60 3x8"))
        // A dash or a plus says nothing.
        assertEquals(null to "row 3x5 at 100", unread("bench 3x8 at 60 - row 3x5 at 100"))
        assertEquals(null to "row 3x5 at 100", unread("bench 3x8 at 60 + row 3x5 at 100"))
        assertEquals("45 10 min" to null, unread("45 bench 3x8 in 10 min"))
        assertEquals("zercher squat" to null, unread("bench 3x8 at 60, zercher squat 3x5 at 80")) // not in the library: said, and its sets show
        assertEquals("felt easy" to "row 3x5 at 100", unread("bench 3x8 at 60 felt easy, row 3x5 at 100"))
        assertEquals(null to null, unread("bench 3x8 at 60, last one 55 for 10"))
        // The model placed them.
        model.availability = ModelAvailability.Ready
        model.answer = { setsJson(60.0 to 8, 60.0 to 8, 60.0 to 7) }
        assertEquals(null to null, unread("bench 60 for 8, 8, 7"))
        assertEquals("felt easy" to null, unread("bench 60 for 8, 8, 7 felt easy"))
        // "dropped" says which sets, so it's read. What the sets were for instead isn't.
        model.answer = { setsJson(60.0 to 8, 60.0 to 8, 60.0 to 8, 80.0 to 5, 80.0 to 5, 80.0 to 5) }
        assertEquals("zercher squat" to null, unread("bench 3x8 at 60, zercher squat 3x5 at 80"))
        model.answer = { setsJson(60.0 to 8, 60.0 to 8, 60.0 to 8, 40.0 to 12) }
        assertEquals(null to null, unread("bench 3x8 at 60 then dropped to 40 for 12"))
        assertEquals("70" to null, unread("bench 3x8 at 60 dropped to 40 for 12 70"))
    }

    @Test
    fun `an exercise it doesn't know keeps the next one for after it's picked`() = runTest {
        val unknown = read("zercher 3x5 at 80, bench 3x8 at 60") as QuickLogResult.NotUnderstood

        assertEquals(QuickLogResult.Reason.UnknownExercise to "zercher", unknown.reason to unknown.exerciseWords)
        assertEquals("3x5 at 80, bench 3x8 at 60", unknown.rest)
    }

    @Test
    fun `an exercise not in the workout is one done before, then any in the library`() = runTest {
        val frontSquat = exercise(6, "Front Squat (Barbell)")
        val backSquat = exercise(7, "Back Squat (Barbell)")
        val all = library + frontSquat + backSquat

        val done = interpreter.interpret("squat 3x5 at 100", session, null, recent = listOf(frontSquat), all) as QuickLogResult.Sets
        assertEquals(QuickLogTarget(frontSquat, null, "squat"), done.target)
        // Never done: the one people mean by it, not the first library name with "squat".
        val library = interpreter.interpret("squat 3x5 at 100", session, null, recent = emptyList(), all) as QuickLogResult.Sets
        assertEquals(backSquat, library.target.exercise)
    }

    @Test
    fun `a short name is the one they do, whatever it's done with`() = runTest {
        val flat = exercise(6, "Bench Press (Dumbbell)")
        val smith = exercise(7, "Bench Press (Smith Machine)")
        val incline = exercise(8, "Incline Bench Press (Dumbbell)")
        val dip = exercise(9, "Bench Dip", ExerciseType.BODYWEIGHT)
        val all = listOf(dip, bench, flat, smith, incline)
        val empty = session.copy(exercises = emptyList())
        suspend fun said(line: String, vararg done: Exercise) =
            (interpreter.interpret(line, empty, null, done.toList(), all) as QuickLogResult.Sets).target.exercise

        assertEquals(flat, said("bench 3x8 at 30", flat, incline, dip))
        assertEquals(bench, said("bench 3x8 at 60", flat, bench, incline)) // the usual one, if they do it
        assertEquals(bench, said("bench 3x8 at 60", flat, smith, dip)) // no telling which
        assertEquals(smith, said("smith machine bench 3x8 at 60", flat, incline)) // said, so not the one they do
    }

    @Test
    fun `a misheard name and bare numbers still log, for bodyweight`() = runTest {
        val pullUp = exercise(8, "Pull-up", ExerciseType.BODYWEIGHT)

        val reps = interpreter.interpret("Full Ops 10, 8, 6.", session, null, recent, library + pullUp) as QuickLogResult.Sets
        assertEquals(QuickLogTarget(pullUp, null, "full ops"), reps.target)
        assertEquals(listOf(SetFact(null, 10, null), SetFact(null, 8, null), SetFact(null, 6, null)), reps.sets)

        val holds = interpreter.interpret("flank 45, 40", session, null, recent, library) as QuickLogResult.Sets
        assertEquals(plank, holds.target.exercise)
        assertEquals(listOf(SetFact(null, null, 45), SetFact(null, null, 40)), holds.sets)
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun `nothing to log, or no exercise, is said so`() = runTest {
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NothingToLog), interpreter.interpret("bench", session, null, recent, library))
        // A name it doesn't know: said so, with the sets kept for when one is picked (#138).
        assertEquals(
            QuickLogResult.NotUnderstood(QuickLogResult.Reason.UnknownExercise, exerciseWords = "zercher squat", rest = "3x5 at 80"),
            interpreter.interpret("zercher squat 3x5 at 80", session, null, recent, library),
        )
        assertEquals(QuickLogResult.NotUnderstood(QuickLogResult.Reason.NoLastTime), interpreter.interpret("ohp same as last time", session, null, recent, library))
    }

    @Test
    fun `the model's sets must be numbers from the line, keeping what the parser read`() {
        assertNull(QuickLogInterpreter.acceptSets(ModelQuickLog(listOf(ModelLoggedSet(41.0, 6, 0))), "ohp 40 for 6", emptyList()))
        assertNull(QuickLogInterpreter.acceptSets(ModelQuickLog(listOf(ModelLoggedSet(40.0, 0, 0))), "ohp 40 for 6", emptyList())) // no reps or time
        assertEquals(listOf(SetFact(40.0, 6, null)), QuickLogInterpreter.acceptSets(ModelQuickLog(listOf(ModelLoggedSet(40.0, 6, 0))), "ohp 40 for 6", emptyList()))
        // "3 sets" stated, one set answered: rejected.
        assertNull(QuickLogInterpreter.acceptSets(ModelQuickLog(listOf(ModelLoggedSet(16.0, 15, 0))), "3 sets of bench 15 16", emptyList(), statedSets = 3))
        assertEquals(3, QuickLogInterpreter.statedSets("3 sets of bench at 15 reps 16 kg."))
        assertNull(QuickLogInterpreter.statedSets("3 sets of 6 at 40, last one 37.5 for 8"))
        // Dropping the 40 × 8 the parser read: rejected.
        val parsed = listOf(SetFact(50.0, 10, null), SetFact(40.0, 8, null))
        assertNull(QuickLogInterpreter.acceptSets(ModelQuickLog(listOf(ModelLoggedSet(50.0, 10, 0))), "row 3x10 at 50 then dropped to 40 for 8", parsed))
    }

    private fun setsJson(vararg sets: Pair<Double, Int>) =
        """{"sets": [${sets.joinToString { (kg, reps) -> """{"weightKg": $kg, "reps": $reps, "seconds": 0}""" }}]}"""

    private fun exercise(id: Long, name: String, type: ExerciseType = ExerciseType.STRENGTH, timed: Boolean = false) =
        Exercise(id, name, type, "Chest", "Barbell", 90, timed, false, if (type == ExerciseType.CARDIO) listOf(CardioMetric.DURATION) else null, null, null)

    private fun item(id: Long, exercise: Exercise, previous: List<PreviousSet> = emptyList()) =
        SessionExercise(id, exercise, listOf(WorkoutSet(id * 10, 1, null, null, null, isCompleted = false, isPr = false)), previous)
}
