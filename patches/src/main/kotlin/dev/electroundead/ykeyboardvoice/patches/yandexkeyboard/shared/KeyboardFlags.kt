/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Yandex Keyboard patches for Morphe Patcher.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardFlags")

/** Name of the static helper injected into the flag holder: `(flag name) -> forced value or null`. */
internal const val FORCED_FLAG_METHOD = "ykeyboardForcedFlag"

// Position of the helper call inside the hooked getter below: invoke-virtual flag(),
// move-result, invoke-interface getName(), move-result, invoke-static helper(...).
private const val HELPER_CALL_INDEX = 4

private var holderType: String? = null
private var newestHelper = FORCED_FLAG_METHOD
private var helperSequence = 0

/**
 * Yandex Keyboard reads every A/B flag through one holder class. The holder is abstract,
 * has four Object fields, an abstract `()L<flag>;` accessor and one final `()Object`
 * getter returning the effective value (debug override, server value or default).
 *
 * This patch prepends a call to a static helper into that getter. The helper returns
 * null for ordinary names; [forceKeyboardFlags] chains further helpers in front of it,
 * each answering for its own set of names and delegating the rest. Forcing at the getter
 * means neither the remote config nor stored experiment state can override a forced flag.
 */
internal val keyboardFlagsPatch = patch {
    execute {
        // Flag interfaces expose getName(), getDescription() and a boolean accessor.
        val flagInterfaces = mutableListOf<ClassDef>()
        classDefForEach { candidate ->
            val isInterface = AccessFlags.INTERFACE.isSet(candidate.accessFlags)
            val hasName = candidate.methods.any {
                it.name == "getName" && it.returnType == STRING && it.parameterTypes.isEmpty()
            }
            val hasDescription = candidate.methods.any {
                it.name == "getDescription" && it.returnType == STRING && it.parameterTypes.isEmpty()
            }
            val hasBoolean = candidate.methods.any {
                it.returnType == "Z" && it.parameterTypes.isEmpty()
            }
            if (isInterface && hasName && hasDescription && hasBoolean) {
                flagInterfaces += candidate
            }
        }

        // Holders: abstract classes with exactly four Object fields and an abstract
        // no-arg accessor returning one of the flag interfaces.
        val holders = mutableListOf<Pair<ClassDef, String>>()
        classDefForEach { candidate ->
            if (!AccessFlags.ABSTRACT.isSet(candidate.accessFlags) ||
                AccessFlags.INTERFACE.isSet(candidate.accessFlags)
            ) {
                return@classDefForEach
            }
            if (candidate.instanceFields.count { it.type == OBJECT } != 4) return@classDefForEach
            val flagType = flagInterfaces.firstOrNull { flag ->
                candidate.methods.any { method ->
                    AccessFlags.ABSTRACT.isSet(method.accessFlags) &&
                        method.parameterTypes.isEmpty() && method.returnType == flag.type
                }
            }?.type ?: return@classDefForEach
            holders += candidate to flagType
        }
        val (holder, flagType) = holders.singleOrNull()
            ?: throw PatchException("Expected one flag value holder, found ${holders.size}")

        val flagAccessor = holder.methods.single { method ->
            AccessFlags.ABSTRACT.isSet(method.accessFlags) &&
                method.parameterTypes.isEmpty() && method.returnType == flagType
        }
        val mutableHolder = mutableClassDefBy(holder.type)
        val valueGetter = mutableHolder.methods.singleOrNull { method ->
            !AccessFlags.ABSTRACT.isSet(method.accessFlags) &&
                method.parameterTypes.isEmpty() && method.returnType == OBJECT
        } ?: throw PatchException("Flag value getter was not found")

        // The getter has a single scratch register (v0) before its own logic, and a
        // static helper needs v0/v1 plus p0 (= v2): three registers are enough.
        val helper = staticFlagHelper(holder.type, FORCED_FLAG_METHOD) {
            """
                const/4 v0, 0x0
                return-object v0
            """
        }
        mutableHolder.methods.add(helper)

        valueGetter.addInstructions(
            0,
            """
                invoke-virtual {p0}, ${holder.type}->${flagAccessor.name}()$flagType
                move-result-object v0
                invoke-interface {v0}, $flagType->getName()$STRING
                move-result-object v0
                invoke-static {v0}, ${holder.type}->$FORCED_FLAG_METHOD($STRING)$OBJECT
                move-result-object v0
                if-eqz v0, :not_forced
                return-object v0
                :not_forced
                nop
            """,
        )

        holderType = holder.type
        newestHelper = FORCED_FLAG_METHOD
        helperSequence = 0
        logger.info("Hooked the flag value getter of ${holder.type}")
    }
}

private fun staticFlagHelper(owner: String, name: String, body: () -> String) =
    ImmutableMethod(
        owner,
        name,
        listOf(ImmutableMethodParameter(STRING, null, null)),
        OBJECT,
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(3),
    ).toMutable().apply { addInstructions(0, body()) }

/**
 * Pin flags to the given values (Boolean, Int or String). Call from a patch that
 * `dependsOn(keyboardFlagsPatch)`.
 *
 * Each call builds a fresh helper as a whole and repoints the getter at it; the new
 * helper falls back to the previously installed one for names it does not own. Building
 * complete helpers instead of prepending into the old one keeps branch targets intact -
 * ART rejects a class whose jump lands in the middle of an instruction.
 */
internal fun forceKeyboardFlags(flags: Map<String, Any>) {
    if (flags.isEmpty()) return
    val owner = holderType ?: throw PatchException("keyboardFlagsPatch did not run")
    val mutableHolder = mutableClassDefBy(owner)

    val comparisons = flags.entries.mapIndexed { index, (name, value) ->
        val loadValue = when (value) {
            is Boolean ->
                "sget-object v0, Ljava/lang/Boolean;->${if (value) "TRUE" else "FALSE"}:Ljava/lang/Boolean;"
            is Int -> """
                const v0, $value
                invoke-static {v0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                move-result-object v0
            """
            is String -> "const-string/jumbo v0, \"$value\""
            else -> throw PatchException("Unsupported flag value $value")
        }
        """
            const-string/jumbo v1, "$name"
            invoke-virtual {v1, p0}, $STRING->equals($OBJECT)Z
            move-result v1
            if-eqz v1, :next_$index
            $loadValue
            return-object v0
            :next_$index
        """
    }.joinToString("\n")

    val helperName = "$FORCED_FLAG_METHOD${++helperSequence}"
    val helper = staticFlagHelper(owner, helperName) {
        """
            $comparisons
            invoke-static {p0}, $owner->$newestHelper($STRING)$OBJECT
            move-result-object v0
            return-object v0
        """
    }
    mutableHolder.methods.add(helper)

    val getter = mutableHolder.methods.single { method ->
        !AccessFlags.ABSTRACT.isSet(method.accessFlags) &&
            !AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.parameterTypes.isEmpty() && method.returnType == OBJECT
    }
    getter.replaceInstruction(
        HELPER_CALL_INDEX,
        "invoke-static {v0}, $owner->$helperName($STRING)$OBJECT",
    )
    newestHelper = helperName
    logger.info("Forced ${flags.size} flags with $helperName: ${flags.keys}")
}
