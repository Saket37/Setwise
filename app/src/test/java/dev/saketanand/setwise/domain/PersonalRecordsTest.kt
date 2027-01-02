package dev.saketanand.setwise.domain

import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.PersonalBests
import dev.saketanand.setwise.domain.model.PersonalRecords
import dev.saketanand.setwise.domain.model.PrKind
import dev.saketanand.setwise.domain.model.PreviousSet
import dev.saketanand.setwise.domain.model.WorkoutSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalRecordsTest {

    private val bench = exercise(ExerciseType.STRENGTH)
    private val pullUp = exercise(ExerciseType.BODYWEIGHT)
    private val plank = exercise(ExerciseType.BODYWEIGHT, timed = true)
    private val treadmill = exercise(ExerciseType.CARDIO)

    private val benchHistory = PersonalBests.from(listOf(PreviousSet(60.0, 8), PreviousSet(57.5, 10), PreviousSet(60.0, 6)))

    @Test
    fun `bests come from the earlier sets`() {
        assertEquals(PreviousSet(60.0, 8), benchHistory.heaviest)
        // 57.5 × 10 → 76.7 beats 60 × 8 → 76.0
        assertEquals(PreviousSet(57.5, 10), benchHistory.bestEstimatedOneRepMax)
    }

    @Test
    fun `a heavier weight than ever is a weight record`() {
        val pr = PersonalRecords.find(bench, listOf(set(1, 60.0, 8), set(2, 62.5, 6)), benchHistory)!!

        assertEquals(PrKind.Weight, pr.kind)
        assertEquals(2L, pr.set.id)
        assertEquals(PreviousSet(60.0, 8), pr.previousBest)
    }

    @Test
    fun `more reps at the same weight is an estimated 1RM record`() {
        val pr = PersonalRecords.find(bench, listOf(set(1, 60.0, 10)), benchHistory)!!

        assertEquals(PrKind.EstimatedOneRepMax, pr.kind)
        assertEquals(PreviousSet(57.5, 10), pr.previousBest)
    }

    @Test
    fun `matching the best isn't a record`() {
        assertNull(PersonalRecords.find(bench, listOf(set(1, 60.0, 8)), benchHistory))
    }

    @Test
    fun `sets that aren't ticked off don't count`() {
        assertNull(PersonalRecords.find(bench, listOf(set(1, 100.0, 5, done = false)), benchHistory))
    }

    @Test
    fun `the first time an exercise is done is not a record`() {
        assertNull(PersonalRecords.find(bench, listOf(set(1, 100.0, 5)), PersonalBests.None))
    }

    @Test
    fun `bodyweight records are most reps, timed ones the longest hold`() {
        val pullUps = PersonalRecords.find(pullUp, listOf(set(1, null, 12)), PersonalBests.from(listOf(PreviousSet(null, 10))))!!
        assertEquals(PrKind.Reps, pullUps.kind)

        val hold = PersonalRecords.find(
            plank,
            listOf(set(1, null, null).copy(durationSec = 90)),
            PersonalBests.from(listOf(PreviousSet(null, null, durationSec = 75))),
        )!!
        assertEquals(PrKind.Duration, hold.kind)
    }

    @Test
    fun `more added weight than ever is a weight record for a bodyweight exercise`() {
        // From no weight at all, also when a set says 0 kg.
        assertEquals(record(PrKind.Weight, 2, PreviousSet(null, 10)), pullUps(listOf(null to 10, null to 8), null to 9, 5.0 to 6))
        assertEquals(record(PrKind.Weight, 1, PreviousSet(0.0, 10)), pullUps(listOf(0.0 to 10), 5.0 to 6))
        assertEquals(record(PrKind.Weight, 2, PreviousSet(20.0, 6)), pullUps(listOf(null to 12, 20.0 to 5, 20.0 to 6), 20.0 to 8, 22.5 to 5))
        // The most reps at the new weight, and before a record in reps.
        assertEquals(record(PrKind.Weight, 3, PreviousSet(null, 10)), pullUps(listOf(null to 10), null to 15, 5.0 to 6, 5.0 to 7))
        // A set without reps doesn't count, now or before.
        assertNull(pullUps(listOf(null to 10), 5.0 to null))
        assertEquals(record(PrKind.Weight, 1, PreviousSet(null, 10)), pullUps(listOf(null to 10, 30.0 to null), 5.0 to 6))
        assertNull(pullUps(emptyList(), 5.0 to 6))
    }

    @Test
    fun `reps are compared at the same added weight or more`() {
        val before = listOf(null to 12, 10.0 to 8, 20.0 to 5)
        assertEquals(record(PrKind.Reps, 1, PreviousSet(20.0, 5)), pullUps(before, 20.0 to 6))
        assertEquals(record(PrKind.Reps, 1, PreviousSet(10.0, 8)), pullUps(before, 10.0 to 9))
        assertEquals(record(PrKind.Reps, 1, PreviousSet(null, 12)), pullUps(before, null to 13))
        // Two of them: the heavier one.
        assertEquals(record(PrKind.Reps, 2, PreviousSet(10.0, 8)), pullUps(before, null to 13, 10.0 to 9))
        // As many as before, or as many as with more weight.
        assertNull(pullUps(before, null to 12, 10.0 to 8, 20.0 to 5))
        assertNull(pullUps(listOf(null to 6, 10.0 to 8), null to 8))
    }

    @Test
    fun `a warm-up with a weight not used before isn't a record`() {
        val before = listOf(null to 12, 20.0 to 3)
        assertNull(pullUps(before, 5.0 to 4, 20.0 to 3))
        // Unless it's more reps than ever, with or without weight.
        assertEquals(record(PrKind.Reps, 1, PreviousSet(null, 12)), pullUps(before, 5.0 to 13))
    }

    @Test
    fun `cardio has no records yet`() {
        assertNull(PersonalRecords.find(treadmill, listOf(set(1, null, null).copy(durationSec = 1800)), PersonalBests.from(listOf(PreviousSet(null, null, 600)))))
    }

    /** The record of pull-ups with these sets (added kg to reps), after [before]: its kind, set and earlier best. */
    private fun pullUps(before: List<Pair<Double?, Int?>>, vararg sets: Pair<Double?, Int?>): Triple<PrKind, Long, PreviousSet>? =
        PersonalRecords.find(
            pullUp,
            sets.mapIndexed { i, (kg, reps) -> set(i + 1L, kg, reps) },
            PersonalBests.from(before.map { (kg, reps) -> PreviousSet(kg, reps) }),
        )?.let { Triple(it.kind, it.set.id, it.previousBest) }

    private fun record(kind: PrKind, setId: Long, before: PreviousSet) = Triple(kind, setId, before)

    private fun set(id: Long, weightKg: Double?, reps: Int?, done: Boolean = true) =
        WorkoutSet(id = id, setNumber = id.toInt(), weightKg = weightKg, reps = reps, durationSec = null, isCompleted = done, isPr = false)

    private fun exercise(type: ExerciseType, timed: Boolean = false) = Exercise(
        id = 1, name = "x", type = type, muscleGroup = "Chest", equipment = "Barbell", defaultRestSec = 90,
        isTimed = timed, isCustom = false, metrics = null, calorieMethod = null, met = null,
    )
}
