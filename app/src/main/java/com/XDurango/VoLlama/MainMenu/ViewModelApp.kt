package com.XDurango.VoLlama.MainMenu

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.viewModelScope
import com.XDurango.VoLlama.Nearby.NearbyConnectionService
import com.XDurango.VoLlama.R
import com.google.android.gms.nearby.connection.ConnectionInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ViewModelApp @Inject constructor(private val nearbyService: NearbyConnectionService, application: Application) : AndroidViewModel(application) {


    // ---------------- UI STATE ----------------
    private val _uiState = MutableStateFlow(MainMenuUiState(endpointName = nearbyService.displayName))
    val uiState = _uiState.asStateFlow()

    // ---------------- ONE-SHOT EVENTS ----------------
    private val _toastMessage = MutableStateFlow<Int?>(null)
    val toastMessage: StateFlow<Int?> = _toastMessage.asStateFlow()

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
        }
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
