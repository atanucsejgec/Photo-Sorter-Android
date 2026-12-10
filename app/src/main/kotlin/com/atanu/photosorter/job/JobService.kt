package com.atanu.photosorter.job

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
import com.atanu.photosorter.App
import com.atanu.photosorter.MainActivity
import com.atanu.photosorter.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the app alive, and awake, while a job runs with the screen off, and
 * shows the job's progress as a notification with Cancel. The job itself
 * belongs to Jobs; this service only watches it and stops when it is over.
 */
class JobService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Sorting", NotificationManager.IMPORTANCE_LOW))
        val first = notification(JobState.Working("Working…"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION, first)
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhotoSorter:job")
            .apply { acquire(12 * 60 * 60 * 1000L) } // a ceiling; released when the job ends

        val jobs = (application as App).jobs
        scope.launch {
            jobs.state.collect { state ->
                if (state is JobState.Working) {
                    manager.notify(NOTIFICATION, notification(state))
                } else if (!jobs.running) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) (application as App).jobs.cancel()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun notification(state: JobState.Working): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 1,
            Intent(this, JobService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        val text = if (state.total > 0) "${state.text} ${state.done} / ${state.total}" else state.text
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Photo Sorter")
            .setContentText(if (state.stopping) "Stopping…" else text)
            .setProgress(state.total, state.done, state.total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "job"
        private const val NOTIFICATION = 1
        private const val ACTION_CANCEL = "com.atanu.photosorter.CANCEL"

        fun intent(context: Context) = Intent(context, JobService::class.java)
    }
}
