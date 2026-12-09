package com.fold4llm.app.engine

import com.fold4llm.app.nativebridge.GenerateResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class ExternalServerStatus(
    val reachable: Boolean = false,
    val modelName: String = "",
    val detail: String = "No conectado"
)

/**
 * 100% local loopback client (127.0.0.1 / localhost only) for an external llama-server
 * running in Termux or an ADB / Wireless Debugging shell.
 */
object LocalServerClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val cancelled = AtomicBoolean(false)
    private val activeConn = AtomicReference<HttpURLConnection?>(null)

    fun isLoopbackUrl(raw: String): Boolean {
        val u = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        val host = u.host?.lowercase() ?: return false
        return (u.scheme == "http" || u.scheme == "https") &&
            (host == "127.0.0.1" || host == "localhost" || host == "::1")
    }

    fun normalizeBaseUrl(raw: String): String {
        val t = raw.trim().trimEnd('/')
        return if (t.isBlank()) "http://127.0.0.1:8080" else t
    }

    fun cancel() {
        cancelled.set(true)
        runCatching { activeConn.getAndSet(null)?.disconnect() }
    }

    fun probe(rawBaseUrl: String): ExternalServerStatus {
        val base = normalizeBaseUrl(rawBaseUrl)
        if (!isLoopbackUrl(base)) {
            return ExternalServerStatus(
                reachable = false,
                detail = "Solo se permiten direcciones locales loopback (127.0.0.1 / localhost)."
            )
        }
        return runCatching {
            val healthConn = (URL("$base/health").openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 2500
                requestMethod = "GET"
            }
            val code = healthConn.responseCode
            val healthBody = runCatching {
                (if (code in 200..299) healthConn.inputStream else healthConn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
            }.getOrDefault("")
            healthConn.disconnect()

            if (code == 503) {
                return ExternalServerStatus(
                    reachable = false,
                    detail = "Servidor detectado en $base cargando el modelo (HTTP 503)..."
                )
            }
            if (code !in 200..299) {
                return ExternalServerStatus(
                    reachable = false,
                    detail = "HTTP $code en $base/health ($healthBody)"
                )
            }

            var modelId = "llama-server local"
            runCatching {
                val mConn = (URL("$base/v1/models").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 2500
                    requestMethod = "GET"
                }
                if (mConn.responseCode in 200..299) {
                    val body = mConn.inputStream.bufferedReader().readText()
                    val obj = json.parseToJsonElement(body).jsonObject
                    val arr = obj["data"]?.jsonArray
                    val first = arr?.firstOrNull()?.jsonObject
                    val id = first?.get("id")?.jsonPrimitive?.contentOrNull
                    if (!id.isNullOrBlank()) {
                        modelId = id.substringAfterLast('/')
                    }
                }
                mConn.disconnect()
            }

            ExternalServerStatus(
                reachable = true,
                modelName = modelId,
                detail = "Conectado a $base · Modelo: $modelId"
            )
        }.getOrElse { t ->
            ExternalServerStatus(
                reachable = false,
                detail = "Sin respuesta en $base (${t.message ?: t::class.java.simpleName})"
            )
        }
    }

    fun streamChat(
        rawBaseUrl: String,
        messages: List<Pair<String, String>>,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        onToken: (String) -> Unit
    ): GenerateResponse {
        val base = normalizeBaseUrl(rawBaseUrl)
        if (!isLoopbackUrl(base)) {
            return GenerateResponse(
                ok = false,
                error = "Por privacidad local, el modo servidor externo solo admite 127.0.0.1 o localhost."
            )
        }

        cancelled.set(false)
        val tStart = System.nanoTime()
        var tFirstToken = 0L
        val fullText = StringBuilder()
        var promptTokens = 0
        var genTokens = 0
        var prefillMs = 0.0
        var prefillTps = 0.0
        var decodeMs = 0.0
        var decodeTps = 0.0

        val payload = buildJsonObject {
            put("stream", true)
            put("max_tokens", maxTokens)
            put("temperature", temperature.toDouble())
            put("top_p", topP.toDouble())
            put("top_k", topK)
            put("min_p", minP.toDouble())
            put("repeat_penalty", repeatPenalty.toDouble())
            put("timings_per_token", false)
            put("messages", buildJsonArray {
                messages.forEach { (role, content) ->
                    add(buildJsonObject {
                        put("role", role)
                        put("content", content)
                    })
                }
            })
        }.toString()

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$base/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 180_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "text/event-stream")
            }
            activeConn.set(conn)
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = runCatching { conn.errorStream?.bufferedReader()?.readText().orEmpty() }.getOrDefault("")
                return GenerateResponse(
                    ok = false,
                    error = "Error HTTP $code en llama-server ($base): ${errBody.take(180)}"
                )
            }

            var inReasoningStream = false
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (!cancelled.get()) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") {
                        if (inReasoningStream) {
                            inReasoningStream = false
                            fullText.append("</think>\n")
                            onToken("</think>\n")
                        }
                        break
                    }

                    val root = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue

                    // Extract delta token (reasoning_content wrapped in <think> + normal content)
                    val choices = root["choices"] as? JsonArray
                    val delta = choices?.firstOrNull()?.jsonObject?.get("delta") as? JsonObject
                    val reasoningPiece = (delta?.get("reasoning_content") as? JsonPrimitive)?.contentOrNull
                    if (!reasoningPiece.isNullOrEmpty()) {
                        if (tFirstToken == 0L) tFirstToken = System.nanoTime()
                        val emit = if (!inReasoningStream) {
                            inReasoningStream = true
                            "<think>\n$reasoningPiece"
                        } else reasoningPiece
                        fullText.append(emit)
                        genTokens++
                        onToken(emit)
                    }
                    val piece = (delta?.get("content") as? JsonPrimitive)?.contentOrNull
                    if (!piece.isNullOrEmpty()) {
                        if (tFirstToken == 0L) tFirstToken = System.nanoTime()
                        val emit = if (inReasoningStream) {
                            inReasoningStream = false
                            "\n</think>\n$piece"
                        } else piece
                        fullText.append(emit)
                        genTokens++
                        onToken(emit)
                    }

                    // Extract llama-server timings if present in final chunk
                    val timings = root["timings"] as? JsonObject
                    if (timings != null) {
                        timings["prompt_n"]?.jsonPrimitive?.intOrNull?.let { promptTokens = it }
                        timings["predicted_n"]?.jsonPrimitive?.intOrNull?.let { if (it > 0) genTokens = it }
                        timings["prompt_ms"]?.jsonPrimitive?.doubleOrNull?.let { prefillMs = it }
                        timings["prompt_per_second"]?.jsonPrimitive?.doubleOrNull?.let { prefillTps = it }
                        timings["predicted_ms"]?.jsonPrimitive?.doubleOrNull?.let { decodeMs = it }
                        timings["predicted_per_second"]?.jsonPrimitive?.doubleOrNull?.let { decodeTps = it }
                    }
                }
            }

            val tEnd = System.nanoTime()
            val totalMs = (tEnd - tStart) / 1_000_000.0
            val ttftMs = if (tFirstToken > 0L) (tFirstToken - tStart) / 1_000_000.0 else totalMs
            if (decodeMs <= 0.0 && tFirstToken > 0L) {
                decodeMs = ((tEnd - tFirstToken) / 1_000_000.0).coerceAtLeast(1.0)
            }
            if (decodeTps <= 0.0 && genTokens > 1 && decodeMs > 0.0) {
                decodeTps = (genTokens - 1) / (decodeMs / 1000.0)
            }

            GenerateResponse(
                ok = true,
                cancelled = cancelled.get(),
                promptTokens = promptTokens,
                genTokens = genTokens,
                prefillMs = prefillMs,
                prefillTps = prefillTps,
                decodeMs = decodeMs,
                decodeTps = decodeTps,
                ttftMs = ttftMs,
                text = fullText.toString()
            )
        } catch (t: Throwable) {
            if (cancelled.get()) {
                GenerateResponse(ok = true, cancelled = true, text = fullText.toString(), genTokens = genTokens)
            } else {
                GenerateResponse(
                    ok = false,
                    error = "Conexión interrumpida con llama-server ($base): ${t.message ?: t::class.java.simpleName}"
                )
            }
        } finally {
            activeConn.compareAndSet(conn, null)
            runCatching { conn?.disconnect() }
        }
    }
}
