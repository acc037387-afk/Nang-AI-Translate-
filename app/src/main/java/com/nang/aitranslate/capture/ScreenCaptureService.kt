package com.nang.aitranslate.capture

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import com.nang.aitranslate.core.Notifications

/**
 * Screen-capture foreground service used only when the accessibility tree has no text
 * (games, canvas-rendered UIs, video subtitles). It mirrors the display into an
 * [ImageReader]; frames are pulled on demand and immediately recycled.
 *
 * Nothing is recorded to disk and no frame ever leaves the device.
 */
class ScreenCaptureService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"

        @Volatile
        private var instance: ScreenCaptureService? = null

        fun isRunning(): Boolean = instance?.projection != null

        /** Returns the most recent screen frame, or null if capture is not active. */
        fun acquireFrame(timeoutMs: Long = 400L): Bitmap? = instance?.grab(0L, timeoutMs)

        /**
         * Returns a frame that was composited **after** [sinceNanos].
         *
         * The plain [acquireFrame] happily returns whatever is already in the queue, which
         * after hiding the overlay is still the frame that contained it. Waiting for a
         * newer timestamp is the only way to be sure the capture shows the page and not
         * our own translation.
         */
        fun acquireFrameAfter(sinceNanos: Long, timeoutMs: Long = 500L): Bitmap? =
            instance?.grab(sinceNanos, timeoutMs)

        /** Monotonic clock the frame timestamps are measured against. */
        fun mark(): Long = System.nanoTime()

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, ScreenCaptureService::class.java)) }
        }

        fun startIntent(ctx: Context, resultCode: Int, data: Intent): Intent =
            Intent(ctx, ScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var width = 0
    private var height = 0
    private var density = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifications.ID_CAPTURE,
                Notifications.capture(this),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(Notifications.ID_CAPTURE, Notifications.capture(this))
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null || resultCode == 0) {
            stopSelf(); return START_NOT_STICKY
        }

        if (projection != null) return START_STICKY

        thread = HandlerThread("nang-capture").also { it.start() }
        handler = Handler(thread!!.looper)

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull()
        if (projection == null) {
            stopSelf(); return START_NOT_STICKY
        }
        // Required on Android 14+ before creating a virtual display.
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                releaseDisplay()
                stopSelf()
            }
        }, handler)

        instance = this
        updateMetrics()
        createDisplay()
        return START_STICKY
    }

    private fun updateMetrics() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        width = metrics.widthPixels
        height = metrics.heightPixels
        density = metrics.densityDpi
    }

    private fun createDisplay() {
        if (width <= 0 || height <= 0) return
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        virtualDisplay = projection?.createVirtualDisplay(
            "nang-screen",
            width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )
    }

    private fun releaseDisplay() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { reader?.close() }
        reader = null
    }

    private fun grab(sinceNanos: Long, timeoutMs: Long): Bitmap? {
        val r = reader ?: return null
        val deadline = System.currentTimeMillis() + timeoutMs
        var image: android.media.Image? = null
        while (image == null && System.currentTimeMillis() < deadline) {
            val img = runCatching { r.acquireLatestImage() }.getOrNull()
            if (img == null) {
                Thread.sleep(16)
                continue
            }
            // A frame older than the request predates whatever we just changed on screen,
            // so it still shows the old state. Drop it and wait for a fresh one.
            if (sinceNanos > 0L && img.timestamp > 0L && img.timestamp < sinceNanos) {
                runCatching { img.close() }
                Thread.sleep(16)
                continue
            }
            image = img
        }
        image ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val bmpW = width + rowPadding / pixelStride
            val bmp = Bitmap.createBitmap(bmpW, height, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(buffer)
            if (rowPadding == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, width, height).also { bmp.recycle() }
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { image.close() }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val oldW = width; val oldH = height
        updateMetrics()
        if (width != oldW || height != oldH) {
            releaseDisplay()
            createDisplay()
        }
    }

    override fun onDestroy() {
        instance = null
        releaseDisplay()
        runCatching { projection?.stop() }
        projection = null
        thread?.quitSafely()
        thread = null
        super.onDestroy()
    }
}
