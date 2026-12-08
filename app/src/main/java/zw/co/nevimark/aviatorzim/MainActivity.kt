package zw.co.nevimark.aviatorzim

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.view.Gravity
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.Manifest
import android.content.pm.PackageManager
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var report: TextView
    private lateinit var history: TextView
    private val requestCapture = 701
    private val requestExport = 703
    private val requestImport = 704
    private val prefs by lazy { getSharedPreferences("aviator", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 702)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            background = BitmapDrawable(resources, assets.open("nevimark_background.jpg").use { BitmapFactory.decodeStream(it) })
        }
        val brand = TextView(this).apply {
            text = "👑  NM\nNEVIMARK"
            textSize = 25f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, 4, 0, 8)
        }
        val heading = TextView(this).apply {
            text = "AVIATOR ZIM V3"
            textSize = 24f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 8)
        }
        status = TextView(this).apply {
            text = "Ready. Start monitoring to approve Android screen sharing."
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, 12, 0, 16)
        }
        val start = makeButton("START SCREEN MONITORING", Color.rgb(0, 190, 90)).apply {
            setOnClickListener {
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
            }
        }
        val floating = makeButton("ENABLE FLOATING ESTIMATE", Color.rgb(150, 90, 230)).apply {
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this@MainActivity)) {
                    status.text = "Allow display over other apps for AVIATOR ZIM V3, then return here and start monitoring."
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    status.text = "Floating estimate permission is ready. Start screen monitoring to show the panel."
                }
            }
        }
        val stop = makeButton("STOP MONITORING", Color.rgb(230, 50, 50)).apply {
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptureService::class.java))
                status.text = "Monitoring stopped."
            }
        }
        val refresh = makeButton("REFRESH HISTORY & ANALYSIS", Color.rgb(0, 160, 230)).apply {
            setOnClickListener { refreshHistory() }
        }
        val export = makeButton("EXPORT RECORDED HISTORY", Color.rgb(220, 40, 40)).apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, "aviator-zim-history.txt")
                }
                startActivityForResult(intent, requestExport)
            }
        }
        val import = makeButton("IMPORT HISTORY FILE", Color.rgb(0, 190, 90)).apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                }
                startActivityForResult(intent, requestImport)
            }
        }
        val note = TextView(this).apply {
            text = "Statistics describe recorded past rounds only. They cannot predict or guarantee the next crash. OCR readings without a decimal may be ambiguous and are excluded from calculations. Export this app's history before moving it to another installation."
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(0, 16, 0, 16)
        }
        report = TextView(this).apply { textSize = 16f; setTextColor(Color.WHITE); setPadding(0, 8, 0, 18) }
        history = TextView(this).apply { textSize = 14f; setTextColor(Color.WHITE) }
        root.addView(brand)
        root.addView(heading)
        root.addView(status)
        root.addView(start)
        root.addView(floating)
        root.addView(stop)
        root.addView(refresh)
        root.addView(export)
        root.addView(import)
        root.addView(note)
        root.addView(report)
        root.addView(TextView(this).apply {
            text = "RECORDED MULTIPLIERS (NEWEST FIRST)"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        val scroll = ScrollView(this)
        scroll.addView(history)
        root.addView(scroll)
        setContentView(root)
        refreshHistory()
    }

    private fun makeButton(label: String, accent: Int): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor(Color.argb(218, 8, 8, 8))
                setStroke(3, accent)
                cornerRadius = 18f
            }
            setPadding(12, 8, 12, 8)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCapture) {
            if (resultCode == RESULT_OK && data != null) {
                val captureIntent = Intent(this, CaptureService::class.java).apply {
                    putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(CaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(captureIntent) else startService(captureIntent)
                status.text = "Monitoring active. Keep Aviator's recent-results strip visible; tap STOP to end sharing."
            } else status.text = "Screen sharing was not approved."
            return
        }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            requestExport -> {
                try {
                    val raw = prefs.getString("history", "") ?: ""
                    contentResolver.openOutputStream(uri)?.use { it.write(raw.toByteArray(Charsets.UTF_8)) }
                    status.text = "History exported. Your original recordings remain in this app."
                } catch (e: Exception) {
                    status.text = "Export failed: ${e.message ?: "please try again"}"
                }
            }
            requestImport -> {
                try {
                    val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    val lines = raw.lineSequence().filter { it.isNotBlank() }.take(RoundEstimate.MAX_RECORDS).toList()
                    if (lines.isEmpty() || lines.any { !it.contains("|") }) {
                        status.text = "That file doesn't look like an AVIATOR ZIM history export."
                    } else {
                        prefs.edit().putString("history", lines.joinToString("\n")).apply()
                        status.text = "Imported ${lines.size} entries. Check the analysis below."
                        refreshHistory()
                    }
                } catch (e: Exception) {
                    status.text = "Import failed: ${e.message ?: "please try again"}"
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshHistory()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
            status.text = "Floating panel permission granted. Start monitoring to display it over Aviator."
        }
    }

    private fun refreshHistory() {
        val raw = prefs.getString("history", "") ?: ""
        val values = raw.lines().filter { it.isNotBlank() }
        val parsed = RoundEstimate.parse(raw)
        val ambiguous = values.size - parsed.size
        if (parsed.isEmpty()) {
            report.text = "ANALYSIS\nNo unambiguous multipliers available yet.\nEntries needing verification: $ambiguous"
            history.text = if (raw.isBlank()) "No multipliers captured yet." else raw
            return
        }
        val sorted = parsed.sorted()
        val median = if (sorted.size % 2 == 0) {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
        } else sorted[sorted.size / 2]
        val low = parsed.count { it < 2.0 }
        val medium = parsed.count { it >= 2.0 && it < 10.0 }
        val high = parsed.count { it >= 10.0 }
        var currentStreak = 0
        var longestStreak = 0
        parsed.forEach { value ->
            if (value < 2.0) {
                currentStreak++
                if (currentStreak > longestStreak) longestStreak = currentStreak
            } else currentStreak = 0
        }
        report.text = String.format(
            Locale.US,
            "ANALYSIS (based on %d clear entries)\nAverage: %.2fx    Median: %.2fx\nBelow 2x: %d (%.1f%%)\n2x to below 10x: %d (%.1f%%)\n10x and above: %d (%.1f%%)\nLongest recorded below-2x run: %d\nEntries needing verification: %d",
            parsed.size, parsed.average(), median,
            low, low * 100.0 / parsed.size,
            medium, medium * 100.0 / parsed.size,
            high, high * 100.0 / parsed.size,
            longestStreak, ambiguous
        ) + RoundEstimate.display(raw)
        history.text = raw
    }
}