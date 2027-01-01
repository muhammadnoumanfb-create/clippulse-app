package com.example.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.notifications.ClipNotificationHelper
import com.example.ui.GenerationStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "ClipGenerationService"

/**
 * Always-on foreground service (dataSync) that keeps clip generation alive even when the user
 * minimizes the app or turns off the screen, while displaying a live 0%–100% progress bar
 * notification with a one-tap Cancel action.
 */
class ClipGenerationService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var isInForeground = false
    private var lastNotifiedPercent = -1
    private var lastNotifiedStage = ""
    private var lastNotifiedAtMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            Log.i(TAG, "User tapped Cancel in ongoing progress notification")
            ClipGenerationCoordinator.cancelCurrentJob()
            stopForegroundSafely()
            stopSelf()
            return START_NOT_STICKY
        }

        val currentStatus = ClipGenerationCoordinator.status.value
        val initialPercent = (currentStatus as? GenerationStatus.Running)?.percent ?: 0
        val initialStage = (currentStatus as? GenerationStatus.Running)?.stageLabel
            ?: "Starting clip generation"
        val initialDetail = (currentStatus as? GenerationStatus.Running)?.detail
            ?: "Preparing video & AI pipeline…"

        promoteToForeground(initialPercent, initialStage, initialDetail)

        if (currentStatus !is GenerationStatus.Running) {
            // Job already completed or was cancelled before service started
            stopForegroundSafely()
            stopSelf()
            return START_NOT_STICKY
        }

        if (collectorJob == null || collectorJob?.isActive != true) {
            collectorJob = serviceScope.launch {
                ClipGenerationCoordinator.status.collect { status ->
                    when (status) {
                        is GenerationStatus.Running -> {
                            val now = System.currentTimeMillis()
                            val stageChanged = status.stageLabel != lastNotifiedStage
                            val percentChanged = status.percent != lastNotifiedPercent
                            if (stageChanged || (percentChanged && now - lastNotifiedAtMs >= 250L) || status.percent >= 99) {
                                lastNotifiedPercent = status.percent
                                lastNotifiedStage = status.stageLabel
                                lastNotifiedAtMs = now
                                val notification = ClipNotificationHelper.buildProgressNotification(
                                    context = this@ClipGenerationService,
                                    percent = status.percent,
                                    stageLabel = status.stageLabel,
                                    detail = status.detail,
                                    cancelPendingIntent = buildCancelPendingIntent(this@ClipGenerationService),
                                )
                                ClipNotificationHelper.updateProgressNotification(
                                    context = this@ClipGenerationService,
                                    notification = notification,
                                )
                            }
                        }

                        is GenerationStatus.Completed,
                        is GenerationStatus.Failed,
                        GenerationStatus.Idle -> {
                            stopForegroundSafely()
                            stopSelf()
                        }
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun promoteToForeground(percent: Int, stageLabel: String, detail: String) {
        val notification = ClipNotificationHelper.buildProgressNotification(
            context = this,
            percent = percent,
            stageLabel = stageLabel,
            detail = detail,
            cancelPendingIntent = buildCancelPendingIntent(this),
        )
        lastNotifiedPercent = percent
        lastNotifiedStage = stageLabel
        lastNotifiedAtMs = System.currentTimeMillis()

        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                ClipNotificationHelper.PROGRESS_NOTIFICATION_ID,
                notification,
                fgsType
            )
            isInForeground = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not enter foreground mode cleanly", e)
            ClipNotificationHelper.updateProgressNotification(this, notification)
        }
    }

    private fun stopForegroundSafely() {
        if (isInForeground) {
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            isInForeground = false
        }
        ClipNotificationHelper.cancelProgressNotification(this)
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        collectorJob = null
        stopForegroundSafely()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.example.action.START_CLIP_GENERATION"
        const val ACTION_CANCEL = "com.example.action.CANCEL_CLIP_GENERATION"

        fun start(context: Context) {
            val intent = Intent(context, ClipGenerationService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start ClipGenerationService in foreground", e)
            }
        }

        fun buildCancelPendingIntent(context: Context): PendingIntent {
            val cancelIntent = Intent(context, ClipGenerationService::class.java).apply {
                action = ACTION_CANCEL
            }
            return PendingIntent.getService(
                context,
                4105,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
