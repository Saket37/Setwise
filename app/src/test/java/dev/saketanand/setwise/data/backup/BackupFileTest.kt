package dev.saketanand.setwise.data.backup

import dev.saketanand.setwise.data.local.entity.BodyMeasurementEntity
import dev.saketanand.setwise.data.local.entity.BodySegmentEntity
import dev.saketanand.setwise.data.local.entity.DayMarkEntity
import dev.saketanand.setwise.data.local.entity.ExerciseEntity
import dev.saketanand.setwise.data.local.entity.SetEntity
import dev.saketanand.setwise.data.local.entity.TemplateEntity
import dev.saketanand.setwise.data.local.entity.TemplateExerciseEntity
import dev.saketanand.setwise.data.local.entity.WorkoutEntity
import dev.saketanand.setwise.data.local.entity.WorkoutExerciseEntity
import dev.saketanand.setwise.domain.model.UserSettings
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.elementNames
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A column added to a table, or a new setting, must be in the backup too: it would be lost on
 * restore without anyone noticing. Add it to BackupFile (with a default), or list it here with why not.
 */
class BackupFileTest {

    @Test
    fun `every column is in the backup`() {
        check<ExerciseEntity>(ExerciseBackup.serializer())
        check<WorkoutEntity>(WorkoutBackup.serializer())
        // Their place in the file says whose they are, and their own ids aren't used anywhere.
        check<WorkoutExerciseEntity>(WorkoutExerciseBackup.serializer(), leftOut = setOf("id", "workoutId"))
        check<SetEntity>(SetBackup.serializer(), leftOut = setOf("id", "workoutExerciseId"))
        check<TemplateEntity>(TemplateBackup.serializer())
        check<TemplateExerciseEntity>(TemplateExerciseBackup.serializer(), leftOut = setOf("id", "templateId"))
        check<DayMarkEntity>(DayMarkBackup.serializer())
        check<BodyMeasurementEntity>(BodyMeasurementBackup.serializer())
        check<BodySegmentEntity>(BodySegmentBackup.serializer(), leftOut = setOf("measurementId"))
    }

    @Test
    fun `every setting is in the backup`() = check<UserSettings>(
        SettingsBackup.serializer(),
        // The app's own notes: done after a restore, or about this phone's workouts. A restored
        // weight counts from when it's restored.
        leftOut = setOf("onboardingDone", "checkInLastAskedOn", "weeklySummaryDismissedWeek", "weeklyRecap", "bodyWeightAt"),
    )

    private inline fun <reified T> check(backup: KSerializer<*>, leftOut: Set<String> = emptySet()) {
        val stored = T::class.java.declaredFields.map { it.name }.filterNot { it.startsWith("$") || it == "Companion" || it == "BODY_WEIGHT_RANGE_KG" || it == "REST_CHOICES" }
        assertEquals(T::class.simpleName, emptySet<String>(), stored.toSet() - backup.descriptor.elementNames.toSet() - leftOut)
    }
}
