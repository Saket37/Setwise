package dev.saketanand.setwise.data.health

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.domain.health.HealthSettings
import dev.saketanand.setwise.domain.health.SavedWorkout
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Runs against a real DataStore file in a temp folder. */
class DataStoreHealthPreferencesTest {

    @get:Rule val folder = TemporaryFolder()
    private val dataStore by lazy { PreferenceDataStoreFactory.create(produceFile = { File(folder.root, "health.preferences_pb") }) }
    private val preferences by lazy { DataStoreHealthPreferences(dataStore) }

    @Test
    fun `everything is off at first`() = runTest {
        assertEquals(HealthSettings(), preferences.settings.first())
        assertEquals(emptyMap<Long, SavedWorkout>(), preferences.savedWorkouts())
    }

    @Test
    fun `switches and times are kept, each on its own`() = runTest {
        preferences.setOn(HealthFeature.SaveWorkouts, true)
        preferences.setOn(HealthFeature.BodyWeight, true)
        preferences.setOn(HealthFeature.SaveWorkouts, false)
        preferences.setSavingSince(Instant.ofEpochMilli(5))
        preferences.setLastBodyWeightAt(Instant.ofEpochMilli(7))

        assertEquals(HealthSettings(setOf(HealthFeature.BodyWeight), Instant.ofEpochMilli(5), Instant.ofEpochMilli(7)), preferences.settings.first())
    }

    @Test
    fun `saved workouts are kept, replaced and forgotten`() = runTest {
        preferences.remember(1, SavedWorkout("workout-1-5", version = 10, content = -3))
        preferences.remember(2, SavedWorkout("with|a|bar", version = 1, content = 4))
        preferences.remember(1, SavedWorkout("workout-1-5", version = 11, content = 8))
        assertEquals(mapOf(1L to SavedWorkout("workout-1-5", 11, 8), 2L to SavedWorkout("with|a|bar", 1, 4)), preferences.savedWorkouts())

        preferences.forget(1)
        assertEquals(setOf(2L), preferences.savedWorkouts().keys)
    }

    @Test
    fun `what a newer version wrote is skipped`() = runTest {
        dataStore.edit {
            it[stringSetPreferencesKey("on")] = setOf("HeartRate", "Sleep")
            it[stringPreferencesKey("workout_1")] = "something else"
            it[stringPreferencesKey("workout_x")] = "1|2|id"
        }
        assertEquals(setOf(HealthFeature.HeartRate), preferences.settings.first().on)
        assertEquals(emptyMap<Long, SavedWorkout>(), preferences.savedWorkouts())
    }
}
