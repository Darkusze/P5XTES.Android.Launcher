package dev.allofus.fusioncore;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.Settings;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

import dev.allofus.fusioncore.tools.AppUpdater;
import dev.allofus.fusioncore.tools.CrashDetector;
import dev.allofus.fusioncore.tools.GlobalMetadata;
import dev.allofus.fusioncore.tools.P5xGame;
import dev.allofus.fusioncore.tools.Utilities;

public class SelectorActivity extends AppCompatActivity {
    private static final String TAG = "FusionCore";
    private static final int REQUEST_MANAGE_EXTERNAL_STORAGE = 1001;
    private static final String[] UNITY_ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"};
    private static final String STATE_PENDING_LAUNCH = "pending_launch_package";
    private static final String STATE_PENDING_METADATA = "pending_metadata_package";

    private static final String URL_DISCORD = "https://discord.com/invite/9MFSd3AAc4";
    private static final String URL_KOFI = "https://ko-fi.com/shinoesp";
    private static final String URL_X = "https://x.com/Katzuro32";
    private static final String URL_YOUTUBE = "https://www.youtube.com/@Shinoesp";

    private String pendingLaunchPackage;
    private String pendingMetadataPackage;
    private String primaryTargetPackage;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // On rotation the activity is recreated (no orientation in configChanges) and the -land
        // layout inflates automatically; restore the pending launches saved below.
        if (savedInstanceState != null) {
            pendingLaunchPackage = savedInstanceState.getString(STATE_PENDING_LAUNCH);
            pendingMetadataPackage = savedInstanceState.getString(STATE_PENDING_METADATA);
        }
        setContentView(R.layout.activity_selector);

        View root = findViewById(R.id.selector_root);
        int basePadding = Math.round(getResources().getDisplayMetrics().density * 16f);
        Utilities.applyWindowInsets(root, basePadding);

        setupUpdateEntry();
        setupCommunity();

        var handler = new Handler(getMainLooper());
        handler.postDelayed(()->{
            populateList();
            if (!hasExternalStorageManagerAccess()) {
                requestExternalStorageManagerAccess();
            } else {
                CrashDetector.init(this);
            }
        }, 100);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        // A pending game launch must survive the recreation triggered by a rotation while the
        // all-files-access dialog is on screen.
        if (pendingLaunchPackage != null) outState.putString(STATE_PENDING_LAUNCH, pendingLaunchPackage);
        if (pendingMetadataPackage != null) outState.putString(STATE_PENDING_METADATA, pendingMetadataPackage);
    }

    private void populateList() {
        ListView listView = findViewById(R.id.selector_list);
        TextView emptyView = findViewById(R.id.selector_empty);
        listView.setEmptyView(emptyView);

        List<AppEntry> installedTargets = resolveInstalledTargets();
        primaryTargetPackage = installedTargets.isEmpty() ? null : installedTargets.get(0).packageName();
        findViewById(R.id.selector_action_translations).setOnClickListener(v -> {
            Intent intent = new Intent(this, TranslationsActivity.class);
            if (primaryTargetPackage != null) {
                intent.putExtra(TranslationsActivity.EXTRA_PACKAGE_NAME, primaryTargetPackage);
            }
            startActivity(intent);
        });
        Drawable defaultIcon = getPackageManager().getDefaultActivityIcon();
        ArrayAdapter<AppEntry> adapter = new ArrayAdapter<>(
                this,
                R.layout.item_selector_target,
                installedTargets
        ) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                RowHolder holder;
                if (convertView == null) {
                    convertView = LayoutInflater.from(getContext())
                            .inflate(R.layout.item_selector_target, parent, false);
                    holder = new RowHolder(
                            convertView.findViewById(R.id.row_icon),
                            convertView.findViewById(R.id.row_name),
                            convertView.findViewById(R.id.row_package),
                            convertView.findViewById(R.id.row_version)
                    );
                    convertView.setTag(holder);
                } else {
                    holder = (RowHolder) convertView.getTag();
                }

                AppEntry entry = getItem(position);
                if (entry != null) {
                    holder.icon.setImageDrawable(entry.icon != null ? entry.icon : defaultIcon);
                    holder.name.setText(entry.label);
                    holder.packageName.setText(entry.packageName);
                    String version = Utilities.formatVersionText(entry.versionName, entry.versionCode);
                    holder.version.setText(version);

                    ImageButton settingsButton = convertView.findViewById(R.id.selector_action_settings);
                    settingsButton.setOnClickListener(v -> {
                        var intent = new Intent(getContext(), GameSettingsActivity.class);
                        intent.putExtra(GameSettingsActivity.EXTRA_PACKAGE_NAME, entry.packageName);
                        startActivity(intent);
                    });

                    ImageButton folderButton = convertView.findViewById(R.id.selector_action_folder);
                    folderButton.setOnClickListener(v -> {
                        File folder = Utilities.getExternalFusionCoreDirectory(entry.packageName, null);

                        if (!folder.exists() && !folder.mkdirs()) {
                            String message = getString(R.string.selector_folder_create_failed, folder.getAbsolutePath());
                            Toast.makeText(getContext(), message, Toast.LENGTH_LONG).show();
                            Log.e(TAG, message);
                            return;
                        }

                        try {
                            String relativePath = "FusionCore/" + entry.packageName;
                            Uri directoryUri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3A" + Uri.encode(relativePath));

                            Intent intent = new Intent(Intent.ACTION_VIEW);
                            intent.setDataAndType(directoryUri, "vnd.android.document/directory");
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

                            startActivity(intent);
                        } catch (Exception e) {
                            Log.e(TAG, "Unable to open folder", e);
                            Toast.makeText(getContext(), getString(R.string.selector_no_file_manager), Toast.LENGTH_LONG).show();
                        }
                    });

                    convertView.setOnClickListener((v) -> maybeLaunchBootstrap(entry.packageName));
                }

                return convertView;
            }
        };
        listView.setAdapter(adapter);
        findViewById(R.id.selector_loading).setVisibility(View.GONE);
    }

    private static final long UPDATE_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000;

    /** Version footer (opens the updates screen) and the "update available" banner. */
    private void setupUpdateEntry() {
        TextView version = findViewById(R.id.selector_version);
        version.setText(getString(R.string.selector_version_format, AppUpdater.currentVersionName(this)));
        View.OnClickListener openUpdates = v -> startActivity(new Intent(this, UpdateActivity.class));
        version.setOnClickListener(openUpdates);
        findViewById(R.id.selector_update_banner).setOnClickListener(openUpdates);

        refreshUpdateBanner();
        if (System.currentTimeMillis() - AppUpdater.lastCheckMillis(this) > UPDATE_CHECK_INTERVAL_MS) {
            new Thread(() -> {
                try {
                    AppUpdater.saveResult(this, AppUpdater.fetchLatest());
                    runOnUiThread(this::refreshUpdateBanner);
                } catch (Exception e) {
                    Log.w(TAG, "Automatic update check failed", e);   // not worth bothering the user
                }
            }, "p5xtes-update-check").start();
        }
    }

    /** Community and support shortcuts in the footer. */
    private void setupCommunity() {
        bindCommunity(R.id.community_discord, URL_DISCORD);
        bindCommunity(R.id.community_kofi, URL_KOFI);
        bindCommunity(R.id.community_x, URL_X);
        bindCommunity(R.id.community_youtube, URL_YOUTUBE);
    }

    private void bindCommunity(int viewId, String url) {
        findViewById(viewId).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Log.w(TAG, "No app can open " + url, e);
                Toast.makeText(this, R.string.community_open_failed, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void refreshUpdateBanner() {
        Button banner = findViewById(R.id.selector_update_banner);
        String latest = AppUpdater.cachedLatestTag(this);
        boolean newer = !latest.isEmpty() && AppUpdater.isNewer(latest, AppUpdater.currentVersionName(this));
        banner.setVisibility(newer ? View.VISIBLE : View.GONE);
        if (newer) banner.setText(getString(R.string.selector_update_banner_format, latest));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUpdateBanner();
        if (pendingLaunchPackage != null && hasExternalStorageManagerAccess()) {
            CrashDetector.init(this);
            String packageName = pendingLaunchPackage;
            pendingLaunchPackage = null;
            launchBootstrap(packageName);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != REQUEST_MANAGE_EXTERNAL_STORAGE || pendingLaunchPackage == null) {
            return;
        }

        if (hasExternalStorageManagerAccess()) {
            CrashDetector.init(this);
            if (pendingLaunchPackage != null) {
                String packageName = pendingLaunchPackage;
                pendingLaunchPackage = null;
                launchBootstrap(packageName);
            }
            return;
        }

        Toast.makeText(this, getString(R.string.selector_storage_permission_required), Toast.LENGTH_LONG).show();
    }

    private List<AppEntry> resolveInstalledTargets() {
        PackageManager pm = getPackageManager();
        List<AppEntry> result = new ArrayList<>();
        Set<String> seenPackages = new HashSet<>();

        Intent launchIntent = new Intent(Intent.ACTION_MAIN);
        launchIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> activities = pm.queryIntentActivities(launchIntent, PackageManager.MATCH_ALL);

        for (ResolveInfo resolveInfo : activities) {
            String packageName = resolveInfo.activityInfo.packageName;
            if (packageName == null || !seenPackages.add(packageName)) {
                continue;
            }
            if (packageName.equals(getPackageName())) {
                continue;
            }
            // P5XTES only supports Persona 5: The Phantom X.
            if (!P5xGame.isSupported(packageName)) {
                continue;
            }

            ApplicationInfo info;
            try {
                info = pm.getApplicationInfo(packageName, 0);
            } 
            catch (PackageManager.NameNotFoundException e) {
                continue;
            }

            if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
                continue;
            }

            if (!hasIl2Cpp(info)) {
                continue;
            }

            String label = packageName;
            Drawable icon = pm.getDefaultActivityIcon();
            String versionName = "Unknown";
            long versionCode = 0L;
            try {
                label = pm.getApplicationLabel(info).toString();
                icon = pm.getApplicationIcon(info);

                PackageInfo packageInfo;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageInfo = pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0));
                } else {
                    packageInfo = pm.getPackageInfo(packageName, 0);
                }
                if (packageInfo.versionName != null && !packageInfo.versionName.isEmpty()) {
                    versionName = packageInfo.versionName;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    versionCode = packageInfo.getLongVersionCode();
                } else {
                    //noinspection deprecation
                    versionCode = packageInfo.versionCode;
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to resolve metadata for package: " + packageName, e);
            }

            Log.i(TAG, "Found installed target: " + packageName + " (" + label + ")");
            result.add(new AppEntry(packageName, label, icon, versionName, versionCode,
                    GlobalMetadata.isEncrypted(info)));
        }

        return result;
    }

    private static boolean hasIl2Cpp(ApplicationInfo info) {
        List<String> apkPaths = new ArrayList<>();
        if (info.sourceDir != null) {
            apkPaths.add(info.sourceDir);
        }
        if (info.splitSourceDirs != null) {
            Collections.addAll(apkPaths, info.splitSourceDirs);
        }
        for (String apk : apkPaths) {
            if (apkContainsIl2Cpp(apk)) {
                return true;
            }
        }

        String nativeDir = info.nativeLibraryDir;
        if (nativeDir != null && !nativeDir.isEmpty()) {
            File dir = new File(nativeDir);
            if (new File(dir, "libil2cpp.so").exists()) {
                return true;
            }
            File[] abiDirs = dir.listFiles();
            if (abiDirs != null) {
                for (File abiDir : abiDirs) {
                    if (abiDir.isDirectory() && new File(abiDir, "libil2cpp.so").exists()) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private static boolean apkContainsIl2Cpp(String apkPath) {
        try {
            try (ZipFile zip = new ZipFile(apkPath)) {
                for (String abi : UNITY_ABIS) {
                    if (zip.getEntry("lib/" + abi + "/libil2cpp.so") != null) {
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            // Unreadable APK; fall through to the nativeLibraryDir check.
        }
        return false;
    }

    private void launchBootstrap(String packageName) {
        if (requestMetadataIfNeeded(packageName)) {
            return;
        }

        Intent intent = new Intent(this, BootstrapActivity.class);
        intent.putExtra(BootstrapActivity.EXTRA_TARGET_PACKAGE, packageName);
        intent.putExtra(BootstrapActivity.EXTRA_USE_ORIGINAL_LIBUNITY,
                !FusionSettings.getUseUnstrippedLibUnityForGame(this, packageName));
        intent.putExtra(BootstrapActivity.EXTRA_USE_IL2CPP2MONO,
                FusionSettings.getUseIl2Cpp2Mono(this, packageName));

        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        //noinspection deprecation
        overridePendingTransition(0, 0);
        finish();
        //noinspection deprecation
        overridePendingTransition(0, 0);
    }

    private final ActivityResultLauncher<String[]> requestPermissionsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), isGrantedMap -> {
                for (Map.Entry<String, Boolean> entry : isGrantedMap.entrySet()) {
                    String permission = entry.getKey();
                    boolean isGranted = entry.getValue();

                    if (isGranted) {
                        Log.i(TAG, "Got permission: " +permission);
                    } else {
                        Log.e(TAG, "Permission denied: " +permission);
                    }
                }

                String packageName = pendingLaunchPackage;
                pendingLaunchPackage = null;
                if (packageName != null) {
                    launchBootstrap(packageName);
                }
            });

    private void maybeLaunchBootstrap(String packageName) {
        if (!hasExternalStorageManagerAccess()) {
            pendingLaunchPackage = packageName;
            requestExternalStorageManagerAccess();
            return;
        }

        if (requestMetadataIfNeeded(packageName)) {
            return;
        }

        try {
            var packageInfo = getPackageManager().getPackageInfo(packageName, PackageManager.GET_PERMISSIONS);
            var perms = packageInfo.requestedPermissions;
            if (perms != null) {
                ArrayList<String> newPerms = new ArrayList<>();
                for (var p : perms) {
                    if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                        newPerms.add(p);
                    }
                }

                if (!newPerms.isEmpty()) {
                    pendingLaunchPackage = packageName;
                    requestPermissionsLauncher.launch(newPerms.toArray(new String[0]));
                    return;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failure getting package info for " + packageName, e);
        }

        launchBootstrap(packageName);
    }

    private final ActivityResultLauncher<String[]> pickMetadataLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                String packageName = pendingMetadataPackage;
                pendingMetadataPackage = null;
                if (uri == null || packageName == null) {
                    return;
                }

                new Thread(() -> {
                    boolean installed;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        installed = in != null && GlobalMetadata.installOverride(in, packageName);
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to install metadata override for " + packageName, e);
                        installed = false;
                    }

                    boolean success = installed;
                    runOnUiThread(() -> {
                        if (success) {
                            maybeLaunchBootstrap(packageName);
                        } else {
                            Toast.makeText(this, getString(R.string.selector_metadata_invalid), Toast.LENGTH_LONG).show();
                        }
                    });
                }).start();
            });

    private boolean requestMetadataIfNeeded(String packageName) {
        if (FusionSettings.getUseIl2Cpp2Mono(this, packageName)) {
            return false;
        }
        try {
            ApplicationInfo gameInfo = getPackageManager().getApplicationInfo(packageName, 0);
            if (!GlobalMetadata.isEncrypted(gameInfo)) {
                return false;
            }
            if (GlobalMetadata.hasCurrentOverride(packageName, gameInfo)) {
                return false;
            }
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.selector_metadata_title)
                .setMessage(getString(R.string.selector_metadata_message))
                .setPositiveButton(R.string.selector_metadata_select, (dialog, which) -> {
                    pendingMetadataPackage = packageName;
                    pickMetadataLauncher.launch(new String[]{"*/*"});
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        return true;
    }

    private boolean hasExternalStorageManagerAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return true;
        }
        return Environment.isExternalStorageManager();
    }

    private void requestExternalStorageManagerAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }

        Toast.makeText(this, getString(R.string.selector_storage_permission_prompt), Toast.LENGTH_LONG).show();
        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
        intent.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivityForResult(intent, REQUEST_MANAGE_EXTERNAL_STORAGE);
        } catch (Exception e) {
            Log.w(TAG, "Failed to open app-specific all-files access screen, opening generic page", e);
            Intent fallbackIntent = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
            try {
                startActivityForResult(fallbackIntent, REQUEST_MANAGE_EXTERNAL_STORAGE);
            } catch (Exception inner) {
                Log.e(TAG, "Failed to open all-files access settings", inner);
                Toast.makeText(this, getString(R.string.selector_storage_permission_open_failed), Toast.LENGTH_LONG).show();
            }
        }
    }

    private record AppEntry(String packageName, String label, Drawable icon, String versionName,
                            long versionCode, boolean encryptedMetadata) {

        @NonNull
        @Override
        public String toString() {
            if (label.equals(packageName)) {
                return packageName;
            }
            return label + " (" + packageName + ")";
        }
    }

    private record RowHolder(ImageView icon, TextView name, TextView packageName,
                             TextView version) {
    }
}
