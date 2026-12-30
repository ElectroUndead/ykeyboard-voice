/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.DexFile
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.account.isolateKeyboardPassportAccountPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.branding.ykeyboardLogoPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.ACCOUNT_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.AI_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.ALICE_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.DOWNLOAD_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.MEDIA_SEARCH_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.PUSH_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.TRANSLATION_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.VOICE_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disableAccountPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disableAiFeaturesPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disableAlicePatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disableDownloadsPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disableMediaSearchPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disablePushPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disableTranslationPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features.disableVoiceInputPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.promo.RATE_VIEW
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.promo.SUGGEST_PROMO_VIEW
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.promo.hideKeyboardPromoPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.telemetry.SEND_SERVICE
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.telemetry.TELEMETRY_ENDPOINTS
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.telemetry.disableKeyboardTelemetryPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.themes.deleteKeyboardThemesPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.typing.improveKeyboardTypingPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.voice.tinyAsrDictationPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.FORCED_FLAG_METHOD
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Telemetry hosts that must not survive anywhere in the patched dex.
private val REMOVED_HOSTS = listOf(
    "ursa-major.keyboard.yandex.net",
    "ursa-minor.keyboard.yandex.net",
    "https://startup.mobile.yandex.net/",
    "https://yandex.ru/clck/jclck",
    "https://api.browser.yandex.ru/uma_proto",
)

// Flags whose forced values this test spot-checks in the generated helper chain.
private val SPOT_CHECKED_FLAGS = listOf(
    "n23g", "session_history_tracking_enabled", "s14r", "s14g", "s15s",
    "ai_assistant_fix_promo_on_input_changed", "alice_chat_in_suggest_panel", "c11n", "t22e",
)

class YandexKeyboardPatchApplyTest {

    @Test
    fun `every keyboard patch applies and the result dex carries all expected changes`() {
        val apkPath = System.getenv("YK_APK")
        assumeTrue(apkPath != null, "Set YK_APK to a stock Yandex Keyboard base.apk to run this test")
        val stockApk = File(apkPath!!)
        assertTrue(stockApk.isFile, "Test APK not found: $stockApk")

        val tempDir = File(System.getProperty("java.io.tmpdir"))
        val patchedApk = System.getenv("YK_OUT")?.let(::File) ?: File(tempDir, "yk-patched.apk")

        // Also cover the opt-in Alice-button hiding.
        hideKeyboardPromoPatch.options["hideAliceButtons"] = true

        val runDirectory = File(tempDir, "yk-patch-run")
        Patcher(PatcherConfig(apkFile = stockApk, temporaryFilesPath = runDirectory, validate = true)).use { patcher ->
            patcher += setOf(
                disableKeyboardTelemetryPatch,
                isolateKeyboardPassportAccountPatch,
                hideKeyboardPromoPatch,
                disableVoiceInputPatch,
                disableAlicePatch,
                disableAiFeaturesPatch,
                disableTranslationPatch,
                disableMediaSearchPatch,
                disableAccountPatch,
                disablePushPatch,
                disableDownloadsPatch,
                ykeyboardLogoPatch,
                deleteKeyboardThemesPatch,
                improveKeyboardTypingPatch,
                tinyAsrDictationPatch,
            )
            runBlocking { patcher().toList() }.forEach { outcome ->
                outcome.exception?.let { throw AssertionError("${outcome.patch.name} failed", it) }
            }
            patcher.writeApk(patchedApk)
        }
        runDirectory.deleteRecursively()

        val patchedDex = loadDexFiles(patchedApk)
        checkEveryBranchLandsOnAnInstruction(patchedDex)
        val classesByType = patchedDex.flatMap(DexFile::getClasses).associateBy(ClassDef::getType)
        val stringConstants = classesByType.values
            .asSequence()
            .flatMap { it.methods.asSequence() }
            .flatMap { it.stringConstants() }
            .toSet()

        for (host in REMOVED_HOSTS) {
            assertFalse(stringConstants.any { it.contains(host) }, "Telemetry host remains: $host")
        }
        assertTrue(stringConstants.any { it.contains("://127.0.0.1:9") }, "URLs were not redirected to the dead port")

        val allCutEndpoints = TELEMETRY_ENDPOINTS + VOICE_ENDPOINTS + ALICE_ENDPOINTS + AI_ENDPOINTS +
            TRANSLATION_ENDPOINTS + MEDIA_SEARCH_ENDPOINTS + ACCOUNT_ENDPOINTS + PUSH_ENDPOINTS + DOWNLOAD_ENDPOINTS
        for (endpoint in allCutEndpoints) {
            val host = endpoint.host.trimEnd('.')
            val survivors = stringConstants.filter { value ->
                Regex("(https?|wss?)://([^/\\s\"]*\\.)?" + Regex.escape(host)).containsMatchIn(value) &&
                    (endpoint.path.isEmpty() || value.contains(host + endpoint.path))
            }
            assertTrue(survivors.isEmpty(), "Cut endpoint $endpoint remains in: ${survivors.take(3)}")
        }

        assertTrue("com.yandex.passport.morphe.keyboard" in stringConstants, "Passport account type was not renamed")
        assertFalse("com.yandex.passport" in stringConstants, "Stock Passport account type remains")

        val statisticsJob = classesByType.getValue(SEND_SERVICE).methods.single { it.name == "onStartJob" }
        val jobHead = statisticsJob.implementation!!.instructions.take(2).map { it.opcode }
        assertEquals(listOf(Opcode.CONST_4, Opcode.RETURN), jobHead, "Statistics job still runs")

        // Every suggest-promo trigger (methods calling the promo view) must have been voided.
        val promoTriggers = classesByType.values
            .filter { it.type != SUGGEST_PROMO_VIEW && it.fields.any { field -> field.type == SUGGEST_PROMO_VIEW } }
            .flatMap { it.methods }
            .filter { method ->
                method.instructions().any { instruction ->
                    val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                    reference?.definingClass == SUGGEST_PROMO_VIEW && reference.name == "a"
                }
            }
        assertTrue(promoTriggers.size >= 3, "Expected the three promo triggers, found ${promoTriggers.size}")
        promoTriggers.forEach { trigger ->
            assertTrue(trigger.startsWithReturn(), "Promo trigger ${trigger.definingClass}->${trigger.name} still runs")
        }

        val rateShow = classesByType.values
            .filter { it.type != RATE_VIEW && it.fields.any { field -> field.type == RATE_VIEW } }
            .flatMap { it.methods }
            .single { method ->
                val constants = method.stringConstants().toSet()
                "show" in constants && "rate" in constants &&
                    method.parameterTypes.isEmpty() && method.returnType == "V"
            }
        assertTrue(rateShow.startsWithReturn(), "Rate bar still shows")

        // The flag getter must dispatch into the generated helper chain...
        val flagHelpers = classesByType.values.flatMap { it.methods }.filter { it.name.startsWith(FORCED_FLAG_METHOD) }
        assertTrue(flagHelpers.size >= 2, "Flag helpers were not added")
        val helperOwner = classesByType.getValue(flagHelpers.first().definingClass)
        assertTrue(
            helperOwner.methods.any { method ->
                !method.name.startsWith(FORCED_FLAG_METHOD) && method.instructions().any { instruction ->
                    ((instruction as? ReferenceInstruction)?.reference as? MethodReference)
                        ?.name?.startsWith(FORCED_FLAG_METHOD) == true
                }
            },
            "Flag value getter does not call the helpers",
        )
        // ...and the helpers must compare against every spot-checked flag name.
        val comparedFlagNames = flagHelpers.flatMapTo(mutableSetOf()) { it.stringConstants() }
        for (flag in SPOT_CHECKED_FLAGS) {
            assertTrue(flag in comparedFlagNames, "Flag $flag is not forced")
        }

        val everyMethod = classesByType.values.flatMap { it.methods }
        assertTrue(everyMethod.any { it.name == "ykeyboardFilterItems" }, "Strip filter was not added")
        assertTrue(everyMethod.any { it.name == "ykeyboardVisibleEntries" }, "Big menu filter was not added")
        assertTrue(
            "Ldev/electroundead/ykeyboardvoice/extension/voice/TinyAsrHook;" in classesByType,
            "TinyASR dictation hook was not merged into the patched dex",
        )
    }

    private fun Method.instructions() =
        implementation?.instructions?.toList().orEmpty()

    private fun Method.stringConstants(): List<String> = instructions()
        .mapNotNull { (it as? ReferenceInstruction)?.reference }
        .mapNotNull { (it as? StringReference)?.string }

    private fun Method.startsWithReturn(): Boolean =
        implementation?.instructions?.firstOrNull()?.opcode == Opcode.RETURN_VOID

    /**
     * ART refuses a class whose branch lands mid-instruction. Inserted {@code const-string}s can
     * be widened to {@code const-string/jumbo} by the dex writer in a large dex, shifting every
     * following offset - so this checks every method of the patched dex, not just touched ones.
     */
    private fun checkEveryBranchLandsOnAnInstruction(dexFiles: List<DexFile>) {
        for (classDef in dexFiles.flatMap { it.classes }) {
            for (method in classDef.methods) {
                val instructions = method.implementation?.instructions?.toList() ?: continue
                val instructionStarts = HashSet<Int>()
                var offset = 0
                for (instruction in instructions) {
                    instructionStarts += offset
                    offset += instruction.codeUnits
                }
                offset = 0
                for (instruction in instructions) {
                    if (instruction is OffsetInstruction) {
                        val target = offset + instruction.codeOffset
                        assertTrue(
                            target in instructionStarts,
                            "${classDef.type}->${method.name}: branch at 0x${offset.toString(16)} " +
                                "targets 0x${target.toString(16)}, which is not an instruction start",
                        )
                    }
                    offset += instruction.codeUnits
                }
            }
        }
    }
}
