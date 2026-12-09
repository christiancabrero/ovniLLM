package com.fold4llm.watchbridge

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Base64
import com.fold4llm.watchbridge.protocol.XiaomiVelaClient
import com.fold4llm.watchbridge.uptime.UptimeMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class BridgeApp : Application() {
    lateinit var velaClient: XiaomiVelaClient
        private set
    lateinit var uptimeMonitor: UptimeMonitor
        private set

    private val _lastTranslation = MutableStateFlow("")
    val lastTranslation: StateFlow<String> = _lastTranslation.asStateFlow()

    private val _watchImages = MutableStateFlow<List<String>>(emptyList())
    val watchImages: StateFlow<List<String>> = _watchImages.asStateFlow()

    fun addSentWatchImage(name: String) {
        _watchImages.value = (listOf(name) + _watchImages.value.filterNot { it == name }).take(30)
    }

    fun removeSentWatchImage(name: String) {
        _watchImages.value = _watchImages.value.filterNot { it == name }
    }

    // Reassembly buffer for chunked voice recordings sent from Redmi Watch 6 recorder
    private var activeRecId = ""
    private var activeRecExt = "aac"
    private val activeRecStream = ByteArrayOutputStream()

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannels()
        uptimeMonitor = UptimeMonitor(this)
        velaClient = XiaomiVelaClient { appId, payloadUtf8 ->
            if (handleWatchRecorderChunk(payloadUtf8)) return@XiaomiVelaClient
            // Forward incoming @system.interconnect payload directly to Fold4 MoE LLM!
            val i = Intent(ACTION_TO_LLM).apply {
                setPackage(LLM_PACKAGE)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                putExtra("pkg", appId)
                putExtra("payload", payloadUtf8)
            }
            sendBroadcast(i)
        }
    }

    private fun handleWatchRecorderChunk(payloadUtf8: String): Boolean {
        val obj = runCatching { JSONObject(payloadUtf8) }.getOrNull() ?: return false
        return when (obj.optString("type")) {
            "img_deleted" -> {
                val del = obj.optString("name", "")
                if (del.isNotBlank()) {
                    _watchImages.value = _watchImages.value.filterNot { it == del }
                }
                true
            }
            "uptime_list" -> {
                uptimeMonitor.syncUptimeToWatch()
                true
            }
            "uptime_ping_now" -> {
                uptimeMonitor.pingAllAsync()
                true
            }
            "uptime_add" -> {
                val url = obj.optString("url", "").trim()
                val name = obj.optString("name", "").trim()
                if (url.isNotBlank()) {
                    uptimeMonitor.addTarget(name, url)
                }
                true
            }
            "uptime_edit" -> {
                val id = obj.optString("id", "").trim()
                val url = obj.optString("url", "").trim()
                val name = obj.optString("name", "").trim()
                if (id.isNotBlank() && url.isNotBlank()) {
                    uptimeMonitor.updateTarget(id, name, url)
                }
                true
            }
            "uptime_delete" -> {
                val id = obj.optString("id", "").trim()
                if (id.isNotBlank()) {
                    uptimeMonitor.removeTarget(id)
                }
                true
            }
            "sys_info_req" -> {
                velaClient.requestWatchStatus()
                true
            }
            "img_sync" -> {
                val arr = obj.optJSONArray("items")
                if (arr != null) {
                    val synced = (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
                    _watchImages.value = synced
                }
                true
            }
            "rec_start" -> {
                synchronized(activeRecStream) {
                    activeRecId = obj.optString("id", System.currentTimeMillis().toString())
                    activeRecExt = obj.optString("ext", "aac").ifBlank { "aac" }
                    activeRecStream.reset()
                }
                true
            }
            "rec_chunk" -> {
                val b64 = obj.optString("b64", "")
                if (b64.isNotEmpty()) {
                    runCatching {
                        val decoded = Base64.decode(b64, Base64.DEFAULT)
                        synchronized(activeRecStream) { activeRecStream.write(decoded) }
                    }
                }
                true
            }
            "rec_end" -> {
                val bytes: ByteArray
                val ext: String
                val id: String
                synchronized(activeRecStream) {
                    bytes = activeRecStream.toByteArray()
                    ext = activeRecExt
                    id = activeRecId.ifBlank { System.currentTimeMillis().toString() }
                    activeRecStream.reset()
                }
                if (bytes.isNotEmpty()) {
                    val forward = JSONObject()
                        .put("type", "audio_file")
                        .put("id", id)
                        .put("ext", ext)
                        .put("reply", obj.optString("reply", "BOTH"))
                        .toString()
                    val i = Intent(ACTION_TO_LLM).apply {
                        setPackage(LLM_PACKAGE)
                        addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                        putExtra("pkg", LLM_PACKAGE)
                        putExtra("payload", forward)
                        putExtra("audio_bytes", bytes)
                    }
                    sendBroadcast(i)
                }
                true
            }
            else -> false
        }
    }

    fun requestLocalTranslation(text: String, targetLang: String) {
        _lastTranslation.value = "Traduciendo al $targetLang con Fold4 LLM local..."
        val payload = JSONObject()
            .put("type", "translate")
            .put("id", System.currentTimeMillis().toString())
            .put("text", text)
            .put("targetLang", targetLang)
            .toString()
        val i = Intent(ACTION_TO_LLM).apply {
            setPackage(LLM_PACKAGE)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            putExtra("pkg", LLM_PACKAGE)
            putExtra("payload", payload)
        }
        sendBroadcast(i)
    }

    fun onTranslationReceived(translated: String, targetLang: String) {
        _lastTranslation.value = "[$targetLang]\n$translated"
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_BRIDGE,
                    "VelaBridge",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Conexión Bluetooth 24/7 con Redmi Watch 6, notificaciones y espejo"
                    setSound(null, null)
                }
            )
        }
    }

    companion object {
        const val CHANNEL_BRIDGE = "fold4_watch_bridge_service"
        const val LLM_PACKAGE = "com.fold4llm.app"
        const val ACTION_TO_LLM = "com.fold4llm.app.INTERCONNECT_IN"
        const val ACTION_FROM_LLM = "com.fold4llm.watchbridge.INTERCONNECT_OUT"
        const val PREFS_NAME = "fold4_bridge_prefs"

        @Volatile
        lateinit var instance: BridgeApp
            private set

        fun saveConfig(ctx: Context, addr: String, name: String, authKey: String) {
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString("addr", addr)
                .putString("name", name)
                .putString("auth_key", authKey)
                .apply()
        }

        fun loadConfig(ctx: Context): Triple<String, String, String> {
            val p = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return Triple(
                p.getString("addr", "").orEmpty(),
                p.getString("name", "").orEmpty(),
                p.getString("auth_key", "").orEmpty()
            )
        }
    }
}
