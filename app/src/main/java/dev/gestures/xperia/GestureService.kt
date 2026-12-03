package dev.gestures.xperia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * The always-on part. Everything is event-driven: no timers, no polling, no wakelocks.
 *
 *  - Screen on:  normal accelerometer (the CPU is awake anyway), small batches.
 *  - Screen off, phone STILL (table, pocket while sitting, night): accelerometer is OFF.
 *                Only the sensor hub's own one-shot detectors are armed (pick-up, tilt,
 *                motion). These cost ~0.001–0.025 mA and wake the CPU zero times until the
 *                phone is actually moved.
 *  - Screen off, phone MOVING: wake-up accelerometer batched in the sensor hub; the CPU
 *                looks at the batch about once a second. As soon as the hub's stationary
 *                detector says the phone is still again, back to STILL.
 */
class GestureService : Service() {
    private lateinit var sm: SensorManager
    private var accelOn: Sensor? = null       // screen on: normal accelerometer
    private var accelOff: Sensor? = null      // screen off: wake-up accelerometer
    private var stationary: Sensor? = null    // one-shot: "phone became still"
    private val movers = ArrayList<Sensor>()  // one-shot: "phone is being moved/picked up"
    private var tilt: Sensor? = null          // wake-up tilt detector (event-based)
    private var torch: Torch? = null
    private var screenOn = true

    private val detector = ShakeDetector { onShake() }

    private val becameStill = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            if (!screenOn && Prefs.shake(this@GestureService)) enterStill()
        }
    }
    private val becameMoving = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            if (!screenOn && Prefs.shake(this@GestureService)) enterMoving()
        }
    }
    private val tiltListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (!screenOn && Prefs.shake(this@GestureService)) enterMoving()
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> apply() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn = i.action == Intent.ACTION_SCREEN_ON
            apply()
        }
    }

    override fun onCreate() {
        super.onCreate()
        Diag.installCrashHandler(this)
        startAsForeground()
        running = true

        sm = getSystemService(SensorManager::class.java)
        guard("sensors") { pickSensors() }

        torch = Torch(this)
        screenOn = getSystemService(PowerManager::class.java).isInteractive

        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            Context.RECEIVER_NOT_EXPORTED
        )
        Prefs.get(this).registerOnSharedPreferenceChangeListener(prefsListener)
        apply()
        Diag.log("service: started")
    }

    private fun pickSensors() {
        val all = sm.getSensorList(Sensor.TYPE_ALL)
        accelOn = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        // Android has no standard wake-up accelerometer; Sony ships one as a vendor sensor.
        accelOff = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
            ?: all.firstOrNull {
                it.isWakeUpSensor && it.reportingMode == Sensor.REPORTING_MODE_CONTINUOUS &&
                    it.stringType.lowercase().endsWith("accelerometer")
            }
            ?: accelOn
        stationary = all.firstOrNull { it.type == Sensor.TYPE_STATIONARY_DETECT && it.isWakeUpSensor }
        all.filterTo(movers) {
            it.isWakeUpSensor && it.reportingMode == Sensor.REPORTING_MODE_ONE_SHOT &&
                (it.type == Sensor.TYPE_MOTION_DETECT || it.type == TYPE_PICK_UP_GESTURE ||
                    it.stringType.lowercase().contains("pickup"))
        }
        tilt = all.firstOrNull { it.type == TYPE_TILT_DETECTOR && it.isWakeUpSensor }
        Diag.log(
            "service: screen-off accel=${accelOff?.name} (wake=${accelOff?.isWakeUpSensor}), " +
                "still=${stationary != null}, movers=${movers.size}, tilt=${tilt != null}"
        )
    }

    /** (Re)configure everything for the current screen state and settings. */
    private fun apply() {
        detector.threshold = Prefs.threshold(this).toFloat()
        detector.verbose = Prefs.verbose(this)
        stopSensors()
        if (Prefs.shake(this)) {
            if (screenOn) startAccel(accelOn, 100_000) else enterMoving()
        }
    }

    private fun enterMoving() {
        stopSensors()
        if (!startAccel(accelOff, 1_000_000)) {
            // Vendor wake-up accelerometer refused: fall back to the normal one.
            accelOff = accelOn
            startAccel(accelOn, 1_000_000)
        }
        // Only go back to sleep if the hub can tell us when the phone is still,
        // and something can wake us up again afterwards.
        val s = stationary
        if (s != null && (movers.isNotEmpty() || tilt != null)) {
            val ok = guard("arm stationary") { sm.requestTriggerSensor(becameStill, s) } == true
            if (!ok) stationary = null
        }
        if (detector.verbose) Diag.log("motion: moving → accelerometer on")
    }

    private fun enterStill() {
        stopSensors()
        var armed = 0
        for (m in movers) {
            if (guard("arm ${m.name}") { sm.requestTriggerSensor(becameMoving, m) } == true) armed++
        }
        val t = tilt
        if (t != null && guard("tilt") { sm.registerListener(tiltListener, t, SensorManager.SENSOR_DELAY_NORMAL) } == true) armed++
        if (armed == 0) {
            // Nothing can wake us up again: never switch the accelerometer off.
            Diag.log("motion: no wake-up trigger works, staying on")
            stationary = null
            enterMoving()
            return
        }
        if (detector.verbose) Diag.log("motion: still → accelerometer off")
    }

    private fun startAccel(s: Sensor?, latencyUs: Int): Boolean {
        if (s == null) return false
        detector.reset()
        val ok = guard("accel ${s.name}") { sm.registerListener(detector, s, 20_000, latencyUs) } == true
        if (!ok) Diag.log("motion: could not start ${s.name}")
        return ok
    }

    private inline fun <T> guard(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Diag.log("error ($what): $e")
        null
    }

    private fun stopSensors() {
        guard("stop") {
            sm.unregisterListener(detector)
            sm.unregisterListener(tiltListener)
            stationary?.let { sm.cancelTriggerSensor(becameStill, it) }
            for (m in movers) sm.cancelTriggerSensor(becameMoving, m)
        }
    }

    private fun onShake() {
        val t = torch ?: return
        val turningOn = !t.on
        if (t.toggle()) {
            Actions.buzz(this, 60)
            Diag.log("shake: torch ${if (turningOn) "ON" else "OFF"}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TOGGLE_TORCH) onShake()
        return START_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Background service", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                description = "Required by Android to keep gestures running. Safe to silence."
            }
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Gestures active")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    override fun onDestroy() {
        running = false
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        stopSensors()
        torch?.release()
        Diag.log("service: stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL = "svc"
        // Hidden (@hide) Android sensor types that this phone exposes.
        const val TYPE_TILT_DETECTOR = 22
        const val TYPE_PICK_UP_GESTURE = 25
        const val ACTION_TOGGLE_TORCH = "dev.gestures.xperia.TOGGLE_TORCH"

        @Volatile
        var running = false

        fun start(c: Context) {
            try {
                c.startForegroundService(Intent(c, GestureService::class.java))
            } catch (e: Exception) {
                Diag.log("service: start failed: $e")
            }
        }
    }
}
