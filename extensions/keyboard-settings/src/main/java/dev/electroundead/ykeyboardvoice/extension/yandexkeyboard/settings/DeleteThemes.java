/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.yandexkeyboard.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * «Удалить темы» on the themes screen: removes downloaded themes and pictures no remaining
 * theme uses. Downloaded themes live as repeated field-4 entries in the proto DataStore at
 * {@code files/datastore/keyboard_themes}; pictures are files in {@code files/background_images}
 * named by theme id; the selected theme is {@code theme_id} in
 * {@code files/datastore/theme_settings.preferences_pb}. The app caches both files in memory,
 * so the main process is restarted after the edit.
 *
 * <p>The confirmation dialog is hosted by Passport's transparent stub activity
 * ({@link #HOST_ACTIVITY}, stock-declared in the {@code :passport} process). The patch hooks
 * its {@code onCreate} to call {@link #onCreate(Activity)}; a home-grown activity would not
 * open on a root install, where the stock manifest is kept as-is.
 */
@SuppressWarnings("unused")
public final class DeleteThemes {

    private static final int DOWNLOADED_THEME_FIELD = 4;
    /** Keep in sync with {@code HOST_ACTIVITY} in DeleteThemesPatch. */
    private static final String HOST_ACTIVITY =
            "com.yandex.passport.internal.ui.sloth.ebs.StubBiometricActivity";
    private static final String CONFIRM_EXTRA = "ykeyboard_delete_themes";

    private DeleteThemes() {
    }

    /** The button's click callback. The patch registers the app's callback interface for it. */
    public static Object click() {
        return new Click();
    }

    public static final class Click {
        public Object invoke() {
            Context context = currentContext();
            if (context != null) {
                context.startActivity(new Intent()
                        .setClassName(context, HOST_ACTIVITY)
                        .putExtra(CONFIRM_EXTRA, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS));
            }
            return null;
        }
    }

    /**
     * Called from the host's {@code onCreate} right after {@code super.onCreate}. Shows the
     * confirmation when the button opened the host; otherwise just finishes it, as the stub did.
     */
    public static void onCreate(Activity activity) {
        if (!activity.getIntent().getBooleanExtra(CONFIRM_EXTRA, false)) {
            activity.finish();
            return;
        }
        boolean nightMode = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        new AlertDialog.Builder(activity, nightMode
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("Удалить темы")
                .setMessage("Удалить скачанные темы и их картинки? Свои темы останутся. Клавиатура перезапустится.")
                .setPositiveButton("Удалить", (dialog, which) -> deleteAndRestart(activity))
                .setNegativeButton("Отмена", (dialog, which) -> activity.finish())
                .setOnCancelListener(dialog -> activity.finish())
                .show();
    }

    /**
     * Runs in the host's {@code :passport} process: stop the main process first so its in-memory
     * DataStore cannot write the old themes back, edit the files, then reopen the settings from
     * this visible activity (a background process could not start them) and exit.
     */
    private static void deleteAndRestart(Activity activity) {
        killMainProcess(activity);
        int removedThemes;
        try {
            removedThemes = deleteDownloadedThemes(activity.getFilesDir());
        } catch (IOException e) {
            removedThemes = -1;
        }
        Toast.makeText(activity,
                removedThemes < 0 ? "Не удалось удалить темы"
                        : removedThemes == 0 ? "Скачанных тем нет" : "Темы удалены",
                Toast.LENGTH_SHORT).show();
        Intent settings = new Intent()
                .setClassName(activity.getPackageName(), "com.android.inputmethod.latin.settings.SettingsActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                // Back to the themes screen, as the setup wizard opens it.
                .putExtra("open_themes_screen", true)
                .putExtra("themes_screen_source", "ykeyboard");
        activity.startActivity(settings);
        activity.finish();
        new Handler(Looper.getMainLooper()).postDelayed(() -> Process.killProcess(Process.myPid()), 1500);
    }

    private static void killMainProcess(Activity activity) {
        android.app.ActivityManager manager =
                (android.app.ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> running = manager.getRunningAppProcesses();
        if (running == null) {
            return;
        }
        for (android.app.ActivityManager.RunningAppProcessInfo process : running) {
            if (process.processName.equals(activity.getPackageName())) {
                Process.killProcess(process.pid);
            }
        }
        try {
            Thread.sleep(300);
        } catch (InterruptedException ignored) {
            // Continue with the deletion anyway.
        }
    }

    /** @return how many downloaded themes were removed from the DataStore. */
    static int deleteDownloadedThemes(File filesDir) throws IOException {
        File themesStore = new File(filesDir, "datastore/keyboard_themes");
        if (!themesStore.isFile()) {
            return 0;
        }
        byte[] storeBytes = Files.readAllBytes(themesStore.toPath());

        ByteArrayOutputStream keptEntries = new ByteArrayOutputStream();
        ByteArrayOutputStream removedEntries = new ByteArrayOutputStream();
        int removedCount = 0;
        int offset = 0;
        while (offset < storeBytes.length) {
            int entryStart = offset;
            long fieldKey = readVarint(storeBytes, offset);
            offset = skipVarint(storeBytes, offset);
            offset = skipFieldValue(storeBytes, offset, (int) (fieldKey & 7));
            if ((int) (fieldKey >>> 3) == DOWNLOADED_THEME_FIELD) {
                removedEntries.write(storeBytes, entryStart, offset - entryStart);
                removedCount++;
            } else {
                keptEntries.write(storeBytes, entryStart, offset - entryStart);
            }
        }
        if (removedCount == 0) {
            return 0;
        }

        byte[] keptBytes = keptEntries.toByteArray();
        // Latin-1 keeps a 1:1 byte mapping, so substring searches over the raw store are safe.
        String keptText = new String(keptBytes, StandardCharsets.ISO_8859_1);
        String removedText = new String(removedEntries.toByteArray(), StandardCharsets.ISO_8859_1);

        deleteOrphanedPictures(new File(filesDir, "background_images"), keptText);
        resetSelectedTheme(new File(filesDir, "datastore/theme_settings.preferences_pb"), keptText, removedText);

        try (FileOutputStream out = new FileOutputStream(themesStore)) {
            out.write(keptBytes);
        }
        return removedCount;
    }

    /** Deletes every picture whose file-name id no kept theme references anymore. */
    private static void deleteOrphanedPictures(File imagesDir, String keptText) {
        File[] pictures = imagesDir.listFiles();
        if (pictures == null) {
            return;
        }
        for (File picture : pictures) {
            String fileName = picture.getName();
            int extensionDot = fileName.lastIndexOf('.');
            String pictureId = extensionDot > 0 ? fileName.substring(0, extensionDot) : fileName;
            if (!keptText.contains(pictureId)) {
                picture.delete();
            }
        }
    }

    /** Drops the {@code theme_id} entry when it pointed at a removed theme. */
    private static void resetSelectedTheme(File preferences, String keptText, String removedText) throws IOException {
        if (!preferences.isFile()) {
            return;
        }
        byte[] preferenceBytes = Files.readAllBytes(preferences.toPath());
        ByteArrayOutputStream rewritten = new ByteArrayOutputStream();
        boolean droppedSelection = false;
        int offset = 0;
        while (offset < preferenceBytes.length) {
            int entryStart = offset;
            long fieldKey = readVarint(preferenceBytes, offset);
            offset = skipVarint(preferenceBytes, offset);
            offset = skipFieldValue(preferenceBytes, offset, (int) (fieldKey & 7));
            String entryText = new String(preferenceBytes, entryStart, offset - entryStart, StandardCharsets.ISO_8859_1);
            if ((fieldKey >>> 3) == 1 && entryText.contains("theme_id")) {
                String selectedTheme = readEntryStringValue(preferenceBytes, entryStart, offset);
                if (selectedTheme != null && removedText.contains(selectedTheme) && !keptText.contains(selectedTheme)) {
                    droppedSelection = true;
                    continue;
                }
            }
            rewritten.write(preferenceBytes, entryStart, offset - entryStart);
        }
        if (!droppedSelection) {
            return;
        }
        try (FileOutputStream out = new FileOutputStream(preferences)) {
            out.write(rewritten.toByteArray());
        }
    }

    /** The string of a preference entry: {@code entry { 1: key, 2: Value { 5: string } }}. */
    private static String readEntryStringValue(byte[] bytes, int start, int end) {
        int offset = skipVarint(bytes, start);
        int entryLength = (int) readVarint(bytes, offset);
        offset = skipVarint(bytes, offset);
        int entryEnd = offset + entryLength;
        while (offset < entryEnd) {
            long fieldKey = readVarint(bytes, offset);
            offset = skipVarint(bytes, offset);
            if ((fieldKey >>> 3) == 2 && (fieldKey & 7) == 2) {
                int valueLength = (int) readVarint(bytes, offset);
                offset = skipVarint(bytes, offset);
                int valueEnd = offset + valueLength;
                while (offset < valueEnd) {
                    long valueKey = readVarint(bytes, offset);
                    offset = skipVarint(bytes, offset);
                    if ((valueKey >>> 3) == 5 && (valueKey & 7) == 2) {
                        int stringLength = (int) readVarint(bytes, offset);
                        offset = skipVarint(bytes, offset);
                        return new String(bytes, offset, stringLength, StandardCharsets.UTF_8);
                    }
                    offset = skipFieldValue(bytes, offset, (int) (valueKey & 7));
                }
                return null;
            }
            offset = skipFieldValue(bytes, offset, (int) (fieldKey & 7));
        }
        return null;
    }

    private static long readVarint(byte[] bytes, int offset) {
        long value = 0;
        int shift = 0;
        while (true) {
            byte current = bytes[offset++];
            value |= (long) (current & 0x7f) << shift;
            if ((current & 0x80) == 0) {
                return value;
            }
            shift += 7;
        }
    }

    private static int skipVarint(byte[] bytes, int offset) {
        while ((bytes[offset++] & 0x80) != 0) {
            // One iteration per continuation byte.
        }
        return offset;
    }

    private static int skipFieldValue(byte[] bytes, int offset, int wireType) {
        switch (wireType) {
            case 0:
                return skipVarint(bytes, offset);
            case 1:
                return offset + 8;
            case 2:
                int length = (int) readVarint(bytes, offset);
                return skipVarint(bytes, offset) + length;
            case 5:
                return offset + 4;
            default:
                throw new IllegalStateException("Unsupported wire type " + wireType);
        }
    }

    private static Context currentContext() {
        try {
            return (Context) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
        } catch (Exception ignored) {
            return null;
        }
    }
}
