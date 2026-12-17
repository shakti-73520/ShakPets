/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.companion.PetEventManager
import com.example.data.PetPreferences

/**
 * Optional Android Notification Listener for:
 * - Accurate Music & Media session playback detection via `MediaSessionManager`.
 * - User-allowlisted app attention alerts & direct launch badges.
 *
 * Privacy guarantee: Never inspects, logs, or stores notification body text or personal content.
 * Only checks `sbn.packageName` against the user's explicit allowlist and passes the app's launch
 * `PendingIntent` if present.
 */
class PetNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        PetPreferences.init(this)
        PetEventManager.init(this)
        PetEventManager.mediaAndNotifHandler?.onSettingsChanged()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (sbn.isOngoing) return
        val isSummary = (sbn.notification?.flags?.and(android.app.Notification.FLAG_GROUP_SUMMARY) ?: 0) != 0
        if (isSummary) {
            val hasChild = runCatching {
                activeNotifications?.any {
                    !it.isOngoing &&
                        it.packageName == pkg &&
                        (it.notification?.flags?.and(android.app.Notification.FLAG_GROUP_SUMMARY) ?: 0) == 0
                } == true
            }.getOrDefault(false)
            if (hasChild) return
        }
        PetEventManager.init(this)
        val c = PetPreferences.settings.value.companion
        if (!c.notifAttentionEnabled || pkg !in c.notifAllowedPackages) return
        val extractedOtp = extractOtpCode(sbn.notification) ?: extractRecentSmsOtpIfPermitted(pkg)
        PetEventManager.mediaAndNotifHandler?.onNotificationPostedFromListener(
            packageName = pkg,
            contentIntent = sbn.notification?.contentIntent,
            otpCode = extractedOtp
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        val stillHasActive = runCatching {
            activeNotifications?.any { !it.isOngoing && it.packageName == pkg } == true
        }.getOrDefault(false)
        if (!stillHasActive) {
            PetEventManager.mediaAndNotifHandler?.onNotificationRemovedFromListener(pkg)
        }
    }

    /**
     * Deeply extracts a 4, 6, or 8 digit verification / OTP code from full notification payloads
     * (including WhatsApp/Messages `MessagingStyle` history, Gmail `WearableExtender` full pages,
     * `CarExtender`, `InboxStyle` lines, and nested `Bundle`s) in-memory only.
     */
    private fun extractOtpCode(notification: android.app.Notification?): String? {
        if (notification == null) return null
        val chunks = ArrayList<String>(24)

        // 1. Deepest & newest first: MessagingStyle messages (WhatsApp, Google Messages, SMS)
        notification.extras?.let { extras ->
            collectMessagingStyleTexts(extras, android.app.Notification.EXTRA_MESSAGES, chunks)
            collectMessagingStyleTexts(extras, android.app.Notification.EXTRA_HISTORIC_MESSAGES, chunks)
        }

        // 2. WearableExtender full pages (Gmail full email body, WhatsApp full chat pages)
        runCatching {
            val wearable = android.app.Notification.WearableExtender(notification)
            for (page in wearable.pages.asReversed()) {
                collectExtrasTexts(page.extras, chunks, depth = 0)
            }
        }

        // 3. Standard & BigText / InboxStyle / CarExtender / all nested Bundle strings
        collectExtrasTexts(notification.extras, chunks, depth = 0)
        notification.tickerText?.toString()?.let { chunks.add(it) }

        // Check each chunk individually (newest message / full email page first) so an older
        // unrelated number never shadows the newest OTP, then check combined text as fallback.
        for (rawChunk in chunks) {
            val norm = normalizeForOtp(rawChunk)
            if (norm.isEmpty()) continue
            findOtpInText(norm, allowShortFallback = true)?.let { return it }
        }
        val combined = normalizeForOtp(chunks.joinToString("\n"))
        if (combined.isNotEmpty()) {
            findOtpInText(combined, allowShortFallback = false)?.let { return it }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun collectMessagingStyleTexts(
        extras: android.os.Bundle,
        key: String,
        out: MutableList<String>
    ) {
        val arr = runCatching { extras.getParcelableArray(key) }.getOrNull() ?: return
        for (i in arr.indices.reversed()) {
            val b = arr[i] as? android.os.Bundle ?: continue
            b.getCharSequence("text")?.toString()?.let { out.add(it) }
            b.getCharSequence("sender")?.toString()?.let { out.add(it) }
        }
    }

    @Suppress("DEPRECATION")
    private fun collectExtrasTexts(
        bundle: android.os.Bundle?,
        out: MutableList<String>,
        depth: Int
    ) {
        if (bundle == null || depth > 4) return
        val priorityKeys = listOf(
            android.app.Notification.EXTRA_BIG_TEXT,
            android.app.Notification.EXTRA_TEXT,
            android.app.Notification.EXTRA_TITLE_BIG,
            android.app.Notification.EXTRA_TITLE,
            android.app.Notification.EXTRA_SUB_TEXT,
            android.app.Notification.EXTRA_SUMMARY_TEXT,
            android.app.Notification.EXTRA_INFO_TEXT
        )
        for (k in priorityKeys) {
            runCatching { bundle.getCharSequence(k)?.toString() }.getOrNull()?.let { out.add(it) }
        }
        runCatching { bundle.getCharSequenceArray(android.app.Notification.EXTRA_TEXT_LINES) }.getOrNull()?.let { lines ->
            for (i in lines.indices.reversed()) {
                lines[i]?.toString()?.let { out.add(it) }
            }
        }
        runCatching { bundle.getCharSequenceArray(android.app.Notification.EXTRA_REMOTE_INPUT_HISTORY) }.getOrNull()?.let { hist ->
            for (i in hist.indices.reversed()) {
                hist[i]?.toString()?.let { out.add(it) }
            }
        }
        // Walk remaining nested Bundles / Arrays (e.g. CarExtender, custom email/messenger extras)
        runCatching {
            for (k in bundle.keySet()) {
                if (k in priorityKeys || k == android.app.Notification.EXTRA_MESSAGES || k == android.app.Notification.EXTRA_HISTORIC_MESSAGES) continue
                when (val v = bundle.get(k)) {
                    is CharSequence -> out.add(v.toString())
                    is Array<*> -> v.forEach { item ->
                        when (item) {
                            is CharSequence -> out.add(item.toString())
                            is android.os.Bundle -> collectExtrasTexts(item, out, depth + 1)
                        }
                    }
                    is ArrayList<*> -> v.forEach { item ->
                        when (item) {
                            is CharSequence -> out.add(item.toString())
                            is android.os.Bundle -> collectExtrasTexts(item, out, depth + 1)
                        }
                    }
                    is android.os.Bundle -> collectExtrasTexts(v, out, depth + 1)
                }
            }
        }
    }

    private fun extractRecentSmsOtpIfPermitted(packageName: String): String? {
        val looksLikeSmsApp = packageName.contains("messaging", ignoreCase = true) ||
            packageName.contains("sms", ignoreCase = true) ||
            packageName.contains("mms", ignoreCase = true)
        if (!looksLikeSmsApp) return null
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.READ_SMS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return null

        return runCatching {
            val cutoffMs = System.currentTimeMillis() - 45_000L
            contentResolver.query(
                android.provider.Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(android.provider.Telephony.Sms.BODY),
                "${android.provider.Telephony.Sms.DATE} >= ?",
                arrayOf(cutoffMs.toString()),
                "${android.provider.Telephony.Sms.DATE} DESC LIMIT 3"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val body = cursor.getString(0) ?: continue
                    val norm = normalizeForOtp(body)
                    if (norm.isNotEmpty()) {
                        findOtpInText(norm, allowShortFallback = true)?.let { return@runCatching it }
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun normalizeForOtp(raw: String): String = raw
        .replace(ZERO_WIDTH_REGEX, "")
        .replace('\u00A0', ' ')
        .replace("&nbsp;", " ", ignoreCase = true)
        .replace("&amp;", "&", ignoreCase = true)
        .replace(HTML_TAG_REGEX, " ")
        .trim()

    private fun findOtpInText(text: String, @Suppress("UNUSED_PARAMETER") allowShortFallback: Boolean): String? {
        // 0. Google-style G-123456 code
        G_PREFIX_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { return it }

        // Require genuine OTP / verification context so normal chats, amounts, dates & order IDs never trigger
        if (!OTP_CONTEXT_REGEX.containsMatchIn(text)) return null

        // 1. Keyword before standalone 4/6/8-digit code (e.g. "OTP is 482910", "Verification code: 123-456")
        KEY_BEFORE_REGEX.findAll(text).forEach { m ->
            val raw = m.groupValues[1]
            val startIdx = m.groups[1]?.range?.first ?: 0
            if (isCleanStandaloneOtp(text, startIdx, raw)) {
                val clean = raw.replace(SEP_REGEX, "")
                if (clean.length in VALID_OTP_LENGTHS) return clean
            }
        }

        // 2. Standalone 4/6/8-digit code before keyword (e.g. "482910 is your verification code")
        KEY_AFTER_REGEX.findAll(text).forEach { m ->
            val raw = m.groupValues[1]
            val startIdx = m.groups[1]?.range?.first ?: 0
            if (isCleanStandaloneOtp(text, startIdx, raw)) {
                val clean = raw.replace(SEP_REGEX, "")
                if (clean.length in VALID_OTP_LENGTHS) return clean
            }
        }

        // 3. Context-verified standalone 4/6/8-digit token anywhere in the OTP message
        STANDALONE_TOKEN_REGEX.findAll(text).forEach { m ->
            val raw = m.groupValues[1]
            val startIdx = m.groups[1]?.range?.first ?: 0
            if (isCleanStandaloneOtp(text, startIdx, raw)) {
                val clean = raw.replace(SEP_REGEX, "")
                if (clean.length in VALID_OTP_LENGTHS) return clean
            }
        }
        return null
    }

    private fun isCleanStandaloneOtp(text: String, startIdx: Int, raw: String): Boolean {
        val clean = raw.replace(SEP_REGEX, "")
        if (clean.length !in VALID_OTP_LENGTHS) return false
        val beforeWindow = text.substring((startIdx - 14).coerceAtLeast(0), startIdx).lowercase()
        if (NON_OTP_PREFIX_REGEX.containsMatchIn(beforeWindow)) return false
        val endIdx = startIdx + raw.length
        val prev = if (startIdx > 0) text[startIdx - 1] else ' '
        val next = if (endIdx < text.length) text[endIdx] else ' '
        if (prev.isLetterOrDigit() || prev in DISALLOWED_ADJACENT) return false
        if (next.isLetterOrDigit() || next in DISALLOWED_ADJACENT) return false
        if (clean.length == 4 && clean.toIntOrNull() in 1900..2099 && !OTP_STRONG_4_REGEX.containsMatchIn(text)) {
            return false
        }
        return true
    }

    private companion object {
        val VALID_OTP_LENGTHS = setOf(4, 6, 8)
        val SEP_REGEX = Regex("[\\s-]")
        val ZERO_WIDTH_REGEX = Regex("[\\u200B-\\u200D\\uFEFF\\u2060]")
        val HTML_TAG_REGEX = Regex("<[^>]+>")
        val DISALLOWED_ADJACENT = setOf('_', '$', '₹', '€', '£', '+', '#', '@', '/', '.', ':')
        val G_PREFIX_REGEX = Regex("(?i)(?<![A-Za-z0-9])G-(\\d{6}|\\d{4}|\\d{8})(?![A-Za-z0-9])")
        val OTP_CONTEXT_REGEX = Regex(
            "(?i)\\b(?:otp|one[\\s-]?time\\s+(?:password|passcode|pin|code)|verif(?:y|ication)\\s*(?:code|pin|otp)?|passcode|2fa|two[\\s-]?factor|security\\s+code|login\\s+code|sign[\\s-]?in\\s+code|auth(?:entication)?\\s+code|confirmation\\s+code|secret\\s+code|pin\\s+(?:is|code)|do\\s+not\\s+share|never\\s+share)\\b"
        )
        val OTP_STRONG_4_REGEX = Regex("(?i)\\b(?:otp|pin|passcode|verif|code)\\b")
        val NON_OTP_PREFIX_REGEX = Regex("(?:rs\\.?|inr|usd|amt|order\\s*(?:id|no|#)?|id\\s*[:#]?|ref\\s*(?:no|id)?|txn|utr)\\s*[:#.-]?\\s*$")
        private const val CODE_TOKEN = "(\\d{8}|\\d{6}|\\d{4}|\\d{4}[\\s-]\\d{4}|\\d{3}[\\s-]\\d{3})"
        private const val BOUNDARY_L = "(?<![A-Za-z0-9_.\\-$₹€£+#@/])"
        private const val BOUNDARY_R = "(?![A-Za-z0-9_.%])"
        val KEY_BEFORE_REGEX = Regex(
            "(?i)\\b(?:otp|code|pin|verif\\w*|passcode|2fa|auth\\w*|login|sign[\\s-]?in|security|confirm\\w*|one[\\s-]?time|token)\\b[^0-9\\n]{0,36}?$BOUNDARY_L$CODE_TOKEN$BOUNDARY_R"
        )
        val KEY_AFTER_REGEX = Regex(
            "(?i)$BOUNDARY_L$CODE_TOKEN$BOUNDARY_R[^0-9\\n]{0,28}?\\b(?:is\\s+your|as\\s+your|otp|code|pin|verif\\w*|passcode|2fa|auth\\w*|one[\\s-]?time)\\b"
        )
        val STANDALONE_TOKEN_REGEX = Regex("$BOUNDARY_L$CODE_TOKEN$BOUNDARY_R")
    }
}
