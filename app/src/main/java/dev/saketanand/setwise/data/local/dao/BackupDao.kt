package dev.saketanand.setwise.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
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

/** Whole tables, for a backup. Call inside one transaction: the lists must match each other. */
@Dao
@Suppress("TooManyFunctions") // one per table and direction
interface BackupDao {

    @Query("SELECT * FROM exercises ORDER BY id")
    suspend fun exercises(): List<ExerciseEntity>

    @Query("SELECT * FROM workouts WHERE endedAt IS NOT NULL ORDER BY startedAt, id")
    suspend fun finishedWorkouts(): List<WorkoutEntity>

    @Query("SELECT COUNT(*) FROM workouts WHERE endedAt IS NULL")
    suspend fun countRunningWorkouts(): Int

    @Query("SELECT * FROM workout_exercises ORDER BY workoutId, position, id")
    suspend fun workoutExercises(): List<WorkoutExerciseEntity>

    @Query("SELECT * FROM sets ORDER BY workoutExerciseId, setNumber, id")
    suspend fun sets(): List<SetEntity>

    @Query("SELECT * FROM templates ORDER BY createdAt, id")
    suspend fun templates(): List<TemplateEntity>

    @Query("SELECT * FROM template_exercises ORDER BY templateId, position, id")
    suspend fun templateExercises(): List<TemplateExerciseEntity>

    @Query("SELECT * FROM day_marks ORDER BY epochDay")
    suspend fun dayMarks(): List<DayMarkEntity>

    @Transaction
    @Query("SELECT * FROM body_measurements ORDER BY measuredOn, id")
    suspend fun bodyMeasurements(): List<BodyMeasurementWithSegments>

    /** Their exercises and sets go with them (foreign keys). */
    @Query("DELETE FROM workouts")
    suspend fun deleteWorkouts()

    @Query("DELETE FROM templates")
    suspend fun deleteTemplates()

    /** After the workouts and templates that use them. The built-in library stays. */
    @Query("DELETE FROM exercises WHERE isCustom = 1")
    suspend fun deleteCustomExercises()

    @Query("DELETE FROM day_marks")
    suspend fun deleteDayMarks()

    @Query("DELETE FROM body_measurements")
    suspend fun deleteBodyMeasurements()

    @Insert
    suspend fun insertWorkouts(workouts: List<WorkoutEntity>)

    @Insert
    suspend fun insertWorkoutExercises(items: List<WorkoutExerciseEntity>): List<Long>

    @Insert
    suspend fun insertSets(sets: List<SetEntity>)

    @Insert
    suspend fun insertTemplates(templates: List<TemplateEntity>)

    @Insert
    suspend fun insertTemplateExercises(items: List<TemplateExerciseEntity>)

    @Insert
    suspend fun insertDayMarks(marks: List<DayMarkEntity>)

    @Insert
    suspend fun insertBodyMeasurements(measurements: List<BodyMeasurementEntity>)

    @Insert
    suspend fun insertBodySegments(segments: List<BodySegmentEntity>)
}
