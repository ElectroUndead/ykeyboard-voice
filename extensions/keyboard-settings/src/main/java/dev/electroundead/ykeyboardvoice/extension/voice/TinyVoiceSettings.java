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
 * Voice preferences for YKeyboard Voice (TinyASR): recognition mode, spoken language,
 * insert target (modal preview vs direct into input field), and panel customization JSON.
 */
public final class TinyVoiceSettings {

    public static final String MODE_STREAM = "stream";
    public static final String MODE_AFTER_STOP = "after_stop";

    public static final String LANG_AUTO = "auto";
    public static final String LANG_RU = "ru";
    public static final String LANG_EN = "en";
    public static final String LANG_UK = "uk";

    public static final String INSERT_TARGET_MODAL = "modal";
    public static final String INSERT_TARGET_EDITOR = "editor";

    private static final String PREFS = "ykeyboard_voice_settings";
    private static final String KEY_MODE = "mode";
    private static final String KEY_LANG = "language";
    private static final String KEY_INSERT_TARGET = "insert_target";
    private static final String KEY_PANEL_CONFIG = "panel_config_json";
    private static final String KEY_PANEL_HINT_SEEN = "panel_hint_seen";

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

    public static String getInsertTarget(Context context) {
        String target = prefs(context).getString(KEY_INSERT_TARGET, INSERT_TARGET_MODAL);
        return INSERT_TARGET_EDITOR.equals(target) ? INSERT_TARGET_EDITOR : INSERT_TARGET_MODAL;
    }

    public static void setInsertTarget(Context context, String target) {
        prefs(context).edit()
                .putString(KEY_INSERT_TARGET,
                        INSERT_TARGET_EDITOR.equals(target) ? INSERT_TARGET_EDITOR : INSERT_TARGET_MODAL)
                .apply();
    }

    public static boolean isDirectEditorInsert(Context context) {
        return INSERT_TARGET_EDITOR.equals(getInsertTarget(context));
    }

    public static VoicePanelConfig getPanelConfig(Context context) {
        if (context == null) {
            return VoicePanelConfig.defaultConfig();
        }
        String json = prefs(context).getString(KEY_PANEL_CONFIG, null);
        return VoicePanelConfig.fromJson(json);
    }

    public static void setPanelConfig(Context context, VoicePanelConfig config) {
        if (context == null || config == null) {
            return;
        }
        prefs(context).edit().putString(KEY_PANEL_CONFIG, config.toJson()).apply();
    }

    public static boolean isPanelHintSeen(Context context) {
        return context != null && prefs(context).getBoolean(KEY_PANEL_HINT_SEEN, false);
    }

    public static void setPanelHintSeen(Context context, boolean seen) {
        if (context == null) {
            return;
        }
        prefs(context).edit().putBoolean(KEY_PANEL_HINT_SEEN, seen).apply();
    }

    public static String formatLangShort(String code) {
        if (LANG_RU.equalsIgnoreCase(code)) return "RU";
        if (LANG_EN.equalsIgnoreCase(code)) return "EN";
        if (LANG_UK.equalsIgnoreCase(code)) return "UK";
        return "Авто";
    }

    public static String formatLangFull(String code) {
        if (LANG_RU.equalsIgnoreCase(code)) return "Русский";
        if (LANG_EN.equalsIgnoreCase(code)) return "English";
        if (LANG_UK.equalsIgnoreCase(code)) return "Українська";
        return "Авто (TinyLID)";
    }
}
