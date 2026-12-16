/*
 * Original source from AntiGem (https://github.com/antigem/antigem) — PetFloating.kt
 * Copyright (C) AntiGem Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * Adapted for standalone AntiGem Pet Companion (persists position, live settings sync,
 * no AntiGem chat/AI dependencies, Settings opens without stopping the active pet).
 * See LICENSE in the project root for full license text.
 */
package com.example.service

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.companion.PendingAppNotification
import com.example.companion.PetEventManager
import com.example.companion.life.ActiveMessItem
import com.example.companion.life.TouchZone
import com.example.data.PetPreferences
import com.example.pet.MAX_PARTICLES
import com.example.pet.MascotSpeechBubble
import com.example.pet.PendingNotifAppBadges
import com.example.pet.PetArt
import com.example.pet.PetMenu
import com.example.pet.PetMenuLabels
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import com.example.pet.anchorAboveHead
import com.example.pet.createArtFor
import com.example.pet.drawActiveMessVisual
import com.example.pet.drawParticles
import com.example.pet.drawPet
import com.example.pet.drawUrinationFlowStream
import com.example.pet.linesFor
import com.example.pet.menuLabelsFor
import com.example.pet.pack.PetPacks
import com.example.pet.runPetLoop
import com.example.ui.PetSettingsActivity
import com.example.ui.theme.AntiGemPetTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Multi-window floating pet overlay adapted directly from AntiGem's `PetFloating.kt`.
 *
 * Uses three small translucent `TYPE_APPLICATION_OVERLAY` windows:
 * 1. `petWin`: tightly fitted around `art.windowFrame()`; only the pet's interactive body area
 *    consumes touches (`PetTouchFrame`), so all touches outside pass straight through underneath.
 * 2. `stageWin`: particles & speech bubble, always `FLAG_NOT_TOUCHABLE` with Android 12+ safe
 *    obscuring opacity, and `View.GONE` whenever idle.
 * 3. `menuWin`: long-press action menu (`WRAP_CONTENT`, `FLAG_WATCH_OUTSIDE_TOUCH`), dismissed via
 *    `OutsideFrame` on `ACTION_OUTSIDE`.
 */
internal class PetOverlayManager(
    context: Context,
    private val onHideRequested: () -> Unit,
    private val onPermissionRevoked: () -> Unit
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var wm: WindowManager? = null
    private var session: Session? = null
    private var atmosphereWin: Win? = null
    private var petWin: Win? = null
    private var stageWin: Win? = null
    private var menuWin: Win? = null
    private var notifWin: Win? = null
    private val messWins = mutableListOf<Pair<String, Win>>()
    private var atmosphereJob: Job? = null
    private var settingsJob: Job? = null
    private var packsJob: Job? = null
    private var notifsJob: Job? = null
    private var messJob: Job? = null
    private var opWatch: AppOpsManager.OnOpChangedListener? = null
    private var configCallbacks: ComponentCallbacks? = null

    private class Win(val view: View, val params: WindowManager.LayoutParams)

    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        private var attached = false
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

        fun start() {
            if (!attached) {
                savedState.performAttach()
                savedState.performRestore(Bundle())
                attached = true
            }
            registry.currentState = Lifecycle.State.CREATED
            registry.currentState = Lifecycle.State.STARTED
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            if (attached) registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private class Session(
        val owner: OverlayOwner,
        val sim: PetSim,
        initialSettings: PetSettings,
        initialArt: PetArt,
        initialLabels: PetMenuLabels,
        var area: Rect,
        var screenW: Int,
        val density: Float
    ) {
        var settings by mutableStateOf(initialSettings)
        var art by mutableStateOf(initialArt)
        var menuLabels by mutableStateOf(initialLabels)

        val frame = FloatArray(4)
        private val hit = FloatArray(4)
        var petW = 0
        var petH = 0
        var stageW = 0
        var stageH = 0
        var stageUp = 0f
        var stageX = 0
        var stageY = 0
        var menuSize = IntSize.Zero
        var notifSize = IntSize.Zero
        var pendingNotifs by mutableStateOf<List<PendingAppNotification>>(emptyList())
        var hideJob: Job? = null
        var stageHideJob: Job? = null
        var lastSavedFx = -1f
        var lastSavedFy = -1f
        var lastSaveAt = 0L
        var lastPeeOverlayActive = false

        init {
            recomputeStageSize()
            wantFrame()
        }

        fun recomputeStageSize() {
            val d = density * settings.size
            stageW = min(screenW, (360f * density).roundToInt().coerceAtLeast((260f * d).roundToInt()))
            stageH = min(area.height().coerceAtLeast(1), (360f * density).roundToInt().coerceAtLeast((260f * d).roundToInt()))
            stageUp = stageH * 0.58f
        }

        /** Updates [frame], [petW], [petH] from `art.windowFrame`; returns true when window size changed. */
        fun wantFrame(): Boolean {
            art.windowFrame(sim, frame)
            val w = quantize(ceil(frame[2] - frame[0]).toInt().coerceAtLeast(16))
            val h = quantize(ceil(frame[3] - frame[1]).toInt().coerceAtLeast(16))
            if (w == petW && h == petH) return false
            petW = w
            petH = h
            return true
        }

        /** True when local point (lx, ly) inside petWin lands on the pet body. */
        fun onBody(lx: Float, ly: Float): Boolean {
            val bx = lx + frame[0]
            val by = ly + frame[1]
            if (art.hitFrame(sim, hit)) {
                return bx in hit[0]..hit[2] && by in hit[1]..hit[3]
            }
            val r = max(sim.r * 1.45f, 24f * density)
            return abs(bx) <= r && abs(by) <= r
        }

        /** -1 left half, +1 right half relative to the pet body center. */
        fun side(lx: Float): Int = if (lx + frame[0] < 0f) -1 else 1

        private fun quantize(px: Int): Int = ((px + 15) / 16) * 16
    }

    fun canDraw(): Boolean = Settings.canDrawOverlays(appContext)

    fun start(): Boolean {
        if (!canDraw()) return false
        if (session != null) return true

        val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        wm = windowManager
        val areaPair = screenArea(appContext, windowManager) ?: return false
        val (area, screenW) = areaPair

        val density = appContext.resources.displayMetrics.density
        val initialSettings = PetPreferences.getSettingsSync(appContext)
        val d = density * initialSettings.size
        val art = createArtFor(initialSettings, d, live = true)
        val sim = PetSim(d).apply {
            this.art = art
            this.petKind = initialSettings.kind
            this.pokeZonesEnabled = initialSettings.companion.living.pokeZonesEnabled
            this.livingEffectsEnabled = initialSettings.companion.living.effectsEnabled
            this.tuning = initialSettings.tuning()
            this.lines = linesFor(initialSettings)
            this.boundsW = area.width().toFloat()
            this.boundsH = area.height().toFloat()
            this.greet = false
            val saved = PetPreferences.getPositionSync(appContext)
            if (saved.isValid) {
                this.x = (saved.fx * boundsW).coerceIn(r, max(r, boundsW - r))
                this.y = (saved.fy * boundsH).coerceIn(r, max(r, boundsH - r))
                this.sleeping = saved.asleep
            } else {
                val m = r + 16f * density
                this.x = max(m, boundsW - m - 8f * density)
                this.y = (boundsH * 0.48f).coerceIn(m, max(m, boundsH - m))
            }
        }

        val owner = OverlayOwner().apply { start() }
        val ses = Session(
            owner = owner,
            sim = sim,
            initialSettings = initialSettings,
            initialArt = art,
            initialLabels = menuLabelsFor(initialSettings),
            area = area,
            screenW = screenW,
            density = density
        )
        val saved = PetPreferences.getPositionSync(appContext)
        if (saved.isValid) {
            ses.lastSavedFx = saved.fx
            ses.lastSavedFy = saved.fy
        }

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        session = ses

        // Layer order: full-screen atmosphere FIRST (underneath pet/stage/menu), then stage, then pet.
        atmosphereWin = addAtmosphere(appContext, ses)
        stageWin = addStage(appContext, ses)
        petWin = addPet(appContext, ses)
        if (petWin == null) {
            stop()
            return false
        }

        watchOverlayOp()
        watchConfigChanges()
        PetEventManager.start(appContext, sim)
        PetEventManager.onDisplayRotationChanged(currentDisplayRotation(windowManager))

        atmosphereJob = newScope.launch {
            PetEventManager.atmosphereStateFlow(appContext).collect { atm ->
                syncAtmosphereWindow(ses, atm)
            }
        }
        settingsJob = newScope.launch {
            PetPreferences.settings.collect { updated ->
                applySettings(updated)
            }
        }
        packsJob = newScope.launch {
            PetPacks.version.collect {
                applySettings(PetPreferences.settings.value)
            }
        }
        notifsJob = newScope.launch {
            PetEventManager.pendingAppNotifications.collect { list ->
                ses.pendingNotifs = list
                syncNotifWindow(ses)
            }
        }
        messJob = newScope.launch {
            PetEventManager.livingRuntimeFlow(appContext).collect { livingState ->
                syncMessWindows(ses, livingState.activeMesses)
            }
        }
        return true
    }

    fun stop() {
        unwatchOverlayOp()
        unwatchConfigChanges()
        atmosphereJob?.cancel()
        atmosphereJob = null
        settingsJob?.cancel()
        settingsJob = null
        packsJob?.cancel()
        packsJob = null
        notifsJob?.cancel()
        notifsJob = null
        messJob?.cancel()
        messJob = null
        PetEventManager.stop()
        val ses = session
        if (ses != null) {
            persistPosition(ses)
            ses.hideJob?.cancel()
            ses.stageHideJob?.cancel()
        }
        messWins.forEach { (_, w) -> remove(w) }
        messWins.clear()
        notifWin = remove(notifWin)
        menuWin = remove(menuWin)
        stageWin = remove(stageWin)
        petWin = remove(petWin)
        atmosphereWin = remove(atmosphereWin)
        ses?.owner?.stop()
        session = null
        wm = null
        scope?.cancel()
        scope = null
    }

    private fun applySettings(updated: PetSettings) {
        val ses = session ?: return
        val newD = ses.density * updated.size
        val newArt = createArtFor(updated, newD, live = true)
        ses.settings = updated
        ses.art = newArt
        ses.menuLabels = menuLabelsFor(updated)
        ses.sim.d = newD
        ses.sim.art = newArt
        ses.sim.petKind = updated.kind
        ses.sim.pokeZonesEnabled = updated.companion.living.pokeZonesEnabled
        ses.sim.livingEffectsEnabled = updated.companion.living.effectsEnabled
        ses.sim.tuning = updated.tuning()
        ses.sim.lines = linesFor(updated)
        ses.recomputeStageSize()
        stageWin?.let { w ->
            w.params.width = ses.stageW
            w.params.height = ses.stageH
            placeStage(ses, w.params)
            update(w)
        }
        ses.sim.poke()
        follow(ses)
    }

    private fun onResize() {
        val ses = session ?: return
        val windowManager = wm ?: return
        PetEventManager.onDisplayRotationChanged(currentDisplayRotation(windowManager))
        val oldW = ses.area.width().coerceAtLeast(1)
        val oldH = ses.area.height().coerceAtLeast(1)
        val fx = (ses.sim.x / oldW).coerceIn(0f, 1f)
        val fy = (ses.sim.y / oldH).coerceIn(0f, 1f)
        val pair = screenArea(appContext, windowManager) ?: return
        ses.area = pair.first
        ses.screenW = pair.second
        ses.sim.boundsW = ses.area.width().toFloat()
        ses.sim.boundsH = ses.area.height().toFloat()
        ses.sim.x = fx * ses.sim.boundsW
        ses.sim.y = fy * ses.sim.boundsH
        ses.recomputeStageSize()
        stageWin?.let { w ->
            w.params.width = ses.stageW
            w.params.height = ses.stageH
            placeStage(ses, w.params)
            update(w)
        }
        syncMessWindows(ses, PetEventManager.livingController?.activeMesses ?: emptyList())
        ses.sim.poke()
        follow(ses)
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayRotation(w: WindowManager): Int = runCatching {
        if (Build.VERSION.SDK_INT >= 30) {
            appContext.display?.rotation ?: w.defaultDisplay?.rotation ?: Surface.ROTATION_0
        } else {
            w.defaultDisplay?.rotation ?: Surface.ROTATION_0
        }
    }.getOrDefault(Surface.ROTATION_0)

    private fun openSettings() {
        // Opening Settings MUST NOT destroy the active floating pet session.
        val intent = Intent(appContext, PetSettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { appContext.startActivity(intent) }
            .onFailure { Log.w(TAG, "open settings failed: ${it.message}") }
    }

    private fun follow(ses: Session) {
        if (session !== ses) return
        val s = ses.sim
        petWin?.let { w ->
            val resized = ses.wantFrame()
            if (resized) {
                w.params.width = ses.petW
                w.params.height = ses.petH
            }
            if (placePet(ses, w.params) || resized) update(w)
        }

        maybePersistPosition(ses)

        stageWin?.let { w ->
            if (s.speechVisible || particlesAlive(s) || s.trick == Trick.EAT) {
                ses.stageHideJob?.cancel()
                ses.stageHideJob = null
                if (placeStage(ses, w.params)) update(w)
                if (w.view.visibility != View.VISIBLE) w.view.visibility = View.VISIBLE
            } else if (w.view.visibility == View.VISIBLE && ses.stageHideJob == null) {
                ses.stageHideJob = scope?.launch {
                    delay(350)
                    ses.stageHideJob = null
                    if (session === ses) w.view.visibility = View.GONE
                }
            }
        }

        if (s.menuOpen) {
            val m = menuWin
            if (m == null) menuWin = addMenu(appContext, ses)
            else if (placeMenu(ses, m.params)) update(m)
        } else {
            menuWin = remove(menuWin)
        }

        syncNotifWindow(ses)

        val peeNow = s.trick == Trick.BATHROOM_PEE && s.streamIntensity > 0.01f
        if (peeNow != ses.lastPeeOverlayActive) {
            ses.lastPeeOverlayActive = peeNow
            syncAtmosphereWindow(ses, PetEventManager.atmosphereStateFlow(appContext).value)
        }

        if (s.hideRequested && ses.hideJob == null) {
            ses.hideJob = scope?.launch {
                delay(1100)
                s.hideRequested = false
                persistPosition(ses)
                onHideRequested()
            }
        }
    }

    private fun persistPosition(ses: Session) {
        val s = ses.sim
        if (s.x < 0f || s.boundsW <= 0f || s.boundsH <= 0f) return
        val fx = (s.x / s.boundsW).coerceIn(0f, 1f)
        val fy = (s.y / s.boundsH).coerceIn(0f, 1f)
        ses.lastSavedFx = fx
        ses.lastSavedFy = fy
        ses.lastSaveAt = SystemClock.uptimeMillis()
        PetPreferences.savePosition(fx, fy, s.sleeping)
    }

    private fun maybePersistPosition(ses: Session) {
        val s = ses.sim
        if (s.held || s.boundsW <= 0f || s.boundsH <= 0f || s.x < 0f) return
        if (hypot(s.vx, s.vy) > 15f) return
        val now = SystemClock.uptimeMillis()
        if (now - ses.lastSaveAt < 1800L) return
        val fx = (s.x / s.boundsW).coerceIn(0f, 1f)
        val fy = (s.y / s.boundsH).coerceIn(0f, 1f)
        if (ses.lastSavedFx < 0f || abs(fx - ses.lastSavedFx) > 0.015f || abs(fy - ses.lastSavedFy) > 0.015f) {
            persistPosition(ses)
        }
    }

    private fun particlesAlive(s: PetSim): Boolean {
        for (i in 0 until MAX_PARTICLES) if (s.pLife[i] > 0f) return true
        return false
    }

    // ---- pet window ----

    private fun addPet(a: Context, ses: Session): Win? {
        val p = params(ses.petW, ses.petH, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        if (Build.VERSION.SDK_INT >= 34) p.setCanPlayMoveAnimation(false)
        placePet(ses, p)
        return add(host(ses.owner, PetTouchFrame(a, ses)) { PetBody(ses) }, p)
    }

    private fun placePet(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val x = (ses.area.left + ses.sim.x + ses.frame[0]).roundToInt()
        val y = (ses.area.top + ses.sim.y + ses.frame[1]).roundToInt()
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun PetBody(ses: Session) {
        val s = ses.sim
        val art = ses.art
        val opacity = ses.settings.opacity
        val haptic = LocalHapticFeedback.current
        SideEffect {
            s.hapticLight = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            s.hapticStrong = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        }
        LaunchedEffect(s) { runPetLoop(s) }
        LaunchedEffect(s) { snapshotFlow { s.frame }.collect { follow(ses) } }

        Canvas(
            Modifier
                .fillMaxSize()
                .then(if (opacity < 0.99f) Modifier.graphicsLayer { alpha = opacity } else Modifier)
        ) {
            s.frame
            translate(left = -ses.frame[0] - size.width / 2f, top = -ses.frame[1] - size.height / 2f) {
                drawPet(s, art, particles = false)
            }
        }
    }

    // ---- full-screen atmosphere overlay window (above all apps, beneath pet & menus) ----

    private fun addAtmosphere(a: Context, ses: Session): Win? {
        val p = params(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        ).apply {
            alpha = passThroughAlpha(a)
            title = "AntiGem atmosphere"
        }
        val root = host(ses.owner, FrameLayout(a)) { AtmosphereOverlay(ses) }
        root.visibility = View.GONE
        return add(root, p)
    }

    private fun syncAtmosphereWindow(
        ses: Session,
        atm: com.example.companion.atmosphere.ActiveAtmosphereState
    ) {
        if (session !== ses) return
        val w = atmosphereWin ?: return
        val peeActive = ses.sim.trick == Trick.BATHROOM_PEE && ses.sim.streamIntensity > 0.01f
        ses.lastPeeOverlayActive = peeActive
        val shouldShow = (atm.active && ses.settings.companion.atmosphere.globalEnabled) || peeActive
        val targetVis = if (shouldShow) View.VISIBLE else View.GONE
        if (w.view.visibility != targetVis) {
            w.view.visibility = targetVis
        }
    }

    @Composable
    private fun AtmosphereOverlay(ses: Session) {
        val ctrl = remember { PetEventManager.atmosphereController(appContext) }
        val state by ctrl.state.collectAsState()
        val cfg = ses.settings.companion.atmosphere
        val latestCfg by rememberUpdatedState(cfg)
        var canvasSize by remember { mutableStateOf(IntSize.Zero) }
        var frameTick by remember { mutableLongStateOf(0L) }

        val perfMode = cfg.performanceMode
        LaunchedEffect(state.active, state.primaryEffect, perfMode, cfg.globalEnabled) {
            if (!state.active || !cfg.globalEnabled) return@LaunchedEffect
            val targetIntervalNs = (1_000_000_000L / perfMode.targetFps.coerceIn(15, 60))
            var lastNs = 0L
            var accumNs = 0L
            while (isActive) {
                withFrameNanos { nowNs ->
                    if (lastNs == 0L) {
                        lastNs = nowNs
                        return@withFrameNanos
                    }
                    val dtNs = (nowNs - lastNs).coerceIn(0L, 100_000_000L)
                    lastNs = nowNs
                    val throttle = ctrl.thermalThrottleFactor()
                    val pacedNs = (targetIntervalNs / throttle.coerceIn(0.4f, 1f)).toLong()
                    accumNs += dtNs
                    if (accumNs >= pacedNs) {
                        val stepSec = (accumNs / 1_000_000_000f).coerceIn(0.004f, 0.08f)
                        accumNs = 0L
                        val primary = state.primaryEffect
                        val w = canvasSize.width.toFloat()
                        val h = canvasSize.height.toFloat()
                        if (primary != null && w > 1f && h > 1f) {
                            ctrl.renderer.step(
                                dtSec = stepSec,
                                width = w,
                                height = h,
                                config = latestCfg,
                                primary = primary,
                                secondary = state.secondaryEffect,
                                intensityMultiplier = state.intensityMultiplier,
                                thermalThrottleFactor = throttle
                            )
                            frameTick++
                        }
                    }
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
        ) {
            frameTick
            ses.sim.frame
            if (state.active && state.primaryEffect != null && latestCfg.globalEnabled) {
                ctrl.renderer.draw(this, latestCfg, state)
            }
            if (ses.sim.trick == Trick.BATHROOM_PEE && ses.sim.streamIntensity > 0.01f) {
                drawUrinationFlowStream(
                    s = ses.sim,
                    r = ses.sim.r,
                    d = ses.sim.d,
                    petCenterX = ses.area.left + ses.sim.x,
                    petCenterY = ses.area.top + ses.sim.y,
                    bottomY = size.height - 6f * ses.sim.d,
                    viewWidth = size.width
                )
            }
        }
    }

    // ---- stage window (particles + speech bubble) ----

    private fun addStage(a: Context, ses: Session): Win? {
        val p = params(ses.stageW, ses.stageH, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        p.alpha = passThroughAlpha(a)
        placeStage(ses, p)
        val root = host(ses.owner, FrameLayout(a)) { Stage(ses) }
        root.visibility = View.GONE
        return add(root, p)
    }

    private fun passThroughAlpha(a: Context): Float {
        if (Build.VERSION.SDK_INT < 31) return 1f
        val maxAlpha = runCatching {
            a.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
        }.getOrNull() ?: 0.8f
        return min(0.8f, maxAlpha)
    }

    private fun placeStage(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val x = (ses.area.left + ses.sim.x - ses.stageW / 2f).roundToInt()
            .coerceIn(0, max(0, ses.screenW - ses.stageW))
        val y = (ses.area.top + ses.sim.y - ses.stageUp).roundToInt()
        ses.stageX = x
        ses.stageY = y
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun Stage(ses: Session) {
        val s = ses.sim
        val art = ses.art
        val opacity = ses.settings.opacity
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                Canvas(
                    Modifier
                        .layoutId(ID_FX)
                        .then(if (opacity < 0.99f) Modifier.graphicsLayer { alpha = opacity } else Modifier)
                ) {
                    s.frame
                    drawParticles(s, art, (ses.stageX - ses.area.left).toFloat(), (ses.stageY - ses.area.top).toFloat())
                }
                AnimatedVisibility(
                    visible = s.speechVisible,
                    modifier = Modifier.layoutId(ID_BUBBLE),
                    enter = fadeIn() + scaleIn(initialScale = 0.6f, transformOrigin = TransformOrigin(0.5f, 1f)),
                    exit = fadeOut() + scaleOut(targetScale = 0.8f, transformOrigin = TransformOrigin(0.5f, 1f))
                ) {
                    MascotSpeechBubble(s.speechText)
                }
            }
        ) { measurables, constraints ->
            val fx = measurables.first { it.layoutId == ID_FX }
                .measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight))
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val bubble = measurables.firstOrNull { it.layoutId == ID_BUBBLE }
                ?.measure(loose.copy(maxWidth = min(loose.maxWidth, 240.dp.roundToPx())))
            val pad = 6.dp.roundToPx()
            layout(constraints.maxWidth, constraints.maxHeight) {
                s.frame
                fx.place(0, 0)
                if (bubble != null) {
                    val at = anchorAboveHead(s, bubble.width, bubble.height, ses.area.width(), pad)
                    bubble.place(ses.area.left + at.x - ses.stageX, ses.area.top + at.y - ses.stageY)
                }
            }
        }
    }

    // ---- long-press menu window ----

    private fun addMenu(a: Context, ses: Session): Win? {
        val p = params(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        )
        placeMenu(ses, p)
        val root = OutsideFrame(a) {
            ses.sim.menuOpen = false
            ses.sim.poke()
        }
        return add(host(ses.owner, root) { MenuContent(ses) }, p)
    }

    private fun placeMenu(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val w = if (ses.menuSize.width > 0) ses.menuSize.width else (240f * ses.density).roundToInt()
        val h = if (ses.menuSize.height > 0) ses.menuSize.height else (120f * ses.density).roundToInt()
        val at = anchorAboveHead(ses.sim, w, h, ses.area.width(), 0)
        val x = ses.area.left + at.x
        val y = ses.area.top + at.y.coerceIn(0, max(0, ses.area.height() - h))
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun MenuContent(ses: Session) {
        val s = ses.sim
        val companion = ses.settings.companion
        val focusState by PetPreferences.focusState.collectAsState()
        val livingState by PetEventManager.livingRuntimeFlow(appContext).collectAsState()
        val quickTimer by (PetEventManager.focusHandler?.quickTimer
            ?: kotlinx.coroutines.flow.MutableStateFlow(com.example.companion.FocusEventHandler.QuickTimerState())).collectAsState()
        var nowElapsed by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

        LaunchedEffect(focusState.isActive, focusState.paused, quickTimer.stopwatchRunning, quickTimer.countdownRunning) {
            while ((focusState.isActive && !focusState.paused) || quickTimer.stopwatchRunning || quickTimer.countdownRunning) {
                nowElapsed = SystemClock.elapsedRealtime()
                delay(1000L)
            }
        }

        val focusSec = ((PetEventManager.focusHandler?.remainingMsNow(nowElapsed) ?: focusState.remainingMs) / 1000L).toInt()
        val swSec = (quickTimer.stopwatchElapsedNow(nowElapsed) / 1000L).toInt()
        val cdSec = (quickTimer.countdownRemainingNow(nowElapsed) / 1000L).toInt()

        AntiGemPetTheme {
            androidx.compose.foundation.layout.Box(
                Modifier.onSizeChanged { sz ->
                    if (sz != ses.menuSize) {
                        ses.menuSize = sz
                        menuWin?.let { m -> if (placeMenu(ses, m.params)) update(m) }
                    }
                }
            ) {
                PetMenu(
                    labels = ses.menuLabels,
                    onDance = s::dance,
                    onSpecial = s::special,
                    onTreat = {
                        val lc = PetEventManager.livingController
                        if (lc != null) lc.tryFeedTreat(s)
                        else {
                            s.treat()
                            PetEventManager.habitHandler?.recordIntentionalCare()
                        }
                    },
                    onNap = s::nap,
                    onSettings = {
                        s.menuOpen = false
                        openSettings()
                    },
                    onHide = s::hide,
                    quickToolsEnabled = companion.quickToolsEnabled,
                    activeMessCount = livingState.activeMesses.size,
                    onCleanMess = {
                        PetEventManager.livingController?.cleanAllMesses()
                        s.menuOpen = false
                        s.poke()
                    },
                    focusActive = focusState.isActive,
                    focusPaused = focusState.paused,
                    focusRemainingSec = focusSec,
                    stopwatchRunning = quickTimer.stopwatchRunning,
                    stopwatchElapsedSec = swSec,
                    countdownRunning = quickTimer.countdownRunning,
                    countdownPaused = !quickTimer.countdownRunning && quickTimer.countdownPausedRemMs > 0L,
                    countdownRemainingSec = cdSec,
                    countdownDefaultSec = companion.countdownDurationSec,
                    onToggleFocus = {
                        val fh = PetEventManager.focusHandler
                        if (focusState.isActive) fh?.togglePauseResume() else fh?.startFocus()
                        s.menuOpen = false
                        s.poke()
                    },
                    onStopFocus = {
                        PetEventManager.focusHandler?.stopFocus()
                        s.menuOpen = false
                        s.poke()
                    },
                    onToggleStopwatch = {
                        PetEventManager.focusHandler?.toggleStopwatch()
                        s.menuOpen = false
                        s.poke()
                    },
                    onLapStopwatch = {
                        PetEventManager.focusHandler?.lapStopwatch()
                        s.menuOpen = false
                        s.poke()
                    },
                    onResetStopwatch = {
                        PetEventManager.focusHandler?.resetStopwatch()
                        s.menuOpen = false
                        s.poke()
                    },
                    onToggleCountdown = {
                        PetEventManager.focusHandler?.startOrToggleCountdown(null)
                        s.menuOpen = false
                        s.poke()
                    },
                    onResetCountdown = {
                        PetEventManager.focusHandler?.resetCountdown()
                        s.menuOpen = false
                        s.poke()
                    },
                    onLogWater = {
                        PetEventManager.reminderHandler?.logHydrationDrink()
                        s.menuOpen = false
                        s.poke()
                    },
                    onOpenSystemBattery = {
                        s.menuOpen = false
                        runCatching {
                            appContext.startActivity(
                                Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                )
            }
        }
    }

    // ---- pending notification app icon window ----

    private fun syncNotifWindow(ses: Session) {
        if (session !== ses) return
        val enabled = ses.settings.companion.notifAttentionEnabled
        val show = enabled && ses.pendingNotifs.isNotEmpty() && !ses.sim.menuOpen
        if (show) {
            val n = notifWin
            if (n == null) notifWin = addNotifWin(appContext, ses)
            else if (placeNotifWin(ses, n.params)) update(n)
        } else {
            notifWin = remove(notifWin)
        }
    }

    private fun addNotifWin(a: Context, ses: Session): Win? {
        val p = params(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        )
        placeNotifWin(ses, p)
        return add(host(ses.owner, FrameLayout(a)) { NotifContent(ses) }, p)
    }

    private fun placeNotifWin(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val w = if (ses.notifSize.width > 0) ses.notifSize.width else (56f * ses.density).roundToInt()
        val h = if (ses.notifSize.height > 0) ses.notifSize.height else (48f * ses.density).roundToInt()
        val pad = (6f * ses.density).roundToInt()
        // Place neatly beside or slightly above the pet without covering its center body
        val preferRight = ses.sim.x < ses.area.width() * 0.65f
        val targetX = if (preferRight) {
            (ses.sim.x + ses.sim.r * 1.15f).roundToInt()
        } else {
            (ses.sim.x - ses.sim.r * 1.15f - w).roundToInt()
        }.coerceIn(pad, max(pad, ses.area.width() - w - pad))
        val targetY = (ses.sim.y - ses.sim.r * 1.3f - h * 0.4f).roundToInt()
            .coerceIn(pad, max(pad, ses.area.height() - h - pad))
        val x = ses.area.left + targetX
        val y = ses.area.top + targetY
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun NotifContent(ses: Session) {
        val items = ses.pendingNotifs
        if (items.isEmpty()) return
        AntiGemPetTheme {
            androidx.compose.foundation.layout.Box(
                Modifier.onSizeChanged { sz ->
                    if (sz != ses.notifSize) {
                        ses.notifSize = sz
                        notifWin?.let { n -> if (placeNotifWin(ses, n.params)) update(n) }
                    }
                }
            ) {
                PendingNotifAppBadges(
                    items = items,
                    showCountBadge = ses.settings.companion.notifShowCountBadge,
                    onOpenApp = { pkg ->
                        PetEventManager.mediaAndNotifHandler?.openPendingApp(pkg)
                    }
                )
            }
        }
    }

    // ---- interactive bathroom puddles / poops windows ----

    private fun syncMessWindows(ses: Session, messes: List<ActiveMessItem>) {
        if (session !== ses) return
        val wantedIds = messes.map { it.id }.toSet()
        val iter = messWins.iterator()
        while (iter.hasNext()) {
            val (id, w) = iter.next()
            if (id !in wantedIds) {
                remove(w)
                iter.remove()
            }
        }
        val boxPx = (52f * ses.density).roundToInt().coerceAtLeast(48)
        messes.forEach { item ->
            val existing = messWins.firstOrNull { it.first == item.id }?.second
            val x = (ses.area.left + item.fx * ses.area.width() - boxPx / 2f).roundToInt()
                .coerceIn(ses.area.left, max(ses.area.left, ses.area.right - boxPx))
            val y = (ses.area.top + item.fy * ses.area.height() - boxPx / 2f).roundToInt()
                .coerceIn(ses.area.top, max(ses.area.top, ses.area.bottom - boxPx))
            if (existing == null) {
                val p = params(boxPx, boxPx, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
                p.x = x
                p.y = y
                add(host(ses.owner, FrameLayout(appContext)) { MessOverlayTile(item) }, p)?.let { w ->
                    messWins.add(item.id to w)
                }
            } else if (existing.params.x != x || existing.params.y != y) {
                existing.params.x = x
                existing.params.y = y
                update(existing)
            }
        }
    }

    @Composable
    private fun MessOverlayTile(item: ActiveMessItem) {
        var t by remember(item.id) { mutableFloatStateOf(0f) }
        LaunchedEffect(item.id) {
            while (true) {
                delay(45L)
                t += 0.045f
            }
        }
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .testTag("overlay_mess_${item.id}")
                .clickable {
                    PetEventManager.livingController?.cleanMess(item.id)
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawActiveMessVisual(
                    kind = item.kind,
                    petKind = item.petKind,
                    hasFlies = item.hasFlies,
                    animT = t
                )
            }
        }
    }

    // ---- window & lifecycle helpers ----

    private fun screenArea(a: Context, w: WindowManager): Pair<Rect, Int>? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                val m = w.maximumWindowMetrics
                val b = m.bounds
                val ins = m.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                Rect(b.left + ins.left, b.top + ins.top, b.right - ins.right, b.bottom - ins.bottom) to b.width()
            } else {
                @Suppress("DEPRECATION") val display = w.defaultDisplay
                val usable = DisplayMetrics()
                @Suppress("DEPRECATION") display.getMetrics(usable)
                val real = DisplayMetrics()
                @Suppress("DEPRECATION") display.getRealMetrics(real)
                @SuppressLint("DiscouragedApi", "InternalInsetResource")
                val id = a.resources.getIdentifier("status_bar_height", "dimen", "android")
                val top = if (id > 0) a.resources.getDimensionPixelSize(id) else (24 * real.density).roundToInt()
                Rect(0, top, usable.widthPixels, usable.heightPixels) to real.widthPixels
            }
        }.onFailure { Log.w(TAG, "screenArea: ${it.message}") }
            .getOrNull()
            ?.takeIf { it.first.width() > 0 && it.first.height() > 0 }
    }

    private fun params(width: Int, height: Int, flags: Int): WindowManager.LayoutParams = WindowManager.LayoutParams(
        width,
        height,
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        title = "AntiGem pet"
    }

    private fun host(owner: OverlayOwner, root: FrameLayout, content: @Composable () -> Unit): FrameLayout {
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        root.addView(
            ComposeView(root.context).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent(content)
            },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        return root
    }

    private fun add(root: View, p: WindowManager.LayoutParams): Win? {
        val w = wm ?: return null
        val res = runCatching { w.addView(root, p) }
        if (res.isFailure) {
            Log.w(TAG, "addView failed: ${res.exceptionOrNull()?.message}")
            return null
        }
        return Win(root, p)
    }

    private fun remove(win: Win?): Win? {
        win?.let { runCatching { wm?.removeView(it.view) } }
        return null
    }

    private fun update(win: Win) {
        runCatching { wm?.updateViewLayout(win.view, win.params) }
    }

    private fun watchOverlayOp() {
        if (opWatch != null) return
        val ops = appContext.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return
        val listener = AppOpsManager.OnOpChangedListener { _, pkg ->
            if (pkg == appContext.packageName) {
                main.post {
                    if (!canDraw()) {
                        session?.let { persistPosition(it) }
                        onPermissionRevoked()
                    }
                }
            }
        }
        opWatch = listener
        runCatching {
            ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, appContext.packageName, listener)
        }
    }

    private fun unwatchOverlayOp() {
        val listener = opWatch ?: return
        opWatch = null
        val ops = appContext.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return
        runCatching { ops.stopWatchingMode(listener) }
    }

    private fun watchConfigChanges() {
        if (configCallbacks != null) return
        val cb = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = onResize()
            override fun onLowMemory() = Unit
        }
        configCallbacks = cb
        appContext.registerComponentCallbacks(cb)
    }

    private fun unwatchConfigChanges() {
        val cb = configCallbacks ?: return
        configCallbacks = null
        runCatching { appContext.unregisterComponentCallbacks(cb) }
    }

    /**
     * Exact touch handling ported from AntiGem's `PetTouchFrame`.
     * Tracks raw screen coordinates so dragging works smoothly even while the window itself moves.
     */
    @SuppressLint("ViewConstructor")
    private inner class PetTouchFrame(context: Context, private val ses: Session) : FrameLayout(context) {
        private val sim = ses.sim
        private val vc = ViewConfiguration.get(context)
        private val slop = vc.scaledTouchSlop.toFloat()
        private val doubleTapSlop = vc.scaledDoubleTapSlop.toFloat()
        private val doubleTapMs = ViewConfiguration.getDoubleTapTimeout().toLong()

        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var upX = 0f
        private var upY = 0f
        private var dragging = false
        private var longFired = false
        private var tapPending = false
        private var secondTap = false
        private var downZone = TouchZone.GENERAL
        private var tracker: VelocityTracker? = null

        private val longPress = Runnable {
            longFired = true
            if (sim.tuning.haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            sim.onLongPress()
        }
        private val singleTap = Runnable {
            tapPending = false
            sim.onTap(downZone)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!ses.onBody(e.x, e.y)) return false
                    downX = e.rawX
                    downY = e.rawY
                    lastX = downX
                    lastY = downY
                    dragging = false
                    longFired = false
                    secondTap = tapPending && hypot(downX - upX, downY - upY) < doubleTapSlop
                    if (tapPending) {
                        removeCallbacks(singleTap)
                        tapPending = false
                        if (!secondTap) sim.onTap(downZone)
                    }
                    downZone = sim.classifyTouchZone(e.x + ses.frame[0], e.y + ses.frame[1])
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain()
                    track(e)
                    sim.onPress(ses.side(e.x), downZone)
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    track(e)
                    if (!dragging && hypot(e.rawX - downX, e.rawY - downY) > slop) {
                        dragging = true
                        secondTap = false
                        removeCallbacks(longPress)
                        sim.onDragStart()
                    } else if (dragging) {
                        sim.onDrag(e.rawX - lastX, e.rawY - lastY)
                    }
                    if (dragging) {
                        lastX = e.rawX
                        lastY = e.rawY
                    }
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPress)
                    track(e)
                    when {
                        dragging -> {
                            val t = tracker
                            t?.computeCurrentVelocity(1000)
                            sim.onDragEnd(t?.xVelocity ?: 0f, t?.yVelocity ?: 0f)
                            persistPosition(ses)
                        }
                        longFired -> Unit
                        secondTap -> {
                            secondTap = false
                            sim.onDoubleTap()
                        }
                        else -> {
                            tapPending = true
                            upX = e.rawX
                            upY = e.rawY
                            postDelayed(singleTap, doubleTapMs)
                        }
                    }
                    dragging = false
                    tracker?.recycle()
                    tracker = null
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPress)
                    if (dragging) {
                        sim.onDragEnd(0f, 0f)
                        persistPosition(ses)
                    }
                    dragging = false
                    secondTap = false
                    tracker?.recycle()
                    tracker = null
                }
            }
            return true
        }

        private fun track(e: MotionEvent) {
            val t = tracker ?: return
            val copy = MotionEvent.obtain(e)
            copy.setLocation(e.rawX, e.rawY)
            t.addMovement(copy)
            copy.recycle()
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(longPress)
            removeCallbacks(singleTap)
            tracker?.recycle()
            tracker = null
            super.onDetachedFromWindow()
        }
    }

    @SuppressLint("ViewConstructor")
    private class OutsideFrame(context: Context, private val onOutside: () -> Unit) : FrameLayout(context) {
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                onOutside()
                return true
            }
            return super.dispatchTouchEvent(ev)
        }
    }

    private companion object {
        const val TAG = "PetOverlayManager"
        const val ID_FX = "fx"
        const val ID_BUBBLE = "bubble"
    }
}
