/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.branding

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardLogo")

private const val TITLE_LOGO = "kb_preference_screen_logo.webp"

/** Resource folder (without density/locale qualifiers) holding the replacement logos. */
private const val LOGO_RESOURCES = "/yandexkeyboard/logo"

/**
 * The settings screen title is a picture: the Yandex logo in a circle plus the wordmark
 * («Клавиатура» / «Keyboard»), in light and dark variants. Replace every density/locale
 * variant of that bitmap with the bundled YKeyboard Voice artwork.
 */
val ykeyboardLogoPatch = patch(
    name = "Брендинг YKeyboard",
    description = "Заменяет логотип «Яндекс Клавиатура» на логотип YKeyboard Voice в настройках клавиатуры.",
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Кастомизация")

    execute {
        val targets = listDecodableFiles("res/mipmap*/$TITLE_LOGO")
        if (targets.isEmpty()) throw PatchException("Settings title logo was not found")

        targets.forEach { path ->
            val directory = path.substringAfter("res/").substringBefore("/")
            val qualifiers = directory.split("-")
            val variant = buildString {
                append("mipmap")
                if ("ru" in qualifiers) append("-ru")
                if ("night" in qualifiers) append(if ("ru" in qualifiers) "-night-v8" else "-night")
            }
            val replacement = object {}.javaClass.getResourceAsStream("$LOGO_RESOURCES/$variant/$TITLE_LOGO")
                ?: throw PatchException("No replacement logo for $directory")
            replacement.use { input -> resourceFile(path, copy = false).outputStream().use { input.copyTo(it) } }
        }
        logger.info("Replaced the settings title logo: $targets")
    }
}
