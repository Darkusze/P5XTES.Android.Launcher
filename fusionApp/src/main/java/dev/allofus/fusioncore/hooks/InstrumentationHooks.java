package dev.allofus.fusioncore.hooks;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.util.Log;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;


import dev.allofus.fusioncore.BuildConfig;
import dev.allofus.fusioncore.StubActivity;

/** Intent wrapping and orientation support for dynamically loaded activities. */
public class InstrumentationHooks {

    private static final String TAG = "InstrumentationHooks";

    public static final String EXTRA_IS_DYNAMIC_ACTIVITY = "fusioncore.is_dynamic_activity";
    public static final String EXTRA_ORIGINAL_INTENT = "fusioncore.original_intent";
    public static final String EXTRA_TARGET_ORIENTATION = "fusioncore.target_orientation";
    public static final String EXTRA_FUSION_CONFIG = "fusioncore.config";

    static void applyTargetOrientation(Activity activity) {
        try {
            Intent intent = activity.getIntent();
            if (intent == null) {
                return;
            }
            int orientation = readTargetOrientation(intent);
            if (orientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                return;
            }
            activity.setRequestedOrientation(orientation);
            Log.i(TAG, "Applied target orientation " + orientation
                    + " to " + activity.getClass().getName());
        } catch (Exception e) {
            Log.e(TAG, "Failed to apply target orientation", e);
        }
    }

    /**
     * Restores the target orientation if the game (Unity) changed it after we applied it.
     * Only calls setRequestedOrientation when the current value differs, so it is cheap to run periodically.
     */
    static void enforceTargetOrientation(Activity activity) {
        try {
            Intent intent = activity.getIntent();
            if (intent == null) {
                return;
            }
            int desired = readTargetOrientation(intent);
            if (desired == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                return;
            }
            int current = activity.getRequestedOrientation();
            if (current != desired) {
                activity.setRequestedOrientation(desired);
                Log.i(TAG, "Orientation was changed to " + current + "; restored " + desired
                        + " on " + activity.getClass().getName());
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to enforce target orientation", e);
        }
    }

    /**
     * Fullscreen window settings for the hosted Unity activity, applied before its onCreate builds
     * the player view.
     * <p>
     * On devices with a display cutout (Samsung One UI, e.g. Galaxy A53) the default cutout mode lets
     * the system inset the window while Unity keeps rendering at the real display resolution, so the
     * first landscape frame appears zoomed and cropped in a corner. SHORT_EDGES aligns the window with
     * the real metrics; decorFitsSystemWindows(false) keeps the Unity surface edge to edge, matching
     * the "render outside safe area" metadata already declared by the launcher.
     */
    static void applyHostWindow(Activity activity) {
        try {
            Window window = activity.getWindow();
            if (window == null) return;
            WindowManager.LayoutParams attributes = window.getAttributes();
            // Fill the display: the hosted Unity surface must never inherit a compatibility
            // container size from Android's aspect-ratio/density scaling.
            attributes.width = ViewGroup.LayoutParams.MATCH_PARENT;
            attributes.height = ViewGroup.LayoutParams.MATCH_PARENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                attributes.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            window.setAttributes(attributes);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to configure the hosted window", e);
        }
    }

    private static int readTargetOrientation(Intent intent) {
        int orientation = intent.getIntExtra(EXTRA_TARGET_ORIENTATION,
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (orientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            return orientation;
        }
        Intent original = resolveOriginalIntent(intent);
        if (original != null) {
            return original.getIntExtra(EXTRA_TARGET_ORIENTATION,
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
        return ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    }

    static Intent resolveOriginalIntent(Intent currentIntent) {
        try {
            // The game loader delegates dev.allofus.fusioncore.* to the host loader, so it can resolve both.
            ClassLoader loader = GameRuntime.getGameClassLoader();
            if (loader == null) loader = InstrumentationHooks.class.getClassLoader();
            currentIntent.setExtrasClassLoader(loader);

            Intent originalIntent = currentIntent.getParcelableExtra(EXTRA_ORIGINAL_INTENT);

            if (originalIntent != null && originalIntent.getComponent() != null) {
                Log.d(TAG, "Resolved original intent for " + originalIntent.getComponent().getClassName());
                return originalIntent;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error resolving original intent", e);
        }
        return null;
    }

    static Intent getInjectedIntent(Intent intent) {
        Intent newIntent = new Intent(intent);
        newIntent.putExtra(EXTRA_IS_DYNAMIC_ACTIVITY, true);
        newIntent.putExtra(EXTRA_ORIGINAL_INTENT, intent);
        newIntent.setComponent(new ComponentName(BuildConfig.APPLICATION_ID, StubActivity.class.getName()));
        return newIntent;
    }

    static boolean isDynamicIntent(Intent intent) {
        if (intent == null) return false;

        return intent.getBooleanExtra(EXTRA_IS_DYNAMIC_ACTIVITY, false);
    }
}
