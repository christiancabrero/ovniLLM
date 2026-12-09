package com.fold4llm.watchbridge.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.fold4llm.watchbridge.BridgeApp
import com.fold4llm.watchbridge.MainActivity
import com.fold4llm.watchbridge.R

class WatchBridgeForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                BridgeApp.instance.velaClient.disconnect()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                val addr = intent.getStringExtra(EXTRA_ADDR).orEmpty()
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
                val key = intent.getStringExtra(EXTRA_KEY).orEmpty()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIF_ID,
                        buildNotification("Conectando a $name..."),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                } else {
                    startForeground(NOTIF_ID, buildNotification("Conectando a $name..."))
                }
                val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                if (adapter != null && addr.isNotBlank()) {
                    BridgeApp.instance.velaClient.connect(adapter, addr, name, key)
                }
            }
        }
        return START_STICKY
    }

    private fun buildNotification(detail: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, WatchBridgeForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, BridgeApp.CHANNEL_BRIDGE)
            .setSmallIcon(R.drawable.ic_stat_fold4_png)
            .setColor(0xFF38BDF8.toInt())
            .setContentTitle("Fold4 Watch Bridge")
            .setContentText(detail)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Desconectar", stopIntent)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 5001
        const val ACTION_CONNECT = "com.fold4llm.watchbridge.CONNECT"
        const val ACTION_STOP = "com.fold4llm.watchbridge.STOP"
        const val EXTRA_ADDR = "addr"
        const val EXTRA_NAME = "name"
        const val EXTRA_KEY = "key"

        fun connect(ctx: Context, addr: String, name: String, authKey: String) {
            val i = Intent(ctx, WatchBridgeForegroundService::class.java).apply {
                action = ACTION_CONNECT
                putExtra(EXTRA_ADDR, addr)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_KEY, authKey)
            }
            ctx.startForegroundService(i)
        }

        fun disconnect(ctx: Context) {
            ctx.startService(Intent(ctx, WatchBridgeForegroundService::class.java).apply { action = ACTION_STOP })
        }
    }
}
