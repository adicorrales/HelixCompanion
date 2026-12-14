package adco.helixmidimixer.sync

import android.content.Context
import android.util.Log
import android.widget.Toast
import adco.helixcompanion.helixDataStore
import adco.helixcompanion.midi.BleMidiManager
import adco.helixcompanion.midi.UsbMidiManager
import adco.helixmidimixer.data.repository.DataStoreRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * One shot [MatrixSync.sweep] on the first MIDI connection of the process.
 *
 * The app is started, the Helix gets connected (by Song View, by the mixer's
 * auto-reconnect, by plugging the USB device) and the stored Matrix state is
 * pushed once so the hardware mirrors the app from the very beginning. The
 * sweep runs exactly once per process: the flow below is cancelled as soon as
 * the first connected emission is observed.
 *
 * It reads the DataStore instead of the mixer's in-memory state on purpose:
 * the mixer screen does not have to be open for this to run, and the persisted
 * values are what the faders would show anyway.
 *
 * Nothing here marks its own CCs as echoes (that registry lives in the view
 * models). The echoed messages carry the same value that was just sent, so the
 * receivers treat them as no-ops: the state they would write is already the
 * state being written.
 */
object MatrixAutoSync {

    private const val TAG = "MatrixSync"

    /** Let the freshly established link settle before putting traffic on it. */
    private const val SETTLE_MS = 300L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile
    private var started = false

    /** Idempotent: call it once, from [android.app.Application.onCreate]. */
    fun start(context: Context, bleMidiManager: BleMidiManager, usbMidiManager: UsbMidiManager) {
        if (started) return
        started = true

        val appContext = context.applicationContext
        scope.launch {
            try {
                // First moment either transport reports connected, whatever
                // brought it up (auto-reconnect, Song View, USB attach).
                combine(bleMidiManager.connectionState, usbMidiManager.connectionState) { _, _ ->
                    bleMidiManager.isConnected() || usbMidiManager.isConnected()
                }
                    .distinctUntilChanged()
                    .first { connected -> connected }

                delay(SETTLE_MS)

                val repository = DataStoreRepository(appContext.helixDataStore, appContext)
                val mapping = repository.getMidiCcMapping().first()
                val volumes = repository.getVolumeStates().first()
                val pans = repository.getPanStates().first()
                val channels = repository.getMatrixMidiChannels().first()

                val result = MatrixSync.sweep(
                    mapping = mapping,
                    volumes = volumes,
                    pans = pans,
                    midiChannelFor = { group -> MatrixSync.midiChannelFor(group, channels) }
                )

                val message = MatrixSync.summary(result, prefix = "Sync inicial")
                Log.i(TAG, message)
                Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                // Never let the startup sweep take the app down with it.
                Log.w(TAG, "Initial sync failed: ${e.message}")
            }
        }
    }
}
