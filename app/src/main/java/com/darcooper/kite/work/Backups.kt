package com.darcooper.kite.work

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.darcooper.kite.data.Net
import com.darcooper.kite.data.Backup
import com.darcooper.kite.data.BackupPlace
import com.darcooper.kite.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keeps a backup up to date in a file the user chose once, on the phone or in a cloud drive. */
object Backups {
    const val WORK = "kite-backup"

    /** Two savers at once could each write half. */
    private val one = Mutex()

    /** A file in a cloud drive can take a moment to show what was just written to it. */
    private val WAITS = listOf(0L, 2_000L, 6_000L)

    /**
     * Makes [uri] the place of the backup and saves to it. When the file already holds a backup with things this phone
     * does not have, nothing is written and its text is returned, to be restored first. Throws with a reason fit to show.
     */
    suspend fun choose(ctx: Context, uri: Uri, nowMs: Long = System.currentTimeMillis()): String? = withContext(Dispatchers.IO) {
        val store = Store(ctx.filesDir)
        val old = runCatching { read(ctx, uri) }.getOrElse {
            // It may hold the only copy of an older log. Only a file known to be empty is a new one.
            check(ask(ctx, uri, OpenableColumns.SIZE) == "0") { "That file could not be read, so it was left alone (${Net.words(it)}). Try again, or choose a new name for the backup." }
            null
        }
        if (!old.isNullOrBlank()) {
            val b = runCatching { store.parseBackup(old) }.getOrNull()?.takeIf { it.exportedAtMs > 0 }
                ?: error("That file holds something else, so it was left alone. Choose a new name for the backup.")
            if (store.lacks(b)) return@withContext old
        }
        ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        store.saveBackupPlace(BackupPlace(uri.toString(), nameOf(ctx, uri)))
        save(ctx, nowMs, force = true)
        null
    }

    /** Forgets the place. The file stays where it is. */
    fun stop(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
        Store(ctx.filesDir).dropBackupPlace()
    }

    /** Saves in the background if something has changed. Call when the app leaves the screen. */
    fun queue(ctx: Context) {
        if (Store(ctx.filesDir).loadBackupPlace() == null) return
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<BackupWorker>().build())
    }

    /**
     * Writes the backup if anything has changed since the last one, and reads it back. Returns how it stands, or null
     * when no place has been chosen. A phone that has suddenly lost most of its sessions, kites or spots does not
     * overwrite the good copy, unless [force] says so.
     */
    suspend fun save(ctx: Context, nowMs: Long = System.currentTimeMillis(), force: Boolean = false, waits: List<Long> = WAITS): BackupPlace? =
        withContext(Dispatchers.IO) {
            one.withLock {
                val store = Store(ctx.filesDir)
                if (store.loadBackupPlace() == null) return@withLock null
                // Read this first: it is what finds a damaged file, and that puts the backup on hold.
                val now = store.backup(0)
                val at = store.loadBackupPlace() ?: return@withLock null
                val print = now.hashCode()
                // On hold with nothing lost: what the phone went back to is what the backup holds.
                if (!force && at.error == null && print == at.print) return@withLock at.copy(held = false).also { if (at.held) store.saveBackupPlace(it) }
                val counts = listOf(now.sessions.size, now.kites.size, now.userSpots.size)
                val lost = listOf("sessions", "kites", "spots").indices.firstOrNull { i -> (at.counts.getOrNull(i) ?: 0).let { it >= 3 && counts[i] * 2 < it } }
                val after = if (at.held && !force) {
                    at.copy(error = "Not saved: Kite could not read a file on this phone and went back to an older copy. The backup still holds what was there before. Restore it to bring that back, or tap Save now to replace it.")
                } else if (lost != null && !force) {
                    val what = listOf("sessions", "kites", "spots")[lost]
                    at.copy(error = "Not saved: the backup holds ${at.counts[lost]} $what and this phone only ${counts[lost]}. Restore it to bring them back, or tap Save now to replace it.")
                } else runCatching {
                    val uri = Uri.parse(at.uri)
                    // "t": empty the file first, or a shorter backup leaves the end of the longer one behind it.
                    (ctx.contentResolver.openOutputStream(uri, "wt") ?: error("the file could not be opened")).use { it.write(store.exportBackup(nowMs).toByteArray()) }
                    check(waits.any { ms -> delay(ms); holds(ctx, uri, store, now) }) { "it did not read back as it was written" }
                }.fold(
                    { at.copy(savedAtMs = nowMs, print = print, counts = counts, error = null, held = false) },
                    {
                        at.copy(error = if (it is java.io.FileNotFoundException || it is SecurityException)
                            "Not saved: ${at.name} is no longer there, or no longer open to Kite. Tap Stop, then choose a place again."
                        else "Not saved: ${Net.words(it).trimEnd('.')}.")
                    },
                )
                // Stopped while this was running: leave it stopped.
                if (store.loadBackupPlace()?.uri == at.uri) store.saveBackupPlace(after)
                after
            }
        }

    private fun holds(ctx: Context, uri: Uri, store: Store, b: Backup): Boolean =
        runCatching { store.parseBackup(read(ctx, uri)).copy(exportedAtMs = 0) == b }.getOrDefault(false)

    private fun read(ctx: Context, uri: Uri): String =
        (ctx.contentResolver.openInputStream(uri) ?: error("the file could not be opened")).use { it.readBytes().decodeToString() }

    private fun nameOf(ctx: Context, uri: Uri): String = ask(ctx, uri, OpenableColumns.DISPLAY_NAME) ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')

    /** What the place that holds the file says about it, or null when it does not say. */
    private fun ask(ctx: Context, uri: Uri, column: String): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
}

class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        if (Backups.save(applicationContext)?.error != null && runAttemptCount < 4) Result.retry() else Result.success()
}
