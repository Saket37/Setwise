package dev.saketanand.setwise.data.backup

import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.saketanand.setwise.data.files.UserFiles
import dev.saketanand.setwise.data.local.SetwiseDatabase
import dev.saketanand.setwise.data.local.entity.BodyMeasurementEntity
import dev.saketanand.setwise.data.local.entity.BodySegmentEntity
import dev.saketanand.setwise.data.local.entity.DayMarkEntity
import dev.saketanand.setwise.data.local.entity.ExerciseEntity
import dev.saketanand.setwise.data.local.entity.SetEntity
import dev.saketanand.setwise.data.local.entity.TemplateEntity
import dev.saketanand.setwise.data.local.entity.TemplateExerciseEntity
import dev.saketanand.setwise.data.local.entity.WorkoutEntity
import dev.saketanand.setwise.data.local.entity.WorkoutExerciseEntity
import dev.saketanand.setwise.data.prefs.DataStoreUserSettingsRepository
import dev.saketanand.setwise.data.seed.ExerciseSeeder
import dev.saketanand.setwise.data.seed.SeedPreferences
import dev.saketanand.setwise.domain.model.BackupException
import dev.saketanand.setwise.domain.model.BackupProblem
import dev.saketanand.setwise.domain.model.BackupSummary
import dev.saketanand.setwise.domain.model.CalorieMethod
import dev.saketanand.setwise.domain.model.CardioMetric
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.Sex
import dev.saketanand.setwise.domain.model.UserSettings
import dev.saketanand.setwise.domain.repository.UserSettingsRepository
import dev.saketanand.setwise.util.DateProvider
import java.io.File
import java.io.IOException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

/** Real databases, real settings and a real file: saved on one phone, restored on another. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BackupRepositoryTest {

    @get:Rule val folder = TemporaryFolder()

    private val old by lazy { Phone("old") }
    private val new by lazy { Phone("new") }
    private val file by lazy { File(folder.root, "backup.json") }
    private val uri get() = Uri.fromFile(file).toString()

    @Before fun setUp() = runTest {
        old.seeder.seedIfNeeded()
        // Another install: the same library under other ids.
        new.exercises.insert(strength("Something of theirs").copy(isCustom = true))
        new.seeder.seedIfNeeded()
    }

    @After fun tearDown() {
        old.db.close()
        new.db.close()
    }

    @Test
    fun everythingComesBackOnAnotherPhone() = runTest {
        old.fillEverything()
        assertNotEquals("the ids differ", old.idOf("Treadmill"), new.idOf("Treadmill"))

        val saved = old.backups.export(uri)
        val read = new.backups.read(uri)
        new.backups.restore(read)

        assertEquals(BackupSummary(NOW, workouts = 2, templates = 1, customExercises = 1, bodyChecks = 1), saved)
        assertEquals(saved, read.summary)
        assertEquals(old.contents(), new.contents())
        assertEquals(old.settings.settings.first().copy(onboardingDone = true), new.settings.settings.first())
        // And a backup of the new phone is the same backup again.
        val first = fileByNames()
        new.backups.export(uri)
        assertEquals(first, fileByNames())
    }

    @Test
    fun workoutIdsStayAndNewOnesDontReuseThem() = runTest {
        old.fillEverything()
        val newest = old.db.backupDao().finishedWorkouts().maxOf { it.id }
        old.backups.export(uri)

        new.backups.restore(new.backups.read(uri))

        assertEquals(old.db.backupDao().finishedWorkouts().map { it.id }, new.db.backupDao().finishedWorkouts().map { it.id })
        assertTrue(new.db.workoutDao().insertWorkout(WorkoutEntity(name = "Next", startedAt = 1)) > newest)
    }

    @Test
    fun whatWasOnThePhoneIsReplaced() = runTest {
        old.backups.export(uri) // nothing logged, nothing set
        new.fillEverything()
        val library = new.exercises.count()

        new.backups.restore(new.backups.read(uri))

        assertEquals(old.contents(), new.contents())
        assertEquals(UserSettings(onboardingDone = true), new.settings.settings.first())
        assertEquals("only their own exercises are gone", library - 2, new.exercises.count())
        assertNotNull(new.exercises.getByName("Treadmill"))
    }

    @Test
    fun aRunningWorkoutIsLeftOutOfTheBackupAndStopsARestore() = runTest {
        old.fillEverything()
        old.backups.export(uri)
        val running = old.db.workoutDao().insertWorkout(WorkoutEntity(name = "Now", startedAt = 9_000))
        old.db.workoutDao().insertWorkoutExercise(WorkoutExerciseEntity(workoutId = running, exerciseId = old.idOf("Treadmill"), position = 0))
        val before = old.contents()

        assertProblem(BackupProblem.WorkoutRunning) { old.backups.read(uri) }

        val saved = old.backups.export(uri)
        assertTrue(saved.leftOutRunningWorkout)
        assertEquals(2, saved.workouts)
        assertFalse(file.readText().contains("\"Now\""))

        // Started after the file was read, while the question was open.
        val read = new.backups.read(uri)
        new.db.workoutDao().insertWorkout(WorkoutEntity(name = "Just started", startedAt = 9_000))
        assertProblem(BackupProblem.WorkoutRunning) { new.backups.restore(read) }
        assertEquals(1, new.db.workoutDao().count())
        assertEquals(before, old.contents())
    }

    @Test
    fun aFailureHalfwayPutsEverythingBack() = runTest {
        old.fillEverything()
        old.backups.export(uri)
        val phone = Phone("full", wrapSettings = { real ->
            object : UserSettingsRepository by real {
                override suspend fun restore(settings: UserSettings): Unit = throw IOException("No space left")
            }
        })
        phone.seeder.seedIfNeeded()
        phone.db.workoutDao().insertWorkout(WorkoutEntity(name = "Theirs", startedAt = 1, endedAt = 2))
        phone.settings.setName("Theirs")
        val before = phone.contents()

        assertProblem(BackupProblem.RestoreFailed) { phone.backups.restore(phone.backups.read(uri)) }

        assertEquals(before, phone.contents())
        assertEquals("Theirs", phone.settings.settings.first().name)
        phone.db.close()
    }

    @Test
    fun filesThatArentBackupsAreRefused() = runTest {
        old.fillEverything()
        val before = old.contents()
        suspend fun refused(problem: BackupProblem, text: String) {
            file.writeText(text)
            assertProblem(problem) { old.backups.read(uri) }
        }
        refused(BackupProblem.NotABackup, "")
        refused(BackupProblem.NotABackup, "Date,Workout Name,Exercise Name\n2026-10-01,Push,Bench Press")
        refused(BackupProblem.NotABackup, "[1, 2, 3]")
        refused(BackupProblem.NotABackup, """{"app": "another", "version": 1}""")
        refused(BackupProblem.NewerApp, """{"app": "setwise", "version": 99, "everythingIsDifferent": true}""")
        refused(BackupProblem.Damaged, """{"app": "setwise", "version": 1}""")
        file.delete()
        assertProblem(BackupProblem.CantRead) { old.backups.read(uri) }
        assertEquals(before, old.contents())
    }

    @Test
    fun aBackupThatWasCutShortOrChangedIsRefused() = runTest {
        old.fillEverything()
        old.backups.export(uri)
        val whole = file.readText()

        // Cut anywhere: never taken for a smaller, complete backup.
        for (percent in listOf(10, 50, 90, 99)) {
            file.writeText(whole.take(whole.length * percent / 100))
            assertProblem(BackupProblem.Damaged) { new.backups.read(uri) }
        }
        fun changed(from: String, to: String) = whole.replace(from, to).also { assertNotEquals(from, whole, it) }
        // An exercise nobody listed; a type that doesn't exist; the same workout twice.
        val changes = listOf(
            "\"exerciseId\":" to "\"exerciseId\":9",
            "\"CARDIO\"" to "\"CHESS\"",
            "\"id\":2,\"name\":\"Older\"" to "\"id\":1,\"name\":\"Older\"",
        )
        for (text in changes.map { (from, to) -> changed(from, to) }) {
            file.writeText(text)
            assertProblem(BackupProblem.Damaged) { new.backups.read(uri) }
        }
    }

    @Test
    fun oddDataTheAppAlreadyHasDoesntSpoilTheBackup() = runTest {
        old.fillEverything()
        // The phone's clock went back during the workout; another with nothing in it; blank names.
        old.db.workoutDao().insertWorkout(WorkoutEntity(name = "", startedAt = 9_000, endedAt = 8_000))
        old.db.templateDao().insertTemplate(TemplateEntity(name = "", createdAt = 0))
        old.db.dayMarkDao().upsert(listOf(DayMarkEntity(-5, "SOMETHING", 0)))
        old.backups.export(uri)

        new.backups.restore(new.backups.read(uri))

        assertEquals(old.contents(), new.contents())
    }

    @Test
    fun anOlderBackupWithoutNewerFieldsStillRestores() = runTest {
        file.writeText(
            """{"app":"setwise","version":1,"exportedAt":5000,"addedLater":{"x":1},
            "exercises":[{"id":7,"name":"Preacher Curl","type":"STRENGTH","muscleGroup":"Biceps","equipment":"Barbell","defaultRestSec":60}],
            "workouts":[{"id":3,"name":"Arms","startedAt":1000,"endedAt":2000,"exercises":[{"exerciseId":7,"position":0,"sets":[{"setNumber":1,"weightKg":20.5,"reps":8,"isCompleted":true}]}]}],
            "templates":[],"dayMarks":[],"bodyMeasurements":[],"settings":{}}""",
        )

        new.backups.restore(new.backups.read(uri))

        val session = new.db.workoutDao().getWorkoutWithExercises(3)!!
        // A name the library has since changed: the same exercise, not a second one.
        assertEquals(new.idOf("Preacher Curl (Barbell)"), session.items.single().exercise.id)
        assertEquals(20.5, session.items.single().sets.single().weightKg!!, 0.0)
        assertEquals(UserSettings(onboardingDone = true), new.settings.settings.first())
    }

    @Test
    fun anExerciseLoggedDifferentlyHereIsKeptApart() = runTest {
        val sledWeights = old.exercises.insert(strength("Sled").copy(isCustom = true))
        old.log(sledWeights, SetEntity(workoutExerciseId = 0, setNumber = 1, weightKg = 80.0, reps = 5, isCompleted = true))
        old.backups.export(uri)
        // Here "sled" is a built-in cardio exercise.
        val sledCardio = new.exercises.insert(strength("sled").copy(type = ExerciseType.CARDIO))

        new.backups.restore(new.backups.read(uri))

        val restored = new.db.workoutDao().getWorkoutWithExercises(new.db.backupDao().finishedWorkouts().single().id)!!.items.single()
        assertNotEquals(sledCardio, restored.exercise.id)
        assertEquals("Sled (2)", restored.exercise.name)
        assertEquals(ExerciseType.STRENGTH, restored.exercise.type)
    }

    @Test
    fun savingOverALongerBackupLeavesNothingOfIt() = runTest {
        old.fillEverything()
        old.backups.export(uri)
        val longer = file.length()

        new.backups.export(uri)

        assertTrue(file.length() < longer)
        assertEquals(0, new.backups.read(uri).summary.workouts)
    }

    @Test
    fun aFileThatCantBeWrittenSaysSo() = runTest {
        old.fillEverything()
        val nowhere = Uri.fromFile(File(folder.root, "missing/backup.json")).toString()

        assertProblem(BackupProblem.CantWrite) { old.backups.export(nowhere) }
    }

    private suspend fun assertProblem(problem: BackupProblem, block: suspend () -> Unit) {
        val thrown = runCatching { block() }.exceptionOrNull()
        assertEquals(problem, (thrown as? BackupException ?: throw AssertionError("Expected $problem, got $thrown")).problem)
    }

    /** The file, with its exercise ids (each phone's own) as positions in a list by name. */
    private fun fileByNames(): BackupFile = Json.decodeFromString(BackupFile.serializer(), file.readText()).let { backup ->
        val exercises = backup.exercises.sortedBy { it.name }
        val place = exercises.withIndex().associate { (index, exercise) -> exercise.id to index.toLong() }
        backup.copy(
            exercises = exercises.map { it.copy(id = place.getValue(it.id)) },
            workouts = backup.workouts.map { w -> w.copy(exercises = w.exercises.map { it.copy(exerciseId = place.getValue(it.exerciseId)) }) },
            templates = backup.templates.map { t -> t.copy(exercises = t.exercises.map { it.copy(exerciseId = place.getValue(it.exerciseId)) }) },
        )
    }

    /** One install of the app: its database, settings and library. */
    private inner class Phone(name: String, wrapSettings: (UserSettingsRepository) -> UserSettingsRepository = { it }) {
        private val context = RuntimeEnvironment.getApplication()
        private val dispatcher = UnconfinedTestDispatcher()
        private val store = PreferenceDataStoreFactory.create(produceFile = { File(folder.root, "$name.preferences_pb") })
        val db = Room.inMemoryDatabaseBuilder(context, SetwiseDatabase::class.java).allowMainThreadQueries().build()
        val exercises = db.exerciseDao()
        val settings: UserSettingsRepository = DataStoreUserSettingsRepository(store, FixedNow)
        val seeder = ExerciseSeeder(context, exercises, SeedPreferences(store), Json { ignoreUnknownKeys = true }, dispatcher)
        val backups = BackupRepositoryImpl(db, wrapSettings(settings), seeder, UserFiles(context, dispatcher), FixedNow, dispatcher)

        suspend fun idOf(name: String) = exercises.getByName(name)!!.id

        suspend fun log(exerciseId: Long, vararg sets: SetEntity) {
            val workoutId = db.workoutDao().insertWorkout(WorkoutEntity(name = "W", startedAt = 1000, endedAt = 2000))
            val itemId = db.workoutDao().insertWorkoutExercise(WorkoutExerciseEntity(workoutId = workoutId, exerciseId = exerciseId, position = 0))
            db.workoutDao().insertSets(sets.map { it.copy(workoutExerciseId = itemId) })
        }

        /** Every column and setting has a value at least once. */
        suspend fun fillEverything() {
            val mine = exercises.insert(
                ExerciseEntity(
                    name = "Écarté à la poulie 💪 \"low\"", type = ExerciseType.BODYWEIGHT, muscleGroup = "Chest", equipment = "Cable", defaultRestSec = 75,
                    isTimed = true, isCustom = true, metrics = listOf(CardioMetric.DURATION, CardioMetric.LEVEL), calorieMethod = CalorieMethod.MET, met = 4.5,
                ),
            )
            val templateId = db.templateDao().insertTemplate(TemplateEntity(name = "Push", category = "Push", createdAt = 500))
            db.templateDao().insertTemplateExercises(
                listOf(
                    TemplateExerciseEntity(templateId = templateId, exerciseId = mine, position = 1, targetSets = 3, targetReps = 12),
                    TemplateExerciseEntity(templateId = templateId, exerciseId = idOf("Preacher Curl (Barbell)"), position = 0, targetSets = 4),
                ),
            )
            val workouts = db.workoutDao()
            val first = workouts.insertWorkout(
                WorkoutEntity(
                    name = "Push\nDay", templateId = templateId, startedAt = 3000, endedAt = 4000, calories = 321, caloriesSource = "formula",
                    intensity = "moderate", summary = "Good one.",
                ),
            )
            val lifts = workouts.insertWorkoutExercise(WorkoutExerciseEntity(workoutId = first, exerciseId = mine, position = 1, targetReps = 12))
            val run = workouts.insertWorkoutExercise(WorkoutExerciseEntity(workoutId = first, exerciseId = idOf("Treadmill"), position = 0))
            workouts.insertSets(
                listOf(
                    SetEntity(workoutExerciseId = lifts, setNumber = 2, weightKg = 62.5, reps = 8, isCompleted = true, completedAt = 3500, isPr = true),
                    SetEntity(workoutExerciseId = lifts, setNumber = 1, weightKg = 0.1, reps = 1, durationSec = 45),
                    SetEntity(
                        workoutExerciseId = run, setNumber = 1, durationSec = 1800, inclinePct = 6.0, speedMinKmh = 5.5, speedMaxKmh = 8.0,
                        distanceKm = 4.21, level = 7, isCompleted = true, completedAt = 3900,
                    ),
                ),
            )
            workouts.insertWorkout(WorkoutEntity(name = "Older", startedAt = 100, endedAt = 200))
            db.dayMarkDao().upsert(listOf(DayMarkEntity(20_000, "REST", 1), DayMarkEntity(20_001, "MISSED", 2)))
            db.bodyMeasurementDao().save(
                BodyMeasurementEntity(
                    id = 77, measuredOn = 20_002, weightKg = 72.4, bodyFatPercent = 18.2, muscleMassKg = 33.1, bmrKcal = 1650, visceralFat = 7.0,
                    source = "Report", fatMassKg = 13.1, fatFreeMassKg = 59.3, bodyWaterL = 43.2, bmi = 23.4, waistHipRatio = 0.88, fitnessScore = 78,
                    muscleControlKg = 1.5, fatControlKg = -2.0, ranges = """{"Weight":{"low":56.0,"high":75.0}}""",
                ),
                listOf(BodySegmentEntity(77, "Trunk", 26.1, "Normal", 20.1, 6.5, "Over"), BodySegmentEntity(77, "LeftArm", null, null, null, null, null)),
            )
            settings.restore(
                UserSettings(
                    name = "Sam", birthYear = 1995, sex = Sex.Female, heightCm = 171.5, bodyWeightKg = 72.4, trainingDays = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
                    askAboutUnloggedDays = false, restSecOverride = 150, restSound = false, restVibrate = false, workoutNotification = false,
                ),
            )
        }

        /** All that was logged, with exercises by name: their ids are this phone's own. */
        @Suppress("RedundantSuspendModifier") // detekt misses the DAO's suspend functions here
        suspend fun contents(): List<Any> {
            val dao = db.backupDao()
            val names = dao.exercises().associate { it.id to it.name }
            val items = dao.workoutExercises()
            val sets = dao.sets()
            return listOf(
                dao.exercises().filter { it.isCustom }.map { it.copy(id = 0) },
                dao.finishedWorkouts(),
                items.map { item -> listOf(item.workoutId, item.position, item.targetReps, names[item.exerciseId]) },
                items.map { item -> sets.filter { it.workoutExerciseId == item.id }.map { it.copy(id = 0, workoutExerciseId = 0) } },
                dao.templates(),
                dao.templateExercises().map { listOf(it.templateId, it.position, it.targetSets, it.targetReps, names[it.exerciseId]) },
                dao.dayMarks(),
                dao.bodyMeasurements().map { check -> check.measurement to check.segments.toSet() },
            )
        }
    }

    private fun strength(name: String) =
        ExerciseEntity(name = name, type = ExerciseType.STRENGTH, muscleGroup = "Legs", equipment = "Other", defaultRestSec = 90)

    private object FixedNow : DateProvider {
        override val zone: ZoneId = ZoneId.of("UTC")
        override fun now(): Instant = NOW
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(2026, 10, 9))
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-10-09T18:30:00Z")
    }
}
