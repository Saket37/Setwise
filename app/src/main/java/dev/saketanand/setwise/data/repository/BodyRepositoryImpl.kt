package dev.saketanand.setwise.data.repository

import dev.saketanand.setwise.data.local.dao.BodyMeasurementDao
import dev.saketanand.setwise.data.mapper.segmentEntities
import dev.saketanand.setwise.data.mapper.toDomain
import dev.saketanand.setwise.data.mapper.toEntity
import dev.saketanand.setwise.domain.model.BodyMeasurement
import dev.saketanand.setwise.domain.repository.BodyRepository
import dev.saketanand.setwise.domain.repository.UserSettingsRepository
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** [BodyRepository] in the body_measurements table. */
class BodyRepositoryImpl(
    private val bodyMeasurementDao: BodyMeasurementDao,
    private val userSettings: UserSettingsRepository,
    private val dateProvider: DateProvider,
) : BodyRepository {

    override fun observeMeasurements(): Flow<List<BodyMeasurement>> =
        bodyMeasurementDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override suspend fun add(measurement: BodyMeasurement) {
        bodyMeasurementDao.save(measurement.toEntity(), measurement.segmentEntities())
        // The newest weight is the profile's (calorie estimates use it), also if that isn't a check's:
        // one typed in Settings or from a scale, after the newest check. On the day of a check that's
        // added or edited now, the check counts.
        val newest = newestWithWeight() ?: return
        val measuredAt = if (newest.id == measurement.id) minOf(dateProvider.now(), newest.endOfDay()) else newest.startOfDay()
        val profile = userSettings.settings.first()
        if (profile.bodyWeightKg == null || profile.bodyWeightAt?.isAfter(measuredAt) != true) userSettings.setBodyWeightKg(newest.weightKg, measuredAt)
    }

    override suspend fun delete(id: Long) {
        val deleted = observeMeasurements().first().firstOrNull { it.id == id }
        bodyMeasurementDao.delete(id)
        val profile = userSettings.settings.first()
        val isProfiles = deleted?.weightKg != null && deleted.weightKg == profile.bodyWeightKg && profile.bodyWeightAt?.isAfter(deleted.endOfDay()) != true
        if (!isProfiles) return
        // Probably a mistake (a wrong date): the newest check that's left counts. Without one the
        // weight stays, until there's any other.
        val newest = newestWithWeight()
        userSettings.setBodyWeightKg(newest?.weightKg ?: profile.bodyWeightKg, newest?.startOfDay() ?: Instant.EPOCH)
    }

    private suspend fun newestWithWeight(): BodyMeasurement? = observeMeasurements().first().firstOrNull { it.weightKg != null }

    private fun BodyMeasurement.startOfDay(): Instant = measuredOn.atStartOfDay(dateProvider.zone).toInstant()

    private fun BodyMeasurement.endOfDay(): Instant = measuredOn.plusDays(1).atStartOfDay(dateProvider.zone).toInstant()
}
