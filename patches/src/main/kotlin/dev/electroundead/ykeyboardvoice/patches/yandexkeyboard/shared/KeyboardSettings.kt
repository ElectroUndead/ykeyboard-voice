/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.instructionsList
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.methodReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.parameterRegisterCount
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.stringValue
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardSettings")

private const val DISABLED_SETTINGS =
    "Ldev/electroundead/ykeyboardvoice/extension/yandexkeyboard/settings/DisabledSettings;"
private const val DISABLED_CALLBACK =
    "Ldev/electroundead/ykeyboardvoice/extension/yandexkeyboard/settings/DisabledSettings\$Callback;"
private const val FADE_HELPER = "ykeyboardFadeIfDisabled"

/** Alpha bits of the keyboard's own faded rows (0.48f), reused for disabled settings rows. */
private const val FADED_ALPHA_BITS = "0x3ef5c28f"

private val fadedTitles = linkedSetOf<String>()
private val blockedRoutes = linkedSetOf<String>()

/**
 * Mark settings entries of a feature that another patch turned off.
 *
 * Rows whose title resource name is in [titles] are drawn faded, lose their summary and only
 * show a toast when tapped; screens for [routes] refuse to open. Call from the `execute`
 * block of a patch that `dependsOn(keyboardSettingsPatch)`; the hooks are installed once,
 * in the finalize phase, after every patch has registered its entries.
 */
internal fun disableSettings(titles: Set<String> = emptySet(), routes: Set<String> = emptySet()) {
    fadedTitles += titles
    blockedRoutes += routes
}

internal val keyboardSettingsPatch = patch {
    extendWith("extensions/keyboard-settings.mpe")

    execute {
        fadedTitles.clear()
        blockedRoutes.clear()
    }

    finalize {
        if (fadedTitles.isEmpty() && blockedRoutes.isEmpty()) return@finalize

        writeNameTable("titleNames", fadedTitles)
        writeNameTable("routeNames", blockedRoutes)

        val switchRow = locateSwitchRow()
        val linkRow = locateLinkRow()
        val alphaHelper = locateAlphaHelper()

        // The extension's toast callback implements both the switch-change and the click
        // callback shapes, so register it under whichever interfaces the rows use.
        val switchCallbackType = switchRow.parameterTypes[3].toString()
        val clickCallbackType = linkRow.parameterTypes[4].toString()
        val listCallbackType = locateListRow().parameterTypes[3].toString()
        mutableClassDefBy(DISABLED_CALLBACK).interfaces.apply {
            for (callbackType in listOf(switchCallbackType, clickCallbackType, listCallbackType)) {
                if (callbackType !in this) add(callbackType)
            }
        }

        fadeRow(switchRow, title = 0, summary = 1, callback = 3, callbackType = switchCallbackType, alpha = alphaHelper)
        fadeRow(linkRow, title = 5, summary = 8, callback = 6, callbackType = clickCallbackType, alpha = alphaHelper)
        fadeListRow(locateListRow(), alphaHelper)
        if (blockedRoutes.isNotEmpty()) guardNavigation()

        logger.info("Disabled settings: titles $fadedTitles, routes $blockedRoutes")
    }
}

/** Fill a comma-separated name table in the extension by replacing its empty-string placeholder. */
private fun writeNameTable(methodName: String, names: Set<String>) {
    val method = mutableClassDefBy(DISABLED_SETTINGS).methods.single { it.name == methodName }
    val index = method.instructionsList().indexOfFirst { it.stringValue() == "" }
    if (index < 0) throw PatchException("DisabledSettings.$methodName has no placeholder")
    val register = (method.implementation!!.instructions.elementAt(index) as OneRegisterInstruction).registerA
    method.replaceInstruction(index, "const-string/jumbo v$register, \"${names.joinToString(",")}\"")
}

/**
 * Hook a two-callback settings row composable at its entry: remember whether the row belongs
 * to a disabled feature, and if so drop the summary and swap the callback for the toast one.
 * The row's root modifier is faded separately, right after the row builds it — that is the
 * first static call returning the modifier type, immediately consumed by a move-result.
 * Parameters are addressed by register slot (`pN`); v0/v1 are free at the entry point.
 */
private fun fadeRow(
    method: Method,
    title: Int,
    summary: Int,
    callback: Int,
    callbackType: String,
    alpha: Method,
) {
    val owner = mutableClassDefBy(method.definingClass)
    val mutable = owner.methods.single { it.name == method.name && it.parameterTypes == method.parameterTypes }
    requireScratchRegisters(mutable, 2)

    val typeAfterCallback = method.parameterTypes[method.parameterTypes.indexOfFirst { it.toString() == callbackType } + 1].toString()
    ensureFadeHelper(owner, typeAfterCallback, alpha)

    val instructions = mutable.instructionsList()
    val rootIndex = instructions.indexOfFirst { insn ->
        insn.opcode == Opcode.INVOKE_STATIC && insn.methodReference()?.let {
            it.returnType == typeAfterCallback && it.parameterTypes.map(Any::toString) == listOf(typeAfterCallback)
        } == true && instructions.getOrNull(instructions.indexOf(insn) + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
    }
    if (rootIndex < 0) throw PatchException("Root modifier of ${method.definingClass}->${method.name} was not found")
    val resultRegister = (instructions[rootIndex + 1] as OneRegisterInstruction).registerA
    mutable.addInstructions(
        rootIndex + 2,
        """
            invoke-static/range {v$resultRegister .. v$resultRegister}, ${owner.type}->$FADE_HELPER($typeAfterCallback)$typeAfterCallback
            move-result-object v$resultRegister
        """,
    )

    mutable.addInstructions(
        0,
        """
            move-object/from16 v0, p$title
            invoke-static {v0}, $DISABLED_SETTINGS->isDisabledTitle($STRING)Z
            move-result v0
            sput-boolean v0, $DISABLED_SETTINGS->lastDisabled:Z
            if-eqz v0, :keep
            const/4 v0, 0x0
            move-object/from16 p$summary, v0
            invoke-static {}, $DISABLED_SETTINGS->callback()Ljava/lang/Object;
            move-result-object v0
            check-cast v0, $callbackType
            move-object/from16 p$callback, v0
            :keep
            nop
        """,
    )
}

/** Add the static fade helper to a row owner class once: apply the alpha when the current row is disabled. */
private fun ensureFadeHelper(owner: MutableClass, modifierType: String, alpha: Method) {
    if (owner.methods.any { it.name == FADE_HELPER }) return
    val fade = ImmutableMethod(
        owner.type,
        FADE_HELPER,
        listOf(ImmutableMethodParameter(modifierType, null, null)),
        modifierType,
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(2),
    ).toMutable()
    // p0 is register v1 in a two-register implementation.
    fade.addInstructions(
        0,
        """
            sget-boolean v0, $DISABLED_SETTINGS->lastDisabled:Z
            if-eqz v0, :plain
            const v0, $FADED_ALPHA_BITS
            invoke-static {p0, v0}, ${alpha.definingClass}->${alpha.name}(${alpha.parameterTypes[0]}F)${alpha.returnType}
            move-result-object p0
            :plain
            return-object p0
        """,
    )
    owner.methods.add(fade)
}

/**
 * List row with a choice dialog: (title, options, selected, onSelect, modifier, showValue,
 * summary, composer, changed, default). Disabled rows hide the selected value, only toast on
 * selection, and fade the modifier forwarded to the inner row call.
 */
private fun fadeListRow(method: Method, alpha: Method) {
    val owner = mutableClassDefBy(method.definingClass)
    val mutable = owner.methods.single { it.name == method.name && it.parameterTypes == method.parameterTypes }
    requireScratchRegisters(mutable, 2)
    val callbackType = method.parameterTypes[3].toString()
    val modifierType = method.parameterTypes[4].toString()
    ensureFadeHelper(owner, modifierType, alpha)

    val instructions = mutable.instructionsList()
    val innerIndex = instructions.indexOfFirst { insn ->
        insn.opcode == Opcode.INVOKE_STATIC_RANGE && insn.methodReference()?.let {
            it.definingClass == owner.type && it.parameterTypes.size > 4 &&
                it.parameterTypes[0].toString() == STRING && it.parameterTypes[4].toString() == modifierType
        } == true
    }
    if (innerIndex < 0) throw PatchException("Inner list row call was not found")
    val modifierRegister = (instructions[innerIndex] as RegisterRangeInstruction).startRegister + 4
    mutable.addInstructions(
        innerIndex,
        """
            invoke-static/range {v$modifierRegister .. v$modifierRegister}, ${owner.type}->$FADE_HELPER($modifierType)$modifierType
            move-result-object v$modifierRegister
        """,
    )

    mutable.addInstructions(
        0,
        """
            move-object/from16 v0, p0
            invoke-static {v0}, $DISABLED_SETTINGS->isDisabledTitle($STRING)Z
            move-result v0
            sput-boolean v0, $DISABLED_SETTINGS->lastDisabled:Z
            if-eqz v0, :keep
            const/4 v0, 0x0
            move/from16 p5, v0
            move/from16 v1, p9
            and-int/lit16 v1, v1, -0x21
            move/from16 p9, v1
            invoke-static {}, $DISABLED_SETTINGS->callback()Ljava/lang/Object;
            move-result-object v0
            check-cast v0, $callbackType
            move-object/from16 p3, v0
            :keep
            nop
        """,
    )
}

/** List row signature: (String, List, int, callback, modifier, boolean, String, composer, int, int), static. */
private fun locateListRow(): Method = uniqueStatic("list row") { m ->
    m.parameterTypes.map(Any::toString).let {
        it.size == 10 && it[0] == STRING && it[1] == "Ljava/util/List;" && it[2] == "I" && it[5] == "Z" &&
            it[6] == STRING && it[8] == "I" && it[9] == "I"
    }
}

/** Switch row signature: (String, String, boolean, callback, modifier, composer, int, int), static. */
private fun locateSwitchRow(): Method = uniqueStatic("switch row") { m ->
    m.parameterTypes.map(Any::toString).let {
        it.size == 8 && it[0] == STRING && it[1] == STRING && it[2] == "Z" && it[6] == "I" && it[7] == "I" &&
            it[3].startsWith("L") && it[4].startsWith("L") && it[5].startsWith("L") && !it[3].startsWith("Ljava")
    }
}

/** Link/action row signature: (icon, long, long, String, callback, modifier, String, Float, callback, composer, int, int). */
private fun locateLinkRow(): Method = uniqueStatic("navigation row") { m ->
    m.parameterTypes.map(Any::toString).let {
        it.size == 12 && it[1] == "J" && it[2] == "J" && it[3] == STRING && it[6] == STRING &&
            it[7] == "Ljava/lang/Float;" && it[10] == "I" && it[11] == "I"
    }
}

/**
 * The modifier-alpha helper: (modifier, float) returning the same type. Identified by its body —
 * it returns the modifier unchanged for alpha 1.0 and otherwise builds a graphics layer through
 * an eight-argument static call ending in an int.
 */
private fun locateAlphaHelper(): Method = uniqueStatic("alpha modifier") { m ->
    val types = m.parameterTypes.map(Any::toString)
    types.size == 2 && types[1] == "F" && types[0] == m.returnType && !m.returnType.startsWith("Ljava") &&
        m.instructionsList().let { list ->
            list.firstOrNull()?.let { it.opcode == Opcode.CONST_HIGH16 && (it as? NarrowLiteralInstruction)?.narrowLiteral == 0x3f800000 } == true &&
                list.any { insn ->
                    insn.opcode == Opcode.INVOKE_STATIC_RANGE && insn.methodReference()?.parameterTypes?.map(Any::toString) ==
                        listOf(types[0], "F", "F", "F", "F", "F", insn.methodReference()!!.parameterTypes[6].toString(), "I")
                }
        }
}

/**
 * The navigation helper that opens settings screens: a static (controller, route, options, flags)
 * method in a class that builds the deep-link URI prefix. Blocked routes only show the toast.
 */
private fun guardNavigation() {
    var navigation: Method? = null
    classDefForEach { classDef ->
        if (classDef.methods.none { m -> m.instructionsList().any { it.stringValue() == "android-app://androidx.navigation/" } }) {
            return@classDefForEach
        }
        classDef.methods.firstOrNull { m ->
            AccessFlags.STATIC.isSet(m.accessFlags) && m.returnType == "V" &&
                m.parameterTypes.map(Any::toString).let {
                    it.size == 4 && it[0] == classDef.type && it[1] == STRING && it[3] == "I"
                }
        }?.let { navigation = it }
    }
    val method = navigation ?: throw PatchException("Navigation helper was not found")
    val mutable = mutableClassDefBy(method.definingClass).methods.single { it.name == method.name && it.parameterTypes == method.parameterTypes }
    requireScratchRegisters(mutable, 1)
    mutable.addInstructions(
        0,
        """
            move-object/from16 v0, p1
            invoke-static {v0}, $DISABLED_SETTINGS->isBlockedRoute($STRING)Z
            move-result v0
            if-eqz v0, :go
            invoke-static {}, $DISABLED_SETTINGS->toast()V
            return-void
            :go
            nop
        """,
    )
}

private fun requireScratchRegisters(method: MutableMethod, count: Int) {
    val implementation = method.implementation ?: throw PatchException("${method.name} has no code")
    if (implementation.registerCount - method.parameterRegisterCount() < count) {
        throw PatchException("${method.definingClass}->${method.name} has too few registers")
    }
}

private fun uniqueStatic(what: String, predicate: (Method) -> Boolean): Method {
    val found = mutableListOf<Method>()
    classDefForEach { classDef: ClassDef ->
        classDef.methods.filterTo(found) {
            AccessFlags.STATIC.isSet(it.accessFlags) && (it.returnType == "V" || it.returnType.startsWith("L")) && predicate(it)
        }
    }
    return found.singleOrNull() ?: throw PatchException("Expected one $what, found ${found.size}")
}
