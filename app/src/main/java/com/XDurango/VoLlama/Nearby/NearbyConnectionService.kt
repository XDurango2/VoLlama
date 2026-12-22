package com.XDurango.VoLlama.Nearby

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import android.os.SystemClock
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.android.gms.tasks.Task
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import com.google.gson.Gson
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.resume

/**
 * El teléfono es visible (anuncia) mientras la hoja de conexión está abierta, o con la app abierta
 * si tiene teléfonos recordados. Solo busca durante los primeros 60 s de la hoja (o al tocar
 * "Buscar de nuevo"), al marcar a un teléfono y al reanudar una llamada caída.
 */
class NearbyConnectionService(private val context: Context) {

    // Vive mientras viva el proceso (el servicio es singleton): nunca se cancela,
    // solo se cancelan los jobs individuales.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    enum class NearbyStatus {
        IDLE, SEARCHING, IN_PROGRESS, REJECTED, CONNECTION_ERROR, CONNECTION_SUCCESS
    }

    enum class ConnectionSignalsTypes {
        INCOMING_CALL, INCOMING_WALKIE_TALKIE, CALL_ACCEPTED, CALL_REJECTED, CALL_ENDED,
        PING, REMEMBER, FORGET, BYE, RINGING, NO_ANSWER, RESUME
    }

    private val _nearbyStatus = MutableStateFlow(NearbyStatus.IDLE)
    val nearbyMode: StateFlow<NearbyStatus> = _nearbyStatus

    private val _connectedEndpoints = MutableStateFlow<Set<Pair<String, ConnectionInfo>>>(emptySet())
    val connectedEndpoints: StateFlow<Set<Pair<String, ConnectionInfo>>> = _connectedEndpoints

    private val _discoveredEndpoints = MutableStateFlow<List<Pair<String, DiscoveredEndpointInfo>>>(emptyList())
    val discoveredEndpoints: StateFlow<List<Pair<String, DiscoveredEndpointInfo>>> = _discoveredEndpoints.asStateFlow()

    private val _showConnectionDialog = MutableLiveData<Pair<String, ConnectionInfo>?>()
    val showConnectionDialog: LiveData<Pair<String, ConnectionInfo>?> = _showConnectionDialog

    /** Señales de llamada recibidas (todo menos PING, REMEMBER y FORGET). */
    private val _callSignals = MutableSharedFlow<ConnectionSignal>(extraBufferCapacity = 32)
    val callSignals: SharedFlow<ConnectionSignal> = _callSignals.asSharedFlow()

    /** Streams de audio entrantes: (endpointId, stream). */
    private val _incomingStreams = MutableSharedFlow<Pair<String, InputStream>>(extraBufferCapacity = 8)
    val incomingStreams: SharedFlow<Pair<String, InputStream>> = _incomingStreams.asSharedFlow()

    companion object {
        const val SERVICE_ID = "com.XDurango.VoLlama"

        // El nombre que anuncia Nearby es "<nombre visible>|<id permanente>".
        private const val ID_SEPARATOR = '|'

        // Nearby puede tardar mucho en avisar que el otro teléfono desapareció
        // (p. ej. modo avión), así que verificamos nosotros mismos.
        private const val CALL_HEARTBEAT_INTERVAL_MS = 2_000L
        private const val CALL_HEARTBEAT_TIMEOUT_MS = 10_000L
        private const val IDLE_HEARTBEAT_INTERVAL_MS = 30_000L
        private const val IDLE_HEARTBEAT_TIMEOUT_MS = 90_000L

        private const val SEARCH_RETRY_MS = 3_000L
        // Una búsqueda iniciada con la radio apagada puede no detectar cuando vuelve.
        private const val DISCOVERY_REFRESH_MS = 30_000L
        private const val ADVERTISE_REFRESH_MS = 5 * 60_000L
        private const val REQUEST_RETRY_MS = 2_000L
        private const val DIAL_TIMEOUT_MS = 30_000L
        const val SEARCH_WINDOW_MS = 60_000L
        /** El teléfono de id mayor espera esto antes de pedir la conexión, por si el otro no está buscando. */
        private const val PAIRED_FALLBACK_MS = 4_000L
        private const val BYE_FLUSH_MS = 300L
        /** Una conexión sin llamada se cierra después de este tiempo. */
        private const val LINGER_MS = 10 * 60_000L

        fun displayName(endpointName: String): String = endpointName.substringBefore(ID_SEPARATOR)
        fun peerId(endpointName: String): String = endpointName.substringAfter(ID_SEPARATOR, "")
    }

    private val prefs = context.getSharedPreferences("nearby", Context.MODE_PRIVATE)
    val localId: String = prefs.getString("local_id", null)
        ?: UUID.randomUUID().toString().take(8).also { prefs.edit().putString("local_id", it).apply() }

    val displayName = "${Build.MANUFACTURER} - ${Build.MODEL}"
    val endpoint = "$displayName$ID_SEPARATOR$localId"
    val connectionsClient by lazy { Nearby.getConnectionsClient(context) }

    /** Teléfonos que este teléfono recordó: se les acepta la conexión sin preguntar. */
    val rememberedPeers = RememberedPeers(context)
    /** Teléfonos que recordaron a este teléfono: nos aceptan sin preguntar, así que nos conectamos solos. */
    private val trustedBy = RememberedPeers(context, "trusted_by").also { trusted ->
        // Antes recordar era mutuo: cada teléfono recordado también nos recordó a nosotros.
        if (!prefs.getBoolean("trusted_by_migrated", false)) {
            rememberedPeers.peers.value.forEach { trusted.remember(it.id, it.name) }
            prefs.edit().putBoolean("trusted_by_migrated", true).apply()
        }
    }

    private val pendingConnectionInfo = mutableMapOf<String, ConnectionInfo>()
    /** Conexiones aceptadas con "Recordar este teléfono" marcado. */
    private val pendingRemember = mutableSetOf<String>()
    private val requestsInFlight = mutableSetOf<String>()

    private val lastSeen = mutableMapOf<String, Long>()
    private var heartbeatJob: Job? = null
    private var lingerJob: Job? = null
    private var callActive = false

    private var appInForeground = false
    private var dialTarget: String? = null
    private var dialResult: CompletableDeferred<String?>? = null
    private var resumeTarget: String? = null

    private var searchJob: Job? = null
    private var advertisingOn = false
    private var discoveryOn = false

    private val _searchEndsAt = MutableStateFlow<Long?>(null)
    /** Cuándo termina la búsqueda de 60 s (`SystemClock.elapsedRealtime`), o null si no hay búsqueda. */
    val searchEndsAt: StateFlow<Long?> = _searchEndsAt.asStateFlow()
    private var searchWindowJob: Job? = null
    private val searchWindowActive: Boolean get() = _searchEndsAt.value != null

    private val _pairingOpen = MutableStateFlow(false)
    /** La hoja de conexión está abierta: el teléfono es visible y, durante 60 s, también busca. */
    val pairingOpen: StateFlow<Boolean> = _pairingOpen.asStateFlow()

    val isAppInForeground: Boolean get() = appInForeground

    private val bluetoothAdapter =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val _bluetoothOn = MutableStateFlow(bluetoothAdapter?.isEnabled ?: true)
    /** Sin Bluetooth, Nearby no puede anunciar ni buscar. */
    val bluetoothOn: StateFlow<Boolean> = _bluetoothOn.asStateFlow()

    init {
        // Recordar el primer teléfono (u olvidar el último) cambia si hay que anunciar.
        serviceScope.launch { rememberedPeers.peers.drop(1).collect { updateRadios() } }

        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val on = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) ==
                    BluetoothAdapter.STATE_ON
                if (on == _bluetoothOn.value) return
                _bluetoothOn.value = on
                // Reinicia de inmediato en lugar de esperar el siguiente reintento.
                if (on) {
                    searchJob?.cancel()
                    searchJob = null
                    updateRadios()
                }
            }
        }, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    // ── Modos ─────────────────────────────────────────────────────────────────

    fun setAppInForeground(value: Boolean) {
        appInForeground = value
        updateRadios()
    }

    /** Abre la hoja de conexión y empieza la búsqueda de 60 s. */
    fun openPairing() {
        _pairingOpen.value = true
        startSearchWindow()
    }

    /** Abre la hoja de conexión solo si no hay ninguna conexión. */
    fun openPairingIfIdle() {
        if (_connectedEndpoints.value.isEmpty()) openPairing()
    }

    /** Cierra la hoja de conexión: deja de anunciar y de buscar. */
    fun closePairing() {
        _pairingOpen.value = false
        searchWindowJob?.cancel()
        searchWindowJob = null
        _searchEndsAt.value = null
        updateRadios()
    }

    /** Busca de nuevo durante 60 s (la hoja tiene que estar abierta). */
    fun startSearchWindow() {
        if (!_pairingOpen.value) return
        searchWindowJob?.cancel()
        _searchEndsAt.value = SystemClock.elapsedRealtime() + SEARCH_WINDOW_MS
        searchWindowJob = serviceScope.launch {
            delay(SEARCH_WINDOW_MS)
            searchWindowJob = null
            stopSearchWindow()
        }
        restartSearch()
    }

    private fun stopSearchWindow() {
        searchWindowJob?.cancel()
        searchWindowJob = null
        if (_searchEndsAt.value == null) return
        _searchEndsAt.value = null
        updateRadios()
    }

    private fun restartSearch() {
        _discoveredEndpoints.value = emptyList()
        searchJob?.cancel()
        searchJob = null
        updateRadios()
    }

    /**
     * Busca al teléfono [targetId] y se conecta. Devuelve el endpointId, o null si no aparece
     * a tiempo o rechaza la conexión.
     */
    suspend fun dial(targetId: String, timeoutMs: Long = DIAL_TIMEOUT_MS): String? {
        endpointForPeer(targetId)?.let { return it }
        val result = CompletableDeferred<String?>()
        dialTarget = targetId
        dialResult = result
        updateRadios()
        requestTargetsIfFound()
        return try {
            withTimeoutOrNull(timeoutMs) { result.await() }
        } finally {
            if (dialResult === result) {
                dialTarget = null
                dialResult = null
                updateRadios()
            }
        }
    }

    /** Ambos teléfonos buscan y son visibles; el de id menor pide la conexión. */
    fun resume(targetId: String) {
        resumeTarget = targetId
        updateRadios()
        requestTargetsIfFound()
    }

    fun stopResume() {
        if (resumeTarget == null) return
        resumeTarget = null
        updateRadios()
    }

    fun setCallActive(active: Boolean) {
        if (callActive == active) return
        callActive = active
        val now = SystemClock.elapsedRealtime()
        for (id in lastSeen.keys.toList()) lastSeen[id] = now
        if (heartbeatJob != null) {
            stopHeartbeat()
            if (_connectedEndpoints.value.isNotEmpty()) startHeartbeat()
        }
        if (active) lingerJob?.cancel() else scheduleLinger()
    }

    fun endpointForPeer(targetId: String): String? =
        _connectedEndpoints.value.firstOrNull { peerId(it.second.endpointName) == targetId }?.first

    // ── Radios ────────────────────────────────────────────────────────────────

    // Con la hoja cerrada sigue visible (sin buscar) para que un teléfono recordado pueda llamar.
    private fun wantsAdvertising() = _pairingOpen.value || resumeTarget != null ||
        (appInForeground && rememberedPeers.peers.value.isNotEmpty())
    private fun wantsDiscovery() = searchWindowActive || dialTarget != null || resumeTarget != null

    private fun updateRadios() {
        val advertise = wantsAdvertising()
        val discover = wantsDiscovery()
        if (searchJob?.isActive == true && advertise == advertisingOn && discover == discoveryOn) return

        searchJob?.cancel()
        searchJob = null
        stopAdvertising()
        stopDiscovery()
        // Los endpointId de una búsqueda anterior ya no sirven.
        if (discover != discoveryOn) _discoveredEndpoints.value = emptyList()
        advertisingOn = advertise
        discoveryOn = discover

        if (!discover && _nearbyStatus.value == NearbyStatus.SEARCHING) _nearbyStatus.value = NearbyStatus.IDLE
        if (!advertise && !discover) return
        searchJob = serviceScope.launch {
            while (isActive) {
                if (_nearbyStatus.value == NearbyStatus.IN_PROGRESS || !_bluetoothOn.value) {
                    delay(SEARCH_RETRY_MS)
                    continue
                }
                stopAdvertising()
                stopDiscovery()
                val started = (!advertise || startAdvertising()) && (!discover || startDiscovery())
                if (started && discover && _nearbyStatus.value == NearbyStatus.IDLE) {
                    _nearbyStatus.value = NearbyStatus.SEARCHING
                }
                delay(
                    when {
                        !started -> SEARCH_RETRY_MS
                        discover -> DISCOVERY_REFRESH_MS
                        else -> ADVERTISE_REFRESH_MS
                    }
                )
            }
        }
    }

    private suspend fun startAdvertising(): Boolean = try {
        connectionsClient.startAdvertising(
            endpoint, SERVICE_ID, advertisingConnectionCallback,
            AdvertisingOptions.Builder().setStrategy(Strategy.P2P_STAR).build()
        ).awaitSuccess()
    } catch (e: Exception) { false }

    private suspend fun startDiscovery(): Boolean = try {
        connectionsClient.startDiscovery(
            SERVICE_ID, endpointDiscoveryCallback,
            DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build()
        ).awaitSuccess()
    } catch (e: Exception) { false }

    private fun stopDiscovery() {
        try { connectionsClient.stopDiscovery() } catch (e: Exception) { e.printStackTrace() }
    }

    private fun stopAdvertising() {
        try { connectionsClient.stopAdvertising() } catch (e: Exception) { e.printStackTrace() }
    }

    private suspend fun Task<Void>.awaitSuccess(): Boolean = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(true) }
        addOnFailureListener { if (cont.isActive) cont.resume(false) }
    }

    // ── Conexión ──────────────────────────────────────────────────────────────

    fun acceptConnection(endpointId: String, remember: Boolean = false) {
        if (remember) pendingRemember += endpointId
        try {
            connectionsClient.acceptConnection(endpointId, payloadCallback)
                .addOnSuccessListener { _showConnectionDialog.value = null }
                .addOnFailureListener { _showConnectionDialog.value = null }
        } catch (e: Exception) {
            e.printStackTrace()
            _showConnectionDialog.value = null
        }
    }

    fun rejectConnection(endpointId: String) {
        try {
            connectionsClient.rejectConnection(endpointId)
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            _showConnectionDialog.value = null
            pendingConnectionInfo.remove(endpointId)
        }
    }

    /** El usuario tocó un teléfono de la lista. */
    fun requestConnection(endpointId: String) {
        sendConnectionRequest(endpointId)
    }

    private fun shouldAutoRequest(endpointName: String): Boolean {
        val peer = peerId(endpointName)
        if (peer.isEmpty() || endpointForPeer(peer) != null) return false
        if (peer == dialTarget) return true
        if (peer == resumeTarget) return localId < peer
        // Los dos pueden pedir: pide primero el de id menor.
        return canAutoConnect(peer) && localId < peer
    }

    /**
     * Durante la búsqueda nos conectamos solos solo si los dos teléfonos se recordaron. Si solo
     * el otro nos recordó, nos acepta sin preguntar, pero la conexión la inicia el usuario.
     */
    private fun canAutoConnect(peer: String) =
        searchWindowActive && trustedBy.contains(peer) && rememberedPeers.contains(peer)

    /**
     * Si los dos teléfonos se recordaron y los dos buscan, pide el de id menor. El de id mayor pide
     * después de un rato por si el otro solo anuncia (su búsqueda de 60 s ya terminó).
     */
    private fun schedulePairedFallback(endpointId: String, endpointName: String) {
        val peer = peerId(endpointName)
        if (peer.isEmpty() || localId < peer || !canAutoConnect(peer)) return
        serviceScope.launch {
            delay(PAIRED_FALLBACK_MS)
            val stillFound = _discoveredEndpoints.value.any { it.first == endpointId }
            val connecting = pendingConnectionInfo.values.any { peerId(it.endpointName) == peer }
            if (stillFound && !connecting && canAutoConnect(peer) && endpointForPeer(peer) == null) {
                sendConnectionRequest(endpointId)
            }
        }
    }

    private fun requestTargetsIfFound() {
        for ((id, info) in _discoveredEndpoints.value) {
            if (shouldAutoRequest(info.endpointName)) sendConnectionRequest(id)
        }
    }

    private fun sendConnectionRequest(endpointId: String) {
        if (!requestsInFlight.add(endpointId)) return
        try {
            connectionsClient.requestConnection(
                endpoint, endpointId,
                discoveryConnectionCallback // auto-acepta sin dialog
            ).addOnFailureListener {
                requestsInFlight.remove(endpointId)
                _showConnectionDialog.value = null
                retryRequestsSoon()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            requestsInFlight.remove(endpointId)
        }
    }

    private fun retryRequestsSoon() {
        if (dialTarget == null && resumeTarget == null && !searchWindowActive) return
        serviceScope.launch {
            delay(REQUEST_RETRY_MS)
            requestTargetsIfFound()
        }
    }

    fun sendCallSignal(endpointId: String, signal: ConnectionSignalsTypes) {
        try {
            val json = Gson().toJson(
                ConnectionSignal(type = signal, senderId = "", senderName = endpoint)
            )
            connectionsClient.sendPayload(endpointId, Payload.fromBytes(json.toByteArray()))
        } catch (e: Exception) { e.printStackTrace() }
    }

    /** Desconexión pedida por el usuario: el otro teléfono no la trata como una llamada caída. */
    fun disconnectFromEndpoint(endpointId: String) {
        sendCallSignal(endpointId, ConnectionSignalsTypes.BYE)
        serviceScope.launch {
            delay(BYE_FLUSH_MS)
            dropEndpoint(endpointId)
        }
    }

    /** Cierra una conexión que no responde, sin avisar. */
    fun dropEndpoint(endpointId: String) {
        try {
            connectionsClient.disconnectFromEndpoint(endpointId)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        removeEndpoint(endpointId)
    }

    /**
     * Recordar u olvidar un teléfono conectado. Solo cambia la lista de este teléfono; al otro se le
     * avisa que ya puede (o ya no puede) conectarse sin pedir permiso.
     */
    fun setPinned(endpointId: String, pinned: Boolean) {
        val info = _connectedEndpoints.value.firstOrNull { it.first == endpointId }?.second ?: return
        val id = peerId(info.endpointName)
        if (id.isEmpty()) return
        if (pinned) {
            rememberedPeers.remember(id, displayName(info.endpointName))
            sendCallSignal(endpointId, ConnectionSignalsTypes.REMEMBER)
        } else {
            rememberedPeers.forget(id)
            sendCallSignal(endpointId, ConnectionSignalsTypes.FORGET)
        }
    }

    fun forgetPeer(id: String) {
        rememberedPeers.forget(id)
        endpointForPeer(id)?.let { sendCallSignal(it, ConnectionSignalsTypes.FORGET) }
    }

    fun disconnectFromAll() {
        stopHeartbeat()
        lingerJob?.cancel()
        try {
            connectionsClient.stopAllEndpoints()
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            _connectedEndpoints.value = emptySet()
            _discoveredEndpoints.value = emptyList()
            pendingConnectionInfo.clear()
            pendingRemember.clear()
            requestsInFlight.clear()
            lastSeen.clear()
            if (_nearbyStatus.value == NearbyStatus.CONNECTION_SUCCESS) _nearbyStatus.value = NearbyStatus.IDLE
        }
    }

    fun resetStatus() { _nearbyStatus.value = NearbyStatus.IDLE }

    private fun scheduleLinger() {
        lingerJob?.cancel()
        if (callActive || _connectedEndpoints.value.isEmpty()) return
        lingerJob = serviceScope.launch {
            delay(LINGER_MS)
            if (callActive) return@launch
            for ((id, _) in _connectedEndpoints.value) sendCallSignal(id, ConnectionSignalsTypes.BYE)
            delay(BYE_FLUSH_MS)
            disconnectFromAll()
        }
    }

    // ── Callbacks de conexión ─────────────────────────────────────────────────

    // Quien pidió la conexión: auto-acepta inmediatamente para no bloquear el handshake
    private val discoveryConnectionCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, connectionInfo: ConnectionInfo) {
            _nearbyStatus.value = NearbyStatus.IN_PROGRESS
            pendingConnectionInfo[endpointId] = connectionInfo
            acceptConnection(endpointId)
        }
        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            handleConnectionResult(endpointId, result)
        }
        override fun onDisconnected(endpointId: String) {
            removeEndpoint(endpointId)
        }
    }

    // Quien recibe la conexión: acepta a un teléfono recordado (o al que estamos llamando o
    // reconectando); uno nuevo solo durante la búsqueda, preguntando al usuario
    private val advertisingConnectionCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, connectionInfo: ConnectionInfo) {
            val peer = peerId(connectionInfo.endpointName)
            val expected = peer == dialTarget || peer == resumeTarget
            when {
                peer.isNotEmpty() && (rememberedPeers.contains(peer) || expected) -> {
                    _nearbyStatus.value = NearbyStatus.IN_PROGRESS
                    pendingConnectionInfo[endpointId] = connectionInfo
                    acceptConnection(endpointId)
                }
                _pairingOpen.value -> {
                    _nearbyStatus.value = NearbyStatus.IN_PROGRESS
                    pendingConnectionInfo[endpointId] = connectionInfo
                    _showConnectionDialog.value = endpointId to connectionInfo
                }
                else -> rejectConnection(endpointId)
            }
        }
        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            handleConnectionResult(endpointId, result)
        }
        override fun onDisconnected(endpointId: String) {
            removeEndpoint(endpointId)
        }
    }

    // ── Lógica compartida de callbacks ────────────────────────────────────────

    private fun handleConnectionResult(endpointId: String, result: ConnectionResolution) {
        val info = pendingConnectionInfo.remove(endpointId)
        val remember = pendingRemember.remove(endpointId)
        val outgoing = requestsInFlight.remove(endpointId)
        val peer = info?.let { peerId(it.endpointName) } ?: ""
        val wasTarget = peer.isNotEmpty() &&
            (peer == dialTarget || peer == resumeTarget || trustedBy.contains(peer))

        when (result.status.statusCode) {
            ConnectionsStatusCodes.STATUS_OK -> {
                _nearbyStatus.value = NearbyStatus.CONNECTION_SUCCESS
                // Buscar y anunciar estorba a una conexión abierta y gasta batería.
                closePairing()
                if (info != null) {
                    // Una conexión nueva con el mismo teléfono reemplaza a la anterior (que quedó muerta).
                    val stale = _connectedEndpoints.value.filter {
                        it.first != endpointId && peer.isNotEmpty() && peerId(it.second.endpointName) == peer
                    }
                    for ((oldId, _) in stale) {
                        try { connectionsClient.disconnectFromEndpoint(oldId) } catch (_: Exception) {}
                        lastSeen.remove(oldId)
                    }
                    _connectedEndpoints.update { current ->
                        current.filterNot { it in stale }.toSet() + (endpointId to info)
                    }
                    if (remember) {
                        rememberedPeers.remember(peer, displayName(info.endpointName))
                        sendCallSignal(endpointId, ConnectionSignalsTypes.REMEMBER)
                    }
                    if (peer == dialTarget) dialResult?.complete(endpointId)
                    if (peer == resumeTarget) stopResume()
                }
                lastSeen[endpointId] = SystemClock.elapsedRealtime()
                startHeartbeat()
                scheduleLinger()
            }
            ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> {
                _nearbyStatus.value = if (_pairingOpen.value && !wasTarget) NearbyStatus.REJECTED else NearbyStatus.IDLE
                if (peer.isNotEmpty() && peer == dialTarget) dialResult?.complete(null)
                // Quien nos recuerda nos acepta sin preguntar: si rechazó nuestro pedido, ya nos olvidó.
                if (outgoing && peer.isNotEmpty()) trustedBy.forget(peer)
            }
            else -> {
                // Un intento automático fallido se reintenta; solo avisamos si lo inició el usuario.
                _nearbyStatus.value =
                    if (_pairingOpen.value && !wasTarget) NearbyStatus.CONNECTION_ERROR else NearbyStatus.IDLE
                retryRequestsSoon()
            }
        }
    }

    private fun removeEndpoint(endpointId: String) {
        val info = _connectedEndpoints.value.firstOrNull { it.first == endpointId }?.second
        _connectedEndpoints.update { it.filterNot { ep -> ep.first == endpointId }.toSet() }
        lastSeen.remove(endpointId)
        requestsInFlight.remove(endpointId)
        if (info != null) {
            _discoveredEndpoints.update { it.filterNot { d -> d.second.endpointName == info.endpointName } }
        }
        if (_connectedEndpoints.value.isEmpty()) {
            stopHeartbeat()
            lingerJob?.cancel()
            if (_nearbyStatus.value == NearbyStatus.CONNECTION_SUCCESS) _nearbyStatus.value = NearbyStatus.IDLE
        }
    }

    private fun startHeartbeat() {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = serviceScope.launch {
            while (isActive) {
                val interval = if (callActive) CALL_HEARTBEAT_INTERVAL_MS else IDLE_HEARTBEAT_INTERVAL_MS
                val timeout = if (callActive) CALL_HEARTBEAT_TIMEOUT_MS else IDLE_HEARTBEAT_TIMEOUT_MS
                delay(interval)
                val now = SystemClock.elapsedRealtime()
                for ((id, _) in _connectedEndpoints.value) {
                    sendCallSignal(id, ConnectionSignalsTypes.PING)
                    if (now - (lastSeen[id] ?: now) > timeout) dropEndpoint(id)
                }
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    // ── Callback de payloads ──────────────────────────────────────────────────

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            lastSeen[endpointId] = SystemClock.elapsedRealtime()
            try {
                when (payload.type) {
                    Payload.Type.BYTES -> {
                        val bytes = payload.asBytes() ?: return
                        val signal = Gson()
                            .fromJson(String(bytes), ConnectionSignal::class.java)
                            .copy(senderId = endpointId)

                        // Gson deja null un tipo desconocido (versión más nueva del otro teléfono).
                        when (signal.type as ConnectionSignalsTypes?) {
                            null, ConnectionSignalsTypes.PING -> Unit
                            // El otro teléfono nos recordó u olvidó; nuestra propia lista no cambia.
                            ConnectionSignalsTypes.REMEMBER -> trustedBy.remember(
                                peerId(signal.senderName), displayName(signal.senderName))
                            ConnectionSignalsTypes.FORGET -> trustedBy.forget(peerId(signal.senderName))
                            else -> _callSignals.tryEmit(signal)
                        }
                    }

                    Payload.Type.STREAM -> {
                        val stream = payload.asStream()?.asInputStream() ?: return
                        if (!_incomingStreams.tryEmit(endpointId to stream)) {
                            try { stream.close() } catch (_: Exception) {}
                        }
                    }

                    Payload.Type.FILE -> { /* no usado */ }
                }
            } catch (e: Exception) { e.printStackTrace() }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    // ── Callback de discovery ─────────────────────────────────────────────────

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            _discoveredEndpoints.update { list ->
                list.filterNot { it.second.endpointName == info.endpointName } + (endpointId to info)
            }
            if (shouldAutoRequest(info.endpointName)) sendConnectionRequest(endpointId)
            else schedulePairedFallback(endpointId, info.endpointName)
        }
        override fun onEndpointLost(endpointId: String) {
            _discoveredEndpoints.update { it.filterNot { ep -> ep.first == endpointId } }
        }
    }

    // ── Modelos ───────────────────────────────────────────────────────────────

    data class ConnectionSignal(
        val type: ConnectionSignalsTypes,
        val senderId: String,
        val senderName: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    data class DiscoveredEndpoint(
        val endpointId: String,
        val name: String,
        val serviceId: String,
        val fullInfo: DiscoveredEndpointInfo
    )
}
