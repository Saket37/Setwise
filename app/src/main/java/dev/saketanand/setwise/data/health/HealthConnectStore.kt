package dev.saketanand.setwise.data.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import dev.saketanand.setwise.domain.health.BodyWeightReading
import dev.saketanand.setwise.domain.health.HealthAvailability
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.domain.health.HealthStore
import dev.saketanand.setwise.domain.health.HeartRateReading
import dev.saketanand.setwise.domain.health.WorkoutToSave
import dev.saketanand.setwise.domain.model.UserSettings
import dev.saketanand.setwise.util.DateProvider
import java.time.Duration
import java.time.Instant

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
        HealthFeature.HeartRate -> setOf(HealthPermission.getReadPermission(HeartRateRecord::class))
        HealthFeature.BodyWeight -> setOf(HealthPermission.getReadPermission(WeightRecord::class))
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

    override suspend fun heartRate(from: Instant, to: Instant): List<List<HeartRateReading>> {
        val client = connect()
        // Health Connect goes by when a record starts, and one can hold a watch's whole session:
        // started before the workout, none of it would be found.
        val range = TimeRangeFilter.between(from - LONGEST_RECORD, to)
        val records = mutableListOf<HeartRateRecord>()
        var page: String? = null
        do {
            val response = client.readRecords(ReadRecordsRequest(HeartRateRecord::class, range, pageToken = page))
            records += response.records
            page = response.pageToken
        } while (!page.isNullOrEmpty())
        // The same heartbeats can be there twice, from a watch and from the app it's paired with.
        return records.groupBy { it.metadata.dataOrigin.packageName to it.metadata.device?.model }.values.map { source ->
            source.flatMap { it.samples }.filter { it.time >= from && it.time < to }.map { HeartRateReading(it.time, it.beatsPerMinute.toInt()) }
        }.filter { it.isNotEmpty() }
    }

    private companion object {
        /** How long before the workout a watch's session may have begun. */
        val LONGEST_RECORD: Duration = Duration.ofHours(6)
    }

    override suspend fun latestBodyWeight(since: Instant): BodyWeightReading? = connect()
        // Newest first, in case there's more than a page.
        .readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.after(since), ascendingOrder = false))
        .records
        // Not a suitcase or a pet: it would hide the user's own weight from before it.
        .filter { it.weight.inKilograms in UserSettings.BODY_WEIGHT_RANGE_KG }
        .maxByOrNull { it.time }
        ?.let { BodyWeightReading(it.time, it.weight.inKilograms) }
}
