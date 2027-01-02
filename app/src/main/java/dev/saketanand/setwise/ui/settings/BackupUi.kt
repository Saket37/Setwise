package dev.saketanand.setwise.ui.settings

import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.saketanand.setwise.R
import dev.saketanand.setwise.domain.model.BackupProblem
import dev.saketanand.setwise.domain.model.BackupSummary
import dev.saketanand.setwise.ui.currentLocale
import dev.saketanand.setwise.ui.designsystem.components.SetwiseConfirmDialog
import dev.saketanand.setwise.ui.designsystem.components.SetwiseMessageDialog
import dev.saketanand.setwise.ui.designsystem.components.SetwiseSettingsRow
import dev.saketanand.setwise.ui.designsystem.preview.PreviewScreens
import dev.saketanand.setwise.ui.designsystem.preview.SetwiseScreenPreview
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Saving or restoring a backup: what Settings shows of it. */
@Immutable
sealed interface BackupUi {
    data object Idle : BackupUi
    data object Saving : BackupUi
    data object Reading : BackupUi

    /** The file is fine: replace what's here with it? */
    data class ConfirmRestore(val summary: BackupSummary) : BackupUi
    data object Restoring : BackupUi

    data class Saved(val summary: BackupSummary) : BackupUi
    data class Restored(val summary: BackupSummary) : BackupUi
    data class Failed(val problem: BackupProblem) : BackupUi

    val isBusy: Boolean get() = this is Saving || this is Reading || this is Restoring
}

/** The system's file dialogs for a backup: where to save one, which one to restore. */
@Immutable
class BackupFilePickers(val chooseWhereToSave: () -> Unit, val chooseBackup: () -> Unit)

@Composable
internal fun rememberBackupFilePickers(today: () -> LocalDate, onAction: (SettingsAction) -> Unit): BackupFilePickers {
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)) { uri ->
        if (uri != null) onAction(SettingsAction.OnBackupFileCreated(uri.toString()))
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onAction(SettingsAction.OnBackupFileChosen(uri.toString()))
    }
    return BackupFilePickers(
        chooseWhereToSave = { create.launch("setwise-backup-${today()}.json") },
        // Some file providers (and downloads) know a .json file only as text or as plain bytes.
        chooseBackup = { open.launch(arrayOf(BACKUP_MIME_TYPE, "text/*", "application/octet-stream")) },
    )
}

@Composable
internal fun BackupRows(backup: BackupUi, onAction: (SettingsAction) -> Unit) {
    SetwiseSettingsRow(
        label = stringResource(R.string.backup_export),
        value = if (backup is BackupUi.Saving) stringResource(R.string.backup_saving) else "",
        supporting = stringResource(R.string.backup_export_detail),
        onClick = { onAction(SettingsAction.OnExportBackupClick) },
    )
    SetwiseSettingsRow(
        label = stringResource(R.string.backup_restore),
        value = if (backup is BackupUi.Reading) stringResource(R.string.backup_reading) else "",
        supporting = stringResource(R.string.backup_restore_detail),
        onClick = { onAction(SettingsAction.OnRestoreBackupClick) },
        showDivider = false,
    )
}

@Composable
internal fun BackupDialogs(backup: BackupUi, onAction: (SettingsAction) -> Unit) {
    val dismiss = { onAction(SettingsAction.OnBackupMessageDismiss) }
    when (backup) {
        BackupUi.Idle, BackupUi.Saving, BackupUi.Reading -> Unit
        is BackupUi.ConfirmRestore -> SetwiseConfirmDialog(
            title = stringResource(R.string.backup_restore_title),
            message = stringResource(R.string.backup_restore_message, savedOn(backup.summary.exportedAt), contents(backup.summary)),
            confirmText = stringResource(R.string.backup_replace),
            onConfirm = { onAction(SettingsAction.OnConfirmRestore) },
            onDismiss = dismiss,
            isDestructive = true,
        )
        // Can't be closed: leaving Settings now would stop it (and keep what was here).
        BackupUi.Restoring -> AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.backup_restoring), style = MaterialTheme.typography.bodyLarge)
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
        is BackupUi.Saved -> SetwiseMessageDialog(
            title = stringResource(R.string.backup_saved_title),
            message = listOfNotNull(
                stringResource(R.string.backup_saved_message, contents(backup.summary)),
                stringResource(R.string.backup_saved_without_running).takeIf { backup.summary.leftOutRunningWorkout },
            ).joinToString(" "),
            onDismiss = dismiss,
        )
        is BackupUi.Restored -> SetwiseMessageDialog(
            title = stringResource(R.string.backup_restored_title),
            message = stringResource(R.string.backup_restored_message, contents(backup.summary)),
            onDismiss = dismiss,
        )
        is BackupUi.Failed -> SetwiseMessageDialog(
            title = stringResource(if (backup.problem == BackupProblem.CantWrite) R.string.backup_not_saved_title else R.string.backup_not_restored_title),
            message = stringResource(backup.problem.messageRes()),
            onDismiss = dismiss,
        )
    }
}

/** "42 workouts, 3 templates, 5 body checks": what there is, of what matters to recognise it. */
@Composable
private fun contents(summary: BackupSummary): String = LocalResources.current.let { resources ->
    fun Resources.count(id: Int, count: Int) = getQuantityString(id, count, count)
    listOfNotNull(
        resources.count(R.plurals.backup_workouts, summary.workouts),
        resources.count(R.plurals.backup_templates, summary.templates).takeIf { summary.templates > 0 },
        resources.count(R.plurals.backup_custom_exercises, summary.customExercises).takeIf { summary.customExercises > 0 },
        resources.count(R.plurals.backup_body_checks, summary.bodyChecks).takeIf { summary.bodyChecks > 0 },
    ).joinToString(", ")
}

/** "2 Jan 2027, 18:30". */
@Composable
private fun savedOn(at: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(currentLocale()).format(at.atZone(ZoneId.systemDefault()))

private fun BackupProblem.messageRes() = when (this) {
    BackupProblem.CantWrite -> R.string.backup_problem_cant_write
    BackupProblem.CantRead -> R.string.backup_problem_cant_read
    BackupProblem.NotABackup -> R.string.backup_problem_not_a_backup
    BackupProblem.NewerApp -> R.string.backup_problem_newer_app
    BackupProblem.Damaged -> R.string.backup_problem_damaged
    BackupProblem.WorkoutRunning -> R.string.backup_problem_workout_running
    BackupProblem.RestoreFailed -> R.string.backup_problem_restore_failed
}

private const val BACKUP_MIME_TYPE = "application/json"

@PreviewScreens
@Composable
private fun ConfirmRestorePreview() = SetwiseScreenPreview {
    SettingsScreen(uiState = SampleSettingsState.copy(backup = BackupUi.ConfirmRestore(SampleBackupSummary)), onAction = {})
}

/** Previews and UI tests. */
internal val SampleBackupSummary = BackupSummary(
    exportedAt = Instant.parse("2026-10-09T18:30:00Z"), workouts = 42, templates = 3, customExercises = 1, bodyChecks = 5,
)
