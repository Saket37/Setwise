package dev.saketanand.setwise.data.health

import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import dev.saketanand.setwise.domain.health.WorkoutToSave
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.WorkoutSet
import java.text.NumberFormat
import java.time.ZoneId

/** The calories are a record of their own, next to the workout's. */
internal fun caloriesId(recordId: String) = "$recordId-calories"

/** @receiver a finished workout that ends after it starts. */
internal fun WorkoutToSave.toSessionRecord(zone: ZoneId): ExerciseSessionRecord {
    val end = checkNotNull(session.endedAt) { "Still running" }
    val type = session.sessionType()
    return ExerciseSessionRecord(
        startTime = session.startedAt,
        startZoneOffset = zone.rules.getOffset(session.startedAt),
        endTime = end,
        endZoneOffset = zone.rules.getOffset(end),
        metadata = metadata(recordId),
        exerciseType = type,
        title = session.name.ifBlank { null },
        notes = session.notes().ifBlank { null },
        segments = session.segments(type, end),
    )
}

/** Null while the workout has no calories. */
internal fun WorkoutToSave.toCaloriesRecord(zone: ZoneId): TotalCaloriesBurnedRecord? {
    val end = checkNotNull(session.endedAt) { "Still running" }
    return TotalCaloriesBurnedRecord(
        startTime = session.startedAt,
        startZoneOffset = zone.rules.getOffset(session.startedAt),
        endTime = end,
        endZoneOffset = zone.rules.getOffset(end),
        energy = Energy.kilocalories(session.calories?.toDouble() ?: return null),
        metadata = metadata(caloriesId(recordId)),
    )
}

private fun WorkoutToSave.metadata(id: String) =
    Metadata.activelyRecorded(device = Device(type = Device.TYPE_PHONE), clientRecordId = id, clientRecordVersion = version)

/** Each exercise's sets, a line each: "Bench Press (Barbell): 60 kg × 8, 62.5 kg × 6". */
private fun WorkoutSession.notes(): String = exercises.mapNotNull { exercise ->
    val sets = exercise.sets.filter { it.isCompleted }.map { it.describe(exercise.exercise.type) }.filter { it.isNotEmpty() }
    if (sets.isEmpty()) null else "${exercise.exercise.name}: ${sets.joinToString()}"
}.joinToString("\n").take(MAX_NOTES)

private fun WorkoutSet.describe(type: ExerciseType): String {
    if (type == ExerciseType.CARDIO) {
        return listOfNotNull(cardio?.durationSec?.toClock(), cardio?.distanceKm?.let { "${it.toText()} km" }).joinToString(" · ")
    }
    val weight = weightKg?.takeIf { it > 0 }?.let { (if (type == ExerciseType.BODYWEIGHT) "+" else "") + "${it.toText()} kg" }
    val amount = durationSec?.toClock() ?: reps?.let { if (weight == null) "$it reps" else "$it" }
    return listOfNotNull(weight, amount).joinToString(" × ")
}

private fun Int.toClock(): String = "${this / SECONDS_PER_MINUTE}:${(this % SECONDS_PER_MINUTE).toString().padStart(2, '0')}"

private fun Double.toText(): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(this)

/** A very long workout's notes stay well under what one call to Health Connect can carry. */
private const val MAX_NOTES = 10_000
private const val SECONDS_PER_MINUTE = 60
