package com.example.overlay

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AccessKeyRepository
import com.example.ocr.ScreenOcrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class FloatingOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var clipboardManager: ClipboardManager
    private lateinit var repository: AccessKeyRepository
    private val ocrEngine = ScreenOcrEngine()
    private lateinit var webManager: FloatingWebManager

    private var ocrBubbleView: FrameLayout? = null
    private var ocrBubbleLabel: TextView? = null
    private var ocrBubbleParams: WindowManager.LayoutParams? = null

    private var reticleView: WatchReticleView? = null
    private var areaSelectorView: AreaSelectorContainer? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var ocrLoopJob: Job? = null

    private var lastClickTimestamp = 0L
    private var singleClickRunnable: Runnable? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val overlayType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        repository = AccessKeyRepository(applicationContext)
        webManager = FloatingWebManager(applicationContext, windowManager, serviceScope)

        createNotificationChannel()
        startOverlayForeground(withProjection = false)

        OverlayStateStore.setOverlayRunning(true)
        serviceScope.launch {
            val savedRegion = repository.getSavedWatchRegion()
            OverlayStateStore.setWatchRegion(savedRegion)
            updateReticleOverlay(savedRegion, OverlayStateStore.isOcrWatching.value)
        }

        showOcrBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && data != null) {
                    beginMediaProjection(resultCode, data)
                }
            }
            ACTION_SHOW_WEB_WINDOW -> {
                webManager.showWindow()
            }
            ACTION_OPEN_AREA_SELECTOR -> {
                showAreaSelector()
            }
            ACTION_CLEAR_AREA -> {
                serviceScope.launch {
                    repository.saveWatchRegion(null)
                    OverlayStateStore.setWatchRegion(null)
                    updateReticleOverlay(null, OverlayStateStore.isOcrWatching.value)
                }
            }
            ACTION_STOP_SERVICE -> {
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startOverlayForeground(withProjection: Boolean) {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(
                if (withProjection) "OCR screen watcher active · Tap bubble to pause"
                else "Floating bubble ready · Tap to scan, double-tap to select area"
            )
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (withProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun showOcrBubble() {
        if (ocrBubbleView != null) return
        val sizePx = dp(58f).toInt()
        val metrics = resources.displayMetrics

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = metrics.widthPixels - sizePx - dp(12f).toInt()
            y = (metrics.heightPixels * 0.25f).toInt()
        }

        val bubble = FrameLayout(this).apply {
            elevation = dp(10f)
        }
        val label = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 11f
        }
        bubble.addView(
            label,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        ocrBubbleView = bubble
        ocrBubbleLabel = label
        ocrBubbleParams = params
        refreshBubbleAppearance()

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false
        val longPressRunnable = Runnable {
            longPressed = true
            webManager.showWindow()
        }

        bubble.setOnTouchListener { _, event ->
            val screenW = resources.displayMetrics.widthPixels
            val screenH = resources.displayMetrics.heightPixels
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    longPressed = false
                    mainHandler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > 12f || abs(dy) > 12f) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (moved) {
                        params.x = (startX + dx.toInt()).coerceIn(0, screenW - sizePx)
                        params.y = (startY + dy.toInt()).coerceIn(0, screenH - sizePx)
                        windowManager.updateViewLayout(bubble, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (!moved && !longPressed) {
                        handleBubbleTap()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(bubble, params)
    }

    private fun handleBubbleTap() {
        val now = System.currentTimeMillis()
        val doubleTapWindow = ViewConfiguration.getDoubleTapTimeout().toLong().coerceAtLeast(260L)
        if (now - lastClickTimestamp <= doubleTapWindow) {
            singleClickRunnable?.let { mainHandler.removeCallbacks(it) }
            singleClickRunnable = null
            lastClickTimestamp = 0L
            showAreaSelector()
        } else {
            lastClickTimestamp = now
            val runnable = Runnable {
                lastClickTimestamp = 0L
                toggleOcrWatching()
            }
            singleClickRunnable = runnable
            mainHandler.postDelayed(runnable, doubleTapWindow)
        }
    }

    private fun toggleOcrWatching() {
        if (OverlayStateStore.isOcrWatching.value) {
            stopOcrWatching()
        } else {
            if (mediaProjection != null) {
                startOcrLoop()
            } else {
                val intent = Intent(this, ProjectionPermissionActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            }
        }
    }

    private fun beginMediaProjection(resultCode: Int, data: Intent) {
        stopMediaProjectionResources()
        startOverlayForeground(withProjection = true)

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, data) ?: run {
            OverlayStateStore.setOcrWatching(false)
            return
        }
        mediaProjection = projection
        OverlayStateStore.setHasProjectionPermission(true)

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    stopOcrWatching()
                    stopMediaProjectionResources()
                    OverlayStateStore.setHasProjectionPermission(false)
                }
            }
        }, mainHandler)

        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(720)
        val height = metrics.heightPixels.coerceAtLeast(1280)
        val density = metrics.densityDpi

        val thread = HandlerThread("RedeemLensCapture").apply { start() }
        captureThread = thread
        captureHandler = Handler(thread.looper)

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = projection.createVirtualDisplay(
            "RedeemLensWatcher",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )

        startOcrLoop()
    }

    private fun startOcrLoop() {
        if (mediaProjection == null || imageReader == null) return
        OverlayStateStore.setOcrWatching(true)
        refreshBubbleAppearance()
        updateReticleOverlay(OverlayStateStore.watchRegionNormalized.value, true)
        startOverlayForeground(withProjection = true)

        ocrLoopJob?.cancel()
        ocrLoopJob = serviceScope.launch(Dispatchers.Default) {
            while (isActive && OverlayStateStore.isOcrWatching.value) {
                try {
                    val bitmap = captureLatestScreenBitmap()
                    if (bitmap != null) {
                        val codes = try {
                            ocrEngine.scanBitmapForCodes(
                                fullBitmap = bitmap,
                                watchRegionNormalized = OverlayStateStore.watchRegionNormalized.value
                            )
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }

                        if (codes.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                handleDetectedCodes(codes)
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "OCR scan tick failed: ${e.message}")
                }
                delay(550L)
            }
        }
    }

    private fun stopOcrWatching() {
        ocrLoopJob?.cancel()
        ocrLoopJob = null
        OverlayStateStore.setOcrWatching(false)
        refreshBubbleAppearance()
        updateReticleOverlay(OverlayStateStore.watchRegionNormalized.value, false)
        startOverlayForeground(withProjection = mediaProjection != null)
    }

    private fun captureLatestScreenBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride
            val paddedBitmap = Bitmap.createBitmap(
                paddedWidth,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            paddedBitmap.copyPixelsFromBuffer(buffer)
            if (paddedWidth == image.width) {
                paddedBitmap
            } else {
                val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, image.width, image.height)
                paddedBitmap.recycle()
                cropped
            }
        } finally {
            image.close()
        }
    }

    private fun handleDetectedCodes(codes: List<String>) {
        val assignments = OverlayStateStore.ingestDetectedCodes(codes)
        val firstNewCode = codes.firstOrNull() ?: return

        val hasAnyNew = assignments.isNotEmpty() || OverlayStateStore.detectedCodes.value.firstOrNull()?.code == firstNewCode
        if (hasAnyNew) {
            clipboardManager.setPrimaryClip(ClipData.newPlainText("Redeem Code", firstNewCode))
            flashBubbleSuccess()
        }

        if (assignments.isNotEmpty()) {
            // Ensure floating WebView pages exist & inject each unique code into its assigned page
            for ((slot, code) in assignments) {
                webManager.dispatchCodeToPage(slot.id, code) { _ -> }
            }
        }
    }

    private fun showAreaSelector() {
        if (areaSelectorView != null) return
        OverlayStateStore.setSelectingArea(true)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        val selector = AreaSelectorContainer(
            context = this,
            initialRegion = OverlayStateStore.watchRegionNormalized.value,
            onConfirm = { normRect ->
                serviceScope.launch {
                    repository.saveWatchRegion(normRect)
                    OverlayStateStore.setWatchRegion(normRect)
                    dismissAreaSelector()
                    updateReticleOverlay(normRect, OverlayStateStore.isOcrWatching.value)
                }
            },
            onFullScreen = {
                serviceScope.launch {
                    repository.saveWatchRegion(null)
                    OverlayStateStore.setWatchRegion(null)
                    dismissAreaSelector()
                    updateReticleOverlay(null, OverlayStateStore.isOcrWatching.value)
                }
            },
            onCancel = {
                dismissAreaSelector()
            }
        )
        areaSelectorView = selector
        windowManager.addView(selector, params)
    }

    private fun dismissAreaSelector() {
        areaSelectorView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        areaSelectorView = null
        OverlayStateStore.setSelectingArea(false)
    }

    private fun updateReticleOverlay(region: RectF?, watching: Boolean) {
        if (region == null || !watching) {
            reticleView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            reticleView = null
            return
        }

        val view = reticleView ?: WatchReticleView(this).also { rv ->
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            reticleView = rv
            windowManager.addView(rv, params)
        }
        view.setNormalizedRegion(region)
    }

    private fun refreshBubbleAppearance() {
        val bubble = ocrBubbleView ?: return
        val label = ocrBubbleLabel ?: return
        val watching = OverlayStateStore.isOcrWatching.value

        bubble.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (watching) "#003B46" else "#121826"))
            setStroke(
                dp(3f).toInt(),
                Color.parseColor(if (watching) "#00E5FF" else "#64748B")
            )
        }
        label.text = if (watching) "SCAN\nON" else "OCR\nTAP"
        label.setTextColor(Color.parseColor(if (watching) "#00E5FF" else "#F1F5F9"))
    }

    private fun flashBubbleSuccess() {
        val bubble = ocrBubbleView ?: return
        val label = ocrBubbleLabel ?: return
        bubble.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#3A2900"))
            setStroke(dp(3.5f).toInt(), Color.parseColor("#FFB300"))
        }
        label.text = "CODE\nOK"
        label.setTextColor(Color.parseColor("#FFB300"))
        mainHandler.postDelayed({ refreshBubbleAppearance() }, 900L)
    }

    private fun stopMediaProjectionResources() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopOcrWatching()
        stopMediaProjectionResources()
        dismissAreaSelector()
        updateReticleOverlay(null, false)
        ocrBubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        ocrBubbleView = null
        webManager.destroy()
        ocrEngine.close()
        OverlayStateStore.setOverlayRunning(false)
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    companion object {
        private const val TAG = "FloatingOverlayService"
        private const val CHANNEL_ID = "redeem_lens_overlay"
        private const val NOTIFICATION_ID = 4201

        const val ACTION_START_PROJECTION = "com.example.overlay.START_PROJECTION"
        const val ACTION_SHOW_WEB_WINDOW = "com.example.overlay.SHOW_WEB_WINDOW"
        const val ACTION_OPEN_AREA_SELECTOR = "com.example.overlay.OPEN_AREA_SELECTOR"
        const val ACTION_CLEAR_AREA = "com.example.overlay.CLEAR_AREA"
        const val ACTION_STOP_SERVICE = "com.example.overlay.STOP_SERVICE"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }
}
