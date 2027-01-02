package dev.saketanand.setwise.domain.model

import java.time.Instant

/** A backup file that was read and checked: it can be restored. */
interface Backup {
    val summary: BackupSummary
}

/** What a backup holds: shown after saving one, and before restoring one. */
data class BackupSummary(
    val exportedAt: Instant,
    val workouts: Int,
    val templates: Int,
    val customExercises: Int,
    val bodyChecks: Int,
    /** A workout was running: it isn't in the backup (only finished ones are). */
    val leftOutRunningWorkout: Boolean = false,
)

/** Why a backup couldn't be saved or restored. Nothing on the phone was changed. */
enum class BackupProblem {
    CantWrite,
    CantRead,
    NotABackup,

    /** Made by a newer version of the app, in a format this one doesn't know. */
    NewerApp,

    /** A backup, but incomplete or changed. */
    Damaged,
    WorkoutRunning,
    RestoreFailed,
}

class BackupException(val problem: BackupProblem, cause: Throwable? = null) : Exception("Backup: $problem", cause)
