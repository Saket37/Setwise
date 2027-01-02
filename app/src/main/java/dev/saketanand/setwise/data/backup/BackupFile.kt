package dev.saketanand.setwise.data.backup

import dev.saketanand.setwise.domain.model.CalorieMethod
import dev.saketanand.setwise.domain.model.CardioMetric
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.Sex
import java.time.DayOfWeek
import kotlinx.serialization.Serializable

/**
 * The backup file: a JSON copy of the tables and the settings. Separate from the Room entities, so
 * the database can change without old backups becoming unreadable.
 *
 * Adding a column: add it here too, with a default (older files don't have it); BackupFileTest
 * fails until it's here. Raise [VERSION] only for a change that older apps would misread.
 */
@Serializable
data class BackupFile(
    val app: String,
    /** Of this format, not of the app. */
    val version: Int,
    /** Epoch millis. */
    val exportedAt: Long,
    /** The custom exercises, and the built-in ones used below. */
    val exercises: List<ExerciseBackup>,
    /** Finished workouts. */
    val workouts: List<WorkoutBackup>,
    val templates: List<TemplateBackup>,
    val dayMarks: List<DayMarkBackup>,
    val bodyMeasurements: List<BodyMeasurementBackup>,
    val settings: SettingsBackup,
) {
    companion object {
        const val APP = "setwise"
        const val VERSION = 1
    }
}

/** The start of a backup, read first: is it one, and can this app read it? */
@Serializable
data class BackupHeader(val app: String, val version: Int)

@Serializable
data class ExerciseBackup(
    /** Only links the exercise to its uses in this file; on restore it's found by name. */
    val id: Long,
    val name: String,
    val type: ExerciseType,
    val muscleGroup: String,
    val equipment: String,
    val defaultRestSec: Int,
    val isTimed: Boolean = false,
    val isCustom: Boolean = false,
    val metrics: List<CardioMetric>? = null,
    val calorieMethod: CalorieMethod? = null,
    val met: Double? = null,
)

@Serializable
data class WorkoutBackup(
    val id: Long,
    val name: String,
    val templateId: Long? = null,
    val startedAt: Long,
    val endedAt: Long,
    val calories: Int? = null,
    val caloriesSource: String? = null,
    val intensity: String? = null,
    val summary: String? = null,
    /** In display order. */
    val exercises: List<WorkoutExerciseBackup>,
)

@Serializable
data class WorkoutExerciseBackup(
    val exerciseId: Long,
    val position: Int,
    val targetReps: Int? = null,
    val sets: List<SetBackup>,
)

@Serializable
data class SetBackup(
    val setNumber: Int,
    val weightKg: Double? = null,
    val reps: Int? = null,
    val durationSec: Int? = null,
    val inclinePct: Double? = null,
    val speedMinKmh: Double? = null,
    val speedMaxKmh: Double? = null,
    val distanceKm: Double? = null,
    val level: Int? = null,
    val isCompleted: Boolean = false,
    val completedAt: Long? = null,
    val isPr: Boolean = false,
)

@Serializable
data class TemplateBackup(
    val id: Long,
    val name: String,
    val category: String? = null,
    val createdAt: Long,
    val exercises: List<TemplateExerciseBackup>,
)

@Serializable
data class TemplateExerciseBackup(
    val exerciseId: Long,
    val position: Int,
    val targetSets: Int,
    val targetReps: Int? = null,
)

@Serializable
data class DayMarkBackup(val epochDay: Long, val status: String, val markedAt: Long)

@Serializable
data class BodyMeasurementBackup(
    val id: Long,
    val measuredOn: Long,
    val weightKg: Double? = null,
    val bodyFatPercent: Double? = null,
    val muscleMassKg: Double? = null,
    val bmrKcal: Int? = null,
    val visceralFat: Double? = null,
    val source: String,
    val fatMassKg: Double? = null,
    val fatFreeMassKg: Double? = null,
    val bodyWaterL: Double? = null,
    val bmi: Double? = null,
    val waistHipRatio: Double? = null,
    val fitnessScore: Int? = null,
    val muscleControlKg: Double? = null,
    val fatControlKg: Double? = null,
    val ranges: String? = null,
    val segments: List<BodySegmentBackup> = emptyList(),
)

@Serializable
data class BodySegmentBackup(
    val segment: String,
    val leanKg: Double? = null,
    val leanRating: String? = null,
    val fatPercent: Double? = null,
    val fatKg: Double? = null,
    val fatRating: String? = null,
)

/** What the user set. Not what the app keeps for itself (when it last asked, the week's recap). */
@Serializable
data class SettingsBackup(
    val name: String? = null,
    val birthYear: Int? = null,
    val sex: Sex? = null,
    val heightCm: Double? = null,
    val bodyWeightKg: Double? = null,
    val trainingDays: Set<DayOfWeek> = emptySet(),
    val noFixedTrainingDays: Boolean = false,
    val askAboutUnloggedDays: Boolean = true,
    val restSecOverride: Int? = null,
    val restSound: Boolean = true,
    val restVibrate: Boolean = true,
    val workoutNotification: Boolean = true,
)
