/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.signature

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.fix.spoofsignature.spoofSignaturePatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD

/**
 * Yandex Passport sign-in compares the calling app's certificate with Yandex's own and refuses
 * a re-signed build. The universal signature spoof makes the keyboard's own PackageManager
 * lookups return the original Yandex certificate, so sign-in keeps working after Morphe
 * re-signs the APK with the user's key.
 */
val spoofKeyboardSignaturePatch = patch(
    name = "Подменить подпись приложения",
    description = "Нужен для входа. Клавиатура видит свою оригинальную подпись Яндекса, поэтому вход через " +
        "Яндекс ID работает после переподписи APK в Morphe.",
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Обязательные")

    dependsOn(spoofSignaturePatch)
}
