package com.fold4llm.watchbridge.protocol

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

data class AuthKeyScanResult(
    val deviceSummary: String,
    val osSummary: String,
    val foundKeys: List<String>,
    val scannedDirs: List<String>,
    val guidance: String
)

/**
 * Inspects Xiaomi Mi Fitness / Xiaomi Wear directories and system info to help locate
 * the 16-byte (32-hex) AuthKey documented by Gadgetbridge for Xiaomi Vela watches.
 */
object AuthKeyHelper {
    private val keyRegexes = listOf(
        Regex("""(?:authKey|auth_key|token|encryptKey)["':=\s]+(0x)?([0-9a-fA-F]{32})\b"""),
        Regex("""\b0x([0-9a-fA-F]{32})\b""")
    )

    fun scanMiFitness(ctx: Context): AuthKeyScanResult {
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val hyperOs = readSystemProp("ro.mi.os.version.name")
            .ifBlank { readSystemProp("ro.miui.ui.version.name") }
        val osStr = buildString {
            append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            if (hyperOs.isNotBlank()) append(" · $hyperOs")
        }

        val sd = Environment.getExternalStorageDirectory()
        val candidateDirs = listOf(
            File(sd, "Android/data/com.mi.health/files/log"),
            File(sd, "Android/data/com.mi.health/files"),
            File(sd, "Android/data/com.xiaomi.wearable/files/log"),
            File(sd, "Android/data/com.xiaomi.wearable/files"),
            File(sd, "Download")
        )

        val scanned = mutableListOf<String>()
        val keys = linkedSetOf<String>()
        for (dir in candidateDirs) {
            val readable = dir.exists() && dir.canRead()
            scanned.add("${dir.path.removePrefix(sd.path)} (${if (readable) "OK" else "restringido/no existe"})")
            if (!readable) continue
            dir.listFiles()?.take(30)?.forEach { f ->
                if (f.isFile && f.length() in 1L..2_000_000L) {
                    val lower = f.name.lowercase()
                    if (lower.endsWith(".log") || lower.endsWith(".txt") || lower.endsWith(".json") || lower.contains("xiaomi") || lower.contains("fitness") || lower.contains("auth")) {
                        runCatching {
                            val content = f.readText()
                            keyRegexes.forEach { rx ->
                                rx.findAll(content).forEach { m ->
                                    val hex = m.groupValues.last().lowercase()
                                    if (hex.length == 32 && hex.toSet().size > 2) {
                                        keys.add("0x$hex")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val guidance = if (keys.isNotEmpty()) {
            "Clave(s) detectada(s) automáticamente en los registros locales. Toca una para aplicarla."
        } else if (Build.VERSION.SDK_INT >= 30) {
            "En Android ${Build.VERSION.RELEASE} (scoped storage), Android restringe /Android/data/com.mi.health. " +
                "Según la guía de Gadgetbridge: 1) Usa Xiaomi Cloud Token Extractor (o Mi Fitness mod de m0tral) " +
                "para exportar tu AuthKey de 32 hex, o 2) Guarda un .txt con la clave en /Download y vuelve a escanear."
        } else {
            "No se encontraron logs de Mi Fitness con AuthKey. Empareja primero el reloj con Mi Fitness o usa la guía de Gadgetbridge."
        }

        return AuthKeyScanResult(
            deviceSummary = model,
            osSummary = osStr,
            foundKeys = keys.toList(),
            scannedDirs = scanned,
            guidance = guidance
        )
    }

    private fun readSystemProp(key: String): String {
        return runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("getprop", key))
            p.inputStream.bufferedReader().readText().trim()
        }.getOrDefault("")
    }
}
