package adco.helixsongview.matrix

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import adco.helixcompanion.helixDataStore
import adco.helixmidimixer.data.model.ChannelConfig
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * State for the long-press selection sheet. It has no MIDI side effects; it
 * only edits the persisted quick Matrix layout.
 */
class QuickMatrixSettingsViewModel(
    private val repository: DataStoreRepository
) : ViewModel() {

    private val _settings = MutableStateFlow(QuickMatrixSettings())
    val settings: StateFlow<QuickMatrixSettings> = _settings.asStateFlow()

    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var groupSaveJob: Job? = null
    private var channelsSaveJob: Job? = null

    private val channelNames = repository.getChannelNames()
    private val songNames = repository.getSongChannelNames()

    val midiCcMapping: StateFlow<MidiCcMapping> = repository.getMidiCcMapping()
        .stateIn(viewModelScope, SharingStarted.Eagerly, MidiCcMapping())

    val displayNames: StateFlow<Map<Int, String>> = combine(
        _settings,
        channelNames,
        songNames
    ) { settings, names, songs ->
        (0..18).associateWith { index ->
            if (index in 6..13) {
                songs[index - 5] ?: ChannelConfig.getConfigForIndex(index).defaultName
            } else {
                names["${settings.group.name}_$index"]
                    ?: ChannelConfig.getConfigForIndex(index).defaultName
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    init {
        viewModelScope.launch {
            repository.getQuickMatrixSettings().collect { stored ->
                // Keep any local edit that is still being written, but accept
                // the other half of the state from DataStore.
                val local = _settings.value
                val group = if (groupSaveJob?.isActive == true) local.group else stored.group
                val channels = if (channelsSaveJob?.isActive == true) {
                    local.channelIndices
                } else {
                    stored.channelIndices
                }
                _settings.value = QuickMatrixSettings(group, channels)
            }
        }
    }

    fun selectGroup(group: OutputGroup) {
        if (_settings.value.group == group) return
        _settings.value = _settings.value.copy(group = group)
        persistGroup(group)
    }

    fun toggleChannel(channelIndex: Int) {
        val current = _settings.value.channelIndices
        val updated = when {
            channelIndex in current -> {
                if (current.size <= 1) return
                current - channelIndex
            }
            current.size >= DataStoreRepository.QUICK_MATRIX_MAX_CHANNELS -> return
            else -> current + channelIndex
        }
        val sanitised = DataStoreRepository.sanitiseQuickChannels(updated)
        _settings.value = _settings.value.copy(channelIndices = sanitised)
        persistChannels(sanitised)
    }

    private fun persistGroup(group: OutputGroup) {
        groupSaveJob?.cancel()
        groupSaveJob = writeScope.launch {
            delay(80L)
            repository.saveQuickMatrixGroup(group)
        }
    }

    private fun persistChannels(indices: List<Int>) {
        channelsSaveJob?.cancel()
        channelsSaveJob = writeScope.launch {
            delay(80L)
            repository.saveQuickMatrixChannels(indices)
        }
    }

    companion object {
        fun factory(appContext: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val repository = DataStoreRepository(appContext.helixDataStore, appContext)
                    return QuickMatrixSettingsViewModel(repository) as T
                }
            }
    }
}
