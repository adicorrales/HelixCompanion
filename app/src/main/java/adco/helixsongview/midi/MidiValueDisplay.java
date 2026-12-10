package adco.helixsongview.midi;

import java.util.Locale;

/**
 * Converts a raw MIDI controller value (0-127) into the different
 * representations that can be shown underneath the MIDI board sliders.
 *
 * <p>The dB conversion uses the same transformation as the Matrix mixer
 * (see {@code adco.helixmidimixer.ui.components.VerticalFader}), which is
 * calibrated against the Helix hardware. In that curve the MIDI value
 * <b>108</b> corresponds to <b>0 dB</b>.</p>
 */
public final class MidiValueDisplay {

    // Order matters: it matches the items shown in the value display dropdown
    public static final int MODE_MIDI = 0;
    public static final int MODE_PERCENT = 1;
    public static final int MODE_DB = 2;

    /** MIDI value that corresponds to 0 dB on the Helix hardware. */
    public static final int MIDI_ZERO_DB = 108;

    private MidiValueDisplay() {
    }

    /**
     * @return the display mode for the given stored index, falling back to MIDI
     * for any unknown value.
     */
    public static int sanitiseMode(int mode) {
        if (mode == MODE_PERCENT || mode == MODE_DB) {
            return mode;
        }
        return MODE_MIDI;
    }

    /** Linear 0-127 MIDI value to a 0-100 percentage. */
    public static int midiToPercent(int midiVal) {
        int clamped = Math.max(0, Math.min(127, midiVal));
        return Math.round(clamped / 127f * 100f);
    }

    /**
     * Converts a 0-127 MIDI value to dB using the Matrix mixer curve.
     * 108 = 0 dB, 0 = -120 dB and 127 = +6 dB.
     */
    public static double midiToDb(int midiVal) {
        int clamped = Math.max(0, Math.min(127, midiVal));
        if (clamped == 0) {
            return -120.0;
        } else if (clamped <= 10) {
            return -120.0 + (clamped) * ((-86.0 - (-120.0)) / 10.0);
        } else if (clamped <= 20) {
            return -86.0 + (clamped - 10) * ((-60.0 - (-86.0)) / (20.0 - 10.0));
        } else if (clamped <= 30) {
            return -60.0 + (clamped - 20) * ((-46.0 - (-60.0)) / (30.0 - 20.0));
        } else if (clamped <= 40) {
            return -46.0 + (clamped - 30) * ((-36.0 - (-46.0)) / (40.0 - 30.0));
        } else if (clamped <= 50) {
            return -36.0 + (clamped - 40) * ((-28.0 - (-36.0)) / (50.0 - 40.0));
        } else if (clamped <= 60) {
            return -28.0 + (clamped - 50) * ((-21.0 - (-28.0)) / (60.0 - 50.0));
        } else if (clamped <= 70) {
            return -21.0 + (clamped - 60) * ((-16.0 - (-21.0)) / (70.0 - 60.0));
        } else if (clamped <= 80) {
            return -16.0 + (clamped - 70) * ((-11.0 - (-16.0)) / (80.0 - 70.0));
        } else if (clamped <= 90) {
            return -11.0 + (clamped - 80) * ((-6.0 - (-11.0)) / (90.0 - 80.0));
        } else if (clamped <= 100) {
            return -6.0 + (clamped - 90) * ((-2.6 - (-6.0)) / (100.0 - 90.0));
        } else if (clamped <= 108) {
            return -2.6 + (clamped - 100) * ((0.0 - (-2.6)) / (108.0 - 100.0));
        } else if (clamped <= 120) {
            return 0.0 + (clamped - 108) * ((4.0 - 0.0) / (120.0 - 108.0));
        } else {
            return 4.0 + (clamped - 120) * ((6.0 - 4.0) / (127.0 - 120.0));
        }
    }

    /** dB value formatted the same way as the Matrix mixer fader. */
    public static String formatDb(int midiVal) {
        double db = midiToDb(midiVal);
        String formatted = (db >= -9.9 && db <= 6.0)
                ? String.format(Locale.US, "%.1f", db)
                : String.format(Locale.US, "%.0f", db);
        return (db > 0 ? "+" : "") + formatted + " dB";
    }

    /**
     * @return the text to show for the given MIDI value in the selected mode.
     */
    public static String formatValue(int midiVal, int mode) {
        switch (sanitiseMode(mode)) {
            case MODE_PERCENT:
                return midiToPercent(midiVal) + "%";
            case MODE_DB:
                return formatDb(midiVal);
            case MODE_MIDI:
            default:
                return String.valueOf(Math.max(0, Math.min(127, midiVal)));
        }
    }
}
