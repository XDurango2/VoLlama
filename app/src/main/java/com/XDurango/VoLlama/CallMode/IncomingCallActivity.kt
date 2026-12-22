package com.XDurango.VoLlama.CallMode

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.outlined.ConnectWithoutContact
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.XDurango.VoLlama.AppLanguage
import com.XDurango.VoLlama.R
import com.XDurango.VoLlama.ui.theme.VoLlamaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Pantalla de llamada entrante; aparece sobre la pantalla de bloqueo y enciende la pantalla. */
@AndroidEntryPoint
class IncomingCallActivity : ComponentActivity() {

    @Inject
    lateinit var session: CallSession

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen(turnScreenOn = true)

        lifecycleScope.launch {
            session.callState.collect { if (it != CallState.RINGING) finish() }
        }

        setContent {
            VoLlamaTheme {
                val ui by session.callUiState.collectAsState()
                BackHandler { session.decline() }
                IncomingCallScreen(
                    peerName = ui.peerName,
                    walkie = ui.isWalkie,
                    onAnswer = {
                        startActivity(CallScreens.answerIntent(this, ui.isWalkie))
                        finish()
                    },
                    onDecline = { session.decline() }
                )
            }
        }
    }
}

@Composable
private fun IncomingCallScreen(
    peerName: String,
    walkie: Boolean,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    Scaffold(containerColor = Color(0xFF121212)) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    modifier = Modifier.size(140.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = peerName.take(1).uppercase().ifEmpty { "?" },
                            style = MaterialTheme.typography.displayLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(32.dp))
                Text(
                    text = peerName,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(if (walkie) R.string.walkie_request else R.string.call_request),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.LightGray.copy(alpha = 0.8f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                RoundCallButton(
                    icon = Icons.Filled.CallEnd,
                    label = stringResource(R.string.decline),
                    color = Color(0xFFF44336),
                    onClick = onDecline
                )
                RoundCallButton(
                    icon = if (walkie) Icons.Outlined.ConnectWithoutContact else Icons.Filled.Call,
                    label = stringResource(R.string.answer_call),
                    color = Color(0xFF4CAF50),
                    onClick = onAnswer
                )
            }
        }
    }
}

@Composable
private fun RoundCallButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            modifier = Modifier.size(80.dp),
            shape = CircleShape,
            color = color,
            onClick = onClick
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = label, modifier = Modifier.size(36.dp), tint = Color.White)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(label, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
    }
}
