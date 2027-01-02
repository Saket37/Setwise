package dev.saketanand.setwise.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.saketanand.setwise.domain.ai.DownloadState
import dev.saketanand.setwise.domain.ai.ModelAvailability
import dev.saketanand.setwise.domain.ai.ModelDownloader
import dev.saketanand.setwise.domain.ai.OnDeviceModel
import dev.saketanand.setwise.domain.health.HealthSwitches
import dev.saketanand.setwise.domain.model.Backup
import dev.saketanand.setwise.domain.model.BackupException
import dev.saketanand.setwise.domain.model.BodyRules
import dev.saketanand.setwise.domain.model.WeeklySummaryRules
import dev.saketanand.setwise.domain.repository.BackupRepository
import dev.saketanand.setwise.domain.repository.BodyRepository
import dev.saketanand.setwise.domain.repository.UserSettingsRepository
import dev.saketanand.setwise.ui.toggled
import dev.saketanand.setwise.util.DateProvider
import dev.saketanand.setwise.util.parseWeight
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Screen: [SettingsScreenRoot]. Shows and edits what onboarding asked (all optional). */
@Suppress("LongParameterList") // one dependency per section of the screen
class SettingsViewModel(
    private val userSettings: UserSettingsRepository,
    private val model: OnDeviceModel,
    private val downloader: ModelDownloader,
    private val dateProvider: DateProvider,
    bodyRepository: BodyRepository,
    private val healthSwitches: HealthSwitches,
    private val backupRepository: BackupRepository,
    /** Outlives the screen: a backup started is finished, or it would leave an empty file behind. */
    private val writeScope: CoroutineScope,
) : ViewModel() {

    private val eventChannel = Channel<SettingsEvent>(Channel.BUFFERED)
    val events: Flow<SettingsEvent> = eventChannel.receiveAsFlow()

    private val editor = MutableStateFlow<SettingsEditor?>(null)
    private val backup = MutableStateFlow<BackupUi>(BackupUi.Idle)

    /** Read and checked, waiting for the user's yes. */
    private var backupToRestore: Backup? = null
    private val availability = MutableStateFlow<ModelAvailability?>(null)
    private val ai = combine(availability, downloader.state) { availability, download -> AiStatusUi(availability, download) }

    val state: StateFlow<SettingsUiState> = combine(
        userSettings.settings,
        editor,
        ai,
        bodyRepository.observeMeasurements(),
        healthSwitches.state,
    ) { settings, editor, ai, body, health ->
        val today = dateProvider.now().atZone(dateProvider.zone).toLocalDate()
        SettingsUiState(
            isLoading = false,
            name = settings.name,
            age = settings.ageOn(today),
            sex = settings.sex,
            heightCm = settings.heightCm,
            bmr = BodyRules.bmr(body, settings, today),
            bodyFatPercent = body.firstOrNull { it.bodyFatPercent != null }?.bodyFatPercent,
            bodyWeightKg = settings.bodyWeightKg,
            trainingDays = settings.trainingDays,
            noFixedTrainingDays = settings.noFixedTrainingDays,
            askAboutUnloggedDays = settings.askAboutUnloggedDays,
            restSecOverride = settings.restSecOverride,
            restSound = settings.restSound,
            restVibrate = settings.restVibrate,
            workoutNotification = settings.workoutNotification,
            isWeeklySummaryClosed = settings.weeklySummaryDismissedWeek != null &&
                settings.weeklySummaryDismissedWeek == WeeklySummaryRules.lastWeekStart(dateProvider.now().atZone(dateProvider.zone).toLocalDate()),
            editor = editor,
            ai = ai,
            health = HealthUi(
                availability = health?.availability,
                active = health?.active.orEmpty(),
                blocked = health?.blocked.orEmpty(),
                isProfileIncomplete = settings.ageOn(today) == null || settings.sex == null || settings.bodyWeightKg == null,
            ),
        )
    }
        .combine(backup) { settings, backup -> settings.copy(backup = backup) }
        .catch { e ->
            Log.e(TAG, "Loading settings failed", e)
            emit(SettingsUiState(isLoading = false))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun onAction(action: SettingsAction) {
        when (action) {
            SettingsAction.OnDefaultRestClick -> editor.value = SettingsEditor.DefaultRest
            is SettingsAction.OnSaveDefaultRest -> {
                editor.value = null
                save { userSettings.setRestSecOverride(action.seconds) }
            }
            is SettingsAction.OnRestSoundChange -> save { userSettings.setRestSound(action.on) }
            is SettingsAction.OnRestVibrateChange -> save { userSettings.setRestVibrate(action.on) }
            is SettingsAction.OnWorkoutNotificationChange -> save { userSettings.setWorkoutNotification(action.on) }
            SettingsAction.OnNameClick -> editor.value = SettingsEditor.Name
            is SettingsAction.OnSaveName -> {
                editor.value = null
                save { userSettings.setName(action.text) }
            }
            SettingsAction.OnAgeClick -> editor.value = SettingsEditor.Age()
            is SettingsAction.OnSaveAge -> saveChecked(SettingsEditor.Age(isInvalid = true)) {
                action.text.trim().toIntOrNull()?.let { userSettings.setAge(it, today()) } ?: false
            }
            SettingsAction.OnSexClick -> editor.value = SettingsEditor.SexChoice
            is SettingsAction.OnSaveSex -> {
                editor.value = null
                save { userSettings.setSex(action.sex) }
            }
            SettingsAction.OnHeightClick -> editor.value = SettingsEditor.Height()
            is SettingsAction.OnSaveHeight -> saveChecked(SettingsEditor.Height(isInvalid = true)) {
                parseWeight(action.text)?.let { userSettings.setHeightCm(it) } ?: false
            }
            is SettingsAction.OnRemoveProfileValue -> {
                editor.value = null
                save {
                    when (action.editor) {
                        SettingsEditor.Name -> userSettings.setName(null)
                        is SettingsEditor.Age -> userSettings.setAge(null, today())
                        is SettingsEditor.Height -> userSettings.setHeightCm(null)
                        SettingsEditor.SexChoice -> userSettings.setSex(null)
                        else -> Unit
                    }
                }
            }
            SettingsAction.OnBodyCompositionClick, SettingsAction.OnImportClick, SettingsAction.OnOpenHealthConnect,
            SettingsAction.OnExportBackupClick, SettingsAction.OnRestoreBackupClick,
            -> Unit
            is SettingsAction.OnBackupFileCreated -> runBackup(BackupUi.Saving) { BackupUi.Saved(backupRepository.export(action.uri)) }
            is SettingsAction.OnBackupFileChosen -> runBackup(BackupUi.Reading) {
                val read = backupRepository.read(action.uri)
                backupToRestore = read
                BackupUi.ConfirmRestore(read.summary)
            }
            SettingsAction.OnConfirmRestore -> {
                val chosen = backupToRestore ?: return
                backupToRestore = null
                runBackup(BackupUi.Restoring) {
                    healthSwitches.whileHistoryIsReplaced { backupRepository.restore(chosen) }
                    BackupUi.Restored(chosen.summary)
                }
            }
            SettingsAction.OnBackupMessageDismiss -> if (!backup.value.isBusy) {
                backupToRestore = null
                backup.value = BackupUi.Idle
            }
            SettingsAction.OnShowWeeklySummary -> viewModelScope.launch { userSettings.setWeeklySummaryDismissed(null) }
            SettingsAction.OnBodyWeightClick -> editor.value = SettingsEditor.BodyWeight()
            is SettingsAction.OnSaveBodyWeight -> saveBodyWeight(action.text)
            SettingsAction.OnRemoveBodyWeight -> {
                editor.value = null
                save { userSettings.setBodyWeightKg(null) }
            }

            SettingsAction.OnTrainingDaysClick -> editor.value =
                SettingsEditor.TrainingDays(state.value.trainingDays.toImmutableSet(), state.value.noFixedTrainingDays)
            is SettingsAction.OnDayToggle -> editor.update { current ->
                (current as? SettingsEditor.TrainingDays)?.let {
                    it.copy(selected = it.selected.toggled(action.day), noFixedDays = false)
                } ?: current
            }
            SettingsAction.OnNoFixedDaysToggle -> editor.update { current ->
                (current as? SettingsEditor.TrainingDays)?.let {
                    it.copy(selected = persistentSetOf(), noFixedDays = !it.noFixedDays)
                } ?: current
            }
            SettingsAction.OnSaveTrainingDays -> {
                val days = editor.value as? SettingsEditor.TrainingDays ?: return
                editor.value = null
                save { userSettings.setTrainingDays(days.selected, noFixedDays = days.noFixedDays) }
            }

            is SettingsAction.OnAskAboutUnloggedDaysChange -> save { userSettings.setAskAboutUnloggedDays(action.ask) }

            SettingsAction.OnDownloadModelClick -> if (state.value.ai.canDownload) downloader.start()
            SettingsAction.OnScreenResumed -> {
                refreshModel()
                save { healthSwitches.check() }
            }

            is SettingsAction.OnHealthSwitch -> save {
                if (!action.on) {
                    healthSwitches.turnOff(action.feature)
                } else if (!healthSwitches.turnOn(action.feature)) {
                    eventChannel.send(SettingsEvent.AskForHealthPermissions(action.feature, healthSwitches.permissionsFor(action.feature)))
                }
            }
            is SettingsAction.OnHealthPermissionsAnswered -> save {
                if (!healthSwitches.turnOn(action.feature)) editor.value = SettingsEditor.HealthNotAllowed(action.feature)
            }

            SettingsAction.OnDismissEditor -> editor.value = null
        }
    }

    init {
        refreshModel()
        // When the download ends, AICore's answer changes (Ready, or still Downloadable).
        viewModelScope.launch {
            downloader.state.collect { if (it is DownloadState.Done || it is DownloadState.Failed) refreshModel() }
        }
    }

    private fun refreshModel() {
        viewModelScope.launch {
            availability.value = runCatching { model.availability() }.getOrDefault(ModelAvailability.Unavailable)
        }
    }

    private fun saveBodyWeight(text: String) {
        val kg = parseWeight(text)
        if (kg == null) {
            editor.value = SettingsEditor.BodyWeight(isInvalid = true)
            return
        }
        viewModelScope.launch {
            val saved = runCatching { userSettings.setBodyWeightKg(kg) }.getOrDefault(false)
            editor.value = if (saved) null else SettingsEditor.BodyWeight(isInvalid = true)
        }
    }

    private fun today() = dateProvider.now().atZone(dateProvider.zone).toLocalDate()

    /** Saves with [block] (false: implausible); closes the dialog, or keeps it open as [invalid]. */
    private fun saveChecked(invalid: SettingsEditor, block: suspend () -> Boolean) {
        viewModelScope.launch {
            val saved = runCatching { block() }.getOrDefault(false)
            editor.value = if (saved) null else invalid
        }
    }

    /** One at a time: shows [busy] until [block] ends, then its result or what went wrong. */
    private fun runBackup(busy: BackupUi, block: suspend () -> BackupUi) {
        if (backup.value.isBusy) return
        backup.value = busy
        val result = writeScope.async {
            try {
                block()
            } catch (e: BackupException) {
                Log.e(TAG, "Backup failed", e)
                BackupUi.Failed(e.problem)
            }
        }
        viewModelScope.launch { backup.value = result.await() }
    }

    private fun save(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { e -> Log.e(TAG, "Saving a setting failed", e) }
        }
    }

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
