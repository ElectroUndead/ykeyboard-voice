/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.typing

import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.patch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.forceKeyboardFlags
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardFlagsPatch

/**
 * Typing features Yandex normally enables from its experiments server. Once the experiments
 * calls are cut, those flags stay at their built-in defaults, so the wanted values are pinned
 * locally instead:
 *
 * - `c11n` selects the profile inside the bundled dictionary. `main_ru` ships `Default` and
 *   `Exp/KEYBOARD-15463-muon-e72` (newer neural language model, swipe model and rankers,
 *   tap-model ranker and classifier, autocorrect model). Dictionaries without that profile
 *   fall back to `Default`.
 * - `t22e` = 3: the tap model also covers the space bar (the default 0 ignores it), so a tap
 *   next to the space bar is resolved by the model instead of always inserting a space/letter.
 */
val improveKeyboardTypingPatch = patch(
    name = "Улучшенный набор",
    description = "Включает локально то, что Яндекс обычно включает с сервера: новые модели автокоррекции, " +
        "подсказок и свайпа из встроенного словаря и распознавание промахов по пробелу.",
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Кастомизация")
    dependsOn(keyboardFlagsPatch)

    val newModels by booleanOption(
        key = "newModels",
        default = true,
        title = "Новые модели",
        description = "Экспериментальный профиль русского словаря: новые модели языка, свайпа и автокоррекции.",
    )
    val spaceTapModel by booleanOption(
        key = "spaceTapModel",
        default = true,
        title = "Промахи по пробелу",
        description = "Модель нажатий учитывает пробел: меньше слипшихся слов и букв вместо пробела.",
    )

    execute {
        val flags = buildMap<String, Any> {
            if (newModels == true) put("c11n", "Exp/KEYBOARD-15463-muon-e72")
            if (spaceTapModel == true) put("t22e", 3)
        }
        forceKeyboardFlags(flags)
    }
}
