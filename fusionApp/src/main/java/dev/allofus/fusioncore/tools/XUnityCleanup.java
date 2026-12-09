package dev.allofus.fusioncore.tools;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * Removes every XUnity AutoTranslator leftover before installing P5XTES.FastTranslator.
 * Both engines would try to translate the same components, so they cannot coexist
 * (same table as section 5 of the FastTranslator README / section 8 of the Windows Patcher spec).
 * <p>
 * Idempotent: every path is only touched when it exists. Paths are relative to BepInEx.
 */
public final class XUnityCleanup {
    private static final String TAG = "P5XTES";

    private XUnityCleanup() {}

    /**
     * Deletes the XUnity plugins, their loose dependencies, their INI/cfg and cache and the inherited
     * atlas map. Under {@code plugins/} this explicitly covers {@code XUnity.ResourceRedirector.dll},
     * the {@code XUnity.ResourceRedirector/} folder, every other {@code XUnity.*} file/folder (for
     * example {@code XUnity.AutoTranslator.dll}, {@code XUnity.Common.dll}) and {@code ExIni.dll}, at
     * any depth.
     * <p>
     * Only the {@code config/cache/} subfolder goes: the rest of config/ (FastTranslator's .cfg and its
     * translation cache) is preserved. The old XUnity dictionaries of {@code Translation/es/Text} are
     * NOT deleted here: installing the text pack replaces that whole folder (deleting the dictionaries
     * here instead would leave the user without any translation until they install the pack).
     *
     * @return how many top-level XUnity paths were removed
     */
    public static int clean(File bepInExDir) throws IOException {
        int removed = 0;

        File plugins = new File(bepInExDir, "plugins");
        // XUnity.ResourceRedirector.dll, XUnity.ResourceRedirector/, XUnity.AutoTranslator/,
        // any other XUnity.* file/folder and ExIni.dll, at any depth under plugins/.
        removed += deleteNamedRecursively(bepInExDir, plugins);

        File config = new File(bepInExDir, "config");
        if (delete(bepInExDir, new File(config, "AutoTranslatorConfig.ini"))) removed++;
        // ResourceRedirector writes its own config next to AutoTranslatorConfig.ini.
        if (delete(bepInExDir, new File(config, "gravydevsupreme.xunity.resourceredirector.cfg"))) removed++;
        if (delete(bepInExDir, new File(config, "cache"))) removed++;
        if (delete(bepInExDir, new File(new File(bepInExDir, "Translation/es/Text"), "atlas_map_es.json"))) removed++;
        if (delete(bepInExDir, new File(new File(bepInExDir, "Translation/es/Texture"), "atlas_map_es.json"))) removed++;
        // Legacy dump: it would load as translations identical to the original.
        if (delete(bepInExDir, new File(new File(bepInExDir, "Translation/es/Text_YAML"), "textos_nuevos.yaml"))) removed++;

        return removed;
    }

    /** True when there is still something of XUnity on disk (including the ResourceRedirector). */
    public static boolean hasXUnityRemains(File bepInExDir) {
        File config = new File(bepInExDir, "config");
        if (new File(config, "AutoTranslatorConfig.ini").isFile()) return true;
        if (new File(config, "gravydevsupreme.xunity.resourceredirector.cfg").isFile()) return true;
        return containsXUnityName(new File(bepInExDir, "plugins"));
    }

    /** Deletes XUnity plugin folders/files by name, at any depth under plugins/. */
    private static int deleteNamedRecursively(File root, File dir) throws IOException {
        if (!dir.isDirectory()) return 0;
        File[] children = dir.listFiles();
        if (children == null) return 0;
        int removed = 0;
        for (File child : children) {
            if (isXUnityName(child.getName()) || child.getName().equals("ExIni.dll")) {
                if (delete(root, child)) removed++;
            } else if (child.isDirectory()) {
                removed += deleteNamedRecursively(root, child);
            }
        }
        return removed;
    }

    private static boolean isXUnityName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        // XUnity.dll, XUnity.ResourceRedirector.dll, XUnity.AutoTranslator.dll, XUnity.Common.dll,
        // XUnity.ResourceRedirector/, XUnity.AutoTranslator/ and XUnity_* folders/files.
        if (lower.startsWith("xunity")) return true;
        // Safety net for plugins that embed the engine name (e.g. BepInEx.XUnity.*).
        return lower.contains("xunity");
    }

    /** Recursively looks for an XUnity file/folder (or ExIni.dll) under the given directory. */
    private static boolean containsXUnityName(File dir) {
        File[] children = dir.listFiles();
        if (children == null) return false;
        for (File child : children) {
            if (isXUnityName(child.getName()) || child.getName().equals("ExIni.dll")) return true;
            if (child.isDirectory() && containsXUnityName(child)) return true;
        }
        return false;
    }

    private static boolean delete(File root, File target) throws IOException {
        if (!target.exists()) return false;
        if (!target.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator)) {
            throw new IOException("Refusing to delete outside the install folder: " + target);
        }
        deleteRecursively(root, target);
        Log.i(TAG, "XUnity cleanup: removed " + target.getAbsolutePath());
        return true;
    }

    private static void deleteRecursively(File root, File target) throws IOException {
        File[] children = target.isDirectory() ? target.listFiles() : null;
        if (children != null) {
            for (File child : children) deleteRecursively(root, child);
        }
        if (!target.delete() && target.exists()) {
            throw new IOException("Could not delete " + target.getAbsolutePath());
        }
    }
}
