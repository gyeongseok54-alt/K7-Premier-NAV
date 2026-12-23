package com.example.arianav

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Application-level crash reporter and startup guard.
 *
 * - Any uncaught Java exception is written to `filesDir/last_crash.txt` and
 *   `getExternalFilesDir(null)/last_crash.txt` before the process ends, so the next
 *   launch can show the real stack trace (selectable/copyable) instead of dying silently.
 * - A "startup pending" flag is set before the map engine initializes and cleared once the
 *   first map style has loaded. If the previous run ended before that (including native
 *   crashes that Java cannot catch), the next launch starts in Safe Mode automatically:
 *   the map engine is skipped so the app opens instead of looping on a crash.
 */
class AriaApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                saveCrash(this, thread, throwable)
            } catch (_: Throwable) {
            }
            try {
                if (previous != null) {
                    previous.uncaughtException(thread, throwable)
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            } catch (_: Throwable) {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    companion object {
        const val CRASH_FILE_NAME = "last_crash.txt"
        private const val RUNTIME_PREFS = "aria_nav_runtime"
        private const val KEY_SAFE_MODE = "safe_mode"
        private const val KEY_STARTUP_PENDING = "startup_pending"

        private fun runtimePrefs(context: Context) =
            context.applicationContext.getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)

        fun isSafeMode(context: Context): Boolean = try {
            runtimePrefs(context).getBoolean(KEY_SAFE_MODE, false)
        } catch (_: Throwable) {
            false
        }

        fun setSafeMode(context: Context, enabled: Boolean) {
            try {
                runtimePrefs(context).edit().putBoolean(KEY_SAFE_MODE, enabled).apply()
            } catch (_: Throwable) {
            }
        }

        /**
         * Call at the very start of the main activity. Returns true when the previous launch
         * never finished startup (crash or native abort), meaning Safe Mode should be used.
         */
        fun beginStartup(context: Context): Boolean {
            return try {
                val prefs = runtimePrefs(context)
                val previousPending = prefs.getBoolean(KEY_STARTUP_PENDING, false)
                prefs.edit().putBoolean(KEY_STARTUP_PENDING, true).apply()
                previousPending
            } catch (_: Throwable) {
                false
            }
        }

        fun markStartupComplete(context: Context) {
            try {
                runtimePrefs(context).edit().putBoolean(KEY_STARTUP_PENDING, false).apply()
            } catch (_: Throwable) {
            }
        }

        private fun crashFiles(context: Context): List<File> = listOfNotNull(
            File(context.filesDir, CRASH_FILE_NAME),
            context.getExternalFilesDir(null)?.let { File(it, CRASH_FILE_NAME) }
        )

        fun hasCrashReport(context: Context): Boolean =
            crashFiles(context).any { it.exists() && it.length() > 0 }

        fun readCrashReport(context: Context): String? {
            for (file in crashFiles(context)) {
                try {
                    if (file.exists() && file.length() > 0) {
                        return file.readText().take(MAX_REPORT_CHARS)
                    }
                } catch (_: Throwable) {
                }
            }
            return null
        }

        fun clearCrashReport(context: Context) {
            crashFiles(context).forEach { file ->
                try {
                    if (file.exists()) file.delete()
                } catch (_: Throwable) {
                }
            }
        }

        /** Saves a non-fatal startup error so the user can still see and copy it later. */
        fun recordStartupError(context: Context, throwable: Throwable, note: String? = null) {
            try {
                saveCrash(context, Thread.currentThread(), throwable, note)
            } catch (_: Throwable) {
            }
        }

        private fun saveCrash(context: Context, thread: Thread, throwable: Throwable, note: String? = null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val text = buildString {
                appendLine("AriaNav crash report")
                appendLine("time: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA).format(Date()))
                appendLine(
                    "device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} " +
                        "(API ${Build.VERSION.SDK_INT}, ${Build.SUPPORTED_ABIS.joinToString(",")})"
                )
                appendLine("app: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("thread: ${thread.name}")
                if (!note.isNullOrBlank()) appendLine("note: $note")
                appendLine("---")
                append(sw.toString())
            }.take(MAX_REPORT_CHARS * 2)
            for (file in crashFiles(context)) {
                try {
                    file.parentFile?.mkdirs()
                    file.writeText(text)
                } catch (_: Throwable) {
                }
            }
        }

        private const val MAX_REPORT_CHARS = 12_000
    }
}
