package com.XDurango.VoLlama.CallMode

import android.annotation.SuppressLint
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.XDurango.VoLlama.AppLanguage
import com.XDurango.VoLlama.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Mantiene el micrófono activo durante la llamada y muestra la notificación de llamada en curso
 * (en Android 12+ el sistema la muestra como un chip verde en la barra de estado).
 */
@AndroidEntryPoint
class CallAudioService : Service() {

    @Inject
    lateinit var session: CallSession

    private val scope = MainScope()
    private var observeJob: Job? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        val notification = buildNotification(currentKey())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (observeJob == null) {
            observeJob = scope.launch {
                combine(session.callState, session.callUiState) { state, ui -> NotificationKey(state, ui) }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect { update(it) }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Lo que se ve en la notificación; la duración se cuenta sola con el cronómetro. */
    private data class NotificationKey(
        val state: CallState,
        val peerName: String,
        val isWalkie: Boolean,
        val startedAt: Long?
    ) {
        constructor(state: CallState, ui: CallUiState) : this(state, ui.peerName, ui.isWalkie, ui.callStartedAt)
    }

    private fun currentKey() = NotificationKey(session.callState.value, session.callUiState.value)

    @SuppressLint("MissingPermission")
    private fun update(key: NotificationKey) {
        if (key.state == CallState.ENDED || key.state == CallState.IDLE) return
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(key))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.call_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.call_channel_description)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(key: NotificationKey): Notification {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openCall = PendingIntent.getActivity(this, 0, CallScreens.showIntent(this, key.isWalkie), piFlags)
        val hangUp = PendingIntent.getBroadcast(
            this, 4,
            Intent(this, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_HANG_UP),
            piFlags
        )
        val status = when (key.state) {
            CallState.DIALING -> getString(R.string.connecting)
            CallState.CONNECTING -> getString(R.string.calling)
            CallState.RECONNECTING -> getString(R.string.reconnecting, "").trim()
            else -> getString(if (key.isWalkie) R.string.walkie_in_progress else R.string.call_in_progress)
        }
        val title = key.peerName.ifEmpty { getString(R.string.app_name) }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(status)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openCall)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
        if (key.state == CallState.IN_CALL && key.startedAt != null) {
            builder.setWhen(key.startedAt).setShowWhen(true).setUsesChronometer(true)
        }
        val caller = Person.Builder().setName(title).setImportant(true).build()
        return try {
            builder.setStyle(NotificationCompat.CallStyle.forOngoingCall(caller, hangUp)).build()
        } catch (e: Exception) {
            builder.setStyle(null).addAction(0, getString(R.string.end_call), hangUp).build()
        }
    }

    companion object {
        const val NOTIFICATION_ID = 1
        const val CHANNEL_ID = "vollama_call_channel"
    }
}
