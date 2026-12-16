/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_CONFETTI
import com.example.pet.P_FX
import com.example.pet.P_HEART
import com.example.pet.P_SPARKLE
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import com.example.ui.PetSettingsActivity
import java.util.Calendar
import kotlin.random.Random

/**
 * Translates prioritized companion events into expressive [PetSim] moods, tricks, particles,
 * multi-color confetti/graffiti bursts, speech bubbles, haptics, waitingBadge, Picture Pet Pack
 * states, chime cues, and system Toast/Notification fallbacks when the overlay isn't shown.
 */
class PetReactionController(
    private val context: Context,
    private val priorityResolver: PetPriorityResolver
) {
    data class ReactionSpec(
        val eventType: CompanionEventType,
        val mood: Mood? = null,
        val moodDurationSec: Float = 2.6f,
        val trick: Trick? = null,
        val particleType: Int? = null,
        val particleCount: Int = 5,
        val confettiCount: Int = 0,
        val speech: String? = null,
        val speechDurationSec: Float = 2.8f,
        val forceSpeech: Boolean = false,
        val closeMenu: Boolean = false,
        val jumpPower: Float = 0f,
        val hapticLight: Boolean = false,
        val hapticStrong: Boolean = false,
        val playBatterySound: Boolean = false,
        val playAlertChime: Boolean = false,
        val wakeIfSleeping: Boolean = true,
        val decorative: Boolean = false,
        val bypassQuietHours: Boolean = false,
        val forcePreempt: Boolean = false,
        val systemToastFallback: Boolean = false,
        val packAnim: PetPackAnimationMapper.UtilityAnimKey? = null
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var simRef: PetSim? = null
    @Volatile
    private var activeRingtone: Ringtone? = null

    internal fun attachSim(sim: PetSim?) {
        simRef = sim
        if (sim != null) {
            syncAmbientToSim(sim)
        }
    }

    fun hasAttachedSim(): Boolean = simRef != null

    fun isQuietHoursNow(settings: CompanionSettings, cal: Calendar = Calendar.getInstance()): Boolean {
        if (!settings.quietHoursEnabled) return false
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val start = settings.quietStartHour
        val end = settings.quietEndHour
        return if (start == end) true
        else if (start < end) hour in start until end
        else hour >= start || hour < end
    }

    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean {
        return PetPreferences.snoozeUntilMs.value > nowMs
    }

    fun shouldSuppressForQuietOrSaver(
        spec: ReactionSpec,
        settings: PetSettings,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val criticalOrOverheat = spec.eventType.priority <= EventPriority.BATTERY_OVERHEAT
        if (!criticalOrOverheat && !spec.bypassQuietHours && (isSnoozed(nowMs) || isQuietHoursNow(settings.companion))) {
            return true
        }
        if (settings.power == PetPower.SAVER && spec.decorative && !spec.forcePreempt) {
            return true
        }
        return false
    }

    fun dispatch(spec: ReactionSpec, nowMs: Long = System.currentTimeMillis()): Boolean {
        val settings = PetPreferences.settings.value
        if (shouldSuppressForQuietOrSaver(spec, settings, nowMs)) return false

        val sim = simRef
        if (sim == null) {
            if (spec.systemToastFallback) {
                emitOffOverlayFallback(spec, settings)
                return true
            }
            return false
        }

        val priority = spec.eventType.priority
        if (!spec.forcePreempt && !priorityResolver.canDispatchAlert(priority, nowMs)) return false

        val holdMs = (spec.moodDurationSec * 1000f).toLong().coerceAtLeast(1400L)
        priorityResolver.markAlertDispatched(priority, holdMs, nowMs)

        if (spec.closeMenu || spec.forcePreempt) {
            sim.menuOpen = false
        }

        if (spec.wakeIfSleeping) {
            sim.wakeForCompanion()
        } else {
            sim.poke()
        }

        spec.mood?.let { sim.setMood(it, spec.moodDurationSec) }
        if (spec.jumpPower > 0f) sim.jump(spec.jumpPower)

        spec.trick?.let { t ->
            if (t != Trick.NONE) {
                if (t == Trick.SPECIAL) sim.special()
                else sim.startTrick(t)
            }
        }

        if ((settings.effects || spec.forcePreempt) && spec.particleType != null && spec.particleCount > 0) {
            when (spec.particleType) {
                P_FX -> sim.fxBurst(Random.nextInt(4), spec.particleCount, sim.x, sim.y - sim.r * 0.4f, 110f, 1.3f, 7f, upBias = 35f)
                P_HEART, P_SPARKLE, P_CONFETTI -> sim.burst(spec.particleType, spec.particleCount)
                else -> sim.burst(spec.particleType, spec.particleCount)
            }
        }

        if ((settings.effects || spec.forcePreempt) && spec.confettiCount > 0) {
            val wave1 = (spec.confettiCount * 0.6f).toInt().coerceAtLeast(6)
            val wave2 = (spec.confettiCount - wave1).coerceAtLeast(0)
            sim.confettiBurst(wave1, forceShow = spec.forcePreempt)
            if (wave2 > 0) {
                mainHandler.postDelayed({
                    if (simRef === sim) {
                        sim.confettiBurst(wave2, forceShow = spec.forcePreempt)
                    }
                }, 260L)
            }
        }

        if (!spec.speech.isNullOrBlank() && (!sim.menuOpen || spec.forceSpeech || spec.forcePreempt)) {
            sim.say(spec.speech, dur = spec.speechDurationSec, force = spec.forceSpeech)
        }

        if (settings.haptics && settings.companion.batteryVibration) {
            when {
                spec.hapticStrong -> sim.strong()
                spec.hapticLight -> sim.light()
            }
        } else if (settings.haptics && !spec.eventType.name.contains("BATTERY") && !spec.eventType.name.contains("CHARG")) {
            when {
                spec.hapticStrong -> sim.strong()
                spec.hapticLight -> sim.light()
            }
        }

        val allowSound = (spec.playBatterySound && settings.companion.batterySound) ||
            (spec.playAlertChime && settings.companion.timerSound)
        if (allowSound && (spec.bypassQuietHours || !isQuietHoursNow(settings.companion))) {
            playGentleChime()
        }

        spec.packAnim?.let { key ->
            PetPackAnimationMapper.applyToSim(sim, key, durationMs = holdMs)
        }

        syncAmbientToSim(sim)
        return true
    }

    private fun emitOffOverlayFallback(spec: ReactionSpec, settings: PetSettings) {
        val msg = spec.speech?.takeIf { it.isNotBlank() } ?: "Companion alert!"
        mainHandler.post {
            runCatching {
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
        if (settings.haptics) {
            runCatching {
                @Suppress("DEPRECATION")
                val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (vib != null && vib.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= 26) {
                        vib.vibrate(VibrationEffect.createOneShot(if (spec.hapticStrong) 220L else 90L, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vib.vibrate(if (spec.hapticStrong) 220L else 90L)
                    }
                }
            }
        }
        val allowSound = (spec.playBatterySound && settings.companion.batterySound) ||
            (spec.playAlertChime && settings.companion.timerSound)
        if (allowSound && (spec.bypassQuietHours || !isQuietHoursNow(settings.companion))) {
            playGentleChime()
        }
        postAlertNotificationIfPermitted(msg)
    }

    private fun postAlertNotificationIfPermitted(message: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    ALERT_CHANNEL_ID,
                    "Timers & Companion Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts when countdown timers or focus sessions finish"
                }
                nm.createNotificationChannel(ch)
            }
            val openIntent = Intent(context, PetSettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pi = PendingIntent.getActivity(
                context,
                4201,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val petName = PetPreferences.settings.value.displayName()
            val notif = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_pet)
                .setContentTitle(petName)
                .setContentText(message)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pi)
                .build()
            nm.notify(ALERT_NOTIF_ID, notif)
        }
    }

    internal fun syncAmbientToSim(sim: PetSim? = simRef) {
        val target = sim ?: return
        val ambient = priorityResolver.resolveAmbientState()
        target.persistentMood = ambient.mood
        target.setAgentWorking(ambient.agentWorking)
        PetPackAnimationMapper.setAmbientPackState(target, ambient.packState)
        if (ambient.priority < EventPriority.MEDIA_DANCE && target.musicDancing) {
            target.stopMusicChoreography()
        }
        target.poke()
    }

    fun clearAllBatteryAlertsImmediately() {
        runCatching { activeRingtone?.stop() }
        activeRingtone = null
        priorityResolver.clearChargingSessionStates()
        val sim = simRef ?: return
        sim.clearCompanionAlertState()
        syncAmbientToSim(sim)
    }

    fun updateBadgeCount(count: Int) {
        val sim = simRef ?: return
        sim.setWaiting(count.coerceAtLeast(0))
    }

    fun triggerHabitCheer(speech: String, isMilestone: Boolean) {
        dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HABIT_ACHIEVED,
                mood = if (isMilestone) Mood.LOVE else Mood.HAPPY,
                moodDurationSec = 2.8f,
                trick = if (isMilestone) Trick.DANCE else Trick.HOP,
                particleType = if (isMilestone) P_SPARKLE else P_HEART,
                particleCount = if (isMilestone) 10 else 6,
                confettiCount = if (isMilestone) 28 else 12,
                speech = speech,
                forceSpeech = isMilestone,
                closeMenu = isMilestone,
                jumpPower = 260f,
                hapticLight = true,
                decorative = !isMilestone,
                bypassQuietHours = isMilestone,
                forcePreempt = isMilestone,
                packAnim = PetPackAnimationMapper.UtilityAnimKey.FULL_CHARGE
            )
        )
    }

    private fun playGentleChime() {
        runCatching {
            activeRingtone?.stop()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            activeRingtone = RingtoneManager.getRingtone(context, uri)?.also { it.play() }
        }
    }

    private companion object {
        const val ALERT_CHANNEL_ID = "antigem_pet_timer_alerts"
        const val ALERT_NOTIF_ID = 4108
    }
}
