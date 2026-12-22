package com.XDurango.VoLlama

import android.app.Application
import com.XDurango.VoLlama.CallMode.CallSession
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class Vollama : Application() {

    // Creada al arrancar el proceso para atender llamadas sin ninguna pantalla abierta.
    @Inject
    lateinit var callSession: CallSession
}
