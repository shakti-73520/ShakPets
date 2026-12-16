/*
 * Original source from AntiGem (https://github.com/antigem/antigem)
 * Copyright (C) AntiGem Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * Adapted for standalone AntiGem Pet Companion (no AntiGem agent IPC exists; PackSignals stays idle).
 * See LICENSE in the project root for full license text.
 */
package com.example.pet.pack

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArraySet

/**
 * When picture pets show only still frames: Android's Battery Saver, "Remove animations" (animator scale 0), or the phone
 * running hot (thermal status severe or worse). Cheap to read every frame change: system values are cached and
 * refreshed by broadcasts / listeners (the animator scale at most every 5 s below Android 13).
 */
internal object PackPower {
    @Volatile private var saver = false
    @Volatile private var hot = false
    @Volatile private var noAnim = false
    @Volatile private var animCheckedAt = 0L
    private var started = false
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val pm = app.getSystemService(PowerManager::class.java) ?: return
        saver = pm.isPowerSaveMode
        runCatching {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    saver = pm.isPowerSaveMode
                    changed()
                }
            }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        }
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            hot = pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            pm.addThermalStatusListener { s ->
                hot = s >= PowerManager.THERMAL_STATUS_SEVERE
                changed()
            }
        }
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            noAnim = !ValueAnimator.areAnimatorsEnabled()
            ValueAnimator.registerDurationScaleChangeListener { scale ->
                noAnim = scale == 0f
                changed()
            }
        }
    }

    private fun changed() = Handler(Looper.getMainLooper()).post { listeners.forEach { it() } }

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }

    /** Still frames only now. */
    fun still(): Boolean {
        if (Build.VERSION.SDK_INT in 26..32) {
            val now = SystemClock.uptimeMillis()
            if (now - animCheckedAt > 5000) {
                animCheckedAt = now
                noAnim = !ValueAnimator.areAnimatorsEnabled()
            }
        }
        return saver || hot || noAnim
    }

    /** Why (for Settings): null when animating normally. */
    fun reason(): String? = when {
        saver -> "saver"
        noAnim -> "animations"
        hot -> "hot"
        else -> null
    }
}

/**
 * Agent-activity signals used by picture pets.
 *
 * In upstream AntiGem, these came from the in-process `AttentionHub` singleton; AntiGem does not
 * expose any public cross-app IPC/broadcast for agent status (its service/receivers are gated by
 * signature-level permissions). In this standalone app we never fabricate or simulate agent status,
 * so these signals honestly remain idle (0 / false). All picture-pet states remain previewable via
 * [PackRemote] and Settings' "Try it" controls.
 */
internal object PackSignals {
    @Volatile var running = 0
        private set
    @Volatile var subagents = 0
        private set
    @Volatile var tools = false
        private set
    @Volatile var compacting = false
        private set
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun start() = Unit
    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
}

/**
 * Settings' "Try it" chips: a state, reaction, move or animation to show on the live pets for a while.
 * Each SpritePetArt picks the newest command up on its next step.
 */
internal object PackRemote {
    class Command(val what: String, val ms: Long, val seq: Long, val at: Long)

    @Volatile var last: Command? = null
        private set
    private var seq = 0L
    private val listeners = CopyOnWriteArraySet<(Command) -> Unit>()

    fun play(what: String, ms: Long) {
        val c = Command(what, ms.coerceIn(300, 60_000), ++seq, SystemClock.uptimeMillis())
        last = c
        Handler(Looper.getMainLooper()).post { listeners.forEach { it(c) } }
    }

    fun listen(l: (Command) -> Unit) { listeners += l }
    fun unlisten(l: (Command) -> Unit) { listeners -= l }
    val hasListeners: Boolean get() = listeners.isNotEmpty()
}
