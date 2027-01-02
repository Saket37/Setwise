package dev.saketanand.setwise.data.repository

import androidx.room.Room
import dev.saketanand.setwise.data.local.SetwiseDatabase
import dev.saketanand.setwise.domain.model.BodyMeasurement
import dev.saketanand.setwise.domain.model.BodyMetric
import dev.saketanand.setwise.domain.model.BodySegment
import dev.saketanand.setwise.domain.model.NormalRange
import dev.saketanand.setwise.domain.model.Rating
import dev.saketanand.setwise.domain.model.ReportDetails
import dev.saketanand.setwise.domain.model.SegmentValues
import dev.saketanand.setwise.domain.model.UserSettings
import dev.saketanand.setwise.testing.FakeUserSettingsRepository
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Body checks in the body_measurements table (an in-memory database on Robolectric). */
@RunWith(RobolectricTestRunner::class)
class BodyRepositoryImplTest {

    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), SetwiseDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val settings = FakeUserSettingsRepository(UserSettings(bodyWeightKg = 82.0))
    private val body = BodyRepositoryImpl(db.bodyMeasurementDao(), settings, Evening)

    @After fun tearDown() = db.close()

    @Test
    fun `no measurements at first`() = runTest {
        assertTrue(body.observeMeasurements().first().isEmpty())
    }

    @Test
    fun `measurements are kept newest first, and the newest weight is the profile's`() = runTest {
        body.add(BodyMeasurement(1, on(1), weightKg = 80.0))
        body.add(BodyMeasurement(2, on(20), bodyFatPercent = 18.5)) // newer, no weight
        val report = BodyMeasurement(3, on(10), weightKg = 78.4, muscleMassKg = 35.1, bmrKcal = 1_750, visceralFat = 6.0, source = BodyMeasurement.Source.Report)
        body.add(report)

        assertEquals(listOf(2L, 3L, 1L), body.observeMeasurements().first().map { it.id })
        assertEquals(report, body.observeMeasurements().first()[1]) // every field round-trips
        assertEquals(78.4, settings.settings.value.bodyWeightKg)
    }

    @Test
    fun `an older check doesn't replace a weight that came after it`() = runTest {
        settings.setBodyWeightKg(77.0, measuredAt = Instant.parse("2026-09-20T07:00:00Z")) // from a scale

        body.add(BodyMeasurement(1, on(10), weightKg = 80.0))
        assertEquals(77.0, settings.settings.value.bodyWeightKg)

        body.add(BodyMeasurement(2, on(20), weightKg = 76.5)) // the same day: what was entered counts
        assertEquals(76.5, settings.settings.value.bodyWeightKg)
        assertEquals(Instant.parse("2026-09-21T00:00:00Z"), settings.settings.value.bodyWeightAt)

        body.add(BodyMeasurement(3, on(28), weightKg = 76.0)) // today: as of now, not the end of the day
        assertEquals(Evening.now(), settings.settings.value.bodyWeightAt)

        settings.setBodyWeightKg(null)
        body.add(BodyMeasurement(3, on(28), weightKg = 75.5))
        assertEquals(75.5, settings.settings.value.bodyWeightKg)
    }

    @Test
    fun `an old check doesn't bring back today's, after a weight typed in since`() = runTest {
        body.add(BodyMeasurement(1, on(28), weightKg = 80.0))
        settings.setBodyWeightKg(75.0, measuredAt = Evening.now())

        body.add(BodyMeasurement(2, on(10), weightKg = 82.0))
        assertEquals(75.0, settings.settings.value.bodyWeightKg)

        body.add(BodyMeasurement(1, on(28), weightKg = 74.0)) // today's own correction counts
        assertEquals(74.0, settings.settings.value.bodyWeightKg)
    }

    @Test
    fun `a check deleted for its wrong date no longer holds the profile's weight`() = runTest {
        body.add(BodyMeasurement(1, on(10), weightKg = 80.0))
        body.add(BodyMeasurement(2, on(28), weightKg = 90.0)) // an old report, left on today
        body.delete(2)
        assertEquals(80.0, settings.settings.value.bodyWeightKg)
        body.add(BodyMeasurement(3, on(1), weightKg = 90.0)) // again, with its own date
        assertEquals(80.0, settings.settings.value.bodyWeightKg)

        settings.setBodyWeightKg(75.0, measuredAt = Evening.now()) // typed in since: not the deleted check's
        body.add(BodyMeasurement(4, on(28), weightKg = null, bodyFatPercent = 20.0))
        body.delete(4)
        body.delete(1)
        body.add(BodyMeasurement(5, on(2), weightKg = 79.0))
        assertEquals(75.0, settings.settings.value.bodyWeightKg)
    }

    @Test
    fun `deleting a check leaves a weight that only happens to be the same`() = runTest {
        body.add(BodyMeasurement(1, on(1), weightKg = 80.0))
        body.add(BodyMeasurement(2, on(10), weightKg = 85.0))
        settings.setBodyWeightKg(80.0, measuredAt = Evening.now()) // typed in today

        body.delete(1)

        assertEquals(80.0 to Evening.now(), settings.settings.value.let { it.bodyWeightKg to it.bodyWeightAt })
    }

    @Test
    fun `deleting the only check leaves its weight until there's any other`() = runTest {
        body.add(BodyMeasurement(1, on(28), weightKg = 90.0))

        body.delete(1)

        assertEquals(90.0 to Instant.EPOCH, settings.settings.value.let { it.bodyWeightKg to it.bodyWeightAt })
    }

    @Test
    fun `adding one with the same id edits it, and delete removes it`() = runTest {
        body.add(BodyMeasurement(1, on(1), weightKg = 80.0))
        body.add(BodyMeasurement(2, on(2), weightKg = 79.0))

        body.add(BodyMeasurement(1, on(1), weightKg = 81.0))
        assertEquals(listOf(79.0, 81.0), body.observeMeasurements().first().map { it.weightKg })

        body.delete(2)
        assertEquals(listOf(1L), body.observeMeasurements().first().map { it.id })
    }

    @Test
    fun `a check without a weight leaves the profile's weight as it is`() = runTest {
        body.add(BodyMeasurement(1, on(1), bodyFatPercent = 18.0))
        assertEquals(82.0, settings.settings.value.bodyWeightKg)
    }

    @Test
    fun `a report's details and segments are kept, replaced on edit, and go with it on delete`() = runTest {
        val details = ReportDetails(
            fatMassKg = 19.7, fatFreeMassKg = 61.5, bodyWaterL = 44.6, bmi = 26.8, waistHipRatio = 0.92, fitnessScore = 71,
            muscleControlKg = 0.0, fatControlKg = -9.6,
            ranges = mapOf(BodyMetric.Weight to NormalRange(56.0, 75.8), BodyMetric.Visceral to NormalRange(null, 10.0)),
            segments = listOf(
                SegmentValues(BodySegment.RightArm, 3.72, Rating.Normal, 24.1, 1.4, Rating.Over),
                SegmentValues(BodySegment.LeftLeg, 9.05, Rating.Under, 21.9, 2.6, Rating.Normal),
            ),
        )
        val report = BodyMeasurement(1, on(5), weightKg = 81.2, source = BodyMeasurement.Source.Report, details = details)

        body.add(report)
        assertEquals(report, body.observeMeasurements().first().single())

        val edited = report.copy(details = details.copy(segments = details.segments.take(1)))
        body.add(edited)
        assertEquals(edited, body.observeMeasurements().first().single())

        body.delete(1)
        assertTrue(body.observeMeasurements().first().isEmpty())
        assertEquals(0, db.query("SELECT COUNT(*) FROM body_segments", null).use { it.moveToFirst(); it.getInt(0) })
    }

    private object Evening : DateProvider {
        override val zone: ZoneId = ZoneId.of("UTC")
        override fun now(): Instant = Instant.parse("2026-09-28T18:00:00Z")
        override fun today(): Flow<LocalDate> = flowOf(on(28))
    }

    private companion object {
        fun on(day: Int): LocalDate = LocalDate.of(2026, 9, day)
    }
}
