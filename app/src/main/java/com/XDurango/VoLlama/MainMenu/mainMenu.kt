package com.XDurango.VoLlama.MainMenu

import com.XDurango.VoLlama.CallMode.CallState
import com.XDurango.VoLlama.CallMode.CallUiState
import com.XDurango.VoLlama.Nearby.NearbyConnectionService
import com.XDurango.VoLlama.Nearby.RememberedPeers
import com.google.android.gms.nearby.connection.ConnectionInfo


data class MainMenuUiState(
    val showBottomSheet: Boolean = false,
    val endpointName: String = "",

    /** Fin de la búsqueda de 60 s (`SystemClock.elapsedRealtime`), o null si no está buscando. */
    val searchEndsAt: Long? = null,

    val discoveredEndpoints:
    List<NearbyConnectionService.DiscoveredEndpoint> = emptyList(),

    val connectedEndpoints: Set<Pair<String, ConnectionInfo>> = emptySet(),

    val rememberedPeers: List<RememberedPeers.Peer> = emptyList(),

    val nearbyStatus: NearbyConnectionService.NearbyStatus =
        NearbyConnectionService.NearbyStatus.IDLE,

    /** Teléfono al que se está conectando para llamar, o null. */
    val connectingPeerId: String? = null,
    val connectingWalkie: Boolean = false
) {
    /** Los teléfonos recordados (conectados o no) y luego los conectados sin recordar. */
    val knownDevices: List<KnownDevice>
        get() {
            val connected = connectedEndpoints.associate { (endpointId, info) ->
                NearbyConnectionService.peerId(info.endpointName) to
                    (endpointId to NearbyConnectionService.displayName(info.endpointName))
            }
            val remembered = rememberedPeers.map { peer ->
                KnownDevice(peer.id, connected[peer.id]?.second ?: peer.name, connected[peer.id]?.first, remembered = true)
            }
            val rememberedIds = rememberedPeers.map { it.id }.toSet()
            val others = connected.filterKeys { it !in rememberedIds }.map { (peerId, ep) ->
                KnownDevice(peerId, ep.second, ep.first, remembered = false)
            }
            return remembered + others
        }
}

data class KnownDevice(
    val peerId: String,
    val name: String,
    /** null si no está conectado. */
    val endpointId: String?,
    val remembered: Boolean
)

data class CallRequest(val peerId: String, val name: String, val walkie: Boolean)

data class OngoingCall(val state: CallState, val ui: CallUiState)


sealed interface MainEvent {

    data object StartConnection : MainEvent
    data object CloseBottomSheet : MainEvent
    data object RestartSearch : MainEvent

    data class Connect(val endpointId: String) : MainEvent

    data class Disconnect(val endpointId: String) : MainEvent

    data class Forget(val peerId: String) : MainEvent

    data class SetPinned(val endpointId: String, val pinned: Boolean) : MainEvent

    data class CallPeer(val peerId: String, val name: String, val walkie: Boolean) : MainEvent

    data object CancelConnecting : MainEvent
}
