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
import android.inputmethodservice.InputMethodService;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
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
import java.util.concurrent.atomic.AtomicInteger;

import dev.electroundead.gboardvoice.TinyAsrNative;

/**
 * Runtime controller for YKeyboard Voice (TinyASR offline dictation):
 * manages audio capture, streaming & whole-utterance recognition, prefix-diff
 * direct editor sync ("↑ В поле"), modal transcript editing actions (Select, Copy,
 * Paste, Clear with Undo, Newline, Punctuation, Backspace word, Send), model
 * downloading, and clean restoration of Yandex Keyboard containers on dismiss.
 */
public final class TinyDictationModal {

    private static final String TAG = "YK-TINYASR";
    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK = 1280; // 80 ms of 16 kHz audio for smooth 60fps metering
    private static final int STREAM_PUSH_SAMPLES = 12800; // push every ~0.8 s
    private static final String TEST_WAV_NAME = "yk-test.wav";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    private static InputMethodService ims;
    private static volatile boolean shown;
    private static volatile boolean recording;
    private static volatile boolean paused;
    private static volatile boolean finishing;
    private static volatile boolean modelReady;
    private static volatile boolean directEditorInsert;
    private static volatile int generation;
    private static volatile String detectedLang = "";

    private static Thread recordThread;
    private static final List<Float> samples = new ArrayList<>();
    private static int pushedSamples;
    private static TinyAsrNative.LiveSession session;

    private static long elapsedBeforePauseMs;
    private static long recordSegmentStartMs;

    private static String modalCommittedPrefix = "";
    private static String modalCurrentPartial = "";
    private static final DirectStreamEditorSync directSync = new DirectStreamEditorSync();
    private static final AtomicInteger sessionCommittedChars = new AtomicInteger(0);
    private static boolean directNeedsLeadingSpace;

    private static String undoText = "";
    private static boolean undoModal;
    private static long undoAtMs;

    /**
     * Large visible keyboard containers (>= 150 dp tall) captured when the
     * modal opens. The caller of hh.g hides the keyboard container after our
     * hook returns true; restoring only these top-level containers brings the
     * keyboard back cleanly without stomping on suggest-strip toolbar icons.
     */
    private static final List<View> keyboardContainers = new ArrayList<>();
    private static int capturedKeyboardHeightPx;

    private static final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (!recording || paused || ims == null) {
                return;
            }
            VoiceDictationOverlay.updateLevel(ims, 14, getElapsedMs());
            MAIN.postDelayed(this, 250L);
        }
    };

    private TinyDictationModal() {
    }

    public static boolean isShown() {
        return shown;
    }

    public static boolean isRecording() {
        return recording;
    }

    public static boolean isPaused() {
        return paused;
    }

    public static long getElapsedMs() {
        if (!recording) {
            return elapsedBeforePauseMs;
        }
        if (paused) {
            return elapsedBeforePauseMs;
        }
        return elapsedBeforePauseMs + Math.max(0L, SystemClock.elapsedRealtime() - recordSegmentStartMs);
    }

    public static String getCurrentModalText() {
        return buildModalDisplayText();
    }

    public static String getDetectedLanguage() {
        return detectedLang;
    }

    public static int getCapturedKeyboardHeightPx() {
        return capturedKeyboardHeightPx;
    }

    /** Opens the customizable dictation overlay (already listening when the model is present). */
    public static void show(InputMethodService service) {
        if (service == null || shown) {
            return;
        }
        ims = service;
        shown = true;
        paused = false;
        finishing = false;
        elapsedBeforePauseMs = 0L;
        detectedLang = "";
        modalCommittedPrefix = "";
        modalCurrentPartial = "";
        undoText = "";
        directSync.reset();
        sessionCommittedChars.set(0);
        directNeedsLeadingSpace = false;

        View decor = (service.getWindow() != null && service.getWindow().getWindow() != null)
                ? service.getWindow().getWindow().getDecorView() : null;
        if (!(decor instanceof ViewGroup)) {
            Log.w(TAG, "No IME window decor to attach the modal to");
            shown = false;
            ims = null;
            return;
        }
        captureKeyboardContainers(decor, dp(service, 150));

        boolean stream = TinyVoiceSettings.isStreamMode(service);
        directEditorInsert = stream && TinyVoiceSettings.isDirectEditorInsert(service);
        modelReady = TinyModelStore.isReadyOnDisk(service);
        boolean dl = TinyModelStore.isDownloading();

        VoiceDictationOverlay.show(service, stream, directEditorInsert, modelReady, dl);

        new Thread(() -> {
            boolean ready = TinyModelStore.ensure(service);
            MAIN.post(() -> {
                if (!shown || ims != service) {
                    return;
                }
                boolean changed = (ready != modelReady);
                modelReady = ready;
                if (changed) {
                    VoiceDictationOverlay.updateSessionFlags(
                            service,
                            TinyVoiceSettings.isStreamMode(service),
                            directEditorInsert,
                            ready,
                            TinyModelStore.isDownloading());
                }
                if (ready && !VoiceDictationOverlay.isSettingsMode() && !VoiceDictationOverlay.isEditMode()) {
                    startRecording();
                    transcribeDebugWavIfPresent(service);
                }
            });
        }, "yk-tinyasr-prepare").start();
    }

    // -- Recording -----------------------------------------------------------

    public static void startRecordingFromOverlay() {
        if (shown && modelReady && !recording && !finishing) {
            startRecording();
        }
    }

    @SuppressLint("MissingPermission")
    private static void startRecording() {
        if (ims == null || recording || finishing || !modelReady) {
            return;
        }
        final InputMethodService service = ims;
        int minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord audioRecord = new AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minBuffer * 2, 8192));
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            VoiceDictationOverlay.setStatus(service, "Микрофон недоступен");
            Log.w(TAG, "AudioRecord not initialized");
            return;
        }
        final int gen = ++generation;
        recording = true;
        paused = false;
        finishing = false;
        pushedSamples = 0;
        elapsedBeforePauseMs = 0L;
        recordSegmentStartMs = SystemClock.elapsedRealtime();
        synchronized (samples) {
            samples.clear();
        }
        directNeedsLeadingSpace = directEditorInsert && needsLeadingSpaceInEditor(service);
        VoiceDictationOverlay.setPaused(service, false, 0L);

        MAIN.removeCallbacks(timerTick);
        MAIN.postDelayed(timerTick, 250L);

        final boolean stream = TinyVoiceSettings.isStreamMode(service);
        recordThread = new Thread(() -> {
            short[] chunk = new short[CHUNK];
            audioRecord.startRecording();
            while (recording && gen == generation) {
                int read = audioRecord.read(chunk, 0, chunk.length);
                if (read <= 0) {
                    continue;
                }
                if (paused) {
                    continue;
                }
                float[] floats = new float[read];
                double sumSq = 0;
                for (int i = 0; i < read; i++) {
                    floats[i] = chunk[i] / 32768f;
                    sumSq += (double) floats[i] * floats[i];
                }
                float rms = (float) Math.sqrt(sumSq / read);
                int level = Math.max(12, Math.min(100, Math.round(rms * 420f)));
                InputMethodService currentIms = ims;
                if (currentIms != null) {
                    VoiceDictationOverlay.updateLevel(currentIms, level, getElapsedMs());
                }

                float[] delta = null;
                synchronized (samples) {
                    for (float value : floats) {
                        samples.add(value);
                    }
                    int deltaCount = samples.size() - pushedSamples;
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
            } catch (Throwable ignored) {}
            audioRecord.release();
        }, "yk-tinyasr-record");
        recordThread.start();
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
                    if (!lid.lang.equalsIgnoreCase(detectedLang)) {
                        detectedLang = lid.lang;
                        InputMethodService currentIms = ims;
                        if (currentIms != null) {
                            VoiceDictationOverlay.refreshLiveHeader(currentIms);
                        }
                    }
                    return lid.lang;
                }
            } catch (Throwable t) {
                Log.w(TAG, "TinyLID failed, falling back to ru", t);
            }
        }
        return TinyVoiceSettings.LANG_RU;
    }

    private static void pushStreamDelta(int gen, float[] delta) {
        if (!shown || gen != generation || ims == null) {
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
            String partial = session.push(delta, 0, delta.length);
            if (partial != null && !partial.isEmpty() && gen == generation) {
                MAIN.post(() -> applyStreamingPartial(partial.trim(), gen));
            }
        } catch (Throwable t) {
            Log.e(TAG, "Stream push failed", t);
        }
    }

    private static void applyStreamingPartial(String partial, int gen) {
        if (!shown || gen != generation || ims == null || partial == null || partial.isEmpty()) {
            return;
        }
        if (directEditorInsert) {
            syncDirectText(ims, partial);
            VoiceDictationOverlay.updateTranscript(ims, partial);
        } else {
            if (!partial.equals(modalCurrentPartial)) {
                modalCurrentPartial = partial;
                VoiceDictationOverlay.updateTranscript(ims, buildModalDisplayText());
            }
        }
    }

    private static void syncDirectText(InputMethodService service, String phraseText) {
        if (service == null || phraseText == null || phraseText.isEmpty()) {
            return;
        }
        InputConnection ic = service.getCurrentInputConnection();
        if (ic == null) {
            return;
        }
        String target = (directNeedsLeadingSpace ? " " : "") + phraseText;
        int curLen = directSync.getCommittedLength();
        String before = null;
        if (curLen > 0) {
            CharSequence seq = ic.getTextBeforeCursor(Math.min(curLen + 8, 512), 0);
            before = seq == null ? null : seq.toString();
        }
        DirectStreamEditorSync.EditPlan plan = directSync.planUpdate(target, before);
        if (plan.isNoOp()) {
            return;
        }
        ic.beginBatchEdit();
        try {
            ic.finishComposingText();
            if (plan.deleteChars > 0) {
                ic.deleteSurroundingText(plan.deleteChars, 0);
            }
            if (!plan.appendText.isEmpty()) {
                ic.commitText(plan.appendText, 1);
            }
        } finally {
            ic.endBatchEdit();
        }
    }

    private static boolean needsLeadingSpaceInEditor(InputMethodService service) {
        try {
            InputConnection ic = service.getCurrentInputConnection();
            if (ic == null) return false;
            CharSequence before = ic.getTextBeforeCursor(1, 0);
            if (before == null || before.length() == 0) return false;
            char c = before.charAt(before.length() - 1);
            return !Character.isWhitespace(c) && c != '(' && c != '[' && c != '"';
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int promoteActiveDirectPhrase() {
        int promoted = directSync.getCommittedLength();
        directSync.reset();
        directNeedsLeadingSpace = false;
        if (promoted > 0) {
            sessionCommittedChars.addAndGet(promoted);
        }
        return promoted;
    }

    private static void resetAudioPhraseBuffer() {
        synchronized (samples) {
            samples.clear();
            pushedSamples = 0;
        }
        WORKER.execute(() -> {
            if (session != null) {
                session.close();
                session = null;
            }
        });
    }

    private static void stopCapture(boolean dropSession) {
        recording = false;
        paused = false;
        MAIN.removeCallbacks(timerTick);
        Thread thread = recordThread;
        recordThread = null;
        if (thread != null) {
            try {
                thread.join(2000);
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
    }

    // -- Overlay callbacks ---------------------------------------------------

    public static void togglePauseFromOverlay() {
        if (!recording || finishing || ims == null) return;
        setPausedFromOverlay(!paused);
    }

    public static void setPausedFromOverlay(boolean nextPaused) {
        if (!recording || finishing || ims == null) return;
        if (paused == nextPaused) return;
        if (nextPaused) {
            elapsedBeforePauseMs += Math.max(0L, SystemClock.elapsedRealtime() - recordSegmentStartMs);
            paused = true;
            MAIN.removeCallbacks(timerTick);
        } else {
            paused = false;
            recordSegmentStartMs = SystemClock.elapsedRealtime();
            MAIN.removeCallbacks(timerTick);
            MAIN.postDelayed(timerTick, 250L);
        }
        VoiceDictationOverlay.setPaused(ims, paused, getElapsedMs());
    }

    public static void stopDictationFromOverlay() {
        if (!shown || ims == null) return;
        if (!modelReady) {
            cancelDictationFromOverlay();
            return;
        }
        if (finishing) return;
        finishing = true;
        final InputMethodService service = ims;
        final boolean stream = TinyVoiceSettings.isStreamMode(service);
        final int gen = generation;
        stopCapture(false);
        VoiceDictationOverlay.setStatus(service, "Распознаю…");

        WORKER.execute(() -> {
            String text = null;
            try {
                if (stream && session != null) {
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
                        String lang = resolveLanguage(service, all, 0, all.length);
                        text = TinyAsrNative.transcribeFile(
                                TinyModelStore.modelFile(), TinyModelStore.vadFile(), all, lang, 4);
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "Finish/transcribe failed", t);
            }
            final String recognized = text == null ? "" : text.trim();
            Log.i(TAG, "Result: " + recognized);
            MAIN.post(() -> {
                finishing = false;
                if (gen != generation || !shown) {
                    return;
                }
                if (directEditorInsert) {
                    if (!recognized.isEmpty()) {
                        syncDirectText(service, recognized);
                    }
                    promoteActiveDirectPhrase();
                    hideModal();
                } else {
                    if (!recognized.isEmpty()) {
                        modalCurrentPartial = recognized;
                    }
                    String finalText = buildModalDisplayText().trim();
                    if (!finalText.isEmpty()) {
                        boolean committed = commit(service, finalText);
                        Log.i(TAG, "Commit=" + committed + " text=" + finalText);
                    }
                    hideModal();
                }
            });
        });
    }

    public static void cancelDictationFromOverlay() {
        if (!shown) return;
        generation++;
        InputMethodService service = ims;
        if (directEditorInsert && service != null) {
            int activeLen = directSync.getCommittedLength();
            if (activeLen > 0) {
                try {
                    InputConnection ic = service.getCurrentInputConnection();
                    if (ic != null) {
                        CharSequence before = ic.getTextBeforeCursor(Math.min(activeLen + 4, 512), 0);
                        int del = directSync.planCancelDelete(before == null ? null : before.toString());
                        ic.beginBatchEdit();
                        try {
                            ic.finishComposingText();
                            if (del > 0) {
                                ic.deleteSurroundingText(del, 0);
                            }
                        } finally {
                            ic.endBatchEdit();
                        }
                    } else {
                        directSync.reset();
                    }
                } catch (Throwable ignored) {
                    directSync.reset();
                }
            } else {
                directSync.reset();
            }
        }
        modalCommittedPrefix = "";
        modalCurrentPartial = "";
        finishing = false;
        stopCapture(true);
        hideModal();
    }

    public static void toggleDictationModeFromOverlay() {
        if (!shown || ims == null) return;
        boolean nextStream = !TinyVoiceSettings.isStreamMode(ims);
        TinyVoiceSettings.setMode(ims,
                nextStream ? TinyVoiceSettings.MODE_STREAM : TinyVoiceSettings.MODE_AFTER_STOP);
        directEditorInsert = nextStream && TinyVoiceSettings.isDirectEditorInsert(ims);
        if (recording) {
            if (directEditorInsert) {
                promoteActiveDirectPhrase();
            }
            stopCapture(true);
        }
        VoiceDictationOverlay.updateSessionFlags(ims, nextStream, directEditorInsert, modelReady,
                TinyModelStore.isDownloading());
        if (modelReady) {
            startRecording();
        }
    }

    public static void toggleInsertTargetFromOverlay() {
        if (!shown || ims == null) return;
        boolean nextDirect = !TinyVoiceSettings.isDirectEditorInsert(ims);
        TinyVoiceSettings.setInsertTarget(ims,
                nextDirect ? TinyVoiceSettings.INSERT_TARGET_EDITOR : TinyVoiceSettings.INSERT_TARGET_MODAL);
        boolean wasDirect = directEditorInsert;
        directEditorInsert = TinyVoiceSettings.isStreamMode(ims) && nextDirect;
        if (!wasDirect && directEditorInsert) {
            String pending = buildModalDisplayText().trim();
            if (!pending.isEmpty()) {
                if (commit(ims, pending)) {
                    sessionCommittedChars.addAndGet(pending.length());
                }
                modalCommittedPrefix = "";
                modalCurrentPartial = "";
            }
        } else if (wasDirect && !directEditorInsert) {
            promoteActiveDirectPhrase();
        }
        if (recording) {
            stopCapture(true);
        }
        VoiceDictationOverlay.updateSessionFlags(ims, TinyVoiceSettings.isStreamMode(ims),
                directEditorInsert, modelReady, TinyModelStore.isDownloading());
        if (modelReady) {
            startRecording();
        }
    }

    public static void selectDictatedFromOverlay(boolean forceAll) {
        if (ims == null) return;
        try {
            InputConnection ic = ims.getCurrentInputConnection();
            if (ic == null) return;
            if (directEditorInsert) {
                int promoted = promoteActiveDirectPhrase();
                if (promoted > 0) {
                    resetAudioPhraseBuffer();
                }
            }
            ic.finishComposingText();
            int dictated = sessionCommittedChars.get();
            if (!forceAll && directEditorInsert && dictated > 0) {
                ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
                if (et != null && et.text != null) {
                    int end = Math.max(0, Math.min(et.selectionEnd, et.text.length()));
                    int start = Math.max(0, end - dictated);
                    if (end > start) {
                        ic.setSelection(start, end);
                        VoiceDictationOverlay.setStatus(ims, "Выделено надиктованное");
                        toast(ims, "Выделено надиктованное");
                        return;
                    }
                }
            }
            ic.performContextMenuAction(android.R.id.selectAll);
            VoiceDictationOverlay.setStatus(ims, "Выделено всё");
            toast(ims, "Выделено всё");
        } catch (Throwable ignored) {}
    }

    public static void copyFromOverlay() {
        if (ims == null) return;
        try {
            if (!directEditorInsert) {
                String modalText = buildModalDisplayText().trim();
                if (!modalText.isEmpty()) {
                    ClipboardManager cm = (ClipboardManager) ims.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("TinyASR", modalText));
                        VoiceDictationOverlay.flashCopyFeedback(ims, "Скопировано в буфер");
                        toast(ims, "Скопировано");
                        return;
                    }
                }
            }
            InputConnection ic = ims.getCurrentInputConnection();
            if (ic == null) {
                VoiceDictationOverlay.setStatus(ims, "Нет текста для копирования");
                return;
            }
            if (directEditorInsert) {
                int promoted = promoteActiveDirectPhrase();
                if (promoted > 0) {
                    resetAudioPhraseBuffer();
                }
            }
            ic.finishComposingText();
            CharSequence sel = ic.getSelectedText(0);
            String toCopy = sel != null && sel.length() > 0 ? sel.toString() : null;
            if (toCopy == null) {
                int dictated = sessionCommittedChars.get();
                if (dictated > 0) {
                    CharSequence before = ic.getTextBeforeCursor(dictated, 0);
                    if (before != null && before.length() > 0) {
                        toCopy = before.toString();
                    }
                }
            }
            if (toCopy == null) {
                ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
                if (et != null && et.text != null && et.text.length() > 0) {
                    toCopy = et.text.toString();
                }
            }
            if (toCopy != null && !toCopy.isEmpty()) {
                ClipboardManager cm = (ClipboardManager) ims.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("TinyASR", toCopy));
                    VoiceDictationOverlay.flashCopyFeedback(ims, "Скопировано в буфер");
                    toast(ims, "Скопировано");
                    return;
                }
            }
            ic.performContextMenuAction(android.R.id.copy);
            VoiceDictationOverlay.setStatus(ims, "Нет текста для копирования");
        } catch (Throwable ignored) {}
    }

    public static void pasteFromOverlay() {
        if (ims == null) return;
        try {
            ClipboardManager cm = (ClipboardManager) ims.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                VoiceDictationOverlay.setStatus(ims, "Буфер пуст");
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                VoiceDictationOverlay.setStatus(ims, "Буфер пуст");
                return;
            }
            CharSequence raw = clip.getItemAt(0).coerceToText(ims);
            String text = raw == null ? "" : raw.toString();
            if (text.isEmpty()) {
                VoiceDictationOverlay.setStatus(ims, "Буфер пуст");
                return;
            }
            resetAudioPhraseBuffer();
            if (!directEditorInsert) {
                modalCommittedPrefix = joinModalText(buildModalDisplayText(), text);
                modalCurrentPartial = "";
                VoiceDictationOverlay.updateTranscript(ims, modalCommittedPrefix);
                VoiceDictationOverlay.setStatus(ims, "Вставлено");
                return;
            }
            InputConnection ic = ims.getCurrentInputConnection();
            if (ic == null) return;
            promoteActiveDirectPhrase();
            ic.beginBatchEdit();
            try {
                ic.finishComposingText();
                ic.commitText(text, 1);
            } finally {
                ic.endBatchEdit();
            }
            sessionCommittedChars.addAndGet(text.length());
            VoiceDictationOverlay.setStatus(ims, "Вставлено");
        } catch (Throwable ignored) {}
    }

    public static void clearDictatedFromOverlay(boolean clearAllField) {
        if (ims == null) return;
        try {
            resetAudioPhraseBuffer();
            if (clearAllField) {
                String prevModal = buildModalDisplayText();
                String prevEditor = "";
                InputConnection ic = ims.getCurrentInputConnection();
                if (ic != null) {
                    try {
                        ic.finishComposingText();
                        ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
                        if (et != null && et.text != null) {
                            prevEditor = et.text.toString();
                        }
                    } catch (Throwable ignored) {}
                }
                modalCommittedPrefix = "";
                modalCurrentPartial = "";
                directSync.reset();
                sessionCommittedChars.set(0);
                directNeedsLeadingSpace = false;
                VoiceDictationOverlay.updateTranscript(ims, "");
                if (ic != null) {
                    ic.finishComposingText();
                    ic.performContextMenuAction(android.R.id.selectAll);
                    ic.commitText("", 1);
                }
                String saved = !prevEditor.isEmpty() ? prevEditor : prevModal;
                if (!saved.isEmpty()) {
                    undoText = saved;
                    undoModal = prevEditor.isEmpty();
                    undoAtMs = System.currentTimeMillis();
                    VoiceDictationOverlay.showUndoStatus(ims, "Поле очищено");
                } else {
                    VoiceDictationOverlay.setStatus(ims, "Поле очищено");
                }
                return;
            }
            if (!directEditorInsert) {
                String prevModal = buildModalDisplayText();
                boolean hadModal = !prevModal.isEmpty();
                modalCommittedPrefix = "";
                modalCurrentPartial = "";
                VoiceDictationOverlay.updateTranscript(ims, "");
                if (hadModal) {
                    undoText = prevModal;
                    undoModal = true;
                    undoAtMs = System.currentTimeMillis();
                    VoiceDictationOverlay.showUndoStatus(ims, "Надиктованное удалено");
                    return;
                }
            }
            InputConnection ic = ims.getCurrentInputConnection();
            if (ic == null) return;
            int activeLen = directSync.getCommittedLength();
            directSync.reset();
            directNeedsLeadingSpace = false;
            int dictated = sessionCommittedChars.getAndSet(0);
            int totalToDelete = activeLen + dictated;
            boolean deletedAny = false;
            String captured = "";
            ic.beginBatchEdit();
            try {
                ic.finishComposingText();
                CharSequence sel = ic.getSelectedText(0);
                if (sel != null && sel.length() > 0) {
                    captured = sel.toString();
                    ic.commitText("", 1);
                    deletedAny = true;
                } else if (totalToDelete > 0) {
                    CharSequence before = ic.getTextBeforeCursor(Math.min(totalToDelete, 4000), 0);
                    if (before != null) captured = before.toString();
                    ic.deleteSurroundingText(totalToDelete, 0);
                    deletedAny = true;
                }
            } finally {
                ic.endBatchEdit();
            }
            if (deletedAny) {
                VoiceDictationOverlay.updateTranscript(ims, "");
                if (!captured.isEmpty()) {
                    undoText = captured;
                    undoModal = false;
                    undoAtMs = System.currentTimeMillis();
                    VoiceDictationOverlay.showUndoStatus(ims, "Надиктованное удалено");
                } else {
                    VoiceDictationOverlay.setStatus(ims, "Надиктованное удалено");
                }
            } else {
                toast(ims, "Нечего стирать — удержите «Стереть» для очистки всего поля");
            }
        } catch (Throwable ignored) {}
    }

    public static void undoLastClearFromOverlay() {
        if (ims == null) return;
        String text = undoText;
        long ageMs = System.currentTimeMillis() - undoAtMs;
        if (text == null || text.isEmpty() || ageMs > 15000L) {
            undoText = "";
            return;
        }
        undoText = "";
        try {
            resetAudioPhraseBuffer();
            if (undoModal || !directEditorInsert) {
                modalCommittedPrefix = text;
                modalCurrentPartial = "";
                VoiceDictationOverlay.updateTranscript(ims, text);
            } else {
                InputConnection ic = ims.getCurrentInputConnection();
                if (ic != null) {
                    ic.finishComposingText();
                    ic.commitText(text, 1);
                    sessionCommittedChars.addAndGet(text.length());
                }
                VoiceDictationOverlay.updateTranscript(ims, text);
            }
            VoiceDictationOverlay.setStatus(ims, "Текст возвращён");
        } catch (Throwable ignored) {}
    }

    public static void insertNewlineFromOverlay() {
        if (ims == null) return;
        try {
            resetAudioPhraseBuffer();
            if (!directEditorInsert) {
                String current = buildModalDisplayText();
                modalCommittedPrefix = current + "\n";
                modalCurrentPartial = "";
                VoiceDictationOverlay.updateTranscript(ims, modalCommittedPrefix);
                return;
            }
            InputConnection ic = ims.getCurrentInputConnection();
            if (ic == null) return;
            promoteActiveDirectPhrase();
            ic.finishComposingText();
            ic.commitText("\n", 1);
            sessionCommittedChars.addAndGet(1);
        } catch (Throwable ignored) {}
    }

    public static void insertPunctuationFromOverlay(String punct) {
        if (ims == null || punct == null || punct.isEmpty()) return;
        String token = punct.trim();
        if (token.isEmpty()) return;
        String suffix = token + " ";
        try {
            resetAudioPhraseBuffer();
            if (!directEditorInsert) {
                String current = buildModalDisplayText();
                while (current.endsWith(" ")) {
                    current = current.substring(0, current.length() - 1);
                }
                modalCommittedPrefix = current + suffix;
                modalCurrentPartial = "";
                VoiceDictationOverlay.updateTranscript(ims, modalCommittedPrefix);
                return;
            }
            InputConnection ic = ims.getCurrentInputConnection();
            if (ic == null) return;
            promoteActiveDirectPhrase();
            ic.beginBatchEdit();
            try {
                ic.finishComposingText();
                CharSequence before = ic.getTextBeforeCursor(2, 0);
                if (before != null && before.length() > 0 && before.charAt(before.length() - 1) == ' ') {
                    ic.deleteSurroundingText(1, 0);
                    int cur = sessionCommittedChars.get();
                    sessionCommittedChars.set(Math.max(0, cur - 1));
                }
                ic.commitText(suffix, 1);
            } finally {
                ic.endBatchEdit();
            }
            sessionCommittedChars.addAndGet(suffix.length());
        } catch (Throwable ignored) {}
    }

    public static void deleteLastWordFromOverlay() {
        if (ims == null) return;
        try {
            resetAudioPhraseBuffer();
            if (!directEditorInsert) {
                String current = buildModalDisplayText();
                if (!current.isEmpty()) {
                    int i = current.length() - 1;
                    while (i > 0 && Character.isWhitespace(current.charAt(i))) i--;
                    while (i > 0 && !Character.isWhitespace(current.charAt(i - 1))) i--;
                    String trimmed = current.substring(0, i);
                    modalCommittedPrefix = trimmed;
                    modalCurrentPartial = "";
                    VoiceDictationOverlay.updateTranscript(ims, trimmed);
                    return;
                }
            }
            InputConnection ic = ims.getCurrentInputConnection();
            if (ic == null) return;
            promoteActiveDirectPhrase();
            ic.beginBatchEdit();
            try {
                ic.finishComposingText();
                CharSequence sel = ic.getSelectedText(0);
                if (sel != null && sel.length() > 0) {
                    ic.commitText("", 1);
                    int cur = sessionCommittedChars.get();
                    sessionCommittedChars.set(Math.max(0, cur - sel.length()));
                    return;
                }
                CharSequence before = ic.getTextBeforeCursor(64, 0);
                if (before == null || before.length() == 0) return;
                String s = before.toString();
                int i = s.length() - 1;
                while (i > 0 && Character.isWhitespace(s.charAt(i))) i--;
                while (i > 0 && !Character.isWhitespace(s.charAt(i - 1))) i--;
                int count = Math.max(1, s.length() - i);
                ic.deleteSurroundingText(count, 0);
                int cur = sessionCommittedChars.get();
                sessionCommittedChars.set(Math.max(0, cur - count));
            } finally {
                ic.endBatchEdit();
            }
        } catch (Throwable ignored) {}
    }

    public static void sendEditorActionFromOverlay() {
        if (ims == null) return;
        final InputMethodService service = ims;
        try {
            String modalText = !directEditorInsert ? buildModalDisplayText().trim() : "";
            if (!directEditorInsert && modalText.isEmpty() && recording
                    && !TinyVoiceSettings.isStreamMode(service)) {
                stopDictationFromOverlay();
                return;
            }
            InputConnection ic = service.getCurrentInputConnection();
            if (ic != null) {
                if (directEditorInsert) {
                    promoteActiveDirectPhrase();
                }
                ic.finishComposingText();
                if (!modalText.isEmpty()) {
                    ic.commitText(modalText, 1);
                }
            }
            modalCommittedPrefix = "";
            modalCurrentPartial = "";
            generation++;
            stopCapture(true);
            hideModal();
            if (ic != null) {
                EditorInfo info = service.getCurrentInputEditorInfo();
                int action = info != null ? (info.imeOptions & EditorInfo.IME_MASK_ACTION) : EditorInfo.IME_ACTION_NONE;
                boolean handled = false;
                if (action == EditorInfo.IME_ACTION_SEND
                        || action == EditorInfo.IME_ACTION_SEARCH
                        || action == EditorInfo.IME_ACTION_GO
                        || action == EditorInfo.IME_ACTION_DONE
                        || action == EditorInfo.IME_ACTION_NEXT) {
                    handled = ic.performEditorAction(action);
                }
                if (!handled) {
                    ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
                    ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
                }
            }
        } catch (Throwable ignored) {}
    }

    public static String[][] getLanguageChoicesForOverlay() {
        return new String[][]{
                {TinyVoiceSettings.LANG_AUTO, "Авто", "Авто (TinyLID)"},
                {TinyVoiceSettings.LANG_RU, "RU", "Русский"},
                {TinyVoiceSettings.LANG_EN, "EN", "English"},
                {TinyVoiceSettings.LANG_UK, "UK", "Українська"},
        };
    }

    public static String getCurrentLanguageCodeForOverlay(Context ctx) {
        return ctx == null ? TinyVoiceSettings.LANG_AUTO : TinyVoiceSettings.getLanguage(ctx);
    }

    public static void setLanguageFromOverlay(String langCode) {
        if (ims == null || langCode == null || langCode.isEmpty()) return;
        TinyVoiceSettings.setLanguage(ims, langCode);
        detectedLang = "";
        if (recording) {
            if (directEditorInsert) {
                promoteActiveDirectPhrase();
            } else {
                String current = buildModalDisplayText();
                if (!current.isEmpty()) {
                    modalCommittedPrefix = current;
                    modalCurrentPartial = "";
                }
            }
            resetAudioPhraseBuffer();
        }
        VoiceDictationOverlay.refreshLiveHeader(ims);
        VoiceDictationOverlay.setStatus(ims, "Язык: " + TinyVoiceSettings.formatLangFull(langCode));
    }

    // -- Model download / delete ---------------------------------------------

    public static void startModelDownloadFromOverlay() {
        if (ims == null || TinyModelStore.isDownloading()) return;
        final InputMethodService service = ims;
        VoiceDictationOverlay.updateDownloadProgress(service, true, "подготовка…", 0);
        TinyModelStore.downloadAsync(service,
                (label, percent) -> MAIN.post(() -> {
                    if (!shown || ims != service) return;
                    VoiceDictationOverlay.updateDownloadProgress(service, true, label, percent);
                }),
                () -> MAIN.post(() -> {
                    if (!shown || ims != service) return;
                    boolean ready = TinyModelStore.isReady();
                    modelReady = ready;
                    VoiceDictationOverlay.updateDownloadProgress(
                            service, false, ready ? "Модель готова" : "Ошибка загрузки. Проверьте интернет.", ready ? 100 : 0);
                    VoiceDictationOverlay.updateSessionFlags(
                            service,
                            TinyVoiceSettings.isStreamMode(service),
                            directEditorInsert,
                            ready,
                            false);
                    if (ready && !VoiceDictationOverlay.isSettingsMode() && !VoiceDictationOverlay.isEditMode()) {
                        startRecording();
                    }
                }));
    }

    public static void redownloadModelFromOverlay() {
        if (ims == null || TinyModelStore.isDownloading()) return;
        stopCapture(true);
        TinyModelStore.deleteModel(ims);
        modelReady = false;
        startModelDownloadFromOverlay();
    }

    public static void deleteModelFromOverlay() {
        if (ims == null || TinyModelStore.isDownloading()) return;
        stopCapture(true);
        TinyModelStore.deleteModel(ims);
        modelReady = false;
        VoiceDictationOverlay.updateSessionFlags(
                ims, TinyVoiceSettings.isStreamMode(ims), directEditorInsert, false, false);
        toast(ims, "Модель удалена");
    }

    // -- Lifecycle & Yandex IME restoration ----------------------------------

    private static void hideModal() {
        recording = false;
        paused = false;
        MAIN.removeCallbacks(timerTick);
        InputMethodService service = ims;
        shown = false;
        ims = null;
        VoiceDictationOverlay.dismiss(service);
        if (service != null) {
            restoreKeyboard(service);
        }
    }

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
        capturedKeyboardHeightPx = 0;
        collectKeyboardContainers(view, minHeightPx);
    }

    private static void collectKeyboardContainers(View view, int minHeightPx) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof ViewGroup) {
            int h = view.getHeight();
            if (h >= minHeightPx) {
                keyboardContainers.add(view);
                if (h < dp(view.getContext(), 480) && h > capturedKeyboardHeightPx) {
                    capturedKeyboardHeightPx = h;
                }
            }
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectKeyboardContainers(group.getChildAt(i), minHeightPx);
            }
        }
    }

    private static String buildModalDisplayText() {
        return joinModalText(modalCommittedPrefix, modalCurrentPartial);
    }

    private static String joinModalText(String prefix, String tail) {
        String p = prefix == null ? "" : prefix;
        String t = tail == null ? "" : tail.trim();
        if (p.isEmpty()) return t;
        if (t.isEmpty()) return p;
        char last = p.charAt(p.length() - 1);
        if (Character.isWhitespace(last) || last == '(' || last == '[' || last == '"') {
            return p + t;
        }
        return p + " " + t;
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

    private static void toast(Context ctx, String msg) {
        if (ctx != null && msg != null) {
            MAIN.post(() -> {
                try {
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            });
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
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
                String recognized = text != null ? text.trim() : "";
                MAIN.post(() -> {
                    if (!shown || gen != generation || recognized.isEmpty() || ims == null) {
                        return;
                    }
                    if (directEditorInsert) {
                        syncDirectText(ims, recognized);
                        VoiceDictationOverlay.updateTranscript(ims, recognized);
                    } else {
                        modalCommittedPrefix = joinModalText(modalCommittedPrefix, recognized);
                        modalCurrentPartial = "";
                        VoiceDictationOverlay.updateTranscript(ims, modalCommittedPrefix);
                    }
                    VoiceDictationOverlay.setStatus(ims, "Распознано (тест)");
                });
            } catch (Throwable t) {
                Log.w(TAG, "Debug WAV unreadable, ignoring", t);
            }
        });
    }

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
}
