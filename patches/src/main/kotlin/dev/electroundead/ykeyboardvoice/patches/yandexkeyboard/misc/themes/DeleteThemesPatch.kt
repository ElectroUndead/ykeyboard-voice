/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.themes

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardSettingsPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.fieldReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.instructionsList
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.methodReference
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardDeleteThemes")

private const val DELETE_THEMES =
    "Ldev/electroundead/ykeyboardvoice/extension/yandexkeyboard/settings/DeleteThemes;"
private const val DELETE_CLICK =
    "Ldev/electroundead/ykeyboardvoice/extension/yandexkeyboard/settings/DeleteThemes\$Click;"
private const val STRING_TYPE = "Ljava/lang/String;"

/**
 * Confirmation host activity: Passport's biometric stub, which only finishes. It is declared
 * in the stock manifest with a transparent theme and runs in the `:passport` process, apart
 * from the keyboard's main process. An activity added by a patch would not open on a root
 * install, where the patched APK is mounted over the stock one and the system keeps the stock
 * manifest. Keep in sync with `DeleteThemes.HOST_ACTIVITY` in the extension.
 */
private const val HOST_ACTIVITY = "Lcom/yandex/passport/internal/ui/sloth/ebs/StubBiometricActivity;"

/**
 * The host's onCreate is `super.onCreate(bundle); finish();`. Right after the super call it
 * hands control to the extension's `DeleteThemes.onCreate`, which shows the confirmation when
 * the delete button opened it and finishes the activity otherwise.
 */
private fun hookHostActivity() {
    val onCreate = mutableClassDefBy(HOST_ACTIVITY).methods.singleOrNull {
        it.name == "onCreate" && it.parameterTypes.map(Any::toString) == listOf("Landroid/os/Bundle;")
    } ?: throw PatchException("$HOST_ACTIVITY has no onCreate(Bundle)")
    val shape = onCreate.instructionsList().map { insn ->
        insn.opcode to insn.methodReference()?.name
    }
    if (shape != listOf(
            Opcode.INVOKE_SUPER to "onCreate",
            Opcode.INVOKE_VIRTUAL to "finish",
            Opcode.RETURN_VOID to null,
        )
    ) {
        throw PatchException("$HOST_ACTIVITY onCreate is no longer super.onCreate() + finish(): $shape")
    }
    onCreate.addInstructions(
        1,
        """
            invoke-static {p0}, $DELETE_THEMES->onCreate(Landroid/app/Activity;)V
            return-void
        """,
    )
}

/**
 * The themes screen starts with a row of two buttons, «Новая тема» and «Фото на фон». Add a
 * third one, «Удалить темы», which opens a confirmation and removes the downloaded themes and
 * their pictures (see the extension's DeleteThemes). Custom themes can already be deleted in
 * the theme editor; this covers the downloaded/bundled ones.
 */
val deleteKeyboardThemesPatch = patch(
    name = "Удаление тем",
    description = "Добавляет кнопку «Удалить темы» на экран тем: удаляет скачанные темы и их картинки.",
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Кастомизация")
    // Provides the keyboard-settings extension hosting DeleteThemes.
    dependsOn(keyboardSettingsPatch)

    execute {
        hookHostActivity()

        val photoButtonTitle = resourceId(ResourceType.STRING, "kb_theme_editor_image_background_button_text").toInt()
        val trashIcon = resourceId(ResourceType.DRAWABLE, "kb_speechrecognizer_agent_v3_trash_icon").toInt()

        // The button row composable: static, (onNew, onPhoto, onBanner, composer, changed)V,
        // the only five-parameter static void method referencing the photo button title id.
        var row: Method? = null
        classDefForEach { classDef ->
            classDef.methods.firstOrNull { m ->
                m.parameterTypes.size == 5 && m.returnType == "V" &&
                    m.parameterTypes[0] == m.parameterTypes[1] && m.parameterTypes[1] == m.parameterTypes[2] &&
                    m.parameterTypes[4].toString() == "I" &&
                    m.instructionsList().any { (it as? NarrowLiteralInstruction)?.narrowLiteral == photoButtonTitle }
            }?.let { row = it }
        }
        val method = row ?: throw PatchException("Theme buttons row was not found")
        val mutable = mutableClassDefBy(method.definingClass).methods.single { it.name == method.name && it.parameterTypes == method.parameterTypes }
        val instructions = mutable.instructionsList()

        // The shared button composable both buttons call: (modifier, title, description, icon,
        // long color, onClick, composer, flags)V, invoked through the range form.
        val buttonCalls = instructions.withIndex().filter { (_, insn) ->
            insn.opcode == Opcode.INVOKE_STATIC_RANGE && insn.methodReference()?.parameterTypes?.map(Any::toString)?.let {
                it.size == 8 && it[1] == STRING_TYPE && it[2] == STRING_TYPE && it[4] == "J" && it[7] == "I"
            } == true
        }
        if (buttonCalls.size != 2) throw PatchException("Expected two theme buttons, found ${buttonCalls.size}")
        val (firstIndex, firstCall) = buttonCalls[0]
        val secondIndex = buttonCalls[1].index
        val button = firstCall.methodReference()!!
        val modifierType = button.parameterTypes[0].toString()
        val clickType = button.parameterTypes[5].toString()
        val composerType = button.parameterTypes[6].toString()
        val iconType = button.parameterTypes[3].toString()

        // Layout helpers used between the two buttons, captured from the code in between so
        // the inserted third button matches the row's own spacing/weighting.
        val between = instructions.subList(firstIndex + 1, secondIndex)
        fun ref(predicate: (MethodReference) -> Boolean) = between.mapNotNull { it.methodReference() }.firstOrNull(predicate)
        fun sig(m: MethodReference) = m.parameterTypes.map(Any::toString) to m.returnType
        val spacerSize = ref { sig(it) == (listOf(modifierType, "F") to modifierType) }
            ?: throw PatchException("Spacer size modifier was not found")
        val spacer = ref { sig(it) == (listOf(composerType, modifierType) to "V") }
            ?: throw PatchException("Spacer was not found")
        val weight = ref { sig(it) == (listOf(modifierType, "F", "Z") to modifierType) }
            ?: throw PatchException("Row weight modifier was not found")
        val weightIndex = between.indexOfFirst { it.methodReference() == weight }
        val fillHeight = between.drop(weightIndex + 1).mapNotNull { it.methodReference() }
            .firstOrNull { sig(it) == (listOf(modifierType, "F") to modifierType) }
            ?: throw PatchException("Button height modifier was not found")
        val iconPainter = ref { sig(it) == (listOf("I", "I", composerType) to iconType) }
            ?: throw PatchException("Icon painter was not found")
        // The row scope instance the weight modifier is invoked on.
        val scopeField = instructions.mapNotNull { it.fieldReference() }
            .firstOrNull { it.type == weight.definingClass && it.definingClass == weight.definingClass }
            ?: throw PatchException("Row scope was not found")
        // Registers still live after the second button: the empty modifier (the spacer-size
        // call's source register) and the composer (last range argument of the button call).
        val spacerCall = between.first { it.methodReference() == spacerSize } as FiveRegisterInstruction
        val emptyModifierRegister = spacerCall.registerC
        val composerRegister = (firstCall as RegisterRangeInstruction).startRegister + 7

        mutableClassDefBy(DELETE_CLICK).interfaces.apply { if (clickType !in this) add(clickType) }

        // Insert spacer + third button right after the second button, before the row closes.
        // Free registers there: v0-v3, v6, v8 (colour pair v4:v5, modifier and composer live).
        mutable.addInstructions(
            secondIndex + 1,
            """
                const/high16 v0, 0x41000000
                invoke-static {v$emptyModifierRegister, v0}, ${spacerSize.definingClass}->${spacerSize.name}($modifierType F)$modifierType
                move-result-object v1
                invoke-static {v$composerRegister, v1}, ${spacer.definingClass}->${spacer.name}($composerType$modifierType)V
                sget-object v0, ${scopeField.definingClass}->${scopeField.name}:${scopeField.type}
                const/4 v1, 0x1
                const/high16 v8, 0x3f800000
                invoke-virtual {v0, v$emptyModifierRegister, v8, v1}, ${weight.definingClass}->${weight.name}($modifierType F Z)$modifierType
                move-result-object v2
                invoke-static {v2, v8}, ${fillHeight.definingClass}->${fillHeight.name}($modifierType F)$modifierType
                move-result-object v0
                const-string/jumbo v1, "Убрать\nтемы"
                const-string/jumbo v2, "Удалить темы"
                const v3, $trashIcon
                const/4 v6, 0x0
                invoke-static {v3, v6, v$composerRegister}, ${iconPainter.definingClass}->${iconPainter.name}(II$composerType)$iconType
                move-result-object v3
                invoke-static {}, $DELETE_THEMES->click()Ljava/lang/Object;
                move-result-object v6
                check-cast v6, $clickType
                const/16 v8, 0x1000
                invoke-static/range {v0 .. v8}, ${button.definingClass}->${button.name}($modifierType$STRING_TYPE$STRING_TYPE${iconType}J$clickType$composerType I)V
            """.replace("$modifierType F", "${modifierType}F").replace("F Z)", "FZ)").replace("$composerType I)", "${composerType}I)"),
        )
        logger.info("Added «Удалить темы» to ${method.definingClass}->${method.name}")
    }
}
