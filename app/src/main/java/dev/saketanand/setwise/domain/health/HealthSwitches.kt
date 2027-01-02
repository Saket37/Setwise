package dev.saketanand.setwise.domain.health

import android.util.Log
import dev.saketanand.setwise.util.DateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/** Health Connect in Settings: what's available and on, and turning each feature on and off. */
class HealthSwitches(
    private val store: HealthStore,
    private val preferences: HealthPreferences,
    private val sync: HealthSync,
    private val dateProvider: DateProvider,
) {
    /** What Health Connect said last ([check]). Null until asked. */
    private val access = MutableStateFlow<Access?>(null)

    /** Null until [check]ed. */
    val state: Flow<HealthState?> = combine(access, preferences.settings) { access, settings ->
        access?.let { HealthState(it.availability, active = settings.on intersect it.allowed, blocked = settings.on - it.allowed) }
    }

    /** Asks Health Connect again: permissions can be changed there at any time. */
    suspend fun check() {
        val availability = store.availability()
        access.value = Access(availability, if (availability == HealthAvailability.Available) allowed() else emptySet())
    }

    fun permissionsFor(feature: HealthFeature): Set<String> = store.permissionsFor(feature)

    /** False when it isn't allowed: ask for [permissionsFor] it, then try again. */
    suspend fun turnOn(feature: HealthFeature): Boolean {
        check()
        if (feature !in access.value?.allowed.orEmpty()) return false
        // From today on: another app (Strong) may have saved the older ones already. Not when it was
        // only blocked: those logged meanwhile are still to be saved. Before the switch, which starts it.
        if (feature == HealthFeature.SaveWorkouts && feature !in preferences.settings.first().on) {
            val zone = dateProvider.zone
            preferences.setSavingSince(dateProvider.now().atZone(zone).toLocalDate().atStartOfDay(zone).toInstant())
        }
        preferences.setOn(feature, true)
        sync.refresh()
        return true
    }

    suspend fun turnOff(feature: HealthFeature) = preferences.setOn(feature, false)

    /** See [HealthSync.whileHistoryIsReplaced]. */
    suspend fun whileHistoryIsReplaced(replace: suspend () -> Unit) = sync.whileHistoryIsReplaced(replace)

    // Health Connect doesn't narrow what it throws (it can be updating).
    @Suppress("TooGenericExceptionCaught")
    private suspend fun allowed(): Set<HealthFeature> = try {
        store.allowed()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read Health Connect's permissions", e)
        emptySet()
    }

    private data class Access(val availability: HealthAvailability, val allowed: Set<HealthFeature>)

    private companion object {
        const val TAG = "HealthSwitches"
    }
}

data class HealthState(
    val availability: HealthAvailability,
    /** Turned on, and allowed. */
    val active: Set<HealthFeature>,
    /** Turned on, but its permission was taken away since. */
    val blocked: Set<HealthFeature>,
)
