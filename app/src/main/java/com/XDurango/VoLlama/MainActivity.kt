package com.XDurango.VoLlama

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import com.XDurango.VoLlama.MainMenu.MainMenuScreen
import com.XDurango.VoLlama.Nearby.NearbyConnectionService
import com.XDurango.VoLlama.ui.theme.VoLlamaTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject


@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var nearbyService: NearbyConnectionService

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VoLlamaTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MainMenuScreen()
                }
            }
        }
    }

    // Sin conexión, la hoja de conexión se abre sola al abrir la app; al salir se cierra.
    override fun onStart() {
        super.onStart()
        nearbyService.setAppInForeground(true)
        if (AppPermissions.granted(this, AppPermissions.nearby)) nearbyService.openPairingIfIdle()
    }

    override fun onStop() {
        nearbyService.setAppInForeground(false)
        nearbyService.closePairing()
        super.onStop()
    }
}
