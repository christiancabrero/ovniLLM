package com.fold4llm.app.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.fold4llm.app.Fold4LlmApp
import com.fold4llm.app.MainActivity
import com.fold4llm.app.R
import com.fold4llm.app.nativebridge.NativeEngine

class InferenceService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var hasMicForeground: Boolean = false
    private val appLargeIcon: Bitmap? by lazy {
        runCatching {
            val d = ContextCompat.getDrawable(this, R.mipmap.ic_launcher) ?: return@runCatching null
            val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, c.width, c.height)
            d.draw(c)
            bmp
        }.getOrNull()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_GEN -> {
                NativeEngine.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_FINISH -> {
                hasMicForeground = false
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "ovniLLM activo"
                val detail = intent?.getStringExtra(EXTRA_DETAIL) ?: "Listo para voz reloj/móvil en segundo plano"
                val holdWakeLock = intent?.getBooleanExtra(EXTRA_WAKELOCK, true) ?: true
                if (holdWakeLock) acquireWakeLock() else releaseWakeLock()
                val notif = buildNotification(title, detail)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    if (hasMicForeground) {
                        // NEVER downgrade an active MICROPHONE FGS from background! Just update the notification.
                        val nm = getSystemService(android.app.NotificationManager::class.java)
                        nm?.notify(NOTIF_ID, notif)
                    } else {
                        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        val micTypes = if (hasMic) {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        } else {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        }
                        val promoted = runCatching {
                            startForeground(NOTIF_ID, notif, micTypes)
                            hasMic
                        }.getOrElse {
                            runCatching { startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
                            false
                        }
                        if (promoted) hasMicForeground = true
                    }
                } else {
                    startForeground(NOTIF_ID, notif)
                    hasMicForeground = true
                }
                return START_STICKY
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Fold4MoELLM::InferenceLock").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L) // max 30 min safety timeout
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun buildNotification(title: String, detail: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, InferenceService::class.java).apply { action = ACTION_STOP_GEN },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val callWatchIntent = PendingIntent.getBroadcast(
            this, 2,
            Intent(this, com.fold4llm.app.watch.WatchReplyReceiver::class.java).apply {
                action = com.fold4llm.app.watch.WatchBridgeManager.ACTION_WATCH_VOICE_TRIGGER
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val callActive = com.fold4llm.app.watch.WatchVoiceCallService.state.value.active
        return NotificationCompat.Builder(this, Fold4LlmApp.CHANNEL_INFERENCE)
            .setSmallIcon(R.drawable.ic_stat_fold4_png)
            .setLargeIcon(appLargeIcon)
            .setColor(0xFF38BDF8.toInt())
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_btn_speak_now,
                if (callActive) "Colgar reloj" else "Llamar reloj",
                callWatchIntent
            )
            .addAction(android.R.drawable.ic_media_pause, "Detener", stopIntent)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 4001
        const val ACTION_START = "com.fold4llm.app.INFERENCE_START"
        const val ACTION_STOP_GEN = "com.fold4llm.app.INFERENCE_STOP_GEN"
        const val ACTION_FINISH = "com.fold4llm.app.INFERENCE_FINISH"
        const val EXTRA_TITLE = "title"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_WAKELOCK = "wakelock"

        fun start(context: Context, title: String, detail: String, holdWakeLock: Boolean = true) {
            val i = Intent(context, InferenceService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_DETAIL, detail)
                putExtra(EXTRA_WAKELOCK, holdWakeLock)
            }
            runCatching { context.startForegroundService(i) }
        }

        fun finish(context: Context) {
            val i = Intent(context, InferenceService::class.java).apply { action = ACTION_FINISH }
            runCatching { context.startService(i) }
        }
    }
}
