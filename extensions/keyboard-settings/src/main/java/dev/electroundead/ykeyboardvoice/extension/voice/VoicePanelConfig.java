/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure-Java data model for the customizable YKeyboard Voice dictation panel.
 * Supports presets, one-handed docking, continuous width/height/bottom-offset bounds,
 * indicator/surface/accent styles, two customizable action rows, and JSON round-trip.
 */
public final class VoicePanelConfig {
    public static final int SCHEMA_VERSION = 2;
    public static final int MAX_ROW_ACTIONS = 6;

    // Action IDs (15 real working actions for YKeyboard TinyASR)
    public static final String ACTION_SELECT = "select";
    public static final String ACTION_COPY = "copy";
    public static final String ACTION_PASTE = "paste";
    public static final String ACTION_CLEAR = "clear";
    public static final String ACTION_CLEAR_ALL = "clear_all";
    public static final String ACTION_LANGUAGE = "language";
    public static final String ACTION_INSERT_TARGET = "insert_target";
    public static final String ACTION_NEWLINE = "newline";
    public static final String ACTION_SEND = "send";
    public static final String ACTION_PUNCTUATION = "punctuation";
    public static final String ACTION_BACKSPACE_WORD = "backspace_word";
    public static final String ACTION_CANCEL = "cancel";
    public static final String ACTION_DONE = "done";
    public static final String ACTION_SETTINGS = "settings";
    public static final String ACTION_ONE_HAND = "one_hand";

    // Presets
    public static final String PRESET_STANDARD = "standard";
    public static final String PRESET_MINIMAL = "minimal";
    public static final String PRESET_EDITOR = "editor";
    public static final String PRESET_ONE_HAND = "one_hand";
    public static final String PRESET_CUSTOM = "custom";

    public static final String[] PRESET_IDS = {
            PRESET_STANDARD, PRESET_MINIMAL, PRESET_EDITOR, PRESET_ONE_HAND
    };

    // Hand modes (docking + side rail)
    public static final String HAND_FULL = "full";
    public static final String HAND_LEFT = "left";
    public static final String HAND_RIGHT = "right";

    public static final String[] HAND_MODE_IDS = {
            HAND_FULL, HAND_LEFT, HAND_RIGHT
    };

    // Continuous sizing bounds
    public static final int WIDTH_MIN = 70;
    public static final int WIDTH_MAX = 100;
    public static final int WIDTH_ONE_HAND_MAX = 86;
    public static final int WIDTH_ONE_HAND_DEFAULT = 80;
    public static final int WIDTH_DEFAULT = 100;

    public static final int HEIGHT_SCALE_MIN = 75;
    public static final int HEIGHT_SCALE_MAX = 135;
    public static final int HEIGHT_SCALE_COMPACT = 82;
    public static final int HEIGHT_SCALE_STANDARD = 100;
    public static final int HEIGHT_SCALE_TALL = 122;

    public static final int BOTTOM_OFFSET_MIN = 0;
    public static final int BOTTOM_OFFSET_MAX = 64;

    // Heights (quick chips & compatibility)
    public static final String HEIGHT_COMPACT = "compact";
    public static final String HEIGHT_STANDARD = "standard";
    public static final String HEIGHT_TALL = "tall";

    public static final String[] HEIGHT_IDS = {
            HEIGHT_COMPACT, HEIGHT_STANDARD, HEIGHT_TALL
    };

    // Recording indicator style
    public static final String INDICATOR_CAPSULE = "capsule";
    public static final String INDICATOR_MINIMAL = "minimal";
    public static final String INDICATOR_AURORA = "aurora";
    public static final String INDICATOR_BUTTON = "button";

    public static final String[] INDICATOR_IDS = {
            INDICATOR_CAPSULE, INDICATOR_MINIMAL, INDICATOR_AURORA, INDICATOR_BUTTON
    };

    // Pause position
    public static final String PAUSE_POS_LEFT = "left";
    public static final String PAUSE_POS_CENTER = "center";
    public static final String PAUSE_POS_RIGHT = "right";

    public static final String[] PAUSE_POS_IDS = {
            PAUSE_POS_LEFT, PAUSE_POS_CENTER, PAUSE_POS_RIGHT
    };

    // Pause size
    public static final String PAUSE_SIZE_S = "s";
    public static final String PAUSE_SIZE_M = "m";
    public static final String PAUSE_SIZE_L = "l";

    public static final String[] PAUSE_SIZE_IDS = {
            PAUSE_SIZE_S, PAUSE_SIZE_M, PAUSE_SIZE_L
    };

    // Surface style
    public static final String SURFACE_CARD = "card";
    public static final String SURFACE_GLASS = "glass";
    public static final String SURFACE_CAPSULE = "capsule";

    public static final String[] SURFACE_IDS = {
            SURFACE_CARD, SURFACE_GLASS, SURFACE_CAPSULE
    };

    // Action button label style
    public static final String BUTTON_STYLE_AUTO = "auto";
    public static final String BUTTON_STYLE_TEXT = "text";
    public static final String BUTTON_STYLE_ICONS = "icons";

    public static final String[] BUTTON_STYLE_IDS = {
            BUTTON_STYLE_AUTO, BUTTON_STYLE_TEXT, BUTTON_STYLE_ICONS
    };

    // Accent colors
    public static final String ACCENT_THEME = "theme";
    public static final String ACCENT_RED = "red";
    public static final String ACCENT_BLUE = "blue";
    public static final String ACCENT_EMERALD = "emerald";
    public static final String ACCENT_VIOLET = "violet";
    public static final String ACCENT_AMBER = "amber";

    public static final String[] ACCENT_IDS = {
            ACCENT_THEME, ACCENT_RED, ACCENT_BLUE, ACCENT_EMERALD, ACCENT_VIOLET, ACCENT_AMBER
    };

    public static final class ActionMeta {
        public final String id;
        public final String label;
        public final String shortLabel;
        public final boolean compactIcon;
        public final boolean primaryAccent;

        public ActionMeta(String id, String label, String shortLabel, boolean compactIcon, boolean primaryAccent) {
            this.id = id;
            this.label = label;
            this.shortLabel = shortLabel;
            this.compactIcon = compactIcon;
            this.primaryAccent = primaryAccent;
        }
    }

    public static final ActionMeta[] ALL_ACTIONS = {
            new ActionMeta(ACTION_SELECT, "Выделить", "Выделить", false, false),
            new ActionMeta(ACTION_COPY, "Копировать", "Копировать", false, false),
            new ActionMeta(ACTION_PASTE, "Вставить", "Вставить", false, false),
            new ActionMeta(ACTION_CLEAR, "Стереть", "Стереть", false, false),
            new ActionMeta(ACTION_CLEAR_ALL, "Очистить всё", "Очистить", false, false),
            new ActionMeta(ACTION_LANGUAGE, "Язык", "Язык", false, false),
            new ActionMeta(ACTION_INSERT_TARGET, "В поле / В окно", "\u2191 В поле", false, false),
            new ActionMeta(ACTION_NEWLINE, "Перенос строки", "\u21b5", true, false),
            new ActionMeta(ACTION_SEND, "Отправить", "Отправить", false, false),
            new ActionMeta(ACTION_PUNCTUATION, "Точка / Запятая", ". ,", false, false),
            new ActionMeta(ACTION_BACKSPACE_WORD, "Удалить слово", "\u232b", true, false),
            new ActionMeta(ACTION_ONE_HAND, "Одна рука", "1 рука", false, false),
            new ActionMeta(ACTION_CANCEL, "Отмена", "Отмена", false, false),
            new ActionMeta(ACTION_DONE, "Готово", "Готово", false, true),
            new ActionMeta(ACTION_SETTINGS, "Настройки", "Настройки", false, false)
    };

    public static String formatInsertTargetLabel(boolean directEditorInsert) {
        return directEditorInsert ? "\u2191 В поле" : "\u2193 В окно";
    }

    private static final Map<String, ActionMeta> ACTION_MAP = new LinkedHashMap<>();

    static {
        for (ActionMeta meta : ALL_ACTIONS) {
            ACTION_MAP.put(meta.id, meta);
        }
    }

    public String presetId = PRESET_STANDARD;
    public String heightPreset = HEIGHT_STANDARD;
    public String handMode = HAND_FULL;
    public int widthPercent = WIDTH_DEFAULT;
    public int heightScale = HEIGHT_SCALE_STANDARD;
    public int bottomOffsetDp = 0;
    public boolean showTopBar = true;
    public boolean showStatus = true;
    public boolean showWaveform = true;
    public boolean showTimer = true;
    public boolean showToolsRow = true;
    public String pausePosition = PAUSE_POS_RIGHT;
    public String pauseSize = PAUSE_SIZE_M;
    public String indicatorStyle = INDICATOR_CAPSULE;
    public String surfaceStyle = SURFACE_CARD;
    public String accentColor = ACCENT_THEME;
    public String buttonLabelStyle = BUTTON_STYLE_AUTO;
    public boolean matchKeyboardHeight = false;
    public final List<String> row1 = new ArrayList<>();
    public final List<String> row2 = new ArrayList<>();

    public VoicePanelConfig() {
        applyPreset(PRESET_STANDARD);
    }

    public static VoicePanelConfig defaultConfig() {
        return fromPreset(PRESET_STANDARD);
    }

    public static VoicePanelConfig fromPreset(String presetId) {
        VoicePanelConfig cfg = new VoicePanelConfig();
        cfg.applyPreset(presetId);
        return cfg;
    }

    public void applyPreset(String id) {
        row1.clear();
        row2.clear();
        if (PRESET_MINIMAL.equals(id)) {
            presetId = PRESET_MINIMAL;
            heightPreset = HEIGHT_COMPACT;
            heightScale = HEIGHT_SCALE_COMPACT;
            handMode = HAND_FULL;
            widthPercent = WIDTH_DEFAULT;
            bottomOffsetDp = 0;
            showTopBar = true;
            showStatus = false;
            showWaveform = true;
            showTimer = true;
            showToolsRow = false;
            pausePosition = PAUSE_POS_CENTER;
            pauseSize = PAUSE_SIZE_M;
            indicatorStyle = INDICATOR_AURORA;
            surfaceStyle = SURFACE_CAPSULE;
            accentColor = ACCENT_THEME;
            buttonLabelStyle = BUTTON_STYLE_AUTO;
            matchKeyboardHeight = false;
            row2.addAll(Arrays.asList(ACTION_CANCEL, ACTION_DONE));
        } else if (PRESET_EDITOR.equals(id)) {
            presetId = PRESET_EDITOR;
            heightPreset = HEIGHT_TALL;
            heightScale = HEIGHT_SCALE_TALL;
            handMode = HAND_FULL;
            widthPercent = WIDTH_DEFAULT;
            bottomOffsetDp = 0;
            showTopBar = true;
            showStatus = true;
            showWaveform = true;
            showTimer = true;
            showToolsRow = true;
            pausePosition = PAUSE_POS_RIGHT;
            pauseSize = PAUSE_SIZE_M;
            indicatorStyle = INDICATOR_MINIMAL;
            surfaceStyle = SURFACE_CARD;
            accentColor = ACCENT_BLUE;
            buttonLabelStyle = BUTTON_STYLE_AUTO;
            matchKeyboardHeight = false;
            row1.addAll(Arrays.asList(
                    ACTION_SELECT, ACTION_COPY, ACTION_PASTE, ACTION_CLEAR, ACTION_PUNCTUATION));
            row2.addAll(Arrays.asList(
                    ACTION_CANCEL, ACTION_BACKSPACE_WORD, ACTION_LANGUAGE, ACTION_NEWLINE, ACTION_DONE));
        } else if (PRESET_ONE_HAND.equals(id)) {
            presetId = PRESET_ONE_HAND;
            heightPreset = HEIGHT_COMPACT;
            heightScale = HEIGHT_SCALE_COMPACT;
            handMode = HAND_RIGHT;
            widthPercent = WIDTH_ONE_HAND_DEFAULT;
            bottomOffsetDp = 0;
            showTopBar = true;
            showStatus = false;
            showWaveform = true;
            showTimer = true;
            showToolsRow = true;
            pausePosition = PAUSE_POS_RIGHT;
            pauseSize = PAUSE_SIZE_M;
            indicatorStyle = INDICATOR_CAPSULE;
            surfaceStyle = SURFACE_GLASS;
            accentColor = ACCENT_EMERALD;
            buttonLabelStyle = BUTTON_STYLE_ICONS;
            matchKeyboardHeight = false;
            row1.addAll(Arrays.asList(ACTION_PASTE, ACTION_CLEAR, ACTION_NEWLINE, ACTION_SEND));
            row2.addAll(Arrays.asList(ACTION_CANCEL, ACTION_BACKSPACE_WORD, ACTION_DONE));
        } else {
            presetId = PRESET_STANDARD;
            heightPreset = HEIGHT_STANDARD;
            heightScale = HEIGHT_SCALE_STANDARD;
            handMode = HAND_FULL;
            widthPercent = WIDTH_DEFAULT;
            bottomOffsetDp = 0;
            showTopBar = true;
            showStatus = true;
            showWaveform = true;
            showTimer = true;
            showToolsRow = true;
            pausePosition = PAUSE_POS_RIGHT;
            pauseSize = PAUSE_SIZE_M;
            indicatorStyle = INDICATOR_CAPSULE;
            surfaceStyle = SURFACE_CARD;
            accentColor = ACCENT_THEME;
            buttonLabelStyle = BUTTON_STYLE_AUTO;
            matchKeyboardHeight = false;
            row1.addAll(Arrays.asList(ACTION_SELECT, ACTION_COPY, ACTION_CLEAR, ACTION_NEWLINE));
            row2.addAll(Arrays.asList(ACTION_CANCEL, ACTION_BACKSPACE_WORD, ACTION_DONE));
        }
    }

    public VoicePanelConfig copy() {
        VoicePanelConfig c = new VoicePanelConfig();
        c.presetId = this.presetId;
        c.heightPreset = this.heightPreset;
        c.handMode = this.handMode;
        c.widthPercent = this.widthPercent;
        c.heightScale = this.heightScale;
        c.bottomOffsetDp = this.bottomOffsetDp;
        c.showTopBar = this.showTopBar;
        c.showStatus = this.showStatus;
        c.showWaveform = this.showWaveform;
        c.showTimer = this.showTimer;
        c.showToolsRow = this.showToolsRow;
        c.pausePosition = this.pausePosition;
        c.pauseSize = this.pauseSize;
        c.indicatorStyle = this.indicatorStyle;
        c.surfaceStyle = this.surfaceStyle;
        c.accentColor = this.accentColor;
        c.buttonLabelStyle = this.buttonLabelStyle;
        c.matchKeyboardHeight = this.matchKeyboardHeight;
        c.row1.clear();
        c.row1.addAll(this.row1);
        c.row2.clear();
        c.row2.addAll(this.row2);
        return c;
    }

    public boolean isOneHand() {
        return HAND_LEFT.equals(handMode) || HAND_RIGHT.equals(handMode);
    }

    public int effectiveWidthPercent() {
        return isOneHand()
                ? clamp(widthPercent, WIDTH_MIN, WIDTH_ONE_HAND_MAX)
                : clamp(widthPercent, WIDTH_MIN, WIDTH_MAX);
    }

    public void setHandMode(String mode) {
        String normalized = normalizeEnum(mode, HAND_MODE_IDS, HAND_FULL);
        boolean wasOneHand = isOneHand();
        handMode = normalized;
        if (HAND_FULL.equals(normalized)) {
            widthPercent = WIDTH_DEFAULT;
        } else if (!wasOneHand || widthPercent > WIDTH_ONE_HAND_MAX) {
            widthPercent = WIDTH_ONE_HAND_DEFAULT;
        } else {
            widthPercent = clamp(widthPercent, WIDTH_MIN, WIDTH_ONE_HAND_MAX);
        }
        markCustom();
    }

    public void toggleHandSide() {
        if (HAND_RIGHT.equals(handMode)) {
            handMode = HAND_LEFT;
            widthPercent = clamp(widthPercent, WIDTH_MIN, WIDTH_ONE_HAND_MAX);
            markCustom();
        } else if (HAND_LEFT.equals(handMode)) {
            handMode = HAND_RIGHT;
            widthPercent = clamp(widthPercent, WIDTH_MIN, WIDTH_ONE_HAND_MAX);
            markCustom();
        } else {
            setHandMode(HAND_RIGHT);
        }
    }

    public void setWidthPercent(int pct) {
        widthPercent = isOneHand()
                ? clamp(pct, WIDTH_MIN, WIDTH_ONE_HAND_MAX)
                : clamp(pct, WIDTH_MIN, WIDTH_MAX);
    }

    public void setHeightScale(int scale) {
        heightScale = clamp(scale, HEIGHT_SCALE_MIN, HEIGHT_SCALE_MAX);
        if (heightScale <= 90) {
            heightPreset = HEIGHT_COMPACT;
        } else if (heightScale >= 112) {
            heightPreset = HEIGHT_TALL;
        } else {
            heightPreset = HEIGHT_STANDARD;
        }
    }

    public void applyHeightPreset(String preset) {
        heightPreset = normalizeEnum(preset, HEIGHT_IDS, HEIGHT_STANDARD);
        heightScale = heightPresetToScale(heightPreset);
    }

    public void setBottomOffsetDp(int offsetDp) {
        bottomOffsetDp = clamp(offsetDp, BOTTOM_OFFSET_MIN, BOTTOM_OFFSET_MAX);
    }

    public static int heightPresetToScale(String preset) {
        if (HEIGHT_COMPACT.equals(preset)) return HEIGHT_SCALE_COMPACT;
        if (HEIGHT_TALL.equals(preset)) return HEIGHT_SCALE_TALL;
        return HEIGHT_SCALE_STANDARD;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public List<String> getRow(int rowIndex) {
        return rowIndex == 0 ? row1 : row2;
    }

    public void markCustom() {
        presetId = PRESET_CUSTOM;
    }

    public int moveAction(int rowIndex, int index, int delta) {
        List<String> row = getRow(rowIndex);
        if (index < 0 || index >= row.size()) return index;
        int target = index + delta;
        if (target < 0 || target >= row.size() || target == index) return index;
        Collections.swap(row, index, target);
        markCustom();
        return target;
    }

    public boolean replaceAction(int rowIndex, int index, String newActionId) {
        if (!isValidAction(newActionId)) return false;
        List<String> row = getRow(rowIndex);
        if (index < 0 || index >= row.size()) return false;
        if (newActionId.equals(row.get(index))) return false;
        if (row.contains(newActionId)) return false;
        row.set(index, newActionId);
        markCustom();
        return true;
    }

    public boolean removeAction(int rowIndex, int index) {
        List<String> row = getRow(rowIndex);
        if (index < 0 || index >= row.size()) return false;
        if (rowIndex == 1 && row.size() <= 1) return false;
        row.remove(index);
        markCustom();
        return true;
    }

    public boolean canAddAction(int rowIndex, String actionId) {
        if (!isValidAction(actionId)) return false;
        List<String> row = getRow(rowIndex);
        return row.size() < MAX_ROW_ACTIONS && !row.contains(actionId);
    }

    public boolean addAction(int rowIndex, String actionId) {
        if (!canAddAction(rowIndex, actionId)) return false;
        getRow(rowIndex).add(actionId);
        markCustom();
        return true;
    }

    public String toJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("v", SCHEMA_VERSION);
            obj.put("preset", presetId);
            obj.put("height", heightPreset);
            obj.put("handMode", handMode);
            obj.put("widthPct", effectiveWidthPercent());
            obj.put("heightScale", heightScale);
            obj.put("bottomOffsetDp", bottomOffsetDp);
            obj.put("showTopBar", showTopBar);
            obj.put("showStatus", showStatus);
            obj.put("showWaveform", showWaveform);
            obj.put("showTimer", showTimer);
            obj.put("showToolsRow", showToolsRow);
            obj.put("pausePos", pausePosition);
            obj.put("pauseSize", pauseSize);
            obj.put("indicator", indicatorStyle);
            obj.put("surface", surfaceStyle);
            obj.put("accent", accentColor);
            obj.put("btnStyle", buttonLabelStyle);
            obj.put("matchKbdH", matchKeyboardHeight);
            obj.put("row1", new JSONArray(row1));
            obj.put("row2", new JSONArray(row2));
            return obj.toString();
        } catch (Throwable ignored) {
            return "{}";
        }
    }

    public static VoicePanelConfig fromJson(String json) {
        if (json == null || json.trim().isEmpty()) {
            return defaultConfig();
        }
        try {
            JSONObject obj = new JSONObject(json);
            VoicePanelConfig cfg = defaultConfig();
            if (obj.has("preset")) {
                cfg.presetId = normalizePreset(obj.optString("preset", PRESET_CUSTOM));
            }
            if (obj.has("height")) {
                cfg.applyHeightPreset(obj.optString("height", HEIGHT_STANDARD));
            }
            if (obj.has("heightScale")) {
                cfg.setHeightScale(obj.optInt("heightScale", cfg.heightScale));
            }
            if (obj.has("handMode")) {
                cfg.handMode = normalizeEnum(obj.optString("handMode", HAND_FULL), HAND_MODE_IDS, HAND_FULL);
                if (cfg.isOneHand()) {
                    cfg.widthPercent = WIDTH_ONE_HAND_DEFAULT;
                }
            } else if (PRESET_ONE_HAND.equals(cfg.presetId)) {
                cfg.handMode = HAND_RIGHT;
                cfg.widthPercent = WIDTH_ONE_HAND_DEFAULT;
            }
            if (obj.has("widthPct")) {
                cfg.setWidthPercent(obj.optInt("widthPct", cfg.widthPercent));
            }
            if (obj.has("bottomOffsetDp")) {
                cfg.setBottomOffsetDp(obj.optInt("bottomOffsetDp", 0));
            }
            if (obj.has("showTopBar")) cfg.showTopBar = obj.optBoolean("showTopBar", true);
            if (obj.has("showStatus")) cfg.showStatus = obj.optBoolean("showStatus", true);
            if (obj.has("showWaveform")) cfg.showWaveform = obj.optBoolean("showWaveform", true);
            if (obj.has("showTimer")) cfg.showTimer = obj.optBoolean("showTimer", true);
            if (obj.has("showToolsRow")) cfg.showToolsRow = obj.optBoolean("showToolsRow", true);
            if (obj.has("pausePos")) {
                cfg.pausePosition = normalizeEnum(obj.optString("pausePos", PAUSE_POS_RIGHT), PAUSE_POS_IDS, PAUSE_POS_RIGHT);
            }
            if (obj.has("pauseSize")) {
                cfg.pauseSize = normalizeEnum(obj.optString("pauseSize", PAUSE_SIZE_M), PAUSE_SIZE_IDS, PAUSE_SIZE_M);
            }
            if (obj.has("indicator")) {
                cfg.indicatorStyle = normalizeEnum(obj.optString("indicator", INDICATOR_CAPSULE), INDICATOR_IDS, INDICATOR_CAPSULE);
            }
            if (obj.has("surface")) {
                cfg.surfaceStyle = normalizeEnum(obj.optString("surface", SURFACE_CARD), SURFACE_IDS, SURFACE_CARD);
            }
            if (obj.has("accent")) {
                cfg.accentColor = normalizeEnum(obj.optString("accent", ACCENT_THEME), ACCENT_IDS, ACCENT_THEME);
            }
            if (obj.has("btnStyle")) {
                cfg.buttonLabelStyle = normalizeEnum(obj.optString("btnStyle", BUTTON_STYLE_AUTO), BUTTON_STYLE_IDS, BUTTON_STYLE_AUTO);
            }
            if (obj.has("matchKbdH")) {
                cfg.matchKeyboardHeight = obj.optBoolean("matchKbdH", false);
            }
            if (obj.has("row1")) {
                cfg.row1.clear();
                parseActionRow(obj.optJSONArray("row1"), cfg.row1);
            }
            if (obj.has("row2")) {
                cfg.row2.clear();
                parseActionRow(obj.optJSONArray("row2"), cfg.row2);
                if (cfg.row2.isEmpty()) {
                    cfg.row2.add(ACTION_DONE);
                }
            }
            return cfg;
        } catch (Throwable ignored) {
            return defaultConfig();
        }
    }

    private static void parseActionRow(JSONArray arr, List<String> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length() && out.size() < MAX_ROW_ACTIONS; i++) {
            String action = arr.optString(i, "");
            if (isValidAction(action) && !out.contains(action)) {
                out.add(action);
            }
        }
    }

    private static String normalizePreset(String value) {
        if (PRESET_STANDARD.equals(value)
                || PRESET_MINIMAL.equals(value)
                || PRESET_EDITOR.equals(value)
                || PRESET_ONE_HAND.equals(value)) {
            return value;
        }
        return PRESET_CUSTOM;
    }

    private static String normalizeEnum(String value, String[] allowed, String fallback) {
        if (value != null) {
            for (String item : allowed) {
                if (item.equals(value)) return item;
            }
        }
        return fallback;
    }

    public static boolean isValidAction(String actionId) {
        return actionId != null && ACTION_MAP.containsKey(actionId);
    }

    public static ActionMeta getActionMeta(String actionId) {
        ActionMeta meta = actionId == null ? null : ACTION_MAP.get(actionId);
        return meta != null ? meta : ACTION_MAP.get(ACTION_DONE);
    }

    public static String getPresetLabel(String presetId) {
        if (PRESET_MINIMAL.equals(presetId)) return "Минимализм";
        if (PRESET_EDITOR.equals(presetId)) return "Редактор";
        if (PRESET_ONE_HAND.equals(presetId)) return "Одна рука";
        if (PRESET_CUSTOM.equals(presetId)) return "Своя";
        return "Стандарт";
    }

    public static String getHandModeLabel(String mode) {
        if (HAND_LEFT.equals(mode)) return "Левая";
        if (HAND_RIGHT.equals(mode)) return "Правая";
        return "Полная";
    }

    public static String getHeightLabel(String heightPreset) {
        if (HEIGHT_COMPACT.equals(heightPreset)) return "Компактная";
        if (HEIGHT_TALL.equals(heightPreset)) return "Высокая";
        return "Стандартная";
    }

    public static String getPausePosLabel(String pos) {
        if (PAUSE_POS_LEFT.equals(pos)) return "Слева";
        if (PAUSE_POS_CENTER.equals(pos)) return "По центру";
        return "Справа";
    }

    public static String getPauseSizeLabel(String size) {
        if (PAUSE_SIZE_S.equals(size)) return "S";
        if (PAUSE_SIZE_L.equals(size)) return "L";
        return "M";
    }

    public static String getIndicatorLabel(String style) {
        if (INDICATOR_MINIMAL.equals(style)) return "Строка";
        if (INDICATOR_AURORA.equals(style)) return "Кромка";
        if (INDICATOR_BUTTON.equals(style)) return "Кнопка";
        return "Капсула";
    }

    public static float computeActionButtonWeight(String actionId, String label, boolean isToolsRow) {
        if (!isToolsRow && ACTION_DONE.equals(actionId)) {
            return 1.24f;
        }
        int len = label != null ? label.trim().length() : 4;
        float w = 0.52f + 0.075f * len;
        return Math.max(0.72f, Math.min(1.36f, w));
    }

    public static String getSurfaceLabel(String surfaceStyle) {
        if (SURFACE_GLASS.equals(surfaceStyle)) return "Жидкое стекло";
        if (SURFACE_CAPSULE.equals(surfaceStyle)) return "Капсула";
        return "Карточка";
    }

    public static String getButtonStyleLabel(String style) {
        if (BUTTON_STYLE_TEXT.equals(style)) return "Текст";
        if (BUTTON_STYLE_ICONS.equals(style)) return "Иконки";
        return "Авто";
    }

    public static String getAccentLabel(String accentColor) {
        if (ACCENT_RED.equals(accentColor)) return "Красный";
        if (ACCENT_BLUE.equals(accentColor)) return "Синий";
        if (ACCENT_EMERALD.equals(accentColor)) return "Изумруд";
        if (ACCENT_VIOLET.equals(accentColor)) return "Фиолетовый";
        if (ACCENT_AMBER.equals(accentColor)) return "Янтарный";
        return "В тон темы";
    }

    public String describeSummary() {
        return getPresetLabel(presetId)
                + " \u00b7 " + getSurfaceLabel(surfaceStyle)
                + " \u00b7 " + getAccentLabel(accentColor);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VoicePanelConfig)) return false;
        VoicePanelConfig that = (VoicePanelConfig) o;
        return widthPercent == that.widthPercent
                && heightScale == that.heightScale
                && bottomOffsetDp == that.bottomOffsetDp
                && showTopBar == that.showTopBar
                && showStatus == that.showStatus
                && showWaveform == that.showWaveform
                && showTimer == that.showTimer
                && showToolsRow == that.showToolsRow
                && matchKeyboardHeight == that.matchKeyboardHeight
                && Objects.equals(presetId, that.presetId)
                && Objects.equals(heightPreset, that.heightPreset)
                && Objects.equals(handMode, that.handMode)
                && Objects.equals(pausePosition, that.pausePosition)
                && Objects.equals(pauseSize, that.pauseSize)
                && Objects.equals(indicatorStyle, that.indicatorStyle)
                && Objects.equals(surfaceStyle, that.surfaceStyle)
                && Objects.equals(accentColor, that.accentColor)
                && Objects.equals(buttonLabelStyle, that.buttonLabelStyle)
                && Objects.equals(row1, that.row1)
                && Objects.equals(row2, that.row2);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                presetId, heightPreset, handMode, widthPercent, heightScale, bottomOffsetDp,
                showTopBar, showStatus, showWaveform, showTimer,
                showToolsRow, matchKeyboardHeight, pausePosition, pauseSize, indicatorStyle,
                surfaceStyle, accentColor, buttonLabelStyle, row1, row2);
    }
}
