package dev.likha.core.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import dev.likha.core.workspace.LikhaLocale

/**
 * Foreground service that keeps the LAN MCP server alive with an ongoing notification and a
 * one-tap Stop action. Uses the `specialUse` foreground service type on Android 14+.
 */
class McpService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LikhaLocale.wrap(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopServerAndSelf()
                START_NOT_STICKY
            }
            else -> {
                ensureChannel()
                startForegroundCompat(buildNotification(running = false, loading = true, state = McpRuntime.state()))
                startServerAsync()
                START_STICKY
            }
        }
    }

    private fun startServerAsync() {
        val appContext = applicationContext
        Thread({
            val newState = McpRuntime.start(appContext)
            mainHandler.post {
                if (newState.running) {
                    val manager = getSystemService(NotificationManager::class.java)
                    if (manager != null && canPostNotifications()) {
                        manager.notify(NOTIFICATION_ID, buildNotification(running = true, loading = false, state = newState))
                    }
                } else {
                    runCatching { stopForegroundCompat() }
                    stopSelf()
                }
            }
        }, "likha-mcp-start").apply {
            isDaemon = true
            start()
        }
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun stopServerAndSelf() {
        McpRuntime.stop()
        runCatching { stopForegroundCompat() }
        stopSelf()
    }

    override fun onDestroy() {
        if (McpRuntime.state().running) McpRuntime.stop()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.mcp_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.mcp_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(running: Boolean, loading: Boolean, state: McpRuntime.State): Notification {
        val settings = McpRuntime.settings(this)
        val url = McpRuntime.url(this)
        val mode = modeLabel(settings.mode)
        val title = getString(R.string.mcp_notif_title)
        val text = when {
            loading -> getString(R.string.mcp_notif_loading)
            state.error != null && !running -> getString(R.string.mcp_notif_error, state.error)
            else -> getString(R.string.mcp_notif_text, url, mode)
        }
        val bigText = if (running) getString(R.string.mcp_notif_bigtext, url, mode) else text

        val stopPending = PendingIntent.getService(
            this,
            2,
            Intent(this, McpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mcp)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(running || loading)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0, getString(R.string.mcp_notif_stop), stopPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            val contentPending = PendingIntent.getActivity(
                this,
                1,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(contentPending)
        }
        return builder.build()
    }

    private fun modeLabel(mode: McpMode): String = when (mode) {
        McpMode.READ_ONLY -> getString(R.string.mcp_mode_read_only)
        McpMode.READ_WRITE -> getString(R.string.mcp_mode_read_write)
        McpMode.FULL -> getString(R.string.mcp_mode_full)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        const val ACTION_START = "dev.likha.core.mcp.action.START"
        const val ACTION_STOP = "dev.likha.core.mcp.action.STOP"
        const val CHANNEL_ID = "likha_mcp_server"
        const val NOTIFICATION_ID = 8765

        fun startIntent(context: Context): Intent = Intent(context, McpService::class.java).setAction(ACTION_START)

        fun stopIntent(context: Context): Intent = Intent(context, McpService::class.java).setAction(ACTION_STOP)
    }
}
