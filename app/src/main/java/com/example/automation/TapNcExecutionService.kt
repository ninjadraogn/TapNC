package com.example.automation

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
import com.example.MainActivity
import com.example.R
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Play-compliant Android Foreground Service (`foregroundServiceType="shortService"`) that
 * executes trusted TapNC smart-home routines immediately in the background when NFC stickers,
 * Home shortcuts, Widgets, or Quick Settings tiles are triggered — even while TapNC is
 * minimized or the phone screen is locked right after tapping.
 *
 * Security invariants:
 * - Declared `android:exported="false"` in AndroidManifest.xml so external apps cannot start it.
 * - Accepts ONLY an opaque one-time UUID token ([EXTRA_JOB_ID]) referencing a pre-validated job
 *   registered in [BackgroundRoutineRunner]'s in-memory queue (zero URLs, IPs, or credentials
 *   ever cross Binder IPC).
 * - Implements [onTimeout] for Android 14+/15+ short-service compliance so it stops cleanly
 *   before the OS timeout ceiling.
 */
class TapNcExecutionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobCount = AtomicInteger(0)
    @Volatile
    private var latestStartId: Int = 0

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val jobId = intent?.getStringExtra(EXTRA_JOB_ID)?.trim()
        val displayTitle = intent?.getStringExtra(EXTRA_DISPLAY_TITLE)
            ?.trim()
            ?.take(48)
            ?.ifBlank { null }

        // Android requires startForeground() promptly on every startForegroundService() launch,
        // even if the job queue was already drained.
        val initialStatus = if (displayTitle != null) {
            getString(R.string.fgs_running_named_routine, displayTitle)
        } else {
            getString(R.string.fgs_running_default)
        }
        promoteToForeground(initialStatus)

        if (!BackgroundRoutineRunner.isValidJobToken(jobId)) {
            DebugLogStore.security("Ignored invalid or missing job token on TapNcExecutionService")
            stopIfIdle(startId)
            return START_NOT_STICKY
        }

        val job = BackgroundRoutineRunner.claimPendingJob(jobId!!)
        if (job == null) {
            stopIfIdle(startId)
            return START_NOT_STICKY
        }

        activeJobCount.incrementAndGet()
        serviceScope.launch {
            try {
                BackgroundRoutineRunner.executePendingJob(
                    appCtx = applicationContext,
                    job = job,
                    onStatusUpdate = { statusLine ->
                        updateNotification(statusLine)
                    }
                )
            } finally {
                val remaining = activeJobCount.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0) {
                    stopForegroundAndSelf(latestStartId)
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        handleShortServiceTimeout(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleShortServiceTimeout(startId)
    }

    private fun handleShortServiceTimeout(startId: Int) {
        DebugLogStore.w(
            LogCategory.EXECUTOR,
            "TapNcExecutionService reached Android shortService timeout — stopping cleanly"
        )
        serviceScope.cancel()
        stopForegroundAndSelf(startId)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopIfIdle(startId: Int) {
        if (activeJobCount.get() <= 0) {
            stopForegroundAndSelf(startId)
        }
    }

    private fun stopForegroundAndSelf(startId: Int) {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf(startId)
    }

    private fun promoteToForeground(statusText: String) {
        val notification = buildNotification(statusText)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun updateNotification(statusText: String) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(statusText))
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentPendingIntent = PendingIntent.getActivity(this, 0, openAppIntent, pendingFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.fgs_notification_title))
            .setContentText(statusText.take(120))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "tapnc_background_execution"
        private const val NOTIFICATION_ID = 4109
        private const val EXTRA_JOB_ID = "com.aistudio.tapflow.qkznvx.extra.JOB_ID"
        private const val EXTRA_DISPLAY_TITLE = "com.aistudio.tapflow.qkznvx.extra.DISPLAY_TITLE"

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.fgs_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.fgs_channel_description)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        /**
         * Starts [TapNcExecutionService] as a foreground service for a pre-registered [jobId].
         * Returns `true` if Android accepted the foreground service launch, or `false` if OS
         * background restrictions blocked it (in which case caller falls back to in-process run).
         */
        fun startForJob(context: Context, jobId: String, displayTitle: String?): Boolean {
            if (!BackgroundRoutineRunner.isValidJobToken(jobId)) return false
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, TapNcExecutionService::class.java).apply {
                putExtra(EXTRA_JOB_ID, jobId)
                if (!displayTitle.isNullOrBlank()) {
                    putExtra(EXTRA_DISPLAY_TITLE, displayTitle.trim().take(48))
                }
            }
            return try {
                ContextCompat.startForegroundService(appCtx, intent)
                true
            } catch (e: Exception) {
                DebugLogStore.w(
                    LogCategory.EXECUTOR,
                    "Foreground service start deferred by OS — using in-process background runner",
                    e.localizedMessage ?: e::class.java.simpleName
                )
                false
            }
        }
    }
}
