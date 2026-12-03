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
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * The always-on part. Everything is event-driven: no timers, no polling, no wakelocks.
 *  - Screen on:  accelerometer at 50 Hz, delivered in small batches (low latency).
 *  - Screen off: wake-up accelerometer, batched in the sensor hub; the CPU wakes ~once a second
 *                for a few ms to look at the batch, then sleeps again.
 */
class GestureService : Service() {
    private lateinit var sm: SensorManager
    private var accel: Sensor? = null
    private var torch: Torch? = null
    private var screenOn = true
    private var listening = false

    private val detector = ShakeDetector { onShake() }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> apply() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn = i.action == Intent.ACTION_SCREEN_ON
            apply()
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        running = true

        sm = getSystemService(SensorManager::class.java)
        accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        accel.let {
            Diag.log("service: accel=${it?.name} wakeUp=${it?.isWakeUpSensor} fifo=${it?.fifoMaxEventCount}")
        }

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

    /** (Re)configure everything for the current screen state and settings. */
    private fun apply() {
        detector.threshold = Prefs.threshold(this).toFloat()
        detector.verbose = Prefs.verbose(this)

        if (listening) {
            sm.unregisterListener(detector)
            listening = false
        }
        val a = accel
        if (Prefs.shake(this) && a != null) {
            detector.reset()
            val latencyUs = if (screenOn) 100_000 else 1_000_000
            listening = sm.registerListener(detector, a, 20_000, latencyUs)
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
        if (listening) sm.unregisterListener(detector)
        torch?.release()
        Diag.log("service: stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL = "svc"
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
