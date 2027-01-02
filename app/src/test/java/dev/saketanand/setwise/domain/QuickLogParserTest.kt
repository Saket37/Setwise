package dev.saketanand.setwise.domain

import dev.saketanand.setwise.domain.model.CardioValues
import dev.saketanand.setwise.domain.model.QuickLogParse
import dev.saketanand.setwise.domain.model.QuickLogParser
import dev.saketanand.setwise.domain.model.SetFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickLogParserTest {

    private fun kg(weight: Double, reps: Int, times: Int = 1) = List(times) { SetFact(weight, reps, null) }
    private fun reps(vararg reps: Int) = reps.map { SetFact(null, it, null) }
    private fun secs(seconds: Int, times: Int) = List(times) { SetFact(null, null, seconds) }

    private fun check(text: String, phrase: String?, sets: List<SetFact>) {
        val parse = QuickLogParser.parse(text)
        assertEquals(text, QuickLogParse(phrase, sets, notInCardio = parse.notInCardio), parse)
        assertTrue(text, parse.isComplete)
    }

    @Test
    fun `sets × reps at a weight`() {
        check("bench 3x8 at 60", "bench", kg(60.0, 8, 3))
        check("Bench 3 x 8 @ 60kg", "bench", kg(60.0, 8, 3))
        check("row 3 sets of 10 with 50", "row", kg(50.0, 10, 3))
        check("ohp 3 sets of 6 at 40", "ohp", kg(40.0, 6, 3))
        check("squat 4x5 at 102,5", "squat", kg(102.5, 5, 4))
    }

    @Test
    fun `weight × reps, one set or several`() {
        check("deadlift 140x5x3", "deadlift", kg(140.0, 5, 3))
        check("curls 12.5 x 10 x 3", "curls", kg(12.5, 10, 3))
        check("bench 60x8", "bench", kg(60.0, 8))
        check("squat 100 for 5, 105 for 3", "squat", kg(100.0, 5) + kg(105.0, 3))
        check("press 40 for 6 x 3", "press", kg(40.0, 6, 3))
        check("press 40kg for 6 for 3 sets", "press", kg(40.0, 6, 3))
        check("lateral raise 8kg 15 reps", "lateral raise", kg(8.0, 15))
        check("leg curl 12 reps at 40", "leg curl", kg(40.0, 12))
        check("60 for 8", null, kg(60.0, 8)) // no exercise: the open one
    }

    @Test
    fun `a weight in kg before or after its sets`() {
        val three = kg(60.0, 8, 3)
        listOf(
            "bench 60kg 3x8", "bench 60kg - 3x8", "bench at 60kg 3x8", "bench 60kg 3 x 8 reps", "bench 60kg 3 sets of 8", "bench 60kg 3 sets 8 reps",
            "bench 60kg for 3 sets of 8", "bench 60kg for 3x8", "bench 60kg x 8 x 3", "bench 60kg x 8 reps x 3 sets", "bench 60kg 8 reps x 3", "bench 60 for 8 reps x 3",
            "bench 3x8 60kg", "bench 3x8x60kg", "bench 3x8x60", "bench 3 x 60kg x 8", "bench 3 sets of 8 60kg", "bench 3 sets of 8 reps 60kg", "bench 3 sets 8 reps 60kg",
            "bench 3 sets 8 reps at 60", "bench 8 reps 60kg x 3", "bench sixty kilos three sets of eight", "bench 60 kilos 3 by 8",
        ).forEach { check(it, "bench", three) }
        listOf("bench 60kg x 8", "bench 60 kg x 8", "bench 60kgx8", "bench 60kg 8", "bench 8x60kg", "bench 8 reps 60kg", "bench sixty kilos by eight")
            .forEach { check(it, "bench", kg(60.0, 8)) }
        check("bench 102,5 kg x 5", "bench", kg(102.5, 5))
        check("pull ups +10kg 3x8", "pull ups", kg(10.0, 8, 3))
        check("plank 10kg 3x60s", "plank", List(3) { SetFact(10.0, null, 60) })
    }

    @Test
    fun `each set keeps its own weight`() {
        val two = kg(60.0, 8, 3) + kg(80.0, 5, 3)
        listOf(
            "bench 60kg 3x8, 80kg 3x5", "bench 3x8 60kg, 3x5 80kg", "bench 3x8 60kg 3x5 80kg", "bench 60kg 3x8, 3x5 80kg", "bench 3x8 at 60, 80kg 3x5",
            "bench 60kg 3 sets of 8 then 80kg 3 sets of 5",
        ).forEach { check(it, "bench", two) }
        val each = kg(60.0, 8) + kg(65.0, 6)
        listOf("bench 60kg x 8, 65kg x 6", "bench 60kg 8, 65kg 6", "bench 60kg 8 reps, 65kg 6 reps", "bench 8 reps 60kg, 6 reps 65kg", "bench 8x60kg, 6x65kg")
            .forEach { check(it, "bench", each) }
        check("bench 60kg 8,8,7, 50kg 12, 10", "bench", kg(60.0, 8, 2) + kg(60.0, 7) + kg(50.0, 12) + kg(50.0, 10))
        check("bench 60kg x 8 x 8 x 7", "bench", kg(60.0, 8, 2) + kg(60.0, 7))
        check("bench 60kg x8 x8 x7", "bench", kg(60.0, 8, 2) + kg(60.0, 7))
        check("bench 60kg 8 reps, 65kg x 6", "bench", kg(60.0, 8) + kg(65.0, 6))
        check("bench 60kg x 8, 50kg 3x10", "bench", kg(60.0, 8) + kg(50.0, 10, 3))
        check("bench 3x8, 60kg x 8", "bench", reps(8, 8, 8) + kg(60.0, 8))
        check("deadlift 140x5x3, 60kg 3x8", "deadlift", kg(140.0, 5, 3) + kg(60.0, 8, 3))
        check("bench 60kg 3x8 last one 55kg", "bench", kg(60.0, 8, 2) + kg(55.0, 8))
        check("pull ups 12 reps x 3", "pull ups", reps(12, 12, 12))
        check("plank 3 sets 45 sec", "plank", secs(45, 3))
    }

    @Test
    fun `a weight belongs to the sets on its side of a comma`() {
        check("bench 2x10, 60kg 3x8, 80kg 3x5", "bench", reps(10, 10) + kg(60.0, 8, 3) + kg(80.0, 5, 3))
        check("bench 3x8 at 60, 80kg 3x5, 90kg 3x3", "bench", kg(60.0, 8, 3) + kg(80.0, 5, 3) + kg(90.0, 3, 3))
        check("bench 3x8 60kg, 80kg 3x5", "bench", kg(60.0, 8, 3) + kg(80.0, 5, 3))
        listOf("pull ups 3x8, 10kg 3x5", "pull ups 3x8; +10kg 3x5", "pull ups 3x8 - 10kg 3x5", "pull ups three sets of eight, ten kilos three sets of five")
            .forEach { check(it, "pull ups", reps(8, 8, 8) + kg(10.0, 5, 3)) }
        check("plank 3x45s, 10kg 2x30s", "plank", secs(45, 3) + List(2) { SetFact(10.0, null, 30) })
        val warmUpFirst = reps(12) + kg(60.0, 8) + kg(65.0, 6)
        listOf("bench 12 reps, 60kg 8 reps, 65kg 6 reps", "bench 12 reps, 8 reps 60kg, 6 reps 65kg", "bench 12 reps, 60kg x 8, 65kg x 6")
            .forEach { check(it, "bench", warmUpFirst) }
        check("bench 2x10, 60kg 5,5,5", "bench", reps(10, 10) + kg(60.0, 5, 3))
        check("pull ups 8 reps at 10kg, 3x5", "pull ups", kg(10.0, 8) + reps(5, 5, 5))
        check("bench 60 for 8 for 3 sets, 10 reps at 50", "bench", kg(60.0, 8, 3) + kg(50.0, 10))
        check("pull ups 10kg 8 reps 3 sets, 12 reps", "pull ups", kg(10.0, 8, 3) + reps(12))
        // After a hold, x3 is a count.
        listOf("plank 45s, x3", "plank 45s x3").forEach { check(it, "plank", secs(45, 3)) }
        // An x after a comma is the next set's reps, not a count.
        check("push ups 20 reps, x15", "push ups", reps(20, 15))
        check("pull ups 12 reps, x10, x8", "pull ups", reps(12, 10, 8))
        check("bench 60x10, x8", "bench", kg(60.0, 10) + reps(8))
        check("bench 60kg, x8", "bench", kg(60.0, 8))
        check("bench 3x8 at 60kg, x5", "bench", kg(60.0, 8, 3) + reps(5))
        // Nothing else between the commas: across them.
        listOf("bench 3x8, 60kg", "bench 60kg, 3x8", "bench: 60kg - 3x8", "bench sixty kilos, three sets of eight", "bench 3 sets, 8 reps, 60kg")
            .forEach { check(it, "bench", kg(60.0, 8, 3)) }
        listOf("bench 3x8, 60kg, 3x5, 80kg", "bench 60kg, 3x8, 80kg, 3x5").forEach { check(it, "bench", kg(60.0, 8, 3) + kg(80.0, 5, 3)) }
    }

    @Test
    fun `a set count isn't for the first of the reps it counts`() {
        // "3 sets" of what follows: each its own. The 3 is named as not read.
        for (to in listOf(": ", ", ", " - ", ":", " ")) {
            assertEquals(to, reps(12, 10, 8), QuickLogParser.parse("pull ups 3 sets${to}12 reps, 10 reps, 8 reps").sets)
            assertEquals(to, reps(12, 10), QuickLogParser.parse("pull ups 2 sets${to}12 reps, 10 reps").sets)
            val each = kg(60.0, 8) + kg(65.0, 8) + kg(70.0, 6)
            assertEquals(to, each, QuickLogParser.parse("bench 3 sets${to}8 reps at 60, 8 reps at 65, 6 reps at 70").sets)
        }
        // For what's before it, not the next one.
        assertEquals(kg(60.0, 8) + kg(80.0, 5), QuickLogParser.parse("bench 8 reps at 60kg 3 sets, 5 reps at 80kg").sets)
        // One count for one set of reps, each time.
        for (to in listOf(": ", ", ", " - ", " ")) {
            check("pull ups 3 sets${to}8 reps", "pull ups", reps(8, 8, 8))
            check("bench 3 sets${to}8 reps at 60, 2 sets${to}5 reps at 80", "bench", kg(60.0, 8, 3) + kg(80.0, 5, 2))
            check("bench 2 sets${to}8 reps at 60, 2 sets${to}5 reps at 80", "bench", kg(60.0, 8, 2) + kg(80.0, 5, 2))
        }
        check("bench 3 sets, 8 reps, 60kg", "bench", kg(60.0, 8, 3))
        check("bench 3 sets 8 reps at 60, 5 reps at 80", "bench", kg(60.0, 8, 3) + kg(80.0, 5))
    }

    @Test
    fun `without commas a weight goes with what's said next to it`() {
        check("squat 60kg for 10 3 sets of 5 at 100kg 2 sets of 3 at 110kg", "squat", kg(60.0, 10) + kg(100.0, 5, 3) + kg(110.0, 3, 2))
        check("bench 3x8 60kg 5 reps", "bench", reps(8, 8, 8) + kg(60.0, 5))
        check("bench 3x8 60kg 5,5,5", "bench", reps(8, 8, 8) + kg(60.0, 5, 3))
        check("bench 8 reps at 60kg 2x10", "bench", kg(60.0, 8) + reps(10, 10))
        check("bench 8 reps 60kg 6 reps 65kg", "bench", kg(60.0, 8) + kg(65.0, 6))
        check("bench 60kg 8 reps 2 sets of 5", "bench", kg(60.0, 8) + reps(5, 5))
        check("bench 10 reps 60kg 15 reps", "bench", reps(10) + kg(60.0, 15))
        check("bench 3 sets of 8 reps at 60kg x15", "bench", kg(60.0, 8, 3) + reps(15))
        check("bench 3x8 at 60kg x5", "bench", kg(60.0, 8, 3) + reps(5))
        check("pull ups 3x5 reps x6", "pull ups", reps(5, 5, 5, 6))
    }

    @Test
    fun `which number is the sets`() {
        listOf(
            "bench for three sets of eight at sixty", "bench for 3x8 at 60", "bench 60 for 3 sets of 8", "bench 60kg for 3 sets of 8", "bench at 60 for 3 sets of 8 reps",
            "bench 60 for 3x8", "bench 60 for 8 x 3", "bench 60 for 8 for 3 sets", "bench 8 reps at 60kg x 3", "bench 8 reps at 60 x 3", "bench 8 reps 60kg x 3 sets",
        ).forEach { check(it, "bench", kg(60.0, 8, 3)) }
        check("pull ups for 3 sets of 8", "pull ups", reps(8, 8, 8))
        listOf("deadlift 140 for 3 x 5 sets", "deadlift 140kg for 3 reps x 5", "deadlift 140 for 3 reps x 5 sets", "deadlift 140 for 5 x 3 reps")
            .forEach { check(it, "deadlift", kg(140.0, 3, 5)) }
        listOf("deadlift 140 for 3 x 5", "deadlift 140 for 3 x 5 reps", "deadlift 3 x 5 sets at 140").forEach { check(it, "deadlift", kg(140.0, 5, 3)) }
        check("squat 100x5x5 reps", "squat", kg(100.0, 5, 5))
        check("press 20x5x5 reps", "press", kg(20.0, 5, 5))
        // "reps" after a list is the last one's too.
        check("squat 100kg 5,5,5 reps", "squat", kg(100.0, 5, 3))
        check("bench 80kg x 8, 8, 7 reps", "bench", kg(80.0, 8, 2) + kg(80.0, 7))
    }

    @Test
    fun `a last set that's some kg more or less is named, not logged`() {
        listOf("+5kg", "5kg less", "with 5kg less", "2.5kg heavier").forEach { change ->
            val parse = QuickLogParser.parse("bench 3x8 at 60, last one $change")
            assertEquals(change, kg(60.0, 8, 3), parse.sets)
            assertTrue(change, parse.leftover.any { it.contains(Regex("\\d")) } && "last" in parse.leftover)
        }
        // As typed, and after number words that get shorter as digits.
        listOf("Bench 3x8 at 60. Last set +5kg", "Bench three sets of eight at sixty. Last set +5kg").forEach { assertEquals(it, kg(60.0, 8, 3), QuickLogParser.parse(it).sets) }
    }

    @Test
    fun `bodyweight reps and timed holds`() {
        check("pullups 3x10", "pullups", reps(10, 10, 10))
        check("dips x12 x12 x10", "dips", reps(12, 12, 10))
        check("push ups 25 reps", "push ups", reps(25))
        check("plank 3x45s", "plank", secs(45, 3))
        check("side plank 3 sets of 30 seconds", "side plank", secs(30, 3))
        check("dead hang 60 sec", "dead hang", secs(60, 1))
    }

    @Test
    fun `cardio and same as last time`() {
        assertEquals(
            QuickLogParse("treadmill", cardio = CardioValues(1_800, inclinePct = 6.0), notInSets = listOf("30 min", "6 % incline")),
            QuickLogParser.parse("treadmill 30 min 6% incline"),
        )
        assertEquals(
            QuickLogParse("run", cardio = CardioValues(1_500, distanceKm = 5.0), notInSets = listOf("5 km", "25 min")),
            QuickLogParser.parse("run 5 km in 25 minutes"),
        )
        assertEquals(
            QuickLogParse("bike", cardio = CardioValues(1_200, level = 8), notInSets = listOf("20 min", "level 8")),
            QuickLogParser.parse("bike 20min level 8"),
        )
        assertEquals(QuickLogParse(null, sameAsLastTime = true), QuickLogParser.parse("same as last time"))
        assertEquals(QuickLogParse("bench", sameAsLastTime = true), QuickLogParser.parse("Bench, same as last time"))
    }

    @Test
    fun `last one changes the final set, twice is two, more sets add`() {
        check("ohp 3 sets of 6 at 40, last one 37.5 for 8", "ohp", kg(40.0, 6, 2) + kg(37.5, 8))
        check("lat pulldown 3x12 at 50 but the last set only 9 reps", "lat pulldown", kg(50.0, 12, 2) + kg(50.0, 9))
        check("bench 3x8 at 60, last one at 55", "bench", kg(60.0, 8, 2) + kg(55.0, 8))
        check("row 4 sets of 10 at 50, final set 45 for 12", "row", kg(50.0, 10, 3) + kg(45.0, 12))
        check("ohp 40 for 6 twice", "ohp", kg(40.0, 6, 2))
        check("barbell curl 30 for 10 twice then 25 for 12", "barbell curl", kg(30.0, 10, 2) + kg(25.0, 12))
        check("squat 100 for 5 then 2 more sets of 5 at 105", "squat", kg(100.0, 5) + kg(105.0, 5, 2))
    }

    @Test
    fun `what isn't used is named in the line's order`() {
        val lift = QuickLogParser.parse("45 bench 3x8 at 60 in 10 min felt easy")
        assertEquals(listOf("45", "felt", "easy"), lift.leftover)
        assertEquals(listOf("45", "10 min", "felt", "easy"), lift.notInSets)

        val cardio = QuickLogParser.parse("treadmill 5 min warm up, 20 min at 8 km/h, 5x30s sprints")
        assertEquals(CardioValues(1_200, speedMinKmh = 8.0, speedMaxKmh = 8.0), cardio.cardio)
        assertEquals(listOf("5 min", "warm", "up", "5 x 30 s", "sprints"), cardio.notInCardio)
        assertEquals(listOf("5 min"), cardio.replaced)
    }

    @Test
    fun `a hold's minutes as seconds`() {
        val lines = mapOf(
            "plank 3x2 min" to "plank 3x120 s",
            "plank 1 min 30 sec, 45s" to "plank 90 s, 45s",
            "plank 1 min, 45s" to "plank 60 s, 45s", // two holds
            "plank 2 minutes and 15 seconds" to "plank 135 s",
            "plank 1.5 min" to "plank 90 s",
            "plank 1,5 min" to "plank 90 s",
            "plank 3x1,5 min" to "plank 3x90 s",
            "plank 3x1:30" to "plank 3x90 s",
            "plank 1:30 min" to "plank 90 s",
            "plank 45s" to "plank 45s",
            "plank 2 minor slips" to "plank 2 minor slips",
        )
        assertEquals(lines, lines.mapValues { (line, _) -> QuickLogParser.minutesAsSeconds(line) })
    }

    @Test
    fun `anything it can't place is left over for the model`() {
        val parse = QuickLogParser.parse("bench 60 for 8, 8, 7")
        assertEquals("bench", parse.exercisePhrase)
        assertEquals(kg(60.0, 8), parse.sets)
        assertEquals(listOf("8", "7"), parse.leftover)
        assertFalse(parse.isComplete)

        // One set before "last one": nothing to change, so it's the model's.
        assertEquals(listOf("last"), QuickLogParser.parse("bench 60 for 8, last one 55 for 10").leftover)
        assertEquals(listOf("dropped"), QuickLogParser.parse("row 3x10 at 50 then dropped to 40 for 8").leftover)
        // Numbers on their own, for the interpreter (reps of a bodyweight exercise).
        QuickLogParser.parse("pull ups 10, 8, 6").let {
            assertEquals("pull ups", it.exercisePhrase)
            assertEquals(listOf(10, 8, 6), it.bare)
            assertFalse(it.isComplete)
        }
        assertFalse(QuickLogParser.parse("bench").isComplete) // nothing to log
        assertFalse(QuickLogParser.parse("bench 3x8 at 900").isComplete) // 900 kg: not believed
    }

    @Test
    fun `lines as speech-to-text writes them`() {
        check("bench three sets of eight at sixty", "bench", kg(60.0, 8, 3))
        check("Squat 3 by 5 at 100 kilos", "squat", kg(100.0, 5, 3))
        check("curls 12 and a half for 10", "curls", kg(12.5, 10))
        check("ohp thirty seven point five for eight", "ohp", kg(37.5, 8))
        check("deadlift a hundred and forty for five", "deadlift", kg(140.0, 5))
        check("plank three by forty-five seconds", "plank", secs(45, 3))
        check("Bench 60 for 8.", "bench", kg(60.0, 8))
        check("Squad 100 for 5, then two more sets of five at 105.", "squad", kg(100.0, 5) + kg(105.0, 5, 2))
        check("Flank 45 seconds, three times.", "flank", secs(45, 3))
        check("push ups 20 reps twice", "push ups", reps(20, 20))
        check("3 sets of bench at 15 reps 16 kg.", "bench", kg(16.0, 15, 3))
        check("two sets of curls 12 reps at 10 kg", "curls", kg(10.0, 12, 2))
        // Notes-app notation: a weight, then each set's reps.
        check("Squat: 100kg 5,5,5", "squat", kg(100.0, 5, 3))
        check("Romanian deadlift 80kg x 8, 8, 7", "romanian deadlift", kg(80.0, 8, 2) + kg(80.0, 7))
        check("incline db press 22kg - 10, 9, 8", "incline db press", kg(22.0, 10) + kg(22.0, 9) + kg(22.0, 8))
        check("lateral raises 10 kg 15 reps 3 sets", "lateral raises", kg(10.0, 15, 3))
        assertEquals(
            CardioValues(1_200, inclinePct = 6.0, distanceKm = 2.0),
            QuickLogParser.parse("treadmill twenty minutes six percent incline two kilometers").cardio,
        )
    }

    @Test
    fun `a hundred is a number wherever it's said`() {
        check("bench three sets of five at a hundred", "bench", kg(100.0, 5, 3))
        check("squat 3x5 at a hundred and ten", "squat", kg(110.0, 5, 3))
        check("squat a hundred for five, a hundred and two point five for three", "squat", kg(100.0, 5) + kg(102.5, 3))
        check("deadlift a hundred kilos for five", "deadlift", kg(100.0, 5))
        assertEquals("bench 3x5 at 100, last one 95 for 3", QuickLogParser.withDigits("bench 3x5 at a hundred, last one ninety five for three"))
    }

    @Test
    fun `number words that aren't counts stay words`() {
        assertEquals("a hundred pushups challenge", QuickLogParser.withDigits("a hundred pushups challenge"))
        assertEquals("a one arm row 3x10", QuickLogParser.withDigits("a one arm row 3x10"))
        assertEquals("one arm dumbbell row 3 x 10", QuickLogParser.withDigits("One arm dumbbell row three x ten"))
        assertEquals("ohp 40 for 6, last one 37.5 for 8", QuickLogParser.withDigits("ohp forty for six, last one thirty seven and a half for eight"))
    }
}
