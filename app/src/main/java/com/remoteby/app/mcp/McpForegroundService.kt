package com.remoteby.app.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.remoteby.app.MainActivity
import com.remoteby.app.R
import com.remoteby.app.util.AppLogger

/** MCP HTTP 服务的前台服务：常驻通知保证进程存活，外部 AI 客户端可随时连接。 */
class McpForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "remoteby_mcp"
        private const val NOTIF_ID = 8801
        const val ACTION_START = "com.remoteby.mcp.START"
        const val ACTION_STOP = "com.remoteby.mcp.STOP"
        const val EXTRA_PORT = "port"
        const val EXTRA_TOKEN = "token"

        fun start(context: Context, port: Int, token: String) {
            val intent = Intent(context, McpForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_TOKEN, token)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, McpForegroundService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        McpRuntime.init(applicationContext)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, McpRuntime.DEFAULT_PORT)
                val token = intent.getStringExtra(EXTRA_TOKEN) ?: ""
                McpRuntime.start(port, token)
                startAsForeground(port)
                AppLogger.i("MCP", "前台服务启动 port=$port")
            }
            ACTION_STOP -> {
                McpRuntime.stop()
                stopSelf()
            }
        }
        // 被系统杀掉后不自动重启（避免用户已关闭却复活）；用户可在设置页显式开启
        return START_NOT_STICKY
    }

    private fun startAsForeground(port: Int) {
        val notification = buildNotification(port)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.mcp_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.mcp_notification_channel_desc) }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(port: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, McpForegroundService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = getString(R.string.mcp_notification_title)
        val text = getString(R.string.mcp_notification_text, port)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.mcp_notification_stop), stopPi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        McpRuntime.stop()
        super.onDestroy()
    }
}
