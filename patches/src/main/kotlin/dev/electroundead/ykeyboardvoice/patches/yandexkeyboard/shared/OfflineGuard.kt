/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Yandex Keyboard patches for Morphe Patcher.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardOfflineGuard")

/** One network feature a patch can cut off. */
internal enum class NetworkCut { TELEMETRY, VOICE, ALICE, AI, TRANSLATION, MEDIA_SEARCH, ACCOUNT, PUSH, DOWNLOADS }

private val appliedCuts = mutableSetOf<NetworkCut>()

/** Record a finished cut; call from the `execute` of a patch using this guard. */
internal fun markNetworkCut(cut: NetworkCut) {
    appliedCuts += cut
}

/**
 * Offline means no INTERNET permission at all. Each cut patch already points its
 * servers at a dead local port; once every cut is applied, dropping the permission
 * makes the kernel refuse sockets outright, which also covers paths a text-level
 * cut could have missed. Keeping any feature keeps the permission.
 */
internal val keyboardOfflineGuardPatch = patch {
    execute { appliedCuts.clear() }

    finalize {
        val pending = NetworkCut.entries - appliedCuts
        if (pending.isNotEmpty()) {
            logger.info("INTERNET permission kept; network patches not applied: $pending")
            return@finalize
        }
        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.root.children("uses-permission")
                .filter { it.attribute("android:name") == "android.permission.INTERNET" }
                .forEach { it.remove() }
        }
        logger.info("All network patches applied: removed the INTERNET permission")
    }
}
