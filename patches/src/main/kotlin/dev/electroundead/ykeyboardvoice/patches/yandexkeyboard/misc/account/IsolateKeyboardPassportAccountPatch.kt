/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.account

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.resourceXml
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.replaceExactStringConstants
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardPassportAccount")

/** The shared Yandex account type the stock keyboard uses. */
private const val STOCK_ACCOUNT_TYPE = "com.yandex.passport"

/** Own account type for the patched keyboard, so it never competes with other Yandex apps. */
private const val ISOLATED_ACCOUNT_TYPE = "com.yandex.passport.morphe.keyboard"

private const val SHARED_PERMISSION_PREFIX = "com.yandex.permission."

/**
 * A re-signed keyboard leaves the Yandex signature group, so Android refuses accounts of the
 * shared `com.yandex.passport` type and refuses to install an app redeclaring another Yandex
 * app's `com.yandex.permission.*` permission (INSTALL_FAILED_DUPLICATE_PERMISSION). Give the
 * keyboard its own account type — in the `passport_account_type` string resource the
 * authenticator XML reads, and in every exact string constant — and drop the shared
 * permission *declarations* from the manifest (the `<uses-permission>` requests stay).
 */
val isolateKeyboardPassportAccountPatch = patch(
    name = "Отдельный аккаунт Passport",
    description = "Требуется для работы. Создаёт собственный тип аккаунта Passport, не мешая работе других приложений Яндекс.",
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Обязательные")

    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            val declarations = manifest.root.children("permission").filter {
                it.attribute("android:name")?.startsWith(SHARED_PERMISSION_PREFIX) == true
            }
            declarations.forEach { it.remove() }
            logger.info("Removed ${declarations.size} shared permission declarations")
        }

        val stringsFile = resourceFile("res/values/strings.xml")
        val oldEntry = "<string name=\"passport_account_type\">$STOCK_ACCOUNT_TYPE</string>"
        val text = stringsFile.readText()
        if (!text.contains(oldEntry)) {
            throw PatchException("passport_account_type was not found in res/values/strings.xml")
        }
        stringsFile.writeText(
            text.replace(oldEntry, "<string name=\"passport_account_type\">$ISOLATED_ACCOUNT_TYPE</string>"),
        )

        val changed = replaceExactStringConstants(STOCK_ACCOUNT_TYPE, ISOLATED_ACCOUNT_TYPE)
        if (changed == 0) throw PatchException("No \"$STOCK_ACCOUNT_TYPE\" string constants were found")
        logger.info("Renamed the Passport account type ($changed string constants)")
    }
}
