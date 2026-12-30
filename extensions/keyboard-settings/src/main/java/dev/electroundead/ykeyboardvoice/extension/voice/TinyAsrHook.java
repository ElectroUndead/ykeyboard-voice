/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.inputmethodservice.InputMethodService;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import dev.electroundead.gboardvoice.TinyAsrNative;

/**
 * Entry point patched into Yandex Keyboard: captures the running IME service
 * on every input view start, and opens a small recording panel when the
 * microphone item of the suggestion strip is tapped. Recording happens in
 * file mode (whole utterance, then transcribe), because that path is the
 * easiest to verify live; the recognized text is committed straight through
 * the current InputConnection, never through a listener that can be dropped.
 */
public final class TinyAsrHook {

    private static final String TAG = "YK-TINYASR";
    private static final int SAMPLE_RATE = 16000;
    private static final String TEST_WAV_NAME = "yk-test.wav";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<InputMethodService> serviceRef;

    private static FrameLayout panel;
    private static TextView statusView;
    private static Button recordButton;
    private static volatile boolean recording;
    private static volatile AudioRecord recorder;
    private static Thread recordThread;

    private TinyAsrHook() {
    }

    /** Called from LatinIME.onStartInputView: remember the live IME service. */
    public static void register(Object service) {
        if (service instanceof InputMethodService) {
            serviceRef = new WeakReference<>((InputMethodService) service);
        }
    }

    /** Called from the strip presenter when an item is tapped; only id 5 is ours. */
    public static void onStripTap(Object presenter) {
        MAIN.post(TinyAsrHook::showPanel);
    }

    /**
     * Called from the agentic voice gate (hh.g) when the stock voice view is about to show,
     * e.g. on a long-press of the spacebar microphone. Returning true means the stock view
     * must be skipped; our offline panel takes its place.
     */
    public static boolean onAgenticShow(Object gate) {
        MAIN.post(TinyAsrHook::showPanel);
        return true;
    }

    private static InputMethodService service() {
        WeakReference<InputMethodService> ref = serviceRef;
        return ref != null ? ref.get() : null;
    }

    private static void showPanel() {
        InputMethodService ims = service();
        if (ims == null || panel != null) {
            return;
        }
        Context context = ims;
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setBackgroundColor(Color.parseColor("#202124"));
        int pad = (int) (12 * context.getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        statusView = new TextView(context);
        statusView.setTextColor(Color.WHITE);
        statusView.setTextSize(15);
        statusView.setText("TinyASR: подготовка модели…");
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        root.addView(statusView, statusParams);

        recordButton = new Button(context);
        recordButton.setText("Запись");
        recordButton.setEnabled(false);
        recordButton.setOnClickListener(v -> {
            if (recording) {
                stopAndTranscribe();
            } else {
                startRecording();
            }
        });
        root.addView(recordButton);

        Button closeButton = new Button(context);
        closeButton.setText("Закрыть");
        closeButton.setOnClickListener(v -> hidePanel());
        root.addView(closeButton);

        panel = new FrameLayout(context);
        panel.addView(root);

        View decor = (ims.getWindow() != null && ims.getWindow().getWindow() != null)
                ? ims.getWindow().getWindow().getDecorView() : null;
        if (!(decor instanceof ViewGroup)) {
            Log.w(TAG, "No IME window decor to attach the panel to");
            panel = null;
            return;
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.BOTTOM;
        // The IME window decor extends behind the navigation bar; lift the panel above it.
        int navBar = context.getResources().getIdentifier(
                "navigation_bar_height", "dimen", "android");
        if (navBar > 0) {
            params.bottomMargin = context.getResources().getDimensionPixelSize(navBar);
        }
        ((ViewGroup) decor).addView(panel, params);

        new Thread(() -> {
            boolean ready = TinyModelStore.ensure(context);
            MAIN.post(() -> {
                if (panel == null) {
                    return;
                }
                recordButton.setEnabled(ready);
                setStatus(ready ? "TinyASR готов. Нажмите «Запись»." : "TinyASR: модель не распаковалась");
            });
            if (ready) {
                transcribeDebugWavIfPresent(context);
            }
        }, "yk-tinyasr-prepare").start();
    }

    private static void hidePanel() {
        stopRecordingThread();
        FrameLayout current = panel;
        panel = null;
        if (current != null && current.getParent() instanceof ViewGroup) {
            ((ViewGroup) current.getParent()).removeView(current);
        }
    }

    private static void setStatus(String text) {
        if (statusView != null) {
            statusView.setText(text);
        }
    }

    @SuppressLint("MissingPermission")
    private static void startRecording() {
        InputMethodService ims = service();
        if (ims == null) {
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
            setStatus("TinyASR: микрофон недоступен");
            Log.w(TAG, "AudioRecord not initialized");
            return;
        }
        recorder = audioRecord;
        recording = true;
        recordButton.setText("Стоп");
        setStatus("Слушаю… нажмите «Стоп»");
        List<Float> samples = new ArrayList<>();
        recordThread = new Thread(() -> {
            short[] chunk = new short[1600];
            audioRecord.startRecording();
            while (recording) {
                int read = audioRecord.read(chunk, 0, chunk.length);
                if (read > 0) {
                    synchronized (samples) {
                        for (int i = 0; i < read; i++) {
                            samples.add(chunk[i] / 32768f);
                        }
                    }
                }
            }
            audioRecord.stop();
            audioRecord.release();
            recorder = null;
            float[] pcm;
            synchronized (samples) {
                pcm = new float[samples.size()];
                for (int i = 0; i < pcm.length; i++) {
                    pcm[i] = samples.get(i);
                }
            }
            transcribeAndCommit(pcm, "mic");
        }, "yk-tinyasr-record");
        recordThread.start();
    }

    private static void stopAndTranscribe() {
        recording = false;
        if (recordButton != null) {
            recordButton.setText("Запись");
        }
        setStatus("Распознаю…");
    }

    private static void stopRecordingThread() {
        recording = false;
        Thread thread = recordThread;
        recordThread = null;
        if (thread != null) {
            try {
                thread.join(2500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void transcribeDebugWavIfPresent(Context context) {
        // App-specific external dir first: readable without any permission (scoped storage
        // blocks direct reads from shared Download). The Download location stays as fallback.
        File wav = null;
        File extFiles = context.getExternalFilesDir(null);
        if (extFiles != null) {
            File candidate = new File(extFiles, TEST_WAV_NAME);
            if (candidate.isFile()) {
                wav = candidate;
            }
        }
        if (wav == null) {
            File downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File candidate = new File(downloadDir, TEST_WAV_NAME);
            if (candidate.isFile()) {
                wav = candidate;
            }
        }
        if (wav == null) {
            return;
        }
        try {
            float[] pcm = readWav(wav);
            Log.i(TAG, "Debug WAV found: " + wav.getAbsolutePath() + ", samples=" + pcm.length);
            transcribeAndCommit(pcm, "test-wav");
        } catch (Exception e) {
            Log.e(TAG, "Debug WAV failed", e);
            MAIN.post(() -> setStatus("TinyASR: тестовый WAV не прочитался"));
        }
    }

    private static void transcribeAndCommit(float[] pcm, String source) {
        new Thread(() -> {
            String text;
            try {
                text = TinyAsrNative.transcribeFile(
                        TinyModelStore.modelFile(), TinyModelStore.vadFile(), pcm, "ru", 4);
            } catch (Throwable t) {
                Log.e(TAG, "transcribeFile crashed for " + source, t);
                text = null;
            }
            Log.i(TAG, "Result (" + source + "): " + text);
            String recognized = text != null ? text.strip() : "";
            MAIN.post(() -> {
                if (panel == null) {
                    return;
                }
                if (recognized.isEmpty()) {
                    setStatus("TinyASR: ничего не распозналось");
                    return;
                }
                boolean committed = commit(recognized);
                setStatus(committed ? "Вставлено: " + recognized : "Некуда вставлять текст");
            });
        }, "yk-tinyasr-transcribe").start();
    }

    private static boolean commit(String text) {
        InputMethodService ims = service();
        if (ims == null) {
            return false;
        }
        InputConnection ic = ims.getCurrentInputConnection();
        if (ic == null) {
            return false;
        }
        return ic.commitText(text, 1);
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
        if (bytes.length < 44 || bytes[0] != 'R' || bytes[1] != 'I' || bytes[2] != 'F' || bytes[3] != 'F') {
            throw new IllegalArgumentException("Not a WAV file");
        }
        int dataOffset = -1;
        int dataLength = 0;
        for (int i = 12; i + 8 <= bytes.length; ) {
            // Each chunk: 4-byte id + little-endian size + payload (padded to even size).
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
        int samples = dataLength / 2;
        float[] pcm = new float[samples];
        ByteBuffer data = ByteBuffer.wrap(bytes, dataOffset, dataLength).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            pcm[i] = data.getShort(i * 2) / 32768f;
        }
        return pcm;
    }
}
