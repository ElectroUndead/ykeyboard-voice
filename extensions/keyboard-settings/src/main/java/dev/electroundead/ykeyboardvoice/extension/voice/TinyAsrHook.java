/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;

/**
 * Entry point patched into Yandex Keyboard: captures the running IME service
 * on every input view start, and opens the TinyASR dictation modal when the
 * microphone item of the suggestion strip is tapped or when the stock agentic
 * voice gate is about to show its view (long-press on the spacebar mic).
 */
public final class TinyAsrHook {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<InputMethodService> serviceRef;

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
        MAIN.post(TinyAsrHook::showModal);
    }

    /**
     * Called from the agentic voice gate (hh.g) when the stock voice view is about to show,
     * e.g. on a long-press of the spacebar microphone. Returning true means the stock view
     * must be skipped; our offline modal takes its place.
     */
    public static boolean onAgenticShow(Object gate) {
        MAIN.post(TinyAsrHook::showModal);
        return true;
    }

    private static void showModal() {
        WeakReference<InputMethodService> ref = serviceRef;
        InputMethodService service = ref != null ? ref.get() : null;
        if (service != null) {
            TinyDictationModal.show(service);
        }
    }
}
