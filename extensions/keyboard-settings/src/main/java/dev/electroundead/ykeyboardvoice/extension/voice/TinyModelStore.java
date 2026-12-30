/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;

/**
 * Unpacks the bundled TinyASR assets (Russian-English-Ukrainian INT4 model by
 * alesha-pro, Apache-2.0, plus stock Silero VAD and TinyLID) from the APK into
 * the app's private files dir. The patched keyboard has no INTERNET permission
 * by design, so the model ships inside the APK instead of being downloaded.
 */
public final class TinyModelStore {

    static final long MIN_MODEL_BYTES = 10_000_000L;
    static final long MIN_VAD_BYTES = 500_000L;
    static final long MIN_LID_BYTES = 500_000L;

    private static final String[] ASSETS = {
            "en-ru-uk.tzf.gz",
            "silero_vad.onnx.gz",
            "tinylid.bin.gz",
    };

    private static volatile File modelFile;
    private static volatile File vadFile;
    private static volatile File lidFile;

    private TinyModelStore() {
    }

    public static File modelFile() {
        return modelFile;
    }

    public static File vadFile() {
        return vadFile;
    }

    public static File lidFile() {
        return lidFile;
    }

    /**
     * Unpacks every bundled asset that is missing or truncated (previous run
     * killed mid-copy). Safe to call repeatedly; returns true when the model
     * and VAD are ready to use.
     */
    public static synchronized boolean ensure(Context context) {
        try {
            File dir = new File(context.getFilesDir(), "tinyasr");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                return false;
            }
            File model = new File(dir, "en-ru-uk.tzf");
            File vad = new File(dir, "silero_vad.onnx");
            File lid = new File(dir, "tinylid.bin");
            if (!usable(model, MIN_MODEL_BYTES)) {
                unpack(context, ASSETS[0], model);
            }
            if (!usable(vad, MIN_VAD_BYTES)) {
                unpack(context, ASSETS[1], vad);
            }
            if (!usable(lid, MIN_LID_BYTES)) {
                unpack(context, ASSETS[2], lid);
            }
            modelFile = model;
            vadFile = vad;
            lidFile = lid;
            return usable(model, MIN_MODEL_BYTES)
                    && usable(vad, MIN_VAD_BYTES);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean usable(File file, long minBytes) {
        return file.isFile() && file.length() >= minBytes;
    }

    private static void unpack(Context context, String assetName, File target) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (InputStream in = new GZIPInputStream(context.getAssets().open("tinyasr/" + assetName));
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        if (!tmp.renameTo(target)) {
            // renameTo can fail across filesystems; fall back to a plain copy.
            try (InputStream in = new java.io.FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        //noinspection ResultOfMethodCallIgnored
        target.setReadable(true, false);
    }
}
