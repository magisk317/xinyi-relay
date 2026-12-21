package io.github.magisk317.relay.xp.notification

import io.github.magisk317.smscode.rule.model.SmsCodeParseSource
import io.github.magisk317.smscode.rule.notification.NotificationSmsCodeRules
import java.util.Locale

/**
 * Host adapter over the smscode rule engine for notification-sourced content.
 *
 * Decides whether a capture came from a telephony SMS package, extracts the
 * verification code with the notification keyword vocabulary and resolves the
 * company label shown to the user.
 */
object SmsCodeNotificationAnalyzer {

    fun isTelephonySmsPackage(packageName: String): Boolean {
        val normalized = packageName.lowercase(Locale.ROOT)
        if (normalized in TELEPHONY_SMS_PACKAGE_ALLOWLIST) return true
        return normalized.contains("telephony")
    }

    fun extractCode(
        content: String,
        source: SmsCodeParseSource?,
    ): String {
        return NotificationSmsCodeRules.extractCode(content, source)
    }

    fun resolveCompanyLabel(
        title: String,
        body: String,
        expandedText: String,
        tickerText: String,
        fallbackLabel: String,
    ): String {
        val content = io.github.magisk317.xposed.capture.NotificationContentResolver.combinedContent(
            title = title,
            body = body,
            tickerText = tickerText,
            expandedText = expandedText,
        )
        val company = extractCompanyCandidates(content).firstOrNull().orEmpty().trim()
        if (company.isNotBlank()) return company
        return title.trim().takeIf { it.isNotBlank() } ?: fallbackLabel
    }

    private fun extractCompanyCandidates(content: String): List<String> {
        return COMPANY_PATTERN.findAll(content)
            .map { it.value.trim() }
            .filter { it.isNotBlank() }
            .toList()
    }

    private val TELEPHONY_SMS_PACKAGE_ALLOWLIST = setOf(
        "com.android.phone",
        "com.android.providers.telephony",
        "com.android.mms",
        "com.android.messaging",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.textra",
    )
    private val COMPANY_PATTERN = Regex("(?<=【)[^】]+(?=】)|(?<=\\[)[^]]+(?=])")
}
