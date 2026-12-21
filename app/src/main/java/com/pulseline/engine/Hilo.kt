package com.pulseline.engine

import android.content.Context
import android.content.Intent

/**
 * Whether the Hilo (formerly Aktiia) app is installed. Its package name isn't known for certain,
 * so this looks through launchable apps for one named Hilo or Aktiia. The manifest's <queries>
 * entry lets Pulseline see launchable apps.
 */
object Hilo {
    fun installed(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, 0).any { ri ->
            val pkg = ri.activityInfo.packageName.lowercase()
            val label = ri.loadLabel(pm).toString().trim().lowercase()
            pkg != context.packageName &&
                ("aktiia" in pkg || ".hilo" in pkg || label == "hilo" || label.startsWith("hilo ") || "aktiia" in label)
        }
    }.getOrDefault(true) // if the check fails, keep the Hilo advice rather than hide it
}
