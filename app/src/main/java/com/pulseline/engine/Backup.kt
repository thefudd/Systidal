package com.pulseline.engine

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import android.provider.MediaStore
import com.pulseline.data.Export
import java.time.LocalDate

/**
 * Weekly light copy of your data to Downloads/Systidal as "systidal-auto-YYYY-MM-DD.zip":
 * every reading and measurement, but not the Bluetooth capture or the waveforms of unpaired
 * recordings, so backups stay small as the history grows.
 * Only the newest [KEEP] automatic backups are kept; downloads you make yourself are never touched.
 *
 * Before 1.26 the app was called Pulseline and saved to Downloads/Pulseline as "pulseline-…".
 * Those files are still counted, pruned and deleted along with the new ones.
 */
object Backup {
    private const val PREFIX = "systidal-auto-"
    private const val OLD_PREFIX = "pulseline-auto-"
    private const val KEEP = 2
    private const val EVERY_SEC = 7 * 24 * 3600L

    suspend fun runIfDue(context: Context, engine: Engine) {
        val store = engine.store
        val now = System.currentTimeMillis() / 1000
        if (now - store.lastBackupSec < EVERY_SEC) return
        if (store.isEmpty()) return // an empty backup would push out one that has data
        runNow(context, engine)
    }

    suspend fun runNow(context: Context, engine: Engine): String {
        val store = engine.store
        store.rawLog.flush()
        val snap = engine.snapshot()
        val file = Export.build(context, store, snap.recordings, snap.pairs, snap.activity, snap.model, snap.sleep, snap.nights, full = false)
        val where = Export.saveToDownloads(context, file, "$PREFIX${LocalDate.now()}.zip")
        file.delete()
        store.lastBackupSec = System.currentTimeMillis() / 1000
        prune(context)
        engine.log("Weekly backup saved to $where")
        return where
    }

    /**
     * Backups and downloads in Downloads/Systidal, and in Downloads/Pulseline from before the rename.
     * Android only shows files this app saved since it was installed.
     */
    fun saved(context: Context): List<Uri> {
        val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val found = mutableListOf<Uri>()
        val path = MediaStore.MediaColumns.RELATIVE_PATH
        val name = MediaStore.MediaColumns.DISPLAY_NAME
        context.contentResolver.query(
            uri, arrayOf(BaseColumns._ID),
            "($path LIKE ? AND $name LIKE ?) OR ($path LIKE ? AND $name LIKE ?)",
            arrayOf("Download/Systidal%", "systidal-%", "Download/Pulseline%", "pulseline-%"), null,
        )?.use { c -> while (c.moveToNext()) found += ContentUris.withAppendedId(uri, c.getLong(0)) }
        return found
    }

    /** Deletes every file in [saved]. Returns how many couldn't be deleted. */
    fun deleteSaved(context: Context): Int = saved(context).count { file ->
        try { context.contentResolver.delete(file, null, null) == 0 } catch (_: Exception) { true }
    }

    /** Deletes older automatic backups that this app created, keeping the newest few. */
    private fun prune(context: Context) {
        val resolver = context.contentResolver
        val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val found = mutableListOf<Pair<Long, String>>()
        val name = MediaStore.MediaColumns.DISPLAY_NAME
        resolver.query(
            uri, arrayOf(BaseColumns._ID, name),
            "$name LIKE ? OR $name LIKE ?", arrayOf("$PREFIX%", "$OLD_PREFIX%"), null,
        )?.use { c ->
            while (c.moveToNext()) found += c.getLong(0) to c.getString(1)
        }
        toPrune(found).forEach { id ->
            try { resolver.delete(ContentUris.withAppendedId(uri, id), null, null) } catch (_: Exception) {}
        }
    }

    /**
     * Which automatic backups to delete, given (id, file name): all but the newest [KEEP], by the
     * date in the name, so old "pulseline-auto-" and new "systidal-auto-" backups are compared fairly.
     */
    fun toPrune(found: List<Pair<Long, String>>): List<Long> =
        found.sortedByDescending { it.second.substringAfter("-auto-") }.drop(KEEP).map { it.first }
}
