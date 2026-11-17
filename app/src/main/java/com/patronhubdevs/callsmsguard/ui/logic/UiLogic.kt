package com.patronhubdevs.callsmsguard.ui.logic

import com.patronhubdevs.callsmsguard.core.call.BlockMode
import com.patronhubdevs.callsmsguard.core.call.CountryFilterMode
import com.patronhubdevs.callsmsguard.core.number.CallingCodes
import com.patronhubdevs.callsmsguard.core.mms.MmsStatus
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.CapabilityStatus
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatus
import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.settings.AppSettings
import com.patronhubdevs.callsmsguard.core.threat.Verdict
import java.net.URLDecoder

/*
 * Pure presentation logic. Nothing in this file touches Android, so every function is unit-tested
 * on the JVM. Composables and ViewModels only format and display what these functions return.
 */

enum class BadgeKind { OK, WARN, DANGER, NEUTRAL }

data class CodesResult(val codes: Set<String>, val invalid: List<String>)

/** Parses "+7, 234 81" into calling codes, reporting entries that are not real country codes. */
fun parseCallingCodes(input: String): CodesResult {
    val codes = LinkedHashSet<String>()
    val invalid = ArrayList<String>()
    for (token in input.split(',', ' ', ';', '\n').map { it.trim().removePrefix("+") }.filter { it.isNotEmpty() }) {
        if (token.all { it.isDigit() } && CallingCodes.isKnown(token)) codes.add(token) else invalid.add(token)
    }
    return CodesResult(codes, invalid)
}

sealed interface HomeCodeResult {
    data class Valid(val code: String?, val label: String?) : HomeCodeResult
    data class Invalid(val message: String) : HomeCodeResult
}

/** Blank clears the home country; otherwise the code must be a known calling code. */
fun validateHomeCode(input: String): HomeCodeResult {
    val t = input.trim().removePrefix("+")
    if (t.isEmpty()) return HomeCodeResult.Valid(null, null)
    if (!t.all { it.isDigit() } || !CallingCodes.isKnown(t)) return HomeCodeResult.Invalid("+$t is not a known country calling code.")
    return HomeCodeResult.Valid(t, CallingCodes.label(t))
}

fun describeRule(rule: NumberRule): String {
    val shown = rule.pattern.removePrefix("a:")
    val kind = if (rule.kind == MatchKind.PREFIX) "Starts with" else "Exactly"
    return "$kind $shown"
}

fun relativeTime(thenMillis: Long, nowMillis: Long): String {
    val diff = nowMillis - thenMillis
    return when {
        diff < 0 -> "just now"
        diff < 60_000 -> "just now"
        diff < 3_600_000 -> "${diff / 60_000} min ago"
        diff < 86_400_000 -> "${diff / 3_600_000} h ago"
        diff < 7 * 86_400_000L -> "${diff / 86_400_000} d ago"
        else -> "${diff / (7 * 86_400_000L)} wk ago"
    }
}

fun verdictBadge(v: Verdict): BadgeKind = when (v) {
    Verdict.CLEAN -> BadgeKind.OK
    Verdict.SUSPICIOUS -> BadgeKind.WARN
    Verdict.HIGH_RISK -> BadgeKind.DANGER
}

fun statusBadge(s: ProtectionStatus): BadgeKind = when (s) {
    ProtectionStatus.ACTIVE -> BadgeKind.OK
    ProtectionStatus.DISABLED_BY_USER -> BadgeKind.WARN
    ProtectionStatus.ROLE_REQUIRED -> BadgeKind.WARN
    ProtectionStatus.UNSUPPORTED -> BadgeKind.NEUTRAL
}

fun statusLabel(s: ProtectionStatus): String = when (s) {
    ProtectionStatus.ACTIVE -> "Active"
    ProtectionStatus.DISABLED_BY_USER -> "Turned off"
    ProtectionStatus.ROLE_REQUIRED -> "Not active"
    ProtectionStatus.UNSUPPORTED -> "Unavailable"
}

data class OverallStatus(val headline: String, val detail: String, val kind: BadgeKind)

/** One honest summary line over both capabilities. */
fun overallStatus(call: CapabilityStatus, sms: CapabilityStatus): OverallStatus {
    val active = listOf(call, sms).count { it.isActive }
    return when (active) {
        2 -> OverallStatus("Calls and messages are protected", "Both protections are running on this device.", BadgeKind.OK)
        1 -> {
            val missing = if (call.isActive) sms else call
            OverallStatus("Partly protected", missing.headline + ". " + missing.detail, BadgeKind.WARN)
        }
        else -> OverallStatus("Not protected yet", "Neither calls nor messages are being screened. Grant the Android roles below to start.", BadgeKind.DANGER)
    }
}

/** Short plain-language lines for the dashboard's configuration card. */
fun configSummary(s: AppSettings): List<String> = buildList {
    add(
        "Blocked calls are " + if (s.blockMode == BlockMode.SILENCE) "silenced (still in your call log)" else "rejected (still in your call log)",
    )
    add(if (s.blockHiddenNumbers) "Withheld numbers are blocked" else "Withheld numbers are allowed")
    when (s.countryFilterMode) {
        CountryFilterMode.OFF -> add("No country filter")
        CountryFilterMode.BLOCK_LISTED -> add("Blocking calls from " + s.countryCodes.joinToString { "+$it" }.ifEmpty { "no countries yet" })
        CountryFilterMode.ALLOW_ONLY_LISTED -> add("Only allowing calls from " + s.countryCodes.joinToString { "+$it" }.ifEmpty { "no countries (all blocked)" })
    }
    add(if (s.repeatedEnabled) "Repeated callers: ${s.repeatedThreshold} calls in ${s.repeatedWindowMinutes} min" else "Repeated-call detection is off")
    add(if (s.quarantineThreshold == Verdict.SUSPICIOUS) "Quarantine suspicious and high-risk messages" else "Quarantine high-risk messages only")
    add(if (s.homeCallingCode != null) "Home country code +${s.homeCallingCode}" else "Home country code not set")
}

data class ComposeTarget(val number: String, val body: String?, val numbers: List<String> = listOf(number), val subject: String? = null)

/** Parses sms:/smsto:/mms:/mmsto: URIs, e.g. "sms:+8190123?body=Hi%20there". */
fun parseComposeUri(uri: String?): ComposeTarget? {
    if (uri == null) return null
    val scheme = uri.substringBefore(':', "").lowercase()
    if (scheme !in setOf("sms", "smsto", "mms", "mmsto")) return null
    val rest = uri.substringAfter(':').removePrefix("//")
    val numbers = rest.substringBefore('?').split(',', ';').map { decode(it).trim() }.filter { it.isNotEmpty() }
    if (numbers.isEmpty()) return null
    val query = rest.substringAfter('?', "").split('&')
    val body = query.firstOrNull { it.startsWith("body=") }?.removePrefix("body=")?.let { decode(it) }
    val subject = query.firstOrNull { it.startsWith("subject=") }?.removePrefix("subject=")?.let { decode(it) }
    return ComposeTarget(numbers.first(), body, numbers, subject)
}

private fun decode(s: String): String = try {
    URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
} catch (e: IllegalArgumentException) {
    s
}

fun clampStep(value: Int, delta: Int, min: Int, max: Int): Int = (value + delta).coerceIn(min, max)

/** Status line for the lite edition, which has no SMS capability to report on. */
fun overallStatusCallsOnly(call: CapabilityStatus): OverallStatus = if (call.isActive) {
    OverallStatus("Calls are protected", "Incoming calls are checked on this device. This edition has no SMS access; you can still check any message with the manual scanner.", BadgeKind.OK)
} else {
    OverallStatus("Call protection is not active", call.detail, if (call.status == ProtectionStatus.UNSUPPORTED) BadgeKind.NEUTRAL else BadgeKind.DANGER)
}

/** Plain-language disclosure shown BEFORE the system role dialog, so consent is informed. */
fun roleDisclosure(capability: Capability): String = when (capability) {
    Capability.CALL_SCREENING ->
        "To block calls, Android lets only the app you choose as your call-screening app see the number of each incoming call. " +
            "This app checks the number against your own rules on this device, then answers Android. " +
            "It does not read your call log, does not record calls and never sends numbers anywhere (it has no internet permission). " +
            "You can change this any time in Android settings."
    Capability.SMS ->
        "To filter messages, Android requires this app to become your default SMS app. It will then receive and store your text messages, " +
            "check them on this device, and hold suspicious ones in an encrypted quarantine. Nothing is deleted automatically and nothing leaves " +
            "your phone (no internet permission). Picture messages (MMS) are experimental and OFF by default; they have not been verified with any carrier, " +
            "so until you switch them on in Settings you will not receive picture messages while this app is your default SMS app. " +
            "You can switch back any time in Android settings."
}

/** One-line state shown under a picture message, or null when nothing needs saying. */
fun mmsStatusLabel(status: MmsStatus, error: String?): String? = when (status) {
    MmsStatus.DOWNLOAD_PENDING -> "Waiting to download" + (error?.let { ": $it" } ?: "")
    MmsStatus.DOWNLOADING -> "Downloading\u2026"
    MmsStatus.DOWNLOAD_FAILED -> "Could not download" + (error?.let { ": $it" } ?: "")
    MmsStatus.SENDING -> "Sending\u2026" + (error?.let { " ($it)" } ?: "")
    MmsStatus.SEND_FAILED -> "Not sent" + (error?.let { ": $it" } ?: "")
    MmsStatus.HELD -> "Held for review"
    MmsStatus.SENT -> "Sent"
    MmsStatus.RECEIVED -> error // e.g. "1 attachment(s) were too large"
}

fun mmsNeedsRetryButton(status: MmsStatus): Boolean = status == MmsStatus.DOWNLOAD_FAILED || status == MmsStatus.SEND_FAILED

fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0)
}
