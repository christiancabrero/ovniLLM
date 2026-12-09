package com.fold4llm.app.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.fold4llm.app.data.SettingsStore
import org.json.JSONObject
import java.util.Locale

/**
 * Receives Xiaomi Vela @system.interconnect JSON payloads forwarded from the standalone
 * Fold4 Watch Bridge app (com.fold4llm.watchbridge) and routes them straight into the
 * active Fold4 MoE LLM WatchBridgeBus.
 */
class WatchInterconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_INTERCONNECT_IN) return
        val raw = intent.getStringExtra("payload")?.trim().orEmpty()
        if (raw.isEmpty()) return

        val audioBytes = intent.getByteArrayExtra("audio_bytes")
        val cmd = runCatching {
            val obj = JSONObject(raw)
            WatchIncomingCommand(
                type = obj.optString("type", "prompt").lowercase(Locale.ROOT),
                id = obj.optString("id", System.currentTimeMillis().toString()),
                text = obj.optString("text", ""),
                replyMode = obj.optString("reply", "BOTH").uppercase(Locale.ROOT),
                source = "VELA_BRIDGE",
                targetLang = obj.optString("targetLang", "Inglés"),
                audioBytes = audioBytes,
                audioExt = obj.optString("ext", "aac"),
                micMode = obj.optString("mic", "watch")
            )
        }.getOrElse {
            WatchIncomingCommand(
                type = "prompt",
                id = System.currentTimeMillis().toString(),
                text = raw,
                replyMode = "BOTH",
                source = "VELA_BRIDGE"
            )
        }

        val handler = WatchBridgeBus.onCommand
        if (handler != null) {
            handler.invoke(cmd)
        } else when (cmd.type) {
            "voice_start" -> {
                // Even if Fold4 MoE LLM UI isn't open yet, allow starting a hands-free watch voice call
                val s = SettingsStore.load(context)
                WatchVoiceCallService.startCall(
                    context = context,
                    deviceName = s.watchDeviceName.ifBlank { "REDMI Watch 6" },
                    deviceAddress = s.watchDeviceAddress,
                    language = s.voiceLanguage,
                    speechRate = s.voiceSpeechRate,
                    sendTextNotif = s.watchReplyMode != "AUDIO"
                )
            }
            "cancel" -> {
                WatchVoiceCallService.hangup(context)
            }
            "ping" -> {
                val pong = JSONObject()
                    .put("type", "pong")
                    .put("model", "Fold4 LLM")
                    .put("ready", false)
                    .toString()
                context.sendBroadcast(
                    Intent("com.fold4llm.watchbridge.INTERCONNECT_OUT").apply {
                        setPackage("com.fold4llm.watchbridge")
                        putExtra("pkg", "com.fold4llm.app")
                        putExtra("payload", pong)
                    }
                )
            }
        }
    }

    companion object {
        const val ACTION_INTERCONNECT_IN = "com.fold4llm.app.INTERCONNECT_IN"
    }
}
