/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard

import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.DexFile
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

private val DEX_ENTRY_NAME = Regex("classes\\d*\\.dex")

/**
 * Loads every {@code classes*.dex} of [apk]. The dex loader needs real files, so the entries
 * are unpacked into a temp directory that is removed again before returning.
 */
internal fun loadDexFiles(apk: File): List<DexFile> {
    val scratch = Files.createTempDirectory("yk-patched-dex").toFile()
    return try {
        unzipDexEntries(apk, scratch)
        scratch.listFiles { file -> file.extension == "dex" }
            .orEmpty()
            .sortedBy { it.name }
            .map { DexFileFactory.loadDexFile(it, Opcodes.getDefault()) }
    } finally {
        scratch.deleteRecursively()
    }
}

private fun unzipDexEntries(apk: File, into: File) {
    ZipFile(apk).use { archive ->
        archive.entries().asSequence()
            .filter { it.name.matches(DEX_ENTRY_NAME) }
            .forEach { entry ->
                val target = File(into, entry.name)
                archive.getInputStream(entry).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
    }
}
