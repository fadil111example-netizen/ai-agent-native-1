package id.agent.app.core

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
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import id.agent.app.MainActivity
import id.agent.app.R

/**
 * Layanan foreground tipe dataSync agar proses agent tidak dibunuh Android saat
 * aplikasi ditinggal ke latar belakang. Notifikasi menampilkan status singkat.
 */
class AgentService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val text = intent.getStringExtra(EXTRA_TEXT) ?: "Sedang bekerja…"
                notify(text, false)
                return START_NOT_STICKY
            }
            else -> {
                val text = intent?.getStringExtra(EXTRA_TEXT) ?: "Agent sedang bekerja…"
                notify(text, true)
            }
        }
        return START_NOT_STICKY
    }

    private fun notify(text: String, startForeground: Boolean) {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AgentService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Agent AI sedang bekerja")
            .setContentText(text.lineSequence().firstOrNull()?.take(120) ?: "Sedang bekerja…")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(400)))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Hentikan", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
        if (startForeground) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceCompat.startForeground(this, NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIF_ID, notification)
                }
            } catch (_: Exception) {
                // Jika sistem menolak (mis. batas FGS), tetap jalankan tanpa foreground.
                runCatching { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, notification) }
            }
        } else {
            runCatching { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, notification) }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Agent berjalan", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Status saat agent AI sedang memproses tugas"
                setShowBadge(false)
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    companion object {
        private const val CHANNEL_ID = "agent_running"
        private const val NOTIF_ID = 4201
        private const val ACTION_START = "id.agent.app.action.START"
        private const val ACTION_STOP = "id.agent.app.action.STOP"
        private const val ACTION_UPDATE = "id.agent.app.action.UPDATE"
        private const val EXTRA_TEXT = "text"

        fun start(ctx: Context, text: String = "Sedang bekerja…") {
            runCatching {
                val i = Intent(ctx, AgentService::class.java).setAction(ACTION_START).putExtra(EXTRA_TEXT, text)
                ContextCompat.startForegroundService(ctx, i)
            }
        }

        fun update(ctx: Context, text: String) {
            runCatching {
                val i = Intent(ctx, AgentService::class.java).setAction(ACTION_UPDATE).putExtra(EXTRA_TEXT, text)
                ctx.startService(i)
            }
        }

        fun stop(ctx: Context) {
            runCatching {
                ctx.stopService(Intent(ctx, AgentService::class.java))
            }
        }
    }
}
