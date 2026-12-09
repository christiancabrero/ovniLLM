package com.fold4llm.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.fold4llm.app.Fold4LlmApp
import com.fold4llm.app.MainActivity
import com.fold4llm.app.R
import com.fold4llm.app.data.ModelCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class DownloadState(
    val activeModelId: String? = null,
    val fileName: String = "",
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val speedMbps: Double = 0.0,
    val stage: String = "",
    val error: String? = null,
    val completedModelId: String? = null,
    val completedPath: String? = null,
    val completedSha256: String? = null
)

class ModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentJob: Job? = null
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
            ACTION_CANCEL -> {
                currentJob?.cancel()
                _state.value = DownloadState(stage = "Descarga cancelada")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DOWNLOAD -> {
                val modelId = intent.getStringExtra(EXTRA_MODEL_ID) ?: return START_NOT_STICKY
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val fileName = intent.getStringExtra(EXTRA_FILENAME) ?: return START_NOT_STICKY
                val expectedSha = intent.getStringExtra(EXTRA_EXPECTED_SHA) ?: ""

                startForeground(NOTIF_ID, buildNotif("Descargando $fileName", 0, 100))
                postMilestoneNotif("Descarga iniciada", fileName)
                currentJob?.cancel()
                currentJob = scope.launch {
                    runDownload(modelId, url, fileName, expectedSha)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun runDownload(modelId: String, urlStr: String, fileName: String, expectedSha: String) {
        val dir = ModelCatalog.modelsDir(applicationContext)
        val partFile = File(dir, "$fileName.part")
        val finalFile = File(dir, fileName)

        try {
            val existing = if (partFile.exists()) partFile.length() else 0L
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            }
            val code = conn.responseCode
            val resume = (code == HttpURLConnection.HTTP_PARTIAL && existing > 0)
            if (code !in 200..299 && !resume) {
                throw IllegalStateException("HTTP $code descargando $fileName")
            }

            val contentLen = conn.contentLengthLong
            val total = if (resume && contentLen > 0) existing + contentLen else contentLen
            var downloaded = if (resume) existing else 0L

            _state.value = DownloadState(
                activeModelId = modelId,
                fileName = fileName,
                downloadedBytes = downloaded,
                totalBytes = total,
                stage = if (resume) "Reanudando descarga..." else "Descargando..."
            )

            val buf = ByteArray(256 * 1024)
            var lastUiMs = System.currentTimeMillis()
            var lastBytes = downloaded
            val nm = getSystemService(NotificationManager::class.java)

            conn.inputStream.use { input ->
                FileOutputStream(partFile, resume).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        downloaded += n

                        val now = System.currentTimeMillis()
                        if (now - lastUiMs >= 600L) {
                            val dt = (now - lastUiMs) / 1000.0
                            val mbps = ((downloaded - lastBytes) / (1024.0 * 1024.0)) / dt
                            lastUiMs = now
                            lastBytes = downloaded
                            _state.value = DownloadState(
                                activeModelId = modelId,
                                fileName = fileName,
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                speedMbps = mbps,
                                stage = "Descargando (${String.format("%.1f", mbps)} MB/s)"
                            )
                            val pct = if (total > 0) ((downloaded * 100) / total).toInt() else 0
                            nm.notify(NOTIF_ID, buildNotif("Descargando $fileName ($pct%)", pct, 100))
                        }
                    }
                }
            }

            // Compute SHA-256 checksum
            _state.value = _state.value.copy(stage = "Verificando SHA-256...")
            val digest = MessageDigest.getInstance("SHA-256")
            partFile.inputStream().use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha.isNotBlank() && !shaHex.equals(expectedSha, ignoreCase = true)) {
                partFile.delete()
                throw IllegalStateException("SHA-256 no coincide (esperado ${expectedSha.take(12)}..., obtenido ${shaHex.take(12)}...)")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                throw IllegalStateException("No se pudo mover el archivo descargado a ${finalFile.absolutePath}")
            }

            _state.value = DownloadState(
                stage = "Completado y verificado",
                completedModelId = modelId,
                completedPath = finalFile.absolutePath,
                completedSha256 = shaHex
            )
            postMilestoneNotif("Descarga completada", "$fileName listo para cargar en ovniLLM")
        } catch (t: Throwable) {
            _state.value = DownloadState(
                fileName = fileName,
                stage = "Error",
                error = t.message ?: t::class.java.simpleName
            )
            postMilestoneNotif("Error de descarga", "$fileName: ${t.message ?: "fallo"}")
        }
    }

    private fun buildNotif(title: String, progress: Int, max: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelIntent = PendingIntent.getService(
            this, 2,
            Intent(this, ModelDownloadService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, Fold4LlmApp.CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_stat_fold4_png)
            .setLargeIcon(appLargeIcon)
            .setColor(0xFF38BDF8.toInt())
            .setContentTitle(title)
            .setProgress(max, progress, max <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancelar", cancelIntent)
            .build()
    }

    private fun postMilestoneNotif(title: String, body: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val n = NotificationCompat.Builder(this, Fold4LlmApp.CHANNEL_WATCH)
            .setSmallIcon(R.drawable.ic_stat_fold4_png)
            .setLargeIcon(appLargeIcon)
            .setColor(0xFF10B981.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_MILESTONE_ID, n)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 4002
        private const val NOTIF_MILESTONE_ID = 4003
        const val ACTION_DOWNLOAD = "com.fold4llm.app.DOWNLOAD_MODEL"
        const val ACTION_CANCEL = "com.fold4llm.app.CANCEL_DOWNLOAD"
        const val EXTRA_MODEL_ID = "model_id"
        const val EXTRA_URL = "url"
        const val EXTRA_FILENAME = "filename"
        const val EXTRA_EXPECTED_SHA = "expected_sha"

        private val _state = MutableStateFlow(DownloadState())
        val state: StateFlow<DownloadState> = _state

        fun startDownload(context: Context, modelId: String, url: String, fileName: String, expectedSha: String) {
            val i = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_DOWNLOAD
                putExtra(EXTRA_MODEL_ID, modelId)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_FILENAME, fileName)
                putExtra(EXTRA_EXPECTED_SHA, expectedSha)
            }
            context.startForegroundService(i)
        }

        fun cancelDownload(context: Context) {
            val i = Intent(context, ModelDownloadService::class.java).apply { action = ACTION_CANCEL }
            context.startService(i)
        }
    }
}
