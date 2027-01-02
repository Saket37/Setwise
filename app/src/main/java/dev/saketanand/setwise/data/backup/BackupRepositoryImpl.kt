package dev.saketanand.setwise.data.backup

import androidx.room.withTransaction
import dev.saketanand.setwise.data.files.FileTooLargeException
import dev.saketanand.setwise.data.files.UserFiles
import dev.saketanand.setwise.data.local.SetwiseDatabase
import dev.saketanand.setwise.data.seed.ExerciseSeeder
import dev.saketanand.setwise.domain.model.Backup
import dev.saketanand.setwise.domain.model.BackupException
import dev.saketanand.setwise.domain.model.BackupProblem
import dev.saketanand.setwise.domain.model.BackupSummary
import dev.saketanand.setwise.domain.repository.BackupRepository
import dev.saketanand.setwise.domain.repository.UserSettingsRepository
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** [BackupRepository] as one JSON file ([BackupFile]). */
class BackupRepositoryImpl(
    private val database: SetwiseDatabase,
    private val userSettings: UserSettingsRepository,
    private val seeder: ExerciseSeeder,
    private val files: UserFiles,
    private val dateProvider: DateProvider,
    private val defaultDispatcher: CoroutineDispatcher,
) : BackupRepository {

    private val dao = database.backupDao()

    private class CheckedBackup(val file: BackupFile) : Backup {
        override val summary get() = file.summary()
    }

    override suspend fun export(uri: String): BackupSummary = failingAs(BackupProblem.CantWrite) {
        val settings = userSettings.settings.first().toBackup()
        val (file, isRunning) = database.withTransaction { collect(settings) to (dao.countRunningWorkouts() > 0) }
        // All of it in memory before the chosen file is opened: nothing is half-written because of us.
        val text = withContext(defaultDispatcher) { JSON.encodeToString(BackupFile.serializer(), file) }
        files.write(uri, text)
        file.summary().copy(leftOutRunningWorkout = isRunning)
    }

    override suspend fun read(uri: String): Backup = failingAs(BackupProblem.CantRead) {
        refuseWhileRunning()
        val text = try {
            files.read(uri, MAX_BYTES)
        } catch (e: FileTooLargeException) {
            throw BackupException(BackupProblem.NotABackup, e)
        }
        withContext(defaultDispatcher) { CheckedBackup(parse(text)) }
    }

    override suspend fun restore(backup: Backup) = failingAs(BackupProblem.RestoreFailed) {
        val file = (backup as CheckedBackup).file
        val renames = seeder.renames()
        database.withTransaction {
            refuseWhileRunning()
            replaceTables(file, renames)
            // Last, and inside: if the settings can't be saved, the tables are put back.
            userSettings.restore(file.settings.toSettings())
        }
    }

    /** Workouts being logged would be deleted under the user's hands. */
    private suspend fun refuseWhileRunning() {
        if (dao.countRunningWorkouts() > 0) throw BackupException(BackupProblem.WorkoutRunning)
    }

    private suspend fun collect(settings: SettingsBackup): BackupFile {
        val sets = dao.sets().groupBy { it.workoutExerciseId }
        val workoutExercises = dao.workoutExercises().groupBy { it.workoutId }
        val workouts = dao.finishedWorkouts().mapNotNull { workout ->
            workout.toBackup(
                endedAt = workout.endedAt ?: return@mapNotNull null,
                exercises = workoutExercises[workout.id].orEmpty().map { item -> item.toBackup(sets[item.id].orEmpty().map { it.toBackup() }) },
            )
        }
        val templateExercises = dao.templateExercises().groupBy { it.templateId }
        val templates = dao.templates().map { template -> template.toBackup(templateExercises[template.id].orEmpty().map { it.toBackup() }) }
        val used = exerciseIdsIn(workouts, templates)
        return BackupFile(
            app = BackupFile.APP,
            version = BackupFile.VERSION,
            exportedAt = dateProvider.now().toEpochMilli(),
            exercises = dao.exercises().filter { it.isCustom || it.id in used }.map { it.toBackup() },
            workouts = workouts,
            templates = templates,
            dayMarks = dao.dayMarks().map { it.toBackup() },
            bodyMeasurements = dao.bodyMeasurements().map { it.toBackup() },
            settings = settings,
        )
    }

    private suspend fun replaceTables(file: BackupFile, renames: Map<String, String>) {
        dao.deleteWorkouts()
        dao.deleteTemplates()
        dao.deleteCustomExercises()
        dao.deleteDayMarks()
        dao.deleteBodyMeasurements()

        val exerciseIds = file.exercises.associate { it.id to idHere(it, renames) }

        dao.insertTemplates(file.templates.map { it.toEntity() })
        dao.insertTemplateExercises(
            file.templates.flatMap { template -> template.exercises.map { it.toEntity(template.id, exerciseIds.getValue(it.exerciseId)) } },
        )

        dao.insertWorkouts(file.workouts.map { it.toEntity() })
        val items = file.workouts.flatMap { workout -> workout.exercises.map { workout.id to it } }
        val itemIds = dao.insertWorkoutExercises(items.map { (workoutId, item) -> item.toEntity(workoutId, exerciseIds.getValue(item.exerciseId)) })
        dao.insertSets(items.zip(itemIds).flatMap { (item, itemId) -> item.second.sets.map { it.toEntity(itemId) } })

        dao.insertDayMarks(file.dayMarks.map { it.toEntity() })
        dao.insertBodyMeasurements(file.bodyMeasurements.map { it.toEntity() })
        dao.insertBodySegments(file.bodyMeasurements.flatMap { it.segmentEntities() })
    }

    /**
     * The exercise's id in this library: found by its name (also one a newer library gave it), or
     * added. Ids differ between installs, so the file's is never used.
     */
    private suspend fun idHere(exercise: ExerciseBackup, renames: Map<String, String>): Long {
        val exercises = database.exerciseDao()
        val names = listOfNotNull(exercise.name, renames[exercise.name].takeUnless { exercise.isCustom })
        val match = names.firstNotNullOfOrNull { exercises.findByNameIgnoringCase(it) }
        if (match == null) return exercises.insert(exercise.toEntity())
        if (match.type == exercise.type && match.isTimed == exercise.isTimed) return match.id
        // Same name, logged differently (cardio against sets): kept apart, or its sets would be unreadable.
        var number = 2
        while (exercises.findByNameIgnoringCase("${exercise.name} ($number)") != null) number++
        return exercises.insert(exercise.toEntity().copy(name = "${exercise.name} ($number)", isCustom = true))
    }

    private fun parse(text: String): BackupFile {
        // A backup that was cut short can't be read at all, but its first words say what it was.
        val unreadable = if (text.startsWith(FIRST_WORDS)) BackupProblem.Damaged else BackupProblem.NotABackup
        val header = decode(unreadable) { JSON.decodeFromString(BackupHeader.serializer(), text) }
        requireBackup(header.app == BackupFile.APP, BackupProblem.NotABackup)
        requireBackup(header.version <= BackupFile.VERSION, BackupProblem.NewerApp)
        val file = decode(BackupProblem.Damaged) { JSON.decodeFromString(BackupFile.serializer(), text) }
        requireBackup(file.isConsistent(), BackupProblem.Damaged)
        return file
    }

    private fun requireBackup(holds: Boolean, otherwise: BackupProblem) {
        if (!holds) throw BackupException(otherwise)
    }

    private inline fun <T> decode(problem: BackupProblem, block: () -> T): T = try {
        block()
    } catch (e: SerializationException) {
        throw BackupException(problem, e)
    }

    /** Runs [block]; anything that goes wrong in it is a [BackupException] with [problem], unless it's one already. */
    private inline fun <T> failingAs(problem: BackupProblem, block: () -> T): T =
        // Room, DataStore and file providers don't narrow what they throw.
        @Suppress("TooGenericExceptionCaught")
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException(problem, e)
        }

    private companion object {
        /** Ten years' daily training is about 6 MB; anything over this isn't a backup. Small enough for any phone's memory. */
        const val MAX_BYTES = 24 * 1024 * 1024

        /** How every exported file starts: [BackupFile.app] is its first field. */
        const val FIRST_WORDS = "{\"app\":\"${BackupFile.APP}\""

        @OptIn(ExperimentalSerializationApi::class)
        val JSON = Json {
            ignoreUnknownKeys = true // fields added by a newer app, in the same format
            encodeDefaults = true // a default may change later; the file says what it was
            explicitNulls = false
        }
    }
}

private fun exerciseIdsIn(workouts: List<WorkoutBackup>, templates: List<TemplateBackup>): Set<Long> =
    workouts.flatMapTo(HashSet()) { workout -> workout.exercises.map { it.exerciseId } } +
        templates.flatMap { template -> template.exercises.map { it.exerciseId } }

/**
 * Every link in the file leads somewhere, and ids aren't repeated: checked before anything is deleted.
 * Only what couldn't be restored: whatever odd data the app holds (a workout that "ends" before it
 * starts, as the phone's clock was changed), a backup of it must restore.
 */
private fun BackupFile.isConsistent(): Boolean {
    fun List<Long>.areIds() = all { it > 0 } && size == toSet().size
    val exerciseIds = exercises.map { it.id }
    return exerciseIds.areIds() && workouts.map { it.id }.areIds() && templates.map { it.id }.areIds() &&
        exerciseIds.containsAll(exerciseIdsIn(workouts, templates))
}

private fun BackupFile.summary() = BackupSummary(
    exportedAt = Instant.ofEpochMilli(exportedAt),
    workouts = workouts.size,
    templates = templates.size,
    customExercises = exercises.count { it.isCustom },
    bodyChecks = bodyMeasurements.size,
)
