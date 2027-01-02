package dev.saketanand.setwise.domain.health

import dev.saketanand.setwise.domain.model.Sex
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HeartRateCaloriesTest {

    private val from = Instant.parse("2026-10-03T12:00:00Z")
    private val to = from.plusSeconds(3_600)
    private val man = HeartRateCalories.Person(Sex.Male, ageYears = 30, weightKg = 70.0, restingKcalPerMinute = 1.17)

    private fun everyMinute(bpm: Int, minutes: IntRange = 0..59) = minutes.map { HeartRateReading(from.plusSeconds(it * 60L), bpm) }
    private fun kcal(readings: List<HeartRateReading>, person: HeartRateCalories.Person = man) =
        HeartRateCalories.estimate(readings, from, to, person)?.kcal

    @Test
    fun `an hour at 120 is what the equation says, for men and women`() {
        // (-55.0969 + 0.6309×120 + 0.1988×70 + 0.2017×30) ÷ 4.184 = 9.70 a minute
        assertEquals(582, kcal(everyMinute(120)))
        // (-20.4022 + 0.4472×120 - 0.1263×60 + 0.074×30) ÷ 4.184 = 6.67 a minute
        assertEquals(400, kcal(everyMinute(120), man.copy(sex = Sex.Female, weightKg = 60.0)))
    }

    @Test
    fun `never less than at rest`() {
        assertEquals(70, kcal(everyMinute(60))) // the equation goes below zero there
    }

    @Test
    fun `a gap counts at the average of the rest, too many gaps give nothing`() {
        assertEquals(582, kcal(everyMinute(120, 0..47))) // 52 of 60 minutes, with the last reading's five
        assertNull(kcal(everyMinute(120, 0..30))) // the watch came off half way
        assertNull(kcal((0..59 step 15).flatMap { everyMinute(120, it..it) })) // only looks now and then
        assertNull(kcal(emptyList()))
    }

    @Test
    fun `readings out of order, twice, outside the workout or impossible don't count`() {
        val clean = everyMinute(120)
        val messy = clean.reversed() + clean + HeartRateReading(from.minusSeconds(5), 200) + HeartRateReading(to, 200) +
            HeartRateReading(from.plusSeconds(90), 0) + HeartRateReading(from.plusSeconds(91), 300)
        assertEquals(kcal(clean), kcal(messy))
    }

    @Test
    fun `a workout without length has none`() {
        assertNull(HeartRateCalories.estimate(everyMinute(120), from, from, man))
        assertNull(HeartRateCalories.estimate(everyMinute(120), to, from, man))
        assertNotNull(HeartRateCalories.estimate(everyMinute(120), from, to, man))
    }
}
