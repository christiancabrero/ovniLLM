package com.fold4llm.app.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class InstalledBrowser(
    val packageName: String,
    val label: String
)

data class TrackedBrowserTab(
    val id: String,
    val title: String,
    val url: String,
    val browserPkg: String,
    val openedAt: String
)

/**
 * Lightweight on-device Browser Agent tool for ovniLLM:
 *  - Discovers installed Android browsers (Chrome, Firefox, Brave, Edge, Mi Browser, etc.)
 *  - Opens URLs or web searches in the user's chosen default browser
 *  - Tracks opened tabs/sessions so lightweight agentic models can list or re-open them
 */
object BrowserAgentHelper {
    private val _tabs = MutableStateFlow<List<TrackedBrowserTab>>(emptyList())
    val tabs: StateFlow<List<TrackedBrowserTab>> = _tabs.asStateFlow()

    fun listInstalledBrowsers(ctx: Context): List<InstalledBrowser> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"))
        val resolved = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
        val seen = LinkedHashMap<String, String>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == ctx.packageName || seen.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            seen[pkg] = label.ifBlank { pkg }
        }
        return seen.entries.map { InstalledBrowser(it.key, it.value) }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    fun openUrl(ctx: Context, rawUrl: String, preferredBrowserPkg: String = ""): Boolean {
        val clean = rawUrl.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (preferredBrowserPkg.isNotBlank()) setPackage(preferredBrowserPkg)
        }
        val launched = runCatching {
            ctx.startActivity(intent)
            true
        }.getOrElse {
            // Fallback to system default browser if preferred package was uninstalled
            runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        }
        if (launched) {
            recordTab(title = uri.host ?: clean.take(36), url = clean, browserPkg = preferredBrowserPkg)
        }
        return launched
    }

    fun searchWeb(ctx: Context, query: String, preferredBrowserPkg: String = ""): Boolean {
        val q = query.trim()
        if (q.isBlank()) return false
        val enc = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q)
        val url = "https://www.google.com/search?q=$enc"
        val ok = openUrl(ctx, url, preferredBrowserPkg)
        if (ok) {
            _tabs.update { list ->
                list.mapIndexed { idx, t -> if (idx == 0) t.copy(title = "Buscar: ${q.take(30)}") else t }
            }
        }
        return ok
    }

    fun removeTab(id: String) {
        _tabs.update { list -> list.filterNot { it.id == id } }
    }

    fun clearTabs() {
        _tabs.value = emptyList()
    }

    fun formatTabsSummary(): String {
        val list = _tabs.value
        if (list.isEmpty()) return "No hay pestañas registradas abiertas por el agente."
        return list.mapIndexed { i, t -> "${i + 1}. ${t.title} — ${t.url} (${t.openedAt})" }.joinToString("\n")
    }

    private fun recordTab(title: String, url: String, browserPkg: String) {
        val ts = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val tab = TrackedBrowserTab(
            id = System.currentTimeMillis().toString(),
            title = title,
            url = url,
            browserPkg = browserPkg,
            openedAt = ts
        )
        _tabs.update { (listOf(tab) + it.filterNot { old -> old.url == url }).take(15) }
    }
}
