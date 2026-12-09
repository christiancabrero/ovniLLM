package com.fold4llm.app.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

enum class CodeRuntime {
    HTML_WEBVIEW,
    PHP,
    PYTHON
}

data class CodeExecutionResult(
    val runtime: CodeRuntime,
    val stdout: String,
    val htmlPreview: String? = null,
    val error: String? = null,
    val elapsedMs: Long = 0L
)

object CodeInterpreter {
    fun detectRuntime(langTag: String, code: String): CodeRuntime? {
        val l = langTag.trim().lowercase(Locale.ROOT)
        return when {
            l in setOf("html", "htm", "svg", "xml-html") -> CodeRuntime.HTML_WEBVIEW
            l in setOf("js", "javascript", "jsx") -> CodeRuntime.HTML_WEBVIEW
            l in setOf("php", "phtml") -> CodeRuntime.PHP
            l in setOf("python", "py", "python3") -> CodeRuntime.PYTHON
            l.isBlank() && code.contains("<?php") -> CodeRuntime.PHP
            l.isBlank() && (code.contains("<html", ignoreCase = true) || code.contains("<div", ignoreCase = true) || code.contains("<svg", ignoreCase = true)) -> CodeRuntime.HTML_WEBVIEW
            else -> null
        }
    }

    fun execute(langTag: String, code: String): CodeExecutionResult {
        val runtime = detectRuntime(langTag, code) ?: return CodeExecutionResult(
            runtime = CodeRuntime.PYTHON,
            stdout = "",
            error = "Lenguaje no ejecutable: $langTag"
        )
        val t0 = System.currentTimeMillis()
        return when (runtime) {
            CodeRuntime.HTML_WEBVIEW -> {
                val l = langTag.trim().lowercase(Locale.ROOT)
                val html = if (l in setOf("js", "javascript")) {
                    """
                    <!DOCTYPE html>
                    <html><head><meta charset="utf-8"><style>
                      body { background:#0B0F14; color:#E2E8F0; font-family:monospace; padding:12px; font-size:13px; }
                      pre { white-space:pre-wrap; margin:0; }
                    </style></head><body>
                      <pre id="out"></pre>
                      <script>
                        const out = document.getElementById('out');
                        const origLog = console.log;
                        console.log = (...a) => { out.textContent += a.map(x => typeof x === 'object' ? JSON.stringify(x, null, 2) : String(x)).join(' ') + '\n'; origLog(...a); };
                        try {
                          $code
                        } catch (e) {
                          out.textContent += 'Error: ' + e.message + '\n';
                        }
                      </script>
                    </body></html>
                    """.trimIndent()
                } else {
                    code
                }
                CodeExecutionResult(
                    runtime = CodeRuntime.HTML_WEBVIEW,
                    stdout = "",
                    htmlPreview = html,
                    elapsedMs = System.currentTimeMillis() - t0
                )
            }
            CodeRuntime.PHP -> {
                runCatching {
                    val out = MiniPhpInterpreter().run(code)
                    val looksHtml = Regex("<(html|body|div|table|h[1-6]|p|ul|ol|li|span|svg|style|form|button)\\b", RegexOption.IGNORE_CASE).containsMatchIn(out)
                    CodeExecutionResult(
                        runtime = CodeRuntime.PHP,
                        stdout = out,
                        htmlPreview = if (looksHtml) out else null,
                        elapsedMs = System.currentTimeMillis() - t0
                    )
                }.getOrElse { e ->
                    CodeExecutionResult(
                        runtime = CodeRuntime.PHP,
                        stdout = "",
                        error = e.message ?: e::class.java.simpleName,
                        elapsedMs = System.currentTimeMillis() - t0
                    )
                }
            }
            CodeRuntime.PYTHON -> {
                runCatching {
                    val out = MiniPythonInterpreter().run(code)
                    CodeExecutionResult(
                        runtime = CodeRuntime.PYTHON,
                        stdout = out,
                        elapsedMs = System.currentTimeMillis() - t0
                    )
                }.getOrElse { e ->
                    CodeExecutionResult(
                        runtime = CodeRuntime.PYTHON,
                        stdout = "",
                        error = e.message ?: e::class.java.simpleName,
                        elapsedMs = System.currentTimeMillis() - t0
                    )
                }
            }
        }
    }
}

// ============================================================================================
// Lightweight 100% Offline PHP Evaluator (mixed HTML + <?php ... ?>)
// ============================================================================================
private class MiniPhpInterpreter {
    private val output = StringBuilder()
    private val env = LinkedHashMap<String, Any?>()
    private val functions = LinkedHashMap<String, PhpFunc>()
    private var steps = 0
    private val maxSteps = 25_000

    private data class PhpFunc(val params: List<Pair<String, String?>>, val body: String)
    private class ReturnSignal(val value: Any?) : RuntimeException()

    fun run(source: String): String {
        val trimmed = source.trim()
        if (!trimmed.contains("<?")) {
            execBlock(trimmed)
            return output.toString()
        }
        var idx = 0
        while (idx < source.length) {
            val open = source.indexOf("<?", idx)
            if (open < 0) {
                output.append(source.substring(idx))
                break
            }
            if (open > idx) output.append(source.substring(idx, open))
            val isShortEcho = source.startsWith("<?=", open)
            val codeStart = when {
                isShortEcho -> open + 3
                source.startsWith("<?php", open, ignoreCase = true) -> open + 5
                else -> open + 2
            }
            val close = source.indexOf("?>", codeStart)
            val block = if (close < 0) source.substring(codeStart) else source.substring(codeStart, close)
            if (isShortEcho) {
                output.append(phpToString(evalExpr(block.trim().trimEnd(';'))))
            } else {
                execBlock(block)
            }
            idx = if (close < 0) source.length else close + 2
        }
        return output.toString()
    }

    private fun tick() {
        if (++steps > maxSteps) error("Límite de ejecución excedido ($maxSteps pasos)")
    }

    private fun execBlock(code: String) {
        val stmts = splitPhpStatements(code)
        for (raw in stmts) {
            tick()
            val stmt = stripPhpComments(raw).trim()
            if (stmt.isEmpty()) continue
            execStatement(stmt)
        }
    }

    private fun execStatement(stmt: String) {
        // function declaration
        if (stmt.startsWith("function ")) {
            val m = Regex("^function\\s+([a-zA-Z_]\\w*)\\s*\\(([^)]*)\\)\\s*\\{([\\s\\S]*)\\}$").find(stmt)
            if (m != null) {
                val fname = m.groupValues[1]
                val paramsRaw = m.groupValues[2].trim()
                val params = if (paramsRaw.isEmpty()) emptyList() else paramsRaw.split(",").map { p ->
                    val parts = p.split("=", limit = 2)
                    parts[0].trim().removePrefix("$") to parts.getOrNull(1)?.trim()
                }
                functions[fname] = PhpFunc(params, m.groupValues[3])
                return
            }
        }
        if (stmt.startsWith("return")) {
            val expr = stmt.removePrefix("return").trim().trimEnd(';')
            throw ReturnSignal(if (expr.isEmpty()) null else evalExpr(expr))
        }
        if (stmt.startsWith("if")) {
            execIf(stmt)
            return
        }
        if (stmt.startsWith("while")) {
            val (cond, body) = extractParenAndBrace(stmt.removePrefix("while").trim())
            while (phpTruthy(evalExpr(cond))) {
                tick()
                execBlock(body)
            }
            return
        }
        if (stmt.startsWith("for") && !stmt.startsWith("foreach")) {
            val (header, body) = extractParenAndBrace(stmt.removePrefix("for").trim())
            val parts = splitTopLevel(header, ';')
            if (parts.size == 3) {
                if (parts[0].isNotBlank()) execStatement(parts[0].trim())
                while (parts[1].isBlank() || phpTruthy(evalExpr(parts[1].trim()))) {
                    tick()
                    execBlock(body)
                    if (parts[2].isNotBlank()) execStatement(parts[2].trim())
                }
            }
            return
        }
        if (stmt.startsWith("foreach")) {
            val (header, body) = extractParenAndBrace(stmt.removePrefix("foreach").trim())
            val m = Regex("^([\\s\\S]+?)\\s+as\\s+(?:\\$(\\w+)\\s*=>\\s*)?\\$(\\w+)$").find(header.trim())
            if (m != null) {
                val target = evalExpr(m.groupValues[1].trim())
                val keyVar = m.groupValues[2].ifBlank { null }
                val valVar = m.groupValues[3]
                when (target) {
                    is Map<*, *> -> target.forEach { (k, v) ->
                        tick()
                        if (keyVar != null) env[keyVar] = k
                        env[valVar] = v
                        execBlock(body)
                    }
                    is List<*> -> target.forEachIndexed { i, v ->
                        tick()
                        if (keyVar != null) env[keyVar] = i.toLong()
                        env[valVar] = v
                        execBlock(body)
                    }
                }
            }
            return
        }
        val clean = stmt.trimEnd(';').trim()
        if (clean.startsWith("echo ") || clean.startsWith("echo(")) {
            val rest = clean.removePrefix("echo").trim()
            val args = splitTopLevel(rest, ',')
            args.forEach { a -> output.append(phpToString(evalExpr(a.trim()))) }
            return
        }
        if (clean.startsWith("print ") || clean.startsWith("print(")) {
            val rest = clean.removePrefix("print").trim()
            output.append(phpToString(evalExpr(rest)))
            return
        }
        // Increment / decrement
        val incM = Regex("^\\$(\\w+)(\\+\\+|--)$").find(clean)
        if (incM != null) {
            val name = incM.groupValues[1]
            val cur = toDouble(env[name])
            env[name] = toNumber(if (incM.groupValues[2] == "++") cur + 1 else cur - 1)
            return
        }
        // Array append $arr[] = expr
        val appM = Regex("^\\$(\\w+)\\[\\]\\s*=\\s*([\\s\\S]+)$").find(clean)
        if (appM != null) {
            val name = appM.groupValues[1]
            val list = (env[name] as? MutableList<Any?>) ?: mutableListOf<Any?>().also { env[name] = it }
            list.add(evalExpr(appM.groupValues[2].trim()))
            return
        }
        // Compound or simple assignment
        val assignM = Regex("^\\$(\\w+)\\s*(\\+=|-=|\\*=|/=|\\.=|=)\\s*([\\s\\S]+)$").find(clean)
        if (assignM != null) {
            val name = assignM.groupValues[1]
            val op = assignM.groupValues[2]
            val rhs = evalExpr(assignM.groupValues[3].trim())
            env[name] = when (op) {
                "=" -> rhs
                ".=" -> phpToString(env[name]) + phpToString(rhs)
                "+=" -> toNumber(toDouble(env[name]) + toDouble(rhs))
                "-=" -> toNumber(toDouble(env[name]) - toDouble(rhs))
                "*=" -> toNumber(toDouble(env[name]) * toDouble(rhs))
                "/=" -> toNumber(toDouble(env[name]) / toDouble(rhs))
                else -> rhs
            }
            return
        }
        // Expression statement (e.g. function call)
        evalExpr(clean)
    }

    private fun execIf(stmt: String) {
        var rest = stmt.trim()
        while (rest.isNotEmpty()) {
            if (rest.startsWith("if") || rest.startsWith("elseif") || rest.startsWith("else if")) {
                val afterKw = when {
                    rest.startsWith("elseif") -> rest.removePrefix("elseif").trim()
                    rest.startsWith("else if") -> rest.removePrefix("else if").trim()
                    else -> rest.removePrefix("if").trim()
                }
                val (cond, body, tail) = extractParenBraceTail(afterKw)
                if (phpTruthy(evalExpr(cond))) {
                    execBlock(body)
                    return
                }
                rest = tail.trim()
            } else if (rest.startsWith("else")) {
                val afterElse = rest.removePrefix("else").trim()
                if (afterElse.startsWith("{")) {
                    val end = findMatching(afterElse, 0, '{', '}')
                    execBlock(afterElse.substring(1, end))
                } else {
                    execStatement(afterElse)
                }
                return
            } else {
                break
            }
        }
    }

    private fun evalExpr(raw: String): Any? {
        tick()
        var s = raw.trim()
        if (s.isEmpty()) return null
        while (s.startsWith("(") && s.endsWith(")") && findMatching(s, 0, '(', ')') == s.length - 1) {
            s = s.substring(1, s.length - 1).trim()
        }
        // Ternary
        val qIdx = findTopLevelOp(s, "?")
        if (qIdx > 0) {
            val cIdx = findTopLevelOp(s.substring(qIdx + 1), ":")
            if (cIdx > 0) {
                val cond = evalExpr(s.substring(0, qIdx))
                val tPart = s.substring(qIdx + 1, qIdx + 1 + cIdx)
                val fPart = s.substring(qIdx + 1 + cIdx + 1)
                return if (phpTruthy(cond)) evalExpr(tPart) else evalExpr(fPart)
            }
        }
        // Logical OR / AND
        findTopLevelOp(s, "||").let { if (it > 0) return phpTruthy(evalExpr(s.substring(0, it))) || phpTruthy(evalExpr(s.substring(it + 2))) }
        findTopLevelOp(s, "&&").let { if (it > 0) return phpTruthy(evalExpr(s.substring(0, it))) && phpTruthy(evalExpr(s.substring(it + 2))) }
        // Comparisons
        for (op in listOf("===", "!==", "==", "!=", "<=", ">=", "<", ">")) {
            val idx = findTopLevelOp(s, op)
            if (idx > 0) {
                val l = evalExpr(s.substring(0, idx))
                val r = evalExpr(s.substring(idx + op.length))
                return when (op) {
                    "===", "==" -> phpToString(l) == phpToString(r) || (l is Number && r is Number && l.toDouble() == r.toDouble())
                    "!==", "!=" -> !(phpToString(l) == phpToString(r) || (l is Number && r is Number && l.toDouble() == r.toDouble()))
                    "<=" -> toDouble(l) <= toDouble(r)
                    ">=" -> toDouble(l) >= toDouble(r)
                    "<" -> toDouble(l) < toDouble(r)
                    ">" -> toDouble(l) > toDouble(r)
                    else -> false
                }
            }
        }
        // String concatenation '.' (avoid decimals like 3.14)
        val dotIdx = findTopLevelConcatDot(s)
        if (dotIdx > 0) {
            return phpToString(evalExpr(s.substring(0, dotIdx))) + phpToString(evalExpr(s.substring(dotIdx + 1)))
        }
        // Additive + -
        val addIdx = findLastTopLevelAdditive(s)
        if (addIdx > 0) {
            val op = s[addIdx]
            val l = toDouble(evalExpr(s.substring(0, addIdx)))
            val r = toDouble(evalExpr(s.substring(addIdx + 1)))
            return toNumber(if (op == '+') l + r else l - r)
        }
        // Multiplicative * / %
        val mulIdx = findLastTopLevelMul(s)
        if (mulIdx > 0) {
            val op = s[mulIdx]
            val l = toDouble(evalExpr(s.substring(0, mulIdx)))
            val r = toDouble(evalExpr(s.substring(mulIdx + 1)))
            return toNumber(
                when (op) {
                    '*' -> l * r
                    '/' -> l / r
                    '%' -> l % r
                    else -> 0.0
                }
            )
        }
        if (s.startsWith("!")) return !phpTruthy(evalExpr(s.substring(1)))
        if (s.startsWith("-") && s.length > 1) return toNumber(-toDouble(evalExpr(s.substring(1))))

        // String literals
        if ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) {
            val inner = s.substring(1, s.length - 1)
            return if (s.startsWith("\"")) interpolatePhpString(inner) else inner
        }
        // Array literal [...] or array(...)
        if (s.startsWith("[") && s.endsWith("]")) {
            return parsePhpArray(s.substring(1, s.length - 1))
        }
        if (s.startsWith("array(") && s.endsWith(")")) {
            return parsePhpArray(s.substring(6, s.length - 1))
        }
        // Constants / literals
        if (s.equals("true", ignoreCase = true)) return true
        if (s.equals("false", ignoreCase = true)) return false
        if (s.equals("null", ignoreCase = true)) return null
        s.toLongOrNull()?.let { return it }
        s.toDoubleOrNull()?.let { return it }

        // Indexed access $var[expr]
        val idxM = Regex("^\\$(\\w+)\\[([\\s\\S]+)\\]$").find(s)
        if (idxM != null) {
            val container = env[idxM.groupValues[1]]
            val key = evalExpr(idxM.groupValues[2])
            return when (container) {
                is List<*> -> container.getOrNull(toDouble(key).toInt())
                is Map<*, *> -> container[key] ?: container[phpToString(key)]
                is String -> container.getOrNull(toDouble(key).toInt())?.toString()
                else -> null
            }
        }
        // Variable
        if (s.startsWith("$") && Regex("^\\$\\w+$").matches(s)) {
            return env[s.substring(1)]
        }
        // Function call
        val fnM = Regex("^([a-zA-Z_]\\w*)\\(([\\s\\S]*)\\)$").find(s)
        if (fnM != null) {
            val name = fnM.groupValues[1]
            val argStr = fnM.groupValues[2].trim()
            val args = if (argStr.isEmpty()) emptyList() else splitTopLevel(argStr, ',').map { evalExpr(it) }
            return callPhpFunction(name, args)
        }
        return s
    }

    private fun parsePhpArray(inner: String): Any {
        val items = splitTopLevel(inner, ',').map { it.trim() }.filter { it.isNotEmpty() }
        if (items.any { findTopLevelOp(it, "=>") > 0 }) {
            val map = LinkedHashMap<Any?, Any?>()
            var autoIdx = 0L
            for (item in items) {
                val arrow = findTopLevelOp(item, "=>")
                if (arrow > 0) {
                    map[evalExpr(item.substring(0, arrow))] = evalExpr(item.substring(arrow + 2))
                } else {
                    map[autoIdx++] = evalExpr(item)
                }
            }
            return map
        }
        return items.map { evalExpr(it) }.toMutableList()
    }

    private fun interpolatePhpString(raw: String): String {
        val unescaped = raw
            .replace("\\n", "\n")
            .replace("\\t", "\t")
            .replace("\\r", "\r")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
        return Regex("\\{\\$(\\w+)\\}|\\$(\\w+)").replace(unescaped) { m ->
            val key = m.groupValues[1].ifBlank { m.groupValues[2] }
            phpToString(env[key])
        }
    }

    private fun callPhpFunction(name: String, args: List<Any?>): Any? {
        functions[name]?.let { fn ->
            val saved = LinkedHashMap(env)
            fn.params.forEachIndexed { i, (pName, defExpr) ->
                env[pName] = if (i < args.size) args[i] else defExpr?.let { evalExpr(it) }
            }
            val ret = try {
                execBlock(fn.body)
                null
            } catch (r: ReturnSignal) {
                r.value
            } finally {
                env.clear()
                env.putAll(saved)
            }
            return ret
        }
        return when (name.lowercase(Locale.ROOT)) {
            "strlen" -> phpToString(args.getOrNull(0)).length.toLong()
            "strtoupper" -> phpToString(args.getOrNull(0)).uppercase(Locale.ROOT)
            "strtolower" -> phpToString(args.getOrNull(0)).lowercase(Locale.ROOT)
            "trim" -> phpToString(args.getOrNull(0)).trim()
            "str_replace" -> phpToString(args.getOrNull(2)).replace(phpToString(args.getOrNull(0)), phpToString(args.getOrNull(1)))
            "substr" -> {
                val str = phpToString(args.getOrNull(0))
                val start = toDouble(args.getOrNull(1)).toInt().coerceIn(0, str.length)
                val len = args.getOrNull(2)?.let { toDouble(it).toInt() }
                if (len == null) str.substring(start) else str.substring(start, (start + len).coerceIn(start, str.length))
            }
            "explode" -> phpToString(args.getOrNull(1)).split(phpToString(args.getOrNull(0))).toMutableList()
            "implode", "join" -> {
                val sep = phpToString(args.getOrNull(0))
                val list = args.getOrNull(1)
                when (list) {
                    is List<*> -> list.joinToString(sep) { phpToString(it) }
                    is Map<*, *> -> list.values.joinToString(sep) { phpToString(it) }
                    else -> ""
                }
            }
            "count", "sizeof" -> when (val x = args.getOrNull(0)) {
                is List<*> -> x.size.toLong()
                is Map<*, *> -> x.size.toLong()
                else -> 0L
            }
            "array_sum" -> when (val x = args.getOrNull(0)) {
                is List<*> -> toNumber(x.sumOf { toDouble(it) })
                is Map<*, *> -> toNumber(x.values.sumOf { toDouble(it) })
                else -> 0L
            }
            "range" -> {
                val a = toDouble(args.getOrNull(0)).toInt()
                val b = toDouble(args.getOrNull(1)).toInt()
                val step = args.getOrNull(2)?.let { toDouble(it).toInt().coerceAtLeast(1) } ?: 1
                (a..b step step).map { it.toLong() }.toMutableList()
            }
            "abs" -> toNumber(abs(toDouble(args.getOrNull(0))))
            "sqrt" -> sqrt(toDouble(args.getOrNull(0)))
            "pow" -> toNumber(toDouble(args.getOrNull(0)).pow(toDouble(args.getOrNull(1))))
            "round" -> {
                val v = toDouble(args.getOrNull(0))
                val p = args.getOrNull(1)?.let { toDouble(it).toInt() } ?: 0
                if (p <= 0) v.roundToLong() else {
                    val f = 10.0.pow(p)
                    kotlin.math.round(v * f) / f
                }
            }
            "floor" -> floor(toDouble(args.getOrNull(0))).toLong()
            "ceil" -> ceil(toDouble(args.getOrNull(0))).toLong()
            "min" -> toNumber(args.minOfOrNull { toDouble(it) } ?: 0.0)
            "max" -> toNumber(args.maxOfOrNull { toDouble(it) } ?: 0.0)
            "rand", "mt_rand" -> {
                val lo = args.getOrNull(0)?.let { toDouble(it).toInt() } ?: 0
                val hi = args.getOrNull(1)?.let { toDouble(it).toInt() } ?: 100
                Random.nextInt(lo, (hi + 1).coerceAtLeast(lo + 1)).toLong()
            }
            "date" -> {
                val fmt = phpToString(args.getOrNull(0))
                    .replace("Y", "yyyy").replace("m", "MM").replace("d", "dd")
                    .replace("H", "HH").replace("i", "mm").replace("s", "ss")
                runCatching { SimpleDateFormat(fmt, Locale.US).format(Date()) }.getOrDefault(Date().toString())
            }
            "number_format" -> {
                val v = toDouble(args.getOrNull(0))
                val dec = args.getOrNull(1)?.let { toDouble(it).toInt() } ?: 0
                String.format(Locale.US, "%.${dec}f", v)
            }
            "htmlspecialchars" -> phpToString(args.getOrNull(0))
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
            "nl2br" -> phpToString(args.getOrNull(0)).replace("\n", "<br>\n")
            "json_encode" -> toJsonString(args.getOrNull(0))
            "print_r", "var_dump" -> {
                val s = toJsonString(args.getOrNull(0))
                output.append(s).append("\n")
                true
            }
            "is_array" -> args.getOrNull(0) is List<*> || args.getOrNull(0) is Map<*, *>
            "is_numeric" -> args.getOrNull(0) is Number || phpToString(args.getOrNull(0)).toDoubleOrNull() != null
            "empty" -> !phpTruthy(args.getOrNull(0))
            "isset" -> args.getOrNull(0) != null
            else -> null
        }
    }

    private fun toJsonString(v: Any?): String = when (v) {
        null -> "null"
        is Boolean, is Number -> v.toString()
        is String -> "\"${v.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        is List<*> -> v.joinToString(", ", "[", "]") { toJsonString(it) }
        is Map<*, *> -> v.entries.joinToString(", ", "{", "}") { (k, vl) -> "${toJsonString(phpToString(k))}: ${toJsonString(vl)}" }
        else -> toJsonString(v.toString())
    }

    private fun phpTruthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty() && v != "0"
        is List<*> -> v.isNotEmpty()
        is Map<*, *> -> v.isNotEmpty()
        else -> true
    }

    private fun phpToString(v: Any?): String = when (v) {
        null -> ""
        is Boolean -> if (v) "1" else ""
        is Double -> if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
        is List<*> -> v.joinToString(", ", "[", "]") { phpToString(it) }
        is Map<*, *> -> v.entries.joinToString(", ", "{", "}") { "${it.key}: ${phpToString(it.value)}" }
        else -> v.toString()
    }

    private fun toDouble(v: Any?): Double = when (v) {
        is Number -> v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        is String -> v.trim().toDoubleOrNull() ?: 0.0
        else -> 0.0
    }

    private fun toNumber(d: Double): Any = if (!d.isNaN() && !d.isInfinite() && d == d.toLong().toDouble()) d.toLong() else d

    private fun stripPhpComments(s: String): String {
        return s.replace(Regex("(?s)/\\*.*?\\*/"), "")
            .lines()
            .joinToString("\n") { line ->
                var inQ = '\u0000'
                var cut = line.length
                for (i in line.indices) {
                    val c = line[i]
                    if (inQ != '\u0000') {
                        if (c == inQ && (i == 0 || line[i - 1] != '\\')) inQ = '\u0000'
                    } else if (c == '"' || c == '\'') {
                        inQ = c
                    } else if (c == '/' && i + 1 < line.length && line[i + 1] == '/') {
                        cut = i; break
                    }
                }
                line.substring(0, cut)
            }
    }

    private fun splitPhpStatements(code: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var depthParen = 0
        var depthBrace = 0
        var depthBrack = 0
        var inQ = '\u0000'
        var i = 0
        while (i < code.length) {
            val c = code[i]
            cur.append(c)
            if (inQ != '\u0000') {
                if (c == inQ && (i == 0 || code[i - 1] != '\\')) inQ = '\u0000'
            } else {
                when (c) {
                    '"', '\'' -> inQ = c
                    '(' -> depthParen++
                    ')' -> depthParen = (depthParen - 1).coerceAtLeast(0)
                    '[' -> depthBrack++
                    ']' -> depthBrack = (depthBrack - 1).coerceAtLeast(0)
                    '{' -> depthBrace++
                    '}' -> {
                        depthBrace = (depthBrace - 1).coerceAtLeast(0)
                        if (depthBrace == 0 && depthParen == 0 && depthBrack == 0) {
                            // Look ahead for else / elseif
                            val ahead = code.substring(i + 1).trimStart()
                            if (!ahead.startsWith("else")) {
                                out.add(cur.toString())
                                cur.clear()
                            }
                        }
                    }
                    ';' -> if (depthBrace == 0 && depthParen == 0 && depthBrack == 0) {
                        out.add(cur.toString())
                        cur.clear()
                    }
                }
            }
            i++
        }
        if (cur.toString().isNotBlank()) out.add(cur.toString())
        return out
    }

    private fun extractParenAndBrace(s: String): Pair<String, String> {
        val (p, b, _) = extractParenBraceTail(s)
        return p to b
    }

    private fun extractParenBraceTail(s: String): Triple<String, String, String> {
        val pStart = s.indexOf('(')
        val pEnd = findMatching(s, pStart, '(', ')')
        val cond = s.substring(pStart + 1, pEnd)
        val after = s.substring(pEnd + 1).trimStart()
        return if (after.startsWith("{")) {
            val bEnd = findMatching(after, 0, '{', '}')
            Triple(cond, after.substring(1, bEnd), after.substring(bEnd + 1))
        } else {
            val semi = after.indexOf(';')
            if (semi >= 0) Triple(cond, after.substring(0, semi + 1), after.substring(semi + 1))
            else Triple(cond, after, "")
        }
    }
}

// ============================================================================================
// Lightweight 100% Offline Python 3 Evaluator
// ============================================================================================
private class MiniPythonInterpreter {
    private val output = StringBuilder()
    private val globals = LinkedHashMap<String, Any?>()
    private val functions = LinkedHashMap<String, PyFunc>()
    private var steps = 0
    private val maxSteps = 25_000

    private data class PyFunc(val params: List<Pair<String, String?>>, val bodyLines: List<String>)
    private class PyReturn(val value: Any?) : RuntimeException()
    private class PyBreak : RuntimeException()
    private class PyContinue : RuntimeException()

    fun run(source: String): String {
        val lines = source.replace("\r\n", "\n").split("\n")
        execLines(lines, 0, lines.size, globals)
        return output.toString()
    }

    private fun tick() {
        if (++steps > maxSteps) error("Límite de ejecución excedido ($maxSteps pasos)")
    }

    private fun indentOf(line: String): Int {
        var n = 0
        for (c in line) {
            if (c == ' ') n++
            else if (c == '\t') n += 4
            else break
        }
        return n
    }

    private fun stripPyComment(line: String): String {
        var inQ = '\u0000'
        for (i in line.indices) {
            val c = line[i]
            if (inQ != '\u0000') {
                if (c == inQ && (i == 0 || line[i - 1] != '\\')) inQ = '\u0000'
            } else if (c == '"' || c == '\'') {
                inQ = c
            } else if (c == '#') {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun collectBlock(lines: List<String>, startIdx: Int, parentIndent: Int): Pair<List<String>, Int> {
        val block = mutableListOf<String>()
        var i = startIdx
        while (i < lines.size) {
            val cleaned = stripPyComment(lines[i])
            if (cleaned.isBlank()) {
                i++
                continue
            }
            if (indentOf(cleaned) <= parentIndent) break
            block.add(lines[i])
            i++
        }
        return block to i
    }

    private fun execLines(lines: List<String>, from: Int, to: Int, env: MutableMap<String, Any?>) {
        var i = from
        while (i < to) {
            tick()
            val cleaned = stripPyComment(lines[i])
            val trimmed = cleaned.trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            val ind = indentOf(cleaned)

            if (trimmed == "pass") { i++; continue }
            if (trimmed == "break") throw PyBreak()
            if (trimmed == "continue") throw PyContinue()
            if (trimmed.startsWith("import ") || trimmed.startsWith("from ")) { i++; continue }

            if (trimmed.startsWith("def ")) {
                val m = Regex("^def\\s+([a-zA-Z_]\\w*)\\s*\\(([^)]*)\\)\\s*:$").find(trimmed)
                val (block, nextI) = collectBlock(lines, i + 1, ind)
                if (m != null) {
                    val fname = m.groupValues[1]
                    val pRaw = m.groupValues[2].trim()
                    val params = if (pRaw.isEmpty()) emptyList() else splitTopLevel(pRaw, ',').map { p ->
                        val parts = p.split("=", limit = 2)
                        parts[0].trim() to parts.getOrNull(1)?.trim()
                    }
                    functions[fname] = PyFunc(params, block)
                }
                i = nextI
                continue
            }

            if (trimmed.startsWith("if ") && trimmed.endsWith(":")) {
                val branches = mutableListOf<Pair<String?, List<String>>>()
                val cond0 = trimmed.removePrefix("if ").removeSuffix(":").trim()
                val (b0, next0) = collectBlock(lines, i + 1, ind)
                branches.add(cond0 to b0)
                var cur = next0
                while (cur < to) {
                    val cClean = stripPyComment(lines[cur])
                    val cTrim = cClean.trim()
                    if (cTrim.isEmpty()) { cur++; continue }
                    if (indentOf(cClean) != ind) break
                    if (cTrim.startsWith("elif ") && cTrim.endsWith(":")) {
                        val cCond = cTrim.removePrefix("elif ").removeSuffix(":").trim()
                        val (cb, nIdx) = collectBlock(lines, cur + 1, ind)
                        branches.add(cCond to cb)
                        cur = nIdx
                    } else if (cTrim == "else:") {
                        val (cb, nIdx) = collectBlock(lines, cur + 1, ind)
                        branches.add(null to cb)
                        cur = nIdx
                        break
                    } else break
                }
                for ((cond, body) in branches) {
                    if (cond == null || pyTruthy(evalExpr(cond, env))) {
                        execLines(body, 0, body.size, env)
                        break
                    }
                }
                i = cur
                continue
            }

            if (trimmed.startsWith("for ") && trimmed.endsWith(":")) {
                val m = Regex("^for\\s+([\\w,\\s]+?)\\s+in\\s+(.+):$").find(trimmed)
                val (block, nextI) = collectBlock(lines, i + 1, ind)
                if (m != null) {
                    val vars = m.groupValues[1].split(",").map { it.trim() }
                    val iterable = toPyList(evalExpr(m.groupValues[2].trim(), env))
                    for (item in iterable) {
                        tick()
                        if (vars.size == 1) {
                            env[vars[0]] = item
                        } else if (item is List<*>) {
                            vars.forEachIndexed { idx, vn -> env[vn] = item.getOrNull(idx) }
                        }
                        try {
                            execLines(block, 0, block.size, env)
                        } catch (_: PyContinue) {
                            continue
                        } catch (_: PyBreak) {
                            break
                        }
                    }
                }
                i = nextI
                continue
            }

            if (trimmed.startsWith("while ") && trimmed.endsWith(":")) {
                val cond = trimmed.removePrefix("while ").removeSuffix(":").trim()
                val (block, nextI) = collectBlock(lines, i + 1, ind)
                while (pyTruthy(evalExpr(cond, env))) {
                    tick()
                    try {
                        execLines(block, 0, block.size, env)
                    } catch (_: PyContinue) {
                        continue
                    } catch (_: PyBreak) {
                        break
                    }
                }
                i = nextI
                continue
            }

            if (trimmed == "try:") {
                val (tryBlock, afterTry) = collectBlock(lines, i + 1, ind)
                var cur = afterTry
                var exceptBlock: List<String>? = null
                if (cur < to && stripPyComment(lines[cur]).trim().startsWith("except")) {
                    val (eb, nIdx) = collectBlock(lines, cur + 1, ind)
                    exceptBlock = eb
                    cur = nIdx
                }
                try {
                    execLines(tryBlock, 0, tryBlock.size, env)
                } catch (r: PyReturn) {
                    throw r
                } catch (_: Throwable) {
                    if (exceptBlock != null) execLines(exceptBlock, 0, exceptBlock.size, env)
                }
                i = cur
                continue
            }

            if (trimmed.startsWith("return")) {
                val expr = trimmed.removePrefix("return").trim()
                throw PyReturn(if (expr.isEmpty()) null else evalExpr(expr, env))
            }

            // Assignment (avoid == != <= >=)
            val augM = Regex("^([a-zA-Z_]\\w*)\\s*(\\+=|-=|\\*=|/=|//=|%=)\\s*(.+)$").find(trimmed)
            if (augM != null) {
                val vn = augM.groupValues[1]
                val op = augM.groupValues[2]
                val rhs = evalExpr(augM.groupValues[3], env)
                val lhs = env[vn]
                env[vn] = when (op) {
                    "+=" -> pyAdd(lhs, rhs)
                    "-=" -> toPyNum(toDouble(lhs) - toDouble(rhs))
                    "*=" -> toPyNum(toDouble(lhs) * toDouble(rhs))
                    "/=" -> toDouble(lhs) / toDouble(rhs)
                    "//=" -> floor(toDouble(lhs) / toDouble(rhs)).toLong()
                    "%=" -> toPyNum(toDouble(lhs) % toDouble(rhs))
                    else -> rhs
                }
                i++
                continue
            }

            val eqIdx = findTopLevelSingleEquals(trimmed)
            if (eqIdx > 0) {
                val lhsRaw = trimmed.substring(0, eqIdx).trim()
                val rhsVal = evalExpr(trimmed.substring(eqIdx + 1).trim(), env)
                val idxAssign = Regex("^([a-zA-Z_]\\w*)\\[(.+)\\]$").find(lhsRaw)
                if (idxAssign != null) {
                    val container = env[idxAssign.groupValues[1]]
                    val key = evalExpr(idxAssign.groupValues[2], env)
                    if (container is MutableMap<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        (container as MutableMap<Any?, Any?>)[key] = rhsVal
                    } else if (container is MutableList<*>) {
                        val idx = toDouble(key).toInt()
                        val realIdx = if (idx < 0) container.size + idx else idx
                        if (realIdx in container.indices) {
                            @Suppress("UNCHECKED_CAST")
                            (container as MutableList<Any?>)[realIdx] = rhsVal
                        }
                    }
                } else if (lhsRaw.contains(",")) {
                    val names = lhsRaw.split(",").map { it.trim() }
                    val vals = toPyList(rhsVal)
                    names.forEachIndexed { idx, vn -> env[vn] = vals.getOrNull(idx) }
                } else {
                    env[lhsRaw] = rhsVal
                }
                i++
                continue
            }

            evalExpr(trimmed, env)
            i++
        }
    }

    private fun evalExpr(raw: String, env: MutableMap<String, Any?>): Any? {
        tick()
        var s = raw.trim()
        if (s.isEmpty()) return null
        while (s.startsWith("(") && s.endsWith(")") && findMatching(s, 0, '(', ')') == s.length - 1) {
            s = s.substring(1, s.length - 1).trim()
        }

        // Python ternary: a if cond else b
        val ifIdx = findTopLevelWord(s, "if")
        val elseIdx = if (ifIdx > 0) findTopLevelWord(s, "else") else -1
        if (ifIdx > 0 && elseIdx > ifIdx) {
            val cond = evalExpr(s.substring(ifIdx + 2, elseIdx), env)
            return if (pyTruthy(cond)) evalExpr(s.substring(0, ifIdx), env) else evalExpr(s.substring(elseIdx + 4), env)
        }

        // Boolean or / and
        findTopLevelWord(s, "or").let { if (it > 0) return pyTruthy(evalExpr(s.substring(0, it), env)) || pyTruthy(evalExpr(s.substring(it + 2), env)) }
        findTopLevelWord(s, "and").let { if (it > 0) return pyTruthy(evalExpr(s.substring(0, it), env)) && pyTruthy(evalExpr(s.substring(it + 3), env)) }
        if (s.startsWith("not ")) return !pyTruthy(evalExpr(s.substring(4), env))

        // Comparisons
        for (op in listOf("==", "!=", "<=", ">=", "<", ">")) {
            val idx = findTopLevelOp(s, op)
            if (idx > 0) {
                val l = evalExpr(s.substring(0, idx), env)
                val r = evalExpr(s.substring(idx + op.length), env)
                return when (op) {
                    "==" -> pyEquals(l, r)
                    "!=" -> !pyEquals(l, r)
                    "<=" -> toDouble(l) <= toDouble(r)
                    ">=" -> toDouble(l) >= toDouble(r)
                    "<" -> toDouble(l) < toDouble(r)
                    ">" -> toDouble(l) > toDouble(r)
                    else -> false
                }
            }
        }
        findTopLevelWord(s, "in").let { idx ->
            if (idx > 0) {
                val needle = evalExpr(s.substring(0, idx), env)
                val hay = evalExpr(s.substring(idx + 2), env)
                return when (hay) {
                    is String -> hay.contains(pyToString(needle))
                    is List<*> -> hay.any { pyEquals(it, needle) }
                    is Map<*, *> -> hay.containsKey(needle)
                    else -> false
                }
            }
        }

        // Additive + -
        val addIdx = findLastTopLevelAdditive(s)
        if (addIdx > 0) {
            val l = evalExpr(s.substring(0, addIdx), env)
            val r = evalExpr(s.substring(addIdx + 1), env)
            return if (s[addIdx] == '+') pyAdd(l, r) else toPyNum(toDouble(l) - toDouble(r))
        }

        // Multiplicative * / // %
        val mulIdx = findLastTopLevelPyMul(s)
        if (mulIdx > 0) {
            val isFloorDiv = s[mulIdx] == '/' && mulIdx > 0 && s[mulIdx - 1] == '/'
            val opStart = if (isFloorDiv) mulIdx - 1 else mulIdx
            val l = evalExpr(s.substring(0, opStart), env)
            val r = evalExpr(s.substring(mulIdx + 1), env)
            return when {
                isFloorDiv -> floor(toDouble(l) / toDouble(r)).toLong()
                s[mulIdx] == '*' && l is String -> l.repeat(toDouble(r).toInt().coerceAtLeast(0))
                s[mulIdx] == '*' -> toPyNum(toDouble(l) * toDouble(r))
                s[mulIdx] == '/' -> toDouble(l) / toDouble(r)
                s[mulIdx] == '%' -> toPyNum(toDouble(l) % toDouble(r))
                else -> 0L
            }
        }

        // Power **
        val powIdx = findTopLevelOp(s, "**")
        if (powIdx > 0) {
            return toPyNum(toDouble(evalExpr(s.substring(0, powIdx), env)).pow(toDouble(evalExpr(s.substring(powIdx + 2), env))))
        }

        if (s.startsWith("-") && s.length > 1) return toPyNum(-toDouble(evalExpr(s.substring(1), env)))

        // f-string
        if ((s.startsWith("f\"") && s.endsWith("\"")) || (s.startsWith("f'") && s.endsWith("'"))) {
            val inner = s.substring(2, s.length - 1)
            return evalFString(inner, env)
        }
        // String literal
        if ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length - 1).replace("\\n", "\n").replace("\\t", "\t")
        }

        // List literal or list comprehension
        if (s.startsWith("[") && s.endsWith("]")) {
            val inner = s.substring(1, s.length - 1).trim()
            if (inner.isEmpty()) return mutableListOf<Any?>()
            val forPos = findTopLevelWord(inner, "for")
            if (forPos > 0) {
                val exprPart = inner.substring(0, forPos).trim()
                val rest = inner.substring(forPos + 3).trim()
                val inPos = findTopLevelWord(rest, "in")
                if (inPos > 0) {
                    val varName = rest.substring(0, inPos).trim()
                    val afterIn = rest.substring(inPos + 2).trim()
                    val ifPos = findTopLevelWord(afterIn, "if")
                    val iterExpr = if (ifPos > 0) afterIn.substring(0, ifPos).trim() else afterIn
                    val condExpr = if (ifPos > 0) afterIn.substring(ifPos + 2).trim() else null
                    val out = mutableListOf<Any?>()
                    val subEnv = LinkedHashMap(env)
                    for (item in toPyList(evalExpr(iterExpr, env))) {
                        tick()
                        subEnv[varName] = item
                        if (condExpr == null || pyTruthy(evalExpr(condExpr, subEnv))) {
                            out.add(evalExpr(exprPart, subEnv))
                        }
                    }
                    return out
                }
            }
            return splitTopLevel(inner, ',').filter { it.isNotBlank() }.map { evalExpr(it, env) }.toMutableList()
        }

        // Dict literal
        if (s.startsWith("{") && s.endsWith("}")) {
            val inner = s.substring(1, s.length - 1).trim()
            val map = LinkedHashMap<Any?, Any?>()
            if (inner.isNotEmpty()) {
                for (entry in splitTopLevel(inner, ',')) {
                    val colon = findTopLevelOp(entry, ":")
                    if (colon > 0) {
                        map[evalExpr(entry.substring(0, colon), env)] = evalExpr(entry.substring(colon + 1), env)
                    }
                }
            }
            return map
        }

        // Literals
        if (s == "True") return true
        if (s == "False") return false
        if (s == "None") return null
        s.toLongOrNull()?.let { return it }
        s.toDoubleOrNull()?.let { return it }

        // Method call obj.method(args)
        val methodDot = findTopLevelMethodDot(s)
        if (methodDot > 0) {
            val targetStr = s.substring(0, methodDot).trim()
            val right = s.substring(methodDot + 1).trim()
            val fnM = Regex("^([a-zA-Z_]\\w*)\\(([\\s\\S]*)\\)$").find(right)
            if (fnM != null) {
                val mName = fnM.groupValues[1]
                val argsRaw = fnM.groupValues[2].trim()
                val args = if (argsRaw.isEmpty()) emptyList() else splitTopLevel(argsRaw, ',').map { evalExpr(it, env) }
                if (targetStr == "math") return callMath(mName, args)
                if (targetStr == "random") return callRandom(mName, args)
                if (targetStr == "json") return callJson(mName, args)
                val target = evalExpr(targetStr, env)
                return callPyMethod(target, mName, args)
            } else if (targetStr == "math") {
                return when (right) {
                    "pi" -> PI
                    "e" -> kotlin.math.E
                    else -> null
                }
            }
        }

        // Indexing / slicing x[a:b]
        val idxOpen = findTopLevelBracket(s)
        if (idxOpen > 0 && s.endsWith("]")) {
            val base = evalExpr(s.substring(0, idxOpen), env)
            val inner = s.substring(idxOpen + 1, s.length - 1)
            if (inner.contains(":")) {
                val parts = inner.split(":")
                val startRaw = parts.getOrNull(0)?.trim().orEmpty()
                val endRaw = parts.getOrNull(1)?.trim().orEmpty()
                val stepRaw = parts.getOrNull(2)?.trim().orEmpty()
                val step = if (stepRaw.isEmpty()) 1 else toDouble(evalExpr(stepRaw, env)).toInt()
                return slicePy(base, startRaw.ifEmpty { null }?.let { toDouble(evalExpr(it, env)).toInt() }, endRaw.ifEmpty { null }?.let { toDouble(evalExpr(it, env)).toInt() }, step)
            } else {
                val key = evalExpr(inner, env)
                return when (base) {
                    is List<*> -> {
                        val idx = toDouble(key).toInt()
                        base.getOrNull(if (idx < 0) base.size + idx else idx)
                    }
                    is Map<*, *> -> base[key]
                    is String -> {
                        val idx = toDouble(key).toInt()
                        base.getOrNull(if (idx < 0) base.length + idx else idx)?.toString()
                    }
                    else -> null
                }
            }
        }

        // Function call
        val fnM = Regex("^([a-zA-Z_]\\w*)\\(([\\s\\S]*)\\)$").find(s)
        if (fnM != null) {
            val name = fnM.groupValues[1]
            val argsRaw = fnM.groupValues[2].trim()
            val args = if (argsRaw.isEmpty()) emptyList() else splitTopLevel(argsRaw, ',').map { evalExpr(it, env) }
            return callPyFunction(name, args, env)
        }

        // Variable lookup
        if (env.containsKey(s)) return env[s]
        if (globals.containsKey(s)) return globals[s]
        return s
    }

    private fun evalFString(inner: String, env: MutableMap<String, Any?>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < inner.length) {
            if (inner[i] == '{') {
                val end = findMatching(inner, i, '{', '}')
                if (end > i) {
                    val content = inner.substring(i + 1, end)
                    val fmtColon = findTopLevelOp(content, ":")
                    if (fmtColon > 0) {
                        val v = evalExpr(content.substring(0, fmtColon), env)
                        val spec = content.substring(fmtColon + 1).trim()
                        val m = Regex("^\\.(\\d+)f$").find(spec)
                        if (m != null) {
                            sb.append(String.format(Locale.US, "%.${m.groupValues[1]}f", toDouble(v)))
                        } else {
                            sb.append(pyToString(v))
                        }
                    } else {
                        sb.append(pyToString(evalExpr(content, env)))
                    }
                    i = end + 1
                    continue
                }
            }
            sb.append(inner[i])
            i++
        }
        return sb.toString().replace("\\n", "\n").replace("\\t", "\t")
    }

    private fun callPyFunction(name: String, args: List<Any?>, callerEnv: MutableMap<String, Any?>): Any? {
        functions[name]?.let { fn ->
            val local = LinkedHashMap<String, Any?>(globals)
            fn.params.forEachIndexed { idx, (pName, defExpr) ->
                local[pName] = if (idx < args.size) args[idx] else defExpr?.let { evalExpr(it, callerEnv) }
            }
            return try {
                execLines(fn.bodyLines, 0, fn.bodyLines.size, local)
                null
            } catch (r: PyReturn) {
                r.value
            }
        }
        return when (name) {
            "print" -> {
                output.append(args.joinToString(" ") { pyToString(it) }).append("\n")
                null
            }
            "len" -> when (val x = args.getOrNull(0)) {
                is String -> x.length.toLong()
                is List<*> -> x.size.toLong()
                is Map<*, *> -> x.size.toLong()
                else -> 0L
            }
            "range" -> {
                val (start, stop, step) = when (args.size) {
                    1 -> Triple(0, toDouble(args[0]).toInt(), 1)
                    2 -> Triple(toDouble(args[0]).toInt(), toDouble(args[1]).toInt(), 1)
                    else -> Triple(toDouble(args[0]).toInt(), toDouble(args[1]).toInt(), toDouble(args[2]).toInt().takeIf { it != 0 } ?: 1)
                }
                val res = mutableListOf<Any?>()
                var cur = start
                while ((step > 0 && cur < stop) || (step < 0 && cur > stop)) {
                    tick()
                    res.add(cur.toLong())
                    cur += step
                }
                res
            }
            "sum" -> toPyNum(toPyList(args.getOrNull(0)).sumOf { toDouble(it) })
            "min" -> {
                val items = if (args.size == 1 && args[0] is List<*>) toPyList(args[0]) else args
                items.minByOrNull { toDouble(it) }
            }
            "max" -> {
                val items = if (args.size == 1 && args[0] is List<*>) toPyList(args[0]) else args
                items.maxByOrNull { toDouble(it) }
            }
            "abs" -> toPyNum(abs(toDouble(args.getOrNull(0))))
            "round" -> {
                val v = toDouble(args.getOrNull(0))
                val d = args.getOrNull(1)?.let { toDouble(it).toInt() } ?: 0
                if (d <= 0) v.roundToLong() else {
                    val f = 10.0.pow(d)
                    kotlin.math.round(v * f) / f
                }
            }
            "sorted" -> toPyList(args.getOrNull(0)).sortedBy { toDouble(it) }.toMutableList()
            "reversed" -> toPyList(args.getOrNull(0)).reversed().toMutableList()
            "enumerate" -> toPyList(args.getOrNull(0)).mapIndexed { idx, v -> mutableListOf<Any?>(idx.toLong(), v) }.toMutableList()
            "zip" -> {
                val lists = args.map { toPyList(it) }
                val n = lists.minOfOrNull { it.size } ?: 0
                (0 until n).map { i -> lists.map { it[i] }.toMutableList() }.toMutableList()
            }
            "int" -> toDouble(args.getOrNull(0)).toLong()
            "float" -> toDouble(args.getOrNull(0))
            "str" -> pyToString(args.getOrNull(0))
            "bool" -> pyTruthy(args.getOrNull(0))
            "list" -> toPyList(args.getOrNull(0)).toMutableList()
            "set" -> toPyList(args.getOrNull(0)).distinct().toMutableList()
            "type" -> "<class '${args.getOrNull(0)?.let { it::class.java.simpleName.lowercase(Locale.ROOT) } ?: "NoneType"}'>"
            "chr" -> toDouble(args.getOrNull(0)).toInt().toChar().toString()
            "ord" -> pyToString(args.getOrNull(0)).firstOrNull()?.code?.toLong() ?: 0L
            "hex" -> "0x" + toDouble(args.getOrNull(0)).toLong().toString(16)
            "bin" -> "0b" + toDouble(args.getOrNull(0)).toLong().toString(2)
            "pow" -> toPyNum(toDouble(args.getOrNull(0)).pow(toDouble(args.getOrNull(1))))
            "all" -> toPyList(args.getOrNull(0)).all { pyTruthy(it) }
            "any" -> toPyList(args.getOrNull(0)).any { pyTruthy(it) }
            else -> null
        }
    }

    private fun callPyMethod(target: Any?, method: String, args: List<Any?>): Any? = when (target) {
        is String -> when (method) {
            "upper" -> target.uppercase(Locale.ROOT)
            "lower" -> target.lowercase(Locale.ROOT)
            "strip" -> target.trim()
            "split" -> if (args.isEmpty()) target.trim().split(Regex("\\s+")).toMutableList() else target.split(pyToString(args[0])).toMutableList()
            "join" -> toPyList(args.getOrNull(0)).joinToString(target) { pyToString(it) }
            "replace" -> target.replace(pyToString(args.getOrNull(0)), pyToString(args.getOrNull(1)))
            "startswith" -> target.startsWith(pyToString(args.getOrNull(0)))
            "endswith" -> target.endsWith(pyToString(args.getOrNull(0)))
            "find" -> target.indexOf(pyToString(args.getOrNull(0))).toLong()
            "title" -> target.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            else -> null
        }
        is MutableList<*> -> {
            @Suppress("UNCHECKED_CAST")
            val ml = target as MutableList<Any?>
            when (method) {
                "append" -> { ml.add(args.getOrNull(0)); null }
                "extend" -> { ml.addAll(toPyList(args.getOrNull(0))); null }
                "pop" -> if (ml.isEmpty()) null else ml.removeAt(args.getOrNull(0)?.let { toDouble(it).toInt() } ?: (ml.size - 1))
                "reverse" -> { ml.reverse(); null }
                "sort" -> { ml.sortBy { toDouble(it) }; null }
                else -> null
            }
        }
        is MutableMap<*, *> -> {
            @Suppress("UNCHECKED_CAST")
            val mm = target as MutableMap<Any?, Any?>
            when (method) {
                "keys" -> mm.keys.toMutableList()
                "values" -> mm.values.toMutableList()
                "items" -> mm.entries.map { mutableListOf<Any?>(it.key, it.value) }.toMutableList()
                "get" -> mm[args.getOrNull(0)] ?: args.getOrNull(1)
                else -> null
            }
        }
        else -> null
    }

    private fun callMath(m: String, args: List<Any?>): Any? = when (m) {
        "sqrt" -> sqrt(toDouble(args.getOrNull(0)))
        "sin" -> sin(toDouble(args.getOrNull(0)))
        "cos" -> cos(toDouble(args.getOrNull(0)))
        "tan" -> tan(toDouble(args.getOrNull(0)))
        "log" -> ln(toDouble(args.getOrNull(0)))
        "log10" -> log10(toDouble(args.getOrNull(0)))
        "exp" -> exp(toDouble(args.getOrNull(0)))
        "floor" -> floor(toDouble(args.getOrNull(0))).toLong()
        "ceil" -> ceil(toDouble(args.getOrNull(0))).toLong()
        "pow" -> toDouble(args.getOrNull(0)).pow(toDouble(args.getOrNull(1)))
        "factorial" -> (1..toDouble(args.getOrNull(0)).toInt().coerceIn(0, 20)).fold(1L) { acc, i -> acc * i }
        else -> null
    }

    private fun callRandom(m: String, args: List<Any?>): Any? = when (m) {
        "randint" -> Random.nextInt(toDouble(args.getOrNull(0)).toInt(), toDouble(args.getOrNull(1)).toInt() + 1).toLong()
        "random" -> Random.nextDouble()
        "choice" -> toPyList(args.getOrNull(0)).let { if (it.isEmpty()) null else it[Random.nextInt(it.size)] }
        else -> null
    }

    private fun callJson(m: String, args: List<Any?>): Any? = when (m) {
        "dumps" -> pyToString(args.getOrNull(0))
        else -> null
    }

    private fun slicePy(base: Any?, start: Int?, end: Int?, step: Int): Any? {
        if (base is String) {
            if (step == -1 && start == null && end == null) return base.reversed()
            val s = (start ?: 0).let { if (it < 0) base.length + it else it }.coerceIn(0, base.length)
            val e = (end ?: base.length).let { if (it < 0) base.length + it else it }.coerceIn(0, base.length)
            return if (step == 1) base.substring(s, e.coerceAtLeast(s)) else buildString {
                var i = s
                while ((step > 0 && i < e) || (step < 0 && i > e)) { append(base[i]); i += step }
            }
        }
        val list = toPyList(base)
        if (step == -1 && start == null && end == null) return list.reversed().toMutableList()
        val s = (start ?: 0).let { if (it < 0) list.size + it else it }.coerceIn(0, list.size)
        val e = (end ?: list.size).let { if (it < 0) list.size + it else it }.coerceIn(0, list.size)
        val out = mutableListOf<Any?>()
        var i = s
        while ((step > 0 && i < e) || (step < 0 && i > e)) { out.add(list[i]); i += step }
        return out
    }

    private fun pyAdd(l: Any?, r: Any?): Any = when {
        l is String || r is String -> pyToString(l) + pyToString(r)
        l is List<*> && r is List<*> -> (l + r).toMutableList()
        else -> toPyNum(toDouble(l) + toDouble(r))
    }

    private fun pyEquals(l: Any?, r: Any?): Boolean = when {
        l == null && r == null -> true
        l is Number && r is Number -> l.toDouble() == r.toDouble()
        else -> l == r
    }

    private fun pyTruthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        is List<*> -> v.isNotEmpty()
        is Map<*, *> -> v.isNotEmpty()
        else -> true
    }

    private fun pyToString(v: Any?): String = when (v) {
        null -> "None"
        is Boolean -> if (v) "True" else "False"
        is Double -> if (v == v.toLong().toDouble()) "${v.toLong()}.0" else v.toString()
        is List<*> -> v.joinToString(", ", "[", "]") { pyRepr(it) }
        is Map<*, *> -> v.entries.joinToString(", ", "{", "}") { "${pyRepr(it.key)}: ${pyRepr(it.value)}" }
        else -> v.toString()
    }

    private fun pyRepr(v: Any?): String = if (v is String) "'$v'" else pyToString(v)
    private fun toPyList(v: Any?): List<Any?> = when (v) {
        is List<*> -> v
        is Map<*, *> -> v.keys.toList()
        is String -> v.map { it.toString() }
        else -> emptyList()
    }
    private fun toDouble(v: Any?): Double = when (v) {
        is Number -> v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        is String -> v.trim().toDoubleOrNull() ?: 0.0
        else -> 0.0
    }
    private fun toPyNum(d: Double): Any = if (!d.isNaN() && !d.isInfinite() && d == d.toLong().toDouble()) d.toLong() else d
}

// ============================================================================================
// Shared Parsing Helpers
// ============================================================================================
private fun findMatching(s: String, openIdx: Int, open: Char, close: Char): Int {
    if (openIdx < 0 || openIdx >= s.length) return -1
    var depth = 0
    var inQ = '\u0000'
    for (i in openIdx until s.length) {
        val c = s[i]
        if (inQ != '\u0000') {
            if (c == inQ && (i == 0 || s[i - 1] != '\\')) inQ = '\u0000'
        } else {
            when (c) {
                '"', '\'' -> inQ = c
                open -> depth++
                close -> if (--depth == 0) return i
            }
        }
    }
    return s.length - 1
}

private fun splitTopLevel(s: String, sep: Char): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            cur.append(ch)
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> { q = ch; cur.append(ch) }
                '(' -> { p++; cur.append(ch) }
                ')' -> { p--; cur.append(ch) }
                '[' -> { b++; cur.append(ch) }
                ']' -> { b--; cur.append(ch) }
                '{' -> { c++; cur.append(ch) }
                '}' -> { c--; cur.append(ch) }
                sep -> if (p == 0 && b == 0 && c == 0) { out.add(cur.toString()); cur.clear() } else cur.append(ch)
                else -> cur.append(ch)
            }
        }
    }
    if (cur.isNotEmpty()) out.add(cur.toString())
    return out
}

private fun findTopLevelOp(s: String, op: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    var i = 0
    while (i <= s.length - op.length) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                else -> if (p == 0 && b == 0 && c == 0 && s.startsWith(op, i)) {
                    // Avoid matching single '=' inside '=='/'!='/'<='/'>='
                    if (op == "<" && s.startsWith("<=", i)) { i += 2; continue }
                    if (op == ">" && s.startsWith(">=", i)) { i += 2; continue }
                    return i
                }
            }
        }
        i++
    }
    return -1
}

private fun findTopLevelWord(s: String, word: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    var i = 0
    while (i <= s.length - word.length) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                else -> if (p == 0 && b == 0 && c == 0 && s.startsWith(word, i)) {
                    val leftOk = i == 0 || !s[i - 1].isLetterOrDigit() && s[i - 1] != '_'
                    val rightOk = i + word.length == s.length || !s[i + word.length].isLetterOrDigit() && s[i + word.length] != '_'
                    if (leftOk && rightOk) return i
                }
            }
        }
        i++
    }
    return -1
}

private fun findTopLevelConcatDot(s: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                '.' -> if (p == 0 && b == 0 && c == 0) {
                    val prevDigit = i > 0 && s[i - 1].isDigit()
                    val nextDigit = i + 1 < s.length && s[i + 1].isDigit()
                    if (!(prevDigit && nextDigit)) return i
                }
            }
        }
    }
    return -1
}

private fun findLastTopLevelAdditive(s: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    var found = -1
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                '+', '-' -> if (p == 0 && b == 0 && c == 0 && i > 0) {
                    val prev = s.substring(0, i).trimEnd().lastOrNull()
                    if (prev != null && prev !in setOf('+', '-', '*', '/', '%', '(', '[', ',', '=', '<', '>', '!', '&', '|')) {
                        found = i
                    }
                }
            }
        }
    }
    return found
}

private fun findLastTopLevelMul(s: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    var found = -1
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                '*', '/', '%' -> if (p == 0 && b == 0 && c == 0 && i > 0) found = i
            }
        }
    }
    return found
}

private fun findLastTopLevelPyMul(s: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    var found = -1
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                '*' -> if (p == 0 && b == 0 && c == 0 && i > 0 && s.getOrNull(i + 1) != '*' && s.getOrNull(i - 1) != '*') found = i
                '/', '%' -> if (p == 0 && b == 0 && c == 0 && i > 0) found = i
            }
        }
    }
    return found
}

private fun findTopLevelSingleEquals(s: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                '=' -> if (p == 0 && b == 0 && c == 0 &&
                    s.getOrNull(i + 1) != '=' &&
                    s.getOrNull(i - 1) !in setOf('=', '!', '<', '>', '+', '-', '*', '/', '%')
                ) return i
            }
        }
    }
    return -1
}

private fun findTopLevelMethodDot(s: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    var found = -1
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> b++; ']' -> b--
                '{' -> c++; '}' -> c--
                '.' -> if (p == 0 && b == 0 && c == 0) {
                    val prevDigit = i > 0 && s[i - 1].isDigit()
                    val nextDigit = i + 1 < s.length && s[i + 1].isDigit()
                    if (!(prevDigit && nextDigit)) found = i
                }
            }
        }
    }
    return found
}

private fun findTopLevelBracket(s: String): Int {
    var p = 0; var b = 0; var c = 0; var q = '\u0000'
    var found = -1
    for (i in s.indices) {
        val ch = s[i]
        if (q != '\u0000') {
            if (ch == q && (i == 0 || s[i - 1] != '\\')) q = '\u0000'
        } else {
            when (ch) {
                '"', '\'' -> q = ch
                '(' -> p++; ')' -> p--
                '[' -> { if (p == 0 && b == 0 && c == 0) found = i; b++ }
                ']' -> b--
                '{' -> c++; '}' -> c--
            }
        }
    }
    return found
}
