package dev.allofus.fusioncore.tools;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Edits BepInEx/config/com.darkusze.p5xtes.fasttranslator.cfg, the config file P5XTES.FastTranslator
 * creates for itself (BepInEx derives the name from the plugin GUID).
 * <p>
 * The language selector writes:
 * <ul>
 *   <li>{@code [General] Enabled = true/false}: "Off" disables the plugin, the rest enable it.</li>
 *   <li>{@code [General] TargetLanguage = es|fr|pt|it}: translation target. It also chooses the
 *   {@code Translation/<lang>/} folder and the {@code sustituciones_<lang>.json} /
 *   {@code regex_<lang>.json} names, so only the shipped ES dictionary pack is complete; the other
 *   languages rely on the automatic translator. There is no EN option: the Global build is already
 *   English by default, so "play in English" is Off (Enabled = false).</li>
 * </ul>
 * Every write also enforces the Android texture settings ({@code [Textures] ImageScanInterval = 0},
 * {@code TextureScanInterval = 2.0}, {@code TextureScanBudget = 2}): sprite stability and low memory use.
 * <p>
 * Only the needed keys are touched; everything else BepInEx wrote (comments, other sections) is kept.
 * A missing file is only created once the plugin is installed: a partial file is safe because BepInEx
 * fills in the remaining keys with their defaults on the next save.
 */
public final class FastTranslatorConfig {
    /** Chip key for the "Off" option (same convention as the old XUnity selector). */
    public static final String OFF = "";
    public static final String CONFIG_NAME = "com.darkusze.p5xtes.fasttranslator.cfg";

    private static final String SECTION_GENERAL = "General";
    private static final String SECTION_TEXTURES = "Textures";

    private FastTranslatorConfig() {}

    /** BepInEx/config/com.darkusze.p5xtes.fasttranslator.cfg */
    public static File configFile(File bepInExDir) {
        return new File(new File(bepInExDir, "config"), CONFIG_NAME);
    }

    /** True when the FastTranslator binary is in BepInEx/plugins/. */
    public static boolean isInstalled(File bepInExDir) {
        return new File(new File(bepInExDir, "plugins"), "P5XTES.FastTranslator.dll").isFile();
    }

    /** Snapshot of the keys the selector needs. Defaults match the plugin (Enabled true, es). */
    public record State(boolean enabled, String targetLanguage) {}

    /** Current values, or null when the .cfg does not exist yet (the plugin has never run). */
    public static State readState(File bepInExDir) throws IOException {
        File file = configFile(bepInExDir);
        if (!file.isFile()) return null;
        List<String> lines = readLines(file);
        String enabled = findValue(lines, SECTION_GENERAL, "Enabled");
        String language = findValue(lines, SECTION_GENERAL, "TargetLanguage");
        boolean isEnabled = enabled == null || !enabled.trim().equalsIgnoreCase("false");
        String target = language == null ? "es" : language.trim();
        return new State(isEnabled, target);
    }

    /**
     * Applies the selected language and the Android texture settings.
     * OFF only flips Enabled to false: TargetLanguage is remembered for when the user turns it back on.
     */
    public static void applyLanguage(File bepInExDir, String language) throws IOException {
        if (!isInstalled(bepInExDir)) {
            throw new IOException("P5XTES.FastTranslator.dll is not installed in BepInEx/plugins");
        }
        boolean enabled = !OFF.equals(language);
        Map<String, String> values = new LinkedHashMap<>();
        values.put(SECTION_GENERAL + "|Enabled", Boolean.toString(enabled));
        if (enabled) values.put(SECTION_GENERAL + "|TargetLanguage", language);
        writeWithTextureDefaults(bepInExDir, values);
    }

    /** Enforces the Android texture settings, keeping every other value of the file. */
    public static void ensureAndroidDefaults(File bepInExDir) throws IOException {
        if (!isInstalled(bepInExDir)) return;
        writeWithTextureDefaults(bepInExDir, new LinkedHashMap<>());
    }

    // --------------------------------------------------------------------------------------------
    // INI editing
    // --------------------------------------------------------------------------------------------

    private static void writeWithTextureDefaults(File bepInExDir, Map<String, String> values) throws IOException {
        values.put(SECTION_TEXTURES + "|ImageScanInterval", "0");
        values.put(SECTION_TEXTURES + "|TextureScanInterval", "2.0");
        values.put(SECTION_TEXTURES + "|TextureScanBudget", "2");

        File file = configFile(bepInExDir);
        boolean exists = file.isFile();
        List<String> lines = exists ? readLines(file) : new ArrayList<>();
        String nl = exists ? detectNewline(file) : "\n";

        for (Map.Entry<String, String> entry : values.entrySet()) {
            int split = entry.getKey().indexOf('|');
            String section = entry.getKey().substring(0, split);
            String key = entry.getKey().substring(split + 1);
            setValue(lines, section, key, entry.getValue());
        }
        writeAtomic(file, String.join(nl, lines) + nl);
    }

    /** Replaces "Key = value" inside [section], adding the key or the section only when missing. */
    private static void setValue(List<String> lines, String section, String key, String value) {
        int start = -1;
        int end = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (!isSectionHeader(line)) continue;
            if (line.equalsIgnoreCase("[" + section + "]")) {
                start = i;
            } else if (start >= 0) {
                end = i;
                break;
            }
        }
        if (start < 0) {
            // The section does not exist: append it at the end.
            if (!lines.isEmpty() && !lines.get(lines.size() - 1).trim().isEmpty()) lines.add("");
            lines.add("[" + section + "]");
            lines.add(key + " = " + value);
            return;
        }
        for (int i = start + 1; i < end; i++) {
            String trimmed = lines.get(i).trim();
            if (isComment(trimmed) || !trimmed.contains("=")) continue;
            String name = trimmed.substring(0, trimmed.indexOf('=')).trim();
            if (name.equalsIgnoreCase(key)) {
                lines.set(i, key + " = " + value);
                return;
            }
        }
        // Insert right before the next section so the new key stays inside this one.
        lines.add(end, key + " = " + value);
    }

    /** Reads a value; null when the section or the key is missing. */
    private static String findValue(List<String> lines, String section, String key) {
        boolean inSection = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (isSectionHeader(trimmed)) {
                inSection = trimmed.equalsIgnoreCase("[" + section + "]");
                continue;
            }
            if (!inSection || isComment(trimmed) || !trimmed.contains("=")) continue;
            String name = trimmed.substring(0, trimmed.indexOf('=')).trim();
            if (name.equalsIgnoreCase(key)) {
                return trimmed.substring(trimmed.indexOf('=') + 1).trim();
            }
        }
        return null;
    }

    private static boolean isSectionHeader(String trimmed) {
        return trimmed.startsWith("[") && trimmed.endsWith("]");
    }

    private static boolean isComment(String trimmed) {
        return trimmed.startsWith("#") || trimmed.startsWith(";");
    }

    private static List<String> readLines(File file) throws IOException {
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\r\n|\n|\r", -1)) lines.add(line);
        // A trailing newline produces a last empty element that join() would duplicate.
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
        return lines;
    }

    private static String detectNewline(File file) throws IOException {
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        return text.contains("\r\n") ? "\r\n" : "\n";
    }

    private static void writeAtomic(File file, String content) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Cannot create folder " + parent.getAbsolutePath());
        }
        File temp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (OutputStream out = new FileOutputStream(temp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        if (file.isFile() && !file.delete()) {
            temp.delete();
            throw new IOException("Could not replace " + file.getAbsolutePath());
        }
        if (!temp.renameTo(file)) {
            temp.delete();
            throw new IOException("Could not rename " + temp.getAbsolutePath());
        }
    }

    /** Normalises languages written by other tools ("pt-BR", "ES", ...) to a selector key. */
    public static String normalize(String value) {
        if (value == null) return OFF;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        int dash = normalized.indexOf('-');
        if (dash > 0) normalized = normalized.substring(0, dash);
        return normalized;
    }
}
