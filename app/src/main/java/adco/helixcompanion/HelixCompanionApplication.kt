package adco.helixcompanion

import android.app.Application
import adco.helixcompanion.midi.BleMidiManager
import adco.helixcompanion.midi.MidiSender
import adco.helixcompanion.midi.TransportManager
import adco.helixcompanion.midi.UsbMidiManager
import adco.helixmidimixer.sync.MatrixAutoSync

/**
 * Process-wide owner for the app's single MIDI sessions.
 *
 * Both Bluetooth and USB MIDI are shared resources: Song View is where the user
 * picks the device, but the Matrix Mixer receives feedback from the same
 * sessions and can send through the same gateway.
 */
class HelixCompanionApplication : Application() {
    val bleMidiManager: BleMidiManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BleMidiManager(this)
    }

    val usbMidiManager: UsbMidiManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        UsbMidiManager(this)
    }

    override fun onCreate() {
        super.onCreate()
        // Single send gateway for the whole app (Song View, Matrix, transport).
        MidiSender.init(this)
        // Single source of truth for the transport (both transport bars use it).
        TransportManager.init(this)
        // Push the stored Matrix state to the Helix on the first connection
        // of this process, so the hardware mirrors the app from the start.
        MatrixAutoSync.start(this, bleMidiManager, usbMidiManager)
    }
}
