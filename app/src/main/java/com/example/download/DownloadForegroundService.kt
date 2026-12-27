package com.example.download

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.SoundVaultApp
import com.example.data.db.QueueStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Typed dataSync ForegroundService with bounded WakeLock timeout (15 min)
 * and safe synchronous resource cleanup in onDestroy().
 */
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        acquireBoundedWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val initialNotification = buildNotification(
            title = "SoundVault Queue",
            content = "Preparing transfers…",
            progressPercent = -1
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        val container = (application as SoundVaultApp).container
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            combine(
                container.repository.queue,
                container.downloadEngine.progressMap
            ) { queue, progressMap ->
                val active = queue.filter {
                    val st = progressMap[it.trackId]?.status ?: it.status
                    st == QueueStatus.DOWNLOADING || st == QueueStatus.RESOLVING || st == QueueStatus.TAGGING
                }
                val queuedCount = queue.count { it.status == QueueStatus.QUEUED }

                if (active.isEmpty() && queuedCount == 0) {
                    NotificationPayload(stop = true)
                } else {
                    val lead = active.firstOrNull()
                    if (lead != null) {
                        val snap = progressMap[lead.trackId]
                        val pct = ((snap?.progress ?: lead.progress) * 100f).toInt().coerceIn(0, 100)
                        val title = if (active.size > 1) "${lead.title} (+${active.size - 1} active)" else lead.title
                        val statusLabel = when (snap?.status ?: lead.status) {
                            QueueStatus.RESOLVING -> "Matching stream…"
                            QueueStatus.TAGGING -> "Embedding tags & lyrics…"
                            else -> "$pct% • $queuedCount queued"
                        }
                        NotificationPayload(title = title, content = statusLabel, progressPercent = pct)
                    } else {
                        NotificationPayload(
                            title = "SoundVault Queue",
                            content = "$queuedCount track(s) waiting",
                            progressPercent = -1
                        )
                    }
                }
            }
                .distinctUntilChanged()
                .collect { payload ->
                    if (payload.stop) {
                        stopSelfCleanly()
                    } else {
                        updateNotification(
                            buildNotification(payload.title, payload.content, payload.progressPercent)
                        )
                    }
                }
        }

        return START_NOT_STICKY
    }

    private data class NotificationPayload(
        val title: String = "",
        val content: String = "",
        val progressPercent: Int = -1,
        val stop: Boolean = false
    )

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopSelfCleanly() {
        releaseWakeLock()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun acquireBoundedWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SoundVault::DownloadLock").apply {
                setReferenceCounted(false)
                acquire(15 * 60 * 1000L) // Bounded 15-minute timeout
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_downloads),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_downloads_desc)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(notification: Notification) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(title: String, content: String, progressPercent: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (progressPercent >= 0) {
                    setProgress(100, progressPercent, false)
                } else {
                    setProgress(0, 0, true)
                }
            }
            .build()
    }

    companion object {
        const val CHANNEL_ID = "soundvault_downloads"
        const val NOTIFICATION_ID = 4101
        const val ACTION_START = "com.example.soundvault.action.START_DOWNLOADS"
        const val ACTION_STOP = "com.example.soundvault.action.STOP_DOWNLOADS"
    }
}
