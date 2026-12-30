/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Customizable dictation overlay for YKeyboard Voice (TinyASR), matching the Gboard/SwiftKey
 * voice panel: system light/dark themes, Card / Glass / Capsule surfaces, 6 accents, 60fps
 * recording indicators, one-handed docking with side rail, live drag-to-resize handles,
 * live 3-tab panel editor, Undo banner, inline TinyASR model downloader, and embedded settings.
 */
public final class VoiceDictationOverlay {
    private static final String TAG_MODAL = "yk_voice_dictation_modal";
    private static final String TAG_TITLE = "yk_voice_dictation_title";
    private static final String TAG_STATUS = "yk_voice_dictation_status";
    private static final String TAG_TIMER = "yk_voice_dictation_timer";
    private static final String TAG_PREVIEW = "yk_voice_dictation_preview";
    private static final String TAG_PREVIEW_SCROLL = "yk_voice_dictation_preview_scroll";
    private static final String TAG_WAVEFORM = "yk_voice_dictation_waveform";
    private static final String TAG_INDICATOR = "yk_voice_dictation_indicator";
    private static final String TAG_AURORA = "yk_voice_dictation_aurora";
    private static final String TAG_PAUSE_BOX = "yk_voice_dictation_pause_box";
    private static final String TAG_PAUSE_ICON = "yk_voice_dictation_pause_icon";
    private static final String TAG_COPY_BTN = "yk_voice_dictation_copy_btn";
    private static final String TAG_LANG_BTN = "yk_voice_dictation_lang_btn";
    private static final String TAG_HEADER_LANG_PILL = "yk_voice_dictation_header_lang_pill";
    private static final String TAG_LANG_SWITCHER_ROW = "yk_voice_dictation_lang_row";
    private static final String TAG_DL_PROGRESS = "yk_voice_dl_progress";
    private static final String TAG_DL_STATUS = "yk_voice_dl_status";
    private static final String TAG_DL_BUTTON = "yk_voice_dl_button";
    private static final String TAG_DL_DELETE = "yk_voice_dl_delete";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static boolean sStreamMode = true;
    private static boolean sDirectEditorInsert = false;
    private static boolean sModelReady = false;
    private static boolean sDownloading = false;
    private static int sDownloadPercent = 0;
    private static String sDownloadLabel = "";
    private static boolean sPaused = false;
    private static long sElapsedMs = 0L;
    private static String sStatusText = "";
    private static String sTranscriptText = "";
    private static boolean sEditMode = false;
    private static boolean sSettingsMode = false;
    private static VoicePanelEditorController sEditorController = null;

    private static PopupWindow sActivePopup = null;
    private static final List<PopupWindow> sTrackedPopups = new ArrayList<>();
    private static View sPopupHost = null;
    private static View sImeVisibilityWatcher = null;
    private static View.OnAttachStateChangeListener sHostDetachListener = null;
    private static View.OnLayoutChangeListener sHostLayoutListener = null;
    private static int sRenderedOrientation = Configuration.ORIENTATION_UNDEFINED;
    private static int sRenderedWidthPx = 0;

    // Live view references for 60fps in-place drag/slider resizing
    private static LinearLayout sLivePanelRow = null;
    private static View sLivePanelCard = null;
    private static LinearLayout sLivePanelInner = null;
    private static ScrollView sLivePreviewScroll = null;
    private static View sLiveWaveform = null;
    private static LinearLayout sLiveRow1 = null;
    private static LinearLayout sLiveRow2 = null;
    private static TextView sLiveStatusTv = null;
    private static int sLiveScreenW = 0;
    private static int sLiveBottomInset = 0;
    private static boolean sLiveLandscapeSplit = false;
    private static LinearLayout sLiveOuterSheet = null;
    private static FrameLayout sLivePreviewSlot = null;
    private static boolean sLiveWasEditMode = false;
    private static boolean sLiveWasLandscapeSplit = false;
    private static Runnable sUndoExpireRunnable = null;
    private static boolean sUndoBannerActive = false;

    private VoiceDictationOverlay() {}

    public static boolean isEditMode() {
        return sEditMode;
    }

    public static boolean isSettingsMode() {
        return sSettingsMode;
    }

    public static void show(
            InputMethodService ims,
            boolean streamMode,
            boolean directEditorInsert,
            boolean modelReady,
            boolean downloading) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                sStreamMode = streamMode;
                sDirectEditorInsert = streamMode && directEditorInsert;
                sModelReady = modelReady;
                sDownloading = downloading;
                sDownloadPercent = 0;
                sDownloadLabel = "";
                sPaused = TinyDictationModal.isPaused();
                sElapsedMs = TinyDictationModal.getElapsedMs();
                sTranscriptText = TinyDictationModal.getCurrentModalText();
                clearUndoBannerState();
                if (!modelReady) {
                    sStatusText = downloading
                            ? "Скачиваю модель TinyASR…"
                            : "Модель TinyASR (~33 МБ) не скачана";
                } else if (!TinyVoiceSettings.isPanelHintSeen(ims)) {
                    sStatusText = "Совет: тяните ручку для размера \u00b7 \u270e — редактор";
                    TinyVoiceSettings.setPanelHintSeen(ims, true);
                } else {
                    sStatusText = sDirectEditorInsert ? "Говорите…" : "Слушаю…";
                }
                sEditMode = false;
                sSettingsMode = false;
                sEditorController = null;
                renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
            } catch (Throwable ignored) {}
        });
    }

    public static void updateSessionFlags(
            InputMethodService ims,
            boolean streamMode,
            boolean directEditorInsert,
            boolean modelReady,
            boolean downloading) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                sStreamMode = streamMode;
                sDirectEditorInsert = streamMode && directEditorInsert;
                sModelReady = modelReady;
                sDownloading = downloading;
                if (findModal(ims) == null) return;
                VoicePanelConfig cfg = (sEditMode && sEditorController != null)
                        ? sEditorController.getDraft()
                        : TinyVoiceSettings.getPanelConfig(ims);
                renderDynamicModal(ims, cfg);
            } catch (Throwable ignored) {}
        });
    }

    public static void updateDownloadProgress(
            InputMethodService ims, boolean downloading, String label, int percent) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                sDownloading = downloading;
                sDownloadLabel = label == null ? "" : label;
                sDownloadPercent = Math.max(0, Math.min(100, percent));
                View modal = findModal(ims);
                if (modal == null) return;
                String statusLine = downloading
                        ? ("Скачиваю: " + sDownloadLabel + (percent >= 0 ? " \u00b7 " + sDownloadPercent + "%" : ""))
                        : sDownloadLabel;
                View bar = modal.findViewWithTag(TAG_DL_PROGRESS);
                if (bar instanceof ProgressBar) {
                    bar.setVisibility(downloading ? View.VISIBLE : View.GONE);
                    ((ProgressBar) bar).setProgress(sDownloadPercent);
                }
                View dlStatus = modal.findViewWithTag(TAG_DL_STATUS);
                if (dlStatus instanceof TextView) {
                    ((TextView) dlStatus).setText(statusLine);
                }
                View dlBtn = modal.findViewWithTag(TAG_DL_BUTTON);
                if (dlBtn instanceof TextView) {
                    dlBtn.setEnabled(!downloading);
                    ((TextView) dlBtn).setText(downloading
                            ? ("Загрузка… " + sDownloadPercent + "%")
                            : (sModelReady ? "Перекачать" : "Скачать модель (33 МБ)"));
                }
                View delBtn = modal.findViewWithTag(TAG_DL_DELETE);
                if (delBtn != null) {
                    delBtn.setVisibility(sModelReady && !downloading ? View.VISIBLE : View.GONE);
                }
                if (!sEditMode && !sSettingsMode) {
                    View st = modal.findViewWithTag(TAG_STATUS);
                    if (st instanceof TextView && downloading) {
                        ((TextView) st).setText(statusLine);
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    public static void openSettings(InputMethodService ims) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                if (sSettingsMode) return;
                TinyDictationModal.setPausedFromOverlay(true);
                sPaused = true;
                sEditMode = false;
                sEditorController = null;
                sSettingsMode = true;
                renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
            } catch (Throwable ignored) {}
        });
    }

    public static void closeSettings(InputMethodService ims) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                if (!sSettingsMode) return;
                sSettingsMode = false;
                sStreamMode = TinyVoiceSettings.isStreamMode(ims);
                sDirectEditorInsert = sStreamMode && TinyVoiceSettings.isDirectEditorInsert(ims);
                sModelReady = TinyModelStore.isReady();
                sDownloading = TinyModelStore.isDownloading();
                if (!sModelReady) {
                    sStatusText = sDownloading
                            ? "Скачиваю модель TinyASR…"
                            : "Модель TinyASR (~33 МБ) не скачана";
                } else {
                    sStatusText = sPaused ? "На паузе" : (sDirectEditorInsert ? "Говорите…" : "Слушаю…");
                }
                renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
                if (sModelReady && !TinyDictationModal.isRecording()) {
                    TinyDictationModal.startRecordingFromOverlay();
                }
            } catch (Throwable ignored) {}
        });
    }

    public static void refreshLiveHeader(InputMethodService ims) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                View modal = findModal(ims);
                if (modal == null) return;
                View headerLangPill = modal.findViewWithTag(TAG_HEADER_LANG_PILL);
                if (headerLangPill instanceof TextView) {
                    ((TextView) headerLangPill).setText(formatHeaderLangPillLabel(ims) + " \u25be");
                }
                View langBtn = modal.findViewWithTag(TAG_LANG_BTN);
                if (langBtn instanceof TextView) {
                    ((TextView) langBtn).setText(formatLanguageButtonLabel(ims));
                }
                View langRow = modal.findViewWithTag(TAG_LANG_SWITCHER_ROW);
                if (langRow instanceof LinearLayout) {
                    VoicePanelConfig cfg = TinyVoiceSettings.getPanelConfig(ims);
                    VoicePanelTheme.Palette p = VoicePanelTheme.resolvePalette(ims, cfg);
                    String current = TinyDictationModal.getCurrentLanguageCodeForOverlay(ims);
                    LinearLayout row = (LinearLayout) langRow;
                    for (int i = 0; i < row.getChildCount(); i++) {
                        View child = row.getChildAt(i);
                        if (!(child instanceof TextView) || !(child.getTag() instanceof String)) continue;
                        String code = (String) child.getTag();
                        boolean active = code.equalsIgnoreCase(current);
                        TextView chip = (TextView) child;
                        chip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                        chip.setTextColor(active ? Color.WHITE : p.fgCol);
                        chip.setBackground(VoicePanelTheme.makeRipplePill(
                                ims, active ? p.accentFill : p.cardCol,
                                active ? p.accentFill : p.strokeCol, 1, 12, p.rippleCol));
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    private static void enterEditMode(InputMethodService ims) {
        enterEditMode(ims, VoicePanelEditorController.TAB_BUTTONS);
    }

    private static void enterEditMode(InputMethodService ims, int initialTab) {
        if (ims == null) return;
        if (sEditMode && sEditorController != null) {
            sEditorController.openTab(initialTab);
            return;
        }
        TinyDictationModal.setPausedFromOverlay(true);
        sPaused = true;
        sSettingsMode = false;
        sStatusText = "На паузе \u00b7 Редактор панели";
        sEditMode = true;
        VoicePanelConfig current = TinyVoiceSettings.getPanelConfig(ims);
        sEditorController = new VoicePanelEditorController(current, initialTab, new VoicePanelEditorController.Callbacks() {
            @Override
            public void onDraftChanged() {
                if (sEditMode && sEditorController != null) {
                    renderDynamicModal(ims, sEditorController.getDraft());
                }
            }

            @Override
            public void onLiveDimensionsChanged(VoicePanelConfig draft) {
                if (sEditMode && draft != null) {
                    applyLiveDimensionPreview(ims, draft, null);
                }
            }

            @Override
            public void onSave(VoicePanelConfig config) {
                TinyVoiceSettings.setPanelConfig(ims, config);
                sEditMode = false;
                sEditorController = null;
                sStatusText = sPaused ? "На паузе" : "Слушаю…";
                renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
                Toast.makeText(ims, "Панель диктовки сохранена", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onCancel() {
                sEditMode = false;
                sEditorController = null;
                sStatusText = sPaused ? "На паузе" : "Слушаю…";
                renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
            }
        });
        renderDynamicModal(ims, sEditorController.getDraft());
    }

    private static void mutateActiveConfigAndRerender(InputMethodService ims, ConfigMutator mutator) {
        if (sEditMode && sEditorController != null) {
            mutator.mutate(sEditorController.getDraft());
            renderDynamicModal(ims, sEditorController.getDraft());
        } else {
            VoicePanelConfig cfg = TinyVoiceSettings.getPanelConfig(ims);
            mutator.mutate(cfg);
            TinyVoiceSettings.setPanelConfig(ims, cfg);
            renderDynamicModal(ims, cfg);
        }
    }

    private interface ConfigMutator {
        void mutate(VoicePanelConfig cfg);
    }

    private static void clearLiveRefs() {
        sLivePanelRow = null;
        sLivePanelCard = null;
        sLivePanelInner = null;
        sLivePreviewScroll = null;
        sLiveWaveform = null;
        sLiveRow1 = null;
        sLiveRow2 = null;
        sLiveStatusTv = null;
        sLiveScreenW = 0;
        sLiveBottomInset = 0;
        sLiveLandscapeSplit = false;
        sLiveOuterSheet = null;
        sLivePreviewSlot = null;
        sLiveWasEditMode = false;
        sLiveWasLandscapeSplit = false;
    }

    private static void applyLiveDimensionPreview(InputMethodService ims, VoicePanelConfig cfg, String statusOverride) {
        if (ims == null || cfg == null || sLivePanelCard == null) return;
        try {
            VoicePanelTheme.Palette p = VoicePanelTheme.resolvePalette(ims, cfg);
            VoicePanelTheme.Dimensions dim = VoicePanelTheme.resolveDimensions(cfg);

            if (!sLiveLandscapeSplit && sLiveScreenW > 0) {
                ViewGroup.LayoutParams cardLp = sLivePanelCard.getLayoutParams();
                if (cardLp instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) cardLp;
                    int effPct = cfg.effectiveWidthPercent();
                    if (cfg.isOneHand()) {
                        int sideMargin = dp(ims, Math.min(p.sideMarginDp, 6));
                        lp.width = computeOneHandCardWidthPx(ims, sLiveScreenW, effPct, sideMargin);
                    } else if (effPct >= 99) {
                        int sideMargin = dp(ims, p.sideMarginDp);
                        lp.width = Math.max(dp(ims, 240), sLiveScreenW - sideMargin * 2);
                    } else {
                        lp.width = Math.max(dp(ims, 240), Math.round(sLiveScreenW * (effPct / 100f)));
                    }
                    sLivePanelCard.setLayoutParams(lp);
                }
            }

            if (sLivePanelInner != null) {
                applyPanelInnerPadding(ims, sLivePanelInner, cfg, p, dim, sLiveBottomInset, sLiveLandscapeSplit);
            }
            if (sLivePreviewScroll != null) {
                ViewGroup.LayoutParams plp = sLivePreviewScroll.getLayoutParams();
                if (plp != null) {
                    plp.height = dp(ims, dim.previewHeightDp);
                    sLivePreviewScroll.setLayoutParams(plp);
                }
            }
            if (sLiveWaveform != null) {
                ViewGroup.LayoutParams wlp = sLiveWaveform.getLayoutParams();
                if (wlp != null) {
                    wlp.height = dp(ims, sLiveWaveform instanceof VoicePanelIndicator.LiveIndicatorView
                            ? resolveIndicatorHeightDp(cfg, dim)
                            : dim.waveHeightDp);
                    sLiveWaveform.setLayoutParams(wlp);
                }
            }
            if (sLiveRow1 != null) {
                int r1h = dp(ims, dim.row1HeightDp);
                for (int i = 0; i < sLiveRow1.getChildCount(); i++) {
                    View child = sLiveRow1.getChildAt(i);
                    ViewGroup.LayoutParams clp = child.getLayoutParams();
                    if (clp != null) {
                        clp.height = r1h;
                        child.setLayoutParams(clp);
                    }
                }
            }
            if (sLiveRow2 != null) {
                int r2h = dp(ims, dim.row2HeightDp);
                for (int i = 0; i < sLiveRow2.getChildCount(); i++) {
                    View child = sLiveRow2.getChildAt(i);
                    ViewGroup.LayoutParams clp = child.getLayoutParams();
                    if (clp != null) {
                        clp.height = r2h;
                        child.setLayoutParams(clp);
                    }
                }
            }

            if (sLivePanelRow != null && !sLiveLandscapeSplit) {
                ViewGroup.LayoutParams rlp = sLivePanelRow.getLayoutParams();
                if (rlp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) rlp;
                    if (sEditMode) {
                        mlp.bottomMargin = dp(ims, Math.min(cfg.bottomOffsetDp, 28));
                    } else {
                        mlp.bottomMargin = dp(ims, p.bottomMarginDp + cfg.bottomOffsetDp) + sLiveBottomInset;
                    }
                    sLivePanelRow.setLayoutParams(mlp);
                }
            }

            if (sLiveStatusTv != null) {
                if (statusOverride != null) {
                    sLiveStatusTv.setText(statusOverride);
                } else if (sEditMode) {
                    sLiveStatusTv.setText("Ширина " + cfg.effectiveWidthPercent()
                            + "% \u00b7 Высота " + cfg.heightScale
                            + "% \u00b7 Отступ " + cfg.bottomOffsetDp + " dp");
                }
            }
        } catch (Throwable ignored) {}
    }

    private static int computeOneHandCardWidthPx(Context ctx, int screenW, int pct, int sideMarginPx) {
        int desired = Math.round(screenW * (pct / 100f)) - sideMarginPx;
        int minSideRailPx = dp(ctx, 50);
        int maxAllowed = Math.max(dp(ctx, 220), screenW - minSideRailPx - sideMarginPx);
        return Math.max(dp(ctx, 220), Math.min(maxAllowed, desired));
    }

    private static TransitionSet makeSmoothTransition(long boundsMs, long fadeInMs, long fadeOutMs) {
        TransitionSet set = new TransitionSet();
        set.setOrdering(TransitionSet.ORDERING_TOGETHER);
        PathInterpolator interp = new PathInterpolator(0.2f, 0f, 0f, 1f);
        ChangeBounds cb = new ChangeBounds();
        cb.setDuration(boundsMs);
        cb.setInterpolator(interp);
        Fade fadeOut = new Fade(Fade.OUT);
        fadeOut.setDuration(fadeOutMs);
        fadeOut.setInterpolator(interp);
        Fade fadeIn = new Fade(Fade.IN);
        fadeIn.setDuration(fadeInMs);
        fadeIn.setInterpolator(interp);
        set.addTransition(cb);
        set.addTransition(fadeOut);
        set.addTransition(fadeIn);
        return set;
    }

    private static ChangeBounds makeBoundsOnlyTransition(long boundsMs) {
        ChangeBounds cb = new ChangeBounds();
        cb.setDuration(boundsMs);
        cb.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        return cb;
    }

    private static LinearLayout buildPortraitPanelRow(
            InputMethodService ims,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p,
            View panelCard,
            int screenWidthPx,
            int bottomInset,
            boolean sheetBackdropToBottom) {
        LinearLayout panelRow = new LinearLayout(ims);
        panelRow.setOrientation(LinearLayout.HORIZONTAL);
        panelRow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        panelRow.setClickable(false);
        panelRow.setFocusable(false);

        int effPct = cfg.effectiveWidthPercent();
        if (sheetBackdropToBottom) {
            GradientDrawable sheetBg = new GradientDrawable();
            sheetBg.setColor(p.dark ? 0xFF101218 : 0xFFE9EDF5);
            float r = dp(ims, p.cornerDp);
            sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            panelRow.setBackground(sheetBg);
            panelRow.setPadding(0, 0, 0, dp(ims, p.bottomMarginDp) + bottomInset);
        }
        if (cfg.isOneHand() && !sSettingsMode) {
            int sideMargin = dp(ims, Math.min(p.sideMarginDp, 6));
            int cardW = computeOneHandCardWidthPx(ims, screenWidthPx, effPct, sideMargin);
            LinearLayout sideRail = buildOneHandSideRail(ims, cfg, p, sEditMode);
            LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            railLp.gravity = Gravity.CENTER_VERTICAL;

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (VoicePanelConfig.HAND_RIGHT.equals(cfg.handMode)) {
                cardLp.rightMargin = sideMargin;
                panelRow.addView(sideRail, railLp);
                panelRow.addView(panelCard, cardLp);
            } else {
                cardLp.leftMargin = sideMargin;
                panelRow.addView(panelCard, cardLp);
                panelRow.addView(sideRail, railLp);
            }
        } else if (effPct >= 99 || sSettingsMode) {
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int sideMargin = dp(ims, p.sideMarginDp);
            cardLp.leftMargin = sideMargin;
            cardLp.rightMargin = sideMargin;
            panelRow.addView(panelCard, cardLp);
        } else {
            int cardW = Math.max(dp(ims, 240), Math.round(screenWidthPx * (effPct / 100f)));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
            panelRow.addView(panelCard, cardLp);
        }
        return panelRow;
    }

    private static void renderDynamicModal(InputMethodService ims, VoicePanelConfig cfg) {
        Dialog window = ims.getWindow();
        if (window == null || window.getWindow() == null) return;
        View decorView = window.getWindow().getDecorView();
        if (!(decorView instanceof ViewGroup)) return;
        ViewGroup decor = (ViewGroup) decorView;
        FrameLayout host = findBestFrameHost(decor);
        if (host == null) return;

        DisplayMetrics dm = ims.getResources().getDisplayMetrics();
        int currentOrientation = ims.getResources().getConfiguration().orientation;
        boolean canReusePopup = sActivePopup != null
                && sActivePopup.isShowing()
                && sPopupHost == host
                && sActivePopup.getContentView() instanceof FrameLayout
                && currentOrientation == sRenderedOrientation
                && Math.abs(dm.widthPixels - sRenderedWidthPx) <= dp(ims, 80);

        final int preservedBottomInset = canReusePopup ? sLiveBottomInset : 0;
        final FrameLayout modal;
        if (canReusePopup) {
            modal = (FrameLayout) sActivePopup.getContentView();
        } else {
            dismissActivePopup();
            removeExistingModal(decor);
            modal = new FrameLayout(ims);
            modal.setTag(TAG_MODAL);
            modal.setClickable(false);
            modal.setFocusable(false);
        }

        VoicePanelTheme.Palette p = VoicePanelTheme.resolvePalette(ims, cfg);

        LinearLayout outerSheet = new LinearLayout(ims);
        outerSheet.setOrientation(LinearLayout.VERTICAL);
        outerSheet.setClickable(sEditMode || sSettingsMode);
        outerSheet.setFocusable(false);

        boolean willUsePopup = host.getWindowToken() != null;
        int bottomInset = canReusePopup ? preservedBottomInset
                : (willUsePopup ? 0 : resolveBottomNavInset(ims, decor, host));

        int realScreenH = dm.heightPixels;
        try {
            WindowManager wm = (WindowManager) ims.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    realScreenH = wm.getMaximumWindowMetrics().getBounds().height();
                } else if (wm.getDefaultDisplay() != null) {
                    DisplayMetrics realDm = new DisplayMetrics();
                    wm.getDefaultDisplay().getRealMetrics(realDm);
                    realScreenH = realDm.heightPixels;
                }
            }
        } catch (Throwable ignored) {}
        final int rawNavPx = Math.max(getRawNavBarInsetPx(decor, host), getSystemNavBarHeightPx(ims));
        final int screenHFinal = realScreenH;

        float density = Math.max(1f, dm.density);
        int widthDp = Math.round(dm.widthPixels / density);
        int heightDp = Math.round(dm.heightPixels / density);
        boolean dmIncludesNav = rawNavPx > 0 && realScreenH > 0 && dm.heightPixels >= realScreenH - dp(ims, 4);
        int navInsetDpForEditor = dmIncludesNav ? Math.round(rawNavPx / density) : 0;
        int usableHeightDp = Math.max(280, heightDp - navInsetDpForEditor);
        boolean landscapeSplit = sEditMode && sEditorController != null
                && VoicePanelEditorController.isLandscapeSplitDimensions(
                currentOrientation == Configuration.ORIENTATION_LANDSCAPE, widthDp, heightDp);

        final VoicePanelTheme.Dimensions dim = VoicePanelTheme.resolveDimensions(cfg, usableHeightDp);

        sLiveScreenW = dm.widthPixels;
        sLiveBottomInset = bottomInset;
        sLiveLandscapeSplit = landscapeSplit;

        View panelCard;
        if (sSettingsMode) {
            panelCard = buildSettingsCard(ims, cfg, p, bottomInset);
        } else {
            int targetMinHeightPx = (!sEditMode && !landscapeSplit && cfg.matchKeyboardHeight)
                    ? findKeyboardHeight(ims, dm.heightPixels)
                    : 0;
            panelCard = buildPanelCard(ims, cfg, p, dim, sEditMode,
                    sEditMode ? 0 : bottomInset, landscapeSplit, targetMinHeightPx);
        }
        sLivePanelCard = panelCard;

        int safeBottomOffsetDp = usableHeightDp < 460
                ? Math.min(cfg.bottomOffsetDp, 16)
                : cfg.bottomOffsetDp;
        boolean sheetBackdropToBottom = !sEditMode && !sSettingsMode
                && cfg.bottomOffsetDp == 0
                && (cfg.isOneHand() || cfg.effectiveWidthPercent() < 99);

        boolean canReuseEditShell = canReusePopup
                && sEditMode
                && sLiveWasEditMode
                && !sSettingsMode
                && sEditorController != null
                && sLiveOuterSheet != null
                && sLivePreviewSlot != null
                && sLiveOuterSheet.getParent() == modal
                && landscapeSplit == sLiveWasLandscapeSplit;
        if (canReuseEditShell) {
            GradientDrawable editScrim = new GradientDrawable();
            editScrim.setColor(p.dark ? 0xFF0E1117 : 0xFFE9EEF6);
            float sr = dp(ims, 16);
            editScrim.setCornerRadii(new float[]{sr, sr, sr, sr, 0, 0, 0, 0});
            sLiveOuterSheet.setBackground(editScrim);

            TransitionManager.endTransitions(sLiveOuterSheet);
            TransitionManager.beginDelayedTransition(sLiveOuterSheet, makeBoundsOnlyTransition(170L));

            sLivePreviewSlot.removeAllViews();
            if (landscapeSplit) {
                sLivePanelRow = null;
                FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cardLp.gravity = Gravity.BOTTOM;
                int splitSideMargin = Math.min(dp(ims, p.sideMarginDp), dp(ims, 10));
                cardLp.leftMargin = splitSideMargin;
                cardLp.rightMargin = splitSideMargin;
                cardLp.bottomMargin = 0;
                sLivePreviewSlot.addView(panelCard, cardLp);
            } else {
                LinearLayout panelRow = buildPortraitPanelRow(
                        ims, cfg, p, panelCard, dm.widthPixels, bottomInset, false);
                sLivePanelRow = panelRow;
                FrameLayout.LayoutParams rowLp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                rowLp.bottomMargin = dp(ims, Math.min(safeBottomOffsetDp, 24));
                sLivePreviewSlot.addView(panelRow, rowLp);
            }

            int bodyDp = VoicePanelEditorController.computeBodyHeightDp(
                    landscapeSplit, heightDp, sEditorController.isPickerOpen(), navInsetDpForEditor, cfg.heightScale);
            if (sEditorController.refreshInPlace(dp(ims, bodyDp))) {
                return;
            }
        }

        if (sEditMode) {
            GradientDrawable editScrim = new GradientDrawable();
            editScrim.setColor(p.dark ? 0xFF0E1117 : 0xFFE9EEF6);
            float sr = dp(ims, 16);
            editScrim.setCornerRadii(new float[]{sr, sr, sr, sr, 0, 0, 0, 0});
            outerSheet.setBackground(editScrim);
        }

        FrameLayout editPreviewSlot = null;
        if (landscapeSplit) {
            sLivePanelRow = null;
            outerSheet.setOrientation(LinearLayout.HORIZONTAL);
            outerSheet.setGravity(Gravity.BOTTOM);
            outerSheet.setPadding(dp(ims, 8), dp(ims, 4), dp(ims, 8), dp(ims, 6) + bottomInset);

            FrameLayout previewHolder = new FrameLayout(ims);
            FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.gravity = Gravity.BOTTOM;
            int splitSideMargin = Math.min(dp(ims, p.sideMarginDp), dp(ims, 10));
            cardLp.leftMargin = splitSideMargin;
            cardLp.rightMargin = splitSideMargin;
            cardLp.bottomMargin = 0;
            previewHolder.addView(panelCard, cardLp);
            editPreviewSlot = previewHolder;

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f);
            leftLp.rightMargin = dp(ims, 8);
            outerSheet.addView(previewHolder, leftLp);

            int landBodyDp = VoicePanelEditorController.computeBodyHeightDp(
                    true, heightDp, sEditorController.isPickerOpen(), navInsetDpForEditor, cfg.heightScale);
            View editorDock = sEditorController.buildEditorDock(ims, dp(ims, landBodyDp));
            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f);
            outerSheet.addView(editorDock, rightLp);
        } else {
            if (sEditMode) {
                outerSheet.setPadding(0, dp(ims, 4), 0, 0);
            }

            LinearLayout panelRow = buildPortraitPanelRow(
                    ims, cfg, p, panelCard, dm.widthPixels, bottomInset, sheetBackdropToBottom);
            sLivePanelRow = panelRow;

            if (sEditMode) {
                FrameLayout previewSlot = new FrameLayout(ims);
                FrameLayout.LayoutParams rowLp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                rowLp.bottomMargin = dp(ims, Math.min(safeBottomOffsetDp, 24));
                previewSlot.addView(panelRow, rowLp);
                editPreviewSlot = previewSlot;
                outerSheet.addView(previewSlot, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (sheetBackdropToBottom) {
                    rowLp.bottomMargin = 0;
                } else if (p.bottomMarginDp > 0 || safeBottomOffsetDp > 0) {
                    rowLp.bottomMargin = dp(ims, p.bottomMarginDp + safeBottomOffsetDp) + bottomInset;
                }
                outerSheet.addView(panelRow, rowLp);
            }

            if (sEditMode && sEditorController != null) {
                int portraitBodyDp = VoicePanelEditorController.computeBodyHeightDp(
                        false, heightDp, sEditorController.isPickerOpen(), navInsetDpForEditor, cfg.heightScale);
                View editorDock = sEditorController.buildEditorDock(ims, dp(ims, portraitBodyDp));
                LinearLayout.LayoutParams dockLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dockLp.topMargin = dp(ims, 8);
                dockLp.leftMargin = dp(ims, 6);
                dockLp.rightMargin = dp(ims, 6);
                dockLp.bottomMargin = dp(ims, 6) + bottomInset;
                outerSheet.addView(editorDock, dockLp);
            }
        }

        sLiveOuterSheet = outerSheet;
        sLivePreviewSlot = sEditMode ? editPreviewSlot : null;
        sLiveWasEditMode = sEditMode;
        sLiveWasLandscapeSplit = landscapeSplit;

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        sheetLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;

        if (canReusePopup && sActivePopup != null) {
            TransitionManager.endTransitions(modal);
            TransitionManager.beginDelayedTransition(modal, makeSmoothTransition(190L, 150L, 90L));
            modal.removeAllViews();
            modal.addView(outerSheet, sheetLp);
            final PopupWindow activePopupRef = sActivePopup;
            if (rawNavPx > 0 && screenHFinal > 0) {
                modal.post(() -> {
                    try {
                        if (sActivePopup != activePopupRef || !activePopupRef.isShowing()) return;
                        int[] modalLoc = new int[2];
                        modal.getLocationOnScreen(modalLoc);
                        int modalBottom = modalLoc[1] + modal.getHeight();
                        int safeBottom = screenHFinal - rawNavPx;
                        if (modalBottom > safeBottom + dp(ims, 2)) {
                            int overlap = Math.min(rawNavPx, modalBottom - safeBottom);
                            applyDynamicBottomInset(ims, panelCard, outerSheet, cfg, p, dim, overlap);
                        }
                    } catch (Throwable ignored) {}
                });
            }
            return;
        }

        modal.addView(outerSheet, sheetLp);
        outerSheet.setAlpha(0f);
        outerSheet.setTranslationY(dp(ims, 20));
        outerSheet.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                .start();

        boolean shownInPopup = false;
        if (host.getWindowToken() != null) {
            try {
                PopupWindow popup = new PopupWindow(
                        modal,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        false);
                popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                popup.setTouchable(true);
                popup.setOutsideTouchable(false);
                popup.setClippingEnabled(false);
                popup.setAnimationStyle(0);
                popup.setElevation(dp(ims, 24));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    popup.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG);
                }
                popup.showAtLocation(host, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0);

                if (rawNavPx > 0 && screenHFinal > 0) {
                    modal.post(() -> {
                        try {
                            if (sActivePopup != popup || !popup.isShowing()) return;
                            int[] modalLoc = new int[2];
                            modal.getLocationOnScreen(modalLoc);
                            int modalBottom = modalLoc[1] + modal.getHeight();
                            int safeBottom = screenHFinal - rawNavPx;
                            if (modalBottom > safeBottom + dp(ims, 2)) {
                                int overlap = Math.min(rawNavPx, modalBottom - safeBottom);
                                applyDynamicBottomInset(ims, panelCard, outerSheet, cfg, p, dim, overlap);
                            }
                        } catch (Throwable ignored) {}
                    });
                }

                if (sActivePopup != null && sActivePopup != popup) {
                    try { sActivePopup.dismiss(); } catch (Throwable ignored) {}
                }
                sActivePopup = popup;
                sTrackedPopups.add(popup);
                sPopupHost = host;
                sRenderedOrientation = currentOrientation;
                sRenderedWidthPx = dm.widthPixels;

                // Auto-dismiss when the Yandex IME window hides (Back, tap outside, app switch).
                View watcher = new View(ims) {
                    @Override
                    protected void onWindowVisibilityChanged(int visibility) {
                        super.onWindowVisibilityChanged(visibility);
                        if (visibility != View.VISIBLE && sImeVisibilityWatcher == this
                                && TinyDictationModal.isShown()) {
                            MAIN.post(TinyDictationModal::cancelDictationFromOverlay);
                        }
                    }
                };
                watcher.setVisibility(View.INVISIBLE);
                sImeVisibilityWatcher = watcher;
                decor.addView(watcher, new FrameLayout.LayoutParams(1, 1));

                sHostDetachListener = new View.OnAttachStateChangeListener() {
                    @Override
                    public void onViewAttachedToWindow(View v) {}

                    @Override
                    public void onViewDetachedFromWindow(View v) {
                        MAIN.post(TinyDictationModal::cancelDictationFromOverlay);
                    }
                };
                sHostLayoutListener = (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    int nowOrient = ims.getResources().getConfiguration().orientation;
                    int nowW = ims.getResources().getDisplayMetrics().widthPixels;
                    if (nowOrient != sRenderedOrientation || Math.abs(nowW - sRenderedWidthPx) > dp(ims, 80)) {
                        MAIN.post(() -> {
                            if (!TinyDictationModal.isShown() || sActivePopup == null || !sActivePopup.isShowing()) return;
                            VoicePanelConfig activeCfg = (sEditMode && sEditorController != null)
                                    ? sEditorController.getDraft()
                                    : TinyVoiceSettings.getPanelConfig(ims);
                            renderDynamicModal(ims, activeCfg);
                        });
                    }
                };
                host.addOnAttachStateChangeListener(sHostDetachListener);
                host.addOnLayoutChangeListener(sHostLayoutListener);
                shownInPopup = true;
            } catch (Throwable ignored) {
                dismissActivePopup();
            }
        }

        if (!shownInPopup) {
            modal.setElevation(dp(ims, 24));
            modal.setOnApplyWindowInsetsListener((v, insets) -> {
                int dynInset = Math.max(
                        extractNavBottomInset(insets) - host.getPaddingBottom(),
                        resolveBottomNavInset(ims, decor, host));
                applyDynamicBottomInset(ims, panelCard, outerSheet, cfg, p, dim, Math.max(0, dynInset));
                return insets;
            });
            host.addView(modal, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            modal.bringToFront();
            modal.requestApplyInsets();
            modal.post(() -> {
                int postInset = resolveBottomNavInset(ims, decor, host);
                if (postInset > 0) {
                    applyDynamicBottomInset(ims, panelCard, outerSheet, cfg, p, dim, postInset);
                }
            });
        }
    }

    /** Embedded voice settings card styled with the active VoicePanelTheme.Palette. */
    private static View buildSettingsCard(
            InputMethodService ims,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p,
            int internalBottomInset) {
        FrameLayout cardShell = new FrameLayout(ims);
        cardShell.setClickable(true);
        cardShell.setFocusable(false);
        cardShell.setBackground(VoicePanelTheme.makePanelBackground(ims, p, p.allCornersRounded));
        cardShell.setClipToOutline(true);
        cardShell.setElevation(dp(ims, 16));

        LinearLayout root = new LinearLayout(ims);
        root.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(ims, 14);
        int bottomPad = dp(ims, 12) + (p.bottomMarginDp > 0 ? 0 : internalBottomInset);
        root.setPadding(padH, dp(ims, 12), padH, bottomPad);
        sLivePanelInner = root;

        // Header
        LinearLayout header = new LinearLayout(ims);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(ims);
        title.setText("Настройки голоса");
        title.setTextColor(p.fgCol);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView doneBtn = new TextView(ims);
        doneBtn.setText("Готово");
        doneBtn.setTextColor(Color.WHITE);
        doneBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        doneBtn.setTypeface(Typeface.DEFAULT_BOLD);
        doneBtn.setPadding(dp(ims, 14), dp(ims, 7), dp(ims, 14), dp(ims, 7));
        doneBtn.setClickable(true);
        doneBtn.setFocusable(false);
        doneBtn.setBackground(VoicePanelTheme.makeRipplePill(ims, p.accentFill, p.accentFill, 1, 10, p.rippleCol));
        doneBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            closeSettings(ims);
        });
        header.addView(doneBtn);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = dp(ims, 10);
        root.addView(header, hLp);

        // Mode
        root.addView(makeSettingsSectionLabel(ims, "Режим распознавания", p.subCol));
        LinearLayout modeRow = new LinearLayout(ims);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        boolean isStream = TinyVoiceSettings.isStreamMode(ims);
        addSettingsChip(ims, modeRow, "Стриминг", isStream, p, 6, () -> {
            TinyVoiceSettings.setMode(ims, TinyVoiceSettings.MODE_STREAM);
            sStreamMode = true;
            sDirectEditorInsert = TinyVoiceSettings.isDirectEditorInsert(ims);
            renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
        });
        addSettingsChip(ims, modeRow, "После остановки", !isStream, p, 0, () -> {
            TinyVoiceSettings.setMode(ims, TinyVoiceSettings.MODE_AFTER_STOP);
            sStreamMode = false;
            sDirectEditorInsert = false;
            renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
        });
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(ims, 8);
        root.addView(modeRow, rowLp);

        // Insert target (only meaningful in stream mode)
        root.addView(makeSettingsSectionLabel(ims, "Куда вставлять при стриминге", p.subCol));
        LinearLayout targetRow = new LinearLayout(ims);
        targetRow.setOrientation(LinearLayout.HORIZONTAL);
        boolean isDirect = TinyVoiceSettings.isDirectEditorInsert(ims);
        addSettingsChip(ims, targetRow, "\u2193 В окно", !isDirect, p, 6, () -> {
            TinyVoiceSettings.setInsertTarget(ims, TinyVoiceSettings.INSERT_TARGET_MODAL);
            sDirectEditorInsert = false;
            renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
        });
        addSettingsChip(ims, targetRow, "\u2191 Прямо в поле", isDirect, p, 0, () -> {
            TinyVoiceSettings.setInsertTarget(ims, TinyVoiceSettings.INSERT_TARGET_EDITOR);
            sDirectEditorInsert = TinyVoiceSettings.isStreamMode(ims);
            renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
        });
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(ims, 8);
        root.addView(targetRow, tLp);

        // Language
        root.addView(makeSettingsSectionLabel(ims, "Язык диктовки", p.subCol));
        LinearLayout langRow = new LinearLayout(ims);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        String curLang = TinyVoiceSettings.getLanguage(ims);
        String[][] langs = {
                {TinyVoiceSettings.LANG_AUTO, "Авто"},
                {TinyVoiceSettings.LANG_RU, "RU"},
                {TinyVoiceSettings.LANG_EN, "EN"},
                {TinyVoiceSettings.LANG_UK, "UK"},
        };
        for (int i = 0; i < langs.length; i++) {
            final String code = langs[i][0];
            addSettingsChip(ims, langRow, langs[i][1], code.equals(curLang), p, i < langs.length - 1 ? 6 : 0, () -> {
                TinyVoiceSettings.setLanguage(ims, code);
                renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
            });
        }
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lLp.bottomMargin = dp(ims, 8);
        root.addView(langRow, lLp);

        // Panel customization shortcut
        root.addView(makeSettingsSectionLabel(ims, "Оформление панели", p.subCol));
        LinearLayout panelRow = new LinearLayout(ims);
        panelRow.setOrientation(LinearLayout.HORIZONTAL);
        panelRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView summary = new TextView(ims);
        summary.setText(cfg.describeSummary());
        summary.setTextColor(p.fgCol);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summary.setMaxLines(1);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        panelRow.addView(summary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView editPanelBtn = new TextView(ims);
        editPanelBtn.setText("\u270e Редактор");
        editPanelBtn.setTextColor(p.accentFill);
        editPanelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        editPanelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        editPanelBtn.setPadding(dp(ims, 12), dp(ims, 7), dp(ims, 12), dp(ims, 7));
        editPanelBtn.setClickable(true);
        editPanelBtn.setFocusable(false);
        editPanelBtn.setBackground(VoicePanelTheme.makeRipplePill(ims, p.accentSoft, p.accentFill, 1, 10, p.rippleCol));
        editPanelBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            enterEditMode(ims);
        });
        panelRow.addView(editPanelBtn);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.bottomMargin = dp(ims, 10);
        root.addView(panelRow, pLp);

        // Model section
        root.addView(makeSettingsSectionLabel(ims, "Модель TinyASR (RU-IT, офлайн)", p.subCol));
        boolean ready = TinyModelStore.isReady();
        boolean dl = TinyModelStore.isDownloading();
        long bytes = TinyModelStore.totalBytes(ims);
        String modelState = dl
                ? ("Скачиваю: " + sDownloadLabel + (sDownloadPercent > 0 ? " \u00b7 " + sDownloadPercent + "%" : ""))
                : (ready ? ("Скачана \u00b7 " + formatMb(bytes) + " МБ") : "Не скачана (~33 МБ)");

        TextView modelInfo = new TextView(ims);
        modelInfo.setTag(TAG_DL_STATUS);
        modelInfo.setText(modelState);
        modelInfo.setTextColor(p.subCol);
        modelInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        root.addView(modelInfo);

        ProgressBar pb = new ProgressBar(ims, null, android.R.attr.progressBarStyleHorizontal);
        pb.setTag(TAG_DL_PROGRESS);
        pb.setMax(100);
        pb.setProgress(sDownloadPercent);
        pb.setProgressTintList(ColorStateList.valueOf(p.accentFill));
        pb.setVisibility(dl ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = dp(ims, 4);
        root.addView(pb, pbLp);

        LinearLayout modelActions = new LinearLayout(ims);
        modelActions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams maLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        maLp.topMargin = dp(ims, 8);

        TextView dlBtn = new TextView(ims);
        dlBtn.setTag(TAG_DL_BUTTON);
        dlBtn.setText(dl ? ("Загрузка… " + sDownloadPercent + "%") : (ready ? "Перекачать" : "Скачать модель (33 МБ)"));
        dlBtn.setTextColor(dl ? p.subCol : Color.WHITE);
        dlBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        dlBtn.setTypeface(Typeface.DEFAULT_BOLD);
        dlBtn.setGravity(Gravity.CENTER);
        dlBtn.setEnabled(!dl);
        dlBtn.setClickable(true);
        dlBtn.setFocusable(false);
        dlBtn.setBackground(VoicePanelTheme.makeRipplePill(
                ims, dl ? p.cardCol : p.accentFill, dl ? p.strokeCol : p.accentFill, 1, 11, p.rippleCol));
        dlBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            if (TinyModelStore.isReady()) {
                TinyDictationModal.redownloadModelFromOverlay();
            } else {
                TinyDictationModal.startModelDownloadFromOverlay();
            }
        });
        modelActions.addView(dlBtn, new LinearLayout.LayoutParams(0, dp(ims, 38), 1f));

        TextView delBtn = new TextView(ims);
        delBtn.setTag(TAG_DL_DELETE);
        delBtn.setText("Удалить");
        int dangerBg = p.dark ? 0xFF3B2326 : 0xFFFEE2E2;
        int dangerFg = p.dark ? 0xFFFCA5A5 : 0xFFB91C1C;
        delBtn.setTextColor(dangerFg);
        delBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        delBtn.setTypeface(Typeface.DEFAULT_BOLD);
        delBtn.setGravity(Gravity.CENTER);
        delBtn.setPadding(dp(ims, 14), 0, dp(ims, 14), 0);
        delBtn.setClickable(true);
        delBtn.setFocusable(false);
        delBtn.setVisibility(ready && !dl ? View.VISIBLE : View.GONE);
        delBtn.setBackground(VoicePanelTheme.makeRipplePill(ims, dangerBg, dangerFg, 1, 11, p.rippleCol));
        delBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            TinyDictationModal.deleteModelFromOverlay();
        });
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ims, 38));
        delLp.leftMargin = dp(ims, 8);
        modelActions.addView(delBtn, delLp);

        root.addView(modelActions, maLp);

        cardShell.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        return cardShell;
    }

    private static TextView makeSettingsSectionLabel(Context ctx, String text, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 5);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static void addSettingsChip(
            Context ctx, LinearLayout row, String label, boolean selected,
            VoicePanelTheme.Palette p, int rightMarginDp, Runnable onClick) {
        TextView chip = new TextView(ctx);
        chip.setText(label);
        chip.setTextColor(selected ? Color.WHITE : p.fgCol);
        chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        chip.setGravity(Gravity.CENTER);
        chip.setMaxLines(1);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setClickable(true);
        chip.setFocusable(false);
        chip.setBackground(VoicePanelTheme.makeRipplePill(
                ctx,
                selected ? p.accentFill : p.cardCol,
                selected ? p.accentFill : p.strokeCol,
                1, 10, p.rippleCol));
        chip.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            onClick.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(ctx, 34), 1f);
        if (rightMarginDp > 0) lp.rightMargin = dp(ctx, rightMarginDp);
        row.addView(chip, lp);
    }

    private static String formatMb(long bytes) {
        long mb10 = bytes / 100_000L;
        return (mb10 / 10) + "." + (mb10 % 10);
    }

    private static LinearLayout buildOneHandSideRail(
            InputMethodService ims,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p,
            boolean editPreview) {
        LinearLayout rail = new LinearLayout(ims);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER);
        rail.setPadding(dp(ims, 4), dp(ims, 6), dp(ims, 4), dp(ims, 6));

        int btnSize = dp(ims, 38);
        int gap = dp(ims, 10);

        FrameLayout expandBtn = makeSideRailButton(ims, p, btnSize, "На всю ширину");
        expandBtn.addView(new VoicePanelTheme.ExpandFullIconView(ims, p.fgCol),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        expandBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            mutateActiveConfigAndRerender(ims, c -> c.setHandMode(VoicePanelConfig.HAND_FULL));
        });
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(btnSize, btnSize);
        eLp.bottomMargin = gap;
        rail.addView(expandBtn, eLp);

        boolean dockedRight = VoicePanelConfig.HAND_RIGHT.equals(cfg.handMode);
        FrameLayout flipBtn = makeSideRailButton(ims, p, btnSize,
                dockedRight ? "Перенести влево" : "Перенести вправо");
        flipBtn.addView(new VoicePanelTheme.FlipHandIconView(ims, p.accentFill, dockedRight),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        flipBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            mutateActiveConfigAndRerender(ims, VoicePanelConfig::toggleHandSide);
        });
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(btnSize, btnSize);
        fLp.bottomMargin = gap;
        rail.addView(flipBtn, fLp);

        FrameLayout resizeBtn = makeSideRailButton(ims, p, btnSize, "Размер и блоки");
        resizeBtn.addView(new VoicePanelTheme.ResizeArrowsIconView(ims, p.subCol),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        resizeBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            if (editPreview && sEditorController != null) {
                sEditorController.openTab(VoicePanelEditorController.TAB_BLOCKS);
            } else {
                enterEditMode(ims, VoicePanelEditorController.TAB_BLOCKS);
            }
        });
        rail.addView(resizeBtn, new LinearLayout.LayoutParams(btnSize, btnSize));

        return rail;
    }

    private static FrameLayout makeSideRailButton(
            InputMethodService ims,
            VoicePanelTheme.Palette p,
            int sizePx,
            String contentDesc) {
        FrameLayout btn = new FrameLayout(ims);
        btn.setContentDescription(contentDesc);
        btn.setClickable(true);
        btn.setFocusable(false);
        btn.setElevation(dp(ims, 6));
        btn.setBackground(VoicePanelTheme.makeRipplePill(ims, p.cardCol, p.strokeCol, 1, 13, p.rippleCol));
        btn.setMinimumWidth(sizePx);
        btn.setMinimumHeight(sizePx);
        return btn;
    }

    private static void applyPanelInnerPadding(
            InputMethodService ims,
            LinearLayout root,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p,
            VoicePanelTheme.Dimensions dim,
            int internalBottomInset,
            boolean landscapeSplit) {
        int baseH = dp(ims, dim.padH);
        int extraGrabber = (cfg.isOneHand() && !landscapeSplit) ? dp(ims, 10) : 0;
        int padL = baseH + (VoicePanelConfig.HAND_RIGHT.equals(cfg.handMode) ? extraGrabber : 0);
        int padR = baseH + (VoicePanelConfig.HAND_LEFT.equals(cfg.handMode) ? extraGrabber : 0);
        int topPad = Math.max(dp(ims, 4), dp(ims, dim.padTop) - dp(ims, 4));
        int bottomPad = landscapeSplit
                ? dp(ims, 8)
                : (dp(ims, dim.padBottom)
                        + ((p.bottomMarginDp > 0 || cfg.bottomOffsetDp > 0 || sEditMode) ? 0 : internalBottomInset));
        root.setPadding(padL, topPad, padR, bottomPad);
    }

    private static void applyDynamicBottomInset(
            InputMethodService ims,
            View panelCard,
            LinearLayout outerSheet,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p,
            VoicePanelTheme.Dimensions dim,
            int inset) {
        sLiveBottomInset = inset;
        if (sEditMode) {
            if (outerSheet.getOrientation() == LinearLayout.HORIZONTAL) {
                outerSheet.setPadding(dp(ims, 8), dp(ims, 4), dp(ims, 8), dp(ims, 6) + inset);
            } else if (outerSheet.getChildCount() >= 2) {
                View dock = outerSheet.getChildAt(1);
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) dock.getLayoutParams();
                lp.bottomMargin = dp(ims, 6) + inset;
                dock.setLayoutParams(lp);
            }
        } else if (sSettingsMode) {
            if (sLivePanelInner != null) {
                int padH = dp(ims, 14);
                sLivePanelInner.setPadding(padH, dp(ims, 12), padH, dp(ims, 12) + inset);
            }
        } else if ((cfg.isOneHand() || cfg.effectiveWidthPercent() < 99) && cfg.bottomOffsetDp == 0 && sLivePanelRow != null) {
            sLivePanelRow.setPadding(0, 0, 0, dp(ims, p.bottomMarginDp) + inset);
        } else if (p.bottomMarginDp > 0 || cfg.bottomOffsetDp > 0) {
            View target = sLivePanelRow != null ? sLivePanelRow : panelCard;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) target.getLayoutParams();
            lp.bottomMargin = dp(ims, p.bottomMarginDp + cfg.bottomOffsetDp) + inset;
            target.setLayoutParams(lp);
        } else if (sLivePanelInner != null) {
            applyPanelInnerPadding(ims, sLivePanelInner, cfg, p, dim, inset, sLiveLandscapeSplit);
        }
    }

    private static View buildPanelCard(
            InputMethodService ims,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p,
            VoicePanelTheme.Dimensions dim,
            boolean editPreview,
            int internalBottomInset,
            boolean landscapeSplit,
            int targetMinHeightPx) {
        DisplayMetrics cardDm = ims.getResources().getDisplayMetrics();
        int screenWidthDp = Math.round(cardDm.widthPixels / Math.max(1f, cardDm.density));
        int estCardWidthDp = landscapeSplit
                ? Math.round(screenWidthDp * 0.52f)
                : Math.round(screenWidthDp * (cfg.effectiveWidthPercent() / 100f));
        boolean narrow = estCardWidthDp <= 340;

        FrameLayout cardShell = new FrameLayout(ims);
        cardShell.setClickable(true);
        cardShell.setFocusable(false);
        if (targetMinHeightPx > 0) {
            cardShell.setMinimumHeight(targetMinHeightPx);
        }
        cardShell.setBackground(VoicePanelTheme.makePanelBackground(ims, p,
                landscapeSplit || cfg.isOneHand() || cfg.bottomOffsetDp > 0 || cfg.effectiveWidthPercent() < 99));
        cardShell.setClipToOutline(true);
        cardShell.setElevation(dp(ims, p.allCornersRounded || cfg.isOneHand() || cfg.bottomOffsetDp > 0 ? 16 : 12));

        if (VoicePanelConfig.INDICATOR_AURORA.equals(cfg.indicatorStyle) && (sModelReady || editPreview)) {
            VoicePanelIndicator.AuroraEdgeView aurora = new VoicePanelIndicator.AuroraEdgeView(
                    ims, p.accentFill, p.dark, editPreview);
            aurora.setTag(TAG_AURORA);
            aurora.setPaused(sPaused && !editPreview);
            FrameLayout.LayoutParams auroraLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, dp(ims, 34));
            auroraLp.gravity = Gravity.TOP;
            cardShell.addView(aurora, auroraLp);
        }

        LinearLayout root = new LinearLayout(ims);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClickable(true);
        root.setFocusable(false);
        if (targetMinHeightPx > 0) {
            root.setMinimumHeight(targetMinHeightPx);
        }
        applyPanelInnerPadding(ims, root, cfg, p, dim, internalBottomInset, landscapeSplit);
        sLivePanelInner = root;

        if (!editPreview) {
            root.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                enterEditMode(ims);
                return true;
            });
        }

        // 0. Top drag-to-resize grabber bar
        View topGrabber = buildTopHeightGrabber(ims, cfg, p);
        LinearLayout.LayoutParams grabLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ims, 14));
        grabLp.bottomMargin = dp(ims, 2);
        root.addView(topGrabber, grabLp);

        HorizontalScrollView langSwitcher = buildLanguageSwitcher(ims, p);

        // 1. Optional Top bar
        if (cfg.showTopBar) {
            LinearLayout topBar = new LinearLayout(ims);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout pillsRow = new LinearLayout(ims);
            pillsRow.setOrientation(LinearLayout.HORIZONTAL);
            pillsRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);

            DisplayMetrics dm = ims.getResources().getDisplayMetrics();
            float cfgFontScale = ims.getResources().getConfiguration().fontScale;
            float chromeScale = Math.max(0.95f, Math.min(1.06f, cfgFontScale > 0f ? cfgFontScale : 1.0f));
            boolean compactChrome = narrow || landscapeSplit || cfgFontScale > 1.1f;

            float basePillDp = (compactChrome ? 10.5f : 11.5f) * chromeScale;
            float timerDp = (compactChrome ? 11.5f : 12.5f) * chromeScale;
            int editSizeDp = (narrow || landscapeSplit) ? 28 : 30;
            int editSizePx = dp(ims, editSizeDp);

            int cardWpx;
            if (landscapeSplit) {
                cardWpx = Math.round(dm.widthPixels * 0.50f) - dp(ims, 36);
            } else if (cfg.isOneHand()) {
                cardWpx = computeOneHandCardWidthPx(ims, dm.widthPixels,
                        cfg.effectiveWidthPercent(), dp(ims, Math.min(p.sideMarginDp, 6)));
            } else if (cfg.effectiveWidthPercent() >= 99) {
                cardWpx = dm.widthPixels - dp(ims, p.sideMarginDp) * 2;
            } else {
                cardWpx = Math.max(dp(ims, 240),
                        Math.round(dm.widthPixels * (cfg.effectiveWidthPercent() / 100f)));
            }
            int cardInnerWpx = Math.max(dp(ims, 180), cardWpx - root.getPaddingLeft() - root.getPaddingRight());

            int timerReservePx = 0;
            if (cfg.showTimer) {
                Paint tPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                tPaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                tPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, timerDp, dm));
                timerReservePx = (int) Math.ceil(tPaint.measureText("00:00")) + dp(ims, 8);
            }
            int rightReservePx = editSizePx + dp(ims, 4) + editSizePx + dp(ims, 4) + timerReservePx;
            int availPillsPx = Math.max(dp(ims, 60), cardInnerWpx - rightReservePx);

            List<TextView> pillViews = new ArrayList<>(4);
            List<String> pillTexts = new ArrayList<>(4);

            // TinyASR pill -> opens embedded voice settings
            TextView enginePill = new TextView(ims);
            enginePill.setTag(TAG_TITLE);
            String engineLabel = "TinyASR \u25be";
            enginePill.setText(engineLabel);
            enginePill.setContentDescription("Настройки TinyASR");
            enginePill.setTextColor(p.fgCol);
            enginePill.setTypeface(Typeface.DEFAULT_BOLD);
            enginePill.setBackground(VoicePanelTheme.makeRipplePill(ims, p.cardCol, p.strokeCol, 1, 12, p.rippleCol));
            enginePill.setClickable(true);
            enginePill.setFocusable(false);
            enginePill.setOnClickListener(v -> {
                if (editPreview) return;
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                openSettings(ims);
            });
            pillViews.add(enginePill);
            pillTexts.add(engineLabel);

            // Language pill -> floats language switcher
            TextView langPill = new TextView(ims);
            langPill.setTag(TAG_HEADER_LANG_PILL);
            String langPillBase = formatHeaderLangPillLabel(ims);
            String langPillLabel = langPillBase + " \u25be";
            langPill.setText(langPillLabel);
            langPill.setContentDescription("Выбор языка");
            langPill.setTextColor(p.accentFill);
            langPill.setTypeface(Typeface.DEFAULT_BOLD);
            langPill.setGravity(Gravity.CENTER);
            langPill.setMinWidth(dp(ims, 48));
            langPill.setBackground(VoicePanelTheme.makeRipplePill(ims, p.accentSoft, p.accentFill, 1, 12, p.rippleCol));
            langPill.setClickable(true);
            langPill.setFocusable(false);
            langPill.setOnClickListener(v -> {
                if (editPreview) return;
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                boolean opening = langSwitcher.getVisibility() != View.VISIBLE;
                setSwitcherVisible(langSwitcher, opening);
                langPill.setText(formatHeaderLangPillLabel(ims) + (opening ? " \u25b4" : " \u25be"));
            });
            pillViews.add(langPill);
            pillTexts.add(langPillLabel);

            // Mode pill -> toggles Стрим / По кнопке
            TextView modePill = new TextView(ims);
            String modeLabel = sStreamMode ? "Стрим" : "По кнопке";
            modePill.setText(modeLabel);
            modePill.setContentDescription("Режим распознавания");
            modePill.setTextColor(sStreamMode ? p.accentFill : p.subCol);
            modePill.setTypeface(Typeface.DEFAULT_BOLD);
            modePill.setBackground(VoicePanelTheme.makeRipplePill(
                    ims, p.cardCol, sStreamMode ? p.accentFill : p.strokeCol, 1, 12, p.rippleCol));
            if (!editPreview) {
                modePill.setClickable(true);
                modePill.setFocusable(false);
                modePill.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    TinyDictationModal.toggleDictationModeFromOverlay();
                });
            }
            pillViews.add(modePill);
            pillTexts.add(modeLabel);

            // Insert target pill (visible in stream mode)
            if (sStreamMode) {
                TextView targetPill = new TextView(ims);
                String targetLabel = VoicePanelConfig.formatInsertTargetLabel(sDirectEditorInsert);
                targetPill.setText(targetLabel);
                targetPill.setContentDescription("Куда вставлять текст");
                targetPill.setTextColor(sDirectEditorInsert ? p.accentFill : p.subCol);
                targetPill.setTypeface(Typeface.DEFAULT_BOLD);
                targetPill.setBackground(VoicePanelTheme.makeRipplePill(
                        ims, p.cardCol, sDirectEditorInsert ? p.accentFill : p.strokeCol, 1, 12, p.rippleCol));
                if (!editPreview) {
                    targetPill.setClickable(true);
                    targetPill.setFocusable(false);
                    targetPill.setOnClickListener(v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        TinyDictationModal.toggleInsertTargetFromOverlay();
                    });
                }
                pillViews.add(targetPill);
                pillTexts.add(targetLabel);
            }

            int pillCount = pillViews.size();
            int pillPadH = dp(ims, compactChrome ? 6 : 8);
            int pillGap = dp(ims, compactChrome ? 4 : 5);
            int pillPadV = dp(ims, 5);
            int strokeBuffer = dp(ims, 2);

            Paint pMeasure = new Paint(Paint.ANTI_ALIAS_FLAG);
            pMeasure.setTypeface(Typeface.DEFAULT_BOLD);
            pMeasure.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, basePillDp, dm));
            float[] natTextWidths = new float[pillCount];
            float totalNatTextPx = 0f;
            for (int i = 0; i < pillCount; i++) {
                natTextWidths[i] = pMeasure.measureText(pillTexts.get(i));
                totalNatTextPx += natTextWidths[i];
            }
            float totalNaturalPx = totalNatTextPx
                    + pillCount * (pillPadH * 2 + strokeBuffer)
                    + (pillCount - 1) * pillGap;

            boolean useWeightedAutoSize = false;
            float resolvedPillDp = basePillDp;
            if (totalNaturalPx > availPillsPx) {
                pillPadH = dp(ims, 4);
                pillGap = dp(ims, 3);
                pillPadV = dp(ims, 4);
                int overhead = pillCount * (pillPadH * 2 + strokeBuffer) + (pillCount - 1) * pillGap;
                float availTextPx = availPillsPx - overhead;
                float candidateDp = (availTextPx > 0 && totalNatTextPx > 0)
                        ? Math.min(basePillDp, basePillDp * (availTextPx / totalNatTextPx))
                        : 0f;
                if (candidateDp >= 8.5f) {
                    resolvedPillDp = candidateDp;
                    while (resolvedPillDp > 8.5f) {
                        pMeasure.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, resolvedPillDp, dm));
                        float sum = overhead;
                        for (int i = 0; i < pillCount; i++) {
                            sum += pMeasure.measureText(pillTexts.get(i));
                        }
                        if (sum <= availPillsPx) break;
                        resolvedPillDp -= 0.25f;
                    }
                } else {
                    useWeightedAutoSize = true;
                }
            }

            int maxAutoPx = Math.max(dp(ims, 8), Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, basePillDp, dm)));
            int minAutoPx = Math.max(1, dp(ims, 7));

            for (int i = 0; i < pillCount; i++) {
                TextView pill = pillViews.get(i);
                pill.setIncludeFontPadding(false);
                pill.setGravity(Gravity.CENTER);
                pill.setPadding(pillPadH, pillPadV, pillPadH, pillPadV);
                pill.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams plp;
                if (useWeightedAutoSize) {
                    float w = Math.max(1f, natTextWidths[i] + pillPadH * 2f);
                    applyActionButtonAutoSizePx(pill, maxAutoPx, minAutoPx);
                    plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
                } else {
                    pill.setSingleLine(true);
                    pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, resolvedPillDp);
                    plp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                }
                if (i < pillCount - 1) {
                    plp.rightMargin = pillGap;
                }
                pillsRow.addView(pill, plp);
            }

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            rowLp.rightMargin = dp(ims, 4);
            topBar.addView(pillsRow, rowLp);

            if (cfg.showTimer) {
                TextView timerTv = new TextView(ims);
                timerTv.setTag(TAG_TIMER);
                timerTv.setText(formatTimerClock(sElapsedMs));
                timerTv.setSingleLine(true);
                timerTv.setIncludeFontPadding(false);
                timerTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, timerDp);
                timerTv.setTextColor(sPaused ? p.accentFill : p.recCol);
                timerTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                timerTv.setPadding(dp(ims, 3), 0, dp(ims, 3), 0);
                topBar.addView(timerTv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            FrameLayout editBtn = new FrameLayout(ims);
            editBtn.setContentDescription("Настроить панель");
            editBtn.setClickable(true);
            editBtn.setFocusable(false);
            editBtn.setBackground(VoicePanelTheme.makeRipplePill(
                    ims,
                    editPreview ? p.accentFill : p.cardCol,
                    editPreview ? p.accentFill : p.strokeCol,
                    1, 10, p.rippleCol));
            editBtn.addView(new VoicePanelTheme.EditPencilIconView(ims, editPreview ? Color.WHITE : p.fgCol),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            editBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (editPreview) {
                    sEditMode = false;
                    sEditorController = null;
                    sStatusText = sPaused ? "На паузе" : "Слушаю…";
                    renderDynamicModal(ims, TinyVoiceSettings.getPanelConfig(ims));
                } else {
                    enterEditMode(ims);
                }
            });
            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(editSizePx, editSizePx);
            editLp.rightMargin = dp(ims, 4);
            topBar.addView(editBtn, editLp);

            FrameLayout closeBtn = new FrameLayout(ims);
            closeBtn.setContentDescription("Закрыть диктовку");
            closeBtn.setClickable(true);
            closeBtn.setFocusable(false);
            closeBtn.setBackground(VoicePanelTheme.makeRipplePill(ims, Color.TRANSPARENT, Color.TRANSPARENT, 0, 15, p.rippleCol));
            closeBtn.addView(new VoicePanelTheme.CloseIconView(ims, p.subCol),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            closeBtn.setOnClickListener(v -> {
                if (editPreview) return;
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                TinyDictationModal.cancelDictationFromOverlay();
            });
            topBar.addView(closeBtn, new LinearLayout.LayoutParams(editSizePx, editSizePx));

            root.addView(topBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // Body stack: keeps panel height locked while langSwitcher floats smoothly over the top
        FrameLayout bodyStack = new FrameLayout(ims);
        LinearLayout bodyCol = new LinearLayout(ims);
        bodyCol.setOrientation(LinearLayout.VERTICAL);

        // 2. Center: model download block OR live preview + status + 60fps indicator
        LinearLayout center = new LinearLayout(ims);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams centerLp = targetMinHeightPx > 0
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        centerLp.topMargin = dp(ims, dim.centerTopGap);
        centerLp.bottomMargin = dp(ims, dim.centerBottomGap);

        if (!sModelReady && !editPreview) {
            sLivePreviewScroll = null;
            sLiveWaveform = null;
            TextView dlStatus = new TextView(ims);
            dlStatus.setTag(TAG_DL_STATUS);
            dlStatus.setText(sDownloading
                    ? ("Скачиваю: " + sDownloadLabel + (sDownloadPercent > 0 ? " \u00b7 " + sDownloadPercent + "%" : ""))
                    : "Для офлайн-диктовки скачайте модель TinyASR (~33 МБ)");
            dlStatus.setTextColor(p.fgCol);
            dlStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            dlStatus.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dsLp.bottomMargin = dp(ims, 8);
            center.addView(dlStatus, dsLp);
            sLiveStatusTv = dlStatus;

            ProgressBar pb = new ProgressBar(ims, null, android.R.attr.progressBarStyleHorizontal);
            pb.setTag(TAG_DL_PROGRESS);
            pb.setMax(100);
            pb.setProgress(sDownloadPercent);
            pb.setProgressTintList(ColorStateList.valueOf(p.accentFill));
            pb.setVisibility(sDownloading ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pbLp.bottomMargin = dp(ims, 8);
            center.addView(pb, pbLp);

            TextView dlBtn = new TextView(ims);
            dlBtn.setTag(TAG_DL_BUTTON);
            dlBtn.setText(sDownloading
                    ? ("Загрузка… " + sDownloadPercent + "%")
                    : "Скачать модель (33 МБ)");
            dlBtn.setTextColor(sDownloading ? p.subCol : Color.WHITE);
            dlBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            dlBtn.setTypeface(Typeface.DEFAULT_BOLD);
            dlBtn.setGravity(Gravity.CENTER);
            dlBtn.setEnabled(!sDownloading);
            dlBtn.setClickable(true);
            dlBtn.setFocusable(false);
            dlBtn.setBackground(VoicePanelTheme.makeRipplePill(
                    ims,
                    sDownloading ? p.cardCol : p.accentFill,
                    sDownloading ? p.strokeCol : p.accentFill,
                    1, 12, p.rippleCol));
            dlBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                TinyDictationModal.startModelDownloadFromOverlay();
            });
            center.addView(dlBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ims, 40)));
        } else {
            boolean showModalPreviewBox = !sDirectEditorInsert && !editPreview;
            sLivePreviewScroll = null;
            if (showModalPreviewBox) {
                ScrollView previewScroll = new ScrollView(ims);
                previewScroll.setTag(TAG_PREVIEW_SCROLL);
                previewScroll.setFillViewport(false);
                previewScroll.setVerticalScrollBarEnabled(true);
                GradientDrawable previewBg = new GradientDrawable();
                previewBg.setColor(p.previewBgCol);
                previewBg.setCornerRadius(dp(ims, 12));
                previewScroll.setBackground(previewBg);
                if (!sStreamMode && (sTranscriptText == null || sTranscriptText.isEmpty())) {
                    previewScroll.setVisibility(View.GONE);
                }

                TextView preview = new TextView(ims);
                preview.setTag(TAG_PREVIEW);
                preview.setText(sTranscriptText == null ? "" : sTranscriptText);
                preview.setHint(sStreamMode
                        ? "Говорите… текст появится здесь"
                        : "Текст появится после «Готово»");
                preview.setHintTextColor(p.subCol);
                preview.setTextColor(p.fgCol);
                preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                preview.setGravity(Gravity.START | Gravity.TOP);
                preview.setPadding(dp(ims, 10), dp(ims, 6), dp(ims, 10), dp(ims, 6));
                previewScroll.addView(preview, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
                LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(ims, dim.previewHeightDp));
                previewLp.bottomMargin = dp(ims, 6);
                center.addView(previewScroll, previewLp);
                sLivePreviewScroll = previewScroll;
            }

            sLiveStatusTv = null;
            if (cfg.showStatus) {
                TextView statusTv = new TextView(ims);
                statusTv.setTag(TAG_STATUS);
                String st = sStatusText;
                if (editPreview) {
                    String dims = cfg.effectiveWidthPercent() + "%\u00d7" + cfg.heightScale + "%"
                            + (cfg.bottomOffsetDp > 0 ? " +" + cfg.bottomOffsetDp + "dp" : "");
                    st = "Превью \u00b7 " + dims + " \u00b7 " + cfg.describeSummary();
                } else if (st == null || st.isEmpty()) {
                    st = sPaused ? "На паузе" : (showModalPreviewBox ? "Слушаю…" : "Говорите…");
                }
                statusTv.setText(st);
                statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, editPreview ? 11 : (showModalPreviewBox ? 12 : 13));
                statusTv.setTextColor(editPreview ? p.accentFill : (showModalPreviewBox ? p.subCol : p.fgCol));
                statusTv.setGravity(Gravity.CENTER);
                statusTv.setSingleLine(true);
                statusTv.setEllipsize(TextUtils.TruncateAt.END);
                statusTv.setPadding(dp(ims, 8), 0, dp(ims, 8), 0);
                LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(ims, dim.statusHeightDp));
                stLp.bottomMargin = dp(ims, 6);
                center.addView(statusTv, stLp);
                sLiveStatusTv = statusTv;
            }

            if (VoicePanelConfig.INDICATOR_BUTTON.equals(cfg.indicatorStyle)) {
                FrameLayout pauseBtnBox = new FrameLayout(ims);
                pauseBtnBox.setTag(TAG_PAUSE_BOX);
                pauseBtnBox.setContentDescription(sPaused ? "Продолжить диктовку" : "Пауза диктовки");
                pauseBtnBox.setBackground(VoicePanelTheme.makeOvalRipple(
                        ims, sPaused ? p.accentFill : p.recCol, 0x44FFFFFF));
                pauseBtnBox.setClickable(true);
                pauseBtnBox.setFocusable(false);
                VoicePanelTheme.PausePlayIconView pauseIcon = new VoicePanelTheme.PausePlayIconView(ims, Color.WHITE);
                pauseIcon.setTag(TAG_PAUSE_ICON);
                pauseIcon.setPaused(sPaused);
                pauseBtnBox.addView(pauseIcon, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                pauseBtnBox.setOnClickListener(v -> {
                    if (editPreview) return;
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    TinyDictationModal.togglePauseFromOverlay();
                });

                int pausePx = dp(ims, dim.pauseSizeDp);
                VoicePanelTheme.WaveformView waveformView = cfg.showWaveform
                        ? new VoicePanelTheme.WaveformView(ims, p.waveCol)
                        : null;
                if (waveformView != null) {
                    waveformView.setTag(TAG_WAVEFORM);
                }
                sLiveWaveform = waveformView;

                if (VoicePanelConfig.PAUSE_POS_CENTER.equals(cfg.pausePosition)) {
                    if (waveformView != null) {
                        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                                dp(ims, dim.waveWidthDp + 24), dp(ims, Math.max(22, dim.waveHeightDp - 8)));
                        wlp.gravity = Gravity.CENTER_HORIZONTAL;
                        wlp.bottomMargin = dp(ims, 6);
                        center.addView(waveformView, wlp);
                    }
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(pausePx, pausePx);
                    plp.gravity = Gravity.CENTER_HORIZONTAL;
                    center.addView(pauseBtnBox, plp);
                } else {
                    LinearLayout waveRow = new LinearLayout(ims);
                    waveRow.setOrientation(LinearLayout.HORIZONTAL);
                    waveRow.setGravity(Gravity.CENTER_VERTICAL
                            | (waveformView != null ? Gravity.CENTER_HORIZONTAL
                            : (VoicePanelConfig.PAUSE_POS_LEFT.equals(cfg.pausePosition)
                            ? Gravity.START : Gravity.END)));

                    if (VoicePanelConfig.PAUSE_POS_LEFT.equals(cfg.pausePosition)) {
                        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(pausePx, pausePx);
                        if (waveformView != null) plp.rightMargin = dp(ims, narrow ? 10 : 14);
                        waveRow.addView(pauseBtnBox, plp);
                        if (waveformView != null) {
                            waveRow.addView(waveformView, new LinearLayout.LayoutParams(
                                    dp(ims, dim.waveWidthDp), dp(ims, dim.waveHeightDp)));
                        }
                    } else {
                        if (waveformView != null) {
                            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                                    dp(ims, dim.waveWidthDp), dp(ims, dim.waveHeightDp));
                            wlp.rightMargin = dp(ims, narrow ? 10 : 14);
                            waveRow.addView(waveformView, wlp);
                        }
                        waveRow.addView(pauseBtnBox, new LinearLayout.LayoutParams(pausePx, pausePx));
                    }
                    center.addView(waveRow, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            } else {
                VoicePanelIndicator.LiveIndicatorView indicator = new VoicePanelIndicator.LiveIndicatorView(
                        ims, cfg.indicatorStyle, p, cfg.showWaveform, sPaused && !editPreview, editPreview);
                indicator.setTag(TAG_INDICATOR);
                indicator.setContentDescription(sPaused ? "Продолжить диктовку" : "Пауза диктовки");
                indicator.setOnClickListener(v -> {
                    if (editPreview) return;
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    TinyDictationModal.togglePauseFromOverlay();
                });
                int indH = dp(ims, resolveIndicatorHeightDp(cfg, dim));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, indH);
                center.addView(indicator, ilp);
                sLiveWaveform = indicator;
            }
        }

        bodyCol.addView(center, centerLp);

        // 3. Dynamic Row 1 (tools bar)
        sLiveRow1 = null;
        if (cfg.showToolsRow && (!cfg.row1.isEmpty() || editPreview)) {
            LinearLayout row1View = buildActionRow(
                    ims, cfg, cfg.row1, 0, dim.row1HeightDp, Math.max(8, p.buttonCornerDp - 1), p,
                    editPreview, narrow, langSwitcher);
            LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            r1Lp.bottomMargin = dp(ims, dim.rowGapDp);
            bodyCol.addView(row1View, r1Lp);
            sLiveRow1 = row1View;
        }

        // 4. Dynamic Row 2 (bottom bar)
        LinearLayout row2View = buildActionRow(
                ims, cfg, cfg.row2, 1, dim.row2HeightDp, p.buttonCornerDp, p,
                editPreview, narrow, langSwitcher);
        bodyCol.addView(row2View, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sLiveRow2 = row2View;

        bodyStack.addView(bodyCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                targetMinHeightPx > 0 ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams switcherLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        switcherLp.topMargin = dp(ims, 4);
        bodyStack.addView(langSwitcher, switcherLp);

        LinearLayout.LayoutParams bodyStackLp = targetMinHeightPx > 0
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        root.addView(bodyStack, bodyStackLp);

        cardShell.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        if (cfg.isOneHand() && !landscapeSplit) {
            View edgeHandle = buildSideWidthGrabber(ims, cfg, p);
            FrameLayout.LayoutParams edgeLp = new FrameLayout.LayoutParams(dp(ims, 10), dp(ims, 56));
            edgeLp.gravity = Gravity.CENTER_VERTICAL
                    | (VoicePanelConfig.HAND_RIGHT.equals(cfg.handMode) ? Gravity.START : Gravity.END);
            cardShell.addView(edgeHandle, edgeLp);
        }

        return cardShell;
    }

    private static View buildTopHeightGrabber(
            InputMethodService ims,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p) {
        FrameLayout zone = new FrameLayout(ims);
        zone.setContentDescription("Потяните для изменения высоты панели");
        zone.setClickable(true);
        zone.setFocusable(false);

        View pill = new View(ims);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(VoicePanelTheme.withAlpha(p.subCol, 0x77));
        pillBg.setCornerRadius(dp(ims, 3));
        pill.setBackground(pillBg);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(dp(ims, 38), dp(ims, 4));
        pillLp.gravity = Gravity.CENTER;
        zone.addView(pill, pillLp);

        final float[] startRawY = new float[1];
        final int[] startScale = new int[1];
        final int[] latestScale = new int[1];
        final boolean[] moved = new boolean[1];
        final boolean[] committed = new boolean[1];
        final int stepPx = Math.max(2, dp(ims, 3));
        final int touchSlop = dp(ims, 5);

        zone.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    startRawY[0] = event.getRawY();
                    startScale[0] = cfg.heightScale;
                    latestScale[0] = cfg.heightScale;
                    moved[0] = false;
                    committed[0] = false;
                    pillBg.setColor(p.accentFill);
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    if (committed[0]) return true;
                    float dy = startRawY[0] - event.getRawY();
                    if (!moved[0] && Math.abs(dy) < touchSlop) return true;
                    moved[0] = true;
                    int raw = startScale[0] + Math.round(dy / stepPx);
                    int next = Math.max(VoicePanelConfig.HEIGHT_SCALE_MIN,
                            Math.min(VoicePanelConfig.HEIGHT_SCALE_MAX, raw));
                    if (Math.abs(next - VoicePanelConfig.HEIGHT_SCALE_STANDARD) <= 2) {
                        next = VoicePanelConfig.HEIGHT_SCALE_STANDARD;
                    }
                    if (next != latestScale[0]) {
                        latestScale[0] = next;
                        VoicePanelConfig preview = cfg.copy();
                        preview.setHeightScale(next);
                        applyLiveDimensionPreview(ims, preview, "Высота: " + next + "%");
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    pillBg.setColor(VoicePanelTheme.withAlpha(p.subCol, 0x77));
                    if (!committed[0] && moved[0] && latestScale[0] != startScale[0]) {
                        committed[0] = true;
                        moved[0] = false;
                        final int finalScale = latestScale[0];
                        MAIN.post(() -> mutateActiveConfigAndRerender(ims, c -> {
                            c.setHeightScale(finalScale);
                            c.markCustom();
                        }));
                    } else {
                        committed[0] = true;
                        moved[0] = false;
                    }
                    return true;
                default:
                    return false;
            }
        });
        return zone;
    }

    private static View buildSideWidthGrabber(
            InputMethodService ims,
            VoicePanelConfig cfg,
            VoicePanelTheme.Palette p) {
        FrameLayout zone = new FrameLayout(ims);
        zone.setContentDescription("Потяните для изменения ширины панели");
        zone.setClickable(true);
        zone.setFocusable(false);

        View pill = new View(ims);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(VoicePanelTheme.withAlpha(p.subCol, 0x77));
        pillBg.setCornerRadius(dp(ims, 3));
        pill.setBackground(pillBg);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(dp(ims, 3), dp(ims, 28));
        pillLp.gravity = Gravity.CENTER;
        zone.addView(pill, pillLp);

        final boolean dockedRight = VoicePanelConfig.HAND_RIGHT.equals(cfg.handMode);
        final float[] startRawX = new float[1];
        final int[] startPct = new int[1];
        final int[] latestPct = new int[1];
        final boolean[] moved = new boolean[1];
        final boolean[] committed = new boolean[1];
        final int touchSlop = dp(ims, 5);

        zone.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    startRawX[0] = event.getRawX();
                    startPct[0] = cfg.effectiveWidthPercent();
                    latestPct[0] = startPct[0];
                    moved[0] = false;
                    committed[0] = false;
                    pillBg.setColor(p.accentFill);
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    if (committed[0]) return true;
                    float dx = dockedRight
                            ? (startRawX[0] - event.getRawX())
                            : (event.getRawX() - startRawX[0]);
                    if (!moved[0] && Math.abs(dx) < touchSlop) return true;
                    moved[0] = true;
                    int denom = Math.max(1, sLiveScreenW);
                    int next = Math.max(VoicePanelConfig.WIDTH_MIN,
                            Math.min(96, startPct[0] + Math.round((dx / (float) denom) * 100f)));
                    if (next != latestPct[0]) {
                        latestPct[0] = next;
                        VoicePanelConfig preview = cfg.copy();
                        if (next >= 92) {
                            preview.widthPercent = VoicePanelConfig.WIDTH_ONE_HAND_MAX;
                            applyLiveDimensionPreview(ims, preview, "Отпустите: на всю ширину");
                        } else {
                            preview.setWidthPercent(Math.min(next, VoicePanelConfig.WIDTH_ONE_HAND_MAX));
                            applyLiveDimensionPreview(ims, preview, "Ширина: " + preview.effectiveWidthPercent() + "%");
                        }
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    pillBg.setColor(VoicePanelTheme.withAlpha(p.subCol, 0x77));
                    if (!committed[0] && moved[0] && latestPct[0] != startPct[0]) {
                        committed[0] = true;
                        moved[0] = false;
                        final int finalPct = latestPct[0];
                        if (finalPct >= 92) {
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                            MAIN.post(() -> mutateActiveConfigAndRerender(ims, c -> c.setHandMode(VoicePanelConfig.HAND_FULL)));
                        } else {
                            MAIN.post(() -> mutateActiveConfigAndRerender(ims, c -> {
                                c.setWidthPercent(Math.min(finalPct, VoicePanelConfig.WIDTH_ONE_HAND_MAX));
                                c.markCustom();
                            }));
                        }
                    } else {
                        committed[0] = true;
                        moved[0] = false;
                    }
                    return true;
                default:
                    return false;
            }
        });
        return zone;
    }

    private static LinearLayout buildActionRow(
            InputMethodService ims,
            VoicePanelConfig cfg,
            List<String> actions,
            int rowIndex,
            int heightDp,
            int cornerDp,
            VoicePanelTheme.Palette p,
            boolean editPreview,
            boolean narrow,
            HorizontalScrollView langSwitcher) {
        LinearLayout row = new LinearLayout(ims);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        int count = actions.size();
        boolean showAddPlus = editPreview && count < VoicePanelConfig.MAX_ROW_ACTIONS;
        int totalSlots = count + (showAddPlus ? 1 : 0);
        boolean iconOnlyStyle = cfg != null && VoicePanelConfig.BUTTON_STYLE_ICONS.equals(cfg.buttonLabelStyle);
        int effHeightDp = iconOnlyStyle ? Math.max(34, heightDp - 6) : heightDp;
        boolean ultraTight = narrow && totalSlots >= 5;
        int gapDp = iconOnlyStyle ? 4 : (ultraTight ? 3 : ((narrow || totalSlots >= 5) ? 4 : 6));
        int baseSp = totalSlots >= 5 ? 10 : (rowIndex == 0 ? 11 : 12);
        int textSp = (narrow && totalSlots >= 4) ? Math.max(9, baseSp - 1) : baseSp;
        int effCornerDp = iconOnlyStyle
                ? Math.min(cornerDp, 14)
                : ((narrow && totalSlots >= 5)
                        ? Math.min(cornerDp, 11)
                        : (totalSlots >= 5 ? Math.min(cornerDp, 13) : cornerDp));

        for (int i = 0; i < count; i++) {
            final int idx = i;
            final String actionId = actions.get(i);
            VoicePanelConfig.ActionMeta meta = VoicePanelConfig.getActionMeta(actionId);

            boolean isSelected = editPreview
                    && sEditorController != null
                    && sEditorController.getSelectedRow() == rowIndex
                    && sEditorController.getSelectedIndex() == idx;

            boolean useIcon = shouldUseActionIcon(cfg, actionId, narrow, totalSlots);
            View btn = buildActionButton(
                    ims, cfg, actionId, meta, effCornerDp, textSp, p, isSelected, editPreview, narrow,
                    ultraTight, useIcon, rowIndex, idx, langSwitcher);

            boolean useFixedCompact = !iconOnlyStyle && meta.compactIcon && totalSlots <= 4;
            int compactW = narrow ? (rowIndex == 0 ? 40 : 46) : (rowIndex == 0 ? 46 : 52);
            float weight;
            if (iconOnlyStyle) {
                weight = VoicePanelConfig.ACTION_DONE.equals(actionId) ? 1.35f : 1.0f;
            } else if (meta.compactIcon) {
                weight = 0.72f;
            } else if (useIcon) {
                weight = 0.85f;
            } else if (btn instanceof TextView) {
                CharSequence cs = ((TextView) btn).getText();
                weight = VoicePanelConfig.computeActionButtonWeight(
                        actionId, cs != null ? cs.toString() : meta.shortLabel, rowIndex == 0);
            } else {
                weight = 1f;
            }
            LinearLayout.LayoutParams lp = useFixedCompact
                    ? new LinearLayout.LayoutParams(dp(ims, compactW), dp(ims, effHeightDp))
                    : new LinearLayout.LayoutParams(0, dp(ims, effHeightDp), weight);
            if (i < count - 1 || showAddPlus) {
                lp.rightMargin = dp(ims, gapDp);
            }
            row.addView(btn, lp);
        }

        if (showAddPlus) {
            FrameLayout plusBtn = new FrameLayout(ims);
            plusBtn.setContentDescription("Добавить кнопку в ряд " + (rowIndex + 1));
            plusBtn.setClickable(true);
            plusBtn.setFocusable(false);
            plusBtn.setBackground(VoicePanelTheme.makeRipplePill(
                    ims, p.accentSoft, p.accentFill, 1, effCornerDp, p.rippleCol));
            plusBtn.addView(new VoicePanelTheme.PlusIconView(ims, p.accentFill),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            plusBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (sEditorController != null) {
                    sEditorController.onPreviewAddClicked(rowIndex);
                }
            });
            LinearLayout.LayoutParams plusLp = count == 0
                    ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ims, effHeightDp))
                    : new LinearLayout.LayoutParams(dp(ims, (narrow && count >= 4) ? 28 : 34), dp(ims, effHeightDp));
            row.addView(plusBtn, plusLp);
        }

        return row;
    }

    private static View createActionIconView(Context ctx, String actionId, int fg) {
        if (VoicePanelConfig.ACTION_NEWLINE.equals(actionId)) return new VoicePanelTheme.EnterIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_BACKSPACE_WORD.equals(actionId)) return new VoicePanelTheme.BackspaceIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_COPY.equals(actionId)) return new VoicePanelTheme.CopyIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_PASTE.equals(actionId)) return new VoicePanelTheme.PasteIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_CLEAR.equals(actionId)) return new VoicePanelTheme.EraserIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_CLEAR_ALL.equals(actionId)) return new VoicePanelTheme.ClearIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_SELECT.equals(actionId)) return new VoicePanelTheme.SelectAllIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_SEND.equals(actionId)) return new VoicePanelTheme.SendIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_SETTINGS.equals(actionId)) return new VoicePanelTheme.SettingsGearIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_CANCEL.equals(actionId)) return new VoicePanelTheme.CloseIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_DONE.equals(actionId)) return new VoicePanelTheme.CheckIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_LANGUAGE.equals(actionId)) return new VoicePanelTheme.GlobeIconView(ctx, fg);
        if (VoicePanelConfig.ACTION_ONE_HAND.equals(actionId)) return new VoicePanelTheme.FlipHandIconView(ctx, fg, true);
        if (VoicePanelConfig.ACTION_INSERT_TARGET.equals(actionId)) return new VoicePanelTheme.TargetIconView(ctx, fg);
        return null;
    }

    private static boolean shouldUseActionIcon(
            VoicePanelConfig cfg, String actionId, boolean narrow, int totalSlots) {
        if (VoicePanelConfig.ACTION_NEWLINE.equals(actionId)
                || VoicePanelConfig.ACTION_BACKSPACE_WORD.equals(actionId)) {
            return true;
        }
        String style = cfg != null ? cfg.buttonLabelStyle : VoicePanelConfig.BUTTON_STYLE_AUTO;
        if (VoicePanelConfig.BUTTON_STYLE_ICONS.equals(style)) {
            return VoicePanelConfig.ACTION_COPY.equals(actionId)
                    || VoicePanelConfig.ACTION_PASTE.equals(actionId)
                    || VoicePanelConfig.ACTION_CLEAR.equals(actionId)
                    || VoicePanelConfig.ACTION_CLEAR_ALL.equals(actionId)
                    || VoicePanelConfig.ACTION_SELECT.equals(actionId)
                    || VoicePanelConfig.ACTION_SEND.equals(actionId)
                    || VoicePanelConfig.ACTION_SETTINGS.equals(actionId)
                    || VoicePanelConfig.ACTION_CANCEL.equals(actionId)
                    || VoicePanelConfig.ACTION_DONE.equals(actionId)
                    || VoicePanelConfig.ACTION_LANGUAGE.equals(actionId)
                    || VoicePanelConfig.ACTION_ONE_HAND.equals(actionId)
                    || VoicePanelConfig.ACTION_INSERT_TARGET.equals(actionId);
        }
        if (VoicePanelConfig.BUTTON_STYLE_AUTO.equals(style) && narrow && totalSlots >= 3) {
            return VoicePanelConfig.ACTION_COPY.equals(actionId)
                    || VoicePanelConfig.ACTION_PASTE.equals(actionId)
                    || VoicePanelConfig.ACTION_CLEAR.equals(actionId)
                    || VoicePanelConfig.ACTION_CLEAR_ALL.equals(actionId)
                    || VoicePanelConfig.ACTION_SELECT.equals(actionId)
                    || VoicePanelConfig.ACTION_SEND.equals(actionId)
                    || VoicePanelConfig.ACTION_SETTINGS.equals(actionId)
                    || VoicePanelConfig.ACTION_CANCEL.equals(actionId)
                    || VoicePanelConfig.ACTION_ONE_HAND.equals(actionId);
        }
        return false;
    }

    private static View buildActionButton(
            InputMethodService ims,
            VoicePanelConfig cfg,
            String actionId,
            VoicePanelConfig.ActionMeta meta,
            int cornerDp,
            int textSp,
            VoicePanelTheme.Palette p,
            boolean isSelected,
            boolean editPreview,
            boolean narrow,
            boolean ultraTight,
            boolean useIcon,
            int rowIndex,
            int idx,
            HorizontalScrollView langSwitcher) {
        boolean primary = meta.primaryAccent;
        int fill = primary ? p.accentFill : p.cardCol;
        int stroke = isSelected ? p.accentFill : (primary ? p.accentFill : p.buttonStrokeCol);
        int strokeDp = isSelected ? 2 : 1;
        int fg = primary ? Color.WHITE : p.fgCol;

        View view;
        View iconView = useIcon ? createActionIconView(ims, actionId, fg) : null;
        if (iconView != null) {
            FrameLayout box = new FrameLayout(ims);
            box.setContentDescription(meta.label);
            box.setBackground(VoicePanelTheme.makeRipplePill(ims, fill, stroke, strokeDp, cornerDp, p.rippleCol));
            int pad = meta.compactIcon ? 0 : dp(ims, 6);
            box.setPadding(pad, pad, pad, pad);
            box.addView(iconView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            view = box;
        } else {
            TextView tv = new TextView(ims);
            String label = resolveDynamicButtonLabel(ims, cfg, actionId, meta);
            tv.setText(label);
            tv.setContentDescription(meta.label);
            int resolvedSp = VoicePanelConfig.ACTION_PUNCTUATION.equals(actionId)
                    ? Math.max(textSp + 4, 16)
                    : textSp;
            tv.setTextColor(fg);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            tv.setMaxLines(1);
            tv.setHorizontallyScrolling(false);
            tv.setIncludeFontPadding(false);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            int padH = dp(ims, ultraTight ? 4 : (narrow ? 5 : 6));
            tv.setPadding(padH, 0, padH, 0);
            applyActionButtonAutoSize(tv, resolvedSp, ultraTight ? 6 : 7);
            tv.setBackground(VoicePanelTheme.makeRipplePill(ims, fill, stroke, strokeDp, cornerDp, p.rippleCol));
            if (VoicePanelConfig.ACTION_COPY.equals(actionId)) {
                tv.setTag(TAG_COPY_BTN);
            } else if (VoicePanelConfig.ACTION_LANGUAGE.equals(actionId)) {
                tv.setTag(TAG_LANG_BTN);
            }
            view = tv;
        }

        view.setClickable(true);
        view.setFocusable(false);

        if (editPreview) {
            view.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (sEditorController != null) {
                    sEditorController.onPreviewButtonClicked(rowIndex, idx);
                }
            });
            return view;
        }

        view.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            executeAction(ims, actionId, false, langSwitcher);
        });

        if (VoicePanelConfig.ACTION_SELECT.equals(actionId)
                || VoicePanelConfig.ACTION_CLEAR.equals(actionId)
                || VoicePanelConfig.ACTION_PUNCTUATION.equals(actionId)) {
            view.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                executeAction(ims, actionId, true, langSwitcher);
                return true;
            });
        }
        return view;
    }

    private static int resolveIndicatorHeightDp(VoicePanelConfig cfg, VoicePanelTheme.Dimensions dim) {
        int base;
        if (VoicePanelConfig.PAUSE_SIZE_S.equals(cfg.pauseSize)) {
            base = 34;
        } else if (VoicePanelConfig.PAUSE_SIZE_L.equals(cfg.pauseSize)) {
            base = 50;
        } else {
            base = VoicePanelConfig.INDICATOR_CAPSULE.equals(cfg.indicatorStyle) ? 42 : 38;
        }
        float hScale = Math.max(VoicePanelConfig.HEIGHT_SCALE_MIN,
                Math.min(VoicePanelConfig.HEIGHT_SCALE_MAX, cfg.heightScale)) / 100f;
        return Math.max(28, Math.min(58, Math.round(base * (0.88f + 0.12f * hScale))));
    }

    private static void applyActionButtonAutoSize(TextView tv, int maxSp, int floorSp) {
        DisplayMetrics dm = tv.getResources().getDisplayMetrics();
        float cfgFontScale = tv.getResources().getConfiguration().fontScale;
        float cappedScale = Math.max(0.95f, Math.min(1.12f, cfgFontScale > 0f ? cfgFontScale : 1.0f));
        int maxPx = Math.max(1, Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, Math.max(floorSp, maxSp) * cappedScale, dm)));
        int minPx = Math.max(1, Math.min(maxPx, Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, Math.min(maxSp, floorSp), dm))));
        applyActionButtonAutoSizePx(tv, maxPx, minPx);
    }

    private static void applyActionButtonAutoSizePx(TextView tv, int maxPx, int minPx) {
        int clampedMax = Math.max(1, maxPx);
        int clampedMin = Math.max(1, Math.min(clampedMax, minPx));
        tv.setSingleLine(false);
        tv.setMaxLines(1);
        tv.setHorizontallyScrolling(false);
        tv.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 26 && clampedMax > clampedMin) {
            tv.setAutoSizeTextTypeUniformWithConfiguration(
                    clampedMin, clampedMax, 1, TypedValue.COMPLEX_UNIT_PX);
        } else {
            if (Build.VERSION.SDK_INT >= 26) {
                tv.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
            }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, clampedMax);
        }
    }

    private static String resolveDynamicButtonLabel(
            Context ctx,
            VoicePanelConfig cfg,
            String actionId,
            VoicePanelConfig.ActionMeta meta) {
        if (VoicePanelConfig.ACTION_LANGUAGE.equals(actionId)) {
            return formatLanguageButtonLabel(ctx);
        }
        if (VoicePanelConfig.ACTION_INSERT_TARGET.equals(actionId)) {
            return VoicePanelConfig.formatInsertTargetLabel(sDirectEditorInsert);
        }
        if (VoicePanelConfig.ACTION_ONE_HAND.equals(actionId)) {
            if (VoicePanelConfig.HAND_RIGHT.equals(cfg.handMode)) return "1 рука \u2192";
            if (VoicePanelConfig.HAND_LEFT.equals(cfg.handMode)) return "\u2190 1 рука";
            return "1 рука";
        }
        return meta.shortLabel;
    }

    private static String formatLanguageButtonLabel(Context ctx) {
        return TinyVoiceSettings.formatLangShort(TinyVoiceSettings.getLanguage(ctx));
    }

    private static void executeAction(
            InputMethodService ims,
            String actionId,
            boolean longPress,
            HorizontalScrollView langSwitcher) {
        switch (actionId) {
            case VoicePanelConfig.ACTION_SELECT:
                TinyDictationModal.selectDictatedFromOverlay(longPress);
                break;
            case VoicePanelConfig.ACTION_COPY:
                TinyDictationModal.copyFromOverlay();
                break;
            case VoicePanelConfig.ACTION_PASTE:
                TinyDictationModal.pasteFromOverlay();
                break;
            case VoicePanelConfig.ACTION_CLEAR:
                TinyDictationModal.clearDictatedFromOverlay(longPress);
                break;
            case VoicePanelConfig.ACTION_CLEAR_ALL:
                TinyDictationModal.clearDictatedFromOverlay(true);
                break;
            case VoicePanelConfig.ACTION_LANGUAGE:
                setSwitcherVisible(langSwitcher, langSwitcher.getVisibility() != View.VISIBLE);
                break;
            case VoicePanelConfig.ACTION_INSERT_TARGET:
                TinyDictationModal.toggleInsertTargetFromOverlay();
                break;
            case VoicePanelConfig.ACTION_ONE_HAND:
                mutateActiveConfigAndRerender(ims, c -> {
                    if (c.isOneHand()) {
                        c.setHandMode(VoicePanelConfig.HAND_FULL);
                    } else {
                        c.setHandMode(VoicePanelConfig.HAND_RIGHT);
                    }
                });
                break;
            case VoicePanelConfig.ACTION_NEWLINE:
                TinyDictationModal.insertNewlineFromOverlay();
                break;
            case VoicePanelConfig.ACTION_SEND:
                TinyDictationModal.sendEditorActionFromOverlay();
                break;
            case VoicePanelConfig.ACTION_PUNCTUATION:
                TinyDictationModal.insertPunctuationFromOverlay(longPress ? "," : ".");
                break;
            case VoicePanelConfig.ACTION_BACKSPACE_WORD:
                TinyDictationModal.deleteLastWordFromOverlay();
                break;
            case VoicePanelConfig.ACTION_CANCEL:
                TinyDictationModal.cancelDictationFromOverlay();
                break;
            case VoicePanelConfig.ACTION_DONE:
                TinyDictationModal.stopDictationFromOverlay();
                break;
            case VoicePanelConfig.ACTION_SETTINGS:
                openSettings(ims);
                break;
            default:
                break;
        }
    }

    private static void setSwitcherVisible(HorizontalScrollView switcher, boolean show) {
        if (switcher == null) return;
        switcher.animate().cancel();
        if (show) {
            if (switcher.getVisibility() == View.VISIBLE && switcher.getAlpha() >= 0.99f) return;
            switcher.setAlpha(0f);
            switcher.setTranslationY(-dp(switcher.getContext(), 6));
            switcher.setVisibility(View.VISIBLE);
            switcher.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(140L)
                    .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start();
        } else {
            if (switcher.getVisibility() != View.VISIBLE) return;
            switcher.animate()
                    .alpha(0f)
                    .translationY(-dp(switcher.getContext(), 4))
                    .setDuration(110L)
                    .withEndAction(() -> {
                        switcher.setVisibility(View.GONE);
                        switcher.setAlpha(1f);
                        switcher.setTranslationY(0f);
                    })
                    .start();
        }
    }

    private static HorizontalScrollView buildLanguageSwitcher(
            InputMethodService ims, VoicePanelTheme.Palette p) {
        HorizontalScrollView scroll = new HorizontalScrollView(ims);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setVisibility(View.GONE);
        scroll.setClickable(true);
        scroll.setElevation(dp(ims, 8));
        GradientDrawable drawerBg = new GradientDrawable();
        drawerBg.setColor(p.bgCol);
        drawerBg.setCornerRadius(dp(ims, 14));
        drawerBg.setStroke(dp(ims, 1), p.strokeCol);
        scroll.setBackground(drawerBg);

        LinearLayout row = new LinearLayout(ims);
        row.setTag(TAG_LANG_SWITCHER_ROW);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(ims, 8), dp(ims, 6), dp(ims, 8), dp(ims, 6));

        String[][] choices = TinyDictationModal.getLanguageChoicesForOverlay();
        String current = TinyDictationModal.getCurrentLanguageCodeForOverlay(ims);
        for (int i = 0; i < choices.length; i++) {
            final String code = choices[i][0];
            String shortLabel = choices[i][1];
            boolean active = code.equalsIgnoreCase(current);
            TextView chip = new TextView(ims);
            chip.setTag(code);
            chip.setText(shortLabel);
            chip.setContentDescription(choices[i][2]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            chip.setTextColor(active ? Color.WHITE : p.fgCol);
            chip.setPadding(dp(ims, 10), dp(ims, 5), dp(ims, 10), dp(ims, 5));
            chip.setClickable(true);
            chip.setFocusable(false);
            chip.setBackground(VoicePanelTheme.makeRipplePill(
                    ims, active ? p.accentFill : p.cardCol, active ? p.accentFill : p.strokeCol, 1, 12, p.rippleCol));
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                setSwitcherVisible(scroll, false);
                TinyDictationModal.setLanguageFromOverlay(code);
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(ims, 6);
            row.addView(chip, clp);
        }
        scroll.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private static String formatHeaderLangPillLabel(Context ctx) {
        String lang = TinyVoiceSettings.getLanguage(ctx);
        if (TinyVoiceSettings.LANG_AUTO.equals(lang)) {
            String detected = TinyDictationModal.getDetectedLanguage();
            if (detected != null && !detected.isEmpty()) {
                return "Авто\u00b7" + detected.toUpperCase(Locale.US);
            }
            return "Авто";
        }
        return lang.toUpperCase(Locale.US);
    }

    public static void updateLevel(InputMethodService ims, int level, long elapsedMs) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                if (!TinyDictationModal.isRecording() || TinyDictationModal.isPaused()) return;
                sElapsedMs = elapsedMs;
                View modal = findModal(ims);
                if (modal == null) return;

                int clamped = Math.max(0, Math.min(100, level));
                float norm = clamped / 100f;
                View wf = modal.findViewWithTag(TAG_WAVEFORM);
                if (wf instanceof VoicePanelTheme.WaveformView) {
                    ((VoicePanelTheme.WaveformView) wf).pushLevel(norm);
                }
                View ind = modal.findViewWithTag(TAG_INDICATOR);
                if (ind instanceof VoicePanelIndicator.LiveIndicatorView) {
                    ((VoicePanelIndicator.LiveIndicatorView) ind).pushLevel(norm);
                }
                View aurora = modal.findViewWithTag(TAG_AURORA);
                if (aurora instanceof VoicePanelIndicator.AuroraEdgeView) {
                    ((VoicePanelIndicator.AuroraEdgeView) aurora).pushEnergy(norm);
                }
                View timer = modal.findViewWithTag(TAG_TIMER);
                if (timer instanceof TextView) {
                    ((TextView) timer).setText(formatTimerClock(elapsedMs));
                }
            } catch (Throwable ignored) {}
        });
    }

    public static void setPaused(InputMethodService ims, boolean paused, long elapsedMs) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                sPaused = paused;
                sElapsedMs = elapsedMs;
                if (!sEditMode && !sSettingsMode) {
                    sStatusText = paused ? "На паузе" : (sDirectEditorInsert ? "Говорите…" : "Слушаю…");
                }
                View modal = findModal(ims);
                if (modal == null) return;

                VoicePanelConfig cfg = sEditMode && sEditorController != null
                        ? sEditorController.getDraft()
                        : TinyVoiceSettings.getPanelConfig(ims);
                VoicePanelTheme.Palette p = VoicePanelTheme.resolvePalette(ims, cfg);

                View icon = modal.findViewWithTag(TAG_PAUSE_ICON);
                if (icon instanceof VoicePanelTheme.PausePlayIconView) {
                    ((VoicePanelTheme.PausePlayIconView) icon).setPaused(paused);
                }
                View ind = modal.findViewWithTag(TAG_INDICATOR);
                if (ind instanceof VoicePanelIndicator.LiveIndicatorView) {
                    ((VoicePanelIndicator.LiveIndicatorView) ind).setPaused(paused);
                    ind.setContentDescription(paused ? "Продолжить диктовку" : "Пауза диктовки");
                }
                View aurora = modal.findViewWithTag(TAG_AURORA);
                if (aurora instanceof VoicePanelIndicator.AuroraEdgeView) {
                    ((VoicePanelIndicator.AuroraEdgeView) aurora).setPaused(paused);
                }
                View box = modal.findViewWithTag(TAG_PAUSE_BOX);
                if (box != null) {
                    box.setBackground(VoicePanelTheme.makeOvalRipple(
                            ims, paused ? p.accentFill : p.recCol, 0x44FFFFFF));
                    box.setContentDescription(paused ? "Продолжить диктовку" : "Пауза диктовки");
                }
                View timer = modal.findViewWithTag(TAG_TIMER);
                if (timer instanceof TextView) {
                    ((TextView) timer).setText(formatTimerClock(elapsedMs));
                    ((TextView) timer).setTextColor(paused ? p.accentFill : p.recCol);
                }
                if (!sEditMode && !sSettingsMode) {
                    View status = modal.findViewWithTag(TAG_STATUS);
                    if (status instanceof TextView) {
                        ((TextView) status).setText(paused ? "На паузе" : (sDirectEditorInsert ? "Говорите…" : "Слушаю…"));
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    public static void updateTranscript(InputMethodService ims, String text) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                sTranscriptText = text == null ? "" : text;
                View modal = findModal(ims);
                if (modal == null) return;
                View preview = modal.findViewWithTag(TAG_PREVIEW);
                View scrollView = modal.findViewWithTag(TAG_PREVIEW_SCROLL);
                if (preview instanceof TextView) {
                    if (scrollView != null) scrollView.setVisibility(View.VISIBLE);
                    TextView tv = (TextView) preview;
                    tv.setText(sTranscriptText);
                    tv.setVisibility(View.VISIBLE);
                    if (scrollView instanceof ScrollView) {
                        final ScrollView sv = (ScrollView) scrollView;
                        sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
                    }
                } else if (!sEditMode && !sSettingsMode) {
                    View status = modal.findViewWithTag(TAG_STATUS);
                    if (status instanceof TextView && !sTranscriptText.isEmpty()) {
                        clearUndoBannerVisual(ims, (TextView) status);
                        sStatusText = sTranscriptText;
                        ((TextView) status).setText(sTranscriptText);
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    public static void flashCopyFeedback(InputMethodService ims, String statusText) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                if (statusText != null) sStatusText = statusText;
                View modal = findModal(ims);
                if (modal == null) return;
                if (!sEditMode && !sSettingsMode) {
                    View status = modal.findViewWithTag(TAG_STATUS);
                    if (status instanceof TextView && statusText != null) {
                        ((TextView) status).setText(statusText);
                    }
                }
                View copyBtn = modal.findViewWithTag(TAG_COPY_BTN);
                if (copyBtn instanceof TextView) {
                    final TextView tv = (TextView) copyBtn;
                    tv.setText("\u2713 Скопировано");
                    MAIN.postDelayed(() -> {
                        try {
                            if (tv.isAttachedToWindow()) {
                                tv.setText("Копировать");
                            }
                        } catch (Throwable ignored) {}
                    }, 1500L);
                }
            } catch (Throwable ignored) {}
        });
    }

    private static void clearUndoBannerState() {
        sUndoBannerActive = false;
        if (sUndoExpireRunnable != null) {
            MAIN.removeCallbacks(sUndoExpireRunnable);
            sUndoExpireRunnable = null;
        }
    }

    private static void clearUndoBannerVisual(InputMethodService ims, TextView statusTv) {
        if (!sUndoBannerActive && !statusTv.isClickable()) return;
        clearUndoBannerState();
        VoicePanelConfig cfg = TinyVoiceSettings.getPanelConfig(ims);
        VoicePanelTheme.Palette p = VoicePanelTheme.resolvePalette(ims, cfg);
        statusTv.setClickable(false);
        statusTv.setOnClickListener(null);
        statusTv.setTypeface(Typeface.DEFAULT);
        statusTv.setTextColor(sDirectEditorInsert ? p.fgCol : p.subCol);
    }

    public static void showUndoStatus(InputMethodService ims, String message) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                View modal = findModal(ims);
                if (modal == null || sEditMode || sSettingsMode) return;
                View status = modal.findViewWithTag(TAG_STATUS);
                if (!(status instanceof TextView)) return;
                TextView statusTv = (TextView) status;
                clearUndoBannerState();
                VoicePanelConfig cfg = TinyVoiceSettings.getPanelConfig(ims);
                VoicePanelTheme.Palette p = VoicePanelTheme.resolvePalette(ims, cfg);
                String undoText = message + " \u00b7 Вернуть \u21a9";
                sStatusText = undoText;
                sUndoBannerActive = true;
                statusTv.setText(undoText);
                statusTv.setTextColor(p.accentFill);
                statusTv.setTypeface(Typeface.DEFAULT_BOLD);
                statusTv.setClickable(true);
                statusTv.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    clearUndoBannerVisual(ims, statusTv);
                    TinyDictationModal.undoLastClearFromOverlay();
                });
                Runnable expire = () -> {
                    sUndoExpireRunnable = null;
                    if (!sUndoBannerActive) return;
                    sUndoBannerActive = false;
                    try {
                        View m = findModal(ims);
                        if (m == null || sEditMode || sSettingsMode) return;
                        View st = m.findViewWithTag(TAG_STATUS);
                        if (st instanceof TextView) {
                            TextView tv = (TextView) st;
                            tv.setClickable(false);
                            tv.setOnClickListener(null);
                            tv.setTypeface(Typeface.DEFAULT);
                            tv.setTextColor(sDirectEditorInsert ? p.fgCol : p.subCol);
                            tv.setText(sPaused ? "На паузе" : (sDirectEditorInsert ? "Говорите…" : "Слушаю…"));
                        }
                    } catch (Throwable ignored) {}
                };
                sUndoExpireRunnable = expire;
                MAIN.postDelayed(expire, 5000L);
            } catch (Throwable ignored) {}
        });
    }

    public static void setStatus(InputMethodService ims, String text) {
        if (ims == null) return;
        MAIN.post(() -> {
            try {
                if (text != null) sStatusText = text;
                View modal = findModal(ims);
                if (modal == null) return;
                if (!sEditMode && !sSettingsMode) {
                    View status = modal.findViewWithTag(TAG_STATUS);
                    if (status instanceof TextView) {
                        clearUndoBannerVisual(ims, (TextView) status);
                        ((TextView) status).setText(text);
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    public static void dismiss(InputMethodService ims) {
        MAIN.post(() -> {
            try {
                clearUndoBannerState();
                sEditMode = false;
                sSettingsMode = false;
                sEditorController = null;
                dismissActivePopup();
                if (ims == null) return;
                Dialog window = ims.getWindow();
                if (window == null || window.getWindow() == null) return;
                View decorView = window.getWindow().getDecorView();
                if (!(decorView instanceof ViewGroup)) return;
                removeExistingModal((ViewGroup) decorView);
            } catch (Throwable ignored) {}
        });
    }

    private static void dismissActivePopup() {
        clearLiveRefs();
        View watcher = sImeVisibilityWatcher;
        sImeVisibilityWatcher = null;
        if (watcher != null && watcher.getParent() instanceof ViewGroup) {
            try {
                ((ViewGroup) watcher.getParent()).removeView(watcher);
            } catch (Throwable ignored) {}
        }
        try {
            if (sPopupHost != null && sHostDetachListener != null) {
                sPopupHost.removeOnAttachStateChangeListener(sHostDetachListener);
            }
            if (sPopupHost != null && sHostLayoutListener != null) {
                sPopupHost.removeOnLayoutChangeListener(sHostLayoutListener);
            }
        } catch (Throwable ignored) {}
        sPopupHost = null;
        sHostDetachListener = null;
        sHostLayoutListener = null;
        PopupWindow popup = sActivePopup;
        sActivePopup = null;
        if (popup != null) {
            try {
                if (popup.getContentView() instanceof ViewGroup) {
                    TransitionManager.endTransitions((ViewGroup) popup.getContentView());
                }
                if (popup.isShowing()) {
                    popup.dismiss();
                }
            } catch (Throwable ignored) {}
        }
        if (!sTrackedPopups.isEmpty()) {
            List<PopupWindow> copy = new ArrayList<>(sTrackedPopups);
            sTrackedPopups.clear();
            for (PopupWindow tracked : copy) {
                if (tracked == null || tracked == popup) continue;
                try {
                    if (tracked.isShowing()) {
                        tracked.dismiss();
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    private static View findModal(InputMethodService ims) {
        PopupWindow popup = sActivePopup;
        if (popup != null && popup.isShowing() && popup.getContentView() != null) {
            return popup.getContentView();
        }
        if (ims == null) return null;
        Dialog window = ims.getWindow();
        if (window == null || window.getWindow() == null) return null;
        View decorView = window.getWindow().getDecorView();
        if (!(decorView instanceof ViewGroup)) return null;
        return ((ViewGroup) decorView).findViewWithTag(TAG_MODAL);
    }

    private static void removeExistingModal(ViewGroup decor) {
        View existing = decor.findViewWithTag(TAG_MODAL);
        if (existing != null && existing.getParent() instanceof ViewGroup) {
            ((ViewGroup) existing.getParent()).removeView(existing);
        }
    }

    private static String formatTimerClock(long elapsedMs) {
        long totalSec = Math.max(0L, elapsedMs / 1000L);
        long min = totalSec / 60L;
        long sec = totalSec % 60L;
        return (min < 10L ? "0" : "") + min + ":" + (sec < 10L ? "0" : "") + sec;
    }

    private static int extractNavBottomInset(WindowInsets insets) {
        if (insets == null) return 0;
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                int nav = insets.getInsets(
                        WindowInsets.Type.navigationBars()
                                | WindowInsets.Type.tappableElement()
                                | WindowInsets.Type.displayCutout()).bottom;
                if (nav > 0) return nav;
                return insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                return insets.getSystemWindowInsetBottom();
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static int getRawNavBarInsetPx(ViewGroup decor, FrameLayout host) {
        int rawNav = 0;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                if (decor != null) {
                    rawNav = Math.max(rawNav, extractNavBottomInset(decor.getRootWindowInsets()));
                }
                if (host != null) {
                    rawNav = Math.max(rawNav, extractNavBottomInset(host.getRootWindowInsets()));
                }
            }
        } catch (Throwable ignored) {}
        return rawNav;
    }

    private static int getSystemNavBarHeightPx(Context ctx) {
        try {
            int id = ctx.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
            return id > 0 ? ctx.getResources().getDimensionPixelSize(id) : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int resolveBottomNavInset(InputMethodService ims, ViewGroup decor, FrameLayout host) {
        int hostPadBottom = host != null ? Math.max(0, host.getPaddingBottom()) : 0;
        int inset = Math.max(getRawNavBarInsetPx(decor, host), getSystemNavBarHeightPx(ims));
        return Math.max(0, inset - hostPadBottom);
    }

    private static int findKeyboardHeight(InputMethodService ims, int screenH) {
        int captured = TinyDictationModal.getCapturedKeyboardHeightPx();
        int minH = dp(ims, 180);
        int maxH = Math.max(minH, Math.round(screenH * 0.55f));
        if (captured >= minH) {
            return Math.min(maxH, captured);
        }
        return dp(ims, 290);
    }

    private static FrameLayout findBestFrameHost(ViewGroup root) {
        if (root == null) return null;
        View inputArea = root.findViewById(android.R.id.inputArea);
        if (inputArea instanceof FrameLayout) return (FrameLayout) inputArea;
        if (root instanceof FrameLayout) return (FrameLayout) root;
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof FrameLayout) return (FrameLayout) child;
        }
        return null;
    }

    private static int dp(Context ctx, int value) {
        return VoicePanelTheme.dp(ctx, value);
    }
}
