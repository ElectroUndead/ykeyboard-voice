/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.voice

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11n
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22t
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.builder.Label
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import org.w3c.dom.Element

/** Register holding p0 (`this`) of an instance method: params sit right below the top registers. */
private fun MutableMethod.thisRegister(): Int {
    val paramWords = parameterTypes.sumOf { if (it == "J" || it == "D") 2 else 1 }
    return implementation!!.registerCount - paramWords - 1
}

private fun hookReference(name: String) =
    ImmutableMethodReference(HOOK_TYPE, name, listOf("Ljava/lang/Object;"), "V")

private fun hookBooleanReference(name: String) =
    ImmutableMethodReference(HOOK_TYPE, name, listOf("Ljava/lang/Object;"), "Z")

/** Label constructors are package-private in dexlib2, so create the branch target via reflection. */
private fun newLabel(): Label =
    Label::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()

private fun Element.childElements(name: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == name }

private fun Element.setAndroidAttribute(name: String, value: String) {
    setAttribute("android:$name", value)
}

private const val HOOK_TYPE = "Ldev/electroundead/ykeyboardvoice/extension/voice/TinyAsrHook;"

/**
 * Ships the TinyASR native library and the bundled offline model (alesha-pro/TinyASR-RU-IT,
 * INT4, Apache-2.0) into the APK. The keyboard has no INTERNET permission after the privacy
 * patches, so the model cannot be downloaded at runtime and travels inside the APK instead.
 */
private val tinyAsrResourcesPatch = resourcePatch(
    name = "Диктовка TinyASR: ресурсы",
    description = "Встраивает офлайн-модель TinyASR (русский + IT) и нативную библиотеку распознавания.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Голос")

    finalize {
        val cl = TinyAsrDictationPatchMarker::class.java.classLoader
        fun resourceBytes(path: String): ByteArray =
            cl.getResourceAsStream(path)?.use { it.readBytes() }
                ?: throw PatchException("TinyASR resource $path not found in the patch bundle")

        this["lib/arm64-v8a/libgboard_tinyasr.so"]
            .writeBytes(resourceBytes("voice/lib/arm64-v8a/libgboard_tinyasr.so"))
        for (name in listOf("en-ru-uk.tzf.gz", "silero_vad.onnx.gz", "tinylid.bin.gz")) {
            this["assets/tinyasr/$name"].writeBytes(resourceBytes("voice/assets/tinyasr/$name"))
        }
        document("AndroidManifest.xml").use { document ->
            val application = document.documentElement.childElements("application").firstOrNull()
                ?: throw PatchException("application element was not found in AndroidManifest.xml")
            application.setAndroidAttribute("extractNativeLibs", "true")
        }
    }
}

/** Anchor class so the patch classloader can resolve the bundled resources above. */
private object TinyAsrDictationPatchMarker

/**
 * Routes the microphone button of the suggest strip to the offline TinyASR panel instead of
 * the stock cloud voice input. The logger registers itself with the IME service on every
 * input view start, so recognized text can be committed straight into the focused field.
 *
 * Do not combine with "Отключить голосовой ввод": that patch hides the microphone button,
 * drops RECORD_AUDIO and would cut this feature off.
 */
val tinyAsrDictationPatch = patch(
    name = "Диктовка TinyASR (офлайн, RU-IT)",
    description = "Офлайн-диктовка русской речи моделью TinyASR (RU-IT) вместо облачного голосового ввода. " +
        "Кнопка микрофона в полосе подсказок открывает панель записи; текст вставляется в поле ввода. " +
        "Несовместим с патчем «Отключить голосовой ввод».",
    default = false,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Голос")

    dependsOn(tinyAsrResourcesPatch)
    extendWith("extensions/keyboard-settings.mpe")

    execute {
        // Pull the extension class into the dex context first, otherwise the inline
        // smali compiler cannot resolve the hook references below.
        mutableClassDefBy(HOOK_TYPE)

        // Remember the IME service (and with it the current InputConnection) for text commits.
        val ime = mutableClassDefBy("Lox0;")
        val onStart = ime.methods.singleOrNull {
            it.name == "onStartInputView" && it.parameterTypes.size == 2
        } ?: throw PatchException("LatinIME.onStartInputView was not found")
        // onStartInputView is a huge method: p0 sits at v40 while its outsSize is only 14, so a
        // ranged invoke straight from p0 fails verification. Copy p0 into v0 first (move-object
        // is not subject to outsSize) and invoke from the low register.
        onStart.addInstructions(
            0,
            listOf(
                BuilderInstruction22x(Opcode.MOVE_OBJECT_FROM16, 0, onStart.thisRegister()),
                BuilderInstruction3rc(
                    Opcode.INVOKE_STATIC_RANGE,
                    0,
                    1,
                    hookReference("register"),
                ),
            ),
        )

        // Strip item 5 is the microphone. Intercept it in the strip presenter and open the
        // offline panel instead of the stock voice input flow.
        val presenter = mutableClassDefBy("Lhtc;")
        val onStripItem = presenter.methods.singleOrNull {
            it.name == "G0" && it.parameterTypes == listOf("I")
        } ?: throw PatchException("Suggest strip presenter G0(I) was not found")
        val thisReg = onStripItem.thisRegister()
        val itemReg = thisReg + 1
        val freeReg = thisReg - 1
        if (freeReg < 0) {
            throw PatchException("Suggest strip presenter G0(I) has no free register for the item check")
        }
        // Insert the check and the hook call with a dummy branch target first; afterwards the
        // branch is repointed at a real label bound to the original first instruction (now at
        // index 4), mirroring how the patcher itself resolves external labels.
        onStripItem.addInstructions(
            0,
            listOf(
                BuilderInstruction11n(Opcode.CONST_4, freeReg, 5),
                BuilderInstruction22t(Opcode.IF_NE, itemReg, freeReg, newLabel()),
                BuilderInstruction3rc(
                    Opcode.INVOKE_STATIC_RANGE,
                    thisReg,
                    1,
                    hookReference("onStripTap"),
                ),
                BuilderInstruction10x(Opcode.RETURN_VOID),
            ),
        )
        val original = onStripItem.implementation!!.newLabelForIndex(4)
        onStripItem.replaceInstruction(
            1,
            BuilderInstruction22t(Opcode.IF_NE, itemReg, freeReg, original),
        )

        // The spacebar microphone does not go through the strip presenter: a long-press opens
        // the stock agentic voice view through the hh.g gate. Intercept that gate: hh.g is
        // registers=13, ins=2 (p0=this=v11, p1=vac=v12), so v10 is a free local scratch
        // register, and its outsSize of 3 covers our single-register ranged invoke.
        val gate = mutableClassDefBy("Lhh;")
        val onShow = gate.methods.singleOrNull {
            it.name == "g" && it.parameterTypes == listOf("Lvac;")
        } ?: throw PatchException("Agentic voice gate hh.g(Lvac;) was not found")
        val showThis = onShow.thisRegister()
        val tempReg = showThis - 1
        if (tempReg < 0) {
            throw PatchException("Agentic voice gate hh.g has no free register for the result check")
        }
        onShow.addInstructions(
            0,
            listOf(
                BuilderInstruction3rc(
                    Opcode.INVOKE_STATIC_RANGE,
                    showThis,
                    1,
                    hookBooleanReference("onAgenticShow"),
                ),
                BuilderInstruction11x(Opcode.MOVE_RESULT, tempReg),
                // Handled (result != 0): fall through and return true. Unhandled: jump back
                // into the original gate body.
                BuilderInstruction21t(Opcode.IF_EQZ, tempReg, newLabel()),
                BuilderInstruction11n(Opcode.CONST_4, tempReg, 1),
                BuilderInstruction11x(Opcode.RETURN, tempReg),
            ),
        )
        val originalShow = onShow.implementation!!.newLabelForIndex(5)
        onShow.replaceInstruction(
            2,
            BuilderInstruction21t(Opcode.IF_EQZ, tempReg, originalShow),
        )
    }
}
