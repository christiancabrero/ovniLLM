package com.fold4llm.app.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fold4llm.app.ui.theme.AccentCyan
import java.io.ByteArrayInputStream
import com.fold4llm.app.ui.theme.AccentEmerald
import com.fold4llm.app.ui.theme.BgDark
import com.fold4llm.app.ui.theme.SurfaceVariantDark
import com.fold4llm.app.ui.theme.TextPrimary
import com.fold4llm.app.ui.theme.TextSecondary

private sealed interface RichBlock {
    data class Heading(val level: Int, val text: String) : RichBlock
    data class Paragraph(val text: String) : RichBlock
    data class CodeBlock(val lang: String, val code: String) : RichBlock
    data class BulletItem(val marker: String, val text: String) : RichBlock
    data class BlockQuote(val text: String) : RichBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : RichBlock
    data object Divider : RichBlock
}

@Composable
fun RichMessageContent(
    rawText: String,
    modifier: Modifier = Modifier,
    baseColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val context = LocalContext.current
    val blocks = remember(rawText) { parseMarkdownAndHtmlBlocks(rawText) }
    var runningSnippet by remember { mutableStateOf<Pair<String, String>?>(null) }

    runningSnippet?.let { (lang, code) ->
        CodeRunnerSheet(
            langTag = lang,
            code = code,
            onDismiss = { runningSnippet = null }
        )
    }

    SelectionContainer {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            blocks.forEach { block ->
                when (block) {
                    is RichBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 18.sp
                            2 -> 16.sp
                            3 -> 15.sp
                            else -> 14.sp
                        }
                        Text(
                            text = parseInlineRichText(block.text),
                            fontSize = size,
                            fontWeight = FontWeight.Bold,
                            color = if (block.level <= 2) AccentCyan else TextPrimary,
                            lineHeight = (size.value + 5f).sp
                        )
                    }

                    is RichBlock.Paragraph -> {
                        Text(
                            text = parseInlineRichText(block.text),
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = baseColor
                        )
                    }

                    is RichBlock.BulletItem -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = block.marker,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = AccentCyan
                            )
                            Text(
                                text = parseInlineRichText(block.text),
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = baseColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is RichBlock.BlockQuote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(6.dp))
                                .background(SurfaceVariantDark.copy(alpha = 0.7f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(AccentCyan)
                            )
                            Text(
                                text = parseInlineRichText(block.text),
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                fontStyle = FontStyle.Italic,
                                color = TextSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    is RichBlock.CodeBlock -> {
                        val runtime = CodeInterpreter.detectRuntime(block.lang, block.code)
                        val isHtmlBlock = runtime == CodeRuntime.HTML_WEBVIEW &&
                            block.lang.trim().lowercase() !in setOf("js", "javascript")
                        val codeLines = remember(block.code) { block.code.lines() }
                        val isLongCode = codeLines.size > 14
                        var showInlineWebView by remember(block.code) { mutableStateOf(false) }
                        var expandedCode by remember(block.code) { mutableStateOf(false) }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(BgDark)
                                .border(1.dp, SurfaceVariantDark, RoundedCornerShape(8.dp))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(SurfaceVariantDark.copy(alpha = 0.65f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${block.lang.ifBlank { if (isHtmlBlock) "html" else "código" }} (${codeLines.size}L)",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = AccentCyan
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (isHtmlBlock) {
                                        TextButton(onClick = { showInlineWebView = !showInlineWebView }) {
                                            Text(
                                                if (showInlineWebView) "Código" else "WebView",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = AccentCyan
                                            )
                                        }
                                        TextButton(onClick = { openHtmlInBrowser(context, block.code) }) {
                                            Text("Chrome", fontSize = 10.sp, color = AccentEmerald)
                                        }
                                    }
                                    if (runtime != null) {
                                        TextButton(onClick = {
                                            runningSnippet = block.lang.ifBlank { if (isHtmlBlock) "html" else "" } to block.code
                                        }) {
                                            Text(
                                                if (isHtmlBlock) "Ampliar" else "▶ Ejecutar",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = AccentCyan
                                            )
                                        }
                                    }
                                    TextButton(onClick = {
                                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cb?.setPrimaryClip(ClipData.newPlainText("Código", block.code))
                                        Toast.makeText(context, "Código copiado", Toast.LENGTH_SHORT).show()
                                    }) {
                                        Text("Copiar", fontSize = 10.sp, color = AccentEmerald)
                                    }
                                }
                            }
                            if (isHtmlBlock && showInlineWebView) {
                                InlineHtmlWebView(
                                    html = block.code,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(300.dp)
                                )
                            } else {
                                val displayedCode = if (isLongCode && !expandedCode) {
                                    codeLines.take(14).joinToString("\n") + "\n..."
                                } else {
                                    block.code
                                }
                                Text(
                                    text = displayedCode,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextPrimary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(10.dp)
                                )
                                if (isLongCode) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(SurfaceVariantDark.copy(alpha = 0.45f)),
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        TextButton(onClick = { expandedCode = !expandedCode }) {
                                            Text(
                                                if (expandedCode) "Ver menos ▲" else "Ampliar código (${codeLines.size} líneas) ▾",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = AccentCyan
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    is RichBlock.Table -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, SurfaceVariantDark, RoundedCornerShape(8.dp))
                        ) {
                            if (block.headers.isNotEmpty()) {
                                Row(modifier = Modifier.background(SurfaceVariantDark)) {
                                    block.headers.forEach { cell ->
                                        Text(
                                            text = parseInlineRichText(cell),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AccentCyan,
                                            modifier = Modifier
                                                .width(140.dp)
                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                            block.rows.forEachIndexed { idx, row ->
                                val rowBg = if (idx % 2 == 0) BgDark.copy(alpha = 0.6f) else Color.Transparent
                                Row(modifier = Modifier.background(rowBg)) {
                                    row.forEach { cell ->
                                        Text(
                                            text = parseInlineRichText(cell),
                                            fontSize = 12.sp,
                                            color = baseColor,
                                            modifier = Modifier
                                                .width(140.dp)
                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    RichBlock.Divider -> {
                        HorizontalDivider(
                            color = SurfaceVariantDark,
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

fun openHtmlInBrowser(context: Context, html: String) {
    runCatching {
        val dir = File(context.cacheDir, "html_preview").apply { mkdirs() }
        val file = File(dir, "fold4_preview.html")
        file.writeText(html, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val chromeIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "text/html")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage("com.android.chrome")
        }
        runCatching {
            context.startActivity(chromeIntent)
        }.onFailure {
            val generic = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/html")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(generic, "Abrir HTML en navegador"))
        }
    }.onFailure { t ->
        Toast.makeText(context, "No se pudo abrir en navegador: ${t.message}", Toast.LENGTH_SHORT).show()
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun InlineHtmlWebView(html: String, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                isVerticalScrollBarEnabled = true
                isHorizontalScrollBarEnabled = true
                setOnTouchListener { v, event ->
                    if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val scheme = request?.url?.scheme?.lowercase()
                        return if (scheme == "http" || scheme == "https") {
                            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        } else null
                    }
                }
            }
        },
        update = { wv ->
            wv.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null)
        },
        modifier = modifier
    )
}

/**
 * Normalizes block-level HTML in prose ONLY — never touches fenced code blocks (```...```)
 * and automatically promotes standalone <!DOCTYPE html>...</html>, <html>...</html>, or
 * <svg>...</svg> documents into clean ```html code blocks so WebView renders them intact.
 */
private fun normalizeHtmlBlocks(input: String): String {
    val unified = input.replace("\r\n", "\n")
    val fenceRegex = Regex("(?s)```[^\\n]*\\n.*?```")
    val placeholders = mutableListOf<String>()

    // 1. Protect existing fenced code blocks from HTML normalization
    var protectedText = fenceRegex.replace(unified) { m ->
        val idx = placeholders.size
        placeholders.add(m.value)
        "\n@@FOLD4_CODE_BLOCK_${idx}@@\n"
    }

    // 2. Wrap unfenced full HTML/SVG documents as ```html blocks so their <style>/<script>/tags stay intact
    val rawDocRegex = Regex("(?is)(<!DOCTYPE\\s+html[^>]*>.*?</html>|<html\\b[^>]*>.*?</html>|<svg\\b[^>]*>.*?</svg>)")
    protectedText = rawDocRegex.replace(protectedText) { m ->
        val idx = placeholders.size
        placeholders.add("```html\n${m.value.trim()}\n```")
        "\n@@FOLD4_CODE_BLOCK_${idx}@@\n"
    }

    // 3. Normalize only remaining prose HTML outside code blocks
    var s = protectedText
    s = s.replace(Regex("(?is)<(script|style|iframe|object|embed)[^>]*>.*?</\\1>"), "")
    s = s.replace(Regex("(?is)<pre[^>]*>\\s*<code(?:\\s+class=[\"']language-([a-zA-Z0-9_+#.-]+)[\"'])?[^>]*>(.*?)</code>\\s*</pre>")) { m ->
        val lang = m.groupValues[1]
        val body = decodeHtmlEntities(m.groupValues[2]).trim('\n')
        "\n```$lang\n$body\n```\n"
    }
    s = s.replace(Regex("(?is)<pre[^>]*>(.*?)</pre>")) { m ->
        val body = decodeHtmlEntities(m.groupValues[1]).trim('\n')
        "\n```\n$body\n```\n"
    }
    s = s.replace(Regex("(?is)<table[^>]*>(.*?)</table>")) { m ->
        htmlTableToMarkdown(m.groupValues[1])
    }
    for (lvl in 1..4) {
        val hashes = "#".repeat(lvl)
        s = s.replace(Regex("(?is)<h$lvl[^>]*>(.*?)</h$lvl>")) { m ->
            "\n$hashes ${m.groupValues[1].trim()}\n"
        }
    }
    s = s.replace(Regex("(?is)<blockquote[^>]*>(.*?)</blockquote>")) { m ->
        val quoted = m.groupValues[1].trim().lines().joinToString("\n") { "> $it" }
        "\n$quoted\n"
    }
    s = s.replace(Regex("(?i)<hr\\s*/?>"), "\n---\n")
    s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
    s = s.replace(Regex("(?is)<li[^>]*>(.*?)</li>")) { m ->
        "\n- ${m.groupValues[1].trim()}"
    }
    s = s.replace(Regex("(?i)</?(ul|ol|p|div|section|article|header|footer|main|nav|span)[^>]*>"), "\n")

    // 4. Restore protected code blocks completely unmodified
    placeholders.forEachIndexed { idx, original ->
        s = s.replace("@@FOLD4_CODE_BLOCK_${idx}@@", original)
    }
    return s
}

private fun htmlTableToMarkdown(tableInner: String): String {
    val trRegex = Regex("(?is)<tr[^>]*>(.*?)</tr>")
    val cellRegex = Regex("(?is)<(th|td)[^>]*>(.*?)</\\1>")
    val rows = mutableListOf<List<String>>()
    trRegex.findAll(tableInner).forEach { tr ->
        val cells = cellRegex.findAll(tr.groupValues[1]).map {
            it.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
        }.toList()
        if (cells.isNotEmpty()) rows.add(cells)
    }
    if (rows.isEmpty()) return ""
    val sb = StringBuilder("\n")
    val header = rows.first()
    sb.append("| ").append(header.joinToString(" | ")).append(" |\n")
    sb.append("| ").append(header.joinToString(" | ") { "---" }).append(" |\n")
    rows.drop(1).forEach { r ->
        sb.append("| ").append(r.joinToString(" | ")).append(" |\n")
    }
    return sb.toString()
}

private fun parseMarkdownAndHtmlBlocks(raw: String): List<RichBlock> {
    val normalized = normalizeHtmlBlocks(raw)
    val lines = normalized.lines()
    val out = mutableListOf<RichBlock>()
    val paraBuf = mutableListOf<String>()

    fun flushPara() {
        if (paraBuf.isNotEmpty()) {
            val joined = paraBuf.joinToString("\n").trim()
            if (joined.isNotEmpty()) out.add(RichBlock.Paragraph(joined))
            paraBuf.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // Blank line flushes current paragraph
        if (trimmed.isEmpty()) {
            flushPara()
            i++
            continue
        }

        // Fenced code block ```lang
        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size) i++ // consume closing ```
            out.add(RichBlock.CodeBlock(lang, codeLines.joinToString("\n")))
            continue
        }

        // Horizontal rule
        if (Regex("^([-*_])\\1{2,}$").matches(trimmed)) {
            flushPara()
            out.add(RichBlock.Divider)
            i++
            continue
        }

        // Heading # .. ####
        val headingMatch = Regex("^(#{1,4})\\s+(.+)$").matchEntire(trimmed)
        if (headingMatch != null) {
            flushPara()
            out.add(RichBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim()))
            i++
            continue
        }

        // Markdown pipe table (header + separator row)
        if (trimmed.startsWith("|") && i + 1 < lines.size &&
            Regex("^\\|?[\\s:|-]+\\|?$").matches(lines[i + 1].trim()) &&
            lines[i + 1].contains("-")
        ) {
            flushPara()
            val headers = splitTableRow(trimmed)
            i += 2
            val tableRows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                val r = splitTableRow(lines[i].trim())
                if (r.isNotEmpty()) tableRows.add(r)
                i++
            }
            out.add(RichBlock.Table(headers, tableRows))
            continue
        }

        // Blockquote >
        if (trimmed.startsWith(">")) {
            flushPara()
            val qLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                qLines.add(lines[i].trim().removePrefix(">").trim())
                i++
            }
            out.add(RichBlock.BlockQuote(qLines.joinToString("\n")))
            continue
        }

        // Unordered bullet list
        val bulletMatch = Regex("^[-*•]\\s+(.+)$").matchEntire(trimmed)
        if (bulletMatch != null) {
            flushPara()
            out.add(RichBlock.BulletItem("•", bulletMatch.groupValues[1]))
            i++
            continue
        }

        // Ordered numbered list
        val numMatch = Regex("^(\\d+[.)])\\s+(.+)$").matchEntire(trimmed)
        if (numMatch != null) {
            flushPara()
            out.add(RichBlock.BulletItem(numMatch.groupValues[1], numMatch.groupValues[2]))
            i++
            continue
        }

        paraBuf.add(trimmed)
        i++
    }
    flushPara()
    return out
}

private fun splitTableRow(line: String): List<String> =
    line.trim().trim('|').split('|').map { it.trim() }

private fun prettifySimpleLatex(text: String): String {
    return text.replace(Regex("\\$([^$\\n]+)\\$")) { m ->
        m.groupValues[1]
            .replace("\\times", "×")
            .replace("\\cdot", "·")
            .replace("\\div", "÷")
            .replace("\\pm", "±")
            .replace("\\leq", "≤")
            .replace("\\geq", "≥")
            .replace("\\neq", "≠")
            .replace("\\approx", "≈")
            .replace("\\rightarrow", "→")
            .replace("\\leftarrow", "←")
            .replace("\\infty", "∞")
            .trim()
    }
}

private fun decodeHtmlEntities(s: String): String = s
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&times;", "×")
    .replace("&divide;", "÷")
    .replace("&mdash;", "—")
    .replace("&ndash;", "–")

/**
 * Converts inline Markdown (**bold**, *italic*, `code`, ~~strike~~, [text](url))
 * and inline HTML (<b>, <strong>, <i>, <em>, <u>, <s>, <del>, <code>, <a>)
 * into a styled Compose AnnotatedString.
 */
private fun parseInlineRichText(rawInput: String): AnnotatedString {
    var s = prettifySimpleLatex(rawInput)
    // Normalize inline HTML tags to Markdown markers before tokenizing
    s = s.replace(Regex("(?is)<(b|strong)[^>]*>(.*?)</\\1>")) { "**${it.groupValues[2]}**" }
    s = s.replace(Regex("(?is)<(i|em)[^>]*>(.*?)</\\1>")) { "*${it.groupValues[2]}*" }
    s = s.replace(Regex("(?is)<(s|del|strike)[^>]*>(.*?)</\\1>")) { "~~${it.groupValues[2]}~~" }
    s = s.replace(Regex("(?is)<u[^>]*>(.*?)</u>")) { "++${it.groupValues[1]}++" }
    s = s.replace(Regex("(?is)<code[^>]*>(.*?)</code>")) { "`${it.groupValues[1]}`" }
    s = s.replace(Regex("(?is)<a\\s+[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>")) { "[${it.groupValues[2]}](${it.groupValues[1]})" }
    // Strip any remaining unknown HTML tags safely
    s = s.replace(Regex("</?[a-zA-Z][^>]*>"), "")
    s = decodeHtmlEntities(s)

    val tokenRegex = Regex(
        "`([^`]+)`" +
            "|\\*\\*(.+?)\\*\\*" +
            "|__(.+?)__" +
            "|~~(.+?)~~" +
            "|\\+\\+(.+?)\\+\\+" +
            "|\\[([^\\]]+)]\\(([^)]+)\\)" +
            "|\\*([^*\\n]+)\\*"
    )

    return buildAnnotatedString {
        var cursor = 0
        tokenRegex.findAll(s).forEach { m ->
            if (m.range.first > cursor) {
                append(s.substring(cursor, m.range.first))
            }
            when {
                m.groups[1] != null -> {
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = SurfaceVariantDark,
                            color = AccentCyan,
                            fontSize = 12.5.sp
                        )
                    )
                    append(" ${m.groups[1]!!.value} ")
                    pop()
                }
                m.groups[2] != null || m.groups[3] != null -> {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append((m.groups[2] ?: m.groups[3])!!.value)
                    pop()
                }
                m.groups[4] != null -> {
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = TextSecondary))
                    append(m.groups[4]!!.value)
                    pop()
                }
                m.groups[5] != null -> {
                    pushStyle(SpanStyle(textDecoration = TextDecoration.Underline))
                    append(m.groups[5]!!.value)
                    pop()
                }
                m.groups[6] != null -> {
                    pushStyle(SpanStyle(color = AccentCyan, textDecoration = TextDecoration.Underline))
                    append(m.groups[6]!!.value)
                    pop()
                }
                m.groups[8] != null -> {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(m.groups[8]!!.value)
                    pop()
                }
            }
            cursor = m.range.last + 1
        }
        if (cursor < s.length) {
            append(s.substring(cursor))
        }
    }
}
