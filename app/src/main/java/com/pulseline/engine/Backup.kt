package com.pulseline.engine

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import android.provider.MediaStore
import com.pulseline.data.Export
import java.time.LocalDate

/**
 * Weekly light copy of your data to Downloads/Pulseline as "pulseline-auto-YYYY-MM-DD.zip":
 * every reading and measurement, but not the Bluetooth capture or the waveforms of unpaired
 * recordings, so backups stay small as the history grows.
 * Only the newest [KEEP] automatic backups are kept; downloads you make yourself are never touched.
 */
object Backup {
    private const val PREFIX = "pulseline-auto-"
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

    /** Backups and downloads in Downloads/Pulseline. Android only shows Pulseline files it saved since it was installed. */
    fun saved(context: Context): List<Uri> {
        val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val found = mutableListOf<Uri>()
        context.contentResolver.query(
            uri, arrayOf(BaseColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("Download/Pulseline%", "pulseline-%"), null,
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
        resolver.query(
            uri, arrayOf(BaseColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("$PREFIX%"), null,
        )?.use { c ->
            while (c.moveToNext()) found += c.getLong(0) to c.getString(1)
        }
        found.sortedByDescending { it.second }.drop(KEEP).forEach { (id, _) ->
            try { resolver.delete(ContentUris.withAppendedId(uri, id), null, null) } catch (_: Exception) {}
        }
    }
}
