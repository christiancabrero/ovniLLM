package com.fold4llm.watchbridge.mirror

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import androidx.core.app.NotificationCompat
import com.fold4llm.watchbridge.BridgeApp
import com.fold4llm.watchbridge.MainActivity
import com.fold4llm.watchbridge.R
import com.fold4llm.watchbridge.media.MediaTransferHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real-time Android MediaProjection screen mirror service: captures the selected
 * phone app at ~1 FPS, scales to 260px JPEG, and streams live frames to the
 * Redmi Watch 6 display over @system.interconnect.
 */
class ScreenMirrorService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var lastFrameMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMirror()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val dataIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA_INTENT)
                }
                val label = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "Pantalla móvil" }
                if (resultCode != Activity.RESULT_OK || dataIntent == null) {
                    stopMirror()
                    return START_NOT_STICKY
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIF_ID,
                        buildNotification("Reflejando $label al reloj..."),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                } else {
                    startForeground(NOTIF_ID, buildNotification("Reflejando $label al reloj..."))
                }
                startCapture(resultCode, dataIntent, label)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, dataIntent: Intent, label: String) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        val proj = mpm.getMediaProjection(resultCode, dataIntent) ?: return
        projection = proj

        val width = 360
        val height = 480
        val density = resources.displayMetrics.densityDpi

        val thread = HandlerThread("VelaMirror").apply { start() }
        handlerThread = thread
        val handler = Handler(thread.looper)

        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopMirror()
            }
        }, handler)

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - lastFrameMs < 1100L) return@setOnImageAvailableListener
                lastFrameMs = now
                val plane = img.planes[0]
                val rowStride = plane.rowStride
                val pixelStride = plane.pixelStride
                val rowPadding = rowStride - pixelStride * width
                val fullBmp = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888
                )
                fullBmp.copyPixelsFromBuffer(plane.buffer)
                val cropped = Bitmap.createBitmap(fullBmp, 0, 0, width, height)
                fullBmp.recycle()
                MediaTransferHelper.sendBitmapToWatch(label, cropped, isMirrorFrame = true)
                cropped.recycle()
            } catch (_: Throwable) {
            } finally {
                img.close()
            }
        }, handler)

        virtualDisplay = proj.createVirtualDisplay(
            "VelaBridgeMirror",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
        _active.value = true
    }

    private fun stopMirror() {
        _active.value = false
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { projection?.stop() }
        projection = null
        runCatching { handlerThread?.quitSafely() }
        handlerThread = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, ScreenMirrorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, BridgeApp.CHANNEL_BRIDGE)
            .setSmallIcon(R.drawable.ic_stat_fold4_png)
            .setColor(0xFF10B981.toInt())
            .setContentTitle("VelaBridge · Pantalla reflejo")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", stopIntent)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 5002
        const val ACTION_START = "com.fold4llm.watchbridge.MIRROR_START"
        const val ACTION_STOP = "com.fold4llm.watchbridge.MIRROR_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA_INTENT = "data_intent"
        const val EXTRA_LABEL = "label"

        private val _active = MutableStateFlow(false)
        val active: StateFlow<Boolean> = _active.asStateFlow()

        fun start(ctx: Context, resultCode: Int, data: Intent, label: String) {
            val i = Intent(ctx, ScreenMirrorService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA_INTENT, data)
                putExtra(EXTRA_LABEL, label)
            }
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ScreenMirrorService::class.java).apply { action = ACTION_STOP })
        }
    }
}
