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
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL = "aviator_capture"
        private const val NOTIFICATION_ID = 3003
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val processing = AtomicBoolean(false)
    private var lastValue = ""
    private var lastFrameAt = 0L
    private var floatingView: TextView? = null
    private var floatingParams: WindowManager.LayoutParams? = null
    private var dragStartX = 0
    private var dragStartY = 0
    private var touchStartX = 0f
    private var touchStartY = 0f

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
        try {
            val bitmap = imageToBitmap(image)
            if (bitmap == null) { image.close(); processing.set(false); return }
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    val regex = Regex("""(?i)(\d{1,4}(?:[.,]\d{1,3})?)\s*[x×]""")
                    val found = regex.findAll(result.text).map { it.groupValues[1].replace(',', '.') + "x" }.toList()
                    found.lastOrNull()?.let { value ->
                        if (value != lastValue) {
                            lastValue = value
                            saveValue(value)
                        }
                    }
                }
                .addOnCompleteListener { bitmap.recycle(); image.close(); processing.set(false) }
        } catch (_: Exception) {
            image.close()
            processing.set(false)
        }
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
        val prefs = getSharedPreferences("aviator", Context.MODE_PRIVATE)
        val old = prefs.getString("history", "") ?: ""
        val line = "${System.currentTimeMillis()}|$value"
        val updated = (listOf(line) + old.lines().filter { it.isNotBlank() }).take(RoundEstimate.MAX_RECORDS).joinToString("\n")
        prefs.edit().putString("history", updated).apply()
        updateLiveEstimate(updated)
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
            text = "AVIATOR ZIM • HISTORICAL\\nWaiting for clear rounds…\\nNot a prediction"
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
            floatingParams = params
            updateFloatingEstimate(getSharedPreferences("aviator", Context.MODE_PRIVATE).getString("history", "") ?: "")
        } catch (_: Exception) {
            floatingView = null
            floatingParams = null
        }
    }

    private fun updateFloatingEstimate(raw: String) {
        val view = floatingView ?: return
        val update = {
            view.text = "AVIATOR ZIM • HISTORICAL\\n${RoundEstimate.notificationText(raw)}\\nDrag to move • Not a prediction"
        }
        if (Looper.myLooper() == Looper.getMainLooper()) update() else Handler(Looper.getMainLooper()).post(update)
    }

    private fun removeFloatingEstimate() {
        val view = floatingView ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } catch (_: Exception) { }
        floatingView = null
        floatingParams = null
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
            .setContentText("Screen text recognition is active")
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
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
