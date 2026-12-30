/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Yandex Keyboard patches for Morphe Patcher.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

internal object Constants {
    // Patches locate code by signatures and strings rather than obfuscated names, but a
    // release is only claimed for builds that were actually run through the patcher here.
    // Stock Yandex Keyboard ships native code in an ABI split, so the input is an APKM
    // bundle, not a single APK.
    val COMPATIBILITY_YANDEX_KEYBOARD = Compatibility(
        name = "Yandex Keyboard",
        packageName = "ru.yandex.androidkeyboard",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0xFC3F1D,
        targets = listOf(
            AppTarget(version = "132.6", versionCode = 31320600, minSdk = 32),
            AppTarget(version = "132.9", versionCode = 31320900, minSdk = 26),
            AppTarget(version = "134.3", versionCode = 31340300, minSdk = 29),
        ),
    )
}
