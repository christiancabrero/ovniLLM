package com.fold4llm.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class Fold4LlmApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.deleteNotificationChannel("fold4_inference")
            nm.deleteNotificationChannel("fold4_download")
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_INFERENCE,
                    "Inferencia local LLM",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Ejecución local de modelos MoE y pruebas en segundo plano"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_DOWNLOAD,
                    "Descarga de modelos GGUF",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Descarga directa de checkpoints seleccionados por el usuario"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_WATCH,
                    "Watch Bridge (Reloj Xiaomi)",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Respuestas y preguntas por voz/texto sincronizadas con Redmi Watch / Gadgetbridge"
                    enableVibration(true)
                    setShowBadge(true)
                }
            )
        }
    }

    companion object {
        const val CHANNEL_INFERENCE = "fold4_inference_v2"
        const val CHANNEL_DOWNLOAD = "fold4_download_v2"
        const val CHANNEL_WATCH = "fold4_watch_bridge_v1"
    }
}
