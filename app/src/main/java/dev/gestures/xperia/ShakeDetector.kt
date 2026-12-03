package dev.gestures.xperia

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Detects a "double shake / chop-chop": several strong acceleration peaks in a short window.
 *
 * Works on sensor timestamps, not wall-clock time, so it gives the same result whether
 * events arrive one by one (screen on) or as a batch every ~second (screen off).
 * No allocations per event.
 */
class ShakeDetector(private val onShake: () -> Unit) : SensorEventListener {
    /** Deviation from 1 g (m/s²) that counts as a peak. */
    var threshold = 22f
    var verbose = false

    private val peaks = LongArray(PEAKS_NEEDED)
    private var peakCount = 0
    private var above = false
    private var lastPeakNs = 0L
    private var cooldownUntilNs = 0L

    fun reset() {
        peakCount = 0
        above = false
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp
        if (t < cooldownUntilNs) return
        val x = e.values[0]
        val y = e.values[1]
        val z = e.values[2]
        val dev = abs(sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH)

        if (dev > threshold) {
            if (!above && t - lastPeakNs > MIN_GAP_NS) {
                lastPeakNs = t
                addPeak(t, dev)
            }
            above = true
        } else if (dev < threshold * 0.5f) {
            above = false
        }
    }

    private fun addPeak(t: Long, dev: Float) {
        // Drop peaks that fell out of the window.
        var kept = 0
        for (i in 0 until peakCount) {
            if (t - peaks[i] <= WINDOW_NS) peaks[kept++] = peaks[i]
        }
        peakCount = kept
        if (peakCount < peaks.size) peaks[peakCount++] = t
        if (verbose) Diag.log("shake: peak %.1f m/s² (%d/%d)".format(dev, peakCount, PEAKS_NEEDED))

        if (peakCount >= PEAKS_NEEDED) {
            peakCount = 0
            cooldownUntilNs = t + COOLDOWN_NS
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        const val PEAKS_NEEDED = 4            // two chops ≈ four sharp peaks
        const val WINDOW_NS = 900_000_000L    // all within 0.9 s
        const val MIN_GAP_NS = 80_000_000L
        const val COOLDOWN_NS = 1_500_000_000L
    }
}
