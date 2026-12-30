/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.telemetry

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.DEAD_HOST
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.NetworkCut
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.cutAllUrlsInClasses
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.cutUrlsInCode
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.cutUrlsInFiles
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.disableSettings
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.endpoints
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.forceKeyboardFlags
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.hasString
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardFlagsPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardOfflineGuardPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardSettingsPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.markNetworkCut
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.StringReplacement
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.instructionsList
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.methodReference
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.replaceExactStringConstants
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.replaceStringConstants
import java.util.logging.Logger

private val logger = Logger.getLogger("YandexKeyboardDisableTelemetry")

/** Replacement value for neutralised telemetry service/action strings. */
private const val DISABLED = "dev.electroundead.ykeyboardvoice.yandexkeyboard.TELEMETRY_DISABLED"

/**
 * The keyboard's own statistics uploader: a JobService (job 101) taking an encrypted blob from
 * the native engine, queueing it in `files/S9eState` and uploading it to the "ursa" hosts.
 * The class is referenced from the manifest, so its name is not obfuscated.
 */
internal const val SEND_SERVICE = "Lru/yandex/androidkeyboard/nativewrapper/tracker/SendScheduler\$SendService;"

internal val TELEMETRY_ENDPOINTS = endpoints(
    // Native statistics upload: public-key fetch and blob upload.
    "ursa-major.keyboard.yandex.net",
    "ursa-minor.keyboard.yandex.net",
    // AppMetrica startup hosts and attribution redirects.
    "startup.mobile.yandex.net",
    "startup-mobile.ap.yandex-net.ru",
    "startup.mobile.webvisor.com",
    "redirect.appmetrica.yandex.com",
    // Suggest click statistics and AppMetrica RTM crash reports.
    "yandex.ru/clck/click",
    "yandex.ru/clck/jclck",
    // Pulse (browser-style UMA metrics).
    "api.browser.yandex.ru",
    // Experiments service: sends the AppMetrica uuid and device id; flags fall back to defaults.
    "keyboard.yandex.net/experiments",
    // Connectivity ping every few seconds.
    "scbh.yandex.net",
    // Google Mobile Ads ping.
    "pagead2.googlesyndication.com",
)

/** Service class names telemetry binds to; replaced with a dead action string. */
private val TELEMETRY_SERVICE_STRINGS = listOf(
    "io.appmetrica.analytics.internal.IAppMetricaService",
    "io.appmetrica.analytics.IAppMetricaService",
    "com.google.android.finsky.externalreferrer.IGetInstallReferrerService",
)

/**
 * Identifier services reached over IPC (Google Play services has its own network access):
 * the advertising ID, the App Set ID and similar providers AppMetrica binds to.
 */
private val IDENTIFIER_SERVICE_STRINGS = listOf(
    // Client API statistics Google Play services uploads for the app.
    "com.google.android.gms.common.telemetry.service.START",
    "com.google.android.gms.common.telemetry.notification.service.START",
    "com.yandex.android.advid.IDENTIFIER_SERVICE",
    "com.uodis.opendevice.OPENIDS_SERVICE",
    "com.google.android.gms.ads.identifier.service.START",
    "com.google.android.gms.ads.identifier.internal.IAdvertisingIdService",
    "com.google.android.gms.appset.service.START",
    "com.google.android.gms.appset.internal.IAppSetService",
)

/**
 * Manifest components existing only for telemetry. Firebase Messaging and AppMetrica Push
 * stay: they deliver notifications.
 */
private val TELEMETRY_COMPONENTS = mapOf(
    "service" to setOf(
        "io.appmetrica.analytics.internal.AppMetricaService",
        "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
        "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
    ),
    "receiver" to setOf(
        "ru.yandex.androidkeyboard.metrica.push.MetricaSilentPushReceiver",
        "com.google.android.datatransport.runtime.scheduling.jobscheduling." +
            "AlarmManagerSchedulerBroadcastReceiver",
    ),
    "provider" to setOf("io.appmetrica.analytics.internal.PreloadInfoContentProvider"),
)

private val TELEMETRY_PERMISSIONS = setOf(
    "com.google.android.gms.permission.AD_ID",
    "com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE",
)

private val TELEMETRY_QUERIES = setOf(
    "com.yandex.preinstallsatellite.appmetrica.AppMetricaContentProvider",
)

/**
 * Firebase datatransport (the CCT backend) stores its log endpoints as two strings merged
 * character by character (`StringMerger.mergeStrings`), so a plain URL search misses them.
 * Each pair is replaced by the even/odd characters of a dead-host URL; the split keeps the
 * merger's length rule (first part as long as the second, or one longer). Dormant defence:
 * the backend service is removed from the manifest anyway.
 */
private val MERGED_LOG_URLS = mapOf(
    ("hts/frbslgiggolai.o/0clgbthfra=snpoo" to "tp:/ieaeogn.ogepscmvc/o/ac?omtjo_rt3") to
        "https://$DEAD_HOST/v0cc/log/batch?format=json_proto3",
    ("hts/frbslgigp.ogepscmv/ieo/eaybtho" to "tp:/ieaeogn-agolai.o/1frlglgc/aclg") to
        "https://$DEAD_HOST/v1/firelog/legacy/batchlog",
)

private fun replaceMergedLogUrls(): Int = MERGED_LOG_URLS.entries.sumOf { (parts, url) ->
    val evenChars = url.filterIndexed { index, _ -> index % 2 == 0 }
    val oddChars = url.filterIndexed { index, _ -> index % 2 == 1 }
    replaceExactStringConstants(parts.first, evenChars) + replaceExactStringConstants(parts.second, oddChars)
}

val disableKeyboardTelemetryPatch = patch(
    name = "Отключить телеметрию",
    description = "Отключает сбор и отправку статистики набора, AppMetrica, Pulse, статистику кликов подсказок, " +
        "рекламный идентификатор Google и Firebase datatransport.",
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    category("Приватность")
    dependsOn(keyboardOfflineGuardPatch, keyboardSettingsPatch, keyboardFlagsPatch)

    execute {
        markNetworkCut(NetworkCut.TELEMETRY)
        stopStatisticsUploadJob()
        answerDeferredDeeplinkImmediately()
        // Local collection feeding the statistics upload: the n-gram tracker (typed and
        // suggested words with context, per app), the full input-session history and swipe
        // paths. Disabled at the source, so nothing accumulates on the device either,
        // whatever the experiments service would have said.
        forceKeyboardFlags(
            mapOf(
                "n23g" to false,
                "session_history_tracking_enabled" to false,
                "swipe_reporter" to false,
            ),
        )
        // "Help improve the keyboard" (anonymous statistics) and the support chat
        // (it sends device identifiers along with the message).
        disableSettings(titles = setOf("kb_preference_sap_settings_option", "kb_help_screen_support_chat_title"))
        removeTelemetryFromManifest()

        val changed = cutUrlsInCode(TELEMETRY_ENDPOINTS) +
            cutUrlsInFiles(TELEMETRY_ENDPOINTS, "assets/**", "res/raw/**", "res/xml/**") +
            replaceStringConstants(*TELEMETRY_SERVICE_STRINGS.map { StringReplacement(it, DISABLED) }.toTypedArray()) +
            IDENTIFIER_SERVICE_STRINGS.sumOf { replaceExactStringConstants(it, DISABLED) } +
            // The support-chat link carries device_id, uuid, test ids and the device model.
            cutAllUrlsInClasses { it.hasString("main_dict_version") && it.hasString("device_manufacturer") } +
            replaceMergedLogUrls() +
            // Tracking link inside the swipe-trainer share text.
            cutUrlsInFiles(TELEMETRY_ENDPOINTS, "res/values*/strings.xml")
        if (changed == 0) throw PatchException("No telemetry string constant was found")

        logger.info("Disabled $changed telemetry string constants")
    }
}

private const val DEFERRED_DEEPLINK_LISTENER = "Lio/appmetrica/analytics/DeferredDeeplinkListener;"

/**
 * The launcher activity asks AppMetrica for a deferred deep link and leaves its splash
 * screen only when the answer arrives. With the AppMetrica service gone the answer never
 * comes and the app hangs on the splash screen, so each request is replaced by an immediate
 * `onError(null, null)` — the answer AppMetrica gives when there is no link.
 */
private fun answerDeferredDeeplinkImmediately() {
    val callers = mutableListOf<String>()
    classDefForEach { classDef ->
        if (classDef.methods.any { method ->
                method.instructionsList().any { it.methodReference()?.name == "requestDeferredDeeplink" }
            }
        ) {
            callers += classDef.type
        }
    }
    if (callers.isEmpty()) throw PatchException("AppMetrica.requestDeferredDeeplink call was not found")

    callers.forEach { type ->
        val mutableClass = mutableClassDefBy(type)
        val helper = ImmutableMethod(
            type,
            "ykeyboardNoDeferredDeeplink",
            listOf(ImmutableMethodParameter(DEFERRED_DEEPLINK_LISTENER, null, null)),
            "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            MutableMethodImplementation(2),
        ).toMutable()
        // p0 is register v1 in a two-register implementation.
        helper.addInstructions(
            0,
            """
                const/4 v0, 0x0
                invoke-interface {p0, v0, v0}, $DEFERRED_DEEPLINK_LISTENER->onError(Lio/appmetrica/analytics/DeferredDeeplinkListener${'$'}Error;Ljava/lang/String;)V
                return-void
            """,
        )

        mutableClass.methods.toList().forEach { method ->
            method.instructionsList().withIndex().filter { (_, instruction) ->
                instruction.methodReference()?.let {
                    it.name == "requestDeferredDeeplink" && it.parameterTypes.map(Any::toString) == listOf(DEFERRED_DEEPLINK_LISTENER)
                } == true
            }.forEach { (index, instruction) ->
                val listenerRegister = (instruction as FiveRegisterInstruction).registerC
                method.replaceInstruction(index, "invoke-static {v$listenerRegister}, $type->ykeyboardNoDeferredDeeplink($DEFERRED_DEEPLINK_LISTENER)V")
            }
        }
        mutableClass.methods.add(helper)
    }
    logger.info("Answered AppMetrica deferred deep link requests in $callers")
}

/** `onStartJob` returns false before anything is queued or sent. */
private fun stopStatisticsUploadJob() {
    val service = mutableClassDefBy(SEND_SERVICE)
    val onStartJob = service.methods.singleOrNull {
        it.name == "onStartJob" && it.parameterTypes.map(Any::toString) == listOf("Landroid/app/job/JobParameters;")
    } ?: throw PatchException("SendService.onStartJob was not found")

    onStartJob.addInstructions(
        0,
        """
            const/4 v0, 0x0
            return v0
        """,
    )
}

private fun removeTelemetryFromManifest() {
    resourceXml("AndroidManifest.xml").use { manifest ->
        val application = manifest.elements("application").first()
        var removed = 0

        TELEMETRY_COMPONENTS.forEach { (tag, names) ->
            val found = application.children(tag).filter { it.attribute("android:name") in names }
            found.forEach { it.remove() }
            removed += found.size
        }

        manifest.root.children("uses-permission")
            .filter { it.attribute("android:name") in TELEMETRY_PERMISSIONS }
            .forEach {
                it.remove()
                removed++
            }

        manifest.root.children("queries").forEach { queries ->
            val found = queries.children("provider").filter { it.attribute("android:name") in TELEMETRY_QUERIES }
            found.forEach { it.remove() }
            removed += found.size
        }

        if (removed == 0) throw PatchException("No telemetry manifest entry was found")

        // Otherwise WebView (login, Alice) would still report metrics and check URLs with Google.
        mapOf(
            "android.webkit.WebView.MetricsOptOut" to "true",
            "android.webkit.WebView.EnableSafeBrowsing" to "false",
        ).forEach { (key, value) ->
            application.children("meta-data").filter { it.attribute("android:name") == key }.forEach { it.remove() }
            application.appendChild("meta-data") {
                setAttribute("android:name", key)
                setAttribute("android:value", value)
            }
        }
        logger.info("Removed $removed telemetry manifest entries")
    }
}
