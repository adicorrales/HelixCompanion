package adco.helixsongview.midi;

import android.content.Context;
import android.os.Bundle;
import android.text.Html;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import adco.helixsongview.R;
import adco.helixsongview.customviews.BottomSheetCommon;
import adco.helixsongview.customviews.MyMaterialButton;
import adco.helixsongview.databinding.BottomSheetMidiBoardBinding;
import adco.helixsongview.interfaces.MainActivityInterface;
import com.google.android.material.slider.Slider;

import java.util.ArrayList;

public class MidiBoardBottomSheet extends BottomSheetCommon {

    private MainActivityInterface mainActivityInterface;
    private BottomSheetMidiBoardBinding myView;
    private final String TAG = "MidiBoardBottomSheet";
    private int boardNum = 1, colorActive=-1, colorInactive=-1, whichButtonToEdit=-1, whichSliderToEdit=-1;
    private String boardTitle = "";
    private ArrayList<MyMaterialButton> boardButtonView = new ArrayList<>();
    private ArrayList<String> boardButtonName, boardButtonMIDI, boardSliderName;
    private ArrayList<Integer> boardSliderChannel, boardSliderCC, boardSliderVal, boardSliderDisplay;
    private String string_midi_board, string_midi_board_website, string_title;

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        mainActivityInterface = (MainActivityInterface) context;
        getValues(context);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        myView = BottomSheetMidiBoardBinding.inflate(inflater,container,false);
        myView.dialogHeading.setText(string_midi_board);
        myView.dialogHeading.setWebHelp(mainActivityInterface,string_midi_board_website);
        myView.dialogHeading.setClose(this);

        // Decide which midi board we are viewing and set up the views
        setupViews(mainActivityInterface.getPreferences().getMyPreferenceInt("midiBoard",1));

        // Set the listeners
        setupListeners();

        return myView.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        view.post(() -> {
            setupViews(mainActivityInterface.getPreferences().getMyPreferenceInt("midiBoard", 1));
            if (myView != null) {
                myView.getRoot().requestLayout();
                myView.getRoot().invalidate();
            }
        });
    }

    private void getValues(Context c) {
        if (c!=null) {
            string_midi_board = c.getString(R.string.midi_board);
            string_midi_board_website = c.getString(R.string.website_midi_board);
            string_title = c.getString(R.string.title);
            colorActive = mainActivityInterface.getPalette().secondary;
            colorInactive = mainActivityInterface.getPalette().primaryVariant;
        }
    }

    private void setupViews(int boardNum) {
        this.boardNum = boardNum;
        boardTitle = mainActivityInterface.getPreferences().getMyPreferenceString("midiBoard"+boardNum+"Title",string_title+" "+boardNum);

        myView.boardTitle.setText(boardTitle);
        // Adjust the board number switch colours at the top
        myView.boardPage1.setBackgroundColor(boardNum==1 ? colorActive:colorInactive);
        myView.boardPage2.setBackgroundColor(boardNum==2 ? colorActive:colorInactive);
        myView.boardPage3.setBackgroundColor(boardNum==3 ? colorActive:colorInactive);

        // Now get the button names and MIDI codes
        boardButtonView = new ArrayList<>();
        boardButtonName = new ArrayList<>();
        boardButtonMIDI = new ArrayList<>();
        boardButtonName.add("");
        boardButtonMIDI.add("");
        boardButtonView.add(null);
        boardButtonView.add(myView.boardButton1);
        boardButtonView.add(myView.boardButton2);
        boardButtonView.add(myView.boardButton3);
        boardButtonView.add(myView.boardButton4);
        boardButtonView.add(myView.boardButton5);
        boardButtonView.add(myView.boardButton6);
        boardButtonView.add(myView.boardButton7);
        boardButtonView.add(myView.boardButton8);
        for (int x=1; x<=8; x++) {
            boardButtonName.add(mainActivityInterface.getPreferences().getMyPreferenceString("midiBoard"+boardNum+"Button"+x+"Name",String.valueOf(x)));
            boardButtonMIDI.add(mainActivityInterface.getPreferences().getMyPreferenceString("midiBoard"+boardNum+"Button"+x+"MIDI",""));
            setUpButton(x);
        }

        // Now get the sliders
        boardSliderName = new ArrayList<>();
        boardSliderChannel = new ArrayList<>();
        boardSliderCC = new ArrayList<>();
        boardSliderVal = new ArrayList<>();
        boardSliderDisplay = new ArrayList<>();
        boardSliderName.add("");
        boardSliderChannel.add(1);
        boardSliderCC.add(0);
        boardSliderVal.add(0);
        boardSliderDisplay.add(MidiValueDisplay.MODE_MIDI);
        for (int y=1; y<=4; y++) {
            boardSliderName.add(mainActivityInterface.getPreferences().getMyPreferenceString("midiBoard"+boardNum+"Slider"+y+"Name",""));
            boardSliderChannel.add(mainActivityInterface.getPreferences().getMyPreferenceInt("midiBoard"+boardNum+"Slider"+y+"Channel",1));
            boardSliderCC.add(mainActivityInterface.getPreferences().getMyPreferenceInt("midiBoard"+boardNum+"Slider"+y+"CC",0));
            boardSliderVal.add(mainActivityInterface.getPreferences().getMyPreferenceInt("midiBoard"+boardNum+"Slider"+y+"Value",0));
            boardSliderDisplay.add(MidiValueDisplay.sanitiseMode(mainActivityInterface.getPreferences().getMyPreferenceInt("midiBoard"+boardNum+"Slider"+y+"Display",MidiValueDisplay.MODE_MIDI)));
        }
        myView.boardSlider1.initialiseSliderValues(boardSliderName.get(1),boardSliderChannel.get(1),boardSliderCC.get(1),boardSliderVal.get(1),boardSliderDisplay.get(1));
        myView.boardSlider2.initialiseSliderValues(boardSliderName.get(2),boardSliderChannel.get(2),boardSliderCC.get(2),boardSliderVal.get(2),boardSliderDisplay.get(2));
        myView.boardSlider3.initialiseSliderValues(boardSliderName.get(3),boardSliderChannel.get(3),boardSliderCC.get(3),boardSliderVal.get(3),boardSliderDisplay.get(3));
        myView.boardSlider4.initialiseSliderValues(boardSliderName.get(4),boardSliderChannel.get(4),boardSliderCC.get(4),boardSliderVal.get(4),boardSliderDisplay.get(4));
    }

    @SuppressWarnings("deprecation")
    private void setUpButton(int whichButton) {
        String name = boardButtonName.get(whichButton);
        String midi = boardButtonMIDI.get(whichButton);
        String text = "";
        if (name!=null && !name.trim().isEmpty()) {
            text += "<h3>" + name.trim() + "</h3>";
        }
        if (midi!=null && !midi.trim().isEmpty()) {
            text += "<p>" + midi.trim() + "</p>";
        }
        boardButtonView.get(whichButton).setText(Html.fromHtml(text));
        boardButtonView.get(whichButton).setOnClickListener(view -> {
            Log.d(TAG,"Short press button:"+whichButton+"  midi:"+midi);
            whichButtonToEdit = whichButton;
            mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midi));
        });
        boardButtonView.get(whichButton).setOnLongClickListener(view -> {
            Log.d(TAG,"Long press button:"+whichButton+"  midi:"+midi);
            whichButtonToEdit = whichButton;
            MidiShortHandBottomSheet midiShortHandBottomSheet = new MidiShortHandBottomSheet(null,MidiBoardBottomSheet.this,"MidiBoardBottomSheet",name,midi);
            midiShortHandBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiShortHandBottomSheet");
            return true;
        });
    }

    private void setupListeners() {
        myView.boardPage1.setOnClickListener(view -> {
            mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard",1);
            setupViews(1);
        });
        myView.boardPage2.setOnClickListener(view -> {
            mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard",2);
            setupViews(2);
        });
        myView.boardPage3.setOnClickListener(view -> {
            mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard",3);
            setupViews(3);
        });
        myView.boardSlider1.getSliderValues().setOnClickListener(view -> {
            String midiCode = myView.boardSlider1.getMidiCode();
            mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
        });
        myView.boardSlider2.getSliderValues().setOnClickListener(view -> {
            String midiCode = myView.boardSlider2.getMidiCode();
            mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
        });
        myView.boardSlider3.getSliderValues().setOnClickListener(view -> {
            String midiCode = myView.boardSlider2.getMidiCode();
            mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
        });
        myView.boardSlider4.getSliderValues().setOnClickListener(view -> {
            String midiCode = myView.boardSlider3.getMidiCode();
            mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
        });
        myView.boardSlider1.setOnLongClickListener(view -> {
            Log.d(TAG,"edit board"+boardNum+"Slider1");
            whichSliderToEdit = 1;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.this,boardSliderName.get(1),boardSliderChannel.get(1),boardSliderCC.get(1),boardSliderDisplay.get(1));
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
            return true;
        });
        myView.boardSlider2.setOnLongClickListener(view -> {
            Log.d(TAG,"edit board"+boardNum+"Slider2");
            whichSliderToEdit = 2;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.this,boardSliderName.get(2),boardSliderChannel.get(2),boardSliderCC.get(2),boardSliderDisplay.get(2));
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
            return true;
        });
        myView.boardSlider3.setOnLongClickListener(view -> {
            Log.d(TAG,"edit board"+boardNum+"Slider3");
            whichSliderToEdit = 3;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.
                    this,boardSliderName.get(3),boardSliderChannel.get(3),boardSliderCC.get(3),boardSliderDisplay.get(3));
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
            return true;
        });
        myView.boardSlider4.setOnLongClickListener(view -> {
            Log.d(TAG,"edit board"+boardNum+"Slider4");
            whichSliderToEdit = 4;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.
                    this,boardSliderName.get(4),boardSliderChannel.get(4),boardSliderCC.get(4),boardSliderDisplay.get(4));
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
            return true;
        });

        myView.boardSlider1.addOnChangeListener((slider, value, fromUser) -> myView.boardSlider1.updateSliderVal((int)value));
        myView.boardSlider1.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {}

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                String midiCode = myView.boardSlider1.getMidiCode();
                int value = myView.boardSlider1.getSliderVal();
                boardSliderVal.set(1,value);
                mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard"+boardNum+"Slider1Value",value);
                mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
            }
        });
        myView.boardSlider2.addOnChangeListener((slider, value, fromUser) -> myView.boardSlider2.updateSliderVal((int)value));
        myView.boardSlider2.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {}

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                String midiCode = myView.boardSlider2.getMidiCode();
                int value = myView.boardSlider2.getSliderVal();
                boardSliderVal.set(2,value);
                mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard"+boardNum+"Slider2Value",value);
                mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
            }
        });
        myView.boardSlider3.addOnChangeListener((slider, value, fromUser) -> myView.boardSlider3.updateSliderVal((int)value));
        myView.boardSlider3.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {}

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                String midiCode = myView.boardSlider3.getMidiCode();
                int value = myView.boardSlider3.getSliderVal();
                boardSliderVal.set(3,value);
                mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard"+boardNum+"Slider3Value",value);
                mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
            }
        });
        myView.boardSlider4.addOnChangeListener((slider, value, fromUser) -> myView.boardSlider4.updateSliderVal((int)value));
        myView.boardSlider4.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {}

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                String midiCode = myView.boardSlider4.getMidiCode();
                int value = myView.boardSlider4.getSliderVal();
                boardSliderVal.set(4,value);
                mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard"+boardNum+"Slider4Value",value);
                mainActivityInterface.getMidi().sendMidiHexSequence(mainActivityInterface.getMidi().checkForShortHandMIDI(midiCode));
            }
        });
        myView.boardTitle.setOnClickListener(view -> {
            whichSliderToEdit = -1;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.this,boardTitle,-1,-1);
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
        });
        myView.boardTitle.setOnLongClickListener(view -> {
            whichSliderToEdit = -1;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.this,boardTitle,-1,-1);
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
            return true;
        });
        myView.boardTitle.setOnLongClickListener(view -> {
            whichSliderToEdit = -1;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.this,boardTitle,-1,-1);
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
            return true;
        });
        myView.boardTitle.setOnLongClickListener(view -> {
            whichSliderToEdit = -1;
            MidiControllerBottomSheet midiControllerBottomSheet = new MidiControllerBottomSheet(MidiBoardBottomSheet.this,boardTitle,-1,-1);
            midiControllerBottomSheet.show(mainActivityInterface.getMyFragmentManager(),"MidiControllerBottomSheet");
            return true;
        });

    }

    @SuppressWarnings("deprecation")
    public void addCommand(String buttonName, String newCommand) {
        // We know the button as we clicked on it!
        if (whichButtonToEdit!=-1) {
            mainActivityInterface.getPreferences().setMyPreferenceString("midiBoard"+boardNum+"Button"+whichButtonToEdit+"MIDI",newCommand);
            mainActivityInterface.getPreferences().setMyPreferenceString("midiBoard"+boardNum+"Button"+whichButtonToEdit+"Name",buttonName);
            String text = "";
            if (buttonName!=null && !buttonName.trim().isEmpty()) {
                text += "<h3>" + buttonName.trim() + "</h3>";
            }
            if (newCommand!=null && !newCommand.trim().isEmpty()) {
                text += "<p>" + newCommand.trim() + "</p>";
            }
            boardButtonView.get(whichButtonToEdit).setText(Html.fromHtml(text));
            whichButtonToEdit = -1;
        }
        // Update the board buttons
        setupViews(boardNum);

        Log.d(TAG,"newCommand:"+newCommand);
    }

    public void editTitle(String boardTitle) {
        this.boardTitle = boardTitle;
        mainActivityInterface.getPreferences().setMyPreferenceString("midiBoard"+boardNum+"Title",boardTitle);
        myView.boardTitle.setText(boardTitle);
    }

    public void editSlider(String sliderName, String midiChannel, String controllerNumber, int displayMode) {
        if (whichSliderToEdit==1 || whichSliderToEdit==2 || whichSliderToEdit==3 || whichSliderToEdit==4) {
            // Set the new name
            sliderName = sliderName.trim();
            mainActivityInterface.getPreferences().setMyPreferenceString("midiBoard" + boardNum + "Slider" + whichSliderToEdit + "Name", sliderName);
            boardSliderName.set(whichSliderToEdit,sliderName);

            // Get the channel
            midiChannel = midiChannel.replaceAll("\\D","");
            int channel = 1;
            if (!midiChannel.isEmpty()) {
                channel = Integer.parseInt(midiChannel);
            }

            // Get the controller
            controllerNumber = controllerNumber.replaceAll("\\D","");
            int controller = 0;
            if (!controllerNumber.isEmpty()) {
                controller = Integer.parseInt(controllerNumber);
            }

            mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard" + boardNum + "Slider" + whichSliderToEdit + "Channel", channel);
            boardSliderChannel.set(whichSliderToEdit,channel);
            mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard" + boardNum + "Slider" + whichSliderToEdit + "CC", controller);
            boardSliderCC.set(whichSliderToEdit,controller);

            // Get the value display mode (MIDI / percentage / dB)
            displayMode = MidiValueDisplay.sanitiseMode(displayMode);
            mainActivityInterface.getPreferences().setMyPreferenceInt("midiBoard" + boardNum + "Slider" + whichSliderToEdit + "Display", displayMode);
            boardSliderDisplay.set(whichSliderToEdit,displayMode);

            if (whichSliderToEdit==1) {
                myView.boardSlider1.initialiseSliderValues(sliderName,channel,controller,myView.boardSlider1.getSliderVal(),displayMode);
            } else if (whichSliderToEdit==2) {
                myView.boardSlider2.initialiseSliderValues(sliderName,channel,controller,myView.boardSlider2.getSliderVal(),displayMode);
            } else if (whichSliderToEdit==3) {
                myView.boardSlider3.initialiseSliderValues(sliderName,channel,controller,myView.boardSlider3.getSliderVal(),displayMode);
            } else if (whichSliderToEdit==4) {
                myView.boardSlider4.initialiseSliderValues(sliderName,channel,controller,myView.boardSlider4.getSliderVal(),displayMode);
            }
            whichSliderToEdit = -1;
        }
    }
}
