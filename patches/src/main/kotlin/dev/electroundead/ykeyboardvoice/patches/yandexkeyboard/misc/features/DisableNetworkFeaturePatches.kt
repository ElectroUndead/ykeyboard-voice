/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.misc.features

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Constants.COMPATIBILITY_YANDEX_KEYBOARD
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.Endpoint
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.MenuItem
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.NetworkCut
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.StripItem
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.cutAllUrlsInClasses
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.cutUrlsInCode
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.cutUrlsInFiles
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.disableSettings
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.endpoints
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.forceKeyboardFlags
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.hasString
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.hideKeyboardUi
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardFlagsPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardOfflineGuardPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardSettingsPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.keyboardUiPatch
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared.markNetworkCut
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.instructionsList
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.replaceExactStringConstants
import java.util.logging.Logger

// Nine optional patches, one per server-backed feature. Each points the feature's hosts at a
// dead local port (so nothing leaves the device even if the feature is reached some other
// way), hides the feature where the app has flags for it, and reports its cut to the offline
// guard, which removes INTERNET once every cut has been applied.
private val log = Logger.getLogger("YandexKeyboardFeatures")

internal const val FEATURES_CATEGORY = "Онлайн функции"

// Text carriers that may embed server URLs: asset configs, raw resources and XML.
private val TEXT_FILES = arrayOf("assets/**", "res/raw/**", "res/xml/**")

internal const val SPEECHKIT_DNS_CACHE = "Lru/yandex/speechkit/internal/DnsCache;"

internal val VOICE_ENDPOINTS = endpoints("uniproxy.alice.yandex.net")

internal val ALICE_ENDPOINTS = endpoints(
    "alice.yandex.ru",
    // Search suggest SDK, only used by Alice search.
    "yandex.ru/suggest/",
    "yandex.ru/search",
    "yandex.ru/clck/jsredir",
    "ya.ru/search",
    // Web chat assets.
    "yastatic.net",
)

internal val AI_ENDPOINTS = endpoints(
    "keyboard.yandex.net/gpt/",
    "keyboard.yandex.net/yaart-api/",
)

internal val TRANSLATION_ENDPOINTS = endpoints("translate.yandex.net")

internal val MEDIA_SEARCH_ENDPOINTS = endpoints(
    "keyboard.yandex.net/mobilesearch/",
    "keyboard.yandex.net/api/v1/shedevrum/",
)

internal val ACCOUNT_ENDPOINTS = endpoints(
    "cloud-api.yandex.net",
    "passport.yandex.",
    "passport-test.yandex.",
    "passport-rc.yandex.",
    "passport.yandex.net",
    "mobileproxy.passport.yandex.",
    "yandex-team.ru",
    "yango-team.com",
    "yango.com",
    "oauth.yandex.ru",
    "oauth-test.yandex.ru",
    "oauth-rc.yandex.ru",
    "social.yandex.",
    "social-test.yandex.",
    "id.yandex.",
    "id-test.yandex.",
    "id-rc.yandex.",
    "yandex.%s",
    "ebs.ru",
    "accounts.google.com",
)

internal val PUSH_ENDPOINTS = endpoints(
    "firebaseinstallations.googleapis.com",
    "fcmregistrations.googleapis.com",
)

internal val DOWNLOAD_ENDPOINTS = endpoints(
    "ya-keyboard.s3.yandex.net",
    "keyboard-dicts-c5a9543db72545db.s3.eu-central-1.amazonaws.com",
    "updater.infra.mobile.yandex.net",
    "browser-resources.s3.yandex.net",
    "img-fotki.yandex.ru",
)

private fun cutFeatureServers(feature: String, servers: List<Endpoint>, inFiles: Boolean = true) {
    val inCode = cutUrlsInCode(servers)
    val inFilesCount = if (inFiles) cutUrlsInFiles(servers, *TEXT_FILES) else 0
    if (inCode + inFilesCount == 0) throw PatchException("$feature: no server address was found")
    log.info("$feature: cut $inCode strings and $inFilesCount files")
}

private fun removeManifestPermissions(vararg names: String) {
    resourceXml("AndroidManifest.xml").use { manifest ->
        manifest.root.children("uses-permission")
            .filter { it.attribute("android:name") in names }
            .forEach { it.remove() }
    }
}

val disableVoiceInputPatch = patch(
    name = "Отключить голосовой ввод",
    description = "Убирает кнопку микрофона и голосовой ввод, отключает сервер распознавания речи " +
        "и забирает доступ к микрофону.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)
    dependsOn(keyboardFlagsPatch, keyboardUiPatch, keyboardSettingsPatch)

    execute {
        markNetworkCut(NetworkCut.VOICE)
        cutFeatureServers("Voice input", VOICE_ENDPOINTS)
        // SpeechKit keeps more hosts, some with hard-coded IP addresses (DnsCache), and the speech
        // feedback survey is built from a bare host.
        val scoped = cutAllUrlsInClasses { classDef ->
            classDef.type.startsWith("Lru/yandex/speechkit/") || classDef.hasString("surveys/4005/")
        }
        log.info("Voice input: cut $scoped strings in SpeechKit")
        // Hard-coded IP addresses of the speech servers, used instead of DNS.
        mutableClassDefBy(SPEECHKIT_DNS_CACHE).methods.singleOrNull { it.name == "initHardcodedIps" }
            ?.addInstructions(0, "return-void")
            ?: throw PatchException("SpeechKit DnsCache.initHardcodedIps was not found")
        hideKeyboardUi(strip = setOf(StripItem.VOICE), menu = setOf(MenuItem.VOICE))
        disableSettings(titles = setOf("kb_preference_enable_voice", "kb_preference_voice_punctuation_title"))
        forceKeyboardFlags(
            mapOf(
                "speech_recognition_on_space_enabled" to false,
                "speech_recognition_in_suggest_bar_enabled" to false,
                "speech_recognition_instead_of_search" to false,
                "speech_recognizer_suggest_service_enable" to false,
                "speech_recognizer_agentic_voice_input_v3" to false,
                "speech_recognizer_agentic_voice_input_dictation_in_keyboard" to false,
                "speech_recognizer_agentic_voice_input_onboarding" to false,
                "translate_voice_button" to false,
                "voice_trainer_enabled" to false,
                "show_speech_recognition_feedback_dialog" to false,
                // Platform ASR hands the audio to another app (Google), which sends it to its server.
                "service_degradation_protection_native_asr_default" to false,
            ),
        )
        removeManifestPermissions("android.permission.RECORD_AUDIO", "android.permission.MODIFY_AUDIO_SETTINGS")
    }
}

val disableAlicePatch = patch(
    name = "Отключить Алису",
    description = "Убирает чат и поиск с Алисой и отключает их серверы.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)
    dependsOn(keyboardFlagsPatch, keyboardUiPatch)

    execute {
        markNetworkCut(NetworkCut.ALICE)
        cutFeatureServers("Alice", ALICE_ENDPOINTS)
        // The chat API and the search suggest SDK assemble their URLs at run time
        // (`"https://keyboard.yandex.net/" + "alice" + "/chat?srv=android"`, a bare "yandex.ru" host).
        val scoped = cutAllUrlsInClasses { classDef ->
            classDef.type.startsWith("Lcom/yandex/suggest/") ||
                classDef.type.startsWith("Lru/yandex/androidkeyboard/alice/") ||
                classDef.hasString("/chat?srv=android") ||
                classDef.hasString("keyboard_suggest_alice")
        }
        log.info("Alice: cut $scoped strings in the chat and search code")
        hideKeyboardUi(strip = setOf(StripItem.ALICE, StripItem.SEARCH), menu = setOf(MenuItem.ALICE))
        forceKeyboardFlags(
            mapOf(
                "alice_chat_in_suggest_panel" to 0,
                "alice_chat_in_ai_panel" to 0,
                "alice_chat_suggest_panel_promo_enabled" to false,
                "alice_chat_quark_web_chat" to false,
            ),
        )
    }
}

val disableAiFeaturesPatch = patch(
    name = "Отключить нейро-функции",
    description = "Отключает облачные нейро-функции: исправление, переписывание, эмодзи, поздравления и генерацию " +
        "картинок. Они отправляют набранный текст на сервер. Локальный нейрокорректор продолжает работать.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)
    dependsOn(keyboardFlagsPatch, keyboardUiPatch, keyboardSettingsPatch)

    execute {
        markNetworkCut(NetworkCut.AI)
        cutFeatureServers("AI", AI_ENDPOINTS)
        forceKeyboardFlags(
            mapOf(
                // 0: no request.
                "ai_assistant_fix_suggest_words_count" to 0,
                "ai_assistant_ai_fix_force_mode" to 0,
                "ai_assistant_fix_button_in_suggest_panel" to false,
                "ai_assistant_fix_suggest_in_suggest_panel" to false,
                "ai_assistant_fix_permission_request_enabled" to false,
                "ai_assistant_fix_promo_on_input_changed" to false,
                "ai_assistant_fix_promo_by_schedule" to false,
                "ai_assistant_show_congratulate" to false,
                "ai_assistant_show_congratulate_in_suggest_panel" to false,
                // Draw image, background generation.
                "a13w" to false,
                "b18n" to false,
                // The AI assistant vertical (strip button and big menu entry).
                "a9t" to false,
                // Keep autocorrect on the device.
                "neurocorrect_use_local_model" to true,
            ),
        )
        hideKeyboardUi(strip = setOf(StripItem.AI), menu = setOf(MenuItem.AI_ASSISTANT))
        hideThemeAiBanner()
        disableSettings(
            // Online neurocorrector; the local one keeps working.
            titles = setOf("kb_preference_neurocorrect_online_short"),
            // Background generation in the theme editor.
            routes = setOf("theme_edit_background_generation_query", "theme_edit_background_generation_pictures"),
        )

        // The AI emoji tab in the emoji panel is shown from code whenever the AI is "available";
        // with no width and no click it cannot appear whatever the code does.
        resourceXml("res/layout/kb_libkeyboard_media_navigation_layout.xml").use { layout ->
            val container = layout.elements("FrameLayout")
                .singleOrNull { it.attribute("android:id")?.endsWith("/kb_libkeyboard_emojify_tab_container") == true }
                ?: throw PatchException("AI emoji tab was not found")
            container.setAttribute("android:layout_width", "0dp")
            container.setAttribute("android:layout_marginHorizontal", "0dp")
            container.setAttribute("android:clickable", "false")
            container.setAttribute("android:focusable", "false")
            // The container does not clip its children; the code only toggles the container.
            container.setAttribute("android:clipChildren", "true")
            container.children.forEach { it.setAttribute("android:visibility", "gone") }
        }
    }
}

val disableTranslationPatch = patch(
    name = "Отключить переводчик",
    description = "Отключает сервер переводчика. Перевод отправляет текст на сервер.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)

    dependsOn(keyboardUiPatch)

    execute {
        markNetworkCut(NetworkCut.TRANSLATION)
        cutFeatureServers("Translation", TRANSLATION_ENDPOINTS)
        hideKeyboardUi(strip = setOf(StripItem.TRANSLATOR), menu = setOf(MenuItem.TRANSLATOR))
    }
}

val disableMediaSearchPatch = patch(
    name = "Отключить поиск GIF и картинок",
    description = "Отключает поиск GIF, картинок и стикеров. Поиск отправляет запрос на сервер.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)
    dependsOn(keyboardFlagsPatch)

    execute {
        markNetworkCut(NetworkCut.MEDIA_SEARCH)
        cutFeatureServers("Media search", MEDIA_SEARCH_ENDPOINTS)
        forceKeyboardFlags(mapOf("gif_in_emoji_disabled" to true))
    }
}

// Sign-in actions handed to Google Play services (Google account, saved credentials,
// passkeys, SMS code retriever), which would contact Google's servers.
private val ACCOUNT_GMS_STRINGS = listOf(
    "com.google.android.gms.auth.api.signin.service.START",
    "com.google.android.gms.auth.api.identity.service.signin.START",
    "com.google.android.gms.auth.api.identity.service.credentialsaving.START",
    "com.google.android.gms.auth.api.credentials.service.START",
    "com.google.android.gms.auth.api.phone.service.SmsRetrieverApiService.START",
    "com.google.android.gms.fido.fido2.regular.START",
)

private val PASSPORT_SSO_COMPONENTS = setOf(
    "com.yandex.passport.internal.sso.SsoContentProvider",
    "com.yandex.passport.internal.authsdk.AuthSdkProvider",
    "com.yandex.passport.internal.sso.announcing.SsoAnnouncingReceiver",
)

val disableAccountPatch = patch(
    name = "Отключить аккаунт и синхронизацию",
    description = "Отключает вход в Яндекс ID и облачную синхронизацию словаря и настроек.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)
    dependsOn(keyboardSettingsPatch)

    execute {
        markNetworkCut(NetworkCut.ACCOUNT)
        cutFeatureServers("Account", ACCOUNT_ENDPOINTS)
        // Passport assembles many URLs from parts (`"https://yx" + id + ".oauth.yandex.ru"`, bare hosts).
        val scoped = cutAllUrlsInClasses { it.type.startsWith("Lcom/yandex/passport/") }
        log.info("Account: cut $scoped strings in Passport")
        disableSettings(
            titles = setOf(
                "kb_preference_account_title",
                "kb_sync_save_settings",
                "kb_sync_apply_settings_from_other_device",
                "kb_sync_logout",
            ),
            routes = setOf("account"),
        )

        val gms = ACCOUNT_GMS_STRINGS.sumOf { replaceExactStringConstants(it, "dev.electroundead.ykeyboardvoice.yandexkeyboard.ACCOUNT_DISABLED") }
        log.info("Account: cut $gms Google Play services sign-in requests")

        resourceXml("AndroidManifest.xml").use { manifest ->
            val application = manifest.elements("application").first()
            // App Links auto-verification makes the system fetch assetlinks.json from the Passport hosts.
            listOf("activity", "activity-alias").flatMap { application.children(it) }
                .flatMap { it.children("intent-filter") }
                .forEach { it.removeAttribute("android:autoVerify") }
            // Single sign-on: other Yandex apps could read the keyboard's accounts.
            listOf("provider", "receiver").flatMap { application.children(it) }
                .filter { it.attribute("android:name") in PASSPORT_SSO_COMPONENTS }
                .forEach { it.setAttribute("android:exported", "false") }
        }
    }
}

/**
 * Google Play services has its own network access, so a token request handed to it over IPC would
 * still leave the device. Exact matching: `...c2dm.intent.REGISTER` is a prefix of `...REGISTRATION`.
 */
private val PUSH_IPC_STRINGS = listOf(
    "com.google.android.c2dm.intent.REGISTER",
    "com.google.iid.TOKEN_REQUEST",
)

val disablePushPatch = patch(
    name = "Отключить push-уведомления",
    description = "Отключает регистрацию в Firebase и push-уведомления, в том числе запросы через сервисы Google.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)

    execute {
        markNetworkCut(NetworkCut.PUSH)
        cutFeatureServers("Push", PUSH_ENDPOINTS, inFiles = false)
        var ipc = 0
        PUSH_IPC_STRINGS.forEach { ipc += replaceExactStringConstants(it, "dev.electroundead.ykeyboardvoice.yandexkeyboard.PUSH_DISABLED") }
        if (ipc == 0) throw PatchException("No push registration request was found")

        resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.root.children("uses-permission")
                .filter { it.attribute("android:name") == "com.google.android.c2dm.permission.RECEIVE" }
                .forEach { it.remove() }
            val application = manifest.elements("application").first()
            application.children("meta-data")
                .filter { it.attribute("android:name") == "firebase_messaging_auto_init_enabled" }
                .forEach { it.remove() }
            application.appendChild("meta-data") {
                setAttribute("android:name", "firebase_messaging_auto_init_enabled")
                setAttribute("android:value", "false")
            }
        }
    }
}

val disableDownloadsPatch = patch(
    name = "Отключить загрузки",
    description = "Отключает загрузку словарей, конфигурации, обновлений, фонов, тем и стикеров и убирает вкладку " +
        "стикеров. Новые языки нельзя будет скачать, работают только встроенные словари (русский и английский) и темы.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YANDEX_KEYBOARD)
    dependsOn(keyboardOfflineGuardPatch)
    category(FEATURES_CATEGORY)
    dependsOn(keyboardFlagsPatch)

    execute {
        markNetworkCut(NetworkCut.DOWNLOADS)
        cutFeatureServers("Downloads", DOWNLOAD_ENDPOINTS)
        // Update banner and dialog: there is nothing to download.
        forceKeyboardFlags(mapOf("s14r" to false, "s14g" to false))

        // Stickers are images on the download server: the tab could only show empty placeholders. It is
        // switched on from code, so it gets no size and no click instead.
        resourceXml("res/layout/kb_libkeyboard_media_navigation_layout.xml").use { layout ->
            val tab = layout.elements()
                .singleOrNull { it.attribute("android:id")?.endsWith("/kb_libkeyboard_sticker_tab") == true }
                ?: throw PatchException("Sticker tab was not found")
            tab.setAttribute("android:layout_width", "0dp")
            tab.setAttribute("android:layout_marginHorizontal", "0dp")
            tab.setAttribute("android:clickable", "false")
            tab.setAttribute("android:focusable", "false")
            tab.attributeNames.filter { it.endsWith(":kb_base_tab_icon_width") || it.endsWith(":kb_base_tab_icon_height") }
                .forEach { tab.setAttribute(it, "0dp") }
        }
    }
}

/**
 * «Сгенерируйте свой невероятный фон» on the themes screen: a banner drawn right after the «Новая тема» /
 * «Фото на фон» row with a fixed height of 112 dp (`fillMaxWidth().height(112).clip().background().clickable()`).
 * The height becomes 0: the clip hides its content and an empty box cannot be tapped. Skipping its code
 * instead would unbalance the Compose groups.
 */
private fun hideThemeAiBanner() {
    val photoButtonTitle = resourceId(ResourceType.STRING, "kb_theme_editor_image_background_button_text").toInt()
    var rowBuilder: Method? = null
    classDefForEach { classDef ->
        classDef.methods.firstOrNull { method ->
            method.parameterTypes.size == 5 && method.returnType == "V" &&
                method.parameterTypes[0] == method.parameterTypes[1] &&
                method.parameterTypes[1] == method.parameterTypes[2] &&
                method.instructionsList().any { (it as? NarrowLiteralInstruction)?.narrowLiteral == photoButtonTitle }
        }?.let { rowBuilder = it }
    }
    val builder = rowBuilder ?: throw PatchException("Theme buttons row was not found")
    val mutable = mutableClassDefBy(builder.definingClass)
        .methods.single { it.name == builder.name && it.parameterTypes == builder.parameterTypes }
    val instructions = mutable.instructionsList()
    // 112.0f, the only such literal in the method.
    val heights = instructions.withIndex().filter { (_, insn) ->
        insn.opcode == Opcode.CONST_HIGH16 && (insn as NarrowLiteralInstruction).narrowLiteral == 0x42e00000
    }
    val (index, insn) = heights.singleOrNull() ?: throw PatchException("Banner height was not found (${heights.size})")
    val register = (insn as OneRegisterInstruction).registerA
    mutable.replaceInstruction(index, "const/high16 v$register, 0x0")
}
