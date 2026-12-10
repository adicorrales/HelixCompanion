package adco.helixsongview.midi;

import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;

import adco.helixsongview.R;
import adco.helixsongview.customviews.BottomSheetCommon;
import adco.helixsongview.customviews.ExposedDropDownArrayAdapter;
import adco.helixsongview.databinding.BottomSheetMidiSliderSettingsBinding;
import adco.helixsongview.interfaces.MainActivityInterface;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import java.util.ArrayList;

public class MidiControllerBottomSheet extends BottomSheetCommon {

    // This bottom sheet allows the user to select the MIDI controller to assign to the MIDI board slider

    private BottomSheetMidiSliderSettingsBinding myView;
    private MainActivityInterface mainActivityInterface;
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final String TAG = "MidiControllerBottomS";

    private String title, string_title, string_midi_board_website;
    private int channel, controller, displayMode = MidiValueDisplay.MODE_MIDI;
    private boolean justTitle = false;
    private ArrayList<String> displayModeLabels;

    private final BottomSheetDialogFragment bottomSheetDialogFragment;

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        mainActivityInterface = (MainActivityInterface) context;
        getValues(context);
    }

    // Default contructor for fragment called if there is an issue or badly called
    @SuppressWarnings("unused")
    MidiControllerBottomSheet() {
        this.bottomSheetDialogFragment = null;
        try {
            dismiss();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    MidiControllerBottomSheet(BottomSheetDialogFragment bottomSheetDialogFragment, String title, int channel, int controller) {
        this(bottomSheetDialogFragment, title, channel, controller, MidiValueDisplay.MODE_MIDI);
    }

    MidiControllerBottomSheet(BottomSheetDialogFragment bottomSheetDialogFragment, String title, int channel, int controller, int displayMode) {
        this.bottomSheetDialogFragment = bottomSheetDialogFragment;
        this.displayMode = MidiValueDisplay.sanitiseMode(displayMode);
        Log.d(TAG,"bottomSheetDialogFragment:"+bottomSheetDialogFragment);
        Log.d(TAG,"channel:"+channel);
        Log.d(TAG,"controller:"+controller);
        justTitle = channel == -1 && controller == -1;
        if (title == null) {
            title = "";
        }
        if (channel<1 || channel>16) {
            channel = 1;
        }
        if (controller < 0) {
            controller = 0;
        }
        this.title = title;
        this.channel = channel;
        this.controller = controller;
        Log.d(TAG,"channel:"+channel);
        Log.d(TAG,"controller:"+controller);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        getValues(getContext());
        myView = BottomSheetMidiSliderSettingsBinding.inflate(inflater, container, false);
        myView.dialogHeading.setText(string_title);
        myView.dialogHeading.setWebHelp(mainActivityInterface, string_midi_board_website);
        myView.dialogHeading.setClose(this);

        // Set up dropdownvalues
        setupDropdowns();

        // Set up the title, channel, controller and value display (if they exist)
        myView.midiName.setText(title);
        myView.midiChannel.setText(String.valueOf(channel));
        myView.midiController.setText(String.valueOf(controller));
        if (displayModeLabels!=null && displayMode >=0 && displayMode < displayModeLabels.size()) {
            myView.midiValueDisplay.setText(displayModeLabels.get(displayMode));
        }

        // The save button
        myView.doSave.setOnClickListener(view -> doSave());
        return myView.getRoot();
    }

    private void getValues(Context c) {
        if (c != null) {
            if (justTitle) {
                string_title = c.getString(R.string.midi_board) + " " + c.getString(R.string.title);
            } else {
                string_title = c.getString(R.string.midi_controller);
            }
            string_midi_board_website = c.getString(R.string.website_midi_board);
        }
    }

    private void setupDropdowns() {
        myView.midiController.setVisibility(justTitle ? View.GONE:View.VISIBLE);
        myView.midiChannel.setVisibility(justTitle ? View.GONE:View.VISIBLE);
        myView.midiValueDisplay.setVisibility(justTitle ? View.GONE:View.VISIBLE);

        ArrayList<String> midiChannels = new ArrayList<>();
        ArrayList<String> midiControllers = new ArrayList<>();
        for (int x=1; x<=16; x++) {
            midiChannels.add(String.valueOf(x));
        }
        for (int x=0; x<=127; x++) {
            midiControllers.add(String.valueOf(x));
        }
        if (getContext()!=null) {
            ExposedDropDownArrayAdapter channelAdapter = new ExposedDropDownArrayAdapter(getContext(), myView.midiChannel, R.layout.view_exposed_dropdown_item, midiChannels);
            myView.midiChannel.setAdapter(channelAdapter);
            ExposedDropDownArrayAdapter controllerAdapter = new ExposedDropDownArrayAdapter(getContext(), myView.midiController, R.layout.view_exposed_dropdown_item, midiControllers);
            myView.midiController.setAdapter(controllerAdapter);

            // The order of these labels matches the MidiValueDisplay.MODE_* constants
            displayModeLabels = new ArrayList<>();
            displayModeLabels.add(getString(R.string.midi));
            displayModeLabels.add(getString(R.string.percentage));
            displayModeLabels.add(getString(R.string.decibel));
            ExposedDropDownArrayAdapter displayAdapter = new ExposedDropDownArrayAdapter(getContext(), myView.midiValueDisplay, R.layout.view_exposed_dropdown_item, displayModeLabels);
            myView.midiValueDisplay.setAdapter(displayAdapter);
        }
    }

    private void doSave() {
        if (bottomSheetDialogFragment!=null) {
            if (justTitle) {
                ((MidiBoardBottomSheet) bottomSheetDialogFragment).editTitle(myView.midiName.getText().toString());
            } else {
                int selectedDisplayMode = displayModeLabels != null
                        ? displayModeLabels.indexOf(myView.midiValueDisplay.getText().toString())
                        : -1;
                if (selectedDisplayMode < 0) {
                    selectedDisplayMode = MidiValueDisplay.MODE_MIDI;
                }
                ((MidiBoardBottomSheet) bottomSheetDialogFragment).editSlider(myView.midiName.getText().toString(),
                        myView.midiChannel.getText().toString(),
                        myView.midiController.getText().toString(),
                        selectedDisplayMode);
            }
            dismiss();
        }
    }
}
