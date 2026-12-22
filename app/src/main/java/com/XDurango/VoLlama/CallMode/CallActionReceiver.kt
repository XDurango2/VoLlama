package com.XDurango.VoLlama.CallMode

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/** Botones "Rechazar" de la llamada entrante y "Colgar" de la llamada en curso. */
class CallActionReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface CallSessionEntryPoint {
        fun callSession(): CallSession
    }

    override fun onReceive(context: Context, intent: Intent) {
        val session = EntryPointAccessors
            .fromApplication(context.applicationContext, CallSessionEntryPoint::class.java)
            .callSession()
        when (intent.action) {
            ACTION_DECLINE -> session.decline()
            ACTION_HANG_UP -> session.hangUp()
        }
    }

    companion object {
        const val ACTION_DECLINE = "com.XDurango.VoLlama.action.DECLINE"
        const val ACTION_HANG_UP = "com.XDurango.VoLlama.action.HANG_UP"
    }
}
