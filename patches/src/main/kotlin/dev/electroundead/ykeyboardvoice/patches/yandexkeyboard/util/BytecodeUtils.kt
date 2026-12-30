/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Yandex Keyboard patches for Morphe Patcher.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.getAllClassesWithStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.encodedValue.MutableStringEncodedValue
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue

/** String loaded by this instruction, or null when it loads no string. */
internal fun Instruction.stringValue(): String? =
    ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

internal fun Instruction.methodReference(): MethodReference? =
    (this as? ReferenceInstruction)?.reference as? MethodReference

internal fun Instruction.fieldReference(): FieldReference? =
    (this as? ReferenceInstruction)?.reference as? FieldReference

/** Type an instruction refers to (`new-instance`, `check-cast`, ...), if any. */
internal fun Instruction.typeReference(): String? =
    ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type

internal fun Method.instructionsList(): List<Instruction> =
    implementation?.instructions?.toList() ?: emptyList()

/**
 * Registers occupied by the parameters in the DEX calling convention: `this` takes one
 * slot in instance methods, `long`/`double` take two, everything else takes one.
 */
internal fun Method.parameterRegisterCount(): Int =
    parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 } +
        (if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1)

/** A literal substring to swap inside string constants of the target app. */
internal data class StringReplacement(val from: String, val to: String)

/**
 * Rewrite every string constant that contains one of [replacements].
 *
 * When several `from` parts match the same literal, the longest one wins so a short
 * endpoint never eats the head of a longer, related one.
 *
 * @return how many instructions were rewritten.
 */
internal fun replaceStringConstants(vararg replacements: StringReplacement): Int {
    require(replacements.isNotEmpty())

    val affected = linkedMapOf<String, String>()
    for (replacement in replacements) {
        for (classDef in classDefByStrings(replacement.from, StringComparisonType.CONTAINS)) {
            affected[classDef.type] = classDef.type
        }
    }

    var rewritten = 0
    for (type in affected.keys) {
        for (method in mutableClassDefBy(type).methods.toList()) {
            val implementation = method.implementation ?: continue
            val edits = implementation.instructions.mapIndexedNotNull { index, instruction ->
                val literal = instruction.stringValue() ?: return@mapIndexedNotNull null
                val best = replacements
                    .filter { literal.contains(it.from) }
                    .maxByOrNull { it.from.length }
                    ?: return@mapIndexedNotNull null
                index to literal.replace(best.from, best.to)
            }
            for ((index, newLiteral) in edits.asReversed()) {
                val register = (implementation.instructions[index] as OneRegisterInstruction).registerA
                method.replaceInstruction(index, "const-string/jumbo v$register, ${newLiteral.smalified()}")
                rewritten++
            }
        }
    }
    return rewritten
}

/**
 * Rewrite string constants equal to [from] only, including static field initializers
 * (those are encoded values, not instructions).
 *
 * Exact matching matters where related strings share a prefix but must keep their
 * original value, for example an account type next to action names and authorities.
 *
 * @return how many places were rewritten.
 */
internal fun replaceExactStringConstants(from: String, to: String): Int {
    require(from != to)
    var rewritten = 0

    for (classDef in classDefByStrings(from, StringComparisonType.EQUALS)) {
        for (method in mutableClassDefBy(classDef.type).methods.toList()) {
            val implementation = method.implementation ?: continue
            val indexes = implementation.instructions.mapIndexedNotNull { index, instruction ->
                val literal = (instruction as? ReferenceInstruction)?.reference as? StringReference
                index.takeIf { literal?.string == from }
            }
            for (index in indexes.asReversed()) {
                val register =
                    (implementation.instructions[index] as OneRegisterInstruction).registerA
                method.replaceInstruction(index, "const-string/jumbo v$register, ${to.smalified()}")
                rewritten++
            }
        }
    }

    for (classDef in getAllClassesWithStrings()) {
        val hasInitializer = classDef.staticFields.any { field ->
            (field.initialValue as? StringEncodedValue)?.value == from
        }
        if (!hasInitializer) continue
        for (field in mutableClassDefBy(classDef.type).staticFields) {
            val value = field.initialValue as? MutableStringEncodedValue ?: continue
            if (value.value == from) {
                value.setValue(to)
                rewritten++
            }
        }
    }

    return rewritten
}

/** Quote this string as a smali string literal, escaping anything non-ASCII or special. */
private fun String.smalified(): String = buildString {
    append('"')
    for (char in this@smalified) {
        when (char) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char.code < 0x20 || char.code > 0x7e) {
                append("\\u" + char.code.toString(16).padStart(4, '0'))
            } else {
                append(char)
            }
        }
    }
    append('"')
}
