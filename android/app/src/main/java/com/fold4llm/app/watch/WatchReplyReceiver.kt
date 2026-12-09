package com.fold4llm.app.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/**
 * Receives RemoteInput text/voice replies and "Voz reloj" triggers mirrored to the
 * Redmi Watch 6 via HyperOS notifications or Gadgetbridge.
 */
class WatchReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            WatchBridgeManager.ACTION_WATCH_REPLY -> {
                val results = RemoteInput.getResultsFromIntent(intent)
                val text = results?.getCharSequence(WatchBridgeManager.KEY_WATCH_TEXT_REPLY)?.toString()?.trim()
                if (!text.isNullOrBlank()) {
                    WatchBridgeBus.onCommand?.invoke(
                        WatchIncomingCommand(
                            type = "prompt",
                            id = System.currentTimeMillis().toString(),
                            text = text,
                            replyMode = "BOTH",
                            source = "NOTIFICATION"
                        )
                    )
                }
            }
            WatchBridgeManager.ACTION_WATCH_VOICE_TRIGGER -> {
                WatchBridgeBus.onCommand?.invoke(
                    WatchIncomingCommand(
                        type = "voice_start",
                        id = System.currentTimeMillis().toString(),
                        text = "",
                        replyMode = "BOTH",
                        source = "NOTIFICATION"
                    )
                )
            }
        }
    }
}
