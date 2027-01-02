package dev.saketanand.setwise.data.repository

import dev.saketanand.setwise.data.local.dao.BodyMeasurementDao
import dev.saketanand.setwise.data.mapper.segmentEntities
import dev.saketanand.setwise.data.mapper.toDomain
import dev.saketanand.setwise.data.mapper.toEntity
import dev.saketanand.setwise.domain.model.BodyMeasurement
import dev.saketanand.setwise.domain.repository.BodyRepository
import dev.saketanand.setwise.domain.repository.UserSettingsRepository
import dev.saketanand.setwise.util.DateProvider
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
        // one typed in Settings or from a scale, after the day of the newest check.
        val newest = observeMeasurements().first().firstOrNull { it.weightKg != null } ?: return
        val profile = userSettings.settings.first()
        if (newest.id != measurement.id && profile.bodyWeightKg != null) return // only an old one was added
        val dayAfter = newest.measuredOn.plusDays(1).atStartOfDay(dateProvider.zone).toInstant()
        val measuredAt = minOf(dateProvider.now(), dayAfter)
        if (profile.bodyWeightKg == null || profile.bodyWeightAt?.isAfter(measuredAt) != true) userSettings.setBodyWeightKg(newest.weightKg, measuredAt)
    }

    override suspend fun delete(id: Long) = bodyMeasurementDao.delete(id)
}
