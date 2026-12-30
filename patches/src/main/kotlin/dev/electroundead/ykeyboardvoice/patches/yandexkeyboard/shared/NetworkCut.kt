/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Yandex Keyboard patches for Morphe Patcher.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.shared

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.util.proxy.mutableTypes.encodedValue.MutableStringEncodedValue
import dev.electroundead.ykeyboardvoice.patches.yandexkeyboard.util.stringValue
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue

/**
 * Sink for cut-off URLs: loopback discard port. Nothing listens on port 9, so connects
 * fail immediately instead of hanging, and nothing leaves the device. Plain 127.0.0.1
 * on 80/443 is deliberately avoided - a local VPN or proxy app could own those ports
 * and happily forward the traffic onwards.
 */
internal const val DEAD_HOST = "127.0.0.1:9"

/**
 * A server to cut: host (any subdomain counts) plus an optional path prefix, so one
 * shared host can be cut feature by feature. A trailing dot in the host means "any
 * top-level domain follows" (`passport.yandex.` cuts every TLD variant).
 */
internal data class Endpoint(val host: String, val path: String = "") {
    override fun toString() = host + path
}

/** Parse `host/path` literals into [Endpoint]s; a bare `host` gets an empty path. */
internal fun endpoints(vararg values: String) = values.map { value ->
    val slash = value.indexOf('/')
    if (slash < 0) Endpoint(value) else Endpoint(value.substring(0, slash), value.substring(slash))
}

private const val HOST_CHARS = """[^/?#\s"'\\<>]"""

/** Matches `scheme://[sub.]host[:port]` plus the path prefix; capture group 1 is the scheme. */
private fun Endpoint.urlPattern(): Regex {
    val boundary = if (path.isEmpty()) """(?=[/?#\s"'\\<>]|$)""" else "(?=${Regex.escape(path)})"
    val tldTail = if (host.endsWith(".")) "$HOST_CHARS*" else ""
    return Regex(
        """((?:https?|wss?)://)(?:$HOST_CHARS*\.)?${Regex.escape(host)}$tldTail(?::\d+)?$boundary""",
        RegexOption.IGNORE_CASE,
    )
}

/** Point every URL belonging to [cut] inside [text] at [DEAD_HOST]. */
internal fun cutUrlsIn(text: String, cut: List<Endpoint>): String {
    var result = text
    for (endpoint in cut) {
        result = endpoint.urlPattern().replace(result) { it.groupValues[1] + DEAD_HOST }
        if (endpoint.path.isEmpty() && result.equals(endpoint.host, ignoreCase = true)) {
            result = DEAD_HOST
        }
    }
    return result
}

private fun String.mentionsAny(cut: List<Endpoint>): Boolean =
    cut.any { contains(it.host, ignoreCase = true) }

/** All string constants of a class: instruction literals plus static field initializers. */
private fun ClassDef.allStrings(): Sequence<String> {
    val fromCode = methods.asSequence().flatMap { method ->
        method.implementation?.instructions?.asSequence()?.mapNotNull { it.stringValue() }
            ?: emptySequence()
    }
    val fromFields = staticFields.asSequence()
        .mapNotNull { (it.initialValue as? StringEncodedValue)?.value }
    return fromCode + fromFields
}

internal fun ClassDef.hasString(value: String): Boolean = allStrings().any { it == value }

/**
 * Apply [rewrite] to every string constant of the classes accepted by [filter] and count
 * the changes. Shared engine behind the two public passes below.
 */
private fun rewriteClassStrings(filter: (ClassDef) -> Boolean, rewrite: (String) -> String): Int {
    val targets = mutableListOf<String>()
    classDefForEach { classDef -> if (filter(classDef)) targets += classDef.type }

    var changed = 0
    for (type in targets) {
        val mutableClass = mutableClassDefBy(type)
        for (method in mutableClass.methods) {
            val instructions = method.implementation?.instructions?.toList() ?: continue
            for ((index, instruction) in instructions.withIndex().reversed()) {
                val literal = instruction.stringValue() ?: continue
                val replaced = rewrite(literal)
                if (replaced == literal) continue
                val register = (instruction as OneRegisterInstruction).registerA
                method.replaceInstruction(index, "const-string/jumbo v$register, ${replaced.quotedForSmali()}")
                changed++
            }
        }
        for (field in mutableClass.staticFields) {
            val value = field.initialValue as? MutableStringEncodedValue ?: continue
            val replaced = rewrite(value.value)
            if (replaced != value.value) {
                value.setValue(replaced)
                changed++
            }
        }
    }
    return changed
}

/**
 * Redirect the URLs of [cut] wherever they appear in code. Scheme and path survive,
 * so the app still builds a valid URL and fails with a plain I/O error locally.
 */
internal fun cutUrlsInCode(cut: List<Endpoint>): Int =
    rewriteClassStrings(
        filter = { classDef -> classDef.allStrings().any { it.mentionsAny(cut) } },
        rewrite = { cutUrlsIn(it, cut) },
    )

/** Hosts that stay: loopback and XML namespace identifiers, never real servers. */
private val KEPT_HOSTS = setOf(
    "localhost", "127.0.0.1", "schemas.android.com", "www.w3.org", "xml.org", "xmlpull.org", "ns.adobe.com",
)

private val ANY_URL = Regex("""((?:https?|wss?)://)($HOST_CHARS+)""", RegexOption.IGNORE_CASE)

private val BARE_HOST = Regex(
    """^(?:[a-z0-9-]+|%s)(?:\.(?:[a-z0-9-]+|%s))*\.(?:ru|net|com|io|org|by|kz|ua|tr|uz|az|am|ge|%s)(?::\d+)?$""",
)

/**
 * Redirect every server address in [text]: the host of each URL (except [KEPT_HOSTS]),
 * or [DEAD_HOST] for the whole string when it is a bare host name. A URL ending right
 * after its host keeps the old host as path, because code may append the rest of the
 * address at runtime (`"https://yx" + id + ".oauth.yandex.ru"`).
 */
internal fun cutAllUrlsIn(text: String): String {
    if (BARE_HOST.matches(text)) return DEAD_HOST
    return ANY_URL.replace(text) { match ->
        val host = match.groupValues[2]
        when {
            host.substringBefore(':').lowercase() in KEPT_HOSTS || host.startsWith(DEAD_HOST) ->
                match.value
            match.range.last == text.lastIndex ->
                match.groupValues[1] + DEAD_HOST + "/" + host
            else ->
                match.groupValues[1] + DEAD_HOST
        }
    }
}

/**
 * Redirect every server address (see [cutAllUrlsIn]) in the classes accepted by
 * [filter]. For code that assembles URLs from parts at runtime, where enumerating
 * exact endpoints would miss combinations.
 */
internal fun cutAllUrlsInClasses(filter: (ClassDef) -> Boolean): Int =
    rewriteClassStrings(filter = filter, rewrite = ::cutAllUrlsIn)

/** Rewrite [cut] URLs inside the decodable text files of the APK matching [patterns]. */
internal fun cutUrlsInFiles(cut: List<Endpoint>, vararg patterns: String): Int {
    val textExtensions = setOf(".json", ".xml", ".js", ".html", ".txt")
    var changed = 0
    for (path in patterns.flatMap { listDecodableFiles(it) }.distinct()) {
        if (textExtensions.none { path.endsWith(it) }) continue
        val file = resourceFile(path)
        val text = file.readText()
        if (!text.mentionsAny(cut)) continue
        val replaced = cutUrlsIn(text, cut)
        if (replaced != text) {
            file.writeText(replaced)
            changed++
        }
    }
    return changed
}

/** Quote a value as a smali string literal. */
private fun String.quotedForSmali(): String = buildString {
    append('"')
    for (char in this@quotedForSmali) {
        when (char) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char.code < 0x20 || char.code > 0x7e) {
                append("\\u%04x".format(char.code))
            } else {
                append(char)
            }
        }
    }
    append('"')
}
