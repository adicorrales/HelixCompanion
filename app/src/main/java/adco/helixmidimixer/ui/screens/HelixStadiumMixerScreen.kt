package adco.helixmidimixer.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import adco.helixcompanion.midi.BleConnectionState
import adco.helixcompanion.midi.UsbMidiConnectionState
import adco.helixmidimixer.ui.components.ChannelStripsRow
import adco.helixmidimixer.ui.components.MatrixTopBar
import adco.helixmidimixer.ui.components.TransportBar
import adco.helixmidimixer.ui.dialogs.BluetoothMidiDialog
import adco.helixmidimixer.ui.dialogs.EditChannelNameDialog
import adco.helixmidimixer.ui.dialogs.MidiCcCustomizationDialog
import adco.helixmidimixer.ui.dialogs.PanAdjustmentDialog
import adco.helixmidimixer.ui.dialogs.VolumeAdjustmentDialog
import adco.helixmidimixer.ui.theme.HelixBackground
import adco.helixmidimixer.ui.viewmodel.MainViewModel

@Composable
fun HelixStadiumMixerScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val selectedGroup by viewModel.selectedGroup.collectAsStateWithLifecycle()
    val channelStates by viewModel.channelStates.collectAsStateWithLifecycle()
    val midiCcMapping by viewModel.midiCcMapping.collectAsStateWithLifecycle()
    val matrixMidiChannels by viewModel.matrixMidiChannels.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val playStatus by viewModel.playStatus.collectAsStateWithLifecycle()
    val currentSongTitle by viewModel.currentSongTitle.collectAsStateWithLifecycle()
    val currentSongKey by viewModel.currentSongKey.collectAsStateWithLifecycle()
    val currentSongCapo by viewModel.currentSongCapo.collectAsStateWithLifecycle()
    val currentSongTempo by viewModel.currentSongTempo.collectAsStateWithLifecycle()
    val prevSongTitle by viewModel.prevSongTitle.collectAsStateWithLifecycle()
    val nextSongTitle by viewModel.nextSongTitle.collectAsStateWithLifecycle()
    val routesExpanded by viewModel.routesExpanded.collectAsStateWithLifecycle()
    val songChannelsExpanded by viewModel.songChannelsExpanded.collectAsStateWithLifecycle()
    val channelVisibilities by viewModel.channelVisibilities.collectAsStateWithLifecycle()
    val bleConnectionState by viewModel.bleConnectionState.collectAsStateWithLifecycle()
    val scannedDevices by viewModel.scannedDevices.collectAsStateWithLifecycle()
    val usbConnectionState by viewModel.usbConnectionState.collectAsStateWithLifecycle()
    val usbDevices by viewModel.usbDevices.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()

    // One shot feedback of the Sync sweep (elapsed time, transport errors).
    LaunchedEffect(Unit) {
        viewModel.syncMessages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    // One indicator for the whole app: USB is also a shared MIDI session, so the
    // toolbar must not claim there is no connection when only USB is active.
    val midiIndicatorState = if (usbConnectionState is UsbMidiConnectionState.Connected) {
        val usb = usbConnectionState as UsbMidiConnectionState.Connected
        BleConnectionState.Connected(usb.deviceName ?: "USB MIDI", "USB")
    } else {
        bleConnectionState
    }
    val autoReconnectEnabled by viewModel.autoReconnectEnabled.collectAsStateWithLifecycle()
    val windowSettings by viewModel.mixerWindowSettings.collectAsStateWithLifecycle()

    // The quick Matrix sheet writes the same DataStore values. Refresh the
    // in-memory fader maps when this activity comes back to the foreground.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshFromStore()
    }

    val view = LocalView.current
    DisposableEffect(windowSettings.isImmersive) {
        val window = (context as? android.app.Activity)?.window
        if (window != null) {
            val controller = WindowInsetsControllerCompat(window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            if (windowSettings.isImmersive) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    val density = LocalDensity.current
    val marginToolbarLeftDp = with(density) { windowSettings.marginToolbarLeftPx.toDp() }
    val marginToolbarRightDp = with(density) { windowSettings.marginToolbarRightPx.toDp() }
    val marginLeftDp = with(density) { windowSettings.marginLeftPx.toDp() }
    val marginRightDp = with(density) { windowSettings.marginRightPx.toDp() }
    val marginTopDp = with(density) { windowSettings.marginTopPx.toDp() }
    val marginBottomDp = with(density) { windowSettings.marginBottomPx.toDp() }

    // Dialog state management
    var showBleDialog by remember { mutableStateOf(false) }
    var showCcDialog by remember { mutableStateOf(false) }
    var panChannelTarget by remember { mutableStateOf<Int?>(null) } // channelIndex
    var volumeChannelTarget by remember { mutableStateOf<Int?>(null) } // channelIndex
    var renameChannelTarget by remember { mutableStateOf<Int?>(null) } // channelIndex (0..18)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = HelixBackground,
        contentWindowInsets = if (windowSettings.isImmersive) WindowInsets(0, 0, 0, 0) else WindowInsets.systemBars,
        topBar = {
            MatrixTopBar(
                selectedGroup = selectedGroup,
                onOutputGroupSelected = { group -> viewModel.selectOutputGroup(group) },
                bleConnectionState = midiIndicatorState,
                onOpenSongView = {
                    // Keep the shared BLE session alive: both features use the same
                    // BleMidiManager in this process. Disconnecting here was a leftover
                    // from when Song View and the mixer were separate apps and left
                    // Song View without MIDI when coming back from the mixer.
                    launchHelixSongView(context)
                },
                onOpenBleDialog = { viewModel.refreshUsbDevices(); showBleDialog = true },
                onOpenCcDialog = { showCcDialog = true },
                onSync = { viewModel.syncToHelix() },
                isSyncing = isSyncing,
                modifier = Modifier.padding(start = marginToolbarLeftDp, end = marginToolbarRightDp)
            )
        },
        bottomBar = {
            TransportBar(
                isPlaying = isPlaying,
                playStatus = playStatus,
                currentSongTitle = currentSongTitle,
                currentSongKey = currentSongKey,
                currentSongCapo = currentSongCapo,
                currentSongTempo = currentSongTempo,
                prevSongTitle = prevSongTitle,
                nextSongTitle = nextSongTitle,
                onPrev = { viewModel.sendTransportPrev() },
                onReturnToZero = { viewModel.sendTransportReturnToZero() },
                onPlayToggle = { viewModel.toggleTransportPlay() },
                onNext = { viewModel.sendTransportNext() }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(start = marginLeftDp, end = marginRightDp, top = marginTopDp, bottom = marginBottomDp)
                .background(HelixBackground)
        ) {
            ChannelStripsRow(
                channelStates = channelStates,
                midiCcMapping = midiCcMapping,
                selectedGroup = selectedGroup,
                routesExpanded = routesExpanded,
                songChannelsExpanded = songChannelsExpanded,
                onVolumeChanged = { chIdx, newVol -> viewModel.updateVolume(chIdx, newVol) },
                onPanChanged = { chIdx, newPan -> viewModel.updatePan(chIdx, newPan) },
                onMuteToggled = { chIdx, isMuted -> viewModel.toggleMute(chIdx, isMuted) },
                onSoloToggled = { chIdx, isSoloed -> viewModel.toggleSolo(chIdx, isSoloed) },
                onHomeRouteChanged = { newRoute -> viewModel.updateHomeRoute(newRoute) },
                onOpenPanDialog = { chIdx -> panChannelTarget = chIdx },
                onOpenVolumeDialog = { chIdx -> volumeChannelTarget = chIdx },
                onChannelRenameRequested = { chIdx -> renameChannelTarget = chIdx },
                onToggleRoutesExpanded = { group, expanded -> viewModel.toggleRoutesExpanded(group, expanded) },
                onToggleSongChannelsExpanded = { group, expanded -> viewModel.toggleSongChannelsExpanded(group, expanded) }
            )
        }
    }

    // 1. Bluetooth BLE MIDI Dialog
    if (showBleDialog) {
        BluetoothMidiDialog(
            connectionState = bleConnectionState,
            scannedDevices = scannedDevices,
            autoReconnectEnabled = autoReconnectEnabled,
            onAutoReconnectChanged = { enabled -> viewModel.setAutoReconnectEnabled(enabled) },
            onStartScan = { viewModel.startBleScan() },
            onStopScan = { viewModel.stopBleScan() },
            onConnectDevice = { info -> viewModel.connectBleDevice(info.device) },
            onDisconnect = { viewModel.disconnectBleDevice() },
            onSafetyStop = {
                viewModel.stopBleScan()
                viewModel.disconnectBleDevice()
                viewModel.disconnectUsbDevice()
            },
            onDismiss = { showBleDialog = false },
            usbConnectionState = usbConnectionState,
            usbDevices = usbDevices,
            onRefreshUsb = { viewModel.refreshUsbDevices() },
            onConnectUsbDevice = { device -> viewModel.connectUsbDevice(device) },
            onDisconnectUsb = { viewModel.disconnectUsbDevice() }
        )
    }

    // 2. MIDI CC Customization Dialog
    if (showCcDialog) {
        MidiCcCustomizationDialog(
            initialMapping = midiCcMapping,
            matrixMidiChannels = matrixMidiChannels,
            channelVisibilities = channelVisibilities,
            currentGroup = selectedGroup,
            onSaveMapping = { newMapping -> viewModel.updateMidiCcMapping(newMapping) },
            onSaveMatrixMidiChannel = { group, ch -> viewModel.saveMatrixMidiChannel(group, ch) },
            onToggleChannelVisibility = { chIdx, visible -> viewModel.toggleChannelVisibility(chIdx, visible) },
            onDismiss = { showCcDialog = false }
        )
    }

    // 4. Pan Adjustment Dialog
    panChannelTarget?.let { chIdx ->
        val chState = channelStates.find { channelState -> channelState.channelIndex == chIdx }
        val panCc = midiCcMapping.getChannelCc(selectedGroup, chIdx).panCc
        if (chState != null) {
            PanAdjustmentDialog(
                channelName = chState.effectiveName,
                panCc = panCc,
                initialPan = chState.pan,
                onPanChanged = { newPan -> viewModel.updatePan(chIdx, newPan) },
                onDismiss = { panChannelTarget = null }
            )
        }
    }

    // 4b. Volume Adjustment Dialog (compact screens)
    volumeChannelTarget?.let { chIdx ->
        val chState = channelStates.find { channelState -> channelState.channelIndex == chIdx }
        val volumeCc = midiCcMapping.getChannelCc(selectedGroup, chIdx).volumeCc
        if (chState != null) {
            VolumeAdjustmentDialog(
                channelName = chState.effectiveName,
                volumeCc = volumeCc,
                initialVolume = chState.volume,
                onVolumeChanged = { newVol -> viewModel.updateVolume(chIdx, newVol) },
                onDismiss = { volumeChannelTarget = null }
            )
        }
    }

    // 5. Edit Channel Name Dialog (song tracks, routes or any other channel)
    renameChannelTarget?.let { chIdx ->
        val chState = channelStates.find { channelState -> channelState.channelIndex == chIdx }
        if (chState != null) {
            EditChannelNameDialog(
                title = "Rename ${chState.headerTag}",
                label = "Enter a custom name for ${chState.headerTag}:",
                currentName = chState.effectiveName,
                onSaveName = { newName -> viewModel.saveChannelName(chIdx, newName) },
                onDismiss = { renameChannelTarget = null }
            )
        }
    }
}

private fun launchHelixSongView(context: Context) {
    val intent = Intent(context, adco.helixsongview.MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    context.startActivity(intent)
}
