package dev.allofus.fusioncore.tools;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * "Hide player ID" for P5XTES.FastTranslator: no longer a regex over UI.txt (the XUnity text files are
 * gone), it is the BepInEx plugin P5XProfileIDHider (net10.0 / FusionCore build shipped in assets/).
 * <p>
 * Same behaviour as the Windows P5XTES Patcher (section 4):
 * <ul>
 *   <li>Enabled: {@code BepInEx/plugins/P5XProfileIDHider.dll}. The plugin forces alpha = 0 on the
 *   profile ID objects every 0.3 s, so it works with or without the text/texture packs.</li>
 *   <li>Disabled: the file is renamed to {@code .dll.bak}, which BepInEx does not load.</li>
 *   <li>Not installed yet: the DLL is extracted from the app assets on the first activation.</li>
 * </ul>
 * Changes apply on the next game launch: BepInEx loads its plugins at startup.
 */
public final class ProfileIdHider {
    private static final String TAG = "P5XTES";
    public static final String DLL_NAME = "P5XProfileIDHider.dll";
    private static final String BAK_NAME = DLL_NAME + ".bak";
    private static final String ASSET_NAME = DLL_NAME;

    private ProfileIdHider() {}

    public enum Status {
        /** P5XProfileIDHider.dll is in plugins/: the ID is hidden. */
        ACTIVE,
        /** Only the .bak exists: the plugin is installed but disabled. */
        INACTIVE,
        /** Neither file exists: the plugin will be extracted on the first activation. */
        NOT_INSTALLED
    }

    /** True when BepInEx/plugins exists, the only requirement to enable or disable the plugin. */
    public static boolean isAvailable(File bepInExDir) {
        return new File(bepInExDir, "plugins").isDirectory();
    }

    public static Status getStatus(File bepInExDir) {
        File plugins = new File(bepInExDir, "plugins");
        if (new File(plugins, DLL_NAME).isFile()) return Status.ACTIVE;
        if (new File(plugins, BAK_NAME).isFile()) return Status.INACTIVE;
        return Status.NOT_INSTALLED;
    }

    /**
     * Enables or disables the plugin.
     * Enabling: renames the .bak back to .dll, or extracts the asset when neither file exists.
     * Disabling: renames .dll to .dll.bak.
     */
    public static void setEnabled(Context context, File bepInExDir, boolean enabled) throws IOException {
        File plugins = new File(bepInExDir, "plugins");
        if (!plugins.isDirectory() && !plugins.mkdirs()) {
            throw new IOException("Cannot create " + plugins.getAbsolutePath());
        }
        File dll = new File(plugins, DLL_NAME);
        File bak = new File(plugins, BAK_NAME);

        if (enabled) {
            if (bak.isFile()) {
                // A stray .dll would win over the rename: delete it first (Windows ActivarMod pattern).
                if (dll.exists() && !dll.delete()) {
                    throw new IOException("Could not delete " + dll.getAbsolutePath());
                }
                if (!bak.renameTo(dll)) throw new IOException("Could not activate " + DLL_NAME);
            } else if (!dll.isFile()) {
                extract(context, dll);
            }
        } else {
            if (dll.isFile() && !dll.renameTo(bak)) {
                throw new IOException("Could not deactivate " + DLL_NAME);
            }
        }
        Log.i(TAG, "ProfileIdHider now " + getStatus(bepInExDir));
    }

    private static void extract(Context context, File target) throws IOException {
        // Temporary name first: an interrupted copy must never leave a half DLL that BepInEx would load.
        File temp = new File(target.getParentFile(), DLL_NAME + ".tmp");
        try (InputStream in = context.getAssets().open(ASSET_NAME);
             OutputStream out = new FileOutputStream(temp)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
        if (target.exists() && !target.delete()) {
            temp.delete();
            throw new IOException("Could not replace " + target.getAbsolutePath());
        }
        if (!temp.renameTo(target)) {
            temp.delete();
            throw new IOException("Could not rename " + temp.getAbsolutePath());
        }
    }
}
