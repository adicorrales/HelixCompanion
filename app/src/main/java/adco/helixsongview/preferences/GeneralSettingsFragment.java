package adco.helixsongview.preferences;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import adco.helixsongview.R;
import adco.helixsongview.databinding.SettingsGeneralBinding;
import adco.helixsongview.interfaces.MainActivityInterface;

public class GeneralSettingsFragment extends Fragment {

    private SettingsGeneralBinding myView;
    private MainActivityInterface mainActivityInterface;

    @Override
    public void onAttach(@NonNull Context context) {
        mainActivityInterface = (MainActivityInterface) context;
        super.onAttach(context);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mainActivityInterface != null) {
            mainActivityInterface.updateToolbar(getString(R.string.general));
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        myView = SettingsGeneralBinding.inflate(inflater, container, false);
        return myView.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (mainActivityInterface != null && mainActivityInterface.getPalette() != null) {
            myView.getRoot().setBackgroundColor(mainActivityInterface.getPalette().background);
        }

        boolean autoSave = mainActivityInterface.getPreferences().getMyPreferenceBoolean("autoSaveSets", false);
        myView.autoSaveSetsSwitch.setChecked(autoSave);

        myView.autoSaveSetsSwitch.getSwitch().setOnCheckedChangeListener((buttonView, isChecked) -> {
            mainActivityInterface.getPreferences().setMyPreferenceBoolean("autoSaveSets", isChecked);
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        myView = null;
    }
}
