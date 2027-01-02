package dev.saketanand.setwise.ui.settings

import androidx.lifecycle.viewModelScope
import dev.saketanand.setwise.domain.ai.DownloadFailure
import dev.saketanand.setwise.domain.ai.DownloadState
import dev.saketanand.setwise.domain.ai.ModelAvailability
import dev.saketanand.setwise.domain.ai.ModelDownload
import dev.saketanand.setwise.domain.ai.ModelDownloader
import dev.saketanand.setwise.domain.health.HealthAvailability
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.domain.health.HealthSwitches
import dev.saketanand.setwise.domain.health.HealthSync
import dev.saketanand.setwise.domain.health.SavedWorkout
import dev.saketanand.setwise.domain.model.Backup
import dev.saketanand.setwise.domain.model.BackupException
import dev.saketanand.setwise.domain.model.BackupProblem
import dev.saketanand.setwise.domain.model.BackupSummary
import dev.saketanand.setwise.domain.model.BodyMeasurement
import dev.saketanand.setwise.domain.model.FinishedWorkoutStamp
import dev.saketanand.setwise.domain.model.Sex
import dev.saketanand.setwise.domain.model.UserSettings
import dev.saketanand.setwise.domain.repository.BackupRepository
import dev.saketanand.setwise.domain.repository.BodyRepository
import dev.saketanand.setwise.domain.repository.UserSettingsRepository
import dev.saketanand.setwise.testing.FakeHealthPreferences
import dev.saketanand.setwise.testing.FakeHealthStore
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import dev.saketanand.setwise.testing.FakeUserSettingsRepository
import dev.saketanand.setwise.testing.StubWorkoutRepository
import dev.saketanand.setwise.util.DateProvider
import java.io.IOException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val settings = FakeUserSettingsRepository(UserSettings(bodyWeightKg = 70.0))

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val model = FakeOnDeviceModel(ModelAvailability.Downloadable)
    private val backups = FakeBackups()

    private val health = FakeHealthStore(allowed = emptySet())
    private val healthPreferences = FakeHealthPreferences()
    private val finished = MutableStateFlow(emptyList<FinishedWorkoutStamp>())
    private val workouts = object : StubWorkoutRepository() {
        override fun observeFinishedStamps() = finished
    }
    private val healthSync = HealthSync(health, healthPreferences, workouts, settings, NoBody, FixedDates)
    private val switches = HealthSwitches(health, healthPreferences, healthSync, FixedDates)

    private fun TestScope.viewModel(): SettingsViewModel {
        val vm = SettingsViewModel(settings, model, ModelDownloader(model, backgroundScope), FixedDates, NoBody, switches, backups, backgroundScope)
        backgroundScope.launch { vm.state.collect {} }
        return vm
    }

    @Test
    fun `body weight is saved, an implausible one keeps the dialog open with a message`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnBodyWeightClick)

        vm.onAction(SettingsAction.OnSaveBodyWeight("7"))
        assertEquals(SettingsEditor.BodyWeight(isInvalid = true), vm.state.value.editor)
        assertEquals(70.0, settings.settings.value.bodyWeightKg)

        vm.onAction(SettingsAction.OnSaveBodyWeight("72,5"))
        assertNull(vm.state.value.editor)
        assertEquals(72.5, vm.state.value.bodyWeightKg)
    }

    @Test
    fun `the AI row shows the model's state, and downloading it ends with Ready`() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals(ModelAvailability.Downloadable, vm.state.value.ai.availability)
        assertEquals(true, vm.state.value.ai.canDownload)

        model.availability = ModelAvailability.Ready // what AICore reports once it's done
        vm.onAction(SettingsAction.OnDownloadModelClick)

        assertEquals(ModelAvailability.Ready, vm.state.value.ai.availability)
        assertEquals(DownloadState.Done, vm.state.value.ai.download)
        assertEquals(false, vm.state.value.ai.canDownload)
    }

    @Test
    fun `a failed download says why and can be tried again`() = runTest(dispatcher) {
        model.downloadSteps = listOf(ModelDownload.Failed("disk full", DownloadFailure.NotEnoughSpace))
        val vm = viewModel()

        vm.onAction(SettingsAction.OnDownloadModelClick)

        assertEquals(DownloadState.Failed(DownloadFailure.NotEnoughSpace), vm.state.value.ai.download)
        assertEquals(true, vm.state.value.ai.canDownload)
    }

    @Test
    fun `a Health Connect switch asks for its permission, and turns on once it's given`() = runTest(dispatcher) {
        val vm = viewModel()
        val events = mutableListOf<SettingsEvent>()
        backgroundScope.launch { vm.events.collect { events += it } }
        vm.onAction(SettingsAction.OnScreenResumed)

        vm.onAction(SettingsAction.OnHealthSwitch(HealthFeature.SaveWorkouts, on = true))
        assertEquals(listOf(SettingsEvent.AskForHealthPermissions(HealthFeature.SaveWorkouts, setOf("allow SaveWorkouts"))), events)
        assertEquals(emptySet<HealthFeature>(), vm.state.value.health.active)

        health.allowed = setOf(HealthFeature.SaveWorkouts)
        vm.onAction(SettingsAction.OnHealthPermissionsAnswered(HealthFeature.SaveWorkouts))
        assertEquals(setOf(HealthFeature.SaveWorkouts), vm.state.value.health.active)
        assertNull(vm.state.value.editor)
        // Workouts from the start of today on (the day is UTC's in this test).
        assertEquals(FixedDates.now().atZone(FixedDates.zone).toLocalDate().atStartOfDay(FixedDates.zone).toInstant(), healthPreferences.settings.value.savingSince)

        vm.onAction(SettingsAction.OnHealthSwitch(HealthFeature.SaveWorkouts, on = false))
        assertEquals(emptySet<HealthFeature>(), vm.state.value.health.active)

        vm.onAction(SettingsAction.OnHealthSwitch(HealthFeature.SaveWorkouts, on = true)) // still allowed: not asked again
        assertEquals(1, events.size)
        assertEquals(setOf(HealthFeature.SaveWorkouts), vm.state.value.health.active)
    }

    @Test
    fun `refusing says what's needed, and leaves the switch off`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnHealthSwitch(HealthFeature.HeartRate, on = true))

        vm.onAction(SettingsAction.OnHealthPermissionsAnswered(HealthFeature.HeartRate))

        assertEquals(SettingsEditor.HealthNotAllowed(HealthFeature.HeartRate), vm.state.value.editor)
        assertEquals(emptySet<HealthFeature>(), healthPreferences.settings.value.on)
        vm.onAction(SettingsAction.OnDismissEditor)
        assertNull(vm.state.value.editor)
    }

    @Test
    fun `a permission taken away in Health Connect shows when coming back, and is given again`() = runTest(dispatcher) {
        health.allowed = HealthFeature.entries.toSet()
        val vm = viewModel()
        HealthFeature.entries.forEach { vm.onAction(SettingsAction.OnHealthSwitch(it, on = true)) }
        assertEquals(HealthFeature.entries.toSet(), vm.state.value.health.active)

        health.allowed = setOf(HealthFeature.BodyWeight)
        vm.onAction(SettingsAction.OnScreenResumed)
        assertEquals(setOf(HealthFeature.BodyWeight), vm.state.value.health.active)
        assertEquals(setOf(HealthFeature.SaveWorkouts, HealthFeature.HeartRate), vm.state.value.health.blocked)

        health.allowed = HealthFeature.entries.toSet()
        vm.onAction(SettingsAction.OnScreenResumed)
        assertEquals(HealthFeature.entries.toSet(), vm.state.value.health.active)
    }

    @Test
    fun `allowing it again also saves the workouts logged while it was blocked`() = runTest(dispatcher) {
        val lastWeek = FixedDates.now().minusSeconds(7 * 86_400)
        healthPreferences.setSavingSince(lastWeek)
        healthPreferences.setOn(HealthFeature.SaveWorkouts, true)
        health.allowed = setOf(HealthFeature.SaveWorkouts) // just given again
        val vm = viewModel()

        vm.onAction(SettingsAction.OnHealthPermissionsAnswered(HealthFeature.SaveWorkouts))

        assertEquals(lastWeek, healthPreferences.settings.value.savingSince)
    }

    @Test
    fun `Health Connect missing or not answering leaves the rest of Settings working`() = runTest(dispatcher) {
        health.failure = IllegalStateException("updating")
        healthPreferences.setOn(HealthFeature.HeartRate, true)
        val vm = viewModel()
        assertNull(vm.state.value.health.availability) // not checked yet
        vm.onAction(SettingsAction.OnScreenResumed)
        assertEquals(HealthAvailability.Available, vm.state.value.health.availability)
        assertEquals(70.0, vm.state.value.bodyWeightKg)

        health.availability = HealthAvailability.NeedsInstall
        vm.onAction(SettingsAction.OnScreenResumed)
        assertEquals(HealthAvailability.NeedsInstall, vm.state.value.health.availability)
        assertEquals(emptySet<HealthFeature>(), vm.state.value.health.active)
    }

    @Test
    fun `calories from heart rate say what the profile lacks`() = runTest(dispatcher) {
        val vm = viewModel()
        assertTrue(vm.state.value.health.isProfileIncomplete) // only the weight so far

        settings.setSex(Sex.Female)
        settings.setAge(30, LocalDate.of(2026, 10, 3))

        assertFalse(vm.state.value.health.isProfileIncomplete)
    }

    @Test
    fun `coming back to the screen checks the model again`() = runTest(dispatcher) {
        val vm = viewModel()
        model.availability = ModelAvailability.Ready // finished in the background meanwhile

        vm.onAction(SettingsAction.OnScreenResumed)

        assertEquals(ModelAvailability.Ready, vm.state.value.ai.availability)
    }

    @Test
    fun `a phone without the model can't download it`() = runTest(dispatcher) {
        model.availability = ModelAvailability.Unavailable
        val vm = viewModel()

        vm.onAction(SettingsAction.OnDownloadModelClick)

        assertEquals(ModelAvailability.Unavailable, vm.state.value.ai.availability)
    }

    @Test
    fun `body weight can be removed`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnBodyWeightClick)

        vm.onAction(SettingsAction.OnRemoveBodyWeight)

        assertNull(vm.state.value.bodyWeightKg)
    }

    @Test
    fun `training days are picked in the dialog and saved only on Save`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnTrainingDaysClick)
        vm.onAction(SettingsAction.OnDayToggle(DayOfWeek.TUESDAY))
        vm.onAction(SettingsAction.OnDayToggle(DayOfWeek.SATURDAY))
        assertEquals(emptySet<DayOfWeek>(), settings.settings.value.trainingDays)

        vm.onAction(SettingsAction.OnSaveTrainingDays)

        assertEquals(setOf(DayOfWeek.TUESDAY, DayOfWeek.SATURDAY), vm.state.value.trainingDays)
        assertNull(vm.state.value.editor)
    }

    @Test
    fun `None can be picked in the dialog, and picking days turns it off`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnTrainingDaysClick)
        vm.onAction(SettingsAction.OnDayToggle(DayOfWeek.TUESDAY))
        vm.onAction(SettingsAction.OnNoFixedDaysToggle)
        vm.onAction(SettingsAction.OnSaveTrainingDays)

        assertEquals(true, vm.state.value.noFixedTrainingDays)
        assertEquals(emptySet<DayOfWeek>(), vm.state.value.trainingDays)

        vm.onAction(SettingsAction.OnTrainingDaysClick)
        assertEquals(SettingsEditor.TrainingDays(persistentSetOf(), noFixedDays = true), vm.state.value.editor)
        vm.onAction(SettingsAction.OnDayToggle(DayOfWeek.SATURDAY))
        vm.onAction(SettingsAction.OnSaveTrainingDays)

        assertEquals(false, vm.state.value.noFixedTrainingDays)
        assertEquals(setOf(DayOfWeek.SATURDAY), vm.state.value.trainingDays)
    }

    @Test
    fun `cancel keeps the saved days`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnTrainingDaysClick)
        vm.onAction(SettingsAction.OnDayToggle(DayOfWeek.MONDAY))

        vm.onAction(SettingsAction.OnDismissEditor)

        assertEquals(emptySet<DayOfWeek>(), vm.state.value.trainingDays)
    }

    @Test
    fun `the check-in switch is saved`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.onAction(SettingsAction.OnAskAboutUnloggedDaysChange(false))

        assertFalse(vm.state.value.askAboutUnloggedDays)
    }

    @Test
    fun `a closed weekly summary can be shown again`() = runTest(dispatcher) {
        settings.settings.value = settings.settings.value.copy(weeklySummaryDismissedWeek = LocalDate.of(2026, 9, 28))
        val vm = viewModel()
        assertTrue(vm.state.value.isWeeklySummaryClosed)

        vm.onAction(SettingsAction.OnShowWeeklySummary)

        assertEquals(null, settings.settings.value.weeklySummaryDismissedWeek)
        assertEquals(false, vm.state.value.isWeeklySummaryClosed)
    }

    /** Today: Mon 5 Oct 2026, so last week starts 28 Sep. */
    @Test
    fun `profile values are saved, implausible ones keep their dialog open`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.onAction(SettingsAction.OnNameClick)
        assertEquals(SettingsEditor.Name, vm.state.value.editor)
        vm.onAction(SettingsAction.OnSaveName("  Sam "))

        vm.onAction(SettingsAction.OnAgeClick)
        vm.onAction(SettingsAction.OnSaveAge("abc"))
        assertEquals(SettingsEditor.Age(isInvalid = true), vm.state.value.editor)
        vm.onAction(SettingsAction.OnSaveAge("7"))
        assertEquals(SettingsEditor.Age(isInvalid = true), vm.state.value.editor)
        vm.onAction(SettingsAction.OnSaveAge(" 34 "))

        vm.onAction(SettingsAction.OnSexClick)
        assertEquals(SettingsEditor.SexChoice, vm.state.value.editor)
        vm.onAction(SettingsAction.OnSaveSex(Sex.Male))

        vm.onAction(SettingsAction.OnHeightClick)
        vm.onAction(SettingsAction.OnSaveHeight("20"))
        assertEquals(SettingsEditor.Height(isInvalid = true), vm.state.value.editor)
        vm.onAction(SettingsAction.OnSaveHeight("172,5"))

        val state = vm.state.value
        assertNull(state.editor)
        assertEquals("Sam", state.name)
        assertEquals(34, state.age)
        assertEquals(Sex.Male, state.sex)
        assertEquals(172.5, state.heightCm)
    }

    @Test
    fun `each profile value can be removed`() = runTest(dispatcher) {
        settings.settings.value = UserSettings(name = "Sam", birthYear = 1992, sex = Sex.Female, heightCm = 165.0)
        val vm = viewModel()

        listOf(SettingsEditor.Name, SettingsEditor.Age(), SettingsEditor.SexChoice, SettingsEditor.Height()).forEach {
            vm.onAction(SettingsAction.OnRemoveProfileValue(it))
        }
        vm.onAction(SettingsAction.OnRemoveProfileValue(SettingsEditor.DefaultRest)) // not a profile value: nothing

        val state = vm.state.value
        assertEquals(listOf(null, null, null, null), listOf(state.name, state.age, state.sex, state.heightCm))
        assertNull(state.editor)
    }

    @Test
    fun `rest timer settings are saved`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.onAction(SettingsAction.OnDefaultRestClick)
        assertEquals(SettingsEditor.DefaultRest, vm.state.value.editor)
        vm.onAction(SettingsAction.OnSaveDefaultRest(90))
        vm.onAction(SettingsAction.OnRestSoundChange(false))
        vm.onAction(SettingsAction.OnRestVibrateChange(false))
        vm.onAction(SettingsAction.OnWorkoutNotificationChange(false))

        val state = vm.state.value
        assertNull(state.editor)
        assertEquals(90, state.restSecOverride)
        assertEquals(listOf(false, false, false), listOf(state.restSound, state.restVibrate, state.workoutNotification))

        vm.onAction(SettingsAction.OnSaveDefaultRest(null)) // back to each exercise's own
        assertNull(vm.state.value.restSecOverride)
    }

    @Test
    fun `a day toggled with no days dialog open changes nothing`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnDayToggle(DayOfWeek.MONDAY))
        vm.onAction(SettingsAction.OnSaveTrainingDays)
        assertNull(vm.state.value.editor)
        assertTrue(settings.settings.value.trainingDays.isEmpty())
    }

    @Test
    fun `settings that fail to load show the screen, not a spinner`() = runTest(dispatcher) {
        val broken = object : UserSettingsRepository by FakeUserSettingsRepository() {
            override val settings: Flow<UserSettings> = flow { error("Unreadable DataStore") }
        }
        val vm = SettingsViewModel(broken, model, ModelDownloader(model, backgroundScope), FixedDates, NoBody, switches, backups, backgroundScope)
        backgroundScope.launch { vm.state.collect {} }

        assertFalse(vm.state.value.isLoading)
    }

    @Test
    fun `a backup is saved to the chosen file and says what's in it`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.onAction(SettingsAction.OnBackupFileCreated("content://backup"))

        assertEquals(listOf("content://backup"), backups.exported)
        assertEquals(BackupUi.Saved(SampleBackupSummary), vm.state.value.backup)
        vm.onAction(SettingsAction.OnBackupMessageDismiss)
        assertEquals(BackupUi.Idle, vm.state.value.backup)
    }

    @Test
    fun `restoring asks first, and Cancel changes nothing`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.onAction(SettingsAction.OnBackupFileChosen("content://backup"))
        assertEquals(BackupUi.ConfirmRestore(SampleBackupSummary), vm.state.value.backup)
        vm.onAction(SettingsAction.OnBackupMessageDismiss)
        vm.onAction(SettingsAction.OnConfirmRestore) // a late second tap on Replace

        assertEquals(0, backups.restored)
        assertEquals(BackupUi.Idle, vm.state.value.backup)

        vm.onAction(SettingsAction.OnBackupFileChosen("content://backup"))
        vm.onAction(SettingsAction.OnConfirmRestore)
        vm.onAction(SettingsAction.OnConfirmRestore) // tapped twice
        assertEquals(1, backups.restored)
        assertEquals(BackupUi.Restored(SampleBackupSummary), vm.state.value.backup)
    }

    @Test
    fun `restoring tells Health Connect's side which workouts aren't the same any more`() = runTest(dispatcher) {
        fun stamp(start: String) = FinishedWorkoutStamp(1, Instant.parse(start), Instant.parse(start).plusSeconds(3600), null, null)
        val saved = SavedWorkout("workout-1", version = 1, content = 0)
        finished.value = listOf(stamp("2026-10-03T12:00:00Z"))
        healthPreferences.remember(1, saved)
        backups.onRestore = { finished.value = listOf(stamp("2025-10-03T12:00:00Z")) }
        val vm = viewModel()

        vm.onAction(SettingsAction.OnBackupFileChosen("content://backup"))
        vm.onAction(SettingsAction.OnConfirmRestore)

        assertEquals(BackupUi.Restored(SampleBackupSummary), vm.state.value.backup)
        assertEquals(mapOf(-1L to saved), healthPreferences.savedWorkouts()) // an id no workout has: deleted next time
    }

    @Test
    fun `a restore is shown as done when only Health Connect's notes can't be written`() = runTest(dispatcher) {
        fun stamp(start: String) = FinishedWorkoutStamp(1, Instant.parse(start), Instant.parse(start).plusSeconds(3600), null, null)
        finished.value = listOf(stamp("2026-10-03T12:00:00Z"))
        healthPreferences.remember(1, SavedWorkout("workout-1", version = 1, content = 0))
        healthPreferences.failure = IOException("No space left on device")
        backups.onRestore = { finished.value = listOf(stamp("2025-10-03T12:00:00Z")) }
        val vm = viewModel()

        vm.onAction(SettingsAction.OnBackupFileChosen("content://backup"))
        vm.onAction(SettingsAction.OnConfirmRestore)

        assertEquals(1, backups.restored)
        assertEquals(BackupUi.Restored(SampleBackupSummary), vm.state.value.backup)
    }

    @Test
    fun `while a backup is being restored nothing else starts and it can't be dismissed`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(SettingsAction.OnBackupFileChosen("content://backup"))
        backups.gate = CompletableDeferred()
        vm.onAction(SettingsAction.OnConfirmRestore)
        assertEquals(BackupUi.Restoring, vm.state.value.backup)

        vm.onAction(SettingsAction.OnBackupMessageDismiss)
        vm.onAction(SettingsAction.OnBackupFileCreated("content://other"))
        assertEquals(BackupUi.Restoring, vm.state.value.backup)
        assertEquals(emptyList<String>(), backups.exported)

        backups.gate?.complete(Unit)
        assertEquals(BackupUi.Restored(SampleBackupSummary), vm.state.value.backup)
    }

    @Test
    fun `leaving the screen while a backup is being saved still saves it`() = runTest(dispatcher) {
        val vm = viewModel()
        backups.gate = CompletableDeferred()
        vm.onAction(SettingsAction.OnBackupFileCreated("content://backup"))
        assertEquals(BackupUi.Saving, vm.state.value.backup)

        vm.viewModelScope.cancel() // as when Settings is closed
        backups.gate?.complete(Unit)

        assertEquals(listOf("content://backup"), backups.exported)
    }

    @Test
    fun `each step that fails says why, and can be tried again`() = runTest(dispatcher) {
        val vm = viewModel()
        backups.problem = BackupProblem.CantWrite
        vm.onAction(SettingsAction.OnBackupFileCreated("content://backup"))
        assertEquals(BackupUi.Failed(BackupProblem.CantWrite), vm.state.value.backup)

        backups.problem = BackupProblem.Damaged
        vm.onAction(SettingsAction.OnBackupFileChosen("content://backup"))
        assertEquals(BackupUi.Failed(BackupProblem.Damaged), vm.state.value.backup)

        backups.problem = null
        vm.onAction(SettingsAction.OnBackupFileChosen("content://backup"))
        backups.problem = BackupProblem.WorkoutRunning
        vm.onAction(SettingsAction.OnConfirmRestore)
        assertEquals(BackupUi.Failed(BackupProblem.WorkoutRunning), vm.state.value.backup)
    }

    private class FakeBackups : BackupRepository {
        val exported = mutableListOf<String>()
        var restored = 0
        var problem: BackupProblem? = null
        var gate: CompletableDeferred<Unit>? = null
        var onRestore: () -> Unit = {}

        private suspend fun step() {
            gate?.await()
            problem?.let { throw BackupException(it) }
        }

        override suspend fun export(uri: String): BackupSummary {
            step()
            exported += uri
            return SampleBackupSummary
        }

        override suspend fun read(uri: String): Backup {
            step()
            return object : Backup {
                override val summary = SampleBackupSummary
            }
        }

        override suspend fun restore(backup: Backup) {
            step()
            onRestore()
            restored++
        }
    }

    private object FixedDates : DateProvider {
        override val zone: ZoneId = ZoneId.of("Asia/Kolkata")
        override fun now(): Instant = LocalDate.of(2026, 10, 5).atTime(9, 0).atZone(zone).toInstant()
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(2026, 10, 5))
    }

    private object NoBody : BodyRepository {
        override fun observeMeasurements(): Flow<List<BodyMeasurement>> = flowOf(emptyList())
        override suspend fun add(measurement: BodyMeasurement) = Unit
        override suspend fun delete(id: Long) = Unit
    }
}
