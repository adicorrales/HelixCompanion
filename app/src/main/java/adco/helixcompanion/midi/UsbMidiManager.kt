package adco.helixcompanion.midi

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet

sealed interface UsbMidiConnectionState {
    data object Disconnected : UsbMidiConnectionState
    data class Connecting(val deviceName: String?) : UsbMidiConnectionState
    data class Connected(
        val deviceName: String?,
        val manufacturer: String?,
        val deviceId: Int
    ) : UsbMidiConnectionState
    data class Error(val message: String) : UsbMidiConnectionState
}

data class UsbMidiDeviceInfo(
    val id: Int,
    val info: MidiDeviceInfo,
    val name: String,
    val manufacturer: String
)

fun interface UsbMidiConnectionListener {
    fun onConnectionStateChanged(state: UsbMidiConnectionState)
}

/**
 * Process wide owner of the USB MIDI session.
 *
 * USB MIDI used to be opened by Song View's `Midi` instance, which meant the
 * Matrix Mixer could not use it and a second open would fail because Android's
 * MIDI service allows a single owner per device. This mirrors [BleMidiManager]:
 * one session, the same parsed CC flow for both features and a raw receiver
 * list for the legacy listeners.
 */
class UsbMidiManager(context: Context) {

    companion object {
        private const val TAG = "UsbMidiManager"
        private const val MIDI_OPEN_TIMEOUT_MS = 10_000L
        private const val UNKNOWN_DEVICE = "USB MIDI Device"
    }

    private val midiManager: MidiManager? =
        context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private var midiDevice: MidiDevice? = null
    private var midiInputPort: MidiInputPort? = null
    private var midiOutputPort: MidiOutputPort? = null
    private var connectionTimeoutJob: Job? = null
    private var connectionAttempt = 0
    private var connectedDeviceId: Int? = null
    private var isManualDisconnect = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _connectionState =
        MutableStateFlow<UsbMidiConnectionState>(UsbMidiConnectionState.Disconnected)
    val connectionState: StateFlow<UsbMidiConnectionState> = _connectionState.asStateFlow()

    private val _availableDevices = MutableStateFlow<List<UsbMidiDeviceInfo>>(emptyList())
    val availableDevices: StateFlow<List<UsbMidiDeviceInfo>> = _availableDevices.asStateFlow()

    private val _incomingMidiCc = MutableSharedFlow<MidiCcMessage>(extraBufferCapacity = 64)
    val incomingMidiCc: SharedFlow<MidiCcMessage> = _incomingMidiCc.asSharedFlow()

    private val midiReceivers = CopyOnWriteArraySet<MidiReceiver>()
    private val connectionListeners = CopyOnWriteArraySet<UsbMidiConnectionListener>()

    fun addConnectionListener(listener: UsbMidiConnectionListener) {
        connectionListeners.add(listener)
        listener.onConnectionStateChanged(_connectionState.value)
    }

    fun removeConnectionListener(listener: UsbMidiConnectionListener) {
        connectionListeners.remove(listener)
    }

    private fun publishConnectionState(state: UsbMidiConnectionState) {
        _connectionState.value = state
        connectionListeners.forEach { listener ->
            listener.onConnectionStateChanged(state)
        }
    }

    private val midiReceiver = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            val message = msg.copyOfRange(offset, offset + count)
            parseAndEmitMidiBytes(message)
            midiReceivers.forEach { receiver ->
                try {
                    receiver.send(message, 0, message.size, timestamp)
                } catch (e: IOException) {
                    Log.w(TAG, "Unable to forward incoming MIDI to a feature", e)
                }
            }
        }
    }

    fun addMidiReceiver(receiver: MidiReceiver) {
        midiReceivers.add(receiver)
    }

    fun removeMidiReceiver(receiver: MidiReceiver) {
        midiReceivers.remove(receiver)
    }

    fun isConnected(): Boolean = _connectionState.value is UsbMidiConnectionState.Connected

    fun connectedDeviceName(): String? =
        (_connectionState.value as? UsbMidiConnectionState.Connected)?.deviceName

    fun connectedDeviceManufacturer(): String? =
        (_connectionState.value as? UsbMidiConnectionState.Connected)?.manufacturer

    fun connectedDeviceId(): Int? = connectedDeviceId

    private val midiDeviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) {
            refreshAvailableDevices()
        }

        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            refreshAvailableDevices()
            if (connectedDeviceId == info.id) {
                Log.w(TAG, "Connected USB MIDI device removed: id=${info.id}")
                closeMidiSession()
                publishConnectionState(UsbMidiConnectionState.Disconnected)
            }
        }
    }

    init {
        midiManager?.registerDeviceCallback(midiDeviceCallback, mainHandler)
        refreshAvailableDevices()
    }

    /** USB devices exposed by Android's MIDI service. */
    fun listDevices(): List<UsbMidiDeviceInfo> {
        val manager = midiManager ?: return emptyList()
        val infos: Array<MidiDeviceInfo> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                manager.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM)
                    .toTypedArray()
            } else {
                @Suppress("DEPRECATION")
                manager.devices
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to list MIDI devices", e)
            return emptyList()
        }
        return infos
            .filter { info -> info.type == MidiDeviceInfo.TYPE_USB }
            .map { info -> toDeviceInfo(info) }
    }

    fun refreshAvailableDevices(): List<UsbMidiDeviceInfo> {
        val devices = listDevices()
        _availableDevices.value = devices
        return devices
    }

    private fun toDeviceInfo(info: MidiDeviceInfo): UsbMidiDeviceInfo {
        val properties = info.properties
        val name = properties?.getString(MidiDeviceInfo.PROPERTY_NAME)?.takeIf { it.isNotBlank() }
            ?: UNKNOWN_DEVICE
        val manufacturer = properties?.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER)
            ?.takeIf { it.isNotBlank() }
            ?: ""
        return UsbMidiDeviceInfo(info.id, info, name, manufacturer)
    }

    fun connect(info: MidiDeviceInfo) {
        if (info.type != MidiDeviceInfo.TYPE_USB) {
            publishConnectionState(UsbMidiConnectionState.Error("Not a USB MIDI device"))
            return
        }

        val manager = midiManager
        if (manager == null) {
            publishConnectionState(UsbMidiConnectionState.Error("Android MIDI service unavailable"))
            return
        }

        if (connectedDeviceId == info.id && midiDevice != null) {
            // Already open: keep the existing session.
            return
        }

        isManualDisconnect = false
        connectionAttempt += 1
        val attempt = connectionAttempt
        closeMidiSession()

        val deviceInfo = toDeviceInfo(info)
        publishConnectionState(UsbMidiConnectionState.Connecting(deviceInfo.name))

        connectionTimeoutJob = scope.launch {
            delay(MIDI_OPEN_TIMEOUT_MS)
            if (attempt == connectionAttempt &&
                _connectionState.value is UsbMidiConnectionState.Connecting
            ) {
                Log.e(TAG, "Timed out opening USB MIDI device id=${info.id}")
                closeMidiSession()
                publishConnectionState(
                    UsbMidiConnectionState.Error("USB MIDI connection timed out")
                )
            }
        }

        try {
            manager.openDevice(
                info,
                MidiManager.OnDeviceOpenedListener { openedDevice ->
                    if (attempt != connectionAttempt) {
                        openedDevice?.closeSafely()
                        return@OnDeviceOpenedListener
                    }
                    if (openedDevice == null) {
                        failConnection(attempt, "Android could not open the USB MIDI device")
                        return@OnDeviceOpenedListener
                    }
                    bindPorts(attempt, openedDevice, deviceInfo)
                },
                mainHandler
            )
        } catch (e: Exception) {
            failConnection(attempt, "Unable to open USB MIDI device: ${e.message}", e)
        }
    }

    private fun bindPorts(
        attempt: Int,
        openedDevice: MidiDevice,
        requested: UsbMidiDeviceInfo
    ) {
        try {
            val info = openedDevice.info
            var inputPort: MidiInputPort? = null
            var outputPort: MidiOutputPort? = null

            info.ports?.forEach { portInfo ->
                when (portInfo.type) {
                    MidiDeviceInfo.PortInfo.TYPE_INPUT -> if (inputPort == null) {
                        inputPort = openedDevice.openInputPort(portInfo.portNumber)
                    }

                    MidiDeviceInfo.PortInfo.TYPE_OUTPUT -> if (outputPort == null) {
                        outputPort = openedDevice.openOutputPort(portInfo.portNumber)
                    }
                }
            }

            if (inputPort == null) {
                openedDevice.closeSafely()
                failConnection(
                    attempt,
                    "The USB MIDI device has no input port for sending controls"
                )
                return
            }

            midiDevice = openedDevice
            midiInputPort = inputPort
            connectedDeviceId = info.id

            if (outputPort != null) {
                midiOutputPort = outputPort
                outputPort.connect(midiReceiver)
            }

            connectionTimeoutJob?.cancel()
            connectionTimeoutJob = null

            val deviceName = requested.name.takeIf { it.isNotBlank() }
                ?: info.properties?.getString(MidiDeviceInfo.PROPERTY_NAME)
            val manufacturer = requested.manufacturer.takeIf { it.isNotBlank() }
                ?: info.properties?.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER)
            publishConnectionState(
                UsbMidiConnectionState.Connected(deviceName, manufacturer, info.id)
            )
            Log.d(TAG, "Opened USB MIDI device ${info.id} ($deviceName)")
        } catch (e: Exception) {
            openedDevice.closeSafely()
            failConnection(attempt, "Failed to open USB MIDI ports: ${e.message}", e)
        }
    }

    private fun failConnection(attempt: Int, message: String, error: Exception? = null) {
        if (attempt != connectionAttempt) return
        error?.let { Log.e(TAG, message, it) } ?: Log.e(TAG, message)
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = null
        closeMidiSession()
        publishConnectionState(UsbMidiConnectionState.Error(message))
    }

    fun disconnect() {
        isManualDisconnect = true
        connectionAttempt += 1
        closeMidiSession()
        publishConnectionState(UsbMidiConnectionState.Disconnected)
    }

    fun release() {
        isManualDisconnect = true
        connectionAttempt += 1
        closeMidiSession()
        midiManager?.unregisterDeviceCallback(midiDeviceCallback)
        scope.cancel()
    }

    private fun closeMidiSession() {
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = null
        connectedDeviceId = null

        midiOutputPort?.let { port ->
            try {
                port.disconnect(midiReceiver)
                port.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing USB MIDI output port", e)
            }
        }
        midiOutputPort = null

        midiInputPort?.let { port ->
            try {
                port.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing USB MIDI input port", e)
            }
        }
        midiInputPort = null

        midiDevice?.closeSafely()
        midiDevice = null
    }

    private fun MidiDevice.closeSafely() {
        try {
            close()
        } catch (e: IOException) {
            Log.w(TAG, "Error closing USB MIDI device", e)
        }
    }

    private fun parseAndEmitMidiBytes(bytes: ByteArray) {
        for (msg in BleMidiPacketParser.parse(bytes)) {
            scope.launch {
                _incomingMidiCc.emit(msg)
            }
        }
    }

    fun sendControlChange(channel: Int, ccNumber: Int, value: Int): Boolean {
        val channel0 = if (channel in 1..16) channel - 1 else channel.coerceIn(0, 15)
        val message = byteArrayOf(
            (0xB0 or channel0).toByte(),
            (ccNumber and 0x7F).toByte(),
            (value and 0x7F).toByte()
        )
        return sendMidiMessage(message)
    }

    fun sendMidiMessage(message: ByteArray): Boolean {
        val inputPort = midiInputPort ?: return false
        return try {
            inputPort.send(message, 0, message.size, System.nanoTime())
            true
        } catch (e: IOException) {
            Log.e(TAG, "Error sending USB MIDI message", e)
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission missing to send USB MIDI message", e)
            false
        }
    }
}