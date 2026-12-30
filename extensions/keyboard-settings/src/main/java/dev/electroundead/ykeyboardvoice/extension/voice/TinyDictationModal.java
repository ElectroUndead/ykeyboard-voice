/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.electroundead.gboardvoice.TinyAsrNative;

/**
 * Modal dictation card shown over the Yandex keyboard, following the pattern of
 * the Gboard/SwiftKey voice mods: opens already listening when the model is ready,
 * displays a live transcript preview, level waveform, timer, pause/resume, copy,
 * language chips and an embedded settings page (mode, language, model download/delete).
 * The model is fetched once from Hugging Face; recognition itself is fully offline.
 */
public final class TinyDictationModal {

    private static final String TAG = "YK-TINYASR";
    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK = 1600; // 100 ms of 16 kHz audio
    private static final int STREAM_PUSH_SAMPLES = 16000; // push every ~1 s
    private static final String TEST_WAV_NAME = "yk-test.wav";
    private static final String[] LANGS = {
            TinyVoiceSettings.LANG_AUTO, TinyVoiceSettings.LANG_RU,
            TinyVoiceSettings.LANG_EN, TinyVoiceSettings.LANG_UK,
    };
    private static final String[] LANG_LABELS = {"Авто", "RU", "EN", "UK"};

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    private static final int CARD_BG = Color.parseColor("#1E2026");
    private static final int PREVIEW_BG = Color.parseColor("#14161B");
    private static final int FG = Color.parseColor("#F1F3F4");
    private static final int FG_DIM = Color.parseColor("#9AA0A6");
    private static final int FG_ON_ACCENT = Color.parseColor("#101418");
    private static final int ACCENT = Color.parseColor("#8AB4F8");
    private static final int CHIP_BG = Color.parseColor("#2B2E37");
    private static final int REC_BG = Color.parseColor("#C53929");
    private static final int DANGER_BG = Color.parseColor("#3B2326");
    private static final int DANGER_FG = Color.parseColor("#F28B82");

    private static InputMethodService ims;
    private static PopupWindow popupWindow;
    private static View imeVisibilityWatcher;
    private static FrameLayout scrim;
    private static LinearLayout dictationPanel;
    private static LinearLayout settingsPanel;
    private static ScrollView previewScroll;
    private static TextView previewView;
    private static TextView statusView;
    private static TextView timerView;
    private static TextView mainButton;
    private static TextView pauseButton;
    private static TextView copyButton;
    private static TextView settingsDownloadButton;
    private static TextView settingsDeleteButton;
    private static ProgressBar progressBar;
    private static ProgressBar settingsProgressBar;
    private static TextView modelStatusView;
    private static TextView settingsModelView;
    private static WaveView waveView;
    private static final List<TextView> langChips = new ArrayList<>();
    private static final List<TextView> settingsLangChips = new ArrayList<>();
    private static TextView modeStreamChip;
    private static TextView modeAfterStopChip;

    private static volatile boolean recording;
    private static volatile boolean paused;
    private static volatile boolean finishing;
    private static volatile AudioRecord recorder;
    private static Thread recordThread;
    private static final List<Float> samples = new ArrayList<>();
    private static int pushedSamples;
    private static String lastPreview = "";
    private static TinyAsrNative.LiveSession session;
    private static int generation;
    private static long elapsedBeforePauseMs;
    private static long recordSegmentStartMs;
    private static boolean modelReady;
    private static boolean shown;

    /**
     * Large visible keyboard containers (>= 150 dp tall) captured when the
     * modal opens. The caller of hh.g hides the keyboard container after our
     * hook returns true; restoring only these top-level containers brings the
     * keyboard back cleanly without stomping on suggest-strip toolbar icons.
     */
    private static final List<View> keyboardContainers = new ArrayList<>();

    private static final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (!recording || paused || timerView == null) {
                return;
            }
            long elapsed = elapsedBeforePauseMs
                    + (SystemClock.elapsedRealtime() - recordSegmentStartMs);
            updateTimerText(elapsed);
            MAIN.postDelayed(this, 250);
        }
    };

    private TinyDictationModal() {
    }

    /** Opens the modal (already listening when the model is present). */
    public static void show(InputMethodService service) {
        if (service == null || shown) {
            return;
        }
        ims = service;
        Context context = service;
        shown = true;
        paused = false;
        elapsedBeforePauseMs = 0L;

        View decor = (service.getWindow() != null && service.getWindow().getWindow() != null)
                ? service.getWindow().getWindow().getDecorView() : null;
        if (!(decor instanceof ViewGroup)) {
            Log.w(TAG, "No IME window decor to attach the modal to");
            shown = false;
            ims = null;
            return;
        }
        captureKeyboardContainers(decor, dp(context, 150));

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(context, CARD_BG, 20));
        card.setClickable(true);
        int pad = dp(context, 16);
        card.setPadding(pad, dp(context, 12), pad, dp(context, 14));

        dictationPanel = buildDictationPanel(context);
        card.addView(dictationPanel);

        settingsPanel = buildSettingsPanel(context);
        settingsPanel.setVisibility(View.GONE);
        card.addView(settingsPanel);

        // Wrap card in a bottom-padded container so the PopupWindow gets full touch
        // handling across its entire height (never clipped by IME onComputeInsets).
        FrameLayout popupRoot = new FrameLayout(context);
        popupRoot.setClickable(false);
        FrameLayout.LayoutParams rootCardParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootCardParams.gravity = Gravity.BOTTOM;
        int navBar = context.getResources().getIdentifier(
                "navigation_bar_height", "dimen", "android");
        int navBarPx = navBar > 0 ? context.getResources().getDimensionPixelSize(navBar) : 0;
        rootCardParams.leftMargin = dp(context, 8);
        rootCardParams.rightMargin = dp(context, 8);
        rootCardParams.bottomMargin = dp(context, 8);
        card.setElevation(dp(context, 16));
        popupRoot.addView(card, rootCardParams);

        boolean shownInPopup = false;
        if (decor.getWindowToken() != null) {
            try {
                PopupWindow popup = new PopupWindow(
                        popupRoot,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        false);
                popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                popup.setTouchable(true);
                popup.setOutsideTouchable(false);
                popup.setClippingEnabled(false);
                popup.setAnimationStyle(0);
                popup.setElevation(dp(context, 24));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    popup.setWindowLayoutType(
                            WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG);
                }
                popup.showAtLocation(decor, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0);
                popupWindow = popup;
                shownInPopup = true;

                // Lift above system navigation bar if Android edge-to-edge placed the popup under it.
                if (navBarPx > 0) {
                    int realH = context.getResources().getDisplayMetrics().heightPixels;
                    try {
                        WindowManager wm = (WindowManager) context.getSystemService(
                                Context.WINDOW_SERVICE);
                        if (wm != null) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                realH = wm.getMaximumWindowMetrics().getBounds().height();
                            } else {
                                android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                                wm.getDefaultDisplay().getRealMetrics(dm);
                                realH = dm.heightPixels;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    final int screenH = realH;
                    popupRoot.post(() -> {
                        try {
                            if (popupWindow != popup || !popup.isShowing()) {
                                return;
                            }
                            int[] loc = new int[2];
                            popupRoot.getLocationOnScreen(loc);
                            int bottom = loc[1] + popupRoot.getHeight();
                            int safeBottom = screenH - navBarPx;
                            if (bottom > safeBottom + dp(context, 2)) {
                                int overlap = Math.min(navBarPx, bottom - safeBottom);
                                rootCardParams.bottomMargin = overlap + dp(context, 8);
                                card.setLayoutParams(rootCardParams);
                            }
                        } catch (Throwable ignored) {
                        }
                    });
                }

                // Auto-dismiss when the IME window itself hides (Back button, tap outside, app switch).
                View watcher = new View(context) {
                    @Override
                    protected void onWindowVisibilityChanged(int visibility) {
                        super.onWindowVisibilityChanged(visibility);
                        if (visibility != View.VISIBLE && shown && imeVisibilityWatcher == this) {
                            MAIN.post(TinyDictationModal::cancelAndClose);
                        }
                    }
                };
                watcher.setVisibility(View.INVISIBLE);
                imeVisibilityWatcher = watcher;
                ((ViewGroup) decor).addView(watcher, new FrameLayout.LayoutParams(1, 1));
            } catch (Throwable t) {
                Log.w(TAG, "PopupWindow failed, falling back to decor overlay", t);
                popupWindow = null;
            }
        }

        if (!shownInPopup) {
            popupRoot.removeView(card);
            scrim = new FrameLayout(context) {
                @Override
                protected void onWindowVisibilityChanged(int visibility) {
                    super.onWindowVisibilityChanged(visibility);
                    if (visibility != View.VISIBLE && shown && scrim == this) {
                        MAIN.post(TinyDictationModal::cancelAndClose);
                    }
                }
            };
            scrim.setBackgroundColor(Color.parseColor("#73000000"));
            scrim.setClickable(true);
            scrim.setOnClickListener(v -> cancelAndClose());
            rootCardParams.bottomMargin = navBarPx + dp(context, 8);
            scrim.addView(card, rootCardParams);
            ((ViewGroup) decor).addView(scrim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        new Thread(() -> {
            boolean ready = TinyModelStore.ensure(context);
            MAIN.post(() -> {
                if (!shown) {
                    return;
                }
                modelReady = ready;
                refreshModelUi();
                if (ready) {
                    setStatus("Говорите…");
                    startRecording();
                    transcribeDebugWavIfPresent(context);
                }
            });
        }, "yk-tinyasr-prepare").start();
    }

    private static LinearLayout buildDictationPanel(Context context) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);

        // Header: title + settings + close.
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText("Диктовка");
        title.setTextColor(FG);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView subtitle = new TextView(context);
        subtitle.setText("  TinyASR · офлайн");
        subtitle.setTextColor(FG_DIM);
        subtitle.setTextSize(12);
        header.addView(subtitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View spacer = new View(context);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView settingsButton = headerButton(context, "Настройки");
        settingsButton.setOnClickListener(v -> openSettings());
        header.addView(settingsButton);

        TextView closeButton = headerButton(context, "✕");
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.leftMargin = dp(context, 6);
        closeButton.setOnClickListener(v -> cancelAndClose());
        header.addView(closeButton, closeParams);
        panel.addView(header);

        // Language chips.
        LinearLayout langRow = new LinearLayout(context);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams langParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        langParams.topMargin = dp(context, 10);
        langChips.clear();
        for (int i = 0; i < LANGS.length; i++) {
            TextView chip = langChip(context, LANG_LABELS[i], LANGS[i]);
            langChips.add(chip);
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                chipParams.leftMargin = dp(context, 8);
            }
            langRow.addView(chip, chipParams);
        }
        panel.addView(langRow, langParams);
        refreshLangChips();

        // Live preview.
        previewScroll = new ScrollView(context);
        previewScroll.setBackground(roundRect(context, PREVIEW_BG, 12));
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 92));
        previewParams.topMargin = dp(context, 12);
        previewView = new TextView(context);
        previewView.setTextColor(FG);
        previewView.setTextSize(16);
        previewView.setMinHeight(dp(context, 68));
        int previewPad = dp(context, 10);
        previewView.setPadding(previewPad, previewPad, previewPad, previewPad);
        previewView.setText("…");
        previewScroll.addView(previewView);
        panel.addView(previewScroll, previewParams);

        // Waveform.
        waveView = new WaveView(context);
        LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 34));
        waveParams.topMargin = dp(context, 8);
        panel.addView(waveView, waveParams);

        // Model download progress (visible only while missing/downloading).
        progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = dp(context, 6);
        panel.addView(progressBar, progressParams);

        modelStatusView = new TextView(context);
        modelStatusView.setTextColor(FG_DIM);
        modelStatusView.setTextSize(13);
        modelStatusView.setVisibility(View.GONE);
        LinearLayout.LayoutParams modelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modelParams.topMargin = dp(context, 4);
        panel.addView(modelStatusView, modelParams);

        // Status + timer.
        LinearLayout statusRow = new LinearLayout(context);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams statusRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusRowParams.topMargin = dp(context, 8);
        statusView = new TextView(context);
        statusView.setTextColor(FG_DIM);
        statusView.setTextSize(13);
        statusRow.addView(statusView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        timerView = new TextView(context);
        timerView.setTextColor(FG_DIM);
        timerView.setTextSize(13);
        timerView.setText("0:00");
        statusRow.addView(timerView);
        panel.addView(statusRow, statusRowParams);

        // Action bar: [Pause] [Main CTA (Запись / Стоп / Скачать модель)] [Копировать].
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsParams.topMargin = dp(context, 10);

        pauseButton = actionPill(context, "Пауза", CHIP_BG, FG);
        pauseButton.setVisibility(View.GONE);
        pauseButton.setOnClickListener(v -> togglePause());
        LinearLayout.LayoutParams pauseParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 44));
        pauseParams.rightMargin = dp(context, 8);
        actions.addView(pauseButton, pauseParams);

        mainButton = actionPill(context, "Запись", ACCENT, FG_ON_ACCENT);
        mainButton.setOnClickListener(v -> {
            if (!modelReady) {
                startModelDownload();
            } else if (recording) {
                stopAndFinish();
            } else {
                startRecording();
            }
        });
        actions.addView(mainButton, new LinearLayout.LayoutParams(
                0, dp(context, 44), 1f));

        copyButton = actionPill(context, "Копировать", CHIP_BG, FG);
        copyButton.setVisibility(View.GONE);
        copyButton.setOnClickListener(v -> copyPreviewToClipboard());
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 44));
        copyParams.leftMargin = dp(context, 8);
        actions.addView(copyButton, copyParams);

        panel.addView(actions, actionsParams);

        return panel;
    }

    private static LinearLayout buildSettingsPanel(Context context) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText("Настройки голоса");
        title.setTextColor(FG);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View spacer = new View(context);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView backButton = headerButton(context, "Готово");
        backButton.setOnClickListener(v -> closeSettings());
        header.addView(backButton);
        panel.addView(header);

        TextView modeLabel = settingsLabel(context, "Режим распознавания");
        panel.addView(modeLabel);

        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeStreamChip = langChipLike(context, "Стриминг");
        modeStreamChip.setOnClickListener(v -> {
            TinyVoiceSettings.setMode(context, TinyVoiceSettings.MODE_STREAM);
            refreshModeChips();
        });
        modeRow.addView(modeStreamChip);
        modeAfterStopChip = langChipLike(context, "После остановки");
        LinearLayout.LayoutParams afterParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        afterParams.leftMargin = dp(context, 8);
        modeAfterStopChip.setOnClickListener(v -> {
            TinyVoiceSettings.setMode(context, TinyVoiceSettings.MODE_AFTER_STOP);
            refreshModeChips();
        });
        modeRow.addView(modeAfterStopChip, afterParams);
        panel.addView(modeRow);

        TextView langLabel = settingsLabel(context, "Язык диктовки");
        panel.addView(langLabel);
        LinearLayout langRow = new LinearLayout(context);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        settingsLangChips.clear();
        for (int i = 0; i < LANGS.length; i++) {
            TextView chip = langChip(context, LANG_LABELS[i], LANGS[i]);
            settingsLangChips.add(chip);
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                chipParams.leftMargin = dp(context, 8);
            }
            langRow.addView(chip, chipParams);
        }
        panel.addView(langRow);

        TextView modelLabel = settingsLabel(context, "Модель TinyASR (RU-IT, офлайн)");
        panel.addView(modelLabel);
        settingsModelView = new TextView(context);
        settingsModelView.setTextColor(FG_DIM);
        settingsModelView.setTextSize(13);
        panel.addView(settingsModelView);

        settingsProgressBar = new ProgressBar(
                context, null, android.R.attr.progressBarStyleHorizontal);
        settingsProgressBar.setMax(100);
        settingsProgressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams spParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spParams.topMargin = dp(context, 6);
        panel.addView(settingsProgressBar, spParams);

        LinearLayout modelButtons = new LinearLayout(context);
        modelButtons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams modelButtonsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modelButtonsParams.topMargin = dp(context, 10);

        settingsDownloadButton = actionPill(context, "Скачать модель", ACCENT, FG_ON_ACCENT);
        settingsDownloadButton.setOnClickListener(v -> {
            if (TinyModelStore.isReady()) {
                TinyModelStore.deleteModel(context);
                modelReady = false;
            }
            startModelDownload();
        });
        modelButtons.addView(settingsDownloadButton, new LinearLayout.LayoutParams(
                0, dp(context, 42), 1f));

        settingsDeleteButton = actionPill(context, "Удалить", DANGER_BG, DANGER_FG);
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 42));
        deleteParams.leftMargin = dp(context, 8);
        settingsDeleteButton.setOnClickListener(v -> {
            TinyModelStore.deleteModel(context);
            modelReady = false;
            refreshModelUi();
            setStatus("Модель удалена");
        });
        modelButtons.addView(settingsDeleteButton, deleteParams);
        panel.addView(modelButtons, modelButtonsParams);

        TextView note = new TextView(context);
        note.setText("После загрузки распознавание идёт полностью офлайн. "
                + "Для загрузки модели нужен интернет.");
        note.setTextColor(FG_DIM);
        note.setTextSize(12);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteParams.topMargin = dp(context, 14);
        panel.addView(note, noteParams);

        refreshModeChips();
        return panel;
    }

    private static TextView actionPill(Context context, String text, int bgColor, int fgColor) {
        TextView btn = new TextView(context);
        btn.setText(text);
        btn.setTextColor(fgColor);
        btn.setTextSize(15);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        int padH = dp(context, 14);
        btn.setPadding(padH, 0, padH, 0);
        btn.setBackground(roundRect(context, bgColor, 14));
        return btn;
    }

    private static TextView headerButton(Context context, String text) {
        TextView button = new TextView(context);
        button.setText(text);
        button.setTextColor(ACCENT);
        button.setTextSize(14);
        int padH = dp(context, 10);
        int padV = dp(context, 6);
        button.setPadding(padH, padV, padH, padV);
        button.setBackground(roundRect(context, CHIP_BG, 10));
        return button;
    }

    private static TextView settingsLabel(Context context, String text) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextColor(FG_DIM);
        label.setTextSize(13);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 12);
        params.bottomMargin = dp(context, 6);
        label.setLayoutParams(params);
        return label;
    }

    private static TextView langChipLike(Context context, String text) {
        TextView chip = new TextView(context);
        chip.setText(text);
        chip.setTextSize(14);
        int padH = dp(context, 14);
        int padV = dp(context, 7);
        chip.setPadding(padH, padV, padH, padV);
        chip.setBackground(roundRect(context, CHIP_BG, 16));
        return chip;
    }

    private static TextView langChip(Context context, String label, final String value) {
        TextView chip = langChipLike(context, label);
        chip.setOnClickListener(v -> {
            TinyVoiceSettings.setLanguage(context, value);
            refreshLangChips();
            if (recording) {
                stopCapture(true);
                startRecording();
            }
        });
        return chip;
    }

    private static void styleChip(Context context, TextView chip, boolean selected) {
        chip.setBackground(roundRect(context, selected ? ACCENT : CHIP_BG, 16));
        chip.setTextColor(selected ? FG_ON_ACCENT : FG);
        chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    private static void refreshLangChips() {
        if (ims == null) {
            return;
        }
        String current = TinyVoiceSettings.getLanguage(ims);
        for (int i = 0; i < langChips.size(); i++) {
            styleChip(ims, langChips.get(i), LANGS[i].equals(current));
        }
        for (int i = 0; i < settingsLangChips.size(); i++) {
            styleChip(ims, settingsLangChips.get(i), LANGS[i].equals(current));
        }
    }

    private static void refreshModeChips() {
        if (ims == null || modeStreamChip == null) {
            return;
        }
        boolean stream = TinyVoiceSettings.isStreamMode(ims);
        styleChip(ims, modeStreamChip, stream);
        styleChip(ims, modeAfterStopChip, !stream);
    }

    private static void openSettings() {
        if (recording) {
            stopCapture(true);
        }
        dictationPanel.setVisibility(View.GONE);
        settingsPanel.setVisibility(View.VISIBLE);
        refreshModeChips();
        refreshLangChips();
        refreshModelUi();
    }

    private static void closeSettings() {
        settingsPanel.setVisibility(View.GONE);
        dictationPanel.setVisibility(View.VISIBLE);
        refreshModelUi();
    }

    private static void refreshModelUi() {
        if (ims == null) {
            return;
        }
        boolean ready = TinyModelStore.isReady();
        boolean dl = TinyModelStore.isDownloading();
        modelReady = ready;
        long bytes = TinyModelStore.totalBytes(ims);
        String modelState = ready
                ? "Скачана · " + formatMb(bytes) + " МБ"
                : (dl ? "Загрузка…" : "Не скачана (~33 МБ)");
        if (modelStatusView != null) {
            modelStatusView.setText(ready ? "" : "Модель TinyASR не скачана (~33 МБ).");
            modelStatusView.setVisibility(ready ? View.GONE : View.VISIBLE);
        }
        if (settingsModelView != null && !dl) {
            settingsModelView.setText(modelState);
        }
        if (settingsDownloadButton != null) {
            settingsDownloadButton.setEnabled(!dl);
            settingsDownloadButton.setText(ready ? "Перекачать" : (dl ? "Загрузка…" : "Скачать модель"));
        }
        if (settingsDeleteButton != null) {
            settingsDeleteButton.setVisibility(ready && !dl ? View.VISIBLE : View.GONE);
        }
        if (mainButton != null && !recording && !finishing) {
            mainButton.setEnabled(!dl);
            mainButton.setText(ready ? "Запись" : (dl ? "Загрузка…" : "Скачать модель (33 МБ)"));
            mainButton.setBackground(roundRect(ims, dl ? CHIP_BG : ACCENT, 14));
            mainButton.setTextColor(dl ? FG_DIM : FG_ON_ACCENT);
        }
        if (pauseButton != null && !recording) {
            pauseButton.setVisibility(View.GONE);
        }
        if (progressBar != null && !dl) {
            progressBar.setVisibility(View.GONE);
        }
        if (settingsProgressBar != null && !dl) {
            settingsProgressBar.setVisibility(View.GONE);
        }
    }

    private static String formatMb(long bytes) {
        long mb10 = bytes / 100_000L;
        return (mb10 / 10) + "." + (mb10 % 10);
    }

    private static void startModelDownload() {
        if (ims == null || TinyModelStore.isDownloading()) {
            return;
        }
        Context context = ims;
        if (progressBar != null) {
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setProgress(0);
        }
        if (settingsProgressBar != null) {
            settingsProgressBar.setVisibility(View.VISIBLE);
            settingsProgressBar.setProgress(0);
        }
        if (mainButton != null) {
            mainButton.setEnabled(false);
            mainButton.setText("Загрузка…");
            mainButton.setBackground(roundRect(context, CHIP_BG, 14));
            mainButton.setTextColor(FG_DIM);
        }
        if (settingsDownloadButton != null) {
            settingsDownloadButton.setEnabled(false);
            settingsDownloadButton.setText("Загрузка…");
        }
        setStatus("Скачиваю модель…");
        if (settingsModelView != null) {
            settingsModelView.setText("Скачиваю модель…");
        }
        TinyModelStore.downloadAsync(context,
                (label, percent) -> MAIN.post(() -> {
                    if (!shown) {
                        return;
                    }
                    int clamped = Math.max(0, percent);
                    if (progressBar != null) {
                        progressBar.setVisibility(View.VISIBLE);
                        progressBar.setProgress(clamped);
                    }
                    if (settingsProgressBar != null) {
                        settingsProgressBar.setVisibility(View.VISIBLE);
                        settingsProgressBar.setProgress(clamped);
                    }
                    String text = "Скачиваю: " + label
                            + (percent >= 0 ? " · " + percent + "%" : "");
                    setStatus(text);
                    if (settingsModelView != null) {
                        settingsModelView.setText(text);
                    }
                }),
                () -> MAIN.post(() -> {
                    if (!shown) {
                        return;
                    }
                    refreshModelUi();
                    if (modelReady) {
                        if (settingsPanel != null
                                && settingsPanel.getVisibility() == View.VISIBLE) {
                            setStatus("Модель готова");
                        } else {
                            setStatus("Говорите…");
                            startRecording();
                        }
                    } else {
                        String err = "Не удалось скачать модель. Проверьте интернет.";
                        setStatus(err);
                        if (settingsModelView != null) {
                            settingsModelView.setText(err);
                        }
                    }
                }));
    }

    // -- Recording -----------------------------------------------------------

    @SuppressLint("MissingPermission")
    private static void startRecording() {
        if (ims == null || recording || finishing || !modelReady) {
            return;
        }
        int minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord audioRecord = new AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minBuffer * 2, 8192));
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            setStatus("Микрофон недоступен");
            Log.w(TAG, "AudioRecord not initialized");
            return;
        }
        final int gen = ++generation;
        recorder = audioRecord;
        recording = true;
        paused = false;
        finishing = false;
        pushedSamples = 0;
        lastPreview = "";
        elapsedBeforePauseMs = 0L;
        synchronized (samples) {
            samples.clear();
        }
        if (previewView != null) {
            previewView.setText(TinyVoiceSettings.isStreamMode(ims)
                    ? "…" : "Говорите, затем «Стоп»");
        }
        if (copyButton != null) {
            copyButton.setVisibility(View.GONE);
        }
        if (waveView != null) {
            waveView.reset();
        }
        if (pauseButton != null) {
            pauseButton.setVisibility(View.VISIBLE);
            pauseButton.setText("Пауза");
            pauseButton.setBackground(roundRect(ims, CHIP_BG, 14));
            pauseButton.setTextColor(FG);
        }
        if (mainButton != null) {
            mainButton.setEnabled(true);
            mainButton.setText("Стоп");
            mainButton.setBackground(roundRect(ims, REC_BG, 14));
            mainButton.setTextColor(Color.WHITE);
        }
        setStatus("Слушаю…");
        recordSegmentStartMs = SystemClock.elapsedRealtime();
        updateTimerText(0L);
        MAIN.removeCallbacks(timerTick);
        MAIN.post(timerTick);

        boolean stream = TinyVoiceSettings.isStreamMode(ims);
        recordThread = new Thread(() -> {
            short[] chunk = new short[CHUNK];
            audioRecord.startRecording();
            while (recording && gen == generation) {
                int read = audioRecord.read(chunk, 0, chunk.length);
                if (read <= 0) {
                    continue;
                }
                if (paused) {
                    if (waveView != null) {
                        waveView.post(() -> waveView.addLevel(0f));
                    }
                    continue;
                }
                float[] floats = new float[read];
                double sumSq = 0;
                for (int i = 0; i < read; i++) {
                    floats[i] = chunk[i] / 32768f;
                    sumSq += (double) floats[i] * floats[i];
                }
                float rms = (float) Math.sqrt(sumSq / read);
                if (waveView != null) {
                    waveView.post(() -> waveView.addLevel(rms));
                }
                int deltaCount;
                float[] delta = null;
                synchronized (samples) {
                    for (float value : floats) {
                        samples.add(value);
                    }
                    deltaCount = samples.size() - pushedSamples;
                    if (stream && deltaCount >= STREAM_PUSH_SAMPLES) {
                        delta = new float[deltaCount];
                        for (int i = 0; i < deltaCount; i++) {
                            delta[i] = samples.get(pushedSamples + i);
                        }
                        pushedSamples = samples.size();
                    }
                }
                if (delta != null) {
                    final float[] pushDelta = delta;
                    WORKER.execute(() -> pushStreamDelta(gen, pushDelta));
                }
            }
            try {
                audioRecord.stop();
            } catch (Throwable ignored) {
            }
            audioRecord.release();
            recorder = null;
        }, "yk-tinyasr-record");
        recordThread.start();
    }

    private static void togglePause() {
        if (!recording || finishing || ims == null) {
            return;
        }
        if (!paused) {
            paused = true;
            elapsedBeforePauseMs += SystemClock.elapsedRealtime() - recordSegmentStartMs;
            MAIN.removeCallbacks(timerTick);
            updateTimerText(elapsedBeforePauseMs);
            if (pauseButton != null) {
                pauseButton.setText("Продолжить");
                pauseButton.setBackground(roundRect(ims, ACCENT, 14));
                pauseButton.setTextColor(FG_ON_ACCENT);
            }
            setStatus("Пауза");
        } else {
            paused = false;
            recordSegmentStartMs = SystemClock.elapsedRealtime();
            if (pauseButton != null) {
                pauseButton.setText("Пауза");
                pauseButton.setBackground(roundRect(ims, CHIP_BG, 14));
                pauseButton.setTextColor(FG);
            }
            setStatus("Слушаю…");
            MAIN.removeCallbacks(timerTick);
            MAIN.post(timerTick);
        }
    }

    private static void copyPreviewToClipboard() {
        if (ims == null) {
            return;
        }
        String text = lastPreview != null ? lastPreview.strip() : "";
        if (text.isEmpty() && previewView != null) {
            String shownText = String.valueOf(previewView.getText()).strip();
            if (!"…".equals(shownText) && !"Говорите, затем «Стоп»".equals(shownText)) {
                text = shownText;
            }
        }
        if (text.isEmpty()) {
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) ims.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("TinyASR", text));
                Toast.makeText(ims, "Скопировано", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Copy failed", t);
        }
    }

    private static String resolveLanguage(Context context, float[] pcmForLid, int off, int len) {
        String setting = TinyVoiceSettings.getLanguage(context);
        if (!TinyVoiceSettings.LANG_AUTO.equals(setting)) {
            return setting;
        }
        if (pcmForLid != null && len >= SAMPLE_RATE && TinyModelStore.hasLid()) {
            try {
                float[] slice = new float[len];
                System.arraycopy(pcmForLid, off, slice, 0, len);
                TinyAsrNative.LidResult lid = TinyAsrNative.detectLanguage(
                        TinyModelStore.lidFile(), TinyModelStore.vadFile(), slice,
                        new String[]{"ru", "en", "uk"}, 2);
                if (lid != null && lid.lang != null && !lid.lang.isEmpty()) {
                    Log.i(TAG, "TinyLID detected " + lid.lang + " p=" + lid.probability);
                    return lid.lang;
                }
            } catch (Throwable t) {
                Log.w(TAG, "TinyLID failed, falling back to ru", t);
            }
        }
        return TinyVoiceSettings.LANG_RU;
    }

    private static void pushStreamDelta(int gen, float[] delta) {
        if (!shown || gen != generation) {
            return;
        }
        try {
            if (session == null) {
                String lang = delta.length > 0
                        ? resolveLanguage(ims, delta, 0, delta.length)
                        : TinyVoiceSettings.LANG_RU;
                session = TinyAsrNative.openLiveSession(
                        TinyModelStore.modelFile(), TinyModelStore.vadFile(), lang, 4);
                Log.i(TAG, "Live session opened lang=" + lang);
            }
            String preview = session.push(delta, 0, delta.length);
            if (preview != null && !preview.isEmpty() && gen == generation
                    && !preview.equals(lastPreview)) {
                lastPreview = preview;
                MAIN.post(() -> updatePreview(preview, gen));
            }
        } catch (Throwable t) {
            Log.e(TAG, "Stream push failed", t);
        }
    }

    private static void updatePreview(String text, int gen) {
        if (gen != generation || !shown) {
            return;
        }
        if (previewView != null) {
            previewView.setText(text);
        }
        if (copyButton != null && text != null && !text.strip().isEmpty()) {
            copyButton.setVisibility(View.VISIBLE);
        }
        if (previewScroll != null) {
            previewScroll.post(() -> {
                if (previewScroll != null) {
                    previewScroll.fullScroll(View.FOCUS_DOWN);
                }
            });
        }
    }

    /** Stop button: stop capture while keeping the live session, finish & commit. */
    private static void stopAndFinish() {
        stopCapture(false);
        finishAndCommit();
    }

    /**
     * Stops microphone capture. When {@code dropSession} is true (settings open,
     * language switch), closes any active live session; when false (normal stop),
     * keeps it open so {@link #finishAndCommit()} can flush it directly.
     */
    private static void stopCapture(boolean dropSession) {
        recording = false;
        paused = false;
        MAIN.removeCallbacks(timerTick);
        Thread thread = recordThread;
        recordThread = null;
        if (thread != null) {
            try {
                thread.join(2500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (dropSession) {
            WORKER.execute(() -> {
                if (session != null) {
                    session.close();
                    session = null;
                }
            });
        }
        if (pauseButton != null) {
            pauseButton.setVisibility(View.GONE);
        }
        if (mainButton != null && ims != null && dropSession) {
            mainButton.setEnabled(true);
            mainButton.setText("Запись");
            mainButton.setBackground(roundRect(ims, ACCENT, 14));
            mainButton.setTextColor(FG_ON_ACCENT);
        }
    }

    private static void finishAndCommit() {
        if (finishing || ims == null) {
            return;
        }
        finishing = true;
        if (mainButton != null) {
            mainButton.setEnabled(false);
            mainButton.setText("Распознаю…");
            mainButton.setBackground(roundRect(ims, CHIP_BG, 14));
            mainButton.setTextColor(FG_DIM);
        }
        setStatus("Распознаю…");
        final InputMethodService contextIms = ims;
        final boolean stream = TinyVoiceSettings.isStreamMode(contextIms);
        final int gen = generation;
        WORKER.execute(() -> {
            String text = null;
            try {
                if (stream && session != null) {
                    // Flush any tail samples collected since the last streaming push.
                    float[] tail = null;
                    synchronized (samples) {
                        int remaining = samples.size() - pushedSamples;
                        if (remaining > 0) {
                            tail = new float[remaining];
                            for (int i = 0; i < remaining; i++) {
                                tail[i] = samples.get(pushedSamples + i);
                            }
                            pushedSamples = samples.size();
                        }
                    }
                    if (tail != null && tail.length > 0) {
                        session.push(tail, 0, tail.length);
                    }
                    text = session.finish();
                    session = null;
                } else {
                    float[] all;
                    synchronized (samples) {
                        all = new float[samples.size()];
                        for (int i = 0; i < all.length; i++) {
                            all[i] = samples.get(i);
                        }
                    }
                    if (session != null) {
                        session.close();
                        session = null;
                    }
                    if (all.length > 0) {
                        String lang = resolveLanguage(contextIms, all, 0, all.length);
                        text = TinyAsrNative.transcribeFile(
                                TinyModelStore.modelFile(), TinyModelStore.vadFile(), all, lang, 4);
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "Finish/transcribe failed", t);
                text = null;
            }
            Log.i(TAG, "Result: " + text);
            String recognized = text != null ? text.strip() : "";
            if (recognized.isEmpty()) {
                recognized = lastPreview.strip();
            }
            final String finalText = recognized;
            MAIN.post(() -> {
                finishing = false;
                if (mainButton != null) {
                    mainButton.setEnabled(true);
                }
                if (gen != generation || !shown) {
                    return;
                }
                if (finalText.isEmpty()) {
                    setStatus("Ничего не распозналось");
                    if (mainButton != null && ims != null) {
                        mainButton.setText("Запись");
                        mainButton.setBackground(roundRect(ims, ACCENT, 14));
                        mainButton.setTextColor(FG_ON_ACCENT);
                    }
                    return;
                }
                boolean committed = commit(contextIms, finalText);
                Log.i(TAG, "Commit=" + committed + " text=" + finalText);
                hideModal();
            });
        });
    }

    private static void cancelAndClose() {
        generation++; // invalidate queued pushes/finishes
        recording = false;
        paused = false;
        finishing = false;
        MAIN.removeCallbacks(timerTick);
        Thread thread = recordThread;
        recordThread = null;
        if (thread != null) {
            try {
                thread.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        WORKER.execute(() -> {
            if (session != null) {
                session.close();
                session = null;
            }
        });
        hideModal();
    }

    private static void hideModal() {
        recording = false;
        paused = false;
        MAIN.removeCallbacks(timerTick);
        PopupWindow popup = popupWindow;
        popupWindow = null;
        View watcher = imeVisibilityWatcher;
        imeVisibilityWatcher = null;
        FrameLayout current = scrim;
        scrim = null;
        shown = false;
        if (popup != null) {
            try {
                popup.dismiss();
            } catch (Throwable ignored) {
            }
        }
        if (watcher != null && watcher.getParent() instanceof ViewGroup) {
            ((ViewGroup) watcher.getParent()).removeView(watcher);
        }
        if (current != null && current.getParent() instanceof ViewGroup) {
            ((ViewGroup) current.getParent()).removeView(current);
        }
        InputMethodService service = ims;
        ims = null;
        if (service != null) {
            restoreKeyboard(service);
        }
    }

    /**
     * Restores only the large keyboard containers that were visible when the
     * modal opened (so the caller of hh.g cannot leave the keyboard blank),
     * leaving the suggest strip and its icons untouched.
     */
    private static void restoreKeyboard(InputMethodService service) {
        try {
            for (View container : keyboardContainers) {
                if (container != null && container.getVisibility() != View.VISIBLE) {
                    container.setVisibility(View.VISIBLE);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "restoreKeyboard failed", t);
        }
        keyboardContainers.clear();
        try {
            service.requestShowSelf(0);
        } catch (Throwable t) {
            Log.w(TAG, "requestShowSelf failed", t);
        }
        Log.i(TAG, "Keyboard restored");
    }

    private static void captureKeyboardContainers(View view, int minHeightPx) {
        keyboardContainers.clear();
        collectKeyboardContainers(view, minHeightPx);
    }

    private static void collectKeyboardContainers(View view, int minHeightPx) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof ViewGroup) {
            if (view.getHeight() >= minHeightPx) {
                keyboardContainers.add(view);
            }
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectKeyboardContainers(group.getChildAt(i), minHeightPx);
            }
        }
    }

    private static boolean commit(InputMethodService service, String text) {
        if (service == null || text == null || text.isEmpty()) {
            return false;
        }
        InputConnection ic = service.getCurrentInputConnection();
        if (ic == null) {
            return false;
        }
        return ic.commitText(text, 1);
    }

    private static void setStatus(String text) {
        if (statusView != null) {
            statusView.setText(text);
        }
    }

    private static void updateTimerText(long elapsedMs) {
        if (timerView == null) {
            return;
        }
        long seconds = Math.max(0L, elapsedMs) / 1000L;
        timerView.setText(String.format("%d:%02d", seconds / 60, seconds % 60));
    }

    // -- Debug WAV (test harness used on the emulator/device) ----------------

    private static void transcribeDebugWavIfPresent(Context context) {
        File wav = null;
        File extFiles = context.getExternalFilesDir(null);
        if (extFiles != null) {
            File candidate = new File(extFiles, TEST_WAV_NAME);
            if (candidate.isFile()) {
                wav = candidate;
            }
        }
        if (wav == null) {
            File downloadDir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            File candidate = new File(downloadDir, TEST_WAV_NAME);
            if (candidate.isFile()) {
                wav = candidate;
            }
        }
        if (wav == null) {
            return;
        }
        final File found = wav;
        final int gen = generation;
        WORKER.execute(() -> {
            try {
                float[] pcm = readWav(found);
                Log.i(TAG, "Debug WAV found: " + found.getAbsolutePath()
                        + ", samples=" + pcm.length);
                String text = TinyAsrNative.transcribeFile(
                        TinyModelStore.modelFile(), TinyModelStore.vadFile(), pcm, "ru", 4);
                Log.i(TAG, "Result (test-wav): " + text);
                String recognized = text != null ? text.strip() : "";
                MAIN.post(() -> {
                    if (!shown || recognized.isEmpty()) {
                        return;
                    }
                    lastPreview = recognized;
                    updatePreview(recognized, gen);
                    boolean committed = commit(ims, recognized);
                    setStatus(committed
                            ? "Вставлено: " + recognized
                            : "Некуда вставлять текст");
                });
            } catch (Throwable t) {
                Log.w(TAG, "Debug WAV unreadable, ignoring", t);
            }
        });
    }

    /** Minimal WAV reader: PCM16 mono (any container rate, data used as-is). */
    private static float[] readWav(File file) throws Exception {
        byte[] bytes;
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            bytes = out.toByteArray();
        }
        if (bytes.length < 44 || bytes[0] != 'R' || bytes[1] != 'I' || bytes[2] != 'F'
                || bytes[3] != 'F') {
            throw new IllegalArgumentException("Not a WAV file");
        }
        int dataOffset = -1;
        int dataLength = 0;
        for (int i = 12; i + 8 <= bytes.length; ) {
            String id = new String(bytes, i, 4, "US-ASCII");
            int size = ByteBuffer.wrap(bytes, i + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if (size < 0) {
                break;
            }
            if ("data".equals(id)) {
                dataOffset = i + 8;
                dataLength = Math.min(size, bytes.length - dataOffset);
                break;
            }
            i += 8 + size + (size % 2);
        }
        if (dataOffset < 0) {
            throw new IllegalArgumentException("WAV has no data chunk");
        }
        int count = dataLength / 2;
        float[] pcm = new float[count];
        ByteBuffer data = ByteBuffer.wrap(bytes, dataOffset, dataLength)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            pcm[i] = data.getShort(i * 2) / 32768f;
        }
        return pcm;
    }

    // -- Helpers ---------------------------------------------------------------

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static GradientDrawable roundRect(Context context, int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    /** Small level waveform: rotating RMS bars, newest on the right. */
    private static final class WaveView extends View {
        private final float[] levels = new float[36];
        private int head;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        WaveView(Context context) {
            super(context);
            paint.setColor(ACCENT);
        }

        void reset() {
            java.util.Arrays.fill(levels, 0f);
            head = 0;
            invalidate();
        }

        void addLevel(float rms) {
            levels[head] = Math.min(1f, rms * 6f);
            head = (head + 1) % levels.length;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w == 0 || h == 0) {
                return;
            }
            int bars = levels.length;
            float barW = (float) w / bars;
            float radius = Math.min(barW * 0.32f, h * 0.22f);
            for (int i = 0; i < bars; i++) {
                float level = levels[(head + i) % bars];
                float barH = Math.max(radius * 2, level * (h * 0.86f));
                float left = i * barW + barW * 0.22f;
                float right = i * barW + barW * 0.78f;
                float top = (h - barH) / 2f;
                float bottom = top + barH;
                canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
            }
        }
    }
}
