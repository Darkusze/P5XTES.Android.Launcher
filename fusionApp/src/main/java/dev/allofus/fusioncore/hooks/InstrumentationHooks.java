package dev.allofus.fusioncore.hooks;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.util.Log;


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

    /**
     * Wraps a game activity intent inside a host stub intent without copying game-classloader
     * extras into the outer Bundle (prevents BadParcelableException if system/OEM hooks inspect
     * the outer Intent on Android 12 / Realme UI) and without propagating task-clearing flags onto
     * SecondaryStubActivity.
     */
    static Intent getInjectedIntent(Intent intent) {
        return getInjectedIntent(intent, StubActivity.class);
    }

    static Intent getInjectedIntent(Intent intent, Class<?> stubActivityClass) {
        Intent newIntent = new Intent();
        newIntent.setComponent(new ComponentName(BuildConfig.APPLICATION_ID, stubActivityClass.getName()));
        if (intent != null) {
            int flags = intent.getFlags();
            if (stubActivityClass != StubActivity.class) {
                flags &= ~(Intent.FLAG_ACTIVITY_CLEAR_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            } else {
                flags &= ~Intent.FLAG_ACTIVITY_CLEAR_TASK;
            }
            newIntent.setFlags(flags);
            newIntent.putExtra(EXTRA_ORIGINAL_INTENT, new Intent(intent));
        }
        newIntent.putExtra(EXTRA_IS_DYNAMIC_ACTIVITY, true);
        return newIntent;
    }

    static boolean isDynamicIntent(Intent intent) {
        if (intent == null) return false;

        return intent.getBooleanExtra(EXTRA_IS_DYNAMIC_ACTIVITY, false);
    }
}
