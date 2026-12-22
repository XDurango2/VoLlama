package com.XDurango.VoLlama.MainMenu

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
        NearbyConnectionService.NearbyStatus.IDLE
)


sealed interface MainEvent {

    data object StartConnection : MainEvent
    data object CloseBottomSheet : MainEvent
    data object RestartSearch : MainEvent

    data class Connect(val endpointId: String) : MainEvent

    data class Disconnect(val endpointId: String) : MainEvent

    data class Forget(val peerId: String) : MainEvent

    data class SetPinned(val endpointId: String, val pinned: Boolean) : MainEvent
}
