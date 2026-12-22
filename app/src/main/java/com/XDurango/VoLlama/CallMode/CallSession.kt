package com.XDurango.VoLlama.CallMode

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import com.XDurango.VoLlama.Audio.AudioEngine
import com.XDurango.VoLlama.Nearby.NearbyConnectionService
import com.XDurango.VoLlama.Nearby.NearbyConnectionService.ConnectionSignalsTypes
import com.google.android.gms.nearby.connection.ConnectionInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * La llamada en curso, independiente de cualquier pantalla: puede sonar, sobrevivir y reanudarse
 * con la app cerrada. Las pantallas de llamada solo observan este estado y envían eventos.
 *
 * El otro teléfono se identifica por su id permanente; el endpointId de Nearby cambia en cada
 * reconexión.
 */
@SuppressLint("MissingPermission")
@Singleton
class CallSession @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val nearby: NearbyConnectionService,
    private val audioEngine: AudioEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    companion object {
        private const val RING_ACK_TIMEOUT_MS = 5_000L
        private const val RING_TIMEOUT_MS = 30_000L
        private const val ANSWER_TIMEOUT_MS = 40_000L
        private const val RESUME_WINDOW_MS = 5 * 60_000L
    }

    private val _callState = MutableStateFlow(CallState.IDLE)
    val callState: StateFlow<CallState> = _callState.asStateFlow()

    private val _callUiState = MutableStateFlow(CallUiState())
    val callUiState: StateFlow<CallUiState> = _callUiState.asStateFlow()

    private val _walkieTalkieUiState = MutableStateFlow(WalkieTalkieUiState())
    val walkieTalkieUiState: StateFlow<WalkieTalkieUiState> = _walkieTalkieUiState.asStateFlow()

    private var peerId: String? = null
    private var endpointId: String? = null
    private var ringAck: CompletableDeferred<Unit>? = null
    private var pendingStream: InputStream? = null
    private var audioModeSet = false

    private var dialJob: Job? = null
    private var ringTimeoutJob: Job? = null
    private var answerTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private var callTimerJob: Job? = null

    private val reconnectWakeLock: PowerManager.WakeLock =
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoLlama:Reconnect")
            .apply { setReferenceCounted(false) }

    val inCall: Boolean get() = _callState.value != CallState.IDLE && _callState.value != CallState.ENDED

    fun currentEndpointId(): String = endpointId ?: ""

    init {
        audioEngine.onCaptureError = { scope.launch { hangUp() } }
        audioEngine.onPlaybackEnded = { _walkieTalkieUiState.update { it.copy(isReceiving = false) } }
        scope.launch { nearby.callSignals.collect { onSignal(it) } }
        scope.launch { nearby.incomingStreams.collect { (id, stream) -> onStream(id, stream) } }
        scope.launch { nearby.connectedEndpoints.collect { onConnectionsChanged(it) } }
    }

    // ── Llamada saliente ──────────────────────────────────────────────────────

    fun dial(targetId: String, name: String, walkie: Boolean) {
        if (inCall || targetId.isEmpty()) return
        begin(targetId, name, walkie, incoming = false)
        _callState.value = CallState.DIALING
        dialJob = scope.launch {
            var ep = nearby.endpointForPeer(targetId)
            // Una conexión que parece viva pero no contesta se descarta y se marca de nuevo.
            if (ep != null && !ring(ep, walkie)) {
                nearby.dropEndpoint(ep)
                ep = null
            }
            if (ep == null) {
                ep = nearby.dial(targetId)
                if (ep == null || !ring(ep, walkie)) {
                    finish(CallEndReason.UNREACHABLE)
                    return@launch
                }
            }
            if (_callState.value != CallState.DIALING) return@launch
            _callState.value = CallState.CONNECTING
            answerTimeoutJob = scope.launch {
                delay(ANSWER_TIMEOUT_MS)
                if (_callState.value == CallState.CONNECTING) {
                    endpointId?.let { nearby.sendCallSignal(it, ConnectionSignalsTypes.CALL_ENDED) }
                    finish(CallEndReason.NO_ANSWER)
                }
            }
        }
    }

    private suspend fun ring(ep: String, walkie: Boolean): Boolean {
        val ack = CompletableDeferred<Unit>()
        ringAck = ack
        endpointId = ep
        nearby.sendCallSignal(
            ep,
            if (walkie) ConnectionSignalsTypes.INCOMING_WALKIE_TALKIE else ConnectionSignalsTypes.INCOMING_CALL
        )
        return withTimeoutOrNull(RING_ACK_TIMEOUT_MS) { ack.await() } != null
    }

    private fun onRemoteAccepted() {
        val state = _callState.value
        if (state != CallState.DIALING && state != CallState.CONNECTING) return
        val ep = endpointId ?: return
        ringAck?.complete(Unit)
        answerTimeoutJob?.cancel()
        startAudio()
        _callState.value = CallState.IN_CALL
        _callUiState.update { it.copy(isInCall = true) }
        startCallTimer()
        if (!_callUiState.value.isWalkie) audioEngine.startCapture(ep, scope)
        pendingStream?.let { stream ->
            pendingStream = null
            _walkieTalkieUiState.update { it.copy(isReceiving = true) }
            audioEngine.startPlayback(stream, scope)
        }
    }

    // ── Llamada entrante ──────────────────────────────────────────────────────

    private fun onIncoming(signal: NearbyConnectionService.ConnectionSignal) {
        val from = NearbyConnectionService.peerId(signal.senderName)
        val name = NearbyConnectionService.displayName(signal.senderName)
        val walkie = signal.type == ConnectionSignalsTypes.INCOMING_WALKIE_TALKIE
        val state = _callState.value

        // Los dos marcaron a la vez: gana la llamada del id menor y el otro la contesta.
        if ((state == CallState.DIALING || state == CallState.CONNECTING) && from == peerId) {
            if (nearby.localId < from) return
            dialJob?.cancel()
            answerTimeoutJob?.cancel()
            endpointId = signal.senderId
            _callUiState.update { it.copy(isWalkie = walkie, isIncoming = true) }
            nearby.sendCallSignal(signal.senderId, ConnectionSignalsTypes.RINGING)
            _callState.value = CallState.RINGING
            answer()
            return
        }
        if (inCall) {
            nearby.sendCallSignal(signal.senderId, ConnectionSignalsTypes.CALL_REJECTED)
            return
        }

        begin(from, name, walkie, incoming = true)
        endpointId = signal.senderId
        _callState.value = CallState.RINGING
        nearby.sendCallSignal(signal.senderId, ConnectionSignalsTypes.RINGING)
        CallNotifications.showIncoming(context, name, walkie)
        if (nearby.isAppInForeground) {
            context.startActivity(
                Intent(context, IncomingCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        ringTimeoutJob = scope.launch {
            delay(RING_TIMEOUT_MS)
            if (_callState.value == CallState.RINGING) {
                endpointId?.let { nearby.sendCallSignal(it, ConnectionSignalsTypes.NO_ANSWER) }
                CallNotifications.showMissed(context, name)
                finish(CallEndReason.NO_ANSWER)
            }
        }
    }

    fun answer() {
        if (_callState.value != CallState.RINGING) return
        val ep = endpointId ?: return
        ringTimeoutJob?.cancel()
        CallNotifications.cancelIncoming(context)
        nearby.sendCallSignal(ep, ConnectionSignalsTypes.CALL_ACCEPTED)
        startAudio()
        _callState.value = CallState.IN_CALL
        _callUiState.update { it.copy(isInCall = true) }
        startCallTimer()
        if (!_callUiState.value.isWalkie) audioEngine.startCapture(ep, scope)
    }

    fun decline() {
        if (_callState.value != CallState.RINGING) return
        endpointId?.let { nearby.sendCallSignal(it, ConnectionSignalsTypes.CALL_REJECTED) }
        finish(null)
    }

    fun hangUp() {
        if (!inCall) return
        endpointId?.let { nearby.sendCallSignal(it, ConnectionSignalsTypes.CALL_ENDED) }
        finish(null)
    }

    // ── Controles ─────────────────────────────────────────────────────────────

    fun onCallEvent(event: CallEvent) {
        when (event) {
            CallEvent.ToggleMute -> {
                val muted = !_callUiState.value.isMuted
                _callUiState.update { it.copy(isMuted = muted) }
                audioEngine.isMuted = muted
            }
            CallEvent.ToggleSpeaker -> {
                val speaker = !_callUiState.value.isSpeakerOn
                _callUiState.update { it.copy(isSpeakerOn = speaker) }
                audioEngine.setSpeakerOn(speaker)
            }
            CallEvent.EndCall -> hangUp()
        }
    }

    fun onWalkieTalkieEvent(event: WalkieTalkieEvent) {
        when (event) {
            WalkieTalkieEvent.PressToTalk -> {
                if (_callState.value != CallState.IN_CALL) return
                val ep = endpointId ?: return
                audioEngine.startCapture(ep, scope)
                _walkieTalkieUiState.update { it.copy(isTransmitting = true) }
            }
            WalkieTalkieEvent.ReleaseToTalk -> {
                audioEngine.stopCapture()
                _walkieTalkieUiState.update { it.copy(isTransmitting = false) }
            }
        }
    }

    // ── Señales y conexión ────────────────────────────────────────────────────

    private fun onSignal(signal: NearbyConnectionService.ConnectionSignal) {
        val fromPeer = NearbyConnectionService.peerId(signal.senderName) == peerId
        val state = _callState.value
        when (signal.type) {
            ConnectionSignalsTypes.INCOMING_CALL,
            ConnectionSignalsTypes.INCOMING_WALKIE_TALKIE -> onIncoming(signal)
            ConnectionSignalsTypes.RINGING -> if (fromPeer) ringAck?.complete(Unit)
            ConnectionSignalsTypes.CALL_ACCEPTED -> if (fromPeer) onRemoteAccepted()
            ConnectionSignalsTypes.CALL_REJECTED ->
                if (fromPeer && (state == CallState.DIALING || state == CallState.CONNECTING)) {
                    finish(CallEndReason.REJECTED)
                }
            ConnectionSignalsTypes.NO_ANSWER ->
                if (fromPeer && (state == CallState.DIALING || state == CallState.CONNECTING)) {
                    finish(CallEndReason.NO_ANSWER)
                }
            ConnectionSignalsTypes.CALL_ENDED, ConnectionSignalsTypes.BYE ->
                if (fromPeer && inCall) {
                    if (state == CallState.RINGING) CallNotifications.showMissed(context, _callUiState.value.peerName)
                    finish(null)
                }
            ConnectionSignalsTypes.RESUME ->
                if (!fromPeer || (state != CallState.IN_CALL && state != CallState.RECONNECTING)) {
                    nearby.sendCallSignal(signal.senderId, ConnectionSignalsTypes.CALL_ENDED)
                }
            else -> Unit
        }
    }

    private fun onStream(id: String, stream: InputStream) {
        val state = _callState.value
        when {
            id != endpointId -> closeQuietly(stream)
            state == CallState.IN_CALL -> {
                _walkieTalkieUiState.update { it.copy(isReceiving = true) }
                audioEngine.startPlayback(stream, scope)
            }
            state == CallState.DIALING || state == CallState.CONNECTING -> {
                // El audio llegó antes que CALL_ACCEPTED.
                pendingStream?.let { closeQuietly(it) }
                pendingStream = stream
            }
            else -> closeQuietly(stream)
        }
    }

    private fun onConnectionsChanged(endpoints: Set<Pair<String, ConnectionInfo>>) {
        val target = peerId ?: return
        val ep = endpoints.firstOrNull { NearbyConnectionService.peerId(it.second.endpointName) == target }?.first
        when (_callState.value) {
            CallState.IN_CALL -> when {
                ep == null -> startReconnecting(target)
                ep != endpointId -> {
                    audioEngine.stopAll()
                    resumeOn(ep)
                }
            }
            CallState.RECONNECTING -> if (ep != null) resumeOn(ep)
            CallState.CONNECTING, CallState.RINGING -> if (ep == null) {
                if (_callState.value == CallState.RINGING) {
                    CallNotifications.showMissed(context, _callUiState.value.peerName)
                }
                finish(CallEndReason.LOST)
            }
            else -> Unit
        }
    }

    private fun startReconnecting(target: String) {
        audioEngine.stopAll()
        _walkieTalkieUiState.value = WalkieTalkieUiState()
        endpointId = null
        pendingStream?.let { closeQuietly(it) }
        pendingStream = null
        _callState.value = CallState.RECONNECTING
        reconnectWakeLock.acquire(RESUME_WINDOW_MS + 10_000L)
        nearby.resume(target)
        val deadline = SystemClock.elapsedRealtime() + RESUME_WINDOW_MS
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            while (isActive) {
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) break
                _callUiState.update { it.copy(reconnectMillisLeft = left) }
                delay(1_000L)
            }
            finish(CallEndReason.LOST)
        }
    }

    private fun resumeOn(ep: String) {
        reconnectJob?.cancel()
        reconnectWakeLock.takeIf { it.isHeld }?.release()
        nearby.stopResume()
        endpointId = ep
        nearby.sendCallSignal(ep, ConnectionSignalsTypes.RESUME)
        _callUiState.update { it.copy(reconnectMillisLeft = null) }
        _callState.value = CallState.IN_CALL
        if (!_callUiState.value.isWalkie) audioEngine.startCapture(ep, scope)
    }

    // ── Ciclo de vida ─────────────────────────────────────────────────────────

    private fun begin(targetId: String, name: String, walkie: Boolean, incoming: Boolean) {
        cancelJobs()
        pendingStream?.let { closeQuietly(it) }
        pendingStream = null
        peerId = targetId
        endpointId = null
        audioEngine.isMuted = false
        _callUiState.value = CallUiState(peerName = name, isWalkie = walkie, isIncoming = incoming)
        _walkieTalkieUiState.value = WalkieTalkieUiState()
        nearby.setCallActive(true)
    }

    private fun finish(reason: CallEndReason?) {
        cancelJobs()
        reconnectWakeLock.takeIf { it.isHeld }?.release()
        ringAck = null
        nearby.stopResume()
        CallNotifications.cancelIncoming(context)
        audioEngine.stopAll()
        if (audioModeSet) {
            audioEngine.resetAudioMode()
            audioModeSet = false
        }
        pendingStream?.let { closeQuietly(it) }
        pendingStream = null
        context.stopService(Intent(context, CallAudioService::class.java))
        _walkieTalkieUiState.value = WalkieTalkieUiState()
        _callUiState.update { it.copy(isInCall = false, endReason = reason, reconnectMillisLeft = null) }
        _callState.value = CallState.ENDED
        peerId = null
        endpointId = null
        nearby.setCallActive(false)
    }

    private fun cancelJobs() {
        dialJob?.cancel()
        ringTimeoutJob?.cancel()
        answerTimeoutJob?.cancel()
        reconnectJob?.cancel()
        callTimerJob?.cancel()
        callTimerJob = null
    }

    private fun startAudio() {
        audioEngine.startAudioMode()
        audioModeSet = true
    }

    private fun startCallTimer() {
        if (callTimerJob?.isActive == true) return
        callTimerJob = scope.launch {
            val start = System.currentTimeMillis()
            _callUiState.update { it.copy(callStartedAt = start) }
            while (isActive) {
                _callUiState.update { it.copy(callDuration = System.currentTimeMillis() - start) }
                delay(1000)
            }
        }
    }

    private fun closeQuietly(stream: InputStream) {
        try { stream.close() } catch (_: Exception) {}
    }
}

// ── Modelos de estado ─────────────────────────────────────────────────────────

enum class CallState { IDLE, DIALING, CONNECTING, RINGING, IN_CALL, RECONNECTING, ENDED }

enum class CallEndReason { REJECTED, UNREACHABLE, NO_ANSWER, LOST }

data class CallUiState(
    val peerName: String = "",
    val isWalkie: Boolean = false,
    val isIncoming: Boolean = false,
    val isInCall: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val callDuration: Long = 0L,
    /** `System.currentTimeMillis()` al conectar la llamada, o null si aún no conecta. */
    val callStartedAt: Long? = null,
    val reconnectMillisLeft: Long? = null,
    val endReason: CallEndReason? = null
)

data class WalkieTalkieUiState(
    val isTransmitting: Boolean = false,
    val isReceiving: Boolean = false
)

sealed class CallEvent {
    data object ToggleMute : CallEvent()
    data object ToggleSpeaker : CallEvent()
    data object EndCall : CallEvent()
}

sealed class WalkieTalkieEvent {
    data object PressToTalk : WalkieTalkieEvent()
    data object ReleaseToTalk : WalkieTalkieEvent()
}
