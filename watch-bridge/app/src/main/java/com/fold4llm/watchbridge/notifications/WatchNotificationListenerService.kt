package com.fold4llm.watchbridge.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.fold4llm.watchbridge.BridgeApp
import org.json.JSONObject
import java.util.Locale

data class AppNotifEntry(
    val packageName: String,
    val label: String,
    val enabled: Boolean
)

object NotificationFilterStore {
    private const val PREFS = "velabridge_notif_filter"
    private const val KEY_ENABLED_SET = "enabled_packages"
    private const val KEY_ALL_APPS = "allow_all_apps"
    private const val KEY_MAPS_INTERCONNECT = "maps_interconnect"

    private val DEFAULT_ENABLED = setOf(
        "com.fold4llm.app",
        "com.google.android.apps.maps",
        "com.whatsapp",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "com.google.android.gm",
        "com.android.mms"
    )

    fun isListenerEnabled(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
        val cn = ComponentName(ctx, WatchNotificationListenerService::class.java).flattenToString()
        return flat.contains(cn) || flat.contains("${ctx.packageName}/")
    }

    fun isAllowAll(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ALL_APPS, false)

    fun setAllowAll(ctx: Context, allowAll: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ALL_APPS, allowAll).apply()
    }

    fun isMapsInterconnectEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MAPS_INTERCONNECT, true)

    fun setMapsInterconnectEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_MAPS_INTERCONNECT, enabled).apply()
    }

    fun getEnabledPackages(ctx: Context): Set<String> {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.contains(KEY_ENABLED_SET)) {
            p.edit().putStringSet(KEY_ENABLED_SET, DEFAULT_ENABLED).apply()
            return DEFAULT_ENABLED
        }
        return p.getStringSet(KEY_ENABLED_SET, DEFAULT_ENABLED).orEmpty().toSet()
    }

    fun setPackageEnabled(ctx: Context, pkg: String, enabled: Boolean) {
        val cur = getEnabledPackages(ctx).toMutableSet()
        if (enabled) cur.add(pkg) else cur.remove(pkg)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY_ENABLED_SET, cur).apply()
    }

    fun isPackageAllowed(ctx: Context, pkg: String): Boolean {
        if (pkg == ctx.packageName) return false
        if (isAllowAll(ctx)) return true
        return getEnabledPackages(ctx).contains(pkg)
    }

    @Volatile
    private var cachedLauncherApps: List<Pair<String, String>>? = null

    fun listInstalledUserApps(ctx: Context, forceRefresh: Boolean = false): List<AppNotifEntry> {
        val enabled = getEnabledPackages(ctx)
        val baseList = if (!forceRefresh && cachedLauncherApps != null) {
            cachedLauncherApps!!
        } else {
            val pm = ctx.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrDefault(emptyList())
            val seen = LinkedHashMap<String, String>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == ctx.packageName || seen.containsKey(pkg)) continue
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                seen[pkg] = label.ifBlank { pkg }
            }
            // Ensure any already-enabled packages are always present
            for (pkg in enabled) {
                if (!seen.containsKey(pkg) && pkg != ctx.packageName) {
                    val label = runCatching {
                        val ai = pm.getApplicationInfo(pkg, 0)
                        pm.getApplicationLabel(ai).toString()
                    }.getOrDefault(pkg)
                    seen[pkg] = label
                }
            }
            seen.entries.map { it.key to it.value }.also { cachedLauncherApps = it }
        }
        return baseList
            .map { (pkg, label) ->
                AppNotifEntry(
                    packageName = pkg,
                    label = label,
                    enabled = enabled.contains(pkg)
                )
            }
            .sortedWith(compareByDescending<AppNotifEntry> { it.enabled }.thenBy { it.label.lowercase(Locale.ROOT) })
    }
}

class WatchNotificationListenerService : NotificationListenerService() {
    private var lastMapsSig = ""

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName.orEmpty()
        if (pkg.isBlank() || pkg == packageName) return

        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = bigText.ifBlank { extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty() }
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        // Special handling for active Google Maps turn-by-turn navigation
        if (pkg == "com.google.android.apps.maps" && NotificationFilterStore.isMapsInterconnectEnabled(this)) {
            handleGoogleMapsNav(title, text, subText, sbn)
            return
        }

        // Skip silent/ongoing system notifications; for ovniLLM suppress noisy download progress ticks
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        if (isOngoing) {
            if (pkg != BridgeApp.LLM_PACKAGE) return
            val lower = "$title $text".lowercase(Locale.ROOT)
            val isDownloadTick = (lower.contains("descargando") || lower.contains("downloading") || lower.contains("sha-256")) &&
                !lower.contains("completad") && !lower.contains("iniciad") && !lower.contains("error")
            if (isDownloadTick) return
        }

        if (!NotificationFilterStore.isPackageAllowed(this, pkg)) return

        val appName = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)

        BridgeApp.instance.velaClient.sendWatchNotification(
            packageName = pkg,
            appName = appName,
            title = title.ifBlank { appName },
            body = text.ifBlank { title },
            id = sbn.id,
            key = sbn.key ?: "0|$pkg|${sbn.id}|null|0"
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName.orEmpty()
        if (!NotificationFilterStore.isPackageAllowed(this, pkg)) return
        BridgeApp.instance.velaClient.dismissWatchNotification(
            id = sbn.id,
            packageName = pkg,
            key = sbn.key ?: ""
        )
    }

    private fun handleGoogleMapsNav(title: String, text: String, subText: String, sbn: StatusBarNotification) {
        val sig = "$title|$text|$subText"
        if (sig == lastMapsSig) return
        lastMapsSig = sig

        val combined = "$title $text".lowercase(Locale.ROOT)
        val maneuver = when {
            combined.contains("izquierda") || combined.contains("left") -> "⬅️"
            combined.contains("derecha") || combined.contains("right") -> "➡️"
            combined.contains("rotonda") || combined.contains("roundabout") -> "🔄"
            combined.contains("llegado") || combined.contains("destino") || combined.contains("arrive") -> "🏁"
            combined.contains("cambio de sentido") || combined.contains("u-turn") -> "↩️"
            else -> "⬆️"
        }

        // Send live navigation card to Watch RPK over @system.interconnect
        val payload = JSONObject()
            .put("type", "maps")
            .put("maneuver", maneuver)
            .put("distance", title.take(40))
            .put("instruction", text.ifBlank { title }.take(140))
            .put("eta", subText.take(48))
            .toString()
        BridgeApp.instance.velaClient.sendInterconnectMessage(BridgeApp.LLM_PACKAGE, payload)

        // Also mirror as a crisp native watch notification
        BridgeApp.instance.velaClient.sendWatchNotification(
            packageName = "com.google.android.apps.maps",
            appName = "Google Maps",
            title = "$maneuver ${title.ifBlank { "Navegación" }}",
            body = listOf(text, subText).filter { it.isNotBlank() }.joinToString(" · "),
            id = sbn.id,
            key = sbn.key ?: "0|com.google.android.apps.maps|${sbn.id}|null|0"
        )
    }
}
