package adco.helixsongview.customviews;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import adco.helixsongview.R;
import adco.helixsongview.interfaces.MainActivityInterface;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.shape.CornerFamily;
import com.google.android.material.shape.MaterialShapeDrawable;

public abstract class BottomSheetCommon extends BottomSheetDialogFragment {

    /**
     * Override this to provide your manual day/night mode.
     * Return true for dark mode, false for light mode.
     */

    protected boolean dark = true;
    private MainActivityInterface mainActivityInterface;
    private final Handler systemBarHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingSystemBarHide;
    @SuppressWarnings("FieldCanBeLocal")
    private final String PREF_NAME="theme_choice", DARK="dark";

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        mainActivityInterface = (MainActivityInterface) getContext();
        if (getContext() != null) {
            dark = getContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .getBoolean(DARK, false);
        }
        int themeRes = dark
                ? R.style.MyManualBottomSheetTheme_Dark
                : R.style.MyManualBottomSheetTheme_Light;

        BottomSheetDialog dialog = new BottomSheetDialog(requireContext(), themeRes);
        if (dialog.getWindow() != null) {
            WindowCompat.setDecorFitsSystemWindows(dialog.getWindow(), false);
        }
        applySystemBarVisibility(dialog.getWindow());

        dialog.setOnShowListener(dialog1 -> {
            BottomSheetDialog d = (BottomSheetDialog) dialog1;
            if (d.getWindow() != null) {
                // Keep the sheet glued to the bottom edge even when the content
                // fills most of the window height.
                d.getWindow().setGravity(Gravity.BOTTOM);
                d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                WindowCompat.setDecorFitsSystemWindows(d.getWindow(), false);
                applySystemBarVisibility(d.getWindow());
                scheduleSystemBarHide(d.getWindow());

                // Rotation can re-show the dialog window's own system bars.
                // Re-apply the app's immersive state whenever the insets change.
                ViewCompat.setOnApplyWindowInsetsListener(d.getWindow().getDecorView(),
                        (v, insets) -> {
                            if (insets.isVisible(WindowInsetsCompat.Type.systemBars())) {
                                applySystemBarVisibility(d.getWindow());
                                scheduleSystemBarHide(d.getWindow());
                            }
                            return insets;
                        });
            }
            FrameLayout bottomSheet = d.findViewById(com.google.android.material.R.id.design_bottom_sheet);

            if (bottomSheet != null && getContext()!=null) {

                // Create a rounded MaterialShapeDrawable
                float radius = getResources().getDimension(R.dimen.bottom_sheet_corner)*2;

                MaterialShapeDrawable shapeDrawable = new MaterialShapeDrawable();
                shapeDrawable.setShapeAppearanceModel(
                        shapeDrawable.getShapeAppearanceModel()
                                .toBuilder()
                                .setTopLeftCorner(CornerFamily.ROUNDED, radius)
                                .setTopRightCorner(CornerFamily.ROUNDED, radius)
                                .build()
                );

                // Set fill color to match the theme
                //shapeDrawable.setFillColor(ColorStateList.valueOf(mainActivityInterface.getPalette().primaryVariant));
                shapeDrawable.setFillColor(new ColorStateList(
                        new int[][]{new int[0]},
                        new int[]{mainActivityInterface.getPalette().primaryVariant}
                ));

                // Apply it
                //ViewCompat.setBackground(bottomSheet, shapeDrawable);
                bottomSheet.setBackground(shapeDrawable);

                BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
                int screenWidth = getResources().getDisplayMetrics().widthPixels;
                behavior.setMaxWidth(screenWidth);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setDraggable(false);
                behavior.setFitToContents(true);

                float maxHeightFraction = getMaxHeightFraction();
                if (maxHeightFraction > 0f) {
                    int screenHeight = getResources().getDisplayMetrics().heightPixels;
                    behavior.setMaxHeight((int) (screenHeight * maxHeightFraction));
                }

                ViewGroup.LayoutParams params = bottomSheet.getLayoutParams();
                if (params != null) {
                    params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    bottomSheet.setLayoutParams(params);
                }
                bottomSheet.requestLayout();
                bottomSheet.invalidate();
            }
        });
        return dialog;
    }

    /**
     * Optional maximum height for the expanded sheet, as a fraction of the
     * display height. Return a value <= 0 to keep the platform default.
     */
    protected float getMaxHeightFraction() {
        return -1f;
    }

    /**
     * The dialog has its own window. Always hide its system bars so a second
     * navigation bar is never drawn over the sheet content.
     */
    private void applySystemBarVisibility(Window window) {
        if (window == null) {
            return;
        }
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        controller.hide(WindowInsetsCompat.Type.systemBars());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        // Some Samsung/One UI builds ignore the compat hide until the legacy
        // immersive flags are also set on the dialog window.
        @SuppressWarnings("deprecation")
        int uiOptions = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        window.getDecorView().setSystemUiVisibility(uiOptions);
    }

    private void scheduleSystemBarHide(Window window) {
        if (window == null) {
            return;
        }
        if (pendingSystemBarHide != null) {
            systemBarHandler.removeCallbacks(pendingSystemBarHide);
        }
        pendingSystemBarHide = () -> applySystemBarVisibility(window);
        systemBarHandler.postDelayed(pendingSystemBarHide, 300L);
    }

}