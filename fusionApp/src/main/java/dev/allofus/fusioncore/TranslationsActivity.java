package dev.allofus.fusioncore;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.format.Formatter;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.allofus.fusioncore.tools.FastTranslatorConfig;
import dev.allofus.fusioncore.tools.P5xGame;
import dev.allofus.fusioncore.tools.ProfileIdHider;
import dev.allofus.fusioncore.tools.ProtagonistName;
import dev.allofus.fusioncore.tools.TranslationInstaller;
import dev.allofus.fusioncore.tools.TranslationInstaller.Asset;
import dev.allofus.fusioncore.tools.TranslationInstaller.Kind;
import dev.allofus.fusioncore.tools.Utilities;

/** Downloads the P5XTES text and texture translation packs into the game's BepInEx folder. */
public class TranslationsActivity extends AppCompatActivity {
    public static final String EXTRA_PACKAGE_NAME = "package_name";
    private static final String TAG = "P5XTES";
    private static final String PREFS = "translations";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<Kind, Section> sections = new EnumMap<>(Kind.class);
    private final Map<Kind, Asset> latest = new EnumMap<>(Kind.class);

    private SharedPreferences prefs;
    private String targetPackage;
    private TextView messageView;
    private Button retryButton;
    private boolean busy;
    private boolean checked;

    private TextInputEditText firstNameInput;
    private TextInputEditText lastNameInput;
    private Button applyNameButton;
    private TextView nameDesc;
    private TextView nameStatus;
    private TextView customHint;
    private SwitchCompat hideIdSwitch;
    private boolean updatingSwitch;

    private final Map<String, TextView> languageChips = new LinkedHashMap<>();
    private TextView languageNote;

    private static final class Section {
        final Kind kind;
        final TextView status;
        final ProgressBar progress;
        final Button button;
        final Button uninstall;   // null for the base package
        final View card;
        final TextView badge;

        Section(Kind kind, View card, TextView status, ProgressBar progress, Button button, Button uninstall, TextView badge) {
            this.kind = kind;
            this.card = card;
            this.status = status;
            this.progress = progress;
            this.button = button;
            this.uninstall = uninstall;
            this.badge = badge;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_translations);

        View root = findViewById(R.id.translations_root);
        int basePadding = Math.round(getResources().getDisplayMetrics().density * 16f);
        Utilities.applyWindowInsets(root, basePadding);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        targetPackage = getIntent().getStringExtra(EXTRA_PACKAGE_NAME);
        if (targetPackage == null) targetPackage = P5xGame.findInstalledPackage(getPackageManager());
        if (targetPackage == null) targetPackage = P5xGame.DEFAULT_PACKAGE;

        findViewById(R.id.translations_back).setOnClickListener(v -> finish());

        TextView target = findViewById(R.id.translations_target);
        target.setText(getString(R.string.translations_target_format, targetPackage));
        TextView destination = findViewById(R.id.translations_destination);
        destination.setText(getString(R.string.translations_destination_format, bepInExPath()));

        messageView = findViewById(R.id.translations_message);
        retryButton = findViewById(R.id.translations_retry);
        retryButton.setOnClickListener(v -> checkLatest());

        sections.put(Kind.BUNDLE, bindSection(Kind.BUNDLE, R.id.bundle_card, R.id.bundle_status, R.id.bundle_progress, R.id.bundle_button, 0, R.id.bundle_badge));
        sections.put(Kind.TEXT, bindSection(Kind.TEXT, R.id.text_card, R.id.text_status, R.id.text_progress, R.id.text_button, R.id.text_uninstall, R.id.text_badge));
        sections.put(Kind.TEXTURE, bindSection(Kind.TEXTURE, R.id.texture_card, R.id.texture_status, R.id.texture_progress, R.id.texture_button, R.id.texture_uninstall, R.id.texture_badge));

        bindCustomization();
        bindLanguage();
        checkLatest();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Storage access may have just been granted, or the text pack changed.
        refreshCustomization();
        refreshUninstallButtons();
        refreshLanguage();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private Section bindSection(Kind kind, int cardId, int statusId, int progressId, int buttonId, int uninstallId, int badgeId) {
        Button uninstallButton = uninstallId == 0 ? null : findViewById(uninstallId);
        Section section = new Section(kind, findViewById(cardId), findViewById(statusId), findViewById(progressId),
                findViewById(buttonId), uninstallButton, findViewById(badgeId));
        section.button.setOnClickListener(v -> install(kind));
        section.button.setEnabled(false);
        if (uninstallButton != null) {
            uninstallButton.setOnClickListener(v -> confirmUninstall(kind));
            uninstallButton.setEnabled(false);
        }
        return section;
    }

    /** Where the packs are installed: /storage/emulated/0/FusionCore/&lt;package&gt;/BepInEx (no folder is created here). */
    private String bepInExPath() {
        return new File(new File(new File(Environment.getExternalStorageDirectory(), "FusionCore"), targetPackage),
                "BepInEx").getAbsolutePath();
    }

    private void checkLatest() {
        checked = false;
        retryButton.setVisibility(View.GONE);
        messageView.setText(R.string.translations_checking);
        for (Section section : sections.values()) {
            section.status.setText(R.string.translations_checking);
            section.button.setEnabled(false);
        }

        executor.execute(() -> {
            try {
                Map<Kind, Asset> assets = TranslationInstaller.fetchLatestAssets();
                runOnUiThread(() -> {
                    latest.clear();
                    latest.putAll(assets);
                    checked = true;
                    messageView.setText("");
                    refreshSections();
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to read the P5XTES releases", e);
                runOnUiThread(() -> {
                    messageView.setText(getString(R.string.translations_error_format, describe(e)));
                    retryButton.setVisibility(View.VISIBLE);
                    for (Section section : sections.values()) {
                        section.status.setText(R.string.translations_not_found);
                    }
                });
            }
        });
    }

    private void refreshSections() {
        for (Section section : sections.values()) {
            Asset asset = latest.get(section.kind);
            String installed = prefs.getString(prefKey(section.kind), null);

            if (section.kind == Kind.BUNDLE) {
                section.card.setVisibility(asset == null ? View.GONE : View.VISIBLE);
            }

            updateBadge(section, asset, installed);

            if (asset == null) {
                section.status.setText(section.kind == Kind.TEXTURE
                        ? R.string.translations_texture_unavailable : R.string.translations_not_found);
                section.button.setEnabled(false);
                section.button.setText(R.string.translations_action_download);
                continue;
            }

            String latestLine = getString(R.string.translations_latest_format, asset.name(),
                    asset.size() > 0 ? Formatter.formatShortFileSize(this, asset.size()) : "?");
            String installedLine = installed == null
                    ? getString(R.string.translations_not_installed)
                    : getString(R.string.translations_installed_format, installed);
            section.status.setText(latestLine + "\n" + installedLine);

            boolean upToDate = asset.name().equals(installed);
            section.button.setText(upToDate ? R.string.translations_action_reinstall : R.string.translations_action_download);
            section.button.setEnabled(!busy);
        }
        refreshUninstallButtons();
    }

    private void updateBadge(Section section, Asset asset, String installed) {
        if (section.badge == null) return;
        if (installed != null) {
            section.badge.setText(R.string.translations_badge_installed);
            section.badge.setTextColor(ContextCompat.getColor(this, R.color.p5x_white));
            section.badge.setBackgroundResource(R.drawable.bg_p5x_badge_installed);
        } else if (asset == null) {
            section.badge.setText(R.string.translations_badge_unavailable);
            section.badge.setTextColor(ContextCompat.getColor(this, R.color.p5x_text_muted));
            section.badge.setBackgroundResource(R.drawable.bg_p5x_badge_unavailable);
        } else {
            section.badge.setText(R.string.translations_badge_available);
            section.badge.setTextColor(ContextCompat.getColor(this, R.color.p5x_gold));
            section.badge.setBackgroundResource(R.drawable.bg_p5x_badge_available);
        }
    }

    private void install(Kind kind) {
        if (busy) return;
        Asset asset = latest.get(kind);
        if (asset == null || !checked) return;

        if (!hasStorageAccess()) {
            Toast.makeText(this, R.string.translations_storage_required, Toast.LENGTH_LONG).show();
            requestStorageAccess();
            return;
        }

        busy = true;
        Section section = sections.get(kind);
        for (Section s : sections.values()) s.button.setEnabled(false);
        refreshUninstallButtons();
        refreshLanguage();
        section.progress.setVisibility(View.VISIBLE);
        section.progress.setIndeterminate(true);
        messageView.setText(R.string.translations_starting_download);

        File bepInExDir = Utilities.getExternalFusionCoreDirectory(targetPackage, "BepInEx");
        executor.execute(() -> {
            try {
                TranslationInstaller.InstallResult result = TranslationInstaller.install(this, kind, asset,
                        bepInExDir, getCacheDir(), new TranslationInstaller.Listener() {
                            @Override
                            public void onDownloadProgress(long downloaded, long total) {
                                runOnUiThread(() -> showProgress(section, downloaded, total));
                            }

                            @Override
                            public void onExtracting() {
                                runOnUiThread(() -> {
                                    section.progress.setIndeterminate(true);
                                    messageView.setText(R.string.translations_extracting);
                                });
                            }
                        });
                prefs.edit().putString(prefKey(kind), asset.name()).apply();
                if (kind == Kind.TEXT) {
                    // remembered so uninstall removes exactly the files the pack placed
                    prefs.edit().putString(manifestKey(kind), String.join("\n", result.paths())).apply();
                }

                String done = getString(R.string.translations_done_format,
                        result.files(), String.join(", ", result.topLevelFolders()));
                if (result.replacedOld()) {
                    done += " " + getString(R.string.translations_texture_cleaned);
                }
                if (kind == Kind.TEXT) {
                    // The pack replaced the whole Text folder, including z_protagonista_es.json.
                    try {
                        ProtagonistName.reapplyAfterTextInstall(ProtagonistName.textDir(bepInExDir),
                                FusionSettings.getProtagonistFirst(this, targetPackage),
                                FusionSettings.getProtagonistLast(this, targetPackage));
                        done += " " + getString(R.string.translations_custom_reapplied);
                    } catch (Exception e) {
                        Log.w(TAG, "Could not regenerate the protagonist name dictionary", e);
                    }
                }
                if (kind == Kind.BUNDLE) {
                    done += " " + getString(R.string.translations_fasttranslator_ready);
                }
                String finalMessage = done;
                runOnUiThread(() -> finishInstall(section, finalMessage));
            } catch (Exception e) {
                Log.e(TAG, "Failed to install " + kind, e);
                runOnUiThread(() -> finishInstall(section, getString(R.string.translations_error_format, describe(e))));
            }
        });
    }

    // ------------------------------------------------------------------------------------------------
    // Uninstall
    // ------------------------------------------------------------------------------------------------

    private boolean installedOnDisk(Kind kind) {
        return hasStorageAccess() && TranslationInstaller.isInstalled(kind, new File(bepInExPath()));
    }

    private void refreshUninstallButtons() {
        for (Section section : sections.values()) {
            if (section.uninstall == null) continue;
            section.uninstall.setEnabled(!busy && installedOnDisk(section.kind));
        }
    }

    private String manifestKey(Kind kind) {
        return "files:" + targetPackage + "." + kind.name();
    }

    private List<String> readManifest(Kind kind) {
        String raw = prefs.getString(manifestKey(kind), "");
        return raw.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(raw.split("\n")));
    }

    private void confirmUninstall(Kind kind) {
        if (busy) return;
        if (!installedOnDisk(kind)) {
            messageView.setText(R.string.translations_uninstall_nothing);
            refreshUninstallButtons();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.translations_uninstall_title)
                .setMessage(kind == Kind.TEXTURE
                        ? R.string.translations_uninstall_texture_message
                        : R.string.translations_uninstall_text_message)
                .setPositiveButton(R.string.translations_uninstall_confirm, (dialog, which) -> uninstall(kind))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void uninstall(Kind kind) {
        if (busy) return;
        if (!hasStorageAccess()) {
            Toast.makeText(this, R.string.translations_storage_required, Toast.LENGTH_LONG).show();
            requestStorageAccess();
            return;
        }

        busy = true;
        for (Section s : sections.values()) s.button.setEnabled(false);
        refreshUninstallButtons();
        refreshLanguage();
        messageView.setText(R.string.translations_uninstalling);

        File bepInExDir = new File(bepInExPath());
        List<String> manifest = readManifest(kind);
        executor.execute(() -> {
            try {
                int removed = TranslationInstaller.uninstall(kind, bepInExDir, manifest);
                prefs.edit().remove(prefKey(kind)).remove(manifestKey(kind)).apply();
                runOnUiThread(() -> finishUninstall(getString(R.string.translations_uninstall_done_format, removed)));
            } catch (Exception e) {
                Log.e(TAG, "Failed to uninstall " + kind, e);
                runOnUiThread(() -> finishUninstall(getString(R.string.translations_error_format, describe(e))));
            }
        });
    }

    private void finishUninstall(String message) {
        busy = false;
        messageView.setText(message);
        if (checked) refreshSections(); else refreshUninstallButtons();
        refreshCustomization();   // name / ID options depend on the text pack being installed
        refreshLanguage();
    }

    private void showProgress(Section section, long downloaded, long total) {
        if (total > 0) {
            int percent = (int) Math.min(100, downloaded * 100 / total);
            section.progress.setIndeterminate(false);
            section.progress.setMax(100);
            section.progress.setProgress(percent);
            messageView.setText(getString(R.string.translations_downloading_format, percent,
                    Formatter.formatShortFileSize(this, downloaded), Formatter.formatShortFileSize(this, total)));
        } else {
            section.progress.setIndeterminate(true);
            messageView.setText(getString(R.string.translations_downloading_unknown_size_format,
                    Formatter.formatShortFileSize(this, downloaded)));
        }
    }

    private void finishInstall(Section section, String message) {
        busy = false;
        section.progress.setVisibility(View.GONE);
        messageView.setText(message);
        refreshSections();
        refreshCustomization();
        refreshLanguage();
    }

    private String prefKey(Kind kind) {
        return targetPackage + "." + kind.name();
    }

    // ------------------------------------------------------------------------------------------------
    // Protagonist name / hide ID (same behaviour as the Windows P5XTES Patcher)
    // ------------------------------------------------------------------------------------------------

    private void bindCustomization() {
        firstNameInput = findViewById(R.id.name_first);
        lastNameInput = findViewById(R.id.name_last);
        applyNameButton = findViewById(R.id.name_apply);
        nameDesc = findViewById(R.id.name_desc);
        nameStatus = findViewById(R.id.name_status);
        customHint = findViewById(R.id.custom_hint);
        hideIdSwitch = findViewById(R.id.hide_id_switch);

        nameDesc.setText(getString(R.string.translations_name_desc,
                ProtagonistName.BASE_FIRST_NAME, ProtagonistName.BASE_LAST_NAME));
        firstNameInput.setText(FusionSettings.getProtagonistFirst(this, targetPackage));
        lastNameInput.setText(FusionSettings.getProtagonistLast(this, targetPackage));

        applyNameButton.setOnClickListener(v -> applyProtagonistName());
        hideIdSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!updatingSwitch) setHideId(checked);
        });
        refreshCustomization();
    }

    private File textDir() {
        return ProtagonistName.textDir(new File(bepInExPath()));
    }

    private void refreshCustomization() {
        if (hideIdSwitch == null) return;
        boolean access = hasStorageAccess();
        File bepInExDir = new File(bepInExPath());
        // The name dictionary only makes sense with FastTranslator installed; the ID plugin only needs plugins/.
        boolean nameReady = access && FastTranslatorConfig.isInstalled(bepInExDir);
        boolean idReady = access && ProfileIdHider.isAvailable(bepInExDir);

        customHint.setVisibility(nameReady || idReady ? View.GONE : View.VISIBLE);
        customHint.setText(access ? R.string.translations_custom_need_text_pack : R.string.translations_storage_required);

        firstNameInput.setEnabled(nameReady);
        lastNameInput.setEnabled(nameReady);
        applyNameButton.setEnabled(nameReady && !busy);
        hideIdSwitch.setEnabled(idReady && !busy);
        nameStatus.setText(getString(R.string.translations_name_current_format,
                FusionSettings.getProtagonistFirst(this, targetPackage),
                FusionSettings.getProtagonistLast(this, targetPackage)));

        updatingSwitch = true;
        hideIdSwitch.setChecked(ProfileIdHider.getStatus(bepInExDir) == ProfileIdHider.Status.ACTIVE);
        updatingSwitch = false;
    }

    private void applyProtagonistName() {
        String first = String.valueOf(firstNameInput.getText()).replace(" ", "").trim();
        String last = String.valueOf(lastNameInput.getText()).replace(" ", "").trim();
        if (first.isEmpty() || last.isEmpty()) {
            messageView.setText(R.string.translations_name_empty);
            return;
        }
        String currentFirst = FusionSettings.getProtagonistFirst(this, targetPackage);
        String currentLast = FusionSettings.getProtagonistLast(this, targetPackage);
        if (first.equals(currentFirst) && last.equals(currentLast)) {
            messageView.setText(R.string.translations_name_same);
            return;
        }

        File dir = textDir();
        applyNameButton.setEnabled(false);
        executor.execute(() -> {
            try {
                // Writes z_protagonista_es.json (or deletes it when the default name is restored).
                ProtagonistName.apply(dir, first, last);
                FusionSettings.setProtagonistName(this, targetPackage, first, last);
                runOnUiThread(() -> {
                    firstNameInput.setText(first);
                    lastNameInput.setText(last);
                    messageView.setText(getString(R.string.translations_name_applied_format, first, last));
                    refreshCustomization();
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to apply the protagonist name", e);
                runOnUiThread(() -> {
                    messageView.setText(getString(R.string.translations_error_format, describe(e)));
                    refreshCustomization();
                });
            }
        });
    }

    private void setHideId(boolean hidden) {
        File bepInExDir = new File(bepInExPath());
        hideIdSwitch.setEnabled(false);
        executor.execute(() -> {
            try {
                // Extracts P5XProfileIDHider.dll from assets on the first activation, then .dll <-> .dll.bak.
                ProfileIdHider.setEnabled(this, bepInExDir, hidden);
                FusionSettings.setHideIdEnabled(this, targetPackage, hidden);
                runOnUiThread(() -> {
                    messageView.setText(hidden ? R.string.translations_hide_id_hidden : R.string.translations_hide_id_shown);
                    refreshCustomization();
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to change the ID visibility", e);
                runOnUiThread(() -> {
                    messageView.setText(getString(R.string.translations_error_format, describe(e)));
                    refreshCustomization();   // puts the switch back to the real on-disk state
                });
            }
        });
    }

    private static String describe(Exception e) {
        String message = e.getMessage();
        return message != null && !message.isEmpty() ? message : e.getClass().getSimpleName();
    }

    // ------------------------------------------------------------------------------------------------
    // Translation language (com.darkusze.p5xtes.fasttranslator.cfg: Enabled + TargetLanguage)
    // ------------------------------------------------------------------------------------------------

    private void bindLanguage() {
        languageNote = findViewById(R.id.language_note);
        languageChips.put("es", findViewById(R.id.language_es));
        languageChips.put("fr", findViewById(R.id.language_fr));
        languageChips.put("pt", findViewById(R.id.language_br));
        languageChips.put("it", findViewById(R.id.language_it));
        languageChips.put(FastTranslatorConfig.OFF, findViewById(R.id.language_off));
        for (Map.Entry<String, TextView> entry : languageChips.entrySet()) {
            entry.getValue().setOnClickListener(v -> setLanguage(entry.getKey()));
        }
    }

    private void refreshLanguage() {
        if (languageNote == null) return;

        File bepInExDir = new File(bepInExPath());
        boolean available = hasStorageAccess() && FastTranslatorConfig.isInstalled(bepInExDir);
        FastTranslatorConfig.State state = null;
        if (available) {
            try {
                state = FastTranslatorConfig.readState(bepInExDir);
            } catch (Exception e) {
                Log.w(TAG, "Could not read the FastTranslator config", e);
            }
        }
        // No .cfg yet (the game never ran): the plugin defaults are Enabled = true, TargetLanguage = es.
        if (state == null) state = new FastTranslatorConfig.State(true, "es");
        String selectedKey = state.enabled() ? FastTranslatorConfig.normalize(state.targetLanguage())
                : FastTranslatorConfig.OFF;
        // There is no EN chip: the Global build is English by default, so "play in English" is Off.
        if (!languageChips.containsKey(selectedKey)) selectedKey = FastTranslatorConfig.OFF;

        for (Map.Entry<String, TextView> entry : languageChips.entrySet()) {
            TextView chip = entry.getValue();
            chip.setSelected(available && selectedKey.equals(entry.getKey()));
            chip.setEnabled(available && !busy);
            chip.setAlpha(available ? 1f : 0.45f);
        }

        if (!available) {
            languageNote.setText(R.string.translations_language_unavailable);
        } else {
            languageNote.setText(getString(R.string.translations_language_current_format, languageLabel(selectedKey)));
        }
    }

    private void setLanguage(String language) {
        if (busy) return;

        File bepInExDir = new File(bepInExPath());
        if (!hasStorageAccess()) {
            Toast.makeText(this, R.string.translations_storage_required, Toast.LENGTH_LONG).show();
            requestStorageAccess();
            return;
        }
        if (!FastTranslatorConfig.isInstalled(bepInExDir)) {
            messageView.setText(R.string.translations_language_unavailable);
            return;
        }

        for (TextView chip : languageChips.values()) chip.setEnabled(false);
        executor.execute(() -> {
            try {
                // Off writes Enabled = false; the rest set Enabled = true and TargetLanguage (BR = pt).
                // Every write also enforces ImageScanInterval = 0, TextureScanInterval = 2.0, TextureScanBudget = 2.
                FastTranslatorConfig.applyLanguage(bepInExDir, language);
                String label = languageLabel(language);
                runOnUiThread(() -> {
                    messageView.setText(getString(R.string.translations_language_saved_format, label));
                    refreshLanguage();
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to change the translation language", e);
                runOnUiThread(() -> {
                    messageView.setText(getString(R.string.translations_language_failed, describe(e)));
                    refreshLanguage();
                });
            }
        });
    }

    private String languageLabel(String language) {
        TextView chip = languageChips.get(language);
        return chip != null ? chip.getText().toString() : language;
    }

    private boolean hasStorageAccess() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager();
    }

    private void requestStorageAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
        intent.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception inner) {
                Log.e(TAG, "Failed to open all-files access settings", inner);
                Toast.makeText(this, R.string.selector_storage_permission_open_failed, Toast.LENGTH_LONG).show();
            }
        }
    }
}
