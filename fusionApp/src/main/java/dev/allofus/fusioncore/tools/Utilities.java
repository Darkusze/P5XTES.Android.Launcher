package dev.allofus.fusioncore.tools;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Environment;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public class Utilities {
    private static final String TAG = "FusionCore";

    public static File getExternalFusionCoreDirectory(@Nullable String targetPackage, @Nullable String Folder) {
        File fusionStorage = new File(Environment.getExternalStorageDirectory(), "FusionCore");
        if (targetPackage != null) {
            fusionStorage = new File(fusionStorage, targetPackage);
        }
        if(Folder != null){
            fusionStorage = new File(fusionStorage, Folder);
        }
        if (!fusionStorage.exists()) {
            fusionStorage.mkdirs();
        }
        return fusionStorage;
    }
    public static void applyWindowInsets(View root, int basePadding) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int insetTop;
            int insetBottom;
            int insetLeft;
            int insetRight;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                insetTop = bars.top;
                insetBottom = bars.bottom;
                insetLeft = bars.left;
                insetRight = bars.right;
            } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetBottom = insets.getSystemWindowInsetBottom();
                insetLeft = insets.getSystemWindowInsetLeft();
                insetRight = insets.getSystemWindowInsetRight();
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && insets.getDisplayCutout() != null) {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                insetTop = Math.max(insetTop, cutout.getSafeInsetTop());
                insetBottom = Math.max(insetBottom, cutout.getSafeInsetBottom());
                insetLeft = Math.max(insetLeft, cutout.getSafeInsetLeft());
                insetRight = Math.max(insetRight, cutout.getSafeInsetRight());
            }

            v.setPadding(
                    basePadding + insetLeft,
                    basePadding + insetTop,
                    basePadding + insetRight,
                    basePadding + insetBottom
            );
            return insets;
        });
        root.requestApplyInsets();
    }

    public static String formatVersionText(String versionName, long versionCode) {
        if (versionCode > 0L) {
            return "v" + versionName + " (" + versionCode + ")";
        }
        return "v" + versionName;
    }
    public static void extractZipFromStream(ZipInputStream zis, File outputFolder) throws IOException {
        extractZipFromStream(zis, outputFolder, null);
    }

    public static void extractZipFromStream(ZipInputStream zis, File outputFolder, @Nullable String keepExistingPrefix) throws IOException {
        if (!outputFolder.exists() && !outputFolder.mkdirs()) {
            throw new IOException("Failed to create output directory: " + outputFolder.getAbsolutePath());
        }
        byte[] buffer = new byte[8192];
            String outputRoot = outputFolder.getCanonicalPath() + File.separator;
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                String entryName = ze.getName();
                if (entryName == null || entryName.isEmpty()) {
                    zis.closeEntry();
                    continue;
                }

                File target = new File(outputFolder, entryName);
                String targetPath = target.getCanonicalPath();

                if (!targetPath.startsWith(outputRoot)) {
                    throw new IOException("Blocked zip entry outside output folder: " + entryName);
                }

                if (ze.isDirectory()) {
                    if (!target.exists() && !target.mkdirs()) {
                        throw new IOException("Failed to create directory: " + targetPath);
                    }
                } else if (keepExistingPrefix != null && entryName.startsWith(keepExistingPrefix) && target.isFile()) {
                    Log.i(TAG, "Keeping existing " + targetPath);
                } else {
                    File parent = target.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new IOException("Failed to create parent directory: " + parent.getAbsolutePath());
                    }

                    try (FileOutputStream fos = new FileOutputStream(target)) {
                        int count;
                        while ((count = zis.read(buffer)) != -1) {
                            fos.write(buffer, 0, count);
                        }
                    }
                }

                zis.closeEntry();
            }
    }
    public static void extractZipFromAssets(Context context, String assetName, File outputFolder) {
        extractZipFromAssets(context, assetName, outputFolder, null);
    }

    public static void extractZipFromAssets(Context context, String assetName, File outputFolder, @Nullable String keepExistingPrefix) {
        try {
            try (InputStream is = context.getAssets().open(assetName);
                 ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is))) {
                  extractZipFromStream(zis, outputFolder, keepExistingPrefix);
            }
        } catch (IOException e) {
            Log.e(TAG, "Failed to extract " + assetName + " from assets!", e);
        }
    }

    private static List<String> gameApks(ApplicationInfo gameInfo) {
        List<String> apks = new ArrayList<>();
        if (gameInfo.sourceDir != null) apks.add(gameInfo.sourceDir);
        if (gameInfo.splitSourceDirs != null) Collections.addAll(apks, gameInfo.splitSourceDirs);
        return apks;
    }

    /**
     * Fingerprint of the installed game build: file name, size and modification time of every APK.
     * It changes whenever the game is updated or reinstalled, so data copied out of an older build
     * (global-metadata.dat, globalgamemanagers, ...) can be detected as stale.
     */
    public static String gameStamp(ApplicationInfo gameInfo) {
        StringBuilder sb = new StringBuilder();
        for (String apk : gameApks(gameInfo)) {
            File f = new File(apk);
            sb.append(f.getName()).append('|').append(f.length()).append('|').append(f.lastModified()).append('\n');
        }
        return sb.toString();
    }

    /** Latest modification time among the game's APKs (0 if unknown). */
    public static long gameLastModified(ApplicationInfo gameInfo) {
        long latest = 0L;
        for (String apk : gameApks(gameInfo)) {
            latest = Math.max(latest, new File(apk).lastModified());
        }
        return latest;
    }

    /** API 24+ compatible replacement for InputStream.readAllBytes() (which requires API 33+). */
    public static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    /** API 24+ compatible replacement for Files.readAllBytes(file.toPath()) (which requires API 26+). */
    public static byte[] readFileBytes(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readAllBytes(in);
        }
    }

    private static String readMarker(File marker) {
        try {
            return new String(readFileBytes(marker), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * True when the copy of the game's assets in {@code outputFolder} does not belong to the game
     * build that is installed now (never copied, copied by an older launcher version that did not
     * record a fingerprint, or copied from a previous game version).
     */
    public static boolean isAssetCopyStale(ApplicationInfo gameInfo, File outputFolder) {
        File marker = new File(outputFolder, ".fusion_copied");
        if (!marker.isFile()) return true;
        return !gameStamp(gameInfo).equals(readMarker(marker));
    }

    public static boolean copyAssets(ApplicationInfo gameInfo, File outputFolder) {
        File marker = new File(outputFolder, ".fusion_copied");
        if (marker.isFile()) {
            if (!isAssetCopyStale(gameInfo, outputFolder)) {
                return true;
            }
            // The game was updated (or the marker comes from an older launcher): everything copied
            // from the previous build is invalid, including global-metadata.dat, which must match
            // libil2cpp.so exactly. Start from an empty folder.
            Log.i(TAG, "Game build changed, discarding old asset copy at " + outputFolder.getAbsolutePath());
            if (!deleteRecursive(outputFolder)) {
                Log.e(TAG, "Failed to delete stale asset copy at " + outputFolder.getAbsolutePath());
                return false;
            }
        }

        List<String> apks = gameApks(gameInfo);

        String outputRoot;
        try {
            outputRoot = outputFolder.getCanonicalPath() + File.separator;
        } catch (IOException e) {
            Log.e(TAG, "Failed to resolve " + outputFolder, e);
            return false;
        }

        int copied = 0;
        byte[] buffer = new byte[64 * 1024];
        for (String apk : apks) {
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || !name.startsWith("assets/")) continue;

                    File target = new File(outputFolder, name.substring("assets/".length()));
                    if (!target.getCanonicalPath().startsWith(outputRoot)) continue;
                    if (target.isFile() && target.length() == entry.getSize()) continue;

                    File parent = target.getParentFile();
                    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                        throw new IOException("Failed to create " + parent);
                    }
                    try (InputStream in = zip.getInputStream(entry);
                         OutputStream out = new FileOutputStream(target)) {
                        int count;
                        while ((count = in.read(buffer)) > 0) {
                            out.write(buffer, 0, count);
                        }
                    }
                    copied++;
                }
            } catch (IOException e) {
                Log.e(TAG, "Failed to copy Unity Data assets from " + apk, e);
                return false;
            }
        }

        try (FileOutputStream out = new FileOutputStream(marker, false)) {
            out.write(gameStamp(gameInfo).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "Failed to write asset copy marker " + marker.getAbsolutePath(), e);
        }
        Log.i(TAG, "Successfully copied " + copied + " Unity Data assets to: " + outputFolder.getAbsolutePath());
        return true;
    }

    public static boolean deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return true;
        }

        if (file.isDirectory()) {
            File[] files = file.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!deleteRecursive(f)) {
                        return false;
                    }
                }
            }
        }

        return file.delete();
    }

    public static void extractZipFromInputStream(InputStream inputStream, File OutPutFolder) {
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(inputStream))) {
                extractZipFromStream(zis, OutPutFolder);
        } catch (IOException e) {
            Log.e(TAG, "Failed to extract zip from InputStream!", e);
        }
    }
}
