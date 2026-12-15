package com.magicalathlete.p2p.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class HostForegroundService : Service() {

    private var gameServer: EmbeddedGameServer? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        gameServer = EmbeddedGameServer(8080).also { it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_NEW_SESSION) {
            // Android may keep this foreground service alive after its Activity closes.
            // Replace the server instance so a new host always gets a clean game state.
            gameServer?.stop()
            gameServer = EmbeddedGameServer(8080).also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        gameServer?.stop()
        gameServer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val channelId = "magical_athlete_host_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Magical Athlete Host P2P",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Magical Athlete • Sala Host Ativa")
            .setContentText("Servidor Wi-Fi Direct rodando na porta 8080")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 8080
        private const val ACTION_NEW_SESSION = "com.magicalathlete.p2p.action.NEW_HOST_SESSION"

        fun start(context: Context) {
            val intent = Intent(context, HostForegroundService::class.java).setAction(ACTION_NEW_SESSION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, HostForegroundService::class.java))
        }
    }
}
