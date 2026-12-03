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
    const val THRESHOLD = "threshold"
    const val VERBOSE = "verbose"

    fun get(c: Context): SharedPreferences = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    fun shake(c: Context) = get(c).getBoolean(SHAKE, true)
    fun threshold(c: Context) = get(c).getInt(THRESHOLD, 18)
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
