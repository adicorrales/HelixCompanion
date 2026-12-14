package adco.helixsongview.matrix

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import adco.helixcompanion.HelixCompanionApplication
import adco.helixcompanion.helixDataStore
import adco.helixcompanion.midi.BleMidiManager
import adco.helixcompanion.midi.MidiCcMessage
import adco.helixcompanion.midi.MidiSender
import adco.helixcompanion.midi.UsbMidiManager
import adco.helixmidimixer.data.model.ChannelState
import adco.helixmidimixer.data.model.HomeRoute
import adco.helixmidimixer.data.model.MidiCcMapping
import adco.helixmidimixer.data.model.OutputGroup
import adco.helixmidimixer.data.repository.DataStoreRepository
import adco.helixmidimixer.data.repository.QuickMatrixSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Backing state for the quick Matrix page-button sheet.
 *
 * The full Matrix mixer and this sheet write the same DataStore keys, so a
 * fader moved here is visible in the full mixer (and vice versa). The sheet
 * never owns the shared MIDI sessions, so it must never call release() on
 * them when it is dismissed.
 */
class QuickMatrixViewModel(
    private val repository: DataStoreRepository,
    private val bleMidiManager: BleMidiManager,
    private val usbMidiManager: UsbMidiManager
) : ViewModel() {

    private val _settings = MutableStateFlow(QuickMatrixSettings())
    val settings: StateFlow<QuickMatrixSettings> = _settings.asStateFlow()

    private val _volumes = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val _mutes = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val _solos = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    private val songNames = repository.getSongChannelNames()
    private val channelNames = repository.getChannelNames()

    val midiCcMapping: StateFlow<MidiCcMapping> = repository.getMidiCcMapping()
        .stateIn(viewModelScope, SharingStarted.Eagerly, MidiCcMapping())

    val matrixMidiChannels: StateFlow<Map<OutputGroup, Int>> = repository.getMatrixMidiChannels()
        .stateIn(viewModelScope, SharingStarted.Eagerly, defaultMatrixChannels())

    val channelStates: StateFlow<List<ChannelState>> = combine(
        _settings,
        _volumes,
        _mutes,
        _solos,
        songNames,
        channelNames
    ) { flows ->
        @Suppress("UNCHECKED_CAST")
        val settings = flows[0] as QuickMatrixSettings
        @Suppress("UNCHECKED_CAST")
        val volumes = flows[1] as Map<String, Int>
        @Suppress("UNCHECKED_CAST")
        val mutes = flows[2] as Map<String, Boolean>
        @Suppress("UNCHECKED_CAST")
        val solos = flows[3] as Map<String, Boolean>
        @Suppress("UNCHECKED_CAST")
        val songs = flows[4] as Map<Int, String>
        @Suppress("UNCHECKED_CAST")
        val names = flows[5] as Map<String, String>

        val group = settings.group
        settings.channelIndices.sorted().map { channelIndex ->
            val key = "${group.name}_$channelIndex"
            val customName = if (channelIndex in 6..13) {
                songs[channelIndex - 5]
            } else {
                names[key]
            }
            ChannelState(
                group = group,
                channelIndex = channelIndex,
                customName = customName,
                volume = volumes[key] ?: 108,
                pan = 64,
                isMuted = mutes[key] ?: false,
                isSoloed = solos[key] ?: false,
                homeRoute = HomeRoute.ROUTE_1A
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private data class VolumeWrite(
        val group: OutputGroup,
        val channelIndex: Int,
        val value: Int
    )

    private val pendingVolumeWrites = ConcurrentHashMap<String, VolumeWrite>()
    private var volumeSaveJob: Job? = null
    private var groupSaveJob: Job? = null

    private val ccJobs = mutableMapOf<String, Job>()
    private val lastCcSendTimes = mutableMapOf<String, Long>()
    private val lastSentCcTimes = mutableMapOf<String, Long>()

    // DataStore writes must survive the sheet being dismissed immediately after
    // the last fader/mute change, so they do not live in viewModelScope.
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        viewModelScope.launch {
            repository.getQuickMatrixSettings().collect { stored ->
                // Keep a group tap that is still being persisted, but always
                // accept the channel layout written by the selection sheet.
                val local = _settings.value
                val group = if (groupSaveJob?.isActive == true) local.group else stored.group
                _settings.value = QuickMatrixSettings(group, stored.channelIndices)
            }
        }
        viewModelScope.launch {
            runCatching {
                val stored = repository.getVolumeStates().first()
                // Anything already received from the hardware wins over the
                // snapshot that was read while the sheet was opening.
                _volumes.value = stored + _volumes.value
            }
        }
        viewModelScope.launch {
            runCatching {
                val stored = repository.getMuteStates().first()
                _mutes.value = stored + _mutes.value
            }
        }
        viewModelScope.launch {
            runCatching {
                val stored = repository.getSoloStates().first()
                _solos.value = stored + _solos.value
            }
        }
        viewModelScope.launch {
            bleMidiManager.incomingMidiCc.collect { message -> handleIncomingCc(message) }
        }
        viewModelScope.launch {
            usbMidiManager.incomingMidiCc.collect { message -> handleIncomingCc(message) }
        }
    }

    fun selectGroup(group: OutputGroup) {
        if (_settings.value.group == group) return
        _settings.value = _settings.value.copy(group = group)
        persistGroup(group)
    }

    private fun persistGroup(group: OutputGroup) {
        groupSaveJob?.cancel()
        groupSaveJob = writeScope.launch {
            delay(80L)
            // Only the group is written here; the channel layout belongs to
            // the long-press selection sheet.
            repository.saveQuickMatrixGroup(group)
        }
    }

    fun updateVolume(channelIndex: Int, volume: Int) {
        val group = _settings.value.group
        val key = "${group.name}_$channelIndex"
        val clamped = volume.coerceIn(0, 127)
        if (_volumes.value[key] == clamped) return

        _volumes.value = _volumes.value.toMutableMap().apply { put(key, clamped) }
        scheduleVolumeSave(group, channelIndex, clamped)

        val cc = midiCcMapping.value.getChannelCc(group, channelIndex).volumeCc
        sendThrottled(key, midiChannelFor(group), cc, clamped)
    }

    fun toggleMute(channelIndex: Int, muted: Boolean) {
        val group = _settings.value.group
        val key = "${group.name}_$channelIndex"
        _mutes.value = _mutes.value.toMutableMap().apply { put(key, muted) }

        writeScope.launch { repository.saveMuteState(group, channelIndex, muted) }

        val cc = midiCcMapping.value.getChannelCc(group, channelIndex).muteCc
        val midiChannel = midiChannelFor(group)
        markEcho(midiChannel, cc, 127)
        MidiSender.sendCc(channel = midiChannel, ccNumber = cc, value = 127)
    }

    fun toggleSolo(channelIndex: Int, soloed: Boolean) {
        val group = _settings.value.group
        val key = "${group.name}_$channelIndex"
        _solos.value = _solos.value.toMutableMap().apply { put(key, soloed) }

        writeScope.launch { repository.saveSoloState(group, channelIndex, soloed) }

        val cc = midiCcMapping.value.getChannelCc(group, channelIndex).soloCc
        val midiChannel = midiChannelFor(group)
        markEcho(midiChannel, cc, 127)
        MidiSender.sendCc(channel = midiChannel, ccNumber = cc, value = 127)
    }

    fun renameChannel(channelIndex: Int, newName: String) {
        val group = _settings.value.group
        writeScope.launch {
            if (channelIndex in 6..13) {
                repository.saveSongChannelName(channelIndex - 5, newName)
            } else {
                repository.saveChannelName(group, channelIndex, newName)
            }
        }
    }

    private fun scheduleVolumeSave(group: OutputGroup, channelIndex: Int, value: Int) {
        val key = "${group.name}_$channelIndex"
        pendingVolumeWrites[key] = VolumeWrite(group, channelIndex, value)
        volumeSaveJob?.cancel()
        volumeSaveJob = writeScope.launch {
            delay(180L)
            flushVolumeSaves()
        }
    }

    private suspend fun flushVolumeSaves() {
        if (pendingVolumeWrites.isEmpty()) return
        val snapshot = pendingVolumeWrites.toMap()
        snapshot.forEach { (key, write) ->
            repository.saveVolumeState(write.group, write.channelIndex, write.value)
            // Keep a newer value that arrived while this write was running.
            pendingVolumeWrites.remove(key, write)
        }
    }

    private fun sendThrottled(key: String, midiChannel: Int, ccNumber: Int, value: Int) {
        val ccKey = "cc_$key"
        val now = System.currentTimeMillis()
        val last = lastCcSendTimes[ccKey] ?: 0L

        ccJobs[ccKey]?.cancel()

        if (now - last >= 35L) {
            lastCcSendTimes[ccKey] = now
            markEcho(midiChannel, ccNumber, value)
            MidiSender.sendCc(channel = midiChannel, ccNumber = ccNumber, value = value)
        } else {
            ccJobs[ccKey] = viewModelScope.launch {
                delay(40L)
                lastCcSendTimes[ccKey] = System.currentTimeMillis()
                markEcho(midiChannel, ccNumber, value)
                MidiSender.sendCc(channel = midiChannel, ccNumber = ccNumber, value = value)
            }
        }
    }

    private fun handleIncomingCc(message: MidiCcMessage) {
        val group = _settings.value.group

        // Same routing rule as the full mixer: if the channel belongs to a
        // different output, ignore it; if it matches no configured output,
        // treat it as feedback for the currently displayed group.
        val matchingGroup = OutputGroup.entries.firstOrNull { candidate ->
            midiChannelFor(candidate) - 1 == message.channel
        }
        if (matchingGroup != null && matchingGroup != group) return
        if (isEcho(message.channel, message.ccNumber, message.value)) return

        // Transport feedback is owned by TransportManager; never interpret it
        // as a channel CC even if a custom mapping happens to use the same CC.
        if (message.ccNumber == 51 || message.ccNumber == 49 ||
            message.ccNumber == 47 || message.ccNumber == 10 ||
            message.ccNumber == 63
        ) {
            return
        }

        // Clear Solo is a global state change for the active output.
        if (message.ccNumber == MidiCcMapping.CLEAR_SOLO_CC && message.value >= 64) {
            _solos.value = _solos.value.toMutableMap().apply {
                for (index in 0..18) put("${group.name}_$index", false)
            }
            writeScope.launch {
                for (index in 0..18) repository.saveSoloState(group, index, false)
            }
            return
        }

        val mapping = midiCcMapping.value
        for (index in 0..18) {
            val channelCc = mapping.getChannelCc(group, index)
            val key = "${group.name}_$index"
            when (message.ccNumber) {
                channelCc.volumeCc -> {
                    if (_volumes.value[key] != message.value) {
                        _volumes.value = _volumes.value.toMutableMap()
                            .apply { put(key, message.value) }
                        scheduleVolumeSave(group, index, message.value)
                    }
                }
                channelCc.muteCc -> {
                    val muted = message.value >= 64
                    if (_mutes.value[key] != muted) {
                        _mutes.value = _mutes.value.toMutableMap().apply { put(key, muted) }
                        writeScope.launch {
                            repository.saveMuteState(group, index, muted)
                        }
                    }
                }
                channelCc.soloCc -> {
                    val soloed = message.value >= 64
                    if (_solos.value[key] != soloed) {
                        _solos.value = _solos.value.toMutableMap().apply { put(key, soloed) }
                        writeScope.launch {
                            repository.saveSoloState(group, index, soloed)
                        }
                    }
                }
            }
        }
    }

    private fun midiChannelFor(group: OutputGroup): Int {
        val fallback = when (group) {
            OutputGroup.OUTPUT_1_4 -> 3
            OutputGroup.XLR -> 4
            OutputGroup.PHONES -> 5
        }
        return matrixMidiChannels.value[group] ?: fallback
    }

    private fun echoKey(channel: Int, ccNumber: Int, value: Int) = "$channel:$ccNumber:$value"

    private fun markEcho(channel: Int, ccNumber: Int, value: Int) {
        lastSentCcTimes[echoKey(channel, ccNumber, value)] = System.currentTimeMillis()
    }

    private fun isEcho(channel: Int, ccNumber: Int, value: Int): Boolean {
        val sentAt = lastSentCcTimes[echoKey(channel, ccNumber, value)] ?: return false
        return System.currentTimeMillis() - sentAt < 400L
    }

    override fun onCleared() {
        // Flush the last fader positions even if the sheet is dismissed before
        // the debounce timer fires. This scope is intentionally short-lived and
        // independent from viewModelScope, which is cancelled by onCleared().
        val snapshot = pendingVolumeWrites.toMap()
        pendingVolumeWrites.clear()
        if (snapshot.isNotEmpty()) {
            writeScope.launch {
                snapshot.values.forEach { write ->
                    repository.saveVolumeState(write.group, write.channelIndex, write.value)
                }
            }
        }
        super.onCleared()
    }

    companion object {
        private fun defaultMatrixChannels(): Map<OutputGroup, Int> = mapOf(
            OutputGroup.OUTPUT_1_4 to 3,
            OutputGroup.XLR to 4,
            OutputGroup.PHONES to 5
        )

        fun factory(appContext: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val app = appContext as HelixCompanionApplication
                    val repository = DataStoreRepository(appContext.helixDataStore, appContext)
                    return QuickMatrixViewModel(
                        repository = repository,
                        bleMidiManager = app.bleMidiManager,
                        usbMidiManager = app.usbMidiManager
                    ) as T
                }
            }
    }
}
