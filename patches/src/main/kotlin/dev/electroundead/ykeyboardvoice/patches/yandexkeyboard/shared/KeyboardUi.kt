/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.fieldReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.instructionsList
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.methodReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.stringValue
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.typeReference
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardUi")

private const val SUGGEST_LIST_VIEW = "Lru/yandex/androidkeyboard/suggest/panel/SuggestModeListView;"
private const val LIST_TYPE = "Ljava/util/List;"

/** Buttons of the strip above the keyboard (suggest modes), identified by their byte id. */
internal enum class StripItem(val id: Int) { SEARCH(1), TRANSLATOR(3), VOICE(5), AI(6), ALICE(7) }

/** Entries of the full-screen feature menu, identified by their enum constant name. */
internal enum class MenuItem { ALICE, AI_ASSISTANT, TRANSLATOR, VOICE }

private val stripItemsToHide = linkedSetOf<StripItem>()
private val menuItemsToHide = linkedSetOf<MenuItem>()

/**
 * Register entry points of switched-off features for hiding. Call from the `execute` block of a
 * patch that `dependsOn(keyboardUiPatch)`; the filters are installed in the finalize phase,
 * after all patches have registered what to hide.
 */
internal fun hideKeyboardUi(strip: Set<StripItem> = emptySet(), menu: Set<MenuItem> = emptySet()) {
    stripItemsToHide += strip
    menuItemsToHide += menu
}

internal val keyboardUiPatch = patch {
    execute {
        stripItemsToHide.clear()
        menuItemsToHide.clear()
    }

    finalize {
        if (stripItemsToHide.isNotEmpty()) hideStripItems()
        if (menuItemsToHide.isNotEmpty()) hideMenuEntries()
    }
}

/**
 * `SuggestModeListView.setItems(List)` creates one button per item; the incoming list is
 * filtered first. Items carry a `byte` id and an `int` icon.
 */
private fun hideStripItems() {
    val view = mutableClassDefBy(SUGGEST_LIST_VIEW)
    val setItems = view.methods.singleOrNull { it.name == "setItems" && it.parameterTypes.map(Any::toString) == listOf(LIST_TYPE) }
        ?: throw PatchException("SuggestModeListView.setItems was not found")

    val instructions = setItems.instructionsList()
    val castTargets = instructions.mapNotNull { if (it.opcode == Opcode.CHECK_CAST) it.typeReference() else null }
        .distinct()
        .filter { type -> type.startsWith("L") && !type.startsWith("Ljava/") && !type.startsWith("Landroid") }

    fun declaresByteAndInt(type: String): Boolean {
        val fieldTypes = classDefBy(type).instanceFields.map { it.type }
        return "B" in fieldTypes && "I" in fieldTypes
    }

    // Since 134.3 the item type has a third field besides the byte id and the int icon, so the
    // exact [B, I] shape stopped matching. Prefer the cast target whose byte field setItems
    // actually reads (iget-byte); the exact shape remains as the fallback for older versions.
    val byteIdField = instructions.mapNotNull { it.fieldReference() }
        .firstOrNull { it.type == "B" && it.definingClass in castTargets && declaresByteAndInt(it.definingClass) }
    val itemType = byteIdField?.definingClass
        ?: castTargets.firstOrNull { type ->
            classDefBy(type).instanceFields.map { it.type }.sorted() == listOf("B", "I")
        } ?: throw PatchException("Suggest mode item type was not found")
    val idFieldName = byteIdField?.takeIf { it.definingClass == itemType }?.name
        ?: classDefBy(itemType).instanceFields.single { it.type == "B" }.name

    val skipChecks = stripItemsToHide.joinToString("\n") { item ->
        """
            const/16 v4, ${item.id}
            if-eq v3, v4, :loop
        """
    }

    val filterMethod = ImmutableMethod(
        SUGGEST_LIST_VIEW,
        "ykeyboardFilterItems",
        listOf(ImmutableMethodParameter(LIST_TYPE, null, null)),
        LIST_TYPE,
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(6),
    ).toMutable()
    // p0 is register v5 in this implementation.
    filterMethod.addInstructions(
        0,
        """
            new-instance v0, Ljava/util/ArrayList;
            invoke-direct {v0}, Ljava/util/ArrayList;-><init>()V
            invoke-interface {p0}, $LIST_TYPE->iterator()Ljava/util/Iterator;
            move-result-object v1
            :loop
            invoke-interface {v1}, Ljava/util/Iterator;->hasNext()Z
            move-result v2
            if-eqz v2, :done
            invoke-interface {v1}, Ljava/util/Iterator;->next()Ljava/lang/Object;
            move-result-object v2
            instance-of v3, v2, $itemType
            if-eqz v3, :keep
            move-object v3, v2
            check-cast v3, $itemType
            iget-byte v3, v3, $itemType->$idFieldName:B
            $skipChecks
            :keep
            invoke-interface {v0, v2}, $LIST_TYPE->add(Ljava/lang/Object;)Z
            goto :loop
            :done
            return-object v0
        """,
    )
    view.methods.add(filterMethod)

    setItems.addInstructions(
        0,
        """
            invoke-static {p1}, $SUGGEST_LIST_VIEW->ykeyboardFilterItems($LIST_TYPE)$LIST_TYPE
            move-result-object p1
        """,
    )
    logger.info("Hid strip items: $stripItemsToHide")
}

/**
 * The full-screen menu enumerates a static enum list (ALICE, AI_ASSISTANT, TRANSLATOR, VOICE,
 * ...). At the end of the enum's static initializer, the stored list is rebuilt without the
 * hidden entries by a generated helper.
 */
private fun hideMenuEntries() {
    var menuEnum: ClassDef? = null
    classDefForEach { classDef ->
        if (classDef.superclass != "Ljava/lang/Enum;") return@classDefForEach
        val clinit = classDef.methods.firstOrNull { it.name == "<clinit>" } ?: return@classDefForEach
        val strings = clinit.instructionsList().mapNotNull { it.stringValue() }.toSet()
        if (strings.containsAll(listOf("ALICE", "AI_ASSISTANT", "TRANSLATOR", "VOICE", "CLIPBOARD", "THEMES"))) {
            menuEnum = classDef
        }
    }
    val enumDef = menuEnum ?: throw PatchException("Big menu enum was not found")
    val enumType = enumDef.type

    val clinit = mutableClassDefBy(enumType).methods.single { it.name == "<clinit>" }
    val instructions = clinit.instructionsList()
    val listConstructor = instructions.mapNotNull { it.methodReference() }.firstOrNull {
        it.name == "<init>" && it.parameterTypes.map(Any::toString) == listOf("[Ljava/lang/Enum;")
    } ?: throw PatchException("Big menu list constructor was not found")
    val listType = listConstructor.definingClass
    val listField = enumDef.staticFields.singleOrNull { it.type == listType }
        ?: throw PatchException("Big menu list field was not found")
    val valuesMethod = enumDef.methods.singleOrNull { it.name == "values" && it.parameterTypes.isEmpty() }
        ?: throw PatchException("Big menu values() was not found")

    val skipChecks = menuItemsToHide.joinToString("\n") { item ->
        """
            const-string/jumbo v5, "${item.name}"
            invoke-virtual {v4, v5}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
            move-result v5
            if-nez v5, :next
        """
    }

    // Registers: v0 enum values, v1 result list, v2 length, v3 index, v4 current entry/name, v5 scratch.
    val visibleEntries = ImmutableMethod(
        enumType,
        "ykeyboardVisibleEntries",
        emptyList(),
        "[Ljava/lang/Enum;",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(7),
    ).toMutable()
    visibleEntries.addInstructions(
        0,
        """
            invoke-static {}, $enumType->values()${valuesMethod.returnType}
            move-result-object v0
            new-instance v1, Ljava/util/ArrayList;
            invoke-direct {v1}, Ljava/util/ArrayList;-><init>()V
            array-length v2, v0
            const/4 v3, 0x0
            :loop
            if-ge v3, v2, :done
            aget-object v6, v0, v3
            invoke-virtual {v6}, Ljava/lang/Enum;->name()Ljava/lang/String;
            move-result-object v4
            $skipChecks
            invoke-interface {v1, v6}, $LIST_TYPE->add(Ljava/lang/Object;)Z
            :next
            add-int/lit8 v3, v3, 0x1
            goto :loop
            :done
            const/4 v3, 0x0
            new-array v3, v3, [Ljava/lang/Enum;
            invoke-interface {v1, v3}, $LIST_TYPE->toArray([Ljava/lang/Object;)[Ljava/lang/Object;
            move-result-object v3
            check-cast v3, [Ljava/lang/Enum;
            return-object v3
        """,
    )
    mutableClassDefBy(enumType).methods.add(visibleEntries)

    if (clinit.implementation!!.registerCount < 2) throw PatchException("Big menu <clinit> has too few registers")
    val returnIndex = instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
    clinit.addInstructions(
        returnIndex,
        """
            invoke-static {}, $enumType->ykeyboardVisibleEntries()[Ljava/lang/Enum;
            move-result-object v0
            new-instance v1, $listType
            invoke-direct {v1, v0}, $listType-><init>([Ljava/lang/Enum;)V
            sput-object v1, $enumType->${listField.name}:$listType
        """,
    )
    logger.info("Hid big menu entries: $menuItemsToHide")
}
