package com.XDurango.VoLlama.CallMode

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/** Botón "Rechazar" de la notificación de llamada entrante. */
class CallActionReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface CallSessionEntryPoint {
        fun callSession(): CallSession
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DECLINE) {
            EntryPointAccessors
                .fromApplication(context.applicationContext, CallSessionEntryPoint::class.java)
                .callSession()
                .decline()
        }
    }

    companion object {
        const val ACTION_DECLINE = "com.XDurango.VoLlama.action.DECLINE"
    }
}
