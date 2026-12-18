package dev.allofus.fusioncore.tools;

import android.app.Application;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.DatabaseErrorHandler;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.os.Build;
import android.util.Log;
import android.view.Display;


import org.jetbrains.annotations.Nullable;

import java.io.File;

public class CustomContextWrapper extends ContextWrapper {
    Context fusionContext;
    Context gameContext;
    private final Context applicationContext;

    public static CustomContextWrapper create(Context gameContext, Context fusionContext) {
        return create(gameContext, fusionContext, dev.allofus.fusioncore.hooks.GameRuntime.getGameApplication());
    }

    public static CustomContextWrapper create(Context gameContext, Context fusionContext, Application application) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new Api31ContextWrapper(gameContext, fusionContext, application);
        }
        return new CustomContextWrapper(gameContext, fusionContext, application);
    }

    public CustomContextWrapper(Context gameContext, Context fusionContext) {
        this(gameContext, fusionContext, dev.allofus.fusioncore.hooks.GameRuntime.getGameApplication());
    }

    public CustomContextWrapper(Context gameContext, Context fusionContext, Application application) {
        super(gameContext);
        this.gameContext = gameContext;
        this.fusionContext = fusionContext;
        if (application != null) {
            this.applicationContext = application;
        } else {
            Application fusionApplication = (Application) fusionContext.getApplicationContext();
            GameApplication gameApplication = new GameApplication(fusionApplication);
            gameApplication.attach(create(gameContext, fusionApplication, gameApplication));
            this.applicationContext = gameApplication;
        }
        this.getApplicationInfo().dataDir = Utilities.getExternalFusionCoreDirectory(gameContext.getPackageName(), "PersistentData").getAbsolutePath();
        // this prevents the game from resolving its own libraries
        // that way we can override them properly with our own versions
        this.getApplicationInfo().nativeLibraryDir = "";
    }

    public Context getOriginalActivity() {
        return fusionContext;
    }

//    @Override
//    public Resources getResources() {
//        return this.appContext.getResources();
//    }


//    @Override
//    public ApplicationInfo getApplicationInfo() {
//        return super.getApplicationInfo();
//    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return this.fusionContext.getSharedPreferences(name, mode);
    }

    public boolean deleteSharedPreferences(String name) {
        return this.fusionContext.deleteSharedPreferences(name);
    }

    public boolean moveSharedPreferencesFrom(Context sourceContext, String name) {
        return this.fusionContext.moveSharedPreferencesFrom(sourceContext, name);
    }

    @Override
    public File getDatabasePath(String name) {
        return fusionContext.getDatabasePath(name);
    }

    @Override
    public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory) {
        return fusionContext.openOrCreateDatabase(name, mode, factory);
    }

    @Override
    public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory,
                                               DatabaseErrorHandler errorHandler) {
        return fusionContext.openOrCreateDatabase(name, mode, factory, errorHandler);
    }

    @Override public boolean deleteDatabase(String name) { return fusionContext.deleteDatabase(name); }
    @Override public String[] databaseList() { return fusionContext.databaseList(); }
    @Override public boolean moveDatabaseFrom(Context source, String name) {
        return fusionContext.moveDatabaseFrom(source, name);
    }

    @Override
    public File getFilesDir() {
        return this.fusionContext.getFilesDir();
    }

    @Override
    public File getNoBackupFilesDir() {
        return this.fusionContext.getNoBackupFilesDir();
    }

    @Override
    public File getDir(String name, int mode) {
        return this.fusionContext.getDir(name, mode);
    }

    @Override
    public File getCodeCacheDir() {
        return this.fusionContext.getCodeCacheDir();
    }

    @Override
    public File getCacheDir() {
        return this.fusionContext.getCacheDir();
    }

    @Nullable
    @Override
    public File getExternalCacheDir() {
        return this.fusionContext.getExternalCacheDir();
    }


    @Override
    public File[] getExternalCacheDirs() {
        return this.fusionContext.getExternalCacheDirs();
    }

    @Override
    public File getExternalFilesDir(String type) {
        if (type == null) {
            return Utilities.getExternalFusionCoreDirectory(gameContext.getPackageName(), "PersistentData");
        }
        return new File(Utilities.getExternalFusionCoreDirectory(gameContext.getPackageName(), "PersistentData"), type);
    }

    @Override
    @SuppressWarnings("deprecation")
    public Display getDisplay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return this.fusionContext.getDisplay();
        }
        // Before Android 11 the framework itself calls getDisplay() on the activity (PhoneWindow.generateDecor ->
        // DecorContext) and fails with "display must not be null" if we return null, so the game could not start on
        // Android 10. WindowManager.getDefaultDisplay() is available on every version.
        try {
            android.view.WindowManager windowManager =
                    (android.view.WindowManager) this.fusionContext.getSystemService(Context.WINDOW_SERVICE);
            if (windowManager != null && windowManager.getDefaultDisplay() != null) {
                return windowManager.getDefaultDisplay();
            }
        } catch (Exception e) {
            Log.w("CustomContextWrapper", "WindowManager display lookup failed", e);
        }
        android.hardware.display.DisplayManager displayManager =
                (android.hardware.display.DisplayManager) this.fusionContext.getSystemService(Context.DISPLAY_SERVICE);
        return displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
    }

    @Override
    public File getDataDir() {
        return this.fusionContext.getDataDir();
    }

    @Override
    @androidx.annotation.NonNull
    public String getOpPackageName() {
        return this.fusionContext.getPackageName();
    }

    /** Overrides hidden Context.getBasePackageName() used by ViewRootImpl for WindowManager.LayoutParams. */
    @SuppressWarnings("unused")
    public String getBasePackageName() {
        return this.fusionContext.getPackageName();
    }

    @Override
    public Object getSystemService(String name) {
        return this.fusionContext.getSystemService(name);
    }

    @Override
    public Context getBaseContext() {
        return super.getBaseContext();
    }

    @Override
    public Context getApplicationContext() {
        return applicationContext;
    }

    @Override
    public File getObbDir() {
        Log.i("f", "2");
        return null;
//        return this.appContext.getObbDir();
    }

    @Override
    public File[] getObbDirs() {
        return this.fusionContext.getObbDirs();
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.S)
    private static final class Api31ContextWrapper extends CustomContextWrapper {
        Api31ContextWrapper(Context gameContext, Context fusionContext, Application application) {
            super(gameContext, fusionContext, application);
        }

        @Override
        @androidx.annotation.NonNull
        public android.content.AttributionSource getAttributionSource() {
            return this.fusionContext.getAttributionSource();
        }
    }

    private static final class GameApplication extends Application {
        private final Application fusionApplication;

        GameApplication(Application fusionApplication) { this.fusionApplication = fusionApplication; }
        void attach(Context context) { attachBaseContext(context); }

        @Override public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {
            fusionApplication.registerActivityLifecycleCallbacks(callback);
        }
        @Override public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {
            fusionApplication.unregisterActivityLifecycleCallbacks(callback);
        }
        @Override public void registerComponentCallbacks(android.content.ComponentCallbacks callback) {
            fusionApplication.registerComponentCallbacks(callback);
        }
        @Override public void unregisterComponentCallbacks(android.content.ComponentCallbacks callback) {
            fusionApplication.unregisterComponentCallbacks(callback);
        }
    }
}
