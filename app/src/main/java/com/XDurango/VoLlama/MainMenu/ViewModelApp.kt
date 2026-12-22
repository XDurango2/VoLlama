package com.XDurango.VoLlama.MainMenu

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.viewModelScope
import com.XDurango.VoLlama.CallMode.CallSession
import com.XDurango.VoLlama.CallMode.CallState
import com.XDurango.VoLlama.Nearby.NearbyConnectionService
import com.XDurango.VoLlama.R
import com.google.android.gms.nearby.connection.ConnectionInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ViewModelApp @Inject constructor(
    private val nearbyService: NearbyConnectionService,
    callSession: CallSession,
    application: Application
) : AndroidViewModel(application) {


    // ---------------- UI STATE ----------------
    private val _uiState = MutableStateFlow(MainMenuUiState(endpointName = nearbyService.displayName))
    val uiState = _uiState.asStateFlow()

    /** Llamada en curso fuera de la pantalla de llamada, o null. Una llamada entrante sin contestar no cuenta. */
    val ongoingCall: StateFlow<OngoingCall?> =
        combine(callSession.callState, callSession.callUiState) { state, ui ->
            if (state == CallState.IDLE || state == CallState.ENDED || state == CallState.RINGING) null
            else OngoingCall(state, ui)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ---------------- ONE-SHOT EVENTS ----------------
    private val _toastMessage = MutableStateFlow<Int?>(null)
    val toastMessage: StateFlow<Int?> = _toastMessage.asStateFlow()

    /** Llamada lista para abrir: el teléfono ya está conectado. */
    private val _openCall = MutableStateFlow<CallRequest?>(null)
    val openCall: StateFlow<CallRequest?> = _openCall.asStateFlow()

    /** Nombre del teléfono al que no se pudo conectar. */
    private val _unreachable = MutableStateFlow<String?>(null)
    val unreachable: StateFlow<String?> = _unreachable.asStateFlow()

    private var connectJob: Job? = null

    val showConnectionDialog: LiveData<Pair<String, ConnectionInfo>?> =
        nearbyService.showConnectionDialog

    // ---------------- INIT ----------------
    init {
        observeNearby()
    }

    // ---------------- EVENT HANDLER ----------------
    fun onEvent(event: MainEvent) {
        when (event) {

            MainEvent.StartConnection -> {
                nearbyService.openPairing()
            }

            MainEvent.CloseBottomSheet -> {
                nearbyService.closePairing()
            }

            is MainEvent.Connect -> {
                nearbyService.requestConnection(event.endpointId)
                _toastMessage.value = R.string.toast_connecting
            }

            MainEvent.RestartSearch -> {
                nearbyService.startSearchWindow()
            }

            is MainEvent.Disconnect -> {
                nearbyService.disconnectFromEndpoint(event.endpointId)
                _toastMessage.value = R.string.toast_disconnected
            }

            is MainEvent.Forget -> {
                nearbyService.forgetPeer(event.peerId)
            }

            is MainEvent.SetPinned -> {
                nearbyService.setPinned(event.endpointId, event.pinned)
            }

            is MainEvent.CallPeer -> callPeer(event.peerId, event.name, event.walkie)

            MainEvent.CancelConnecting -> {
                connectJob?.cancel()
                connectJob = null
                _uiState.update { it.copy(connectingPeerId = null) }
            }
        }
    }

    /** Si el teléfono no está conectado, se conecta primero y la llamada se abre al conectar. */
    private fun callPeer(peerId: String, name: String, walkie: Boolean) {
        connectJob?.cancel()
        if (nearbyService.endpointForPeer(peerId) != null) {
            _uiState.update { it.copy(connectingPeerId = null) }
            _openCall.value = CallRequest(peerId, name, walkie)
            return
        }
        _uiState.update { it.copy(connectingPeerId = peerId, connectingWalkie = walkie) }
        connectJob = viewModelScope.launch {
            val job = coroutineContext.job
            try {
                if (nearbyService.dial(peerId) != null) {
                    _openCall.value = CallRequest(peerId, name, walkie)
                } else {
                    _unreachable.value = name
                }
            } finally {
                if (connectJob === job) {
                    connectJob = null
                    _uiState.update { it.copy(connectingPeerId = null) }
                }
            }
        }
    }

    fun clearOpenCall() {
        _openCall.value = null
    }

    fun clearUnreachable() {
        _unreachable.value = null
    }

    /** Llamado cuando el usuario concede los permisos por primera vez: abre la hoja de conexión. */
    fun onPermissionsGranted() {
        nearbyService.openPairingIfIdle()
    }

    // ---------------- STATE SYNC ----------------
    private fun observeNearby() {
        viewModelScope.launch {
            combine(
                nearbyService.discoveredEndpoints,
                nearbyService.connectedEndpoints,
                nearbyService.nearbyMode,
                nearbyService.rememberedPeers.peers,
                combine(nearbyService.searchEndsAt, nearbyService.pairingOpen, ::Pair)
            ) { discovered, connected, mode, remembered, (searchEndsAt, pairingOpen) ->
                MainMenuUiState(
                    discoveredEndpoints = discovered.map { (id, info) ->
                        NearbyConnectionService.DiscoveredEndpoint(
                            endpointId = id,
                            name = NearbyConnectionService.displayName(info.endpointName),
                            serviceId = info.serviceId,
                            fullInfo = info
                        )
                    },
                    connectedEndpoints = connected,
                    nearbyStatus = mode,
                    rememberedPeers = remembered,
                    searchEndsAt = searchEndsAt,
                    showBottomSheet = pairingOpen
                )
            }.collect { next ->
                _uiState.update { state ->
                    state.copy(
                        discoveredEndpoints = next.discoveredEndpoints,
                        connectedEndpoints = next.connectedEndpoints,
                        nearbyStatus = next.nearbyStatus,
                        rememberedPeers = next.rememberedPeers,
                        searchEndsAt = next.searchEndsAt,
                        showBottomSheet = next.showBottomSheet
                    )
                }
            }
        }
    }

    // ---------------- DIALOG ACTIONS ----------------
    fun acceptConnection(endpointId: String, remember: Boolean) {
        nearbyService.acceptConnection(endpointId, remember)
    }
    fun rejectConnection(endpointId: String) {
        nearbyService.rejectConnection(endpointId)
    }

    fun resetNearbyStatus() {
        nearbyService.resetStatus()
    }

    fun clearToastMessage() {
        _toastMessage.value = null
    }
}
