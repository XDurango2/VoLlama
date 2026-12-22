package com.XDurango.VoLlama.CallMode

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.XDurango.VoLlama.AppLanguage
import com.XDurango.VoLlama.MainActivity
import com.XDurango.VoLlama.R

/** Notificación de llamada entrante (suena y abre la pantalla completa) y de llamada perdida. */
@SuppressLint("MissingPermission")
object CallNotifications {
    private const val CHANNEL_INCOMING = "vollama_incoming"
    private const val CHANNEL_MISSED = "vollama_missed"
    private const val ID_INCOMING = 10
    private const val ID_MISSED = 11
    private val VIBRATION = longArrayOf(0, 1000, 1000)

    fun showIncoming(context: Context, peerName: String, walkie: Boolean) {
        val strings = AppLanguage.wrap(context)
        createChannels(strings)
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val fullScreen = PendingIntent.getActivity(
            context, 0,
            Intent(context, IncomingCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            piFlags
        )
        val answer = PendingIntent.getActivity(context, 1, CallScreens.answerIntent(context, walkie), piFlags)
        val decline = PendingIntent.getBroadcast(
            context, 2,
            Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE),
            piFlags
        )
        val caller = Person.Builder().setName(peerName).setImportant(true).build()

        val builder = NotificationCompat.Builder(context, CHANNEL_INCOMING)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(peerName)
            .setContentText(strings.getString(if (walkie) R.string.walkie_request else R.string.call_request))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(fullScreen)
            .setFullScreenIntent(fullScreen, true)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), AudioManager.STREAM_RING)
            .setVibrate(VIBRATION)

        val plain = {
            builder.setStyle(null)
                .addAction(0, strings.getString(R.string.decline), decline)
                .addAction(0, strings.getString(R.string.answer_call), answer)
                .build()
        }
        // Sin permiso de pantalla completa el sistema descarta una notificación CallStyle.
        val notification = if (canUseFullScreen(context)) {
            try {
                builder.setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, answer)).build()
            } catch (e: Exception) {
                plain()
            }
        } else {
            plain()
        }
        // Repite el tono hasta contestar, rechazar o que se cancele.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        try {
            NotificationManagerCompat.from(context).notify(ID_INCOMING, notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun cancelIncoming(context: Context) {
        NotificationManagerCompat.from(context).cancel(ID_INCOMING)
    }

    fun showMissed(context: Context, peerName: String) {
        val strings = AppLanguage.wrap(context)
        createChannels(strings)
        val open = PendingIntent.getActivity(
            context, 3,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle(strings.getString(R.string.missed_call_from, peerName))
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_MISSED, notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun canUseFullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val incoming = NotificationChannel(
            CHANNEL_INCOMING,
            context.getString(R.string.incoming_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
            vibrationPattern = VIBRATION
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val missed = NotificationChannel(
            CHANNEL_MISSED,
            context.getString(R.string.missed_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannels(listOf(incoming, missed))
    }
}
