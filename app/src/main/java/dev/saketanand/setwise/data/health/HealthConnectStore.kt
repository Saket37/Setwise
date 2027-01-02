package dev.saketanand.setwise.data.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import dev.saketanand.setwise.domain.health.HealthAvailability
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.domain.health.HealthStore
import dev.saketanand.setwise.domain.health.WorkoutToSave
import dev.saketanand.setwise.util.DateProvider

/** [HealthStore] on Android's Health Connect. */
class HealthConnectStore(
    private val context: Context,
    private val dateProvider: DateProvider,
    /** Asked each time: on Android 9–13 Health Connect is an app, which can be installed or updated meanwhile. */
    private val connect: () -> HealthConnectClient = { HealthConnectClient.getOrCreate(context) },
) : HealthStore {

    override fun availability(): HealthAvailability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthAvailability.Available
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthAvailability.NeedsInstall
        else -> HealthAvailability.NotSupported
    }

    override fun permissionsFor(feature: HealthFeature): Set<String> = when (feature) {
        HealthFeature.SaveWorkouts -> setOf(
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        )
    }

    override suspend fun allowed(): Set<HealthFeature> {
        val granted = connect().permissionController.getGrantedPermissions()
        return HealthFeature.entries.filterTo(mutableSetOf()) { granted.containsAll(permissionsFor(it)) }
    }

    override suspend fun save(workout: WorkoutToSave) {
        val client = connect()
        val calories = workout.toCaloriesRecord(dateProvider.zone)
        client.insertRecords(listOfNotNull<Record>(workout.toSessionRecord(dateProvider.zone), calories))
        // Saved with some before, which no longer hold.
        if (calories == null) client.deleteRecords(TotalCaloriesBurnedRecord::class, emptyList(), listOf(caloriesId(workout.recordId)))
    }

    override suspend fun delete(recordId: String) {
        val client = connect()
        client.deleteRecords(ExerciseSessionRecord::class, emptyList(), listOf(recordId))
        client.deleteRecords(TotalCaloriesBurnedRecord::class, emptyList(), listOf(caloriesId(recordId)))
    }
}
