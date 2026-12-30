/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.promo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.cutUrlsInCode
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.endpoints
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.forceKeyboardFlags
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardFlagsPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.instructionsList
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.methodReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.stringValue
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardHidePromo")

/** Suggest-bar promo presenter view and the rate-request view, by their stock types. */
internal const val SUGGEST_PROMO_VIEW = "Lru/yandex/androidkeyboard/suggest/promo/SuggestBarPromoView;"
internal const val RATE_VIEW = "Lru/yandex/androidkeyboard/rate/RateView;"

/** Experiment flags of the suggest-bar promo, forced off by name. */
private val SUGGEST_PROMO_FLAGS = mapOf<String, Any>(
    "ai_assistant_fix_promo_on_input_changed" to false,
    "ai_assistant_fix_promo_by_schedule" to false,
    "alice_chat_suggest_panel_promo_enabled" to false,
)

private val SETTINGS_PROMO_FLAGS = mapOf<String, Any>(
    // Update banner and update dialog: they point to the stock app in the store.
    "s14r" to false,
    "s14g" to false,
    // Stories pinned at the top of the settings screen.
    "s15s" to false,
)

private val ALICE_BUTTON_FLAGS = mapOf<String, Any>(
    // 0 disables the Alice entry points in both panels.
    "alice_chat_in_suggest_panel" to 0,
    "alice_chat_in_ai_panel" to 0,
)

val hideKeyboardPromoPatch = patch(
    name = "Скрыть промо",
    description = "Скрывает промо в панели подсказок (Нейрокорректор, плавающий режим, Алиса), " +
        "просьбу оценить приложение, баннер обновления и истории в настройках.",
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Кастомизация")

    dependsOn(keyboardFlagsPatch)

    val suggestPromo = booleanOption(
        key = "hideSuggestPromo",
        default = true,
        title = "Промо в панели подсказок",
        description = "«Включите Нейрокорректор», «Попробуйте плавающий режим» и плашка Алисы.",
    )
    val rateBar = booleanOption(
        key = "hideRateBar",
        default = true,
        title = "Просьба оценить",
        description = "Плашка «Оцените клавиатуру».",
    )
    val settingsPromo = booleanOption(
        key = "hideSettingsPromo",
        default = true,
        title = "Промо в настройках",
        description = "Баннер и диалог обновления, истории о новых функциях и промо-карточки с сервера.",
    )
    val aliceButtons = booleanOption(
        key = "hideAliceButtons",
        default = true,
        title = "Кнопки Алисы",
        description = "Убирает кнопку чата с Алисой из панели подсказок и AI-панели.",
    )

    execute {
        val flags = buildMap {
            if (suggestPromo.value == true) putAll(SUGGEST_PROMO_FLAGS)
            if (settingsPromo.value == true) putAll(SETTINGS_PROMO_FLAGS)
            if (aliceButtons.value == true) putAll(ALICE_BUTTON_FLAGS)
        }

        if (suggestPromo.value == true) silenceSuggestPromo()
        if (rateBar.value == true) silenceRateBar()
        // Divkit publications: server-driven promo cards and stories in the settings.
        if (settingsPromo.value == true) cutUrlsInCode(endpoints("api.divpro.yandex.ru"))
        forceKeyboardFlags(flags)
    }
}

/**
 * Every void method of a suggest-promo presenter that drives the promo view through its
 * `(int)…` setter returns immediately. The presenter decides promo visibility from the view
 * state, so the strip keeps working as usual, just without the promo.
 */
private fun silenceSuggestPromo() {
    var silenced = 0
    presentersHolding(SUGGEST_PROMO_VIEW).forEach { presenter ->
        val mutableClass = mutableClassDefBy(presenter.type)
        mutableClass.methods.filter { method ->
            method.returnType == "V" && method.implementation != null &&
                method.instructionsList().any { instruction ->
                    instruction.methodReference()?.let {
                        it.definingClass == SUGGEST_PROMO_VIEW && it.name == "a" &&
                            it.parameterTypes.firstOrNull()?.toString() == "I"
                    } == true
                }
        }.forEach { method ->
            method.addInstructions(0, "return-void")
            silenced++
        }
    }
    if (silenced == 0) throw PatchException("Suggest bar promo presenter was not found")
    logger.info("Disabled $silenced suggest bar promo triggers")
}

/** The rate-request show method (it logs `rate` / `show`) returns immediately. */
private fun silenceRateBar() {
    fun isShowMethod(method: Method): Boolean =
        method.returnType == "V" && method.parameterTypes.isEmpty() && method.instructionsList().let { list ->
            list.any { it.stringValue() == "rate" } && list.any { it.stringValue() == "show" }
        }

    val presenter = presentersHolding(RATE_VIEW).singleOrNull { classDef -> classDef.methods.any(::isShowMethod) }
        ?: throw PatchException("Rate bar presenter was not found")
    val show = mutableClassDefBy(presenter.type).methods.singleOrNull(::isShowMethod)
        ?: throw PatchException("Rate bar show method was not found")
    show.addInstructions(0, "return-void")
}

/** All classes (other than [type] itself) holding an instance field of that type. */
private fun presentersHolding(type: String): List<ClassDef> {
    val result = mutableListOf<ClassDef>()
    classDefForEach { classDef ->
        if (classDef.type != type && classDef.fields.any { it.type == type }) result += classDef
    }
    return result
}
