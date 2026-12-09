package com.fold4llm.app.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.MotionEvent
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fold4llm.app.ui.theme.AccentCyan
import com.fold4llm.app.ui.theme.AccentEmerald
import com.fold4llm.app.ui.theme.AccentRose
import com.fold4llm.app.ui.theme.BgDark
import com.fold4llm.app.ui.theme.SurfaceDark
import com.fold4llm.app.ui.theme.SurfaceVariantDark
import com.fold4llm.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeRunnerSheet(
    langTag: String,
    code: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var runNonce by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<CodeExecutionResult?>(null) }
    var showHtmlMode by remember { mutableStateOf(true) }
    val consoleLogs = remember { mutableStateListOf<String>() }

    LaunchedEffect(langTag, code, runNonce) {
        consoleLogs.clear()
        result = withContext(Dispatchers.Default) {
            CodeInterpreter.execute(langTag, code)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceDark
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.78f)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val title = when (result?.runtime) {
                        CodeRuntime.HTML_WEBVIEW -> "Intérprete HTML / JS (Sandbox offline)"
                        CodeRuntime.PHP -> "Intérprete PHP local"
                        CodeRuntime.PYTHON -> "Intérprete Python 3 local"
                        null -> "Ejecutando código..."
                    }
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = AccentCyan)
                    Text(
                        text = result?.let { "Completado en ${it.elapsedMs} ms · 100% sin red" } ?: "Evaluando...",
                        fontSize = 11.sp,
                        color = AccentEmerald,
                        fontFamily = FontFamily.Monospace
                    )
                }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { runNonce++ }) {
                    Text("Re-ejecutar", fontSize = 11.sp)
                }
                val copyPayload = result?.stdout?.ifBlank { result?.htmlPreview.orEmpty() }.orEmpty()
                if (copyPayload.isNotBlank()) {
                    OutlinedButton(onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cb?.setPrimaryClip(ClipData.newPlainText("Salida", copyPayload))
                        Toast.makeText(context, "Salida copiada", Toast.LENGTH_SHORT).show()
                    }) {
                        Text("Copiar salida", fontSize = 11.sp)
                    }
                }
                if (result?.htmlPreview != null) {
                    OutlinedButton(onClick = { openHtmlInBrowser(context, result!!.htmlPreview!!) }) {
                        Text("Abrir en Chrome", fontSize = 11.sp)
                    }
                }
                if (result?.runtime == CodeRuntime.PHP && result?.htmlPreview != null) {
                    FilterChip(
                        selected = showHtmlMode,
                        onClick = { showHtmlMode = !showHtmlMode },
                        label = { Text(if (showHtmlMode) "Vista HTML" else "Texto plano", fontSize = 11.sp) }
                    )
                }
            }

            val res = result
            if (res == null) {
                Text("Ejecutando...", color = TextSecondary, fontSize = 13.sp)
            } else if (res.error != null) {
                Surface(
                    color = AccentRose.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Error:\n${res.error}",
                        color = AccentRose,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else if (res.htmlPreview != null && (res.runtime == CodeRuntime.HTML_WEBVIEW || showHtmlMode)) {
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
                            setOnTouchListener { v, event ->
                                if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                }
                                false
                            }
                            webViewClient = object : WebViewClient() {
                                // Strictly block all external network fetches inside the sandbox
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
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                    val msg = cm?.message()
                                    if (!msg.isNullOrBlank()) {
                                        consoleLogs.add("[${cm.messageLevel()}] $msg")
                                    }
                                    return true
                                }
                            }
                        }
                    },
                    update = { wv ->
                        wv.loadDataWithBaseURL(
                            "about:blank",
                            res.htmlPreview,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                )
                if (consoleLogs.isNotEmpty()) {
                    Surface(
                        color = BgDark,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = consoleLogs.takeLast(8).joinToString("\n"),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = TextSecondary,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            } else {
                Surface(
                    color = BgDark,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = res.stdout.ifBlank { "(Sin salida en stdout)" },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = if (res.stdout.isBlank()) TextSecondary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
