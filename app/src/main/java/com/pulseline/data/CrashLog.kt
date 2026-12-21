package com.pulseline.data

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Saves a report whenever the app crashes, so problems during testing can be looked at later.
 * Reports go into the data download (crashes/). Only the newest [KEEP] are kept.
 */
object CrashLog {
    const val KEEP = 20
    private val nameFmt = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneId.systemDefault())
    private val timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

    /** Records crashes from any thread, then lets Android handle the crash as usual. */
    fun install(dir: File, appVersion: String, androidVersion: String) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Whatever goes wrong here mustn't stop Android from handling the crash.
            try { write(dir, appVersion, androidVersion, thread.name, error) } catch (_: Throwable) {}
            previous?.uncaughtException(thread, error)
        }
    }

    fun write(dir: File, appVersion: String, androidVersion: String, thread: String, error: Throwable, nowMs: Long = System.currentTimeMillis()): File {
        dir.mkdirs()
        val at = Instant.ofEpochMilli(nowMs)
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val f = File(dir, "crash-${nameFmt.format(at)}.txt")
        f.writeText(
            "Pulseline crash report\n" +
                "Time: ${timeFmt.format(at)}\n" +
                "Pulseline version: $appVersion\n" +
                "Android version: $androidVersion\n" +
                "Thread: $thread\n\n" + trace
        )
        (dir.listFiles { x -> x.name.startsWith("crash-") } ?: emptyArray()).sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() }
        return f
    }
}
