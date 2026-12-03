package com.darkvex.labu.ai.gf.service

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
import androidx.core.content.ContextCompat
import com.darkvex.labu.ai.gf.LabuApplication
import com.darkvex.labu.ai.gf.MainActivity
import com.darkvex.labu.ai.gf.R
import com.darkvex.labu.ai.gf.live.LiveSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground microphone service keeping Gemini Live full-duplex audio stable in background.
 */
class LabuVoiceService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateObserverJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as LabuApplication).container
        when (intent?.action) {
            ACTION_STOP -> {
                container.liveSessionManager.stopSession()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_INTERRUPT -> {
                container.liveSessionManager.interruptNow()
                return START_STICKY
            }
            else -> {
                startForegroundCompat("Connecting to Labu Live...")
                container.liveSessionManager.startSession()
                observeSessionState()
                return START_STICKY
            }
        }
    }

    private fun observeSessionState() {
        if (stateObserverJob?.isActive == true) return
        val container = (application as LabuApplication).container
        stateObserverJob = serviceScope.launch {
            container.liveSessionManager.state.collectLatest { state ->
                val text = when (state) {
                    LiveSessionState.DISCONNECTED -> "Session idle"
                    LiveSessionState.CONNECTING -> "Connecting to Gemini Live..."
                    LiveSessionState.LISTENING -> "Listening (16kHz PCM)"
                    LiveSessionState.PROCESSING -> "Thinking & running tools..."
                    LiveSessionState.SPEAKING -> "Labu is speaking (24kHz PCM)"
                    LiveSessionState.INTERRUPTED -> "Interrupted — listening"
                    LiveSessionState.ERROR -> container.liveSessionManager.statusDetail.value
                }
                val mgr = getSystemService(NotificationManager::class.java)
                mgr?.notify(NOTIFICATION_ID, buildNotification(text))
            }
        }
    }

    private fun startForegroundCompat(contentText: String) {
        val notification = buildNotification(contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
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

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LabuVoiceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val interruptIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, LabuVoiceService::class.java).setAction(ACTION_INTERRUPT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_labu_notify)
            .setContentTitle("Labu AI Voice Assistant")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Interrupt", interruptIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Labu Live Voice",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active full-duplex Gemini Live voice session"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stateObserverJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "labu_live_voice"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.darkvex.labu.ai.gf.action.START_VOICE"
        const val ACTION_STOP = "com.darkvex.labu.ai.gf.action.STOP_VOICE"
        const val ACTION_INTERRUPT = "com.darkvex.labu.ai.gf.action.INTERRUPT_VOICE"

        fun start(context: Context) {
            val intent = Intent(context, LabuVoiceService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LabuVoiceService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
