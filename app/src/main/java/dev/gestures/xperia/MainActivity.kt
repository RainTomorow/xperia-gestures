package dev.gestures.xperia

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Plain framework views, no UI libraries: keeps the APK tiny. */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var log: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GestureService.start(this)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        status = TextView(this).apply { textSize = 15f }
        root.addView(status)

        root.addView(header("Shake"))
        root.addView(switch("Double shake → torch", Prefs.SHAKE, true))
        val thrLabel = TextView(this)
        fun setThrLabel(v: Int) {
            thrLabel.text = "Shake force: $v m/s² (lower = more sensitive)"
        }
        setThrLabel(Prefs.threshold(this))
        root.addView(thrLabel)
        root.addView(SeekBar(this).apply {
            min = 10
            max = 40
            progress = Prefs.threshold(this@MainActivity)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) = setThrLabel(v)
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {
                    Prefs.get(this@MainActivity).edit().putInt(Prefs.THRESHOLD, s.progress).apply()
                }
            })
        })
        root.addView(button("Test torch") {
            startService(Intent(this, GestureService::class.java).setAction(GestureService.ACTION_TOGGLE_TORCH))
        })

        root.addView(header("Keep alive"))
        root.addView(button("Allow running in background (battery)") {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        })

        root.addView(header("Diagnostics"))
        root.addView(switch("Log every shake peak (for tuning)", Prefs.VERBOSE, false))
        val row = LinearLayout(this)
        row.addView(button("Refresh log") { refresh() })
        row.addView(button("Clear log") { Diag.clear(); refresh() })
        root.addView(row)
        log = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
        }
        root.addView(log)

        val scroll = ScrollView(this)
        scroll.addView(root)
        // targetSdk 35 draws edge-to-edge: pad for status/navigation bars.
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val s = insets.getInsets(WindowInsets.Type.systemBars())
            root.setPadding(pad + s.left, pad + s.top, pad + s.right, pad + s.bottom)
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val batteryOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        status.text = buildString {
            append("Service: ").append(if (GestureService.running) "running ✓" else "NOT running ✗").append('\n')
            append("Battery unrestricted: ").append(if (batteryOk) "yes ✓" else "no ✗ (may get killed)")
        }
        log.text = Diag.dump()
    }

    private fun header(t: String) = TextView(this).apply {
        text = t
        textSize = 17f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, (20 * resources.displayMetrics.density).toInt(), 0, 4)
    }

    @Suppress("DEPRECATION")
    private fun switch(label: String, key: String, def: Boolean) = Switch(this).apply {
        text = label
        isChecked = Prefs.get(this@MainActivity).getBoolean(key, def)
        setOnCheckedChangeListener { _, v -> Prefs.get(this@MainActivity).edit().putBoolean(key, v).apply() }
    }

    private fun button(label: String, onClick: (View) -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener(onClick)
    }
}
