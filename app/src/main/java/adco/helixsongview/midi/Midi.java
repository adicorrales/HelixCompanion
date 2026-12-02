package adco.helixsongview.midi;

import android.annotation.TargetApi;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.MediaPlayer;
import android.media.midi.MidiDevice;
import android.media.midi.MidiDeviceInfo;
import android.media.midi.MidiInputPort;
import android.media.midi.MidiManager;
import android.media.midi.MidiOutputPort;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import androidx.annotation.RequiresApi;

import adco.helixcompanion.HelixCompanionApplication;
import adco.helixcompanion.midi.BleConnectionHost;
import adco.helixcompanion.midi.BleConnectionState;
import adco.helixcompanion.midi.BleMidiConnectionListener;
import adco.helixcompanion.midi.BleMidiManager;
import adco.helixcompanion.midi.MidiSender;
import adco.helixcompanion.midi.UsbMidiConnectionListener;
import adco.helixcompanion.midi.UsbMidiConnectionState;
import adco.helixcompanion.midi.UsbMidiDeviceInfo;
import adco.helixcompanion.midi.UsbMidiManager;
import adco.helixsongview.R;
import adco.helixsongview.interfaces.MainActivityInterface;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@TargetApi(Build.VERSION_CODES.M)
public class Midi implements MidiSender.Fallback, BleConnectionHost {

    private final Context c;
    private final Activity activity;
    private final MainActivityInterface mainActivityInterface;
    private MidiInputReceiver pedalMidiReceiver;
    // Receiver connected to this instance's local (USB) MIDI output port. It is kept
    // separate from [pedalMidiReceiver] because Bluetooth MIDI belongs to the shared
    // manager: attaching both paths delivered every incoming packet twice.
    private MidiInputReceiver localPortReceiver;
    private BleMidiManager sharedBleMidiManager;
    private boolean sharedConnectionListenerRegistered;
    private BleMidiConnectionListener sharedBleConnectionListener;
    private String lastSharedConnectionSignature = null;
    private UsbMidiManager sharedUsbMidiManager;
    private boolean usbConnectionListenerRegistered;
    private UsbMidiConnectionListener sharedUsbConnectionListener;
    private String lastSharedUsbConnectionSignature = null;
    private final ShortHandMidi shortHandMidi;
    @SuppressWarnings({"FieldCanBeLocal","unused"})
    private final String TAG = "Midi";
    private MediaPlayer midiMediaPlayer;
    private String[] messageParts;
    private final String sysexStartCode = "0xF0 0x7F 0xFA 0xF7";
    private final String sysexStopCode = "0xF0 0x7F 0xFC 0xF7";
    private int midiInputChannelPedal, midiInputChannelSong, midiOutputChannel;
    private boolean midiInput, midiInputAutoscroll, midiInputMetronome, midiInputPad;
    private int midiClickTrackChannel, midiClickTrackTick = 76, midiClickTrackTock = 77,
            midiClickTrackTickVolume, midiClickTrackTockVolume;
    private String midiClickTickMessageOn="", midiClickTockMessageOn="", midiClickTickMessageOff="", midiClickTockMessageOff="";

    // Because some shorthand MIDI messages send two parts, we need to process them and then send separately
    // They get added to this array that is called and cleared after standard song messages are sent
    // Examples are MIDI1:BBBPM200 - needs two values, etc.
    private final ArrayList<String> splitSongMidiMessages = new ArrayList<>();
    // Initialise
    public Midi(Activity activity,
                Context c) {
        this.activity = activity;
        this.c = c;
        mainActivityInterface = (MainActivityInterface) c;
        sharedBleConnectionListener = state -> {
            boolean connectedNow = state instanceof BleConnectionState.Connected;
            if (connectedNow) {
                BleConnectionState.Connected connected = (BleConnectionState.Connected) state;
                midiDeviceName = connected.getDeviceName();
                midiDeviceAddress = connected.getAddress();
                // Use the field directly: calling getSharedBleMidiManager() from inside
                // this listener re-enters the registration and can recurse while the
                // manager is reporting an already connected state.
                attachSharedBleReceiver(sharedBleMidiManager);
                if (readyListener != null) {
                    readyListener.onReady(null);
                }
            }
            // refreshToolbarMenu() rebuilds the menu and the drawer tabs, so only do it
            // when the indicator value really changes. Re-running it for every
            // Connecting/Connected/Disconnected state blocked the main thread during
            // connection attempts (and could trigger an ANR).
            String signature = connectedNow
                    ? "1:" + ((BleConnectionState.Connected) state).getAddress()
                    : "0";
            if (!signature.equals(lastSharedConnectionSignature)) {
                lastSharedConnectionSignature = signature;
                mainActivityInterface.getMainHandler().post(() -> mainActivityInterface.refreshToolbarMenu());
            }
        };
        sharedUsbConnectionListener = state -> {
            boolean connectedNow = state instanceof UsbMidiConnectionState.Connected;
            if (connectedNow) {
                UsbMidiConnectionState.Connected connected = (UsbMidiConnectionState.Connected) state;
                midiDeviceName = connected.getDeviceName();
                midiDeviceAddress = connected.getManufacturer();
                // Same single-owner rule as Bluetooth: the shared USB manager
                // delivers feedback, so no local output port is connected.
                attachSharedUsbReceiver(sharedUsbMidiManager);
                if (readyListener != null) {
                    readyListener.onReady(null);
                }
            } else if (state instanceof UsbMidiConnectionState.Disconnected) {
                // Only clear the label when the session we are losing was USB;
                // the listener is also invoked once with Disconnected when it is
                // first registered, and that must not wipe a Bluetooth name.
                if (lastSharedUsbConnectionSignature != null
                        && lastSharedUsbConnectionSignature.startsWith("1:")) {
                    midiDeviceName = "";
                    midiDeviceAddress = "";
                }
            }
            String signature = connectedNow
                    ? "1:" + ((UsbMidiConnectionState.Connected) state).getDeviceName()
                    : "0";
            if (!signature.equals(lastSharedUsbConnectionSignature)) {
                lastSharedUsbConnectionSignature = signature;
                mainActivityInterface.getMainHandler().post(() -> mainActivityInterface.refreshToolbarMenu());
            }
        };
        getUpdatedPreferences();
        shortHandMidi = new ShortHandMidi(c);
        // Register this instance's local transports (direct GATT / USB ports)
        // with the single send gateway used by the whole app.
        MidiSender.setFallback(this);
    }

    private BleMidiManager getSharedBleMidiManager() {
        if (sharedBleMidiManager == null) {
            Context applicationContext = c.getApplicationContext();
            if (applicationContext instanceof HelixCompanionApplication) {
                sharedBleMidiManager = ((HelixCompanionApplication) applicationContext).getBleMidiManager();
            }
        }
        if (sharedBleMidiManager != null && !sharedConnectionListenerRegistered) {
            sharedBleMidiManager.addConnectionListener(sharedBleConnectionListener);
            sharedConnectionListenerRegistered = true;
        }
        return sharedBleMidiManager;
    }

    private UsbMidiManager getSharedUsbMidiManager() {
        if (sharedUsbMidiManager == null) {
            Context applicationContext = c.getApplicationContext();
            if (applicationContext instanceof HelixCompanionApplication) {
                sharedUsbMidiManager = ((HelixCompanionApplication) applicationContext).getUsbMidiManager();
            }
        }
        if (sharedUsbMidiManager != null && !usbConnectionListenerRegistered) {
            sharedUsbMidiManager.addConnectionListener(sharedUsbConnectionListener);
            usbConnectionListenerRegistered = true;
        }
        return sharedUsbMidiManager;
    }

    // If we change load in a profile, this is called
    public void getUpdatedPreferences() {
        midiDelay = mainActivityInterface.getPreferences().getMyPreferenceInt("midiDelay", 100);
        midiAction1 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction1", "MIDI10:NO36:100");
        midiAction2 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction2", "MIDI10:NO38:100");
        midiAction3 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction3", "MIDI10:NO42:100");
        midiAction4 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction4", "MIDI10:NO46:100");
        midiAction5 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction5", "MIDI10:NO48:100");
        midiAction6 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction6", "MIDI10:NO47:100");
        midiAction7 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction7", "MIDI10:NO43:100");
        midiAction8 = mainActivityInterface.getPreferences().getMyPreferenceString("midiAction8", "MIDI10:NO55:100");
        midiSendAuto = mainActivityInterface.getPreferences().getMyPreferenceBoolean("midiSendAuto",true);
        midiInputChannelPedal = mainActivityInterface.getPreferences().getMyPreferenceInt("midiInputChannelPedal",8);
        midiInputChannelSong = mainActivityInterface.getPreferences().getMyPreferenceInt("midiInputChannelSong",9);
        midiOutputChannel = mainActivityInterface.getPreferences().getMyPreferenceInt("midiOutputChannel",1);
        midiInput = mainActivityInterface.getPreferences().getMyPreferenceBoolean("midiInput",false);
        midiInputAutoscroll = mainActivityInterface.getPreferences().getMyPreferenceBoolean("midiInputAutoscroll",false);
        midiInputMetronome = mainActivityInterface.getPreferences().getMyPreferenceBoolean("midiInputMetronome",false);
        midiInputPad = mainActivityInterface.getPreferences().getMyPreferenceBoolean("midiInputPad",false);
        midiClickTrackChannel = mainActivityInterface.getPreferences().getMyPreferenceInt("midiClickTrackChannel",10);
        midiClickTrackTick = mainActivityInterface.getPreferences().getMyPreferenceInt("midiClickTrackTick",76);
        midiClickTrackTock = mainActivityInterface.getPreferences().getMyPreferenceInt("midiClickTrackTock",77);
        midiClickTrackTickVolume = mainActivityInterface.getPreferences().getMyPreferenceInt("midiClickTrackTickVolume",110);
        midiClickTrackTockVolume = mainActivityInterface.getPreferences().getMyPreferenceInt("midiClickTrackTockVolume",110);
        includeBluetoothMidi = mainActivityInterface.getPreferences().getMyPreferenceBoolean("includeBluetoothMidi", true);
        setUpMidiTickTock();
    }

    public String getMidiAction(int which) {
        switch (which) {
            case 2:
                return midiAction2;
            case 3:
                return midiAction3;
            case 4:
                return midiAction4;
            case 5:
                return midiAction5;
            case 6:
                return midiAction6;
            case 7:
                return midiAction7;
            case 8:
                return midiAction8;
            case 1:
            default:
                return midiAction1;
        }
    }

    public void setMidiAction(int which, String what) {
        String pref = "midiAction"+which;
        mainActivityInterface.getPreferences().setMyPreferenceString(pref,what);
        switch (which) {
            case 1:
                midiAction1 = what;
                break;
            case 2:
                midiAction2 = what;
                break;
            case 3:
                midiAction3 = what;
                break;
            case 4:
                midiAction4 = what;
                break;
            case 5:
                midiAction5 = what;
                break;
            case 6:
                midiAction6 = what;
                break;
            case 7:
                midiAction7 = what;
                break;
            case 8:
                midiAction8 = what;
                break;
        }
    }

    private ArrayList<String> songMidiMessages = new ArrayList<>();
    private MidiDevice midiDevice;
    private BluetoothDevice bluetoothDevice;
    private BluetoothManager bluetoothManager;
    private MidiManager midiManager;
    private MidiManager.DeviceCallback midiDeviceCallback;
    private MidiInputPort midiInputPort;
    private MidiOutputPort midiOutputPort;
    private String midiDeviceName = "", midiDeviceAddress = "";
    private int midiInstrument;
    private String instrumentLetter;
    private boolean usePianoNotes, midiSendAuto;
    @SuppressWarnings({"FieldCanBeLocal","unused"})
    private ArrayList<String> midiNotesOnArray, midiNotesOffArray;
    private final String allOff = "7F B0 7B 00 ";
    @SuppressWarnings("FieldCanBeLocal")
    private long noteOnDelta, noteOffDelta;
    @SuppressWarnings("FieldCanBeLocal")
    private final String uuidBle = "03B80E5A-EDE8-4B33-A751-6CE34EC4C700";

    private final String midiFileHeader = "4D 54 68 64 00 00 00 06 00 01 00 01 00 80 ";
    //                                                                            80 = 128 ticks (hex)
    private final String midiFileTrackHeader = "4D 54 72 6B 00 00 00 "; // Need to add count of note data + track out of 4!
    private final String midiFileTrackOut = "00 FF 2F 00";

    private int midiDelay;
    private boolean includeBluetoothMidi;
    public final List<String> notes = Arrays.asList("C0", "C#0", "D0", "D#0", "E0", "F0", "F#0", "G0", "G#0", "A0", "A#0", "B0",
            "C1", "C#1", "D1", "D#1", "E1", "F1", "F#1", "G1", "G#1", "A1", "A#1", "B1",
            "C2", "C#2", "D2", "D#2", "E2", "F2", "F#2", "G2", "G#2", "A2", "A#2", "B2",
            "C3", "C#3", "D3", "D#3", "E3", "F3", "F#3", "G3", "G#3", "A3", "A#3", "B3",
            "C4", "C#4", "D4", "D#4", "E4", "F4", "F#4", "G4", "G#4", "A4", "A#4", "B4",
            "C5", "C#5", "D5", "D#5", "E5", "F5", "F#5", "G5", "G#5", "A5", "A#5", "B5",
            "C6", "C#6", "D6", "D#6", "E6", "F6", "F#6", "G6", "G#6", "A6", "A#6", "B6",
            "C7", "C#7", "D7", "D#7", "E7", "F7", "F#7", "G7", "G#7", "A7", "A#7", "B7",
            "C8", "C#8", "D8", "D#8", "E8", "F8", "F#8", "G8", "G#8", "A8", "A#8", "B8",
            "C9", "C#9", "D9", "D#9", "E9", "F9", "F#9", "G9", "G#9", "A9", "A#9", "B9",
            "C10", "C#10", "D10", "D#10", "E10", "F10", "F#10", "G10");
    private final List<String> notesSimple = Arrays.asList("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
            "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
            "C", "C#", "D", "D#", "E");
    private final List<String> midiCommands = Arrays.asList("NoteOn", "NoteOff", "PC", "CC", "MSB", "LSB");

    private String midiAction1, midiAction2, midiAction3, midiAction4, midiAction5, midiAction6, midiAction7, midiAction8;

    private final List<String> guitarStringStartNotes = Arrays.asList("E3", "A3", "D4", "G4", "B4", "E5");
    private final List<String> ukuleleStringStartNotes = Arrays.asList("G5", "C5", "E5", "A5");
    private final List<String> banjo4StringStartNotes = Arrays.asList("D4", "G4", "B4", "D5");
    private final List<String> banjo5StringStartNotes = Arrays.asList("G5", "D4", "G4", "B4", "D5");
    private final List<String> pianoNotesStartNotes = Collections.singletonList("C4");
    private final List<String> mandolinStringStartNotes = Arrays.asList("G4", "D5", "A5", "E6");
    private final List<String> cavaquinhoStringStartNotes = Arrays.asList("D4", "G4", "B4", "D5");

    public void setUsePianoNotes(boolean usePianoNotes) {
        this.usePianoNotes = usePianoNotes;
    }

    private boolean useDirectGatt = false; // Set to true if running on the A22 / fallback branch
    private BluetoothGatt activeBluetoothGatt = null;
    private BluetoothGattCharacteristic activeGattCharacteristic = null;

    public void setBluetoothDevice(BluetoothDevice device) {
        this.bluetoothDevice = device;
        if (device == null) return;
        try {
            if (mainActivityInterface != null && mainActivityInterface.getPreferences() != null) {
                mainActivityInterface.getPreferences().setMyPreferenceString("lastUsedMidiDeviceAddress", device.getAddress());
                String devName = "";
                try {
                    devName = device.getName();
                } catch (SecurityException ignored) {
                }
                if (devName != null && !devName.isEmpty()) {
                    mainActivityInterface.getPreferences().setMyPreferenceString("lastUsedMidiDeviceName", devName);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        // Bluetooth MIDI has a single owner: the process-wide shared manager.
        // Opening a second MidiDevice here made Song View and the Matrix Mixer hold
        // different sessions (and different "connected" states). Android's MIDI
        // service also keeps a device around after the WIDI is switched off, which
        // produced a false "Connected" in the toolbar. USB devices keep using the
        // local path (setMidiDevice).
        BleMidiManager sharedManager = getSharedBleMidiManager();
        if (sharedManager != null) {
            if (sharedManager.isConnected()
                    && device.getAddress().equalsIgnoreCase(sharedManager.connectedDeviceAddress())) {
                Log.d(TAG, "Already connected to " + device.getAddress() + " through the shared manager");
                return;
            }
            Log.d(TAG, "Connecting to " + device.getAddress() + " through the shared manager");
            sharedManager.connect(device);
            return;
        }

        // Legacy fallback, only reachable when the shared manager is unavailable.
        int bondState = device.getBondState();

        if (bondState == BluetoothDevice.BOND_BONDED) {
            Log.d(TAG, "Device already bonded. Proceeding with connection...");
            executeOpenDeviceWorkflow();
        } else {
            Log.d(TAG, "Device not bonded. Triggering createBond() and waiting for user confirmation...");

            // Register receiver BEFORE calling createBond() so we don't miss the broadcast
            try {
                IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
                c.registerReceiver(bondReceiver, filter);
                Log.d(TAG, "Bond BroadcastReceiver registered.");
            } catch (Exception e) {
                e.printStackTrace();
            }

            // Request pairing
            device.createBond();
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    private void executeOpenDeviceWorkflow() {
        if (bluetoothDevice == null) return;

        // ABSOLUTE SAFETY GUARD: Refuse to open if not bonded
        if (bluetoothDevice.getBondState() != BluetoothDevice.BOND_BONDED) {
            Log.w(TAG, "Blocked workflow attempt: Device is still not bonded!");
            return;
        }

        if (useDirectGatt) {
            DirectMidiGattCallback.MidiGattReadyListener listener = new DirectMidiGattCallback.MidiGattReadyListener() {
                @Override
                public void onMidiCharacteristicReady(BluetoothGattCharacteristic characteristic) {
                    activeGattCharacteristic = characteristic;
                    Log.d(TAG, "Direct GATT is fully ready for MIDI output!");
                }

                @Override
                public void onDisconnected() {
                    activeBluetoothGatt = null;
                    activeGattCharacteristic = null;
                }
            };
            DirectMidiGattCallback callback = new DirectMidiGattCallback(listener);
            connectWithRetry(c, bluetoothDevice, callback);
        } else {
            activeBluetoothGatt = null;
            activeGattCharacteristic = null;
            BleMidiManager sharedManager = getSharedBleMidiManager();
            if (sharedManager != null) {
                sharedManager.connect(bluetoothDevice);
            } else {
                openBleMidiDevice(bluetoothDevice);
            }
        }
    }

    public interface OnMidiDeviceReadyListener {
        void onReady(MidiDevice device);
    }

    private OnMidiDeviceReadyListener readyListener;

    public void setOnMidiDeviceReadyListener(OnMidiDeviceReadyListener listener) {
        this.readyListener = listener;
    }

    public void connectWithRetry(Context context, BluetoothDevice device, BluetoothGattCallback callback) {
        // 1. Clean up any old instance first
        if (activeBluetoothGatt != null) {
            activeBluetoothGatt.close();
            activeBluetoothGatt = null;
        }

        // 2. 400ms delay lets the native stack clear its previous state
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (device == null) return;

            Log.d("GATT", "Initiating clean connectGatt for: " + device.getAddress());

            // CRITICAL FIX: Assign the returned BluetoothGatt object to your global variable
            activeBluetoothGatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);

        }, 400);
    }

    private boolean isReceiverRegistered = false;

    public void unregisterBondReceiver() {
        if (isReceiverRegistered && c != null) {
            try {
                c.unregisterReceiver(bondReceiver);
                Log.d(TAG, "Bond BroadcastReceiver unregistered.");
            } catch (IllegalArgumentException e) {
                Log.e(TAG, "Receiver was already unregistered or never registered", e);
            }
            isReceiverRegistered = false;
        }
    }

    private final BroadcastReceiver bondReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action)) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);

                if (device != null && bluetoothDevice != null && device.getAddress().equals(bluetoothDevice.getAddress())) {
                    int bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR);
                    int previousBondState = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR);

                    if (bondState == BluetoothDevice.BOND_BONDED) {
                        Log.d(TAG, "Bond state changed: BONDED successfully! Proceeding with connection...");

                        // Unregister receiver safely
                        try {
                            c.unregisterReceiver(this);
                        } catch (Exception e) {
                            // Receiver might already be unregistered
                        }

                        // Give One UI 1.2 seconds to settle encryption keys after pairing popup closes
                        new Handler(Looper.getMainLooper()).postDelayed(() -> executeOpenDeviceWorkflow(), 1200);

                    } else if (bondState == BluetoothDevice.BOND_NONE && previousBondState == BluetoothDevice.BOND_BONDING) {
                        Log.e(TAG, "Bonding failed or was rejected by user.");
                        try {
                            c.unregisterReceiver(this);
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    }
                }
            }
        }
    };

    @SuppressWarnings("unused")
    public BluetoothDevice getBluetoothDevice() {
        return bluetoothDevice;
    }

    public String getUuidBle() {
        return uuidBle;
    }

    public MidiDevice getMidiDevice() {
        return midiDevice;
    }

    public boolean hasActiveConnection() {
        BleMidiManager sharedManager = getSharedBleMidiManager();
        if (sharedManager != null && sharedManager.isConnected()) {
            // Single source of truth for Bluetooth MIDI (shared with the Matrix Mixer).
            return true;
        }
        UsbMidiManager usbManager = getSharedUsbMidiManager();
        if (usbManager != null && usbManager.isConnected()) {
            // USB is shared with the Matrix Mixer too.
            return true;
        }
        if (useDirectGatt && activeBluetoothGatt != null && activeGattCharacteristic != null) {
            return true;
        }
        // Legacy local session. Only report it while Android still exposes the
        // device: a closed/released Bluetooth device used to keep the toolbar
        // showing "Connected" after the WIDI was switched off.
        return midiDevice != null && midiInputPort != null && isLocalMidiDeviceStillAvailable();
    }

    /** True only when the shared BLE MIDI session (the one the Matrix Mixer uses) is up. */
    public boolean isSharedConnectionActive() {
        BleMidiManager sharedManager = getSharedBleMidiManager();
        return sharedManager != null && sharedManager.isConnected();
    }

    private boolean isLocalMidiDeviceStillAvailable() {
        if (midiDevice == null) {
            return false;
        }
        try {
            MidiManager manager = midiManager;
            if (manager == null) {
                manager = (MidiManager) c.getSystemService(Context.MIDI_SERVICE);
            }
            if (manager == null) {
                return true;
            }
            int id = midiDevice.getInfo().getId();
            MidiDeviceInfo[] devices = manager.getDevices();
            if (devices != null) {
                for (MidiDeviceInfo info : devices) {
                    if (info.getId() == id) {
                        return true;
                    }
                }
            }
            return false;
        } catch (Exception e) {
            // If the device can no longer be queried, treat it as gone.
            return false;
        }
    }

    public MidiManager getMidiManager() {
        return midiManager;
    }

    /** USB devices exposed by the shared manager (TYPE_USB only). */
    public List<UsbMidiDeviceInfo> getUsbMidiDevices() {
        UsbMidiManager manager = getSharedUsbMidiManager();
        if (manager == null) {
            return Collections.emptyList();
        }
        return manager.refreshAvailableDevices();
    }

    @SuppressWarnings("unused")
    public MidiInputPort getMidiInputPort() {
        return midiInputPort;
    }

    @SuppressWarnings("unused")
    public MidiOutputPort getMidiOutputPort() {
        return midiOutputPort;
    }

    public String getMidiDeviceName() {
        UsbMidiManager usbManager = getSharedUsbMidiManager();
        if (usbManager != null && usbManager.isConnected()) {
            String usbName = usbManager.connectedDeviceName();
            if (usbName != null && !usbName.isEmpty()) return usbName;
        }
        if (midiDeviceName != null && !midiDeviceName.isEmpty()) return midiDeviceName;
        BleMidiManager sharedManager = getSharedBleMidiManager();
        return sharedManager != null ? sharedManager.connectedDeviceName() : midiDeviceName;
    }

    public String getMidiDeviceAddress() {
        UsbMidiManager usbManager = getSharedUsbMidiManager();
        if (usbManager != null && usbManager.isConnected()) {
            String usbManufacturer = usbManager.connectedDeviceManufacturer();
            if (usbManufacturer != null && !usbManufacturer.isEmpty()) return usbManufacturer;
        }
        if (midiDeviceAddress != null && !midiDeviceAddress.isEmpty()) return midiDeviceAddress;
        BleMidiManager sharedManager = getSharedBleMidiManager();
        return sharedManager != null ? sharedManager.connectedDeviceAddress() : midiDeviceAddress;
    }

    public boolean getIncludeBluetoothMidi() {
        return includeBluetoothMidi;
    }

    public int getMidiDelay() {
        return midiDelay;
    }

    public boolean getMidiSendAuto() {
        return midiSendAuto;
    }
    public void setMidiSendAuto(boolean midiSendAuto) {
        this.midiSendAuto = midiSendAuto;
        mainActivityInterface.getPreferences().setMyPreferenceBoolean("midiSendAuto",midiSendAuto);
    }

    public void setMidiDevice(MidiDevice midiDevice) {
        this.midiDevice = midiDevice;
        if (mainActivityInterface != null) {
            mainActivityInterface.getMainHandler().post(() -> mainActivityInterface.refreshToolbarMenu());
        }
    }

    /**
     * Connect a USB MIDI device through the process wide shared manager so the
     * Matrix Mixer can use the same session. The legacy local open is kept only
     * for builds without the shared manager.
     */
    @RequiresApi(api = Build.VERSION_CODES.M)
    public void connectUsbDevice(MidiDeviceInfo deviceInfo) {
        if (deviceInfo == null) {
            return;
        }
        UsbMidiManager manager = getSharedUsbMidiManager();
        if (manager != null) {
            manager.connect(deviceInfo);
            return;
        }

        Log.w(TAG, "Shared USB MIDI manager unavailable; using the legacy local open");
        if (midiManager == null) {
            setMidiManager((MidiManager) c.getSystemService(Context.MIDI_SERVICE));
        }
        if (midiManager == null) {
            mainActivityInterface.getShowToast().doIt(c.getString(R.string.midi_error));
            return;
        }
        try {
            midiManager.openDevice(deviceInfo, device -> {
                if (device == null) {
                    return;
                }
                setMidiDevice(device);
                initializePortsAndListener(getMidiInput());
                if (readyListener != null) {
                    readyListener.onReady(device);
                }
            }, null);
        } catch (Exception e) {
            e.printStackTrace();
            mainActivityInterface.getShowToast().doIt(c.getString(R.string.midi_error));
        }
    }

    public void setMidiManager(MidiManager midiManager) {
        if (this.midiManager == midiManager) {
            return;
        }
        if (this.midiManager != null && midiDeviceCallback != null) {
            try {
                this.midiManager.unregisterDeviceCallback(midiDeviceCallback);
            } catch (Exception e) {
                Log.w(TAG, "Unable to unregister the previous MIDI device callback", e);
            }
        }
        this.midiManager = midiManager;
        if (midiManager == null) {
            return;
        }
        if (midiDeviceCallback == null) {
            midiDeviceCallback = new MidiManager.DeviceCallback() {
                @Override
                public void onDeviceRemoved(MidiDeviceInfo info) {
                    MidiDevice currentDevice = midiDevice;
                    if (currentDevice == null || info == null) {
                        return;
                    }
                    try {
                        if (currentDevice.getInfo().getId() == info.getId()) {
                            Log.i(TAG, "Active MIDI device was removed: " + midiDeviceName);
                            clearMidiSession();
                            bluetoothDevice = null;
                            if (mainActivityInterface != null) {
                                mainActivityInterface.getMainHandler().post(() -> mainActivityInterface.refreshToolbarMenu());
                                MidiFragment fragment = mainActivityInterface.getMidiFragment();
                                if (fragment != null) {
                                    mainActivityInterface.getMainHandler().post(fragment::refreshConnectionStatus);
                                }
                            }
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "Unable to verify removed MIDI device", e);
                    }
                }
            };
        }
        midiManager.registerDeviceCallback(midiDeviceCallback, new Handler(Looper.getMainLooper()));
    }

    public void setMidiInputPort(MidiInputPort midiInputPort) {
        this.midiInputPort = midiInputPort;
        if (mainActivityInterface != null) {
            mainActivityInterface.getMainHandler().post(() -> mainActivityInterface.refreshToolbarMenu());
        }
    }

    public void setMidiOutputPort(MidiOutputPort midiOutputPort) {
        this.midiOutputPort = midiOutputPort;
    }

    public void setMidiDeviceName(String midiDeviceName) {
        this.midiDeviceName = midiDeviceName;
    }

    public void setMidiDeviceAddress(String midiDeviceAddress) {
        this.midiDeviceAddress = midiDeviceAddress;
    }

    // --- BleConnectionHost: side effects used by adco.helixcompanion.midi.BleMidiBridge ---

    /** Remember the device that just connected (name/address shown by the UI). */
    @Override
    public void onBleDeviceConnected(String name, String address) {
        setMidiDeviceName(name);
        setMidiDeviceAddress(address);
        try {
            if (mainActivityInterface != null && mainActivityInterface.getPreferences() != null && address != null && !address.isEmpty()) {
                mainActivityInterface.getPreferences().setMyPreferenceString("lastUsedMidiDeviceAddress", address);
                if (name != null && !name.isEmpty()) {
                    mainActivityInterface.getPreferences().setMyPreferenceString("lastUsedMidiDeviceName", name);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /** Start the actual connection through Song View's legacy path. */
    @Override
    public void connectBleDevice(BluetoothDevice device) {
        setBluetoothDevice(device);
    }

    /** Drop the current device before a new attempt or on an explicit disconnect. */
    @Override
    public void disconnectBleDevice() {
        disconnectDevice();
    }

    public void setIncludeBluetoothMidi(boolean includeBluetoothMidi) {
        this.includeBluetoothMidi = includeBluetoothMidi;
        mainActivityInterface.getPreferences().setMyPreferenceBoolean("includeBluetoothMidi", includeBluetoothMidi);
    }

    public void setMidiDelay(int midiDelay) {
        this.midiDelay = midiDelay;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiDelay", midiDelay);
    }

    @SuppressWarnings("unused")
    String getMidiCommand(int i) {
        try {
            return midiCommands.get(i);
        } catch (Exception e) {
            return "PC";
        }
    }

    public String getNoteFromInt(int i) {
        if (i<notes.size()) {
            return notes.get(i);
        } else {
            return "";
        }
    }

    public String getReadableStringFromHex(String s) {
        // Check for shorthand MIDI
        s = checkForShortHandMIDI(s).trim();
        // This tries to get a readable version of a midi hex line
        // e.g. try to convert 0x90 0x02 0x64 into "Channel 1 Note on Note D0 Velocity 100
        // First then, we need to split the string into sections.
        String message;
        String channel = c.getString(R.string.midi_channel);
        String action = "";
        String noteon = c.getString(R.string.midi_note) + " " + c.getString(R.string.on);
        String noteoff = c.getString(R.string.midi_note) + " " + c.getString(R.string.off);
        String progchange = c.getString(R.string.midi_program);
        String contchange = c.getString(R.string.midi_controller);
        String velocity = c.getString(R.string.midi_velocity);
        String value = c.getString(R.string.midi_value);
        String sysexstart = c.getString(R.string.midi_sysex) + " " + c.getString(R.string.start);
        String sysexstop = c.getString(R.string.midi_sysex) + " " + c.getString(R.string.stop);
        String msb = "MSB";
        String lsb = "LSB";
        messageParts = new String[4];

        if (s.equals(sysexStartCode)) {
            message = sysexstart;
        } else if (s.equals(sysexStopCode)) {
            message = sysexstop;
        } else {
            String[] sections = s.trim().split(" ");
            messageParts[0] = "";
            messageParts[1] = "";
            if (sections.length >= 1 && sections[0] != null && !sections[0].isEmpty()) {
                String s0_0;
                String s0_1;
                try {
                    s0_0 = sections[0].replace("0x", "").substring(0, 1);
                    s0_1 = sections[0].replace("0x", "").substring(1);

                    // The channel is the second digit (in hex) of the first byte
                    messageParts[0] = String.valueOf((getIntFromHexString(s0_1) + 1));
                    messageParts[1] = s0_0;
                    channel = channel + " " + messageParts[0];
                    switch (s0_0) {
                        case "9":
                            action = noteon;
                            break;
                        case "8":
                            action = noteoff;
                            break;
                        case "C":
                            action = progchange;
                            break;
                        case "B":
                            action = contchange;
                            break;
                        default:
                            action = "?";
                            break;
                    }

                } catch (Exception e) {
                    action = "?";
                    messageParts[0] = "";
                    messageParts[1] = "";
                }
            }

            // Now deal with the middle byte (note or program number)
            messageParts[2] = "";
            if (sections.length >= 2 && sections[1] != null && !sections[1].isEmpty()) {
                try {
                    String s1 = sections[1].replace("0x", "").trim();
                    int v1 = getIntFromHexString(s1);
                    if (action.equals(contchange) && v1 == 32) {
                        // This is a LSB message
                        action = lsb;
                        messageParts[2] = "LSB";
                    } else if (action.equals(contchange) && v1 == 0) {
                        // This is a MSB message
                        action = msb;
                        messageParts[2] = "MSB";
                    } else if (action.equals(noteon) || action.equals(noteoff)) {
                        action = action + " " + notes.get(v1);
                        messageParts[2] = notes.get(v1);
                    } else {
                        action = action + " " + v1;
                        messageParts[2] = String.valueOf(v1);
                    }
                } catch (Exception e) {
                    action = "?";
                }
            }
            // Now deal with the last byte (velocity or value) - not present for program change
            messageParts[3] = "";
            if (sections.length >= 3 && sections[2] != null && !sections[2].isEmpty()) {
                try {
                    String s2 = sections[2].replace("0x", "").trim();
                    int v2 = getIntFromHexString(s2);
                    messageParts[3] = String.valueOf(v2);
                    if (action.startsWith(noteon) || action.startsWith(noteoff)) {
                        action = action + "\n" + velocity + " " + v2;
                    } else {
                        action = action + "\n" + value + " " + v2;
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            channel = channel.trim();
            action = action.replace("\n\n", "\n");
            message = channel + "\n" + action;
        }

        return message;
    }

    public String[] getMessageParts() {
        return messageParts;
    }

    private void tryToGetPorts() {
        if (midiDevice!=null && midiOutputPort==null) {
            mainActivityInterface.getMainHandler().post(getMidiPorts);
        }
    }
    /**
     * Byte level write. All routing lives in the single send gateway
     * (adco.helixcompanion.midi.MidiSender): it asks this instance for its
     * local transports first and falls back to the shared BLE session, so every
     * sender in the app goes through one place.
     */
    @RequiresApi(api = Build.VERSION_CODES.M)
    public boolean sendMidi(byte[] b) {
        if (b==null || b.length==0) {
            return true;
        }
        return MidiSender.send(b);
    }

    /**
     * {@link MidiSender.Fallback}: the only local transport left is direct GATT.
     * USB and Bluetooth are shared sessions, so they must be reached through the
     * gateway instead of this instance.
     */
    @Override
    public boolean prefersLocalTransport() {
        return useDirectGatt && activeGattCharacteristic != null && activeBluetoothGatt != null;
    }

    /** {@link MidiSender.Fallback}: direct GATT or local USB port, never BLE. */
    @Override
    public boolean sendLocal(byte[] b) {
        if (b==null || b.length==0) {
            return true;
        }
        // Check if we are using the Direct GATT fallback (for budget/problematic devices)
        if (useDirectGatt && activeGattCharacteristic != null && activeBluetoothGatt != null) {
            try {
                byte[] rawMidiBytes = b; // e.g., [-63, 0]

                // 1. Create the 2-byte BLE-MIDI header + timestamp overhead
                byte header = (byte) 0x80;    // Header byte: Bit 7 set, Bit 6 cleared
                byte timestamp = (byte) 0x80; // Timestamp byte: Bit 7 set, 13-bit timestamp zeroed for immediate playback

                // 2. Combine overhead with your actual MIDI message
                byte[] bleMidiPacket = new byte[rawMidiBytes.length + 2];
                bleMidiPacket[0] = header;
                bleMidiPacket[1] = timestamp;
                System.arraycopy(rawMidiBytes, 0, bleMidiPacket, 2, rawMidiBytes.length);

                // 3. Write the properly wrapped packet to the characteristic
                activeGattCharacteristic.setValue(bleMidiPacket);
                activeGattCharacteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                return activeBluetoothGatt.writeCharacteristic(activeGattCharacteristic);
            } catch (Exception e) {
                e.printStackTrace();
                return false;
            }

            // Otherwise, use the standard modern MidiManager pipeline
        } else if (midiInputPort != null) {
            try {
                midiInputPort.send(b, 0, b.length);
                return true;
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        return false;
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    public void sendMidi(int position) {
        // Send midi from the arrayList
        if (position >= 0 && position < songMidiMessages.size()) {
            // Check for shorthand
            String message = songMidiMessages.get(position);
            byte[] bytes = returnBytesFromHexText(message);
            sendMidi(bytes);
        }
    }

    public void sendSongMessages() {
        // Disabled: only Helix MIDI commands are sent.
    }
    public void sendSplitSongMIDIMessages() {
        if (splitSongMidiMessages!=null && !splitSongMidiMessages.isEmpty()) {
            for (int position = 0; position < splitSongMidiMessages.size(); position++) {
                int finalPosition = position;
                mainActivityInterface.getMainHandler().postDelayed(() -> {
                    if (splitSongMidiMessages.size()>finalPosition && splitSongMidiMessages.get(finalPosition)!=null &&
                            !splitSongMidiMessages.get(finalPosition).isEmpty()) {
                        try {
                            byte[] bytes = returnBytesFromHexText(splitSongMidiMessages.get(finalPosition));
                            sendMidi(bytes);
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    }
                }, (long) midiDelay *position);
            }
            // Now clear the array
            mainActivityInterface.getMainHandler().postDelayed(() -> {
                if (splitSongMidiMessages != null) {
                    splitSongMidiMessages.clear();
                }
            }, (long) midiDelay * splitSongMidiMessages.size());
        }
    }
    public int sendMidiHexSequence(String sequence) {
        if (sequence!=null && !sequence.isEmpty()) {
            String[] messages = sequence.split("\n");
            for (int x=0; x<messages.length; x++) {
                int finalX = x;
                mainActivityInterface.getMainHandler().postDelayed(() -> sendMidi(returnBytesFromHexText(messages[finalX])), (long) midiDelay * x);
            }
            return midiDelay * messages.length;
        } else {
            return 0;
        }
    }

    @SuppressWarnings("unused")
    public void playMidiNotes(String chordCode, String tuning, long timeBetweenNotes, int turnOffNoteTime) {
        // Tuning notes can be set as chords: 0xxxxx for a guitar 6th string

        noteOnDelta = timeBetweenNotes;
        noteOffDelta = timeBetweenNotes;

        // The chord code is the first section before _
        midiNotesOnArray = new ArrayList<>();
        midiNotesOffArray = new ArrayList<>();

        String[] chordBits = chordCode.split("_");
        String[] chordNotes;

        // Try to get a capo or transpose fret number
        int addFret = 0;
        if (chordBits.length>1) {
            String text = chordBits[1].replaceAll("\\D", "");
            if (!text.isEmpty()) {
                addFret = Integer.parseInt(text);
            }
        }
        if (midiInstrument==0 || usePianoNotes) {
            if (usePianoNotes) {
                // Add the instrument program change
                midiNotesOnArray.add(buildMidiString("PC", 0, 0, 0));
                midiNotesOffArray.add(buildMidiString("PC", 0, 0, 0));
                usePianoNotes = false;
            }
            // Piano notes are different
            chordNotes = chordBits[0].split(",");
            int transpose = 48;
            int startPos = 0;
            for (String chordNote : chordNotes) {
                // Now go through the notes array
                // If the note has no number in it, use the simple array
                if (chordNote.replaceAll("\\D", "").isEmpty()) {
                    for (int x = startPos; x < notesSimple.size(); x++) {
                        if (notesSimple.get(x).equals(chordNote)) {
                            startPos = x + 1;
                            midiNotesOnArray.add(buildMidiString("NoteOn", 0, x + transpose, 100));
                            midiNotesOffArray.add(buildMidiString("NoteOff", 0, x + transpose, 0));
                            break;
                        }
                    }
                } else {
                    midiNotesOnArray.add(buildMidiString("NoteOn", 0, notes.indexOf(chordNote), 100));
                    midiNotesOffArray.add(buildMidiString("NoteOff", 0, notes.indexOf(chordNote), 0));
                }
            }
        } else {
            chordNotes = chordBits[0].split("");
            // Add the instrument program change
            midiNotesOnArray.add(buildMidiString("PC", 0, midiInstrument, midiInstrument));
            midiNotesOffArray.add(buildMidiString("PC", 0, midiInstrument, midiInstrument));

            // Now convert these fret numbers to actual notes and add to the array
            List<String> startNotes = getStartNotes(tuning);
            for (int i = 0; i < chordNotes.length; i++) {
                if (chordNotes[i]!=null && !chordNotes[i].isEmpty() && !chordNotes[i].equals("x") &&
                startNotes!=null && startNotes.size()>i) {
                    int fretNum = Integer.parseInt(chordNotes[i]);
                    String openStringNote = startNotes.get(i);

                    int thisFret;
                    if (fretNum==0) {
                        // Don't add the fret number for open strings
                        thisFret = 0;
                    } else {
                        thisFret = fretNum + addFret - 1;
                    }

                    // Now go through the notes array the fretNum times
                    int posInNotesArray = notes.indexOf(openStringNote);
                    midiNotesOnArray.add(buildMidiString("NoteOn", 0, posInNotesArray + thisFret, 100));
                    midiNotesOffArray.add(buildMidiString("NoteOff", 0, posInNotesArray + thisFret, 0));
                }
            }
        }
        // Now we have the midi information as a string arraylist, convert the strings to the byte array
        // This was originally done via the MidiDriver / billthefarmer library
        // However this was causing crashes on 64 bit devices, so changed
        mainActivityInterface.getThreadPoolExecutor().execute(() -> {
            // Write the midi file and play it
            mainActivityInterface.getMainHandler().post(this::createMidiFile);
        });
    }

    public void setMidiInstrument(String instrument) {
        instrumentLetter = instrument;
        // Get the General Midi program for the instrument
        switch (instrument) {
            case "p":
                midiInstrument = 0;
                break;

            case "u":
            case "m":
            case "c":
                midiInstrument = 24;
                break;

            case "b":
            case "B":
                midiInstrument = 105;
                break;
            case "g":
            default:
                midiInstrument = 25;
                break;
        }
    }

    public String buildMidiString(String action, int channel, int byte2, int byte3) {
        String s = "";
        String b1 = "0x";                                 // This initialises the hex numbering convention
        String b2 = "";
        String b3 = "";
        if (byte2>=0) {
            b2 = " 0x" + String.format("%02X", byte2); // Convert numbers 0-127 to hex 2 digits
        }
        if (byte3>=0) {
            b3 = " 0x" + String.format("%02X", byte3); // Convert numbers 0-127 to hex 2 digits
        }
        String hexString = Integer.toHexString(channel).toUpperCase(Locale.ROOT);
        String bCommon = b1 + "B" + Integer.toHexString(channel).toUpperCase(Locale.ROOT);
        switch (action) {
            case "NoteOn":
            case "NO":
                b1 += "9" + hexString;
                s = b1 + b2 + b3;
                break;

            case "NoteOff":
            case "NX":
                b1 += "8" + hexString;
                s = b1 + b2 + " 0x00";
                break;

            case "PC":
                b1 += "C" + hexString;
                s = b1 + b3;
                break;

            case "CC":
                s = bCommon + b2 + b3;
                break;

            case "MSB":
                s = bCommon + " 0x00" + b3;
                break;

            case "LSB":
                s = bCommon + " 0x20" + b3;
                break;
        }
        return s;
    }

    public byte[] returnBytesFromHexText(String lineofhextext) {
        /*
        This function can be called for each line of hex text stored with the song (each line is a command)
        Split the line into an array split by spaces
        Convert each section into an integer which is added to the bytes array
        */
        // First check for shorhand
        lineofhextext = checkForShortHandMIDI(lineofhextext).trim();
        if (lineofhextext.contains("\n")) {
            // This needs to be added to the split arrays and sent later
            String[] splitline = lineofhextext.split("\n");
            for (String split:splitline) {
                split = split.trim();
                if (!split.isEmpty()) {
                    splitSongMidiMessages.add(split);
                }
            }
            // Return an empty array
            return new byte[0];
        }

        String[] hexbits = lineofhextext.split(" ");
        byte[] bytes = new byte[hexbits.length];
        int i = 0;
        for (String hb : hexbits) {
            try {
                hb = hb.replace("0x", "");
                int z = getIntFromHexString(hb);
                bytes[i] = (byte) z;

            } catch (Exception e) {
                e.printStackTrace();
            }
            i++;
        }
        return bytes;
    }

    private int getIntFromHexString(String s) {
        int i = 0;
        if (s != null && !s.isEmpty()) {
            // Check for MIDI shorthand
            s = checkForShortHandMIDI(s).trim();
            try {
                i = Integer.parseInt(s, 16);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return i;
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    public void disconnectDevice() {
        BleMidiManager sharedManager = getSharedBleMidiManager();
        if (sharedManager != null) {
            detachSharedBleReceiver();
            sharedManager.disconnect();
        }
        UsbMidiManager usbManager = getSharedUsbMidiManager();
        if (usbManager != null) {
            detachSharedUsbReceiver();
            usbManager.disconnect();
        }
        detachLocalPortReceiver();
        clearMidiSession();
        unregisterBondReceiver();
        // Keep the Bluetooth pairing. Disconnecting MIDI should not force the user
        // through Bluetooth pairing again before the next connection attempt.
        bluetoothDevice = null;
        if (mainActivityInterface != null) {
            mainActivityInterface.getMainHandler().post(() -> mainActivityInterface.refreshToolbarMenu());
        }
    }

    private void clearMidiSession() {
        synchronized (this) {
            // Invalidate callbacks from a connection attempt that was cancelled or
            // superseded, so a late open cannot restore a stale "connected" state.
            openAttemptId++;
            isOpeningDevice = false;
            if (openAttemptTimeout != null) {
                midiConnectionHandler.removeCallbacks(openAttemptTimeout);
                openAttemptTimeout = null;
            }
        }

        // 1. Close the input port if open
        if (midiInputPort != null) {
            try {
                midiInputPort.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
            midiInputPort = null;
        }

        // 2. Disconnect listener and close the output port if open
        detachLocalPortReceiver();
        if (midiOutputPort != null) {
            try {
                midiOutputPort.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
            midiOutputPort = null;
        }

        // 3. Close the MIDI devices
        if (midiDevice != null) {
            try {
                midiDevice.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
            midiDevice = null;
        }

        midiDeviceName = "";
        midiDeviceAddress = "";

        if (activeBluetoothGatt != null) {
            activeBluetoothGatt.disconnect();
            activeBluetoothGatt.close();
            activeBluetoothGatt = null;
        }
        activeGattCharacteristic = null;
        useDirectGatt = false;
    }

    public void tryDisconnectBluetoothLE() {
        // Close the transport, but preserve the system Bluetooth bond so the next
        // connection can be established without another pairing flow.
        unregisterBondReceiver();
        BleMidiManager sharedManager = getSharedBleMidiManager();
        if (sharedManager != null) {
            detachSharedBleReceiver();
            sharedManager.disconnect();
            if (sharedConnectionListenerRegistered) {
                sharedManager.removeConnectionListener(sharedBleConnectionListener);
                sharedConnectionListenerRegistered = false;
            }
        }
        // USB belongs to the shared manager and may outlive this activity (the
        // Matrix Mixer keeps using it). Only drop this instance's receiver so it
        // does not keep posting feedback after the activity is destroyed.
        detachSharedUsbReceiver();
        if (sharedUsbMidiManager != null && usbConnectionListenerRegistered) {
            sharedUsbMidiManager.removeConnectionListener(sharedUsbConnectionListener);
            usbConnectionListenerRegistered = false;
        }
        detachLocalPortReceiver();
        clearMidiSession();
        bluetoothDevice = null;
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    public void enableMidiListener() {
        // USB and Bluetooth MIDI both belong to the process wide shared managers
        // (helixcompanion). A single owner per transport avoids the "double MIDI
        // thru" that appeared when Song View also connected the local port.
        UsbMidiManager usbManager = getSharedUsbMidiManager();
        if (usbManager != null && usbManager.isConnected()) {
            attachSharedUsbReceiver(usbManager);
            return;
        }

        BleMidiManager sharedManager = getSharedBleMidiManager();
        if (sharedManager != null) {
            attachSharedBleReceiver(sharedManager);
            return;
        }

        // Last resort: no shared manager available in this build.
        if (midiDevice != null && midiOutputPort != null) {
            if (localPortReceiver == null) {
                localPortReceiver = new MidiInputReceiver(c);
                try {
                    midiOutputPort.connect(localPortReceiver);
                } catch (Exception e) {
                    e.printStackTrace();
                    localPortReceiver = null;
                }
            }
        } else {
            mainActivityInterface.getShowToast().doIt(c.getString(R.string.midi_error));
        }
    }

    /**
     * Register the feedback receiver with the shared BLE manager. Every other
     * delivery path is detached first: only one transport can feed the receiver,
     * or the same packet would be handled twice.
     */
    private void attachSharedBleReceiver(BleMidiManager manager) {
        if (manager == null) {
            return;
        }
        detachSharedUsbReceiver();
        detachLocalPortReceiver();
        if (pedalMidiReceiver == null) {
            pedalMidiReceiver = new MidiInputReceiver(c);
        }
        // CopyOnWriteArraySet: registering the same instance twice is a no-op.
        manager.addMidiReceiver(pedalMidiReceiver);
    }

    private void detachSharedBleReceiver() {
        if (sharedBleMidiManager != null && pedalMidiReceiver != null) {
            sharedBleMidiManager.removeMidiReceiver(pedalMidiReceiver);
        }
    }

    /** Register the feedback receiver with the shared USB manager. */
    private void attachSharedUsbReceiver(UsbMidiManager manager) {
        if (manager == null) {
            return;
        }
        detachSharedBleReceiver();
        detachLocalPortReceiver();
        if (pedalMidiReceiver == null) {
            pedalMidiReceiver = new MidiInputReceiver(c);
        }
        manager.addMidiReceiver(pedalMidiReceiver);
    }

    private void detachSharedUsbReceiver() {
        if (sharedUsbMidiManager != null && pedalMidiReceiver != null) {
            sharedUsbMidiManager.removeMidiReceiver(pedalMidiReceiver);
        }
    }

    private void detachLocalPortReceiver() {
        if (localPortReceiver == null) {
            return;
        }
        if (midiOutputPort != null) {
            try {
                midiOutputPort.disconnect(localPortReceiver);
            } catch (Exception e) {
                Log.w(TAG, "Unable to detach the local MIDI listener", e);
            }
        }
        localPortReceiver = null;
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    public void disableMidiListener() {
        detachSharedBleReceiver();
        detachSharedUsbReceiver();
        detachLocalPortReceiver();
    }

    public void buildSongMidiMessages() {
        if (songMidiMessages == null) {
            songMidiMessages = new ArrayList<>();
        } else {
            songMidiMessages.clear();
        }
        if (splitSongMidiMessages != null) {
            splitSongMidiMessages.clear();
        }
    }

    @SuppressWarnings("unused")
    public ArrayList<String> getSongMidiMessages() {
        return songMidiMessages;
    }

    public void removeFromSongMessages(int position) {
        songMidiMessages.remove(position);
    }

    public void addToSongMessages(int position, String command) {
        // if -1, then add to the end, else add where requested
        if (position == -1) {
            songMidiMessages.add(command);
        } else {
            songMidiMessages.add(position, command);
        }
    }

    public void updateSongMessages() {
        StringBuilder s = new StringBuilder();
        for (String message : songMidiMessages) {
            if (!message.trim().isEmpty()) {
                s.append(message).append("\n");
            }
        }
        mainActivityInterface.getSong().setMidi(s.toString().trim());
        if (!mainActivityInterface.getSong().getFilename().equals("Welcome to OpenSongApp")) {
            mainActivityInterface.getSaveSong().updateSong(mainActivityInterface.getSong(),false);
        }
    }

    public List<String> getStartNotes(String tuning) {
        List<String> startNote = new ArrayList<>();
        switch (instrumentLetter) {
            case "p":
                startNote = pianoNotesStartNotes;
                break;
            case "u":
                startNote = ukuleleStringStartNotes;
                break;
            case "c":
                startNote = cavaquinhoStringStartNotes;
                break;
            case "b":
                startNote = banjo4StringStartNotes;
                break;
            case "B":
                startNote = banjo5StringStartNotes;
                break;
            case "m":
                startNote = mandolinStringStartNotes;
                break;
            case "g":
            default:
                if (tuning.equals("standard")) {
                    startNote = guitarStringStartNotes;
                }
                break;
        }
        return startNote;
    }

    public List<String> getNotes() {
        return notes;
    }

    public void createMidiFile() {
        // Create a temporary midi file
        File midiFile = mainActivityInterface.getStorageAccess().getAppSpecificFile("Midi","","midiFile.mid");
        try (FileOutputStream fileOutputStream = new FileOutputStream(midiFile,false)){
            // Build the hex pair code
            String hexPairCode = "";

            // Append the header
            hexPairCode += midiFileHeader;

            // Get the number of bytes needed for the midi events(4 per item) + tempo(6) + notesOff(4) + file out(4)
            //int count = (midiNotesOnArray.size()*4)+ 4 + 4;

            // Now build the events
            String timeHex;
            int countTime = 0;
            StringBuilder stringBuilder = new StringBuilder();
            for (String onCommand:midiNotesOnArray) {
                onCommand = onCommand.replace("0x","");
                if (onCommand.length()==5) {
                    // Control change
                    timeHex = "00 ";
                } else {
                    if (countTime>0) {
                        timeHex = "40 ";
                    } else {
                        timeHex = "00 ";
                    }
                    countTime ++;
                }
                stringBuilder.append(timeHex).append(onCommand).append(" ");
            }
            String events = stringBuilder.toString();
            String tempoHex = getTempoByteString(120);

            int numEvents = (events+tempoHex+allOff+midiFileTrackOut).split(" ").length;
            String countHex = String.format("%02X", (0xFF & numEvents)) + " ";

            hexPairCode += midiFileTrackHeader + countHex;
            hexPairCode += tempoHex;
            hexPairCode += stringBuilder.toString();

            // Add a final all off
            hexPairCode += allOff;

            // Add the track out
            hexPairCode += midiFileTrackOut;

            // Write the bytes
            fileOutputStream.write(returnBytesFromHexText(hexPairCode.trim()));

        } catch (Exception e) {
            e.printStackTrace();
        }

        if (midiMediaPlayer!=null) {
            if (midiMediaPlayer.isPlaying()) {
                midiMediaPlayer.stop();
            }
            midiMediaPlayer.reset();
            midiMediaPlayer.release();
            midiMediaPlayer = null;
        }

        midiMediaPlayer = new MediaPlayer();

        midiMediaPlayer.setOnCompletionListener(mp -> {
            if (midiMediaPlayer!=null) {
                if (midiMediaPlayer.isPlaying()) {
                    midiMediaPlayer.stop();
                }
                midiMediaPlayer.reset();
                midiMediaPlayer.release();
                midiMediaPlayer = null;
            }
        });
        midiMediaPlayer.setOnPreparedListener(mp -> midiMediaPlayer.start());
        Uri uri = Uri.fromFile(midiFile);
        try {
            midiMediaPlayer.setDataSource(c,uri);
        } catch (Exception e) {
            e.printStackTrace();
        }
        midiMediaPlayer.prepareAsync();
    }

    public String getTempoByteString(int bpm) {
        // bpm = beats per minute
        // For midi tempo, we need to convert to microseconds per quarter note
        // 120 bpm =  in 1 minute        = 120 quarter notes
        //            in 60 secs         = 120 quarter notes
        //            in 60/120 secs     = 1 quarter note
        //            in (60/120)*100000 = 1 quarter note
        int mspqn = (int) ((60f/(float)bpm) * 1000000);
        String hexVal = String.format("%06X", mspqn);
        String pair1 = hexVal.substring(0,2);
        String pair2 = hexVal.substring(2,4);
        String pair3 = hexVal.substring(4,6);
        // 00 at start for timestamp 0, FF 51 03 is tempo identifier hex code
        hexVal = "00 FF 51 03 " + pair1+" "+pair2+" "+pair3+" ";
        return hexVal;
    }

    @SuppressWarnings("unused")
    public String getTimeSigByteString(String timeSig) {
        /*
        FF 58 04 nn dd cc bb Time Signature
        The time signature is expressed as four numbers.
        nn and dd represent the numerator and denominator of the time signature as it would be notated.
        The denominator is a negative power of two: 2 represents a quarter-note, 3 represents an eighth-note, etc.
        The cc parameter expresses the number of MIDI clocks in a metronome click.
        The bb parameter expresses the number of notated 32nd-notes in a MIDI quarter-note (24 MIDI clocks).
        This was added because there are already multiple programs which allow a user to specify that what MIDI
        thinks of as a quarter-note (24 clocks) is to be notated as, or related to in terms of, something else.

        Therefore, the complete event for 6/8 time, where the metronome clicks every three eighth-notes,
        but there are 24 clocks per quarter-note, 72 to the bar, would be (in hex):
        FF 58 04 06 03 24 08

        That is, 6/8 time (8 is 2 to the 3rd power, so this is 06 03),
        36 MIDI clocks per dotted-quarter (24 hex!),
        and eight notated 32nd-notes per quarter-note.
         */

        // 00 at start for timestamp 0, FF 58 04 is time sig identifier hex code
        String timeSigHex = "00 FF 58 04 ";

        // Get the numerator and denominator
        String[] sigBits = timeSig.split("/");
        int numerator = Integer.parseInt(sigBits[0]);
        timeSigHex += String.format("%02X", numerator)+" ";

        int denominator = Integer.parseInt(sigBits[1]);
        int fixeddenominator;
        switch (denominator) {
            case 2:
            case 4:
            case 8:
            case 16:
                fixeddenominator = denominator;
                break;
            default:
                fixeddenominator = 4;
                break;
        }

        int power = (int)(Math.log(fixeddenominator)/Math.log(2));
        timeSigHex += String.format("%02X", power)+" ";

        // Add midi clock info
        timeSigHex += "24 08 ";
        return timeSigHex;
    }

    @SuppressWarnings("unused")
    public String getMidiFileHeader() {
        return midiFileHeader;
    }

    @SuppressWarnings("unused")
    public String getMidiFileTrackHeader() {
        return midiFileTrackHeader;
    }

    @SuppressWarnings("unused")
    public String getMidiFileTrackOut() {
        return midiFileTrackOut;
    }

    @SuppressWarnings("unused")
    public String getAllOff() {
        return allOff;
    }

    public String checkForShortHandMIDI(String textToCheck) {
        return shortHandMidi.convertShorthandToMIDI(textToCheck);
    }

    public String getSysexStartCode() {
        return sysexStartCode;
    }

    public String getSysexStopCode() {
        return sysexStopCode;
    }

    public void setMidiInputChannelPedal (int midiInputChannelPedal) {
        this.midiInputChannelPedal = midiInputChannelPedal;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiInputChannelPedal",midiInputChannelPedal);
    }
    public int getMidiInputChannelPedal() {
        return midiInputChannelPedal;
    }
    public void setMidiInputChannelSong (int midiInputChannelSong) {
        this.midiInputChannelSong = midiInputChannelSong;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiInputChannelSong",midiInputChannelSong);
    }
    public int getMidiInputChannelSong() {
        return midiInputChannelSong;
    }


    public void setMidiOutputChannel (int midiOutputChannel) {
        this.midiOutputChannel = midiOutputChannel;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiOutputChannel",midiOutputChannel);
    }
    public int getMidiOutputChannel() {
        return midiOutputChannel;
    }

    public void setMidiInput(boolean midiInput) {
        this.midiInput = midiInput;
        mainActivityInterface.getPreferences().setMyPreferenceBoolean("midiInput",midiInput);
    }
    public boolean getMidiInput() {
        return midiInput;
    }

    public void setMidiInputAutoscroll(boolean midiInputAutoscroll) {
        this.midiInputAutoscroll = midiInputAutoscroll;
        mainActivityInterface.getPreferences().setMyPreferenceBoolean("midiInputAutoscroll",midiInputAutoscroll);
    }
    public boolean getMidiInputAutoscroll() {
        return midiInputAutoscroll;
    }

    public void setMidiInputMetronome(boolean midiInputMetronome) {
        this.midiInputMetronome = midiInputMetronome;
        mainActivityInterface.getPreferences().setMyPreferenceBoolean("midiInputMetronome",midiInputMetronome);
    }
    public boolean getMidiInputMetronome() {
        return midiInputMetronome;
    }

    public void setMidiInputPad(boolean midiInputPad) {
        this.midiInputPad = midiInputPad;
        mainActivityInterface.getPreferences().setMyPreferenceBoolean("midiInputPad",midiInputPad);
    }
    public boolean getMidiInputPad() {
        return midiInputPad;
    }

    public BluetoothManager getBluetoothManager() {
        return bluetoothManager;
    }

    @SuppressWarnings("unused")
    private boolean isAirTurn(BluetoothDevice device) {
        boolean isAirTurn = false;
        if (device!=null) {
            String deviceName = device.getName();
            if (deviceName != null) {
                isAirTurn = deviceName.toLowerCase().contains("airturn");
            }
        }
        return isAirTurn;
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    public boolean checkAndConnectActiveGattMidi() {
        if (hasActiveConnection()) {
            return true;
        }
        if (activity != null) {
            Object obj = activity.getSystemService(Context.BLUETOOTH_SERVICE);
            if (obj != null) {
                bluetoothManager = (BluetoothManager) obj;
            }
        }
        if (bluetoothManager != null) {
            try {
                List<BluetoothDevice> connectedDevices = bluetoothManager.getConnectedDevices(BluetoothProfile.GATT);
                if (connectedDevices != null && !connectedDevices.isEmpty()) {
                    for (BluetoothDevice device : connectedDevices) {
                        if (isBleMidiDevice(device)) {
                            Log.d(TAG, "checkAndConnectActiveGattMidi: Found active connected GATT device: " + device.getName() + " (" + device.getAddress() + ")");
                            setMidiDeviceName(device.getName());
                            setMidiDeviceAddress(device.getAddress());
                            setBluetoothDevice(device);
                            // setBluetoothDevice now opens the shared manager session,
                            // so this counts as the connection attempt for this pass.
                            return true;
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return false;
    }

    public boolean isBleMidiDevice(BluetoothDevice device) {
        if (device == null) return false;
        String name = device.getName();
        if (name != null && (name.toLowerCase(Locale.ROOT).contains("widi") || name.toLowerCase(Locale.ROOT).contains("midi"))) {
            return true;
        }
        ParcelUuid[] uuids = device.getUuids();
        if (uuids != null) {
            for (ParcelUuid uuid : uuids) {
                if (uuid.toString().equalsIgnoreCase(uuidBle)) {
                    return true;
                }
            }
        }
        String lastAddress = mainActivityInterface != null && mainActivityInterface.getPreferences() != null ?
                mainActivityInterface.getPreferences().getMyPreferenceString("lastUsedMidiDeviceAddress", "") : "";
        if (!lastAddress.isEmpty() && device.getAddress().equalsIgnoreCase(lastAddress)) {
            return true;
        }
        return false;
    }

    // Scan for already connected Bluetooth MIDI devices
    @RequiresApi(api = Build.VERSION_CODES.M)
    public void setupBluetoothManager() {
        if (checkAndConnectActiveGattMidi()) {
            return;
        }
        BleMidiManager sharedManager = getSharedBleMidiManager();
        if (sharedManager != null && sharedManager.isConnected()) {
            return;
        }
        // USB is a shared transport too: do not start a second session.
        UsbMidiManager usbManager = getSharedUsbMidiManager();
        if (usbManager != null && usbManager.isConnected()) {
            return;
        }

        Log.d(TAG,"disconnecting MIDI devices");
        if (activity != null) {
            Object obj = activity.getSystemService(Context.BLUETOOTH_SERVICE);
            if (obj!=null) {
                bluetoothManager = (BluetoothManager) obj;
            } else {
                bluetoothManager = null;
            }
        }

        boolean autoConnectLast = mainActivityInterface != null && mainActivityInterface.getPreferences() != null &&
                mainActivityInterface.getPreferences().getMyPreferenceBoolean("midiAutoConnectLast", true);
        String lastAddress = (autoConnectLast && mainActivityInterface != null && mainActivityInterface.getPreferences() != null) ?
                mainActivityInterface.getPreferences().getMyPreferenceString("lastUsedMidiDeviceAddress", "") : "";

        if (bluetoothManager != null) {
            BluetoothAdapter adapter = bluetoothManager.getAdapter();
            if (adapter != null && adapter.isEnabled()) {
                if (autoConnectLast && lastAddress != null && !lastAddress.isEmpty() && BluetoothAdapter.checkBluetoothAddress(lastAddress)) {
                    try {
                        BluetoothDevice device = adapter.getRemoteDevice(lastAddress);
                        if (device != null) {
                            Log.d(TAG, "Auto-reconnecting to last used BLE MIDI device: " + lastAddress);
                            setBluetoothDevice(device);
                            return;
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to auto-reconnect to last device: " + lastAddress, e);
                    }
                }

                List<BluetoothDevice> candidateDevices = new ArrayList<>();
                try {
                    List<BluetoothDevice> connected = bluetoothManager.getConnectedDevices(BluetoothProfile.GATT);
                    if (connected != null) candidateDevices.addAll(connected);
                } catch (Exception e) {
                    e.printStackTrace();
                }

                if (autoConnectLast && !lastAddress.isEmpty()) {
                    try {
                        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                        if (bonded != null) {
                            for (BluetoothDevice dev : bonded) {
                                if (dev.getAddress().equalsIgnoreCase(lastAddress)) {
                                    if (!candidateDevices.contains(dev)) {
                                        candidateDevices.add(0, dev);
                                    }
                                } else if (!candidateDevices.contains(dev)) {
                                    candidateDevices.add(dev);
                                }
                            }
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }

                if (midiManager == null) {
                    setMidiManager((MidiManager) c.getSystemService(Context.MIDI_SERVICE));
                }

                if (!candidateDevices.isEmpty() && midiManager != null) {
                    for (BluetoothDevice device : candidateDevices) {
                        if (autoConnectLast && !lastAddress.isEmpty() && device.getAddress().equalsIgnoreCase(lastAddress)) {
                            if (midiDevice == null) {
                                setBluetoothDevice(device);
                                break;
                            }
                        } else {
                            ParcelUuid[] uuids = device.getUuids();
                            if (uuids != null) {
                                for (ParcelUuid uuid : uuids) {
                                    if (uuid.toString().equalsIgnoreCase(uuidBle) && !isAirTurn(device)) {
                                        if (midiDevice == null) {
                                            setBluetoothDevice(device);
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Prevent overlapping open requests, while allowing cancelled attempts to retry.
    private boolean isOpeningDevice = false;
    private int openAttemptId = 0;
    private Runnable openAttemptTimeout;
    private final Handler midiConnectionHandler = new Handler(Looper.getMainLooper());

    private final Runnable getMidiPorts = new Runnable() {
        @Override
        public void run() {
            try {
                MidiDeviceInfo deviceInfo = midiDevice.getInfo();
                if (deviceInfo != null && deviceInfo.getPorts() != null) {
                    for (MidiDeviceInfo.PortInfo pi : deviceInfo.getPorts()) {
                        if (pi.getType() == MidiDeviceInfo.PortInfo.TYPE_INPUT && midiInputPort == null) {
                            setMidiInputPort(midiDevice.openInputPort(pi.getPortNumber()));
                            Log.d(TAG, "Successfully bound MIDI Input Port: " + midiInputPort+"  "+pi.getPortNumber());
                        } else if (pi.getType() == MidiDeviceInfo.PortInfo.TYPE_OUTPUT && midiOutputPort == null) {
                            setMidiOutputPort(midiDevice.openOutputPort(pi.getPortNumber()));
                            Log.d(TAG, "Successfully bound MIDI Output Port: " + pi.getPortNumber());
                        } else {
                            Log.d(TAG,"Couldn't set MIDI port");
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    };

    @RequiresApi(api = Build.VERSION_CODES.M)
    public void initializePortsAndListener(boolean enableListener) {
        if (midiDevice == null) {
            Log.e(TAG, "Cannot initialize ports: midiDevice is null");
            return;
        }

        // Optional 400ms buffer if needed for BLE stack exposure
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                MidiDeviceInfo deviceInfo = midiDevice.getInfo();
                if (deviceInfo != null && deviceInfo.getPorts() != null) {
                    for (MidiDeviceInfo.PortInfo pi : deviceInfo.getPorts()) {
                        if (pi.getType() == MidiDeviceInfo.PortInfo.TYPE_INPUT && midiInputPort == null) {
                            setMidiInputPort(midiDevice.openInputPort(pi.getPortNumber()));
                            Log.d(TAG, "Successfully bound MIDI Input Port: " + pi.getPortNumber());
                        } else if (pi.getType() == MidiDeviceInfo.PortInfo.TYPE_OUTPUT && midiOutputPort == null) {
                            setMidiOutputPort(midiDevice.openOutputPort(pi.getPortNumber()));
                            if (enableListener) {
                                enableMidiListener();
                            }
                            Log.d(TAG, "Successfully bound MIDI Output Port: " + pi.getPortNumber());
                        } else {
                            Log.d(TAG,"Couldn't set MIDI port");
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }, 400);
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    public void openBleMidiDevice(android.bluetooth.BluetoothDevice bluetoothDevice) {
        if (bluetoothDevice == null) {
            Log.e(TAG, "BluetoothDevice is null, cannot open MIDI.");
            return;
        }

        // Guard against simultaneous open attempts
        final int attemptId;
        synchronized (this) {
            if (isOpeningDevice) {
                Log.w(TAG, "Open operation already in progress. Ignoring duplicate request for: " + bluetoothDevice.getAddress());
                return;
            }
            isOpeningDevice = true;
            attemptId = ++openAttemptId;
        }

        // 1. Force cleanup of any lingering previous connections before opening fresh
        if (midiDevice != null) {
            try {
                midiDevice.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
            midiDevice = null;
        }
        setMidiInputPort(null);
        setMidiOutputPort(null);

        setMidiManager((MidiManager) c.getSystemService(Context.MIDI_SERVICE));
        if (midiManager == null) {
            Log.e(TAG, "MidiManager not available on this device.");
            synchronized (this) {
                if (attemptId == openAttemptId) {
                    isOpeningDevice = false;
                }
            }
            return;
        }

        Log.d(TAG, "Opening Bluetooth MIDI device via MidiManager for: " + bluetoothDevice.getAddress());

        openAttemptTimeout = () -> {
            synchronized (Midi.this) {
                if (attemptId == openAttemptId && isOpeningDevice) {
                    Log.w(TAG, "Timed out waiting for Bluetooth MIDI device open callback.");
                    isOpeningDevice = false;
                    openAttemptId++;
                    openAttemptTimeout = null;
                }
            }
        };
        midiConnectionHandler.postDelayed(openAttemptTimeout, 15000);

        try {
            midiManager.openBluetoothDevice(bluetoothDevice, openedDevice -> {
            synchronized (Midi.this) {
                if (attemptId != openAttemptId || !isOpeningDevice) {
                    if (openedDevice != null) {
                        try {
                            openedDevice.close();
                        } catch (Exception e) {
                            Log.w(TAG, "Unable to close a stale MIDI device callback", e);
                        }
                    }
                    return;
                }
                isOpeningDevice = false;
                if (openAttemptTimeout != null) {
                    midiConnectionHandler.removeCallbacks(openAttemptTimeout);
                    openAttemptTimeout = null;
                }
            }

            if (openedDevice == null) {
                Log.e(TAG, "Failed to open Bluetooth MIDI device (returned null proxy).");
                return;
            }

            setMidiDevice(openedDevice);
            Log.d(TAG, "Device opened successfully via MidiManager!");

            // 2. Extended delay (800ms) to bypass One UI post-bond socket stabilization lag
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    if (midiInputPort == null) {
                        setMidiInputPort(openedDevice.openInputPort(0));
                    }
                    if (midiOutputPort == null) {
                        setMidiOutputPort(openedDevice.openOutputPort(0));
                    }

                    if (midiInputPort != null && midiOutputPort != null) {
                        Log.d(TAG, "Successfully bound MIDI Input & Output Ports!");
                        enableMidiListener();

                        // NOTIFY UI THAT EVERYTHING IS READY
                        if (readyListener != null) {
                            readyListener.onReady(openedDevice);
                        }
                    } else {
                        Log.e(TAG, "Failed to bind one or more MIDI ports. Input: " + midiInputPort + ", Output: " + midiOutputPort);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }, 800);
            }, new Handler(Looper.getMainLooper()));
        } catch (Exception e) {
            synchronized (this) {
                if (attemptId == openAttemptId) {
                    isOpeningDevice = false;
                    if (openAttemptTimeout != null) {
                        midiConnectionHandler.removeCallbacks(openAttemptTimeout);
                        openAttemptTimeout = null;
                    }
                }
            }
            Log.e(TAG, "Unable to start Bluetooth MIDI open request", e);
        }
    }

    // The MIDI metronome stuff
    public void setUpMidiTickTock() {
        // Build the MIDI hex strings for the tick-tock
        midiClickTickMessageOn = buildMidiString("NoteOn",midiClickTrackChannel,midiClickTrackTick,midiClickTrackTickVolume);
        midiClickTickMessageOff = buildMidiString("NoteOff",midiClickTrackChannel,midiClickTrackTick,0);
        midiClickTockMessageOn = buildMidiString("NoteOn",midiClickTrackChannel,midiClickTrackTock,midiClickTrackTockVolume);
        midiClickTockMessageOff = buildMidiString("NoteOff",midiClickTrackChannel,midiClickTrackTock,0);
    }
    public String getMidiClickTickMessageOn() {
        return midiClickTickMessageOn;
    }
    public String getMidiClickTockMessageOn() {
        return midiClickTockMessageOn;
    }
    public void setMidiClickTrackChannel(int midiClickTrackChannel) {
        this.midiClickTrackChannel = midiClickTrackChannel;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiClickTrackChannel",midiClickTrackChannel);
        setUpMidiTickTock();
    }
    public void setMidiClickTrackTick(int midiClickTrackTick) {
        this.midiClickTrackTick = midiClickTrackTick;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiClickTrackTick",midiClickTrackTick);
        setUpMidiTickTock();
    }
    public void setMidiClickTrackTock(int midiClickTrackTock) {
        this.midiClickTrackTock = midiClickTrackTock;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiClickTrackTock",midiClickTrackTock);
        setUpMidiTickTock();
    }
    public void setMidiClickTrackTickVolume(int midiClickTrackTickVolume) {
        this.midiClickTrackTickVolume = midiClickTrackTickVolume;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiClickTrackTickVolume",midiClickTrackTickVolume);
        setUpMidiTickTock();
    }
    public void setMidiClickTrackTockVolume(int midiClickTrackTockVolume) {
        this.midiClickTrackTockVolume = midiClickTrackTockVolume;
        mainActivityInterface.getPreferences().setMyPreferenceInt("midiClickTrackTockVolume",midiClickTrackTockVolume);
        setUpMidiTickTock();
    }
    public int getMidiClickTrackChannel() {
        setUpMidiTickTock();
        return midiClickTrackChannel;
    }
    public int getMidiClickTrackTick() {
        setUpMidiTickTock();
        return midiClickTrackTick;
    }
    public int getMidiClickTrackTock() {
        setUpMidiTickTock();
        return midiClickTrackTock;
    }
    public int getMidiClickTrackTickVolume() {
        setUpMidiTickTock();
        return midiClickTrackTickVolume;
    }
    public int getMidiClickTrackTockVolume() {
        setUpMidiTickTock();
        return midiClickTrackTockVolume;
    }

    @SuppressWarnings("unused")
    public void sendMidiTick() {
        if (midiDevice!=null) {
            sendMidiHexSequence(midiClickTickMessageOn + "\n" + midiClickTockMessageOff);
        }
    }
    @SuppressWarnings("unused")
    public void sendMidiTock() {
        if (midiDevice!=null) {
            sendMidiHexSequence(midiClickTockMessageOn + "\n" + midiClickTickMessageOff);
        }
    }

    public void connectToLastDevice() {
        if (hasActiveConnection()) {
            mainActivityInterface.getShowToast().doIt("Already connected to MIDI device.");
            return;
        }

        String lastAddress = mainActivityInterface.getPreferences().getMyPreferenceString("lastUsedMidiDeviceAddress", "");
        String lastName = mainActivityInterface.getPreferences().getMyPreferenceString("lastUsedMidiDeviceName", "");

        if (lastAddress.isEmpty()) {
            mainActivityInterface.getShowToast().doIt("No last MIDI device found.");
            return;
        }

        mainActivityInterface.getShowToast().doIt("Connecting to " + (lastName.isEmpty() ? lastAddress : lastName) + "...");

        if (bluetoothManager != null && bluetoothManager.getAdapter() != null) {
            BluetoothAdapter adapter = bluetoothManager.getAdapter();
            Set<BluetoothDevice> bondedDevices = adapter.getBondedDevices();
            boolean found = false;
            if (bondedDevices != null) {
                for (BluetoothDevice device : bondedDevices) {
                    if (device.getAddress().equalsIgnoreCase(lastAddress)) {
                        found = true;
                        setBluetoothDevice(device);
                        break;
                    }
                }
            }

            if (!found) {
                try {
                    BluetoothDevice device = adapter.getRemoteDevice(lastAddress);
                    if (device != null) {
                        setBluetoothDevice(device);
                        found = true;
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }

            if (!found) {
                mainActivityInterface.getShowToast().doIt("Last MIDI device not found in bonded devices.");
            }
        } else {
            mainActivityInterface.getShowToast().doIt("Bluetooth adapter not available.");
        }
    }

}
