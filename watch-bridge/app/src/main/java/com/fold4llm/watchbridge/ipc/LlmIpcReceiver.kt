package com.fold4llm.watchbridge.ipc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.fold4llm.watchbridge.BridgeApp
import com.fold4llm.watchbridge.protocol.WatchFileKind
import com.fold4llm.watchbridge.protocol.WatchFileParser
import com.fold4llm.watchbridge.service.WatchBridgeForegroundService
import org.json.JSONObject
import java.io.File

/**
 * Receives outbound JSON payloads from Fold4 MoE LLM (com.fold4llm.app) and pushes
 * them straight over Xiaomi Vela @system.interconnect (CMD 20, 8) to the Redmi Watch 6.
 * Also supports local ADB automation intents for testing & RPK installation.
 */
class LlmIpcReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            BridgeApp.ACTION_FROM_LLM -> {
                val pkg = intent.getStringExtra("pkg").orEmpty().ifBlank { "com.fold4llm.app" }
                val payload = intent.getStringExtra("payload").orEmpty()
                if (payload.isBlank()) return

                runCatching {
                    val obj = JSONObject(payload)
                    if (obj.optString("type") == "translation_result") {
                        BridgeApp.instance.onTranslationReceived(
                            translated = obj.optString("translated", ""),
                            targetLang = obj.optString("targetLang", "")
                        )
                    }
                }
                BridgeApp.instance.velaClient.sendInterconnectMessage(pkg, payload)
            }
            "com.fold4llm.watchbridge.SEND_FILE" -> {
                val name = intent.getStringExtra("name").orEmpty().ifBlank { "archivo.txt" }
                val kind = intent.getStringExtra("kind").orEmpty().ifBlank { "doc" }
                val raw = intent.getByteArrayExtra("bytes") ?: intent.getStringExtra("path")?.let { p ->
                    runCatching { File(p).takeIf { it.exists() }?.readBytes() }.getOrNull()
                }
                if (raw != null && raw.isNotEmpty()) {
                    BridgeApp.instance.velaClient.sendInterconnectFileChunked(BridgeApp.LLM_PACKAGE, kind, name, raw)
                }
            }
            "com.fold4llm.watchbridge.ADB_CMD" -> {
                when (intent.getStringExtra("cmd")) {
                    "connect" -> {
                        val (addr, name, key) = BridgeApp.loadConfig(context)
                        if (addr.isNotBlank() && key.isNotBlank()) {
                            WatchBridgeForegroundService.connect(context, addr, name.ifBlank { addr }, key)
                        }
                    }
                    "install_rpk" -> {
                        runCatching {
                            val defaultPath = File(context.getExternalFilesDir(null), "Fold4LLM_RedmiWatch6.rpk").absolutePath
                            val path = intent.getStringExtra("path") ?: defaultPath
                            val f = File(path)
                            if (f.exists()) {
                                val parsed = WatchFileParser.parse(f.name, f.readBytes())
                                if (parsed.kind == WatchFileKind.RPK) {
                                    BridgeApp.instance.velaClient.installRpk(parsed)
                                }
                            }
                        }
                    }
                    "test_notif" -> {
                        BridgeApp.instance.velaClient.sendWatchNotification(
                            packageName = BridgeApp.LLM_PACKAGE,
                            appName = "Fold4 MoE LLM",
                            title = "VelaBridge conectado",
                            body = "Notificaciones nativas y conexión estable activas."
                        )
                    }
                }
            }
        }
    }
}
