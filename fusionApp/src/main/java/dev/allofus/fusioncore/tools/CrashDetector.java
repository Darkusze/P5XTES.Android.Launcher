package dev.allofus.fusioncore.tools;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPInputStream;

public class CrashDetector {
    public static final String TAG = "CrashDetector";
    private static final String PREFS_NAME = "fusion_crash_detector";
    private static final String KEY_LAST_EXIT_TS = "last_recorded_exit_ts";
    private static final int MAX_EXIT_HISTORY = 5;
    private static final String SEPARATOR = "==================================================";

    private static volatile boolean uncaughtHandlerInstalled;

    public static void init(Context context) {
        Context appContext = context.getApplicationContext();
        if (appContext == null) {
            appContext = context;
        }
        setupUncaughtExceptionHandler(appContext);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            return;
        }

        ActivityManager activityManager = appContext.getSystemService(ActivityManager.class);
        if (activityManager == null) {
            Log.e(TAG, "failed to get activity manager");
            return;
        }

        File fusionFolder = Utilities.getExternalFusionCoreDirectory(null, null);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            List<ApplicationExitInfo> exitInfos = activityManager.getHistoricalProcessExitReasons(
                    appContext.getPackageName(), 0, MAX_EXIT_HISTORY);
            if (exitInfos == null || exitInfos.isEmpty()) {
                return;
            }

            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            long lastRecordedTs = prefs.getLong(KEY_LAST_EXIT_TS, 0L);
            long newestSeenTs = lastRecordedTs;

            for (ApplicationExitInfo exitInfo : exitInfos) {
                long ts = exitInfo.getTimestamp();
                if (ts <= lastRecordedTs) {
                    continue;
                }
                if (ts > newestSeenTs) {
                    newestSeenTs = ts;
                }

                int reason = exitInfo.getReason();
                if (!shouldRecordExitReason(reason)) {
                    Log.i(TAG, "skipping exit info with reason " + reasonName(reason) + " (" + reason + ")");
                    continue;
                }

                String fileName = buildExitFileName(reason, ts);
                File outputFile = new File(fusionFolder, fileName);
                writeExitInfo(appContext, exitInfo, outputFile);
                Log.i(TAG, "wrote exit info log (" + reasonName(reason) + ") to " + outputFile.getAbsolutePath());
            }

            if (newestSeenTs > lastRecordedTs) {
                prefs.edit().putLong(KEY_LAST_EXIT_TS, newestSeenTs).apply();
            }
        }
    }

    public static void logBootstrapError(Context context, String message, Throwable error) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                return;
            }
            Context appContext = context.getApplicationContext();
            if (appContext == null) {
                appContext = context;
            }
            File fusionFolder = Utilities.getExternalFusionCoreDirectory(null, null);
            File outputFile = new File(fusionFolder, "bootstrap_error_" + System.currentTimeMillis() + ".txt");
            try (FileWriter writer = new FileWriter(outputFile, false)) {
                writer.write("FusionCore Bootstrap Error Log:\n");
                writer.write(buildDeviceData(appContext));
                writer.write(SEPARATOR + "\n");
                writer.write("Message: " + message + "\n");
                if (error != null) {
                    writer.write("Stack Trace:\n");
                    writer.write(Log.getStackTraceString(error));
                }
            }
            Log.i(TAG, "Saved bootstrap error log to " + outputFile.getAbsolutePath());
        } catch (Exception e) {
            Log.e(TAG, "Failed to write bootstrap error log", e);
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.R)
    private static boolean shouldRecordExitReason(int reason) {
        return switch (reason) {
            case ApplicationExitInfo.REASON_USER_REQUESTED,
                    ApplicationExitInfo.REASON_USER_STOPPED,
                    ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
                    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> false;
            default -> true;
        };
    }

    @RequiresApi(api = Build.VERSION_CODES.R)
    private static String buildExitFileName(int reason, long timestamp) {
        long stamp = timestamp > 0L ? timestamp : System.currentTimeMillis();
        if (reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
            return "native_crash_" + stamp + ".txt";
        }
        if (reason == ApplicationExitInfo.REASON_ANR) {
            return "anr_" + stamp + ".txt";
        }
        if (reason == ApplicationExitInfo.REASON_CRASH) {
            return "exit_info_crash_" + stamp + ".txt";
        }
        return "exit_info_" + reasonName(reason).toLowerCase(java.util.Locale.ROOT) + "_" + stamp + ".txt";
    }

    @RequiresApi(api = Build.VERSION_CODES.R)
    private static String reasonName(int reason) {
        return switch (reason) {
            case ApplicationExitInfo.REASON_UNKNOWN -> "UNKNOWN";
            case ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF";
            case ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED";
            case ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY";
            case ApplicationExitInfo.REASON_CRASH -> "CRASH";
            case ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE";
            case ApplicationExitInfo.REASON_ANR -> "ANR";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE";
            case ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED";
            case ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED";
            case ApplicationExitInfo.REASON_OTHER -> "OTHER";
            default -> "REASON_" + reason;
        };
    }

    private static synchronized void setupUncaughtExceptionHandler(Context context) {
        if (uncaughtHandlerInstalled) {
            return;
        }
        uncaughtHandlerInstalled = true;
        final Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        final Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();

        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                File fusionFolder = Utilities.getExternalFusionCoreDirectory(null, null);
                File outputFile = new File(fusionFolder, "java_crash_" + System.currentTimeMillis() + ".txt");

                try (FileWriter writer = new FileWriter(outputFile, false)) {
                    writer.write("FusionCore Java Crash Log:\n");
                    writer.write(buildDeviceData(appContext));
                    writer.write(SEPARATOR + "\n");
                    writer.write("Thread: " + thread.getName() + " (ID: " + thread.getId() + ")\n");
                    writer.write("Exception Stack Trace:\n");
                    writer.write(Log.getStackTraceString(throwable));
                }
                Log.i(TAG, "Saved uncaught Java crash trace to " + outputFile.getAbsolutePath());
            } catch (Exception e) {
                Log.e(TAG, "Failed to write uncaught Java exception log", e);
            }

            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, throwable);
            }
        });
    }

    private static String buildDeviceData(Context context) {
        PackageInfo packageInfo = null;
        try {
            packageInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            Log.e(TAG, "failed to get packageinfo");
        }

        var sb = new StringBuilder()
                .append("API Level: ").append(Build.VERSION.SDK_INT).append("\n")
                .append("Android Version: ").append(Build.VERSION.RELEASE).append("\n")
                .append("Device Model: ").append(Build.MODEL).append("\n")
                .append("Manufacturer: ").append(Build.MANUFACTURER).append("\n")
                .append("Brand: ").append(Build.BRAND).append("\n")
                .append("Product: ").append(Build.PRODUCT).append("\n")
                .append("Device: ").append(Build.DEVICE).append("\n")
                .append("Hardware: ").append(Build.HARDWARE).append("\n")
                .append("Board: ").append(Build.BOARD).append("\n")
                .append("Bootloader: ").append(Build.BOOTLOADER).append("\n")
                .append("Type: ").append(Build.TYPE).append("\n")
                .append("Fingerprint: ").append(Build.FINGERPRINT).append("\n");

        if (packageInfo != null) {
            sb.append("Package Name: ").append(packageInfo.packageName).append("\n")
                    .append("Version Name: ").append(packageInfo.versionName).append("\n")
                    .append("Version Code: ").append(packageInfo.versionCode).append("\n");
        }

        return sb.toString();
    }

    @RequiresApi(api = Build.VERSION_CODES.R)
    private static void writeExitInfo(Context context, ApplicationExitInfo exitInfo, File outputFile) {
        try (var writer = new FileWriter(outputFile, false)) {
            int reason = exitInfo.getReason();
            writer.write(reason == ApplicationExitInfo.REASON_CRASH_NATIVE
                    ? "FusionCore Native Crash Log:\n"
                    : "FusionCore Exit Log:\n");
            writer.write(buildDeviceData(context));
            writer.write(SEPARATOR + "\n");
            writer.write("Reason: " + reasonName(reason) + " (" + reason + ")\n");
            writer.write("Status/Signal: " + exitInfo.getStatus() + "\n");
            writer.write("Process: " + exitInfo.getProcessName() + " (PID: " + exitInfo.getPid() + ")\n");
            writer.write("Importance: " + exitInfo.getImportance() + "\n");
            writer.write("Memory: PSS=" + exitInfo.getPss() + " KB, RSS=" + exitInfo.getRss() + " KB\n");
            writer.write("Description: " + exitInfo.getDescription() + "\n");
            writer.write("Raw ExitInfo: " + exitInfo.toString() + "\n");

            // ApplicationExitInfo does NOT provide trace streams for REASON_CRASH (Java exceptions)
            if (reason == ApplicationExitInfo.REASON_CRASH) {
                writer.write("Note: Java runtime crashes do not populate ApplicationExitInfo trace streams.\n");
                return;
            }

            byte[] rawBytes;
            try (InputStream inputStream = exitInfo.getTraceInputStream()) {
                if (inputStream == null) {
                    writer.write("Note: No trace/tombstone input stream provided by Android for this exit.\n");
                    Log.w(TAG, "No trace input stream for reason " + reasonName(reason));
                    return;
                }
                // On Android 11/12, ParcelFileDescriptor pipes often report available() == 0;
                // always drain the stream in chunks instead of sizing a buffer with available().
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = inputStream.read(chunk)) != -1) {
                    baos.write(chunk, 0, read);
                }
                rawBytes = baos.toByteArray();
            }
            if (rawBytes.length == 0) {
                writer.write("Note: Trace input stream was empty.\n");
                Log.w(TAG, "Empty trace input stream for reason " + reasonName(reason));
                return;
            }

            rawBytes = maybeGunzip(rawBytes);

            writer.write(SEPARATOR + "\n");
            writer.write("Tombstone / Trace Data:\n");

            String decoded = tryDecodeAsUtf8(rawBytes);
            if (decoded != null) {
                writer.write(decoded);
            } else {
                try {
                    var tombstoneDecoded = dev.allofus.fusioncore.proto.TombstoneProtos.Tombstone.parseFrom(rawBytes);
                    writer.write(tombstoneDecoded.toString());
                } catch (Throwable protoError) {
                    writer.write("Failed to decode binary tombstone proto (" + rawBytes.length + " bytes): "
                            + protoError + "\n");
                    writer.write(new String(rawBytes, StandardCharsets.UTF_8));
                }
            }

        } catch (Throwable e) {
            Log.e(TAG, "failed to extract exit info data", e);
        }
    }

    private static byte[] maybeGunzip(byte[] bytes) {
        if (bytes.length < 2 || (bytes[0] & 0xFF) != 0x1F || (bytes[1] & 0xFF) != 0x8B) {
            return bytes;
        }
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(bytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = gzip.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Exception e) {
            Log.w(TAG, "Failed to gunzip trace bytes, using raw payload", e);
            return bytes;
        }
    }

    private static String tryDecodeAsUtf8(byte[] bytes) {
        try {
            var decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
