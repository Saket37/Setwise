package dev.saketanand.setwise.data.prefs

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.saketanand.setwise.domain.model.Sex
import dev.saketanand.setwise.domain.model.UserSettings
import dev.saketanand.setwise.domain.model.WeeklyRecap
import dev.saketanand.setwise.util.DateProvider
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Runs against a real DataStore file in a temp folder (plain JVM, no Android needed). */
class DataStoreUserSettingsRepositoryTest {

    @get:Rule val folder = TemporaryFolder()

    private fun newRepository() = DataStoreUserSettingsRepository(
        PreferenceDataStoreFactory.create(produceFile = { File(folder.root, "test.preferences_pb") }),
        FixedNow,
    )

    @Test
    fun `defaults before anything is set`() = runTest {
        assertEquals(UserSettings(), newRepository().settings.first())
    }

    @Test
    fun `restoring replaces every setting and leaves implausible ones out`() = runTest {
        val repository = newRepository()
        repository.setName("Before")
        repository.setHeightCm(180.0)
        repository.setRestSecOverride(90)
        repository.setWeeklyRecap(WeeklyRecap(LocalDate.of(2026, 9, 28), "About the old workouts"))
        repository.setCheckInLastAskedOn(LocalDate.of(2026, 10, 5))

        repository.restore(UserSettings(name = "After", bodyWeightKg = 4000.0, heightCm = 2.0, restSecOverride = 0, restSound = false, noFixedTrainingDays = true))

        assertEquals(
            UserSettings(
                name = "After", restSound = false, noFixedTrainingDays = true, onboardingDone = true,
                checkInLastAskedOn = LocalDate.of(2026, 10, 5), // still not asked twice today
            ),
            repository.settings.first(),
        )
    }

    @Test
    fun `None is kept apart from not set, and days given turn it off`() = runTest {
        val repository = newRepository()
        assertEquals(false, repository.settings.first().noFixedTrainingDays) // not set

        repository.setTrainingDays(emptySet(), noFixedDays = true)
        assertTrue(repository.settings.first().noFixedTrainingDays)

        repository.setTrainingDays(setOf(DayOfWeek.MONDAY))
        assertEquals(false, repository.settings.first().noFixedTrainingDays)
        assertEquals(setOf(DayOfWeek.MONDAY), repository.settings.first().trainingDays)
    }

    @Test
    fun `settings are saved and read back`() = runTest {
        val repository = newRepository()

        assertTrue(repository.setBodyWeightKg(72.5))
        repository.setTrainingDays(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))
        repository.setAskAboutUnloggedDays(false)
        repository.setOnboardingDone()

        assertEquals(
            UserSettings(72.5, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), askAboutUnloggedDays = false, onboardingDone = true, bodyWeightAt = FixedNow.now()),
            repository.settings.first(),
        )
    }

    @Test
    fun `an implausible body weight is rejected, null clears it`() = runTest {
        val repository = newRepository()
        repository.setBodyWeightKg(70.0)

        assertFalse(repository.setBodyWeightKg(7.0))
        assertEquals(70.0, repository.settings.first().bodyWeightKg)

        repository.setBodyWeightKg(null)
        assertNull(repository.settings.first().bodyWeightKg)
    }

    @Test
    fun `when the body weight is from is kept with it, also once it's removed or restored`() = runTest {
        val repository = newRepository()
        val measured = Instant.parse("2026-10-01T07:00:00Z")

        repository.setBodyWeightKg(70.0, measured)
        assertEquals(measured, repository.settings.first().bodyWeightAt)
        repository.setBodyWeightKg(7.0) // rejected
        assertEquals(measured, repository.settings.first().bodyWeightAt)
        repository.setBodyWeightKg(null)
        assertEquals(FixedNow.now(), repository.settings.first().bodyWeightAt)

        repository.restore(UserSettings(name = "No weight"))
        assertNull(repository.settings.first().bodyWeightAt)
        repository.restore(UserSettings(bodyWeightKg = 71.0))
        assertEquals(FixedNow.now(), repository.settings.first().bodyWeightAt)
    }

    @Test
    fun `the profile is saved, with implausible values rejected`() = runTest {
        val repository = newRepository()
        val today = LocalDate.of(2026, 10, 5)

        repository.setName("  Sam  ")
        assertTrue(repository.setAge(34, today))
        assertFalse(repository.setAge(7, today))
        repository.setSex(Sex.Female)
        assertTrue(repository.setHeightCm(172.0))
        assertFalse(repository.setHeightCm(20.0))

        val saved = repository.settings.first()
        assertEquals("Sam", saved.name)
        assertEquals(1992, saved.birthYear)
        assertEquals(Sex.Female, saved.sex)
        assertEquals(172.0, saved.heightCm)

        repository.setName("x".repeat(60))
        assertEquals(40, repository.settings.first().name?.length)

        // Blank or null clears each.
        repository.setName("   ")
        repository.setAge(null, today)
        repository.setSex(null)
        repository.setHeightCm(null)
        val cleared = repository.settings.first()
        assertEquals(listOf(null, null, null, null), listOf(cleared.name, cleared.birthYear, cleared.sex, cleared.heightCm))
    }

    @Test
    fun `rest timer settings default on, and are saved`() = runTest {
        val repository = newRepository()
        val defaults = repository.settings.first()
        assertEquals(listOf(true, true, true), listOf(defaults.restSound, defaults.restVibrate, defaults.workoutNotification))
        assertNull(defaults.restSecOverride)

        repository.setRestSecOverride(90)
        repository.setRestSound(false)
        repository.setRestVibrate(false)
        repository.setWorkoutNotification(false)

        val saved = repository.settings.first()
        assertEquals(90, saved.restSecOverride)
        assertEquals(listOf(false, false, false), listOf(saved.restSound, saved.restVibrate, saved.workoutNotification))

        repository.setRestSecOverride(null)
        assertNull(repository.settings.first().restSecOverride)
    }

    @Test
    fun `check-in and weekly summary days are saved`() = runTest {
        val repository = newRepository()
        val monday = LocalDate.of(2026, 9, 28)

        repository.setCheckInLastAskedOn(monday.plusDays(6))
        repository.setWeeklySummaryDismissed(monday)
        repository.setWeeklyRecap(WeeklyRecap(monday, "3 workouts, 12,400 kg."))

        val saved = repository.settings.first()
        assertEquals(monday.plusDays(6), saved.checkInLastAskedOn)
        assertEquals(monday, saved.weeklySummaryDismissedWeek)
        assertEquals(WeeklyRecap(monday, "3 workouts, 12,400 kg."), saved.weeklyRecap)

        repository.setWeeklySummaryDismissed(null)
        assertNull(repository.settings.first().weeklySummaryDismissedWeek)
    }

    @Test
    fun `stored names this build doesn't know are ignored`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(produceFile = { File(folder.root, "raw.preferences_pb") })
        dataStore.edit {
            it[stringSetPreferencesKey("training_days")] = setOf("MONDAY", "FUNDAY")
            it[stringPreferencesKey("sex")] = "Unknown"
        }

        val saved = DataStoreUserSettingsRepository(dataStore, FixedNow).settings.first()
        assertEquals(setOf(DayOfWeek.MONDAY), saved.trainingDays)
        assertNull(saved.sex)
    }

    private object FixedNow : DateProvider {
        override val zone: ZoneId = ZoneId.of("UTC")
        override fun now(): Instant = Instant.parse("2026-10-05T18:00:00Z")
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(2026, 10, 5))
    }
}
