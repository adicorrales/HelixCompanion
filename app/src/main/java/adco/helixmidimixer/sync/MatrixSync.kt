package adco.helixmidimixer.sync

import android.os.SystemClock
import android.util.Log
import adco.helixcompanion.midi.MidiSender
import adco.helixmidimixer.data.model.MidiCcMapping
import adco.helixmidimixer.data.model.OutputGroup
import kotlinx.coroutines.delay

/**
 * The one sweep that pushes the Matrix state of the app to the Helix.
 *
 * The app is the source of truth: every layer (1/4", XLR, Phones) gets the
 * Level and Pan of its 19 channels, taken from the values the app is showing,
 * so the hardware mirrors the app instead of the other way round. Hidden
 * channels are swept too, they are still part of that truth.
 *
 * Volume and Pan are absolute CCs (0-127), therefore the result does not
 * depend on what the Helix was holding before. Mute and Solo are deliberately
 * not swept: the Helix answers any value >= 64 with a *toggle*, so their
 * target state cannot be forced without knowing the hardware state, and the
 * Helix never reports it.
 *
 * Both entry points use this object: the Sync button of the mixer screen
 * (fresh in-memory state) and the automatic sweep on the first MIDI
 * connection of the session (state stored in the DataStore).
 */
object MatrixSync {

    private const val TAG = "MatrixSync"

    /** Matrix channels per layer, from Home (All Paths) to Aux In. */
    const val CHANNELS_PER_LAYER = 19

    /** Defaults used by the faders when a value was never stored. */
    private const val DEFAULT_VOLUME = 108 // 0 dB
    private const val DEFAULT_PAN = 64 // center

    data class Result(val sent: Int, val failed: Int, val elapsedMs: Long)

    /** MIDI channel of a layer: the configured one, or the Helix default. */
    fun midiChannelFor(group: OutputGroup, configured: Map<OutputGroup, Int>): Int =
        configured[group] ?: when (group) {
            OutputGroup.OUTPUT_1_4 -> 3
            OutputGroup.XLR -> 4
            OutputGroup.PHONES -> 5
        }

    /**
     * Sweeps the three layers, Level then Pan of each channel.
     *
     * @param midiChannelFor MIDI channel of a layer.
     * @param onSent invoked before every CC so the caller can suppress the
     *        MIDI-Through echo of its own message.
     */
    suspend fun sweep(
        mapping: MidiCcMapping,
        volumes: Map<String, Int>,
        pans: Map<String, Int>,
        midiChannelFor: (OutputGroup) -> Int,
        onSent: ((channel: Int, ccNumber: Int, value: Int) -> Unit)? = null
    ): Result {
        val startedAt = SystemClock.elapsedRealtime()
        var sent = 0
        var failed = 0

        for (group in OutputGroup.entries) {
            val midiCh = midiChannelFor(group)
            for (channelIndex in 0 until CHANNELS_PER_LAYER) {
                val cc = mapping.getChannelCc(group, channelIndex)
                val key = "${group.name}_$channelIndex"
                if (sendCc(midiCh, cc.volumeCc, volumes[key] ?: DEFAULT_VOLUME, onSent)) {
                    sent++
                } else {
                    failed++
                }
                if (sendCc(midiCh, cc.panCc, pans[key] ?: DEFAULT_PAN, onSent)) {
                    sent++
                } else {
                    failed++
                }
            }
        }

        val elapsedMs = SystemClock.elapsedRealtime() - startedAt
        val total = OutputGroup.entries.size * CHANNELS_PER_LAYER * 2
        Log.i(TAG, "Swept $sent of $total CC in ${elapsedMs}ms ($failed failed)")
        return Result(sent, failed, elapsedMs)
    }

    /** User facing summary of a sweep, e.g. `Sync: 114 CC en 312 ms`. */
    fun summary(result: Result, prefix: String = "Sync"): String = when {
        result.sent == 0 -> "$prefix: no se pudo enviar MIDI"
        result.failed > 0 ->
            "$prefix: ${result.sent} CC en ${result.elapsedMs} ms (${result.failed} con error)"
        else -> "$prefix: ${result.sent} CC en ${result.elapsedMs} ms"
    }

    /**
     * Sends one CC. The direct GATT fallback refuses a write while the
     * previous one is still in flight, so a busy transport is retried instead
     * of silently dropping part of the sweep.
     */
    private suspend fun sendCc(
        channel: Int,
        ccNumber: Int,
        value: Int,
        onSent: ((Int, Int, Int) -> Unit)?
    ): Boolean {
        repeat(3) { attempt ->
            onSent?.invoke(channel, ccNumber, value)
            if (MidiSender.sendCc(channel = channel, ccNumber = ccNumber, value = value)) {
                return true
            }
            delay(10L * (attempt + 1))
        }
        return false
    }
}
