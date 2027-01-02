@file:Suppress("TooManyFunctions") // to and from, for each table

package dev.saketanand.setwise.data.backup

import dev.saketanand.setwise.data.local.entity.BodyMeasurementEntity
import dev.saketanand.setwise.data.local.entity.BodyMeasurementWithSegments
import dev.saketanand.setwise.data.local.entity.BodySegmentEntity
import dev.saketanand.setwise.data.local.entity.DayMarkEntity
import dev.saketanand.setwise.data.local.entity.ExerciseEntity
import dev.saketanand.setwise.data.local.entity.SetEntity
import dev.saketanand.setwise.data.local.entity.TemplateEntity
import dev.saketanand.setwise.data.local.entity.TemplateExerciseEntity
import dev.saketanand.setwise.data.local.entity.WorkoutEntity
import dev.saketanand.setwise.data.local.entity.WorkoutExerciseEntity
import dev.saketanand.setwise.domain.model.UserSettings

internal fun ExerciseEntity.toBackup() = ExerciseBackup(
    id, name, type, muscleGroup, equipment, defaultRestSec, isTimed, isCustom, metrics, calorieMethod, met,
)

/** A new exercise: its id here is the database's to choose. */
internal fun ExerciseBackup.toEntity() = ExerciseEntity(
    name = name,
    type = type,
    muscleGroup = muscleGroup,
    equipment = equipment,
    defaultRestSec = defaultRestSec,
    isTimed = isTimed,
    isCustom = isCustom,
    metrics = metrics,
    calorieMethod = calorieMethod,
    met = met,
)

internal fun WorkoutEntity.toBackup(endedAt: Long, exercises: List<WorkoutExerciseBackup>) = WorkoutBackup(
    id, name, templateId, startedAt, endedAt, calories, caloriesSource, intensity, summary, exercises,
)

internal fun WorkoutBackup.toEntity() = WorkoutEntity(
    id, name, templateId, startedAt, endedAt, calories, caloriesSource, intensity, summary,
)

internal fun WorkoutExerciseEntity.toBackup(sets: List<SetBackup>) = WorkoutExerciseBackup(exerciseId, position, targetReps, sets)

internal fun WorkoutExerciseBackup.toEntity(workoutId: Long, exerciseId: Long) =
    WorkoutExerciseEntity(workoutId = workoutId, exerciseId = exerciseId, position = position, targetReps = targetReps)

internal fun SetEntity.toBackup() = SetBackup(
    setNumber, weightKg, reps, durationSec, inclinePct, speedMinKmh, speedMaxKmh, distanceKm, level, isCompleted, completedAt, isPr,
)

internal fun SetBackup.toEntity(workoutExerciseId: Long) = SetEntity(
    workoutExerciseId = workoutExerciseId,
    setNumber = setNumber,
    weightKg = weightKg,
    reps = reps,
    durationSec = durationSec,
    inclinePct = inclinePct,
    speedMinKmh = speedMinKmh,
    speedMaxKmh = speedMaxKmh,
    distanceKm = distanceKm,
    level = level,
    isCompleted = isCompleted,
    completedAt = completedAt,
    isPr = isPr,
)

internal fun TemplateEntity.toBackup(exercises: List<TemplateExerciseBackup>) = TemplateBackup(id, name, category, createdAt, exercises)

internal fun TemplateBackup.toEntity() = TemplateEntity(id, name, category, createdAt)

internal fun TemplateExerciseEntity.toBackup() = TemplateExerciseBackup(exerciseId, position, targetSets, targetReps)

internal fun TemplateExerciseBackup.toEntity(templateId: Long, exerciseId: Long) = TemplateExerciseEntity(
    templateId = templateId, exerciseId = exerciseId, position = position, targetSets = targetSets, targetReps = targetReps,
)

internal fun DayMarkEntity.toBackup() = DayMarkBackup(epochDay, status, markedAt)

internal fun DayMarkBackup.toEntity() = DayMarkEntity(epochDay, status, markedAt)

internal fun BodyMeasurementWithSegments.toBackup() = with(measurement) {
    BodyMeasurementBackup(
        id, measuredOn, weightKg, bodyFatPercent, muscleMassKg, bmrKcal, visceralFat, source, fatMassKg, fatFreeMassKg, bodyWaterL,
        bmi, waistHipRatio, fitnessScore, muscleControlKg, fatControlKg, ranges,
        segments = segments.map { BodySegmentBackup(it.segment, it.leanKg, it.leanRating, it.fatPercent, it.fatKg, it.fatRating) },
    )
}

internal fun BodyMeasurementBackup.toEntity() = BodyMeasurementEntity(
    id, measuredOn, weightKg, bodyFatPercent, muscleMassKg, bmrKcal, visceralFat, source, fatMassKg, fatFreeMassKg, bodyWaterL,
    bmi, waistHipRatio, fitnessScore, muscleControlKg, fatControlKg, ranges,
)

internal fun BodyMeasurementBackup.segmentEntities() = segments.map {
    BodySegmentEntity(id, it.segment, it.leanKg, it.leanRating, it.fatPercent, it.fatKg, it.fatRating)
}

internal fun UserSettings.toBackup() = SettingsBackup(
    name, birthYear, sex, heightCm, bodyWeightKg, trainingDays, noFixedTrainingDays, askAboutUnloggedDays, restSecOverride, restSound,
    restVibrate, workoutNotification,
)

internal fun SettingsBackup.toSettings() = UserSettings(
    name = name,
    birthYear = birthYear,
    sex = sex,
    heightCm = heightCm,
    bodyWeightKg = bodyWeightKg,
    trainingDays = trainingDays,
    noFixedTrainingDays = noFixedTrainingDays,
    askAboutUnloggedDays = askAboutUnloggedDays,
    restSecOverride = restSecOverride,
    restSound = restSound,
    restVibrate = restVibrate,
    workoutNotification = workoutNotification,
)
