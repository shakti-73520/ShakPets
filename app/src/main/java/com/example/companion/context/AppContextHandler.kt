/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.context

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import com.example.companion.PetPriorityResolver
import com.example.companion.PetReactionController
import com.example.companion.ReminderEventHandler
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.PetSim
import com.example.pet.Trick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.random.Random

/**
 * Observes foreground app category (via optional `PACKAGE_USAGE_STATS`) and late-night hours
 * so the pet reacts naturally when reading, gaming/watching video, or scrolling late at night.
 */
internal class AppContextHandler(
    private val context: Context,
    private val priorityResolver: PetPriorityResolver,
    private val reactionController: PetReactionController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null
    private var sim: PetSim? = null
    private var screenOn = true
    private var lastCategory = ForegroundAppCategory.OTHER
    private var lastPackage = ""
    private var lastCategoryReactionMs = 0L
    private var lastLateNightReactionMs = 0L

    fun start(petSim: PetSim) {
        sim = petSim
        restartLoopIfNeeded()
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        sim = null
    }

    fun onScreenStateChanged(on: Boolean) {
        screenOn = on
        if (on) restartLoopIfNeeded() else {
            pollJob?.cancel()
            pollJob = null
        }
    }

    fun onSettingsUpdated() {
        restartLoopIfNeeded()
    }

    private fun restartLoopIfNeeded() {
        pollJob?.cancel()
        pollJob = null
        val s = PetPreferences.settings.value.companion.appContext
        if (!s.enabled || !screenOn || sim == null) return

        pollJob = scope.launch {
            while (isActive) {
                evaluateContext()
                delay(22_000L)
            }
        }
    }

    private fun evaluateContext() {
        val pet = sim ?: return
        val cfg = PetPreferences.settings.value.companion.appContext
        if (!cfg.enabled || !screenOn || pet.held || pet.sleeping || pet.musicDancing) return
        if (pet.trick == Trick.BATHROOM_PEE || pet.trick == Trick.BATHROOM_POOP) return

        val nowMs = System.currentTimeMillis()
        val cooldownMs = cfg.cooldownMin * 60_000L

        // 1. Late-night scrolling check (works even without UsageStats permission)
        if (cfg.lateNightReactionEnabled && isLateNight(cfg.lateNightStartHour, cfg.lateNightEndHour)) {
            if (nowMs - lastLateNightReactionMs >= maxOf(cooldownMs, 15 * 60_000L)) {
                lastLateNightReactionMs = nowMs
                triggerLateNightReaction(pet)
                return
            }
        }

        // 2. Foreground app category check (only when PACKAGE_USAGE_STATS is granted)
        if (!ReminderEventHandler.hasUsageStatsPermission(context)) return
        val fgPkg = queryForegroundPackage() ?: return
        if (fgPkg == context.packageName) return

        val category = classifyPackage(fgPkg)
        val changed = fgPkg != lastPackage || category != lastCategory
        lastPackage = fgPkg
        lastCategory = category

        if (!changed || nowMs - lastCategoryReactionMs < cooldownMs) return

        when (category) {
            ForegroundAppCategory.READING_BROWSER -> if (cfg.readingReactionEnabled) {
                lastCategoryReactionMs = nowMs
                triggerReadingReaction(pet)
            }
            ForegroundAppCategory.GAMING_VIDEO -> if (cfg.gamingVideoReactionEnabled) {
                lastCategoryReactionMs = nowMs
                triggerGamingVideoReaction(pet)
            }
            ForegroundAppCategory.OTHER -> Unit
        }
    }

    private fun triggerReadingReaction(pet: PetSim) {
        if (pet.boundsW <= 0f || pet.boundsH <= 0f) return
        // Move gently to a side edge to peek without blocking text.
        val peekRight = pet.x >= pet.boundsW * 0.5f
        val targetX = if (peekRight) pet.boundsW - pet.r * 1.45f else pet.r * 1.45f
        val targetY = pet.y.coerceIn(pet.r * 2.2f, pet.boundsH * 0.45f)
        pet.vx = (targetX - pet.x) * 1.2f
        pet.vy = (targetY - pet.y) * 1.2f
        pet.setMood(Mood.THINKING, 3.2f)
        if (pet.trick == Trick.NONE) pet.startTrick(Trick.LOOK_AROUND)
        val line = listOf(
            "Ooh, what are we reading? 📖",
            "I'll peek quietly from the side! 👀",
            "Take your time, I'm reading along~ ✨"
        ).random()
        pet.say(line, 2.5f)
    }

    private fun triggerGamingVideoReaction(pet: PetSim) {
        if (pet.boundsW <= 0f || pet.boundsH <= 0f) return
        // Tuck neatly to the nearest corner so center screen stays completely clear.
        val goRight = pet.x >= pet.boundsW * 0.5f
        val goBottom = pet.y >= pet.boundsH * 0.5f
        val cornerX = if (goRight) pet.boundsW - pet.r * 1.5f else pet.r * 1.5f
        val cornerY = if (goBottom) pet.boundsH - pet.r * 1.8f else pet.r * 2.1f
        pet.vx = (cornerX - pet.x) * 1.4f
        pet.vy = (cornerY - pet.y) * 1.4f
        pet.setMood(Mood.HAPPY, 2.5f)
        if (pet.trick == Trick.NONE) pet.startTrick(Trick.HOP)
        if (Random.nextFloat() < 0.55f) {
            pet.say("I'll cheer from the corner! 🎮🍿", 2.1f)
        }
    }

    private fun triggerLateNightReaction(pet: PetSim) {
        pet.setMood(Mood.NORMAL, 3.0f)
        if (pet.trick == Trick.NONE) pet.startTrick(Trick.YAWN)
        val line = listOf(
            "*yawn* It's getting late… time to rest soon? 🌙💤",
            "Late-night scrolling? Don't forget to sleep! 😴✨",
            "My eyes are getting heavy too… 🌙🥱"
        ).random()
        pet.say(line, 3.2f)
    }

    private fun isLateNight(startHour: Int, endHour: Int): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (startHour > endHour) {
            hour >= startHour || hour < endHour
        } else {
            hour in startHour until endHour
        }
    }

    private fun queryForegroundPackage(): String? = runCatching {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return@runCatching null
        val end = System.currentTimeMillis()
        val start = end - 90_000L
        val events = usm.queryEvents(start, end)
        val ev = UsageEvents.Event()
        var latestPkg: String? = null
        var latestTs = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            val isResumed = ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                (Build.VERSION.SDK_INT < 29 && ev.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
            if (isResumed && ev.timeStamp >= latestTs && !ev.packageName.isNullOrBlank()) {
                latestTs = ev.timeStamp
                latestPkg = ev.packageName
            }
        }
        latestPkg
    }.getOrNull()

    private fun classifyPackage(pkg: String): ForegroundAppCategory {
        val lower = pkg.lowercase()
        val browserOrReader = listOf(
            "chrome", "browser", "firefox", "mozilla", "opera", "brave", "edge", "duckduckgo",
            "vivaldi", "kiwi", "kindle", "pocket", "medium", "reddit", "epub", "reader", "pdf",
            "notion", "obsidian", "wikipedia", "wattpad", "webtoon"
        )
        if (browserOrReader.any { lower.contains(it) }) {
            return ForegroundAppCategory.READING_BROWSER
        }

        val videoOrGame = listOf(
            "youtube", "netflix", "primevideo", "disney", "twitch", "vlc", "mxplayer", "tiktok",
            "musically", "hulu", "crunchyroll", "hotstar", "jiocinema", "bilibili", "pubg",
            "mobilelegends", "roblox", "minecraft", "genshin", "freefire", "supercell", "clash"
        )
        if (videoOrGame.any { lower.contains(it) }) {
            return ForegroundAppCategory.GAMING_VIDEO
        }

        if (Build.VERSION.SDK_INT >= 26) {
            val cat = runCatching {
                context.packageManager.getApplicationInfo(pkg, 0).category
            }.getOrNull()
            if (cat == ApplicationInfo.CATEGORY_GAME || cat == ApplicationInfo.CATEGORY_VIDEO) {
                return ForegroundAppCategory.GAMING_VIDEO
            }
            if (cat == ApplicationInfo.CATEGORY_NEWS) {
                return ForegroundAppCategory.READING_BROWSER
            }
        }
        return ForegroundAppCategory.OTHER
    }
}
