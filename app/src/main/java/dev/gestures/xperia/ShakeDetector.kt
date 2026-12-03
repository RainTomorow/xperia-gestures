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
 * One chop = one burst of strong acceleration (the swing and the sudden stop blur into one
 * burst). A gesture = exactly two bursts 250–800 ms apart, with a quiet moment before the
 * first one. The quiet rule is what keeps walking/running (a steady train of bursts) from
 * triggering it.
 *
 * Uses sensor timestamps, so batched delivery (screen off) gives identical results.
 * No allocations per event.
 */
class ShakeDetector(private val onChop: () -> Unit) : SensorEventListener {
    /** Deviation from 1 g (m/s²) a chop must reach. */
    var threshold = 18f
    var verbose = false

    private var lastActiveNs = 0L      // last sample that was still "inside" a burst
    private var lastBurstNs = 0L       // start of the previous burst
    private var firstChopNs = 0L       // start of a candidate first chop (0 = none)
    private var cooldownUntilNs = 0L

    fun reset() {
        lastActiveNs = 0L
        lastBurstNs = 0L
        firstChopNs = 0L
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp
        if (t < cooldownUntilNs) return
        val x = e.values[0]
        val y = e.values[1]
        val z = e.values[2]
        val dev = abs(sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH)

        if (dev > threshold && t - lastActiveNs > BURST_GAP_NS) onBurst(t, dev)
        // Anything moderately strong keeps the current burst alive, so one chop's
        // swing + stop is not counted as two chops.
        if (dev > threshold * 0.5f) lastActiveNs = t
    }

    private fun onBurst(t: Long, dev: Float) {
        val sincePrev = t - lastBurstNs
        val first = firstChopNs
        if (first != 0L && t - first < MIN_PAIR_NS) {
            // Too soon to be a second chop: the tail of the first one (e.g. the hard stop).
            lastBurstNs = t
            return
        }
        if (first != 0L && t - first <= MAX_PAIR_NS) {
            if (verbose) Diag.log("chop: second (%.0f m/s²) → torch".format(dev))
            firstChopNs = 0L
            lastBurstNs = t
            cooldownUntilNs = t + COOLDOWN_NS
            onChop()
            return
        }
        // Not a valid second chop: maybe it's a first one, if it came after a quiet moment.
        firstChopNs = if (lastBurstNs == 0L || sincePrev > QUIET_NS) t else 0L
        if (verbose) Diag.log("chop: burst %.0f m/s² %s".format(dev, if (firstChopNs != 0L) "(first)" else "(not quiet before)"))
        lastBurstNs = t
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        const val BURST_GAP_NS = 120_000_000L    // gap that separates two bursts
        const val MIN_PAIR_NS = 250_000_000L
        const val MAX_PAIR_NS = 800_000_000L
        const val QUIET_NS = 700_000_000L       // calm needed before the first chop
        const val COOLDOWN_NS = 1_200_000_000L
    }
}
