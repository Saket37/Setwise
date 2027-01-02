package dev.saketanand.setwise.domain.health

import dev.saketanand.setwise.domain.model.Sex
import java.time.Duration
import java.time.Instant

/**
 * Calories from heart rate, by Keytel et al. (2005, without VO2max): kJ a minute from the heart
 * rate, weight and age, separately for men and women. Gross energy, as the app's formula.
 */
object HeartRateCalories {

    const val SOURCE = "heart_rate"

    /** Whose heart it is. [restingKcalPerMinute]: nobody burns less than at rest. */
    data class Person(val sex: Sex, val ageYears: Int, val weightKg: Double, val restingKcalPerMinute: Double)

    /** @param coverage how much of the workout the readings span (0–1). */
    data class Estimate(val kcal: Int, val coverage: Double)

    /**
     * Each reading stands for the time until the next one, at most [LONGEST_GAP]; the rest of the
     * workout counts at the average of what was measured. Null when they cover too little of it
     * ([ENOUGH_COVERAGE]): the watch was taken off, or only looked now and then.
     */
    fun estimate(readings: List<HeartRateReading>, from: Instant, to: Instant, person: Person): Estimate? {
        val inOrder = readings.filter { it.bpm in PLAUSIBLE_BPM && it.at >= from && it.at < to }.sortedBy { it.at }.distinctBy { it.at }
        val total = Duration.between(from, to).toMillis()
        if (inOrder.isEmpty() || total <= 0) return null

        var coveredMillis = 0L
        var kcal = 0.0
        inOrder.forEachIndexed { index, reading ->
            val next = inOrder.getOrNull(index + 1)?.at ?: to
            val millis = Duration.between(reading.at, next).toMillis().coerceAtMost(LONGEST_GAP.toMillis())
            coveredMillis += millis
            kcal += kcalPerMinute(reading.bpm, person) * millis / MILLIS_PER_MINUTE
        }
        val coverage = coveredMillis.toDouble() / total
        if (coverage < ENOUGH_COVERAGE) return null
        return Estimate(kcal = Math.round(kcal / coverage).toInt(), coverage = coverage)
    }

    fun kcalPerMinute(bpm: Int, person: Person): Double {
        val kj = when (person.sex) {
            Sex.Male -> -55.0969 + 0.6309 * bpm + 0.1988 * person.weightKg + 0.2017 * person.ageYears
            Sex.Female -> -20.4022 + 0.4472 * bpm - 0.1263 * person.weightKg + 0.074 * person.ageYears
        }
        return (kj / KJ_PER_KCAL).coerceAtLeast(person.restingKcalPerMinute)
    }

    private val PLAUSIBLE_BPM = 30..230
    private val LONGEST_GAP: Duration = Duration.ofMinutes(5)
    private const val ENOUGH_COVERAGE = 0.7
    private const val KJ_PER_KCAL = 4.184
    private const val MILLIS_PER_MINUTE = 60_000.0
}
