package dev.allofus.fusioncore.tools;

import android.content.Context;
import android.util.Log;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finds the P5XTES packs in the GitHub releases and installs them inside the game's BepInEx folder.
 * <p>
 * Packs are looked up by file name (so new versions are found without changing the app):
 * "P5XTESAL.Android.x.y.z.zip" (the base package: only BepInEx/plugins/P5XTES.FastTranslator.dll —
 * Fusion Core deploys BepInEx itself when the game starts), "Only.text.translation.x.y.z.zip"
 * (Translation/es/Text) and "Only.texture.translation.x.y.z.zip" (PNGs + pc_sprite_map.json for
 * Translation/es/Texture). The texture pack is the same one the PC patcher consumes: PC and Android
 * textures are fully compatible. The translation engine P5XTES.FastTranslator is net10.0 / FusionCore
 * and ships without YamlDotNet.dll; the ID hider plugin lives in the app assets ({@link ProfileIdHider}).
 */
public final class TranslationInstaller {
    private static final String TAG = "P5XTES";
    private static final String RELEASES_API = "https://api.github.com/repos/Darkusze/P5XTES/releases?per_page=30";
    private static final int MAX_REDIRECTS = 5;

    /** Folders (relative to BepInEx) the translation packs replace entirely. */
    public static final String TEXT_DIR = "Translation/es/Text";
    public static final String TEXTURE_DIR = "Translation/es/Texture";

    public enum Kind {
        /** Base package ("P5XTESAL.Android.x.y.z.zip"): only BepInEx/plugins/P5XTES.FastTranslator.dll. */
        BUNDLE("p5xtesal.android"),
        /** Downloaded text pack ("Only.text.translation.x.y.z.zip") for Translation/es/Text. */
        TEXT("text.translation"),
        /** Shared PC/Android texture pack ("Only.texture.translation.x.y.z.zip") for Translation/es/Texture. */
        TEXTURE("only.texture.translation");

        final String namePart;

        Kind(String namePart) {
            this.namePart = namePart;
        }
    }

    public record Asset(String name, String url, long size, String releaseTag) {}

    /**
     * @param paths       every file the pack placed (relative to BepInEx), used to uninstall precisely later
     * @param replacedOld true when an older copy of the pack was removed before installing the new one
     */
    public record InstallResult(int files, Set<String> topLevelFolders, List<String> paths, boolean replacedOld) {}

    public interface Listener {
        /** totalBytes is -1 when the server did not report a size. */
        void onDownloadProgress(long downloadedBytes, long totalBytes);

        void onExtracting();
    }

    private TranslationInstaller() {}

    /**
     * Newest release asset of each kind, looking through the latest releases of the repository.
     */
    public static Map<Kind, Asset> fetchLatestAssets() throws IOException, JSONException {
        String json = readString(RELEASES_API);
        JSONArray releases = new JSONArray(json);
        Map<Kind, Asset> found = new EnumMap<>(Kind.class);
        int downloadableKinds = Kind.values().length;

        for (int i = 0; i < releases.length() && found.size() < downloadableKinds; i++) {
            JSONObject release = releases.getJSONObject(i);
            if (release.optBoolean("draft", false)) continue;
            String tag = release.optString("tag_name", "");
            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) continue;

            for (int j = 0; j < assets.length(); j++) {
                JSONObject asset = assets.getJSONObject(j);
                String name = asset.optString("name", "");
                String url = asset.optString("browser_download_url", "");
                if (url.isEmpty() || !name.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;

                // "P5XTESAL Android 1.0.0.zip", "Only text translation 2.9.2.zip",
                // "Only_texture-translation 2.9.2.zip" all normalise the same way.
                String normalised = name.toLowerCase(Locale.ROOT).replaceAll("[\\s_-]+", ".");
                for (Kind kind : Kind.values()) {
                    if (!found.containsKey(kind) && normalised.contains(kind.namePart)) {
                        found.put(kind, new Asset(name, url, asset.optLong("size", -1), tag));
                    }
                }
            }
        }
        return found;
    }

    /**
     * Downloads the pack of the given kind and installs it inside bepInExDir.
     * <ul>
     *   <li>BUNDLE: the base package (only {@code BepInEx/plugins/P5XTES.FastTranslator.dll}; Fusion Core
     *   deploys BepInEx itself when the game starts). XUnity leftovers are cleaned before extracting and
     *   the Android texture settings of FastTranslator's .cfg are enforced afterwards.</li>
     *   <li>TEXT: the whole {@code Translation/es/Text} folder is deleted first and replaced by the
     *   pack contents (the 3 JSON dictionaries of the FastTranslator pack, or the XUnity-format .txt
     *   dictionaries of the current releases). No stale dictionary can survive, and the caller
     *   regenerates z_protagonista_es.json afterwards.</li>
     *   <li>TEXTURE: the whole {@code Translation/es/Texture} folder is replaced (PNGs +
     *   pc_sprite_map.json).</li>
     * </ul>
     * For TEXT/TEXTURE the download and a check of the zip happen BEFORE deleting anything, so a failed
     * download never leaves you without the previous pack.
     */
    public static InstallResult install(Context context, Kind kind, Asset asset, File bepInExDir,
                                        File cacheDir, Listener listener) throws IOException {
        if (!bepInExDir.exists() && !bepInExDir.mkdirs()) {
            throw new IOException("Cannot create " + bepInExDir.getAbsolutePath());
        }

        File zip = File.createTempFile("p5xtes-", ".zip", cacheDir);
        try {
            download(asset.url(), zip, listener);
            if (listener != null) listener.onExtracting();
            verifyReadable(zip);

            if (kind == Kind.BUNDLE) {
                // XUnity cannot coexist with FastTranslator: clean leftovers before copying the plugin.
                XUnityCleanup.clean(bepInExDir);
                InstallResult extracted = extract(zip, bepInExDir, null);
                FastTranslatorConfig.ensureAndroidDefaults(bepInExDir);
                return new InstallResult(extracted.files(), extracted.topLevelFolders(), extracted.paths(), false);
            }

            File old = new File(bepInExDir, kind == Kind.TEXT ? TEXT_DIR : TEXTURE_DIR);
            boolean replacedOld = old.exists();
            deleteRecursively(bepInExDir, old);

            InstallResult extracted = extract(zip, bepInExDir, null);
            if (kind == Kind.TEXTURE) {
                // Android rebuilds sprites by name from this map; without it most atlas sprites stay original.
                if (!new File(new File(bepInExDir, TEXTURE_DIR), "pc_sprite_map.json").isFile()) {
                    Log.w(TAG, "The texture pack does not include pc_sprite_map.json");
                }
            }
            return new InstallResult(extracted.files(), extracted.topLevelFolders(), extracted.paths(), replacedOld);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
        }
    }

    /**
     * Removes an installed pack. TEXTURE deletes the whole texture folder. TEXT deletes the files
     * recorded when it was installed; without a manifest (very old installs) it deletes every .txt/.json
     * of the text folder except the user's z_protagonista_es.json. Returns how many files were deleted.
     */
    public static int uninstall(Kind kind, File bepInExDir, Collection<String> installedPaths) throws IOException {
        switch (kind) {
            case TEXTURE: {
                File dir = new File(bepInExDir, TEXTURE_DIR);
                int count = countFiles(dir);
                deleteRecursively(bepInExDir, dir);
                return count;
            }
            case TEXT: {
                int count = 0;
                if (installedPaths != null && !installedPaths.isEmpty()) {
                    for (String path : installedPaths) {
                        File file = insideOrThrow(bepInExDir, path);
                        if (file.isFile() && file.delete()) count++;
                    }
                } else {
                    File[] files = new File(bepInExDir, TEXT_DIR).listFiles();
                    if (files != null) {
                        for (File file : files) {
                            if (!file.isFile() || file.getName().equals(ProtagonistName.FILE_NAME)) continue;
                            String name = file.getName().toLowerCase(Locale.ROOT);
                            if (name.endsWith(".txt") || name.endsWith(".json")) {
                                if (file.delete()) count++;
                            }
                        }
                    }
                }
                return count;
            }
            default:
                throw new IllegalArgumentException("This pack cannot be uninstalled: " + kind);
        }
    }

    /** True when the pack has something on disk. */
    public static boolean isInstalled(Kind kind, File bepInExDir) {
        switch (kind) {
            case TEXTURE: {
                String[] entries = new File(bepInExDir, TEXTURE_DIR).list();
                return entries != null && entries.length > 0;
            }
            case TEXT: {
                String[] entries = new File(bepInExDir, TEXT_DIR).list();
                return entries != null && entries.length > 0;
            }
            case BUNDLE:
                return FastTranslatorConfig.isInstalled(bepInExDir);
            default:
                return false;
        }
    }

    /** Opens the zip and checks every entry can be read BEFORE anything on disk is deleted. */
    private static void verifyReadable(File zipFile) throws IOException {
        int files = 0;
        try (ZipFile zip = ZipFile.builder().setFile(zipFile).get()) {
            Enumeration<ZipArchiveEntry> entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                if (!zip.canReadEntryData(entry)) {
                    throw new IOException("Unsupported compression method in the zip entry " + entry.getName());
                }
                files++;
            }
        }
        if (files == 0) throw new IOException("The downloaded file does not contain any files.");
    }

    private static File insideOrThrow(File root, String relativePath) throws IOException {
        File file = new File(root, relativePath);
        if (!file.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator)) {
            throw new IOException("Path outside the install folder: " + relativePath);
        }
        return file;
    }

    private static int countFiles(File file) {
        if (file.isFile()) return 1;
        File[] children = file.listFiles();
        if (children == null) return 0;
        int count = 0;
        for (File child : children) count += countFiles(child);
        return count;
    }

    /** Deletes a file or folder tree, refusing to leave the BepInEx folder. */
    private static void deleteRecursively(File root, File target) throws IOException {
        if (!target.exists()) return;
        if (!target.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator)) {
            throw new IOException("Refusing to delete outside the install folder: " + target);
        }
        File[] children = target.isDirectory() ? target.listFiles() : null;
        if (children != null) {
            for (File child : children) deleteRecursively(root, child);
        }
        if (!target.delete() && target.exists()) {
            throw new IOException("Could not delete " + target.getAbsolutePath());
        }
    }

    private static void download(String url, File target, Listener listener) throws IOException {
        HttpURLConnection connection = open(url);
        try {
            long total = connection.getContentLengthLong();
            try (InputStream in = new BufferedInputStream(connection.getInputStream());
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                long downloaded = 0;
                long lastReport = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    downloaded += read;
                    long now = System.currentTimeMillis();
                    if (listener != null && now - lastReport > 100) {
                        lastReport = now;
                        listener.onDownloadProgress(downloaded, total);
                    }
                }
                if (listener != null) listener.onDownloadProgress(downloaded, total > 0 ? total : downloaded);
            }
        } finally {
            connection.disconnect();
        }
    }

    static InstallResult extract(File zipFile, File destDir, String keepExistingPrefix) throws IOException {
        String root = destDir.getCanonicalPath() + File.separator;
        Set<String> topLevel = new LinkedHashSet<>();
        List<String> paths = new ArrayList<>();
        int files = 0;
        int kept = 0;
        byte[] buffer = new byte[64 * 1024];

        // Commons Compress instead of java.util.zip: packs made with 7-Zip / Windows may use Deflate64
        // (compression method 9), which java.util.zip rejects with "invalid CEN header".
        try (ZipFile zip = ZipFile.builder().setFile(zipFile).get()) {
            Enumeration<ZipArchiveEntry> entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                if (!entry.isDirectory() && !zip.canReadEntryData(entry)) {
                    throw new IOException("Unsupported compression method in the zip entry " + entry.getName());
                }
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("__MACOSX/")) continue;
                // Packs may already contain the BepInEx folder; we are extracting inside it.
                if (name.regionMatches(true, 0, "BepInEx/", 0, "BepInEx/".length())) {
                    name = name.substring("BepInEx/".length());
                }
                if (name.isEmpty()) continue;

                File target = new File(destDir, name);
                if (!target.getCanonicalPath().startsWith(root)) {
                    throw new IOException("Blocked zip entry outside the install folder: " + entry.getName());
                }

                int slash = name.indexOf('/');
                topLevel.add(slash < 0 ? name : name.substring(0, slash));

                if (entry.isDirectory()) {
                    if (!target.isDirectory() && !target.mkdirs()) {
                        throw new IOException("Cannot create folder " + target.getAbsolutePath());
                    }
                    continue;
                }

                if (keepExistingPrefix != null && target.isFile()
                        && name.regionMatches(true, 0, keepExistingPrefix, 0, keepExistingPrefix.length())) {
                    Log.i(TAG, "Keeping existing " + target);
                    kept++;
                    paths.add(name);
                    continue;
                }

                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create folder " + parent.getAbsolutePath());
                }
                try (InputStream in = zip.getInputStream(entry);
                     OutputStream out = new FileOutputStream(target)) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                files++;
                paths.add(name);
            }
        }

        if (files == 0 && kept == 0) {
            throw new IOException("The downloaded file does not contain any files.");
        }
        Log.i(TAG, "Installed " + files + " files into " + destDir + " (folders: " + topLevel + ")");
        return new InstallResult(files, topLevel, paths, false);
    }

    private static String readString(String url) throws IOException {
        HttpURLConnection connection = open(url);
        try (InputStream in = new BufferedInputStream(connection.getInputStream())) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString("UTF-8");
        } finally {
            connection.disconnect();
        }
    }

    /** Opens the URL following redirects (GitHub release downloads redirect to another host). */
    private static HttpURLConnection open(String url) throws IOException {
        String current = url;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            HttpURLConnection connection = (HttpURLConnection) new URL(current).openConnection();
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(30_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "P5XTES-Android");
            connection.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream, */*");

            int code = connection.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null) throw new IOException("Redirect without a location from " + current);
                current = new URL(new URL(current), location).toString();
                continue;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                connection.disconnect();
                throw new IOException("HTTP " + code + " from " + current);
            }
            return connection;
        }
        throw new IOException("Too many redirects for " + url);
    }
}
