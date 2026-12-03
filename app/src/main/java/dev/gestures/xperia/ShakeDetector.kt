package dev.gestures.xperia

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Motorola-style "chop chop": two hatchet-like chops in quick succession.
 *
 * Peaks: the force (deviation from 1 g) rises above the threshold; the detector re-arms
 * as soon as the force drops below half the threshold (it always does for an instant when
 * the motion reverses between chops).
 * Chops: all peaks within 220 ms of a chop's first peak belong to that chop (swing + stop).
 * Gesture: a second chop starting 220–900 ms after the first, where the first chop came
 * after a calm moment. The calm rule keeps walking/running from toggling the torch.
 *
 * Uses sensor timestamps, so batched delivery (screen off) gives identical results.
 * No allocations per event.
 */
class ShakeDetector(private val onChop: () -> Unit) : SensorEventListener {
    /** Deviation from 1 g (m/s²) a chop must reach. */
    var threshold = 16f
    var verbose = false

    private var armed = true
    private var lastPeakNs = 0L
    private var chopStartNs = 0L
    private var firstChopNs = 0L       // start of a candidate first chop (0 = none)
    private var cooldownUntilNs = 0L

    fun reset() {
        armed = true
        lastPeakNs = 0L
        chopStartNs = 0L
        firstChopNs = 0L
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp
        if (t < cooldownUntilNs) return
        val x = e.values[0]
        val y = e.values[1]
        val z = e.values[2]
        val dev = abs(sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH)

        if (armed) {
            if (dev > threshold) {
                armed = false
                onPeak(t, dev)
            }
        } else if (dev < threshold * 0.5f) {
            armed = true
        }
    }

    private fun onPeak(t: Long, dev: Float) {
        val prevPeak = lastPeakNs
        lastPeakNs = t
        if (chopStartNs != 0L && t - chopStartNs < CHOP_LEN_NS) return  // same chop

        // A new chop starts here.
        chopStartNs = t
        val first = firstChopNs
        if (first != 0L && t - first <= MAX_PAIR_NS) {
            if (verbose) Diag.log("chop: 2nd (%.0f m/s²) → torch".format(dev))
            firstChopNs = 0L
            cooldownUntilNs = t + COOLDOWN_NS
            onChop()
            return
        }
        val calm = prevPeak == 0L || t - prevPeak >= CALM_NS
        firstChopNs = if (calm) t else 0L
        if (verbose) Diag.log("chop: %s (%.0f m/s²)".format(if (calm) "1st" else "ignored, not calm before", dev))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        const val CHOP_LEN_NS = 220_000_000L
        const val MAX_PAIR_NS = 900_000_000L
        const val CALM_NS = 350_000_000L
        const val COOLDOWN_NS = 1_200_000_000L
    }
}
