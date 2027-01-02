package dev.saketanand.setwise.domain.repository

import dev.saketanand.setwise.domain.model.Backup
import dev.saketanand.setwise.domain.model.BackupException
import dev.saketanand.setwise.domain.model.BackupSummary

/**
 * Everything the user logged and set, in one file they keep: to move to another phone, or to get it
 * back after a reinstall. Each call throws [BackupException] when it can't be done.
 */
interface BackupRepository {

    /** Writes a backup to [uri], the file the user chose. */
    suspend fun export(uri: String): BackupSummary

    /** Reads and checks the file at [uri]; changes nothing. */
    suspend fun read(uri: String): Backup

    /** Replaces everything on the phone with [backup]: all of it, or (if anything fails) none of it. */
    suspend fun restore(backup: Backup)
}
