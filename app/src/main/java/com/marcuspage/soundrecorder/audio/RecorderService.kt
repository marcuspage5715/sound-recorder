package com.marcuspage.soundrecorder.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.marcuspage.soundrecorder.MainActivity
import com.marcuspage.soundrecorder.R
import com.marcuspage.soundrecorder.util.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service of type `microphone` that keeps the recording alive while
 * the app is not visible. It owns nothing itself: [RecorderEngine] holds the
 * recorder, and this service only keeps the process in the foreground and
 * shows the pause/resume/stop controls.
 *
 * Battery: recording is kept alive by the foreground service, not by a wake
 * lock. An active audio capture already holds the CPU awake, so the app never
 * acquires `PARTIAL_WAKE_LOCK` and does not ask for the `WAKE_LOCK` permission.
 * The service is `START_NOT_STICKY`: if the system stops it, it is not
 * restarted behind the user's back, and the recording is saved or discarded
 * explicitly instead of silently resuming.
 */
class RecorderService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationJob: Job? = null

    // The engine ticks ten times a second for the level meter; the notification
    // only shows whole seconds, so it is refreshed once a second at most. That
    // keeps a multi-hour meeting from generating tens of thousands of
    // notification updates.
    private var notifiedSecond = -1L
    private var notifiedStatus: RecorderEngine.Status? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                if (RecorderEngine.state.value.status == RecorderEngine.Status.RECORDING) {
                    promoteToForeground()
                    RecorderEngine.pause()
                    observeState()
                } else {
                    stopSelf()
                }
            }

            ACTION_RESUME -> {
                if (RecorderEngine.state.value.status == RecorderEngine.Status.PAUSED) {
                    promoteToForeground()
                    RecorderEngine.resume()
                    observeState()
                } else {
                    stopSelf()
                }
            }

            ACTION_STOP -> {
                RecorderEngine.stop(this)
                stopSelf()
            }

            else -> {
                // The service must be in the foreground within a few seconds of
                // being started, so this happens before the microphone is opened.
                promoteToForeground()
                if (!RecorderEngine.state.value.isActive && !RecorderEngine.start(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                observeState()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Never leave the microphone open, even if the system tears us down.
        RecorderEngine.stop(this)
        scope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground() {
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(RecorderEngine.state.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (exception: RuntimeException) {
            // Missing RECORD_AUDIO or a blocked foreground start: nothing to record.
            RecorderEngine.postMessage(R.string.error_service_start)
            stopSelf()
        }
    }

    private fun observeState() {
        if (notificationJob?.isActive == true) return
        notificationJob = scope.launch {
            RecorderEngine.state.collect { state ->
                if (!state.isActive) {
                    stopSelf()
                    return@collect
                }
                val second = state.elapsedMs / 1000L
                if (second == notifiedSecond && state.status == notifiedStatus) return@collect
                notifiedSecond = second
                notifiedStatus = state.status
                getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID, buildNotification(state))
            }
        }
    }

    private fun buildNotification(state: RecorderEngine.State): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(
                getString(
                    if (state.isPaused) R.string.notification_paused else R.string.notification_recording,
                ),
            )
            .setContentText(formatDuration(state.elapsedMs))
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (state.isPaused) {
            builder.addAction(0, getString(R.string.action_resume), serviceIntent(ACTION_RESUME, 1))
        } else {
            builder.addAction(0, getString(R.string.action_pause), serviceIntent(ACTION_PAUSE, 1))
        }
        builder.addAction(0, getString(R.string.action_stop), serviceIntent(ACTION_STOP, 2))
        return builder.build()
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, RecorderService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1

        private const val ACTION_START = "com.marcuspage.soundrecorder.action.START"
        private const val ACTION_PAUSE = "com.marcuspage.soundrecorder.action.PAUSE"
        private const val ACTION_RESUME = "com.marcuspage.soundrecorder.action.RESUME"
        private const val ACTION_STOP = "com.marcuspage.soundrecorder.action.STOP"

        /** Starts recording from a visible activity. */
        fun start(context: Context) {
            val intent = Intent(context, RecorderService::class.java).setAction(ACTION_START)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (exception: RuntimeException) {
                RecorderEngine.postMessage(R.string.error_service_start)
            }
        }

        fun pause(context: Context) = sendCommand(context, ACTION_PAUSE)

        fun resume(context: Context) = sendCommand(context, ACTION_RESUME)

        fun stop(context: Context) = sendCommand(context, ACTION_STOP)

        private fun sendCommand(context: Context, action: String) {
            val intent = Intent(context, RecorderService::class.java).setAction(action)
            try {
                context.startService(intent)
            } catch (exception: RuntimeException) {
                RecorderEngine.postMessage(R.string.error_service_start)
            }
        }
    }
}
