package com.fold4llm.app.watch

import android.app.Activity
import android.os.Bundle
import com.fold4llm.app.data.SettingsStore

/**
 * Invisible Activity triggered when the user activates Bluetooth HFP Voice Command
 * (AT+BVRA=1 / ACTION_VOICE_COMMAND / VOICE_SEARCH_HANDS_FREE) from their Xiaomi
 * Redmi Watch 6, even while the phone screen is locked/off.
 * Immediately starts/toggles the hands-free WatchVoiceCallService and finishes.
 */
class WatchVoiceTriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (WatchVoiceCallService.state.value.active) {
            WatchVoiceCallService.hangup(applicationContext)
        } else {
            val s = SettingsStore.load(applicationContext)
            WatchVoiceCallService.startCall(
                context = applicationContext,
                deviceName = s.watchDeviceName.ifBlank { "REDMI Watch 6" },
                deviceAddress = s.watchDeviceAddress,
                language = s.voiceLanguage,
                speechRate = s.voiceSpeechRate,
                sendTextNotif = s.watchReplyMode != "AUDIO"
            )
        }
        finish()
    }
}
