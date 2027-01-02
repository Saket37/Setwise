package dev.saketanand.setwise.data.health

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.domain.health.HealthPreferences
import dev.saketanand.setwise.domain.health.HealthSettings
import dev.saketanand.setwise.domain.health.SavedWorkout
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** [HealthPreferences] in a DataStore file of its own, one key per saved workout. */
class DataStoreHealthPreferences(private val dataStore: DataStore<Preferences>) : HealthPreferences {

    override val settings: Flow<HealthSettings> = dataStore.data.map { prefs ->
        HealthSettings(
            on = prefs[ON].orEmpty().mapNotNull { name -> HealthFeature.entries.firstOrNull { it.name == name } }.toSet(),
            savingSince = prefs[SAVING_SINCE]?.let(Instant::ofEpochMilli),
            lastBodyWeightAt = prefs[LAST_BODY_WEIGHT_AT]?.let(Instant::ofEpochMilli),
        )
    }

    override suspend fun setOn(feature: HealthFeature, on: Boolean) {
        dataStore.edit { it[ON] = if (on) it[ON].orEmpty() + feature.name else it[ON].orEmpty() - feature.name }
    }

    override suspend fun setSavingSince(since: Instant) {
        dataStore.edit { it[SAVING_SINCE] = since.toEpochMilli() }
    }

    override suspend fun setLastBodyWeightAt(at: Instant) {
        dataStore.edit { it[LAST_BODY_WEIGHT_AT] = at.toEpochMilli() }
    }

    override suspend fun savedWorkouts(): Map<Long, SavedWorkout> = dataStore.data.first().asMap().mapNotNull { (key, value) ->
        val id = key.name.takeIf { it.startsWith(WORKOUT) }?.removePrefix(WORKOUT)?.toLongOrNull() ?: return@mapNotNull null
        // "version|content|record id"
        val parts = (value as? String)?.split('|', limit = 3).orEmpty()
        val version = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val content = parts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        id to SavedWorkout(recordId = parts.getOrNull(2) ?: return@mapNotNull null, version = version, content = content)
    }.toMap()

    override suspend fun remember(workoutId: Long, saved: SavedWorkout) {
        dataStore.edit { it[workoutKey(workoutId)] = "${saved.version}|${saved.content}|${saved.recordId}" }
    }

    override suspend fun forget(workoutId: Long) {
        dataStore.edit { it.remove(workoutKey(workoutId)) }
    }

    private companion object {
        const val WORKOUT = "workout_"
        val ON = stringSetPreferencesKey("on")
        val SAVING_SINCE = longPreferencesKey("saving_since")
        val LAST_BODY_WEIGHT_AT = longPreferencesKey("last_body_weight_at")
        fun workoutKey(id: Long) = stringPreferencesKey("$WORKOUT$id")
    }
}
