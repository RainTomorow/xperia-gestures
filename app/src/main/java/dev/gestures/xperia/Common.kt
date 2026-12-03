package dev.gestures.xperia

import android.content.Context
import android.content.SharedPreferences
import android.os.VibrationEffect
import android.os.VibratorManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Prefs {
    const val SHAKE = "shake"
    const val THRESHOLD = "chop_force_v2"
    const val VERBOSE = "verbose"
    const val LAST_CRASH = "last_crash"

    fun get(c: Context): SharedPreferences = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    fun shake(c: Context) = get(c).getBoolean(SHAKE, true)
    fun threshold(c: Context) = get(c).getInt(THRESHOLD, 12)
    fun verbose(c: Context) = get(c).getBoolean(VERBOSE, false)
}

/** Tiny in-memory log shown in the app, so we can see what the service is doing. */
object Diag {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun log(msg: String) {
        if (lines.size >= 100) lines.removeFirst()
        lines.addLast(fmt.format(Date()) + "  " + msg)
    }

    @Synchronized
    fun dump(): String = if (lines.isEmpty()) "(empty)" else lines.reversed().joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()

    private var crashHandlerInstalled = false

    /** Saves the stack trace of a crash so the app can show it on the next start. */
    @Synchronized
    fun installCrashHandler(c: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val app = c.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val trace = android.util.Log.getStackTraceString(e).take(1500)
                Prefs.get(app).edit()
                    .putString(Prefs.LAST_CRASH, fmt.format(Date()) + "\n" + trace).commit()
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
    }
}

object Actions {
    fun buzz(c: Context, ms: Long) {
        try {
            val v = c.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }
}
