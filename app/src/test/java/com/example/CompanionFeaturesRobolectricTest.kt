/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.companion.BatteryEventHandler
import com.example.companion.BatteryStatusSnapshot
import com.example.companion.ChargeSpeedEstimate
import com.example.companion.CompanionEventType
import com.example.companion.CompanionSettings
import com.example.companion.EventPriority
import com.example.companion.FocusEventHandler
import com.example.companion.HabitEventHandler
import com.example.companion.MediaAndNotifHandler
import com.example.companion.PetEventManager
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetPriorityResolver
import com.example.companion.PetReactionController
import com.example.companion.PlugType
import com.example.companion.ReminderEventHandler
import com.example.data.PetPreferences
import com.example.pet.MAX_PARTICLES
import com.example.pet.Mood
import com.example.pet.P_CONFETTI
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import com.example.pet.pack.PAnim
import com.example.pet.pack.PBox
import com.example.pet.pack.PFrame
import com.example.pet.pack.PackExt
import com.example.pet.pack.PackManifest
import com.example.pet.pack.PackStates
import com.example.service.PetNotificationListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompanionFeaturesRobolectricTest {

    private lateinit var context: Context
    private lateinit var sim: PetSim
    private lateinit var resolver: PetPriorityResolver
    private lateinit var reactionController: PetReactionController

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PetPreferences.init(context)
        PetPreferences.updateSettings(PetSettings())
        PetPreferences.setSnoozeUntil(0L)
        PetPreferences.saveFocusState(com.example.companion.FocusRuntimeState())
        PetPreferences.saveHabitProgress(com.example.companion.HabitProgress())

        sim = PetSim(3f).apply {
            boundsW = 1080f
            boundsH = 2400f
            x = 540f
            y = 1200f
            greet = false
            time = 10f
        }
        resolver = PetPriorityResolver()
        reactionController = PetReactionController(context, resolver).apply {
            attachSim(sim)
        }
    }

    @Test
    fun `companion settings json round-trip preserves all battery and utility settings`() {
        val custom = PetSettings(
            companion = CompanionSettings(
                batteryEnabled = true,
                fullChargeReminder = true,
                chargeTargetPct = 90,
                chargingMilestones = true,
                milestone25 = false,
                milestone50 = true,
                milestone75 = true,
                milestoneTarget = true,
                milestone100 = false,
                lowBatteryAlerts = true,
                lowBatteryLevelPct = 25,
                criticalBatteryAlerts = true,
                tempAlerts = true,
                tempThresholdC = 45,
                chargingEscalation = true,
                escalationIntensity = CompanionSettings.INTENSITY_EXPRESSIVE,
                chargingRepeatMin = 60,
                batterySound = true,
                batteryVibration = false,
                quietHoursEnabled = true,
                quietStartHour = 22,
                quietEndHour = 6,
                focusEnabled = true,
                focusWorkMin = 45,
                focusShortBreakMin = 10,
                focusLongBreakMin = 20,
                focusShowBadge = false,
                timerSound = false,
                countdownDurationSec = 30,
                eyeRestEnabled = true,
                eyeRestIntervalMin = 30,
                eyeRule202020 = false,
                useUsageStatsForEyeRest = true,
                hydrationEnabled = true,
                hydrationIntervalMin = 90,
                hydrationDailyGoal = 10,
                mediaDanceEnabled = true,
                mediaReactiveFx = false,
                notifAttentionEnabled = true,
                notifQuietMode = true,
                notifShowCountBadge = false,
                notifAllowedPackages = setOf("com.whatsapp", "org.telegram.messenger"),
                habitsEnabled = true,
                quickToolsEnabled = false
            )
        )
        val parsed = PetSettings.fromJson(custom.toJson()).companion
        assertEquals(custom.companion, parsed)
    }

    @Test
    fun `battery charger connection reacts once and triggers 4 stage escalation and immediate unplug cleanup`() {
        var latestSnap = BatteryStatusSnapshot()
        val handler = BatteryEventHandler(context, reactionController, resolver) { latestSnap = it }

        val t0 = 1_000_000_000L
        // Initial unplugged state at 60%
        handler.onBatterySnapshot(
            BatteryStatusSnapshot(levelPct = 60, isCharging = false, tempTenthsC = 320, updatedAtMs = t0),
            nowMs = t0
        )
        assertEquals(60, latestSnap.levelPct)
        assertEquals(0, handler.currentEscalationStageForTest())

        // Plug in -> reacts with HAPPY + HOP
        val tPlug = t0 + 10_000L
        handler.onBatterySnapshot(
            BatteryStatusSnapshot(
                levelPct = 60,
                isCharging = true,
                plugType = PlugType.AC,
                speedEstimate = ChargeSpeedEstimate.NORMAL,
                tempTenthsC = 330,
                updatedAtMs = tPlug
            ),
            nowMs = tPlug
        )
        assertEquals(Mood.HAPPY, sim.mood())
        assertEquals(Trick.HOP, sim.trick)
        assertTrue(sim.speechText.contains("Charging time", ignoreCase = true))

        // Repeated identical broadcast should NOT overwrite or duplicate reaction
        sim.speechText = "custom_sentinel"
        handler.onBatterySnapshot(
            BatteryStatusSnapshot(
                levelPct = 61,
                isCharging = true,
                plugType = PlugType.AC,
                speedEstimate = ChargeSpeedEstimate.NORMAL,
                tempTenthsC = 330,
                updatedAtMs = tPlug + 5_000L
            ),
            nowMs = tPlug + 5_000L
        )
        assertEquals("custom_sentinel", sim.speechText)

        // Reach default target 85% -> Stage 1 celebration
        val tTarget = tPlug + 60_000L
        handler.onBatterySnapshot(
            BatteryStatusSnapshot(levelPct = 85, isCharging = true, plugType = PlugType.AC, tempTenthsC = 350, updatedAtMs = tTarget),
            nowMs = tTarget
        )
        assertEquals(1, handler.currentEscalationStageForTest())
        assertEquals(Mood.HAPPY, sim.mood())
        assertTrue(sim.speechText.contains("charged enough", ignoreCase = true))

        // +5 min -> Stage 2 playful THINKING
        handler.advanceTimeForTest(tTarget + 5 * 60_000L)
        assertEquals(2, handler.currentEscalationStageForTest())
        assertEquals(Mood.THINKING, sim.mood())
        assertTrue(sim.speechText.contains("still plugged in", ignoreCase = true))

        // +15 min -> Stage 3 ANGRY
        handler.advanceTimeForTest(tTarget + 15 * 60_000L)
        assertEquals(3, handler.currentEscalationStageForTest())
        assertEquals(Mood.ANGRY, sim.mood())
        assertTrue(sim.speechText.contains("Don't forget to unplug", ignoreCase = true))

        // +30 min -> Stage 4 SURPRISED transitioning to ANGRY persistentMood
        handler.advanceTimeForTest(tTarget + 30 * 60_000L)
        assertEquals(4, handler.currentEscalationStageForTest())
        assertEquals(Mood.SURPRISED, sim.mood())
        assertEquals(Mood.ANGRY, sim.persistentMood)
        assertTrue(sim.speechText.contains("Battery target reached", ignoreCase = true))

        // Immediate Unplug Cancellation (7-point reset)
        val tUnplug = tTarget + 31 * 60_000L
        handler.onBatterySnapshot(
            BatteryStatusSnapshot(levelPct = 90, isCharging = false, plugType = PlugType.NONE, tempTenthsC = 340, updatedAtMs = tUnplug),
            nowMs = tUnplug
        )
        assertEquals(0, handler.currentEscalationStageForTest())
        assertNull(sim.persistentMood)
        assertEquals(Mood.SURPRISED, sim.mood()) // brief unplug ack, urgent angry cleared!
    }

    @Test
    fun `battery milestones fire once per charging session and low battery resets after charging`() {
        val handler = BatteryEventHandler(context, reactionController, resolver) {}
        val t0 = 2_000_000_000L

        // Start charging from 20%
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 20, isCharging = true, plugType = PlugType.USB, updatedAtMs = t0), t0)
        // Cross 25% twice -> recorded once
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 25, isCharging = true, plugType = PlugType.USB, updatedAtMs = t0 + 10_000L), t0 + 10_000L)
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 26, isCharging = true, plugType = PlugType.USB, updatedAtMs = t0 + 20_000L), t0 + 20_000L)
        assertTrue(25 in handler.firedMilestonesForTest())

        // Cross 50% and 75%
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 50, isCharging = true, plugType = PlugType.USB, updatedAtMs = t0 + 30_000L), t0 + 30_000L)
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 75, isCharging = true, plugType = PlugType.USB, updatedAtMs = t0 + 40_000L), t0 + 40_000L)
        assertEquals(setOf(25, 50, 75), handler.firedMilestonesForTest())

        // Unplug & discharge to 20% then 10%
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 20, isCharging = false, updatedAtMs = t0 + 50_000L), t0 + 50_000L)
        assertTrue(20 in handler.firedLowLevelsForTest())
        assertEquals(Mood.SURPRISED, sim.mood())

        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 10, isCharging = false, updatedAtMs = t0 + 60_000L), t0 + 60_000L)
        assertTrue(10 in handler.firedLowLevelsForTest())
        assertEquals(Mood.ANGRY, sim.mood())

        // Re-plug resets firedLowLevels
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 12, isCharging = true, plugType = PlugType.AC, updatedAtMs = t0 + 70_000L), t0 + 70_000L)
        assertTrue(handler.firedLowLevelsForTest().isEmpty())
    }

    @Test
    fun `battery temperature bands map cleanly to thinking dizzy and critical angry without polling`() {
        val handler = BatteryEventHandler(context, reactionController, resolver) {}
        val t0 = 3_000_000_000L

        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 70, isCharging = false, tempTenthsC = 350, updatedAtMs = t0), t0)
        assertEquals(Mood.NORMAL, sim.mood())

        // 42°C -> THINKING
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 70, isCharging = false, tempTenthsC = 420, updatedAtMs = t0 + 5_000L), t0 + 5_000L)
        assertEquals(Mood.THINKING, sim.mood())

        // 46°C -> DIZZY
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 70, isCharging = false, tempTenthsC = 460, updatedAtMs = t0 + 10_000L), t0 + 10_000L)
        assertEquals(Mood.DIZZY, sim.mood())

        // 51°C -> ANGRY + overheat warning
        handler.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 70, isCharging = false, tempTenthsC = 510, updatedAtMs = t0 + 15_000L), t0 + 15_000L)
        assertEquals(Mood.ANGRY, sim.mood())
        assertTrue(sim.speechText.contains("very hot", ignoreCase = true))
    }

    @Test
    fun `priority resolver keeps critical alerts above focus and media dance`() {
        resolver.setMediaDancing(true)
        resolver.setFocusWorking(true)
        assertEquals(EventPriority.CHARGING_MILESTONES, resolver.resolveAmbientState().priority)
        assertTrue(resolver.resolveAmbientState().agentWorking)

        // Overheat & Critical Battery preempt Focus & Media
        resolver.setBatteryStates(overheat = 3)
        assertEquals(EventPriority.BATTERY_OVERHEAT, resolver.resolveAmbientState().priority)
        assertEquals(Mood.ANGRY, resolver.resolveAmbientState().mood)

        resolver.setBatteryStates(critical = true)
        assertEquals(EventPriority.CRITICAL_BATTERY, resolver.resolveAmbientState().priority)
        assertEquals(Mood.SURPRISED, resolver.resolveAmbientState().mood)

        // Clearing battery alerts restores underlying Focus working state
        resolver.clearAllBatteryStates()
        assertTrue(resolver.resolveAmbientState().agentWorking)
        resolver.setFocusWorking(false)
        assertEquals(EventPriority.MEDIA_DANCE, resolver.resolveAmbientState().priority)
    }

    @Test
    fun `picture pet pack mapper falls back safely even on idle-only packs`() {
        val idleAnim = PAnim(
            name = "idle",
            sheet = "sheet.png",
            frameW = 64,
            frameH = 64,
            cols = 1,
            box = PBox(0f, 0f, 64f, 64f),
            frames = listOf(PFrame(0, 150)),
            loop = true
        )
        val minimalManifest = PackManifest(
            id = "minipet",
            name = "Mini",
            author = "",
            license = "",
            source = "",
            pixelArt = false,
            scale = 1,
            canvasW = 64f,
            canvasH = 64f,
            anchorX = 32f,
            baseline = 64f,
            contentBox = PBox(0f, 0f, 64f, 64f),
            animations = mapOf("idle" to idleAnim),
            states = mapOf(PackStates.IDLE to listOf("idle")),
            tiers = emptyMap(),
            minDisplay = emptyMap(),
            autoReturn = emptyMap(),
            playMs = emptyMap(),
            wakeMs = null,
            reactions = emptyMap(),
            roamAnim = null,
            roamFaces = "front",
            sleepAfterMs = null,
            hitBoxes = null,
            idlePool = emptyList(),
            bonus = emptyMap(),
            ext = PackExt.EMPTY,
            warnings = emptyList()
        )
        for (key in PetPackAnimationMapper.UtilityAnimKey.entries) {
            val resolved = PetPackAnimationMapper.resolveForManifest(minimalManifest, key)
            assertEquals("idle", resolved)
        }
    }

    @Test
    fun `saver mode suppresses decorative reactions and quiet hours plus snooze suppress non-critical alerts`() {
        PetPreferences.updateSettings(PetSettings().withPower(PetPower.SAVER))
        val decorSuppressed = reactionController.shouldSuppressForQuietOrSaver(
            PetReactionController.ReactionSpec(
                eventType = CompanionEventType.HABIT_ACHIEVED,
                decorative = true
            ),
            PetPreferences.settings.value
        )
        assertTrue(decorSuppressed)

        // Active snooze suppresses low battery warning, but allows CRITICAL battery
        PetPreferences.updateSettings(PetSettings())
        PetPreferences.setSnoozeUntil(System.currentTimeMillis() + 60_000L)
        assertTrue(
            reactionController.shouldSuppressForQuietOrSaver(
                PetReactionController.ReactionSpec(eventType = CompanionEventType.BATTERY_LOW_WARNING),
                PetPreferences.settings.value
            )
        )
        assertFalse(
            reactionController.shouldSuppressForQuietOrSaver(
                PetReactionController.ReactionSpec(eventType = CompanionEventType.BATTERY_CRITICAL),
                PetPreferences.settings.value
            )
        )
    }

    @Test
    fun `focus hydration and eye rest integrate cleanly with habit streaks and screen state`() {
        val habits = HabitEventHandler(reactionController)
        val focus = FocusEventHandler(context, reactionController, resolver, habits)
        val reminders = ReminderEventHandler(context, reactionController, resolver, habits)

        PetPreferences.updateSettings(
            PetSettings(companion = CompanionSettings(focusEnabled = true, hydrationEnabled = true, eyeRestEnabled = true))
        )

        focus.startFocus(25)
        assertEquals(Mood.THINKING, sim.mood())
        focus.onPhaseCompleted(com.example.companion.FocusPhase.WORK)
        assertEquals(1, PetPreferences.focusState.value.completedToday)
        assertEquals(1, PetPreferences.habitProgress.value.focusDoneToday)

        reminders.logHydrationDrink()
        assertEquals(1, PetPreferences.habitProgress.value.hydrationDoneToday)

        // Screen off pauses Eye Rest checkpoint cleanly
        reminders.start()
        val t1 = System.currentTimeMillis()
        reminders.onScreenStateChanged(false, nowMs = t1 + 5_000L)
        assertEquals(0L, PetPreferences.reminderCheckpoint.value.eyeLastTickMs)
        reminders.onScreenStateChanged(true, nowMs = t1 + 60_000L)
        assertEquals(t1 + 60_000L, PetPreferences.reminderCheckpoint.value.eyeLastTickMs)

        // PetSim deep rest stays wakeable for real companion alerts
        sim.nap()
        assertTrue(sim.sleeping)
        sim.wakeForCompanion()
        assertFalse(sim.sleeping)
    }

    @Test
    fun `notification handler filters strictly to allowlisted packages and omits forbidden permissions`() {
        PetPreferences.updateSettings(
            PetSettings(
                companion = CompanionSettings(
                    notifAttentionEnabled = true,
                    notifAllowedPackages = setOf("com.example.allowed")
                )
            )
        )
        var latestNotifs = emptyList<com.example.companion.PendingAppNotification>()
        val mn = MediaAndNotifHandler(
            context = context,
            reactionController = reactionController,
            priorityResolver = resolver,
            onMediaChanged = {},
            onPendingNotifsChanged = { latestNotifs = it }
        )
        mn.start()

        mn.onNotificationPostedFromListener("com.example.blocked", null)
        assertTrue(latestNotifs.isEmpty())

        mn.onNotificationPostedFromListener("com.example.allowed", null)
        assertEquals(1, latestNotifs.size)
        assertEquals("com.example.allowed", latestNotifs[0].packageName)

        mn.dismissPendingApp("com.example.allowed")
        assertTrue(latestNotifs.isEmpty())

        // Verify Play policy & least-privilege manifest compliance
        val pm = context.packageManager
        val perms = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toSet().orEmpty()
        assertFalse(Manifest.permission.RECORD_AUDIO in perms)
        assertFalse(Manifest.permission.READ_EXTERNAL_STORAGE in perms)
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in perms)
        assertFalse(Manifest.permission.QUERY_ALL_PACKAGES in perms)

        val listenerIntent = Intent("android.service.notification.NotificationListenerService").setPackage(context.packageName)
        val listenerMatch = pm.queryIntentServices(listenerIntent, PackageManager.MATCH_ALL)
            .firstOrNull { it.serviceInfo.name == PetNotificationListener::class.java.name }?.serviceInfo
        assertNotNull(listenerMatch)
        assertEquals(Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE, listenerMatch?.permission)
    }

    @Test
    fun `openPendingApp opts into BAL on API 34+ and falls back to launcher intent for broadcast or canceled PendingIntents`() {
        val targetPkg = "com.example.chatapp"
        val pm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val mainComponent = android.content.ComponentName(targetPkg, "$targetPkg.MainActivity")
        val queryIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(targetPkg)
        }
        val activityInfo = android.content.pm.ActivityInfo().apply {
            packageName = targetPkg
            name = "$targetPkg.MainActivity"
            exported = true
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = targetPkg
                name = "ChatApp"
            }
        }
        val pkgInfo = android.content.pm.PackageInfo().apply {
            packageName = targetPkg
            applicationInfo = activityInfo.applicationInfo
            activities = arrayOf(activityInfo)
        }
        pm.installPackage(pkgInfo)
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            this.activityInfo = activityInfo
        }
        @Suppress("DEPRECATION")
        pm.addResolveInfoForIntent(queryIntent, resolveInfo)
        assertNotNull("Expected PackageManager launch intent to resolve", context.packageManager.getLaunchIntentForPackage(targetPkg))

        PetPreferences.updateSettings(
            PetSettings(
                companion = CompanionSettings(
                    notifAttentionEnabled = true,
                    notifAllowedPackages = setOf(targetPkg)
                )
            )
        )
        var latestNotifs = emptyList<com.example.companion.PendingAppNotification>()
        val mn = MediaAndNotifHandler(
            context = context,
            reactionController = reactionController,
            priorityResolver = resolver,
            onMediaChanged = {},
            onPendingNotifsChanged = { latestNotifs = it }
        )
        mn.start()

        // 1. Activity PendingIntent -> sent WITH BAL opt-in Bundle; Broadcast update must NOT overwrite it.
        val actIntent = Intent("com.example.chatapp.OPEN_THREAD").setPackage(targetPkg)
        val activityPi = android.app.PendingIntent.getActivity(
            context, 10, actIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val broadcastPi = android.app.PendingIntent.getBroadcast(
            context, 11, Intent("com.example.chatapp.SUMMARY"),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        mn.onNotificationPostedFromListener(targetPkg, activityPi)
        mn.onNotificationPostedFromListener(targetPkg, broadcastPi)
        assertEquals(1, latestNotifs.size)
        assertEquals(2, latestNotifs[0].count)
        assertEquals(activityPi, latestNotifs[0].contentIntent)

        assertTrue(mn.openPendingApp(targetPkg))
        assertTrue(latestNotifs.isEmpty())
        assertTrue(sim.speechText.contains("Opening", ignoreCase = true))

        val shadowApp = org.robolectric.Shadows.shadowOf(context as android.app.Application)
        val startedByPi = shadowApp.nextStartedActivity
        assertNotNull("Expected Activity PendingIntent to launch an activity", startedByPi)
        assertEquals("com.example.chatapp.OPEN_THREAD", startedByPi?.action)

        // 2. Non-Activity (Broadcast) PendingIntent -> skipped, falls back directly to app launcher Intent
        mn.onNotificationPostedFromListener(targetPkg, broadcastPi)
        assertTrue(mn.openPendingApp(targetPkg))
        val launchedFallback = shadowApp.nextStartedActivity
        assertNotNull("Expected launcher fallback activity for non-activity PendingIntent", launchedFallback)
        assertEquals(targetPkg, launchedFallback?.component?.packageName)
        assertEquals("$targetPkg.MainActivity", launchedFallback?.component?.className)
        assertTrue((launchedFallback!!.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)

        // 3. Canceled Activity PendingIntent -> falls back cleanly to app launcher Intent
        val canceledPi = android.app.PendingIntent.getActivity(
            context, 12, Intent("com.example.chatapp.CANCELED").setPackage(targetPkg),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        canceledPi.cancel()
        mn.onNotificationPostedFromListener(targetPkg, canceledPi)
        assertTrue(mn.openPendingApp(targetPkg))
        val launchedAfterCancel = shadowApp.nextStartedActivity
        assertNotNull("Expected launcher fallback activity after PendingIntent cancellation", launchedAfterCancel)
        assertEquals("$targetPkg.MainActivity", launchedAfterCancel?.component?.className)
    }

    @Test
    fun `countdown timer stopwatch and focus emit confetti bursts preempt open menu bypass quiet hours and fallback off overlay`() {
        val habits = HabitEventHandler(reactionController)
        val focus = FocusEventHandler(context, reactionController, resolver, habits)
        val reminders = ReminderEventHandler(context, reactionController, resolver, habits)

        // Enable Quiet Hours for all 24h (start=0, end=0) to prove explicit timers & user actions still fire
        PetPreferences.updateSettings(
            PetSettings(
                companion = CompanionSettings(
                    quietHoursEnabled = true,
                    quietStartHour = 0,
                    quietEndHour = 0,
                    focusEnabled = true,
                    hydrationEnabled = true,
                    hydrationDailyGoal = 2,
                    timerSound = false
                )
            )
        )

        // Simulate user clicking timer while menu was open
        sim.menuOpen = true
        focus.startCountdownSeconds(10)
        assertFalse(sim.menuOpen)
        assertTrue(sim.speechVisible)
        assertTrue(sim.speechText.contains("10s", ignoreCase = true))

        // Pause, resume, reset countdown all produce live speech reactions
        focus.startOrToggleCountdown(null)
        assertTrue(sim.speechText.contains("paused", ignoreCase = true))
        focus.startOrToggleCountdown(null)
        assertTrue(sim.speechText.contains("resumed", ignoreCase = true))

        // Finish countdown -> closes menu, triggers Mood.LOVE + Trick.DANCE + multi-color P_CONFETTI
        sim.menuOpen = true
        focus.onQuickCountdownFinished(10_000L)
        assertFalse(sim.menuOpen)
        assertEquals(Mood.LOVE, sim.mood())
        assertEquals(Trick.DANCE, sim.trick)
        assertTrue(sim.speechText.contains("Time's up", ignoreCase = true))
        val confettiAlive = (0 until MAX_PARTICLES).count { i -> sim.pLife[i] > 0f && sim.pType[i] == P_CONFETTI }
        assertTrue("Expected multi-color confetti particles on countdown completion", confettiAlive >= 10)
        val firstIdx = (0 until MAX_PARTICLES).first { i -> sim.pLife[i] > 0f && sim.pType[i] == P_CONFETTI }
        val initialY = sim.pY[firstIdx]

        // Step physics & ensure confetti moves and animates cleanly
        sim.step(0.05f)
        assertTrue(sim.pY[firstIdx] != initialY)

        // Stopwatch start / lap / pause / reset all speak & react
        focus.toggleStopwatch()
        assertTrue(sim.speechText.contains("rolling", ignoreCase = true))
        focus.lapStopwatch()
        assertEquals(1, focus.quickTimer.value.stopwatchLapsMs.size)
        assertTrue(sim.speechText.contains("Lap #1", ignoreCase = true))
        focus.toggleStopwatch()
        assertTrue(sim.speechText.contains("stopped", ignoreCase = true))
        focus.resetStopwatch()
        assertEquals(0, focus.quickTimer.value.stopwatchLapsMs.size)
        assertTrue(sim.speechText.contains("reset", ignoreCase = true))

        // Eye rest & Hydration goal emit confetti too
        reminders.completeEyeRest()
        assertTrue(sim.speechText.contains("Fresh eyes", ignoreCase = true))
        reminders.logHydrationDrink()
        reminders.logHydrationDrink() // hits goal = 2
        assertEquals(Trick.DANCE, sim.trick)

        // Off-overlay fallback when no floating PetSim is attached returns true & emits Toast/notification fallback
        reactionController.attachSim(null)
        assertFalse(reactionController.hasAttachedSim())
        val handledOffOverlay = reactionController.dispatch(
            PetReactionController.ReactionSpec(
                eventType = CompanionEventType.FOCUS_BREAK_ENDED,
                confettiCount = 24,
                speech = "Timer finished off-overlay!",
                bypassQuietHours = true,
                forcePreempt = true,
                systemToastFallback = true
            )
        )
        assertTrue(handledOffOverlay)
    }
}
