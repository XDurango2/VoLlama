package com.XDurango.VoLlama.CallMode

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import com.XDurango.VoLlama.AppLanguage
import com.XDurango.VoLlama.MainActivity
import com.XDurango.VoLlama.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Intents para abrir las pantallas de llamada. */
object CallScreens {
    private const val EXTRA_ACTION = "ACTION"
    private const val EXTRA_PEER_ID = "PEER_ID"
    private const val EXTRA_PEER_NAME = "PEER_NAME"
    private const val ACTION_DIAL = "dial"
    private const val ACTION_ANSWER = "answer"

    private fun activityFor(walkie: Boolean): Class<out Activity> =
        if (walkie) WalkieTalkieActivity::class.java else CallModeActivity::class.java

    fun dialIntent(context: Context, peerId: String, peerName: String, walkie: Boolean): Intent =
        Intent(context, activityFor(walkie))
            .putExtra(EXTRA_ACTION, ACTION_DIAL)
            .putExtra(EXTRA_PEER_ID, peerId)
            .putExtra(EXTRA_PEER_NAME, peerName)

    fun answerIntent(context: Context, walkie: Boolean): Intent =
        Intent(context, activityFor(walkie))
            .putExtra(EXTRA_ACTION, ACTION_ANSWER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun showIntent(context: Context, walkie: Boolean): Intent =
        Intent(context, activityFor(walkie)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    internal fun handle(intent: Intent, session: CallSession, walkie: Boolean) {
        when (intent.getStringExtra(EXTRA_ACTION)) {
            ACTION_DIAL -> session.dial(
                intent.getStringExtra(EXTRA_PEER_ID) ?: "",
                intent.getStringExtra(EXTRA_PEER_NAME) ?: "",
                walkie
            )
            ACTION_ANSWER -> session.answer()
        }
    }
}

fun Activity.showOverLockScreen(turnScreenOn: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        setShowWhenLocked(true)
        if (turnScreenOn) setTurnScreenOn(true)
    } else {
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                if (turnScreenOn) WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON else 0
        )
    }
}

/**
 * Base de las pantallas de llamada y walkie-talkie: arranca el servicio de micrófono, ejecuta la
 * acción del intent y se cierra cuando la llamada termina.
 */
abstract class BaseCallActivity : ComponentActivity() {

    @Inject
    lateinit var session: CallSession

    protected abstract val isWalkieScreen: Boolean

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen(turnScreenOn = false)
        // Atrás vuelve al menú principal sin colgar; la llamada sigue en segundo plano.
        onBackPressedDispatcher.addCallback(this) {
            startActivity(
                Intent(this@BaseCallActivity, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            )
            finish()
        }
        if (savedInstanceState == null) {
            startService(Intent(this, CallAudioService::class.java))
            CallScreens.handle(intent, session, isWalkieScreen)
        }

        lifecycleScope.launch {
            session.callState.collect { state ->
                if (state == CallState.ENDED || state == CallState.IDLE) {
                    delay(if (session.callUiState.value.endReason != null) 2000L else 500L)
                    finish()
                }
            }
        }
        // Si los dos marcaron a la vez con modos distintos, se muestra el modo de la llamada que ganó.
        lifecycleScope.launch {
            session.callUiState.map { it.isWalkie }.distinctUntilChanged().collect { walkie ->
                if (walkie != isWalkieScreen && session.inCall) {
                    startActivity(CallScreens.showIntent(this@BaseCallActivity, walkie))
                    finish()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        CallScreens.handle(intent, session, isWalkieScreen)
    }
}

/** Texto de estado compartido por las dos pantallas de llamada. */
@Composable
internal fun callStatusText(state: CallState, ui: CallUiState, inCallText: String): String = when (state) {
    CallState.DIALING -> stringResource(R.string.connecting)
    CallState.CONNECTING -> stringResource(R.string.calling)
    CallState.RECONNECTING -> stringResource(R.string.reconnecting, formatDuration(ui.reconnectMillisLeft ?: 0L))
    CallState.ENDED -> when (ui.endReason) {
        CallEndReason.REJECTED ->
            stringResource(if (ui.isWalkie) R.string.request_declined else R.string.call_declined)
        CallEndReason.UNREACHABLE -> stringResource(R.string.couldnt_reach, ui.peerName)
        CallEndReason.NO_ANSWER -> stringResource(R.string.no_answer)
        CallEndReason.LOST -> stringResource(R.string.connection_lost)
        null -> ""
    }
    else -> inCallText
}
