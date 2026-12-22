package com.XDurango.VoLlama.MainMenu

import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ConnectWithoutContact
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.XDurango.VoLlama.AppLanguage
import com.XDurango.VoLlama.AppPermissions
import com.XDurango.VoLlama.R
import com.XDurango.VoLlama.CallMode.CallScreens
import com.XDurango.VoLlama.Nearby.NearbyConnectionService
import com.google.android.gms.nearby.connection.ConnectionInfo
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import kotlin.time.Duration.Companion.milliseconds
private const val TIMEOUT_SECONDS = 15

/**
 * Dialog de confirmación de conexión con countdown.
 * Si el usuario no responde en [TIMEOUT_SECONDS] segundos,
 * se llama [onTimeout] automáticamente (que debe rechazar la conexión).
 */
@Composable
fun OnConnectionInitiatedDialog(
    info: ConnectionInfo,
    onConfirmation: (remember: Boolean) -> Unit,
    onDismissRequest: () -> Unit,
    onTimeout: () -> Unit = onDismissRequest
) {
    var rememberPhone by remember { mutableStateOf(true) }
    var secondsLeft by remember { mutableIntStateOf(TIMEOUT_SECONDS) }
    var progress by remember { mutableFloatStateOf(1f) }
    var decided by remember { mutableStateOf(false) }

    // Animación fluida del círculo
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(durationMillis = 950),
        label = "connection_timer"
    )

    // Countdown — se cancela solo si el usuario ya tomó una decisión
    LaunchedEffect(Unit) {
        for (second in TIMEOUT_SECONDS downTo 1) {
            secondsLeft = second
            progress = second.toFloat() / TIMEOUT_SECONDS
            delay(1000.milliseconds)
            if (decided) return@LaunchedEffect
        }
        if (!decided) {
            decided = true
            onTimeout()
        }
    }

    Dialog(onDismissRequest = {
        if (!decided) {
            decided = true
            onDismissRequest()
        }
    }) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Timer circular
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier.size(64.dp),
                        strokeWidth = 5.dp,
                        strokeCap = StrokeCap.Round,
                        color = when {
                            secondsLeft > 4 -> MaterialTheme.colorScheme.primary
                            secondsLeft > 2 -> MaterialTheme.colorScheme.tertiary
                            else            -> MaterialTheme.colorScheme.error
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    Text(
                        text = "$secondsLeft",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = stringResource(R.string.connection_request),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = NearbyConnectionService.displayName(info.endpointName),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = stringResource(R.string.verification_code, info.authenticationDigits),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = pluralStringResource(R.plurals.request_expires_in, secondsLeft, secondsLeft),
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        secondsLeft > 4 -> MaterialTheme.colorScheme.onSurfaceVariant
                        else            -> MaterialTheme.colorScheme.error
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberPhone, onCheckedChange = { rememberPhone = it })
                    Text(
                        text = stringResource(R.string.remember_this_phone),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = {
                            if (!decided) {
                                decided = true
                                onDismissRequest()
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text(stringResource(R.string.decline))
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    FilledTonalButton(
                        onClick = {
                            if (!decided) {
                                decided = true
                                // Llamar acceptConnection inmediatamente,
                                // sin pasar por coroutine scope
                                onConfirmation(rememberPhone)
                            }
                        }
                    ) {
                        Text(stringResource(R.string.accept))
                    }
                }
            }
        }
    }
}

@Composable
fun ConnectionErrorDialog(
    connectionStatus: NearbyConnectionService.NearbyStatus,
    onConfirmation: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onConfirmation,
        title = { Text(stringResource(R.string.something_went_wrong)) },
        text = {
            Text(
                stringResource(
                    when (connectionStatus) {
                        NearbyConnectionService.NearbyStatus.REJECTED -> R.string.connection_declined
                        NearbyConnectionService.NearbyStatus.CONNECTION_ERROR -> R.string.connection_error
                        else -> R.string.unknown_error
                    }
                )
            )
        },
        confirmButton = {
            Button(onClick = onConfirmation) {
                Text(stringResource(R.string.ok))
            }
        }
    )
}


@Composable
fun DiscoveredDeviceCard(
    endpoint: NearbyConnectionService.DiscoveredEndpoint,
    onClick: () -> Unit,
    onConnectAndCall: () -> Unit
) {
    ElevatedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column {
                Text(
                    endpoint.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    endpoint.endpointId,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                OutlinedButton(
                    onClick = onClick,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(stringResource(R.string.connect))
                }
                Button(
                    onClick = onConnectAndCall,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Outlined.Phone, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.connect_and_call))
                }
            }
        }
    }
}

@Composable
fun ConnectedDeviceCard(
    endpointName: String,
    endpointId: String,
    onCallMode: () -> Unit,
    onWalkieTalkieMode: () -> Unit,
    onDisconnect: () -> Unit,
    isPinned: Boolean,
    onTogglePin: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header: Name, Status and Disconnect
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = endpointName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(Color(0xFF4CAF50), shape = CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.connected_with_id, endpointId),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(
                    onClick = onTogglePin,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = if (isPinned) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Icon(
                        if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = stringResource(
                            if (isPinned) R.string.stop_remembering else R.string.remember_this_phone
                        )
                    )
                }

                IconButton(
                    onClick = onDisconnect,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.disconnect))
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilledTonalButton(
                    onClick = onWalkieTalkieMode,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ConnectWithoutContact,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.walkie))
                }

                Button(
                    onClick = onCallMode,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Phone,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.call))
                }
            }
        }
    }
}

@Composable
fun RememberedPeerRow(
    name: String,
    isConnected: Boolean,
    onCall: () -> Unit,
    onWalkie: () -> Unit,
    onForget: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = stringResource(
                        if (isConnected) R.string.remembered_connected else R.string.remembered_waiting
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onWalkie) {
                Icon(Icons.Outlined.ConnectWithoutContact, contentDescription = stringResource(R.string.walkie))
            }
            IconButton(
                onClick = onCall,
                colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(Icons.Outlined.Phone, contentDescription = stringResource(R.string.call))
            }
            TextButton(onClick = onForget) {
                Text(stringResource(R.string.forget))
            }
        }
    }
}

private fun secondsUntil(endsAt: Long?): Int =
    if (endsAt == null) 0
    else ((endsAt - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)

/** Contenido de la hoja de conexión: búsqueda de 60 s con cuenta regresiva y teléfonos encontrados. */
@Composable
fun ModalBottom(
    endpointName: String,
    searchEndsAt: Long?,
    discoveredDevices: List<NearbyConnectionService.DiscoveredEndpoint>,
    onDeviceClick: (String) -> Unit,
    onDeviceCall: (NearbyConnectionService.DiscoveredEndpoint) -> Unit,
    onSearchAgain: () -> Unit
) {
    val searching = searchEndsAt != null
    var secondsLeft by remember(searchEndsAt) { mutableIntStateOf(secondsUntil(searchEndsAt)) }
    LaunchedEffect(searchEndsAt) {
        while (searchEndsAt != null && secondsLeft > 0) {
            delay(250)
            secondsLeft = secondsUntil(searchEndsAt)
        }
    }
    val totalSeconds = (NearbyConnectionService.SEARCH_WINDOW_MS / 1000).toInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .padding(bottom = 32.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            stringResource(R.string.ready_to_connect),
            style = MaterialTheme.typography.headlineSmall
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.you_appear_as, endpointName),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = stringResource(R.string.open_on_other_phone),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(20.dp))

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.available_devices, discoveredDevices.size),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.weight(1f))
            if (searching) {
                IconButton(onClick = onSearchAgain) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.restart_search))
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        if (searching) {
            LinearProgressIndicator(
                progress = { secondsLeft / totalSeconds.toFloat() },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                stringResource(R.string.searching_countdown, secondsLeft / 60, secondsLeft % 60),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (discoveredDevices.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(max = 300.dp)
                ) {
                    items(items = discoveredDevices, key = { device -> device.endpointId }) { device ->
                        DiscoveredDeviceCard(
                            endpoint = device,
                            onClick = { onDeviceClick(device.endpointId) },
                            onConnectAndCall = { onDeviceCall(device) }
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    stringResource(R.string.not_searching),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    stringResource(R.string.not_searching_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                FilledTonalButton(onClick = onSearchAgain) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.search_again))
                }
            }
        }
    }
}

@Composable
private fun LanguageMenu() {
    val context = LocalContext.current
    val activity = context as? Activity ?: return
    var expanded by remember { mutableStateOf(false) }
    val current = remember(expanded) { AppLanguage.current(context) }
    val options = listOf(
        AppLanguage.SYSTEM to R.string.language_system,
        "en" to R.string.language_english,
        "es" to R.string.language_spanish
    )

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Outlined.Language, contentDescription = stringResource(R.string.language))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (tag, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        expanded = false
                        if (tag != current) AppLanguage.set(activity, tag)
                    },
                    trailingIcon = if (tag == current) {
                        { Icon(Icons.Default.Check, contentDescription = null) }
                    } else null
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainMenuScreen(
    viewModel: ViewModelApp = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val toastMessage by viewModel.toastMessage.collectAsState()
    val context = LocalContext.current

    // Acción que espera a que el usuario conceda los permisos.
    var afterPermissions by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (AppPermissions.granted(context, AppPermissions.nearby)) {
            viewModel.onPermissionsGranted()
            afterPermissions?.invoke()
        }
        afterPermissions = null
    }
    val withPermissions: (() -> Unit) -> Unit = { action ->
        if (AppPermissions.granted(context, AppPermissions.nearby)) {
            action()
        } else {
            afterPermissions = action
            permissionLauncher.launch(AppPermissions.all)
        }
    }
    LaunchedEffect(Unit) {
        if (!AppPermissions.granted(context, AppPermissions.all)) permissionLauncher.launch(AppPermissions.all)
    }

    val dial: (peerId: String, peerName: String, walkie: Boolean) -> Unit = { peerId, peerName, walkie ->
        withPermissions { context.startActivity(CallScreens.dialIntent(context, peerId, peerName, walkie)) }
    }

    val snackbarHostState = remember { SnackbarHostState() }

    // ---------- ONE SHOT UI EFFECTS ----------
    LaunchedEffect(toastMessage) {
        toastMessage?.let {
            snackbarHostState.showSnackbar(context.getString(it))
            viewModel.clearToastMessage()
        }
    }

    // ---------- ERROR DIALOG ----------
    if (
        state.nearbyStatus == NearbyConnectionService.NearbyStatus.REJECTED ||
        state.nearbyStatus == NearbyConnectionService.NearbyStatus.CONNECTION_ERROR
    ) {
        ConnectionErrorDialog(
            connectionStatus = state.nearbyStatus,
            onConfirmation = { viewModel.resetNearbyStatus() }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_title)) },
                actions = { LanguageMenu() }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.start_connection)) },
                icon = { Icon(Icons.Default.Add, null) },
                onClick = { withPermissions { viewModel.onEvent(MainEvent.StartConnection) } }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->

        val connectedPeerIds = state.connectedEndpoints.map {
            NearbyConnectionService.peerId(it.second.endpointName)
        }.toSet()

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.connectedEndpoints.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.connected_devices),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }

            items(
                items = state.connectedEndpoints.toList(),
                key = { it.first }
            ) { pair ->
                val peerName = NearbyConnectionService.displayName(pair.second.endpointName)
                val peerId = NearbyConnectionService.peerId(pair.second.endpointName)
                val isPinned = state.rememberedPeers.any { it.id == peerId }
                ConnectedDeviceCard(
                    endpointName = peerName,
                    endpointId = pair.first,
                    onCallMode = { dial(peerId, peerName, false) },
                    onWalkieTalkieMode = { dial(peerId, peerName, true) },
                    onDisconnect = {
                        viewModel.onEvent(MainEvent.Disconnect(pair.first))
                    },
                    isPinned = isPinned,
                    onTogglePin = {
                        viewModel.onEvent(MainEvent.SetPinned(pair.first, !isPinned))
                    }
                )
            }

            if (state.rememberedPeers.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.remembered_phones),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)
                    )
                }
                items(items = state.rememberedPeers, key = { "remembered-${it.id}" }) { peer ->
                    RememberedPeerRow(
                        name = peer.name,
                        isConnected = peer.id in connectedPeerIds,
                        onCall = { dial(peer.id, peer.name, false) },
                        onWalkie = { dial(peer.id, peer.name, true) },
                        onForget = { viewModel.onEvent(MainEvent.Forget(peer.id)) }
                    )
                }
            }

            if (state.connectedEndpoints.isEmpty() && state.rememberedPeers.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 96.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            stringResource(R.string.no_connected_devices),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            stringResource(R.string.tap_plus_to_start),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }

    // ---------- MODAL BOTTOM SHEET ----------
    if (state.showBottomSheet) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.onEvent(MainEvent.CloseBottomSheet) }
        ) {
            ModalBottom(
                endpointName = state.endpointName,
                searchEndsAt = state.searchEndsAt,
                discoveredDevices = state.discoveredEndpoints,
                onDeviceClick = { viewModel.onEvent(MainEvent.Connect(it)) },
                onDeviceCall = { device ->
                    dial(NearbyConnectionService.peerId(device.fullInfo.endpointName), device.name, false)
                },
                onSearchAgain = { withPermissions { viewModel.onEvent(MainEvent.RestartSearch) } }
            )
        }
    }

    // ---------- CONNECTION CONFIRMATION ----------
    viewModel.showConnectionDialog.observeAsState().value?.let { (id, info) ->
        OnConnectionInitiatedDialog(
            info = info,
            onDismissRequest = { viewModel.rejectConnection(id) },
            onConfirmation = { remember -> viewModel.acceptConnection(id, remember) },
            onTimeout = { viewModel.rejectConnection(id) }
        )
    }
}
