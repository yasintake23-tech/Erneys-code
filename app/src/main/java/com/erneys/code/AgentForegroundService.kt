package com.erneys.code

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.*

/** Keeps the actual application-owned cloud transfer/file-processing task alive while off screen. */
class AgentForegroundService : Service() {
    private val owner get() = application as ErneysApplication
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watch: Job? = null
    private var lease: BackgroundLease? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val current = owner.backgroundTasks.active.value
        if (intent?.action == STOP) {
            if (current != null && current.id == intent.getStringExtra(EXTRA_ID)) owner.ide.stop()
            return START_NOT_STICKY
        }
        val requested = intent?.getStringExtra(EXTRA_ID)
        if (current == null || requested != current.id) {
            // A stale start can arrive after cancellation. Meet the FGS start contract, then stop.
            if (lease == null) {
                runCatching { promote(notification(null, "Stopping")) }
                stopSelfResult(startId)
            }
            return START_NOT_STICKY
        }
        watch?.cancel()
        releaseWake()
        lease = current
        try {
            promote(notification(current, "Starting"))
            wake = getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "ErneysCode:activeTask").apply {
                setReferenceCounted(false)
                acquire(2 * 60 * 60 * 1000L)
            }
            current.ready.complete(true)
        } catch (e: Exception) {
            current.ready.complete(false)
            releaseWake()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        watch = scope.launch {
            while (owner.backgroundTasks.active.value?.id == current.id) {
                val vm = owner.ide
                val phase = if (vm.toolApproval.value != null) "Waiting for approval" else
                    vm.agentState.value.takeIf { vm.agentLive.value && it.isNotBlank() } ?: "Working"
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(current, phase))
                delay(1000L)
            }
            releaseWake()
            if (owner.backgroundTasks.active.value == null) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                val manager = getSystemService(NotificationManager::class.java)
                if (androidx.core.app.NotificationManagerCompat.from(this@AgentForegroundService).areNotificationsEnabled()) {
                    val phase = owner.ide.agentState.value
                    runCatching { manager.notify(COMPLETION_ID, NotificationCompat.Builder(this@AgentForegroundService, CHANNEL)
                        .setSmallIcon(R.drawable.ic_erneys).setContentTitle("ERNEYS CODE · Task ended")
                        .setContentText(phase.take(80)).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()) }
                }
                stopSelfResult(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun promote(value: Notification) {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, value, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun notification(current: BackgroundLease?, phase: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Coding tasks", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val public = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_erneys)
            .setContentTitle("ERNEYS CODE").setContentText("Coding task").build()
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_erneys)
            .setContentTitle("ERNEYS CODE · " + phase)
            .setContentText(current?.let { listOf(it.project, it.branch).filter(String::isNotBlank).joinToString(" / ") }.orEmpty())
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public)
            .setWhen(current?.started ?: System.currentTimeMillis()).setUsesChronometer(current != null)
            .apply {
                if (current != null) {
                    val stop = PendingIntent.getService(this@AgentForegroundService, 1,
                        Intent(this@AgentForegroundService, AgentForegroundService::class.java).setAction(STOP)
                            .putExtra(EXTRA_ID, current.id),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    addAction(0, "Stop / Durdur", stop)
                }
            }.build()
    }

    private fun releaseWake() {
        wake?.let { if (it.isHeld) it.release() }
        wake = null
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        owner.backgroundTasks.retainInterruption()
        lease?.let { owner.ide.stopBackgroundTask(it.id) }
        releaseWake()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        lease?.let { owner.ide.stopBackgroundTask(it.id) }
        watch?.cancel()
        scope.cancel()
        releaseWake()
        super.onDestroy()
    }

    companion object {
        internal const val EXTRA_ID = "task_id"
        private const val STOP = "com.erneys.code.STOP_TASK"
        private const val CHANNEL = "coding-tasks"
        private const val NOTIFICATION_ID = 1501
        private const val COMPLETION_ID = 1502
    }
}
