package com.sadr.musicplayer

import android.app.Application
import android.os.Process
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

/**
 * Persists an uncaught startup/runtime exception so a later launch can show
 * a shareable diagnostic report instead of losing the only useful evidence.
 */
class NovaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val preferences = getSharedPreferences("nova_ai_diagnostics", MODE_PRIVATE)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            val trace = StringWriter().also { writer ->
                failure.printStackTrace(PrintWriter(writer))
            }.toString()
            val phase = preferences.getString("startup_phase", "unknown") ?: "unknown"
            val report = buildString {
                appendLine("Nova AI crash report")
                appendLine("Phase: $phase")
                appendLine("Thread: ${thread.name}")
                appendLine("Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
                appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                appendLine()
                append(trace.takeLast(16_000))
            }
            // commit() is intentional: the process is about to terminate.
            preferences.edit().putString("last_crash_report", report).commit()
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, failure)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
        preferences.edit().putString("startup_phase", "application_ready").apply()
    }
}
