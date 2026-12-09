package dev.allofus.fusioncore.tools;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Protagonist name for P5XTES.FastTranslator (same dictionary as the Windows P5XTES Patcher, section 3).
 * <p>
 * FastTranslator reads every {@code .json} of {@code Translation/<lang>/Text/} as a
 * {@code {"original": "translation"}} dictionary, so the custom name is materialised as a JSON file
 * instead of editing {@code General.txt} / {@code _Substitutions.txt} (the XUnity files are gone).
 * <p>
 * The file name starts with {@code z_} so the plugin loads it last, alphabetically after the rest of
 * the pack: its entries win over any other dictionary without touching the shipped files.
 */
public final class ProtagonistName {
    /** Names the text pack ships with. */
    public static final String BASE_FIRST_NAME = "Nagisa";
    public static final String BASE_LAST_NAME = "Kamisiro";

    /** The z_ prefix keeps this dictionary last in the alphabetical load order. */
    public static final String FILE_NAME = "z_protagonista_es.json";

    private ProtagonistName() {}

    /** BepInEx/Translation/es/Text */
    public static File textDir(File bepInExDir) {
        return new File(new File(new File(bepInExDir, "Translation"), "es"), "Text");
    }

    public static File nameFile(File textDir) {
        return new File(textDir, FILE_NAME);
    }

    public static boolean isNameCustomized(File textDir) {
        return nameFile(textDir).isFile();
    }

    /**
     * Writes the name dictionary, or deletes it when the names are the default ones (nothing to replace).
     * The values are the full "First Last" name and its two parts, so complete names and bare
     * first/last mentions are both caught.
     */
    public static void apply(File textDir, String first, String last) throws IOException {
        if (first == null || last == null || first.trim().isEmpty() || last.trim().isEmpty()) {
            throw new IOException("The protagonist first and last name are required");
        }
        first = first.replace(" ", "").trim();
        last = last.replace(" ", "").trim();

        File file = nameFile(textDir);
        if (first.equals(BASE_FIRST_NAME) && last.equals(BASE_LAST_NAME)) {
            if (file.isFile() && !file.delete()) {
                throw new IOException("Could not delete " + file.getAbsolutePath());
            }
            return;
        }

        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Cannot create folder " + parent.getAbsolutePath());
        }

        String json;
        try {
            json = new JSONObject()
                    .put(BASE_FIRST_NAME + " " + BASE_LAST_NAME, first + " " + last)
                    .put(BASE_FIRST_NAME, first)
                    .put(BASE_LAST_NAME, last)
                    .toString();
        } catch (org.json.JSONException e) {
            throw new IOException("Could not build the protagonist dictionary", e);
        }
        // UTF-8 without BOM, like the Windows patcher
        writeUtf8(file, json);
    }

    /**
     * Puts the user's name back after installing or updating the text pack: the pack replaces the whole
     * Text folder, so the dictionary has to be regenerated from the saved settings.
     */
    public static void reapplyAfterTextInstall(File textDir, String first, String last) throws IOException {
        apply(textDir, first, last);
    }

    private static void writeUtf8(File file, String text) throws IOException {
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
