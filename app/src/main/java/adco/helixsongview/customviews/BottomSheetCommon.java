package adco.helixsongview.customviews;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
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
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import adco.helixsongview.R;
import adco.helixsongview.interfaces.MainActivityInterface;
import adco.helixsongview.screensetup.WindowFlags;

import com.google.android.gms.cast.Cast;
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
            applyForcedImmersive(true);
            if (d.getWindow() != null) {
                // Keep the sheet glued to the bottom edge even when the content
                // fills most of the window height.
                d.getWindow().setGravity(Gravity.BOTTOM);
                // Full-screen dialog window: the sheet itself is still
                // bottom-anchored by the behavior, but the window now covers
                // the activity's navigation-bar area too. With WRAP_CONTENT
                // height the activity's gray bar could reappear after rotation.
                d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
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

            if (bottomSheet != null) {
                // Force the dialog window to be truly full-screen. Some devices
                // keep the window at the sheet's measured height, which leaves
                // the window itself top-aligned and the Activity visible below.
                Runnable forceFullScreen = () -> {
                    if (d.getWindow() != null) {
                        d.getWindow().setGravity(Gravity.BOTTOM);
                        d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT);
                    }
                    applySheetSize(bottomSheet);
                };
                bottomSheet.post(forceFullScreen);
                bottomSheet.postDelayed(forceFullScreen, 150L);

                // A rotation also changes the sheet layout. This is a second,
                // independent trigger in case the dialog window's insets are
                // not refreshed on that device.
                bottomSheet.addOnLayoutChangeListener(
                        (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                            if (d.getWindow() != null) {
                                int screenHeight = getResources().getDisplayMetrics().heightPixels;
                                int windowHeight = d.getWindow().getDecorView().getHeight();
                                if (windowHeight < screenHeight - 2) {
                                    d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT);
                                }
                            }
                            applySheetSize(bottomSheet);

                            WindowInsetsCompat current = ViewCompat.getRootWindowInsets(v);
                            if (current != null &&
                                    current.isVisible(WindowInsetsCompat.Type.systemBars())) {
                                applySystemBarVisibility(d.getWindow());
                                scheduleSystemBarHide(d.getWindow());
                            }
                        });
            }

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
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setDraggable(false);
                behavior.setFitToContents(true);

                float maxHeightFraction = getMaxHeightFraction();
                if (maxHeightFraction > 0f) {
                    int screenHeight = getResources().getDisplayMetrics().heightPixels;
                    behavior.setMaxHeight((int) (screenHeight * maxHeightFraction));
                }

                applySheetSize(bottomSheet);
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
     * Sheet width as a fraction of the screen. The sheet is centered
     * horizontally when narrower than the screen.
     */
    protected float getWidthFraction() {
        return 0.75f;
    }

    /**
     * The dialog has its own window. Always hide its system bars so a second
     * navigation bar is never drawn over the sheet content.
     */
    private void applySystemBarVisibility(Window window) {
        applyImmersiveToWindow(window);

        // The navigation bar may belong to the Activity window rather than the
        // dialog window (especially after rotation). Hide it there as well.
        if (getActivity() != null) {
            applyImmersiveToWindow(getActivity().getWindow());
        }
    }

    private void applyImmersiveToWindow(Window window) {
        if (window == null) {
            return;
        }
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        controller.hide(WindowInsetsCompat.Type.systemBars());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        // Some Samsung/One UI builds ignore the compat hide until the legacy
        // immersive flags are also set.
        @SuppressWarnings("deprecation")
        int uiOptions = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        window.getDecorView().setSystemUiVisibility(uiOptions);
    }

    /**
     * Applies the sheet width/height and horizontal centering. Limiting only
     * the max width left the sheet glued to the left edge; the explicit
     * CENTER_HORIZONTAL gravity keeps it centered.
     */
    private void applySheetSize(FrameLayout bottomSheet) {
        if (bottomSheet == null) {
            return;
        }
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int desiredWidth = Math.round(screenWidth * getWidthFraction());
        float heightFraction = getMaxHeightFraction();
        int desiredHeight = heightFraction > 0f
                ? Math.round(screenHeight * heightFraction)
                : -1;

        ViewGroup.LayoutParams rawLayoutParams = bottomSheet.getLayoutParams();
        if (rawLayoutParams instanceof CoordinatorLayout.LayoutParams) {
            CoordinatorLayout.LayoutParams lp =
                    (CoordinatorLayout.LayoutParams) rawLayoutParams;
            boolean changed = false;
            if (Math.abs(lp.width - desiredWidth) > 2) {
                lp.width = desiredWidth;
                changed = true;
            }
            if (desiredHeight > 0 && Math.abs(lp.height - desiredHeight) > 2) {
                lp.height = desiredHeight;
                changed = true;
            }
            if (lp.gravity != Gravity.CENTER_HORIZONTAL) {
                lp.gravity = Gravity.CENTER_HORIZONTAL;
                changed = true;
            }
            if (changed) {
                bottomSheet.setLayoutParams(lp);
            }
        }

        BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
        behavior.setMaxWidth(desiredWidth);
        if (desiredHeight > 0) {
            behavior.setMaxHeight(desiredHeight);
        }
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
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

    private void applyForcedImmersive(boolean force) {
        if (mainActivityInterface == null) {
            return;
        }
        WindowFlags flags = mainActivityInterface.getWindowFlags();
        if (flags != null) {
            flags.setForceHideSystemBars(force);
            flags.hideOrShowSystemBars();
        }
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        applyForcedImmersive(false);
        super.onDismiss(dialog);
    }

}