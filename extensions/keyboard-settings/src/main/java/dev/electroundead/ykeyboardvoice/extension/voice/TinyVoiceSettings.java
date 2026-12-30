/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Voice preferences for the TinyASR modal: recognition mode (live streaming
 * vs whole-utterance after stop, mirroring the Gboard/SwiftKey mods) and the
 * spoken language (auto-detected by TinyLID, or forced ru/en/uk).
 */
public final class TinyVoiceSettings {

    public static final String MODE_STREAM = "stream";
    public static final String MODE_AFTER_STOP = "after_stop";

    public static final String LANG_AUTO = "auto";
    public static final String LANG_RU = "ru";
    public static final String LANG_EN = "en";
    public static final String LANG_UK = "uk";

    private static final String PREFS = "ykeyboard_voice_settings";
    private static final String KEY_MODE = "mode";
    private static final String KEY_LANG = "language";

    private TinyVoiceSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getMode(Context context) {
        String mode = prefs(context).getString(KEY_MODE, MODE_STREAM);
        return MODE_AFTER_STOP.equals(mode) ? MODE_AFTER_STOP : MODE_STREAM;
    }

    public static void setMode(Context context, String mode) {
        prefs(context).edit()
                .putString(KEY_MODE, MODE_AFTER_STOP.equals(mode) ? MODE_AFTER_STOP : MODE_STREAM)
                .apply();
    }

    public static boolean isStreamMode(Context context) {
        return MODE_STREAM.equals(getMode(context));
    }

    public static String getLanguage(Context context) {
        String lang = prefs(context).getString(KEY_LANG, LANG_AUTO);
        if (lang == null) {
            return LANG_AUTO;
        }
        switch (lang) {
            case LANG_RU:
            case LANG_EN:
            case LANG_UK:
                return lang;
            default:
                return LANG_AUTO;
        }
    }

    public static void setLanguage(Context context, String language) {
        String value = language;
        if (!LANG_RU.equals(value) && !LANG_EN.equals(value) && !LANG_UK.equals(value)) {
            value = LANG_AUTO;
        }
        prefs(context).edit().putString(KEY_LANG, value).apply();
    }
}
