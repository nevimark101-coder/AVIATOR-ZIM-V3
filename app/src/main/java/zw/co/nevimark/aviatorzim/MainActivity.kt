package zw.co.nevimark.aviatorzim

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.Manifest
import android.content.pm.PackageManager

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var history: TextView
    private val requestCapture = 701
    private val prefs by lazy { getSharedPreferences("aviator", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 702)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
        }
        val heading = TextView(this).apply {
            text = "AVIATOR ZIM V3"
            textSize = 25f
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "Ready. Start monitoring to approve Android screen sharing."
            textSize = 15f
            setPadding(0, 20, 0, 20)
        }
        val start = Button(this).apply {
            text = "START SCREEN MONITORING"
            setOnClickListener {
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
            }
        }
        val stop = Button(this).apply {
            text = "STOP MONITORING"
            setOnClickListener { stopService(Intent(this@MainActivity, CaptureService::class.java)); status.text = "Monitoring stopped." }
        }
        val refresh = Button(this).apply {
            text = "REFRESH HISTORY"
            setOnClickListener { refreshHistory() }
        }
        val note = TextView(this).apply {
            text = "This app only captures after you approve Android's screen-sharing prompt. It reads visible text locally on this phone. It cannot see protected/blank screens and cannot predict or guarantee the next crash."
            textSize = 13f
            setPadding(0, 18, 0, 18)
        }
        history = TextView(this).apply { textSize = 15f }
        root.addView(heading); root.addView(status); root.addView(start); root.addView(stop); root.addView(refresh); root.addView(note)
        val scroll = ScrollView(this); scroll.addView(history); root.addView(scroll)
        setContentView(root)
        refreshHistory()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCapture) {
            if (resultCode == RESULT_OK && data != null) {
                val intent = Intent(this, CaptureService::class.java).apply {
                    putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(CaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                status.text = "Monitoring active. Keep the game visible; tap STOP to end sharing."
            } else status.text = "Screen sharing was not approved."
        }
    }

    override fun onResume() { super.onResume(); refreshHistory() }

    private fun refreshHistory() {
        val values = prefs.getString("history", "") ?: ""
        history.text = if (values.isBlank()) "No multipliers captured yet." else "Captured visible multipliers (newest first):\n\n$values"
    }
}
