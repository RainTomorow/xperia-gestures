package dev.gestures.xperia

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import kotlin.math.sqrt

/**
 * Motorola-style "chop chop": two hatchet-like chops in quick succession.
 *
 * Peaks: the hand's acceleration (gravity removed) rises above the threshold; the detector re-arms
 * as soon as the force drops below half the threshold (it always does for an instant when
 * the motion reverses between chops).
 * Chops: all peaks within 220 ms of a chop's first peak belong to that chop (swing + stop).
 * Gesture: a second chop starting 220–1000 ms after the first, where the first chop came
 * after a calm moment. The calm rule keeps walking/running from toggling the torch.
 *
 * Uses sensor timestamps, so batched delivery (screen off) gives identical results.
 * No allocations per event.
 */
class ShakeDetector(private val onChop: () -> Unit) : SensorEventListener {
    /** Hand acceleration (gravity removed, m/s²) a chop must reach. */
    var threshold = 12f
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
        lastNs = 0L
    }

    // Slowly-tracking gravity estimate; subtracting it leaves just the hand's motion,
    // whatever direction the chop goes.
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var lastNs = 0L

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp
        val x = e.values[0]
        val y = e.values[1]
        val z = e.values[2]
        if (lastNs == 0L || t - lastNs > RESTART_GAP_NS) {
            gx = x; gy = y; gz = z
            lastNs = t
            return
        }
        val dt = (t - lastNs) * 1e-9f
        lastNs = t
        val k = dt / (GRAVITY_TAU_S + dt)
        gx += k * (x - gx)
        gy += k * (y - gy)
        gz += k * (z - gz)
        val lx = x - gx
        val ly = y - gy
        val lz = z - gz
        val dev = sqrt(lx * lx + ly * ly + lz * lz)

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
        // Right after a toggle: keep tracking movement (so "calm" stays honest) but don't act.
        if (t < cooldownUntilNs) return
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
        const val MAX_PAIR_NS = 1_000_000_000L
        const val CALM_NS = 400_000_000L
        const val COOLDOWN_NS = 1_200_000_000L
        const val GRAVITY_TAU_S = 0.4f
        const val RESTART_GAP_NS = 300_000_000L
    }
}
