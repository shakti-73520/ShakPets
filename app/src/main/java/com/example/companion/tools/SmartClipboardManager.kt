/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Patterns
import com.example.data.PetPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ClipboardItemKind(val emoji: String, val actionLabel: String?) {
    URL("🌐", "Open"),
    PHONE("📞", "Dial"),
    EMAIL("✉️", "Mail"),
    ADDRESS("📍", "Map"),
    TEXT("📋", null)
}

data class ClipboardBasketItem(
    val id: Long,
    val text: String,
    val kind: ClipboardItemKind,
    val preview: String,
    val copiedAtMs: Long
)

/**
 * Smart Floating Clipboard Basket:
 * Watches clipboard changes in-memory, classifies links, phone numbers, emails, addresses,
 * and text snippets, and exposes a floating quick-paste pill + 5-item basket.
 */
internal class SmartClipboardManager(private val context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    private val _basket = MutableStateFlow<List<ClipboardBasketItem>>(emptyList())
    val basket: StateFlow<List<ClipboardBasketItem>> = _basket.asStateFlow()

    private val _activePill = MutableStateFlow<ClipboardBasketItem?>(null)
    val activePill: StateFlow<ClipboardBasketItem?> = _activePill.asStateFlow()

    private var expireJob: Job? = null
    private var nextId = 1L
    private var lastCapturedText: String? = null
    private var ignoreNextClipText: String? = null
    private var started = false

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        captureCurrentClipboard(showPill = true)
    }

    fun start() {
        if (started) return
        started = true
        runCatching { clipboard?.addPrimaryClipChangedListener(listener) }
    }

    fun stop() {
        started = false
        expireJob?.cancel()
        expireJob = null
        runCatching { clipboard?.removePrimaryClipChangedListener(listener) }
        _activePill.value = null
    }

    fun captureCurrentClipboard(showPill: Boolean = true): ClipboardBasketItem? {
        if (!PetPreferences.settings.value.companion.smartClipboardEnabled) return null
        val text = runCatching {
            val clip = clipboard?.primaryClip ?: return@runCatching null
            if (clip.itemCount <= 0) return@runCatching null
            clip.getItemAt(0)?.coerceToText(appContext)?.toString()?.trim()
        }.getOrNull() ?: return null

        if (text.isEmpty() || text.length > 2000) return null
        if (text == ignoreNextClipText) {
            ignoreNextClipText = null
            return null
        }
        if (text == lastCapturedText && _basket.value.isNotEmpty()) {
            if (showPill) {
                val existing = _basket.value.first()
                _activePill.value = existing
                scheduleExpire(existing.id)
            }
            return _basket.value.first()
        }

        lastCapturedText = text
        val kind = classify(text)
        val preview = buildPreview(text)
        val item = ClipboardBasketItem(
            id = nextId++,
            text = text,
            kind = kind,
            preview = preview,
            copiedAtMs = System.currentTimeMillis()
        )
        val updated = (listOf(item) + _basket.value.filterNot { it.text == text }).take(5)
        _basket.value = updated
        if (showPill) {
            _activePill.value = item
            scheduleExpire(item.id)
        }
        return item
    }

    fun dismissPill() {
        expireJob?.cancel()
        _activePill.value = null
    }

    fun copyToClipboard(text: String) {
        ignoreNextClipText = text
        runCatching {
            clipboard?.setPrimaryClip(ClipData.newPlainText("Copied Clip", text))
        }
    }

    fun performPrimaryAction(item: ClipboardBasketItem): Boolean {
        val intent = when (item.kind) {
            ClipboardItemKind.URL -> {
                val url = if (item.text.startsWith("http://", true) || item.text.startsWith("https://", true)) {
                    item.text
                } else {
                    "https://${item.text}"
                }
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            ClipboardItemKind.PHONE -> {
                val num = item.text.replace(Regex("[^+0-9]"), "")
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num"))
            }
            ClipboardItemKind.EMAIL -> {
                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${item.text.trim()}"))
            }
            ClipboardItemKind.ADDRESS -> {
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(item.text)}"))
            }
            ClipboardItemKind.TEXT -> null
        } ?: return false

        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun scheduleExpire(itemId: Long) {
        expireJob?.cancel()
        expireJob = scope.launch {
            delay(45_000L)
            if (_activePill.value?.id == itemId) {
                _activePill.value = null
            }
        }
    }

    private fun classify(text: String): ClipboardItemKind {
        val trimmed = text.trim()
        if (Patterns.WEB_URL.matcher(trimmed).matches() ||
            trimmed.startsWith("http://", true) ||
            trimmed.startsWith("https://", true) ||
            trimmed.startsWith("www.", true)
        ) {
            return ClipboardItemKind.URL
        }
        if (Patterns.EMAIL_ADDRESS.matcher(trimmed).matches()) {
            return ClipboardItemKind.EMAIL
        }
        val digitsOnly = trimmed.replace(Regex("[^0-9]"), "")
        if (digitsOnly.length in 7..15 && PHONE_LIKE_REGEX.matches(trimmed)) {
            return ClipboardItemKind.PHONE
        }
        if (trimmed.length in 10..180 && ADDRESS_HINT_REGEX.containsMatchIn(trimmed)) {
            return ClipboardItemKind.ADDRESS
        }
        return ClipboardItemKind.TEXT
    }

    private fun buildPreview(text: String): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= 24) oneLine else oneLine.take(22) + "…"
    }

    private companion object {
        val PHONE_LIKE_REGEX = Regex("^[+]?[0-9][0-9\\s().\\-]{5,19}[0-9]$")
        val ADDRESS_HINT_REGEX = Regex(
            "(?i)\\b(?:street|st\\.?|road|rd\\.?|avenue|ave\\.?|boulevard|blvd\\.?|lane|ln\\.?|drive|dr\\.?|nagar|colony|sector|block|phase|floor|apt|flat|pincode|zip)\\b"
        )
    }
}
