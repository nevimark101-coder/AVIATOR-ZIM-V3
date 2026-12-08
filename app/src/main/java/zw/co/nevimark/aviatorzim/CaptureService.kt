package zw.co.nevimark.aviatorzim

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.AudioManager
import android.media.ToneGenerator
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.util.DisplayMetrics
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean
import java.util.LinkedHashSet

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL = "aviator_capture"
        private const val NOTIFICATION_ID = 3003
        // Aviator's recent-results strip sits near the top of the game screen.
        private const val STRIP_TOP_FRACTION = 0.075
        private const val STRIP_HEIGHT_FRACTION = 0.08
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val processing = AtomicBoolean(false)
    private var lastFrameAt = 0L
    private var lastStrip: List<String>? = null
    private var floatingView: TextView? = null
    private var dragStartX = 0
    private var dragStartY = 0
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var toneGenerator: ToneGenerator? = null
    private val recentStripFingerprints = LinkedHashSet<String>()
    private var lastAlertAt = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIFICATION_ID, notification)
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra(EXTRA_RESULT_DATA) as? Intent
        if (data != null && projection == null) beginCapture(resultCode, data)
        return START_NOT_STICKY
    }

    private fun beginCapture(resultCode: Int, data: Intent) {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(resultCode, data)
        worker = HandlerThread("AviatorOCR").also { it.start() }
        handler = Handler(worker!!.looper)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        reader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 2)
        reader?.setOnImageAvailableListener({ source ->
            val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = System.currentTimeMillis()
            if (now - lastFrameAt < 900L) { image.close(); return@setOnImageAvailableListener }
            lastFrameAt = now
            if (processing.compareAndSet(false, true)) processImage(image) else image.close()
        }, handler)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, handler)
        virtualDisplay = projection?.createVirtualDisplay("AviatorZimCapture", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, handler)
        showFloatingEstimate()
    }

    private fun processImage(image: Image) {
        var fullBitmap: Bitmap? = null
        var stripBitmap: Bitmap? = null
        try {
            fullBitmap = imageToBitmap(image)
            if (fullBitmap == null) {
                image.close()
                processing.set(false)
                return
            }
            val top = (fullBitmap.height * STRIP_TOP_FRACTION).toInt().coerceIn(0, fullBitmap.height - 1)
            val bandHeight = (fullBitmap.height * STRIP_HEIGHT_FRACTION).toInt().coerceAtLeast(1)
                .coerceAtMost(fullBitmap.height - top)
            val ocrBitmap = Bitmap.createBitmap(fullBitmap, 0, top, fullBitmap.width, bandHeight)
            stripBitmap = ocrBitmap
            fullBitmap.recycle()
            fullBitmap = null

            recognizer.process(InputImage.fromBitmap(ocrBitmap, 0))
                .addOnSuccessListener { result ->
                    // Only decimal multipliers in the narrow recent-results strip are accepted.
                    // This avoids reading bet amounts, player lists, buttons and unrelated screen text.
                    val regex = Regex("""(?i)(\d{1,4}[.,]\d{1,3})\s*[x×]""")
                    val tokens = regex.findAll(result.text)
                        .map { it.groupValues[1].replace(',', '.') + "x" }
                        .filter {
                            val number = it.dropLast(1).toDoubleOrNull()
                            number != null && number >= 1.0 && number <= 10000.0
                        }
                        .toList()
                    if (tokens.size >= 4) acceptHistoryStrip(tokens)
                    // Keep scan activity visible even when no new round shift is detected.
                    val raw = getSharedPreferences("aviator", Context.MODE_PRIVATE)
                        .getString("history", "") ?: ""
                    updateFloatingEstimate(raw)
                }
                .addOnCompleteListener {
                    stripBitmap?.recycle()
                    image.close()
                    processing.set(false)
                }
        } catch (_: Exception) {
            fullBitmap?.recycle()
            stripBitmap?.recycle()
            image.close()
            processing.set(false)
        }
    }

    // The Aviator strip is newest-first. A new round shifts the old entries one place right.
    // This detects a changed round list rather than saving the same visible text every OCR pass.
    // Equal multipliers are preserved when the surrounding strip proves a new round occurred.
    private fun acceptHistoryStrip(current: List<String>) {
        val previous = lastStrip
        if (previous == null) {
            lastStrip = current
            return // Establish a baseline; don't import old on-screen rounds as new captures.
        }
        val shift = detectShift(previous, current)
        if (shift > 0) {
            // A complete strip fingerprint prevents the same OCR strip being imported twice.
            // The fingerprint includes surrounding rounds, so equal multipliers in different
            // rounds remain valid and are never treated as duplicates just because they match.
            val fingerprint = current.joinToString("|")
            if (recentStripFingerprints.contains(fingerprint)) {
                playAlert(duplicate = true)
                lastStrip = current
                return
            }
            recentStripFingerprints.add(fingerprint)
            while (recentStripFingerprints.size > 40) {
                recentStripFingerprints.iterator().run { next(); remove() }
            }
            // Save oldest newly appeared result first so storage remains newest-first.
            current.take(shift).asReversed().forEach { saveValue(it) }
            lastStrip = current
        }
    }

    private fun detectShift(previous: List<String>, current: List<String>): Int {
        for (shift in 1..2) {
            val overlap = minOf(previous.size, current.size - shift)
            if (overlap < 3) continue
            var matches = 0
            for (index in 0 until overlap) {
                if (previous[index] == current[index + shift]) matches++
            }
            if (matches >= minOf(4, overlap)) return shift
        }
        return 0
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * image.width
        val padded = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    private fun saveValue(value: String) {
        val multiplier = value.dropLast(1).toDoubleOrNull()
        if (multiplier != null && multiplier >= 5.0) playAlert(duplicate = false)
        val prefs = getSharedPreferences("aviator", Context.MODE_PRIVATE)
        val old = prefs.getString("history", "") ?: ""
        val line = System.currentTimeMillis().toString() + "|" + value
        val updated = (listOf(line) + old.lines().filter { it.isNotBlank() }).take(RoundEstimate.MAX_RECORDS).joinToString("\n")
        prefs.edit().putString("history", updated).apply()
        updateLiveEstimate(updated)
    }

    // Distinct alert tones: high multiplier and duplicate OCR-strip capture.
    // Alerts are rate-limited so repeated frames cannot cause continuous noise.
    private fun playAlert(duplicate: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastAlertAt < 2500L) return
        lastAlertAt = now
        try {
            if (toneGenerator == null) toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
            toneGenerator?.startTone(
                if (duplicate) ToneGenerator.TONE_PROP_NACK else ToneGenerator.TONE_PROP_BEEP,
                if (duplicate) 350 else 650
            )
        } catch (_: Exception) { }
    }

    private fun updateLiveEstimate(raw: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("AVIATOR ZIM V3 • LIVE HISTORY")
            .setContentText(RoundEstimate.notificationText(raw))
            .setStyle(NotificationCompat.BigTextStyle().bigText(RoundEstimate.display(raw)))
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        updateFloatingEstimate(raw)
    }

    private fun showFloatingEstimate() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || !Settings.canDrawOverlays(this) || floatingView != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(18, 14, 18, 14)
            maxWidth = (resources.displayMetrics.widthPixels * 0.72f).toInt()
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 18, 22, 30))
                setStroke(2, Color.rgb(0, 190, 130))
                cornerRadius = 18f
            }
            elevation = 12f
            text = "AVIATOR ZIM • ESTIMATE ONLY\nWaiting for enough completed rounds…"
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 12
            y = 170
        }
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = params.x
                    dragStartY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (dragStartX - (event.rawX - touchStartX).toInt()).coerceAtLeast(0)
                    params.y = (dragStartY + (event.rawY - touchStartY).toInt()).coerceAtLeast(0)
                    try { wm.updateViewLayout(view, params) } catch (_: Exception) { }
                    true
                }
                else -> true
            }
        }
        try {
            wm.addView(view, params)
            floatingView = view
            updateFloatingEstimate(getSharedPreferences("aviator", Context.MODE_PRIVATE).getString("history", "") ?: "")
        } catch (_: Exception) {
            floatingView = null
        }
    }

    private fun updateFloatingEstimate(raw: String) {
        val view = floatingView ?: return
        val update = {
            view.text = RoundEstimate.floatingEstimateText(raw)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) update() else Handler(Looper.getMainLooper()).post(update)
    }

    private fun removeFloatingEstimate() {
        val view = floatingView ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } catch (_: Exception) { }
        floatingView = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Aviator screen monitoring", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("AVIATOR ZIM V3")
            .setContentText("Reading Aviator's recent-results strip")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        removeFloatingEstimate()
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        worker?.quitSafely()
        recognizer.close()
        toneGenerator?.release()
        toneGenerator = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
