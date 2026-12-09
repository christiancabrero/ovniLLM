package com.fold4llm.watchbridge.uptime

import android.content.Context
import com.fold4llm.watchbridge.BridgeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PingPoint(
    val up: Boolean,
    val latencyMs: Int,
    val code: Int,
    val ts: Long
)

data class MonthlyBucket(
    val ym: String,       // "yyyy-MM"
    val upCount: Int,
    val totalCount: Int,
    val avgMs: Int
) {
    val uptimePercent: Int
        get() = if (totalCount <= 0) 100 else ((upCount * 100) / totalCount)
}

data class UptimeTarget(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val history: List<PingPoint> = emptyList(),
    val monthly: List<MonthlyBucket> = emptyList()
) {
    val lastPoint: PingPoint? get() = history.lastOrNull()
    val uptimePercent: Int
        get() = if (history.isEmpty()) 100 else ((history.count { it.up } * 100) / history.size)
}

/**
 * Built-in Uptime Robot monitor: periodically pings HTTP/HTTPS targets,
 * persists rolling 1-month detailed pings (truncated to last 240 pts) +
 * 1-year monthly rollup buckets (12 months), and pushes DOWN/UP alerts to ovniAPP.
 */
class UptimeMonitor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _targets = MutableStateFlow<List<UptimeTarget>>(emptyList())
    val targets: StateFlow<List<UptimeTarget>> = _targets.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _intervalSec = MutableStateFlow(60)
    val intervalSec: StateFlow<Int> = _intervalSec.asStateFlow()

    private var loopJob: Job? = null

    init {
        loadSaved()
    }

    private fun loadSaved() {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TARGETS, null)
        _intervalSec.value = prefs.getInt(KEY_INTERVAL, 60).coerceIn(10, 3600)
        if (raw.isNullOrBlank()) {
            _targets.value = listOf(
                UptimeTarget(id = "google", name = "Google DNS", url = "https://www.google.com/generate_204"),
                UptimeTarget(id = "github", name = "GitHub", url = "https://api.github.com")
            )
            saveTargets()
        } else {
            val cutoff30d = System.currentTimeMillis() - THIRTY_DAYS_MS
            val list = runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val histArr = o.optJSONArray("history")
                    val hist = if (histArr != null) {
                        (0 until histArr.length()).mapNotNull { j ->
                            val p = histArr.optJSONObject(j) ?: return@mapNotNull null
                            val ts = p.optLong("ts", 0L)
                            if (ts < cutoff30d) return@mapNotNull null
                            PingPoint(
                                up = p.optBoolean("up", true),
                                latencyMs = p.optInt("ms", 0),
                                code = p.optInt("code", 0),
                                ts = ts
                            )
                        }.takeLast(MAX_HISTORY_POINTS)
                    } else emptyList()

                    val monArr = o.optJSONArray("monthly")
                    val mon = if (monArr != null) {
                        (0 until monArr.length()).mapNotNull { j ->
                            val m = monArr.optJSONObject(j) ?: return@mapNotNull null
                            val ym = m.optString("ym", "")
                            if (ym.isBlank()) return@mapNotNull null
                            MonthlyBucket(
                                ym = ym,
                                upCount = m.optInt("up", 0),
                                totalCount = m.optInt("tot", 0),
                                avgMs = m.optInt("ms", 0)
                            )
                        }.takeLast(12)
                    } else emptyList()

                    UptimeTarget(
                        id = o.optString("id", i.toString()),
                        name = o.optString("name", "Servicio"),
                        url = o.optString("url", ""),
                        enabled = o.optBoolean("enabled", true),
                        history = hist,
                        monthly = mon
                    )
                }.filter { it.url.isNotBlank() }
            }.getOrDefault(emptyList())
            _targets.value = list
        }
    }

    private fun saveTargets() {
        val arr = JSONArray()
        _targets.value.forEach { t ->
            val histArr = JSONArray()
            t.history.takeLast(MAX_HISTORY_POINTS).forEach { p ->
                histArr.put(
                    JSONObject()
                        .put("up", p.up)
                        .put("ms", p.latencyMs)
                        .put("code", p.code)
                        .put("ts", p.ts)
                )
            }
            val monArr = JSONArray()
            t.monthly.takeLast(12).forEach { m ->
                monArr.put(
                    JSONObject()
                        .put("ym", m.ym)
                        .put("up", m.upCount)
                        .put("tot", m.totalCount)
                        .put("ms", m.avgMs)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("name", t.name)
                    .put("url", t.url)
                    .put("enabled", t.enabled)
                    .put("history", histArr)
                    .put("monthly", monArr)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TARGETS, arr.toString())
            .putInt(KEY_INTERVAL, _intervalSec.value)
            .apply()
    }

    fun addTarget(name: String, url: String) {
        val cleanUrl = url.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
        val item = UptimeTarget(
            id = System.currentTimeMillis().toString(),
            name = name.trim().ifBlank { cleanUrl.removePrefix("https://").removePrefix("http://").take(24) },
            url = cleanUrl
        )
        _targets.update { it + item }
        saveTargets()
        syncUptimeToWatch()
        pingOneAsync(item.id)
    }

    fun updateTarget(id: String, name: String, url: String) {
        val cleanUrl = url.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
        val cleanName = name.trim().ifBlank { cleanUrl.removePrefix("https://").removePrefix("http://").take(24) }
        _targets.update { list ->
            list.map { if (it.id == id) it.copy(name = cleanName, url = cleanUrl) else it }
        }
        saveTargets()
        syncUptimeToWatch()
        pingOneAsync(id)
    }

    fun removeTarget(id: String) {
        _targets.update { list -> list.filterNot { it.id == id } }
        saveTargets()
        syncUptimeToWatch()
    }

    fun setInterval(seconds: Int) {
        _intervalSec.value = seconds.coerceIn(10, 3600)
        saveTargets()
    }

    fun startMonitoring() {
        if (_running.value) return
        _running.value = true
        loopJob?.cancel()
        loopJob = scope.launch {
            while (isActive && _running.value) {
                pingAllNow()
                delay(_intervalSec.value * 1000L)
            }
        }
    }

    fun stopMonitoring() {
        _running.value = false
        loopJob?.cancel()
        loopJob = null
    }

    fun pingAllAsync() {
        scope.launch { pingAllNow() }
    }

    private fun pingOneAsync(id: String) {
        scope.launch {
            val t = _targets.value.firstOrNull { it.id == id } ?: return@launch
            checkTarget(t)
            saveTargets()
            syncUptimeToWatch()
        }
    }

    private fun pingAllNow() {
        _targets.value.filter { it.enabled }.forEach { target ->
            checkTarget(target)
        }
        saveTargets()
        syncUptimeToWatch()
    }

    fun syncUptimeToWatch() {
        val arr = JSONArray()
        _targets.value.take(8).forEach { t ->
            val lp = t.lastPoint
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("n", t.name.take(18))
                    .put("url", t.url.removePrefix("https://").removePrefix("http://").take(32))
                    .put("u", lp?.up ?: true)
                    .put("ms", lp?.latencyMs ?: 0)
                    .put("p", t.uptimePercent)
            )
        }
        val payload = JSONObject()
            .put("type", "uptime_sync")
            .put("items", arr)
            .toString()
        BridgeApp.instance.velaClient.sendInterconnectMessage(BridgeApp.LLM_PACKAGE, payload)
    }

    private fun checkTarget(target: UptimeTarget) {
        val prevUp = target.lastPoint?.up
        val start = System.currentTimeMillis()
        var code = 0
        val ok = runCatching {
            val conn = (URL(target.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
            }
            code = conn.responseCode
            conn.disconnect()
            code in 200..399
        }.getOrDefault(false)
        val latency = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
        val now = System.currentTimeMillis()
        val pt = PingPoint(up = ok, latencyMs = latency, code = code, ts = now)
        val cutoff30d = now - THIRTY_DAYS_MS
        val ym = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(now))

        _targets.update { list ->
            list.map { item ->
                if (item.id == target.id) {
                    val newHist = (item.history + pt)
                        .filter { it.ts >= cutoff30d }
                        .takeLast(MAX_HISTORY_POINTS)
                    val existingMonth = item.monthly.firstOrNull { it.ym == ym }
                    val updatedMonth = if (existingMonth == null) {
                        MonthlyBucket(ym = ym, upCount = if (ok) 1 else 0, totalCount = 1, avgMs = latency)
                    } else {
                        val nextTot = existingMonth.totalCount + 1
                        val nextAvg = ((existingMonth.avgMs.toLong() * existingMonth.totalCount + latency) / nextTot).toInt()
                        existingMonth.copy(
                            upCount = existingMonth.upCount + if (ok) 1 else 0,
                            totalCount = nextTot,
                            avgMs = nextAvg
                        )
                    }
                    val newMonthly = (item.monthly.filterNot { it.ym == ym } + updatedMonth)
                        .sortedBy { it.ym }
                        .takeLast(12)
                    item.copy(history = newHist, monthly = newMonthly)
                } else item
            }
        }

        if ((prevUp == true && !ok) || (prevUp == null && !ok)) {
            notifyWatch(target, up = false, latency = latency, code = code)
        } else if (prevUp == false && ok) {
            notifyWatch(target, up = true, latency = latency, code = code)
        }
    }

    private fun notifyWatch(target: UptimeTarget, up: Boolean, latency: Int, code: Int) {
        val title = if (up) "UP: ${target.name}" else "CAIDO: ${target.name}"
        val body = if (up) "Recuperado (${latency}ms · HTTP $code)" else "Sin respuesta (${target.url} · HTTP $code)"
        BridgeApp.instance.velaClient.sendWatchNotification(
            packageName = context.packageName,
            appName = "ovniBridge Uptime",
            title = title,
            body = body
        )
    }

    companion object {
        private const val PREFS = "velabridge_uptime"
        private const val KEY_TARGETS = "targets_json"
        private const val KEY_INTERVAL = "interval_sec"
        private const val MAX_HISTORY_POINTS = 240
        private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
