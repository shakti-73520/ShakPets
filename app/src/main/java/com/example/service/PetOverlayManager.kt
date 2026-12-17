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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.unit.sp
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
    private var buddyStageWin: Win? = null
    private var buddyWin: Win? = null
    private var petWin: Win? = null
    private var stageWin: Win? = null
    private var menuWin: Win? = null
    private var notifWin: Win? = null
    private var clipboardWin: Win? = null
    private var musicControlsWin: Win? = null
    private var miniGameWin: Win? = null
    private val messWins = mutableListOf<Pair<String, Win>>()
    private var atmosphereJob: Job? = null
    private var settingsJob: Job? = null
    private var packsJob: Job? = null
    private var notifsJob: Job? = null
    private var clipJob: Job? = null
    private var musicCtrlJob: Job? = null
    private var miniGameJob: Job? = null
    private var messJob: Job? = null
    private var toyJob: Job? = null
    private var chaosJob: Job? = null
    private var keyboardJob: Job? = null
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

        var buddySim: PetSim? = null
        var buddyArt by mutableStateOf<PetArt?>(null)
        val buddyFrame = FloatArray(4)
        private val buddyHit = FloatArray(4)
        var buddyW = 0
        var buddyH = 0
        var buddyStageX = 0
        var buddyStageY = 0
        var buddyStageHideJob: Job? = null
        var stageW = 0
        var stageH = 0
        var stageUp = 0f
        var stageX = 0
        var stageY = 0
        var menuSize = IntSize.Zero
        var notifSize = IntSize.Zero
        var clipSize = IntSize.Zero
        var musicCtrlSize = IntSize.Zero
        var pendingNotifs by mutableStateOf<List<PendingAppNotification>>(emptyList())
        var activeClip by mutableStateOf<com.example.companion.tools.ClipboardBasketItem?>(null)
        var musicMicroVisible by mutableStateOf(false)
        var musicMicroPlaying by mutableStateOf(false)
        var musicMicroLocal by mutableStateOf(false)
        var hideJob: Job? = null
        var stageHideJob: Job? = null
        var lastSavedFx = -1f
        var lastSavedFy = -1f
        var lastSaveAt = 0L
        var lastPeeOverlayActive = false
        var keyboardInsetPx = 0
        var displayBottomPx = 0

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

        fun wantBuddyFrame(): Boolean {
            val bs = buddySim ?: return false
            val ba = buddyArt ?: return false
            ba.windowFrame(bs, buddyFrame)
            val w = quantize(ceil(buddyFrame[2] - buddyFrame[0]).toInt().coerceAtLeast(16))
            val h = quantize(ceil(buddyFrame[3] - buddyFrame[1]).toInt().coerceAtLeast(16))
            if (w == buddyW && h == buddyH) return false
            buddyW = w
            buddyH = h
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

        fun onBuddyBody(lx: Float, ly: Float): Boolean {
            val bs = buddySim ?: return false
            val ba = buddyArt ?: return false
            val bx = lx + buddyFrame[0]
            val by = ly + buddyFrame[1]
            if (ba.hitFrame(bs, buddyHit)) {
                return bx in buddyHit[0]..buddyHit[2] && by in buddyHit[1]..buddyHit[3]
            }
            val r = max(bs.r * 1.45f, 24f * density)
            return abs(bx) <= r && abs(by) <= r
        }

        /** -1 left half, +1 right half relative to the pet body center. */
        fun side(lx: Float): Int = if (lx + frame[0] < 0f) -1 else 1
        fun buddySide(lx: Float): Int = if (lx + buddyFrame[0] < 0f) -1 else 1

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

        // Layer order: full-screen atmosphere FIRST (underneath pet/stage/menu), then stage, buddy, then primary pet.
        atmosphereWin = addAtmosphere(appContext, ses)
        stageWin = addStage(appContext, ses)
        petWin = addPet(appContext, ses)
        if (petWin == null) {
            stop()
            return false
        }
        syncBuddyWindows(ses)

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
        clipJob = newScope.launch {
            PetEventManager.smartClipboard?.activePill?.collect { item ->
                ses.activeClip = item
                syncClipboardWindow(ses)
            }
        }
        musicCtrlJob = newScope.launch {
            val extFlow = PetEventManager.mediaAndNotifHandler?.musicQuickState
                ?: kotlinx.coroutines.flow.MutableStateFlow(com.example.companion.MediaAndNotifHandler.MusicQuickControlState())
            val locFlow = PetEventManager.localMusicController?.state
                ?: kotlinx.coroutines.flow.MutableStateFlow(com.example.companion.music.LocalMusicState())
            kotlinx.coroutines.flow.combine(extFlow, locFlow) { ext, loc ->
                val useLocal = loc.currentTrack != null
                Triple(
                    useLocal || ext.visible,
                    if (useLocal) loc.isPlaying else ext.isPlaying,
                    useLocal
                )
            }.collect { (vis, playing, isLocal) ->
                ses.musicMicroVisible = vis
                ses.musicMicroPlaying = playing
                ses.musicMicroLocal = isLocal
                syncMusicControlsWindow(ses)
            }
        }
        miniGameJob = newScope.launch {
            PetEventManager.miniGameController.state.collect { mg ->
                syncMiniGameWindow(ses, mg.active)
            }
        }
        messJob = newScope.launch {
            PetEventManager.livingRuntimeFlow(appContext).collect { livingState ->
                syncMessWindows(ses, livingState.activeMesses)
            }
        }
        toyJob = newScope.launch {
            launch {
                PetEventManager.buddyController.toyState.collect {
                    syncAtmosphereWindow(ses, PetEventManager.atmosphereStateFlow(appContext).value)
                }
            }
            launch {
                PetEventManager.buddyController.arenaState.collect {
                    syncAtmosphereWindow(ses, PetEventManager.atmosphereStateFlow(appContext).value)
                }
            }
        }
        chaosJob = newScope.launch {
            PetEventManager.chaosController.overlayState.collect {
                syncAtmosphereWindow(ses, PetEventManager.atmosphereStateFlow(appContext).value)
            }
        }
        ses.displayBottomPx = fullDisplayBottom(windowManager, ses.area)
        if (Build.VERSION.SDK_INT >= 30) {
            atmosphereWin?.view?.setOnApplyWindowInsetsListener { v, insets ->
                val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                val navBar = (ses.displayBottomPx - ses.area.bottom).coerceAtLeast(0)
                val inset = (imeBottom - navBar).coerceAtLeast(0)
                val minKb = (48f * ses.density).roundToInt()
                applyKeyboardBounds(ses, if (inset >= minKb) inset else 0)
                v.onApplyWindowInsets(insets)
            }
        }
        keyboardJob = newScope.launch {
            while (isActive) {
                val inset = detectKeyboardInsetPx(ses, windowManager)
                applyKeyboardBounds(ses, inset)
                delay(260L)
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
        clipJob?.cancel()
        clipJob = null
        musicCtrlJob?.cancel()
        musicCtrlJob = null
        miniGameJob?.cancel()
        miniGameJob = null
        messJob?.cancel()
        messJob = null
        toyJob?.cancel()
        toyJob = null
        chaosJob?.cancel()
        chaosJob = null
        keyboardJob?.cancel()
        keyboardJob = null
        PetEventManager.stop()
        val ses = session
        if (ses != null) {
            persistPosition(ses)
            ses.hideJob?.cancel()
            ses.stageHideJob?.cancel()
            ses.buddyStageHideJob?.cancel()
        }
        messWins.forEach { (_, w) -> remove(w) }
        messWins.clear()
        notifWin = remove(notifWin)
        clipboardWin = remove(clipboardWin)
        musicControlsWin = remove(musicControlsWin)
        miniGameWin = remove(miniGameWin)
        menuWin = remove(menuWin)
        buddyWin = remove(buddyWin)
        buddyStageWin = remove(buddyStageWin)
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
        syncBuddyWindows(ses)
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
        ses.displayBottomPx = fullDisplayBottom(windowManager, ses.area)
        ses.keyboardInsetPx = detectKeyboardInsetPx(ses, windowManager)
        val effH = effectiveBoundsH(ses)
        ses.sim.boundsW = ses.area.width().toFloat()
        ses.sim.boundsH = effH
        ses.sim.x = fx * ses.sim.boundsW
        ses.sim.y = (fy * ses.area.height().toFloat()).coerceAtMost(max(ses.sim.r * 1.9f, effH - ses.sim.r * 1.5f))
        ses.buddySim?.let { bs ->
            val bfx = (bs.x / oldW).coerceIn(0f, 1f)
            val bfy = (bs.y / oldH).coerceIn(0f, 1f)
            bs.boundsW = ses.area.width().toFloat()
            bs.boundsH = effH
            bs.x = bfx * bs.boundsW
            bs.y = (bfy * ses.area.height().toFloat()).coerceAtMost(max(bs.r * 1.9f, effH - bs.r * 1.5f))
            bs.poke()
        }
        ses.recomputeStageSize()
        stageWin?.let { w ->
            w.params.width = ses.stageW
            w.params.height = ses.stageH
            placeStage(ses, w.params)
            update(w)
        }
        buddyStageWin?.let { w ->
            w.params.width = ses.stageW
            w.params.height = ses.stageH
            placeBuddyStage(ses, w.params)
            update(w)
        }
        syncMessWindows(ses, PetEventManager.livingController?.activeMesses ?: emptyList())
        ses.sim.poke()
        syncBuddyWindows(ses)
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
        syncClipboardWindow(ses)
        syncMusicControlsWindow(ses)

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
        val fullH = ses.area.height().toFloat()
        if (s.x < 0f || s.boundsW <= 0f || fullH <= 0f) return
        val fx = (s.x / s.boundsW).coerceIn(0f, 1f)
        val fy = (s.y / fullH).coerceIn(0f, 1f)
        ses.lastSavedFx = fx
        ses.lastSavedFy = fy
        ses.lastSaveAt = SystemClock.uptimeMillis()
        PetPreferences.savePosition(fx, fy, s.sleeping)
    }

    private fun maybePersistPosition(ses: Session) {
        val s = ses.sim
        val fullH = ses.area.height().toFloat()
        if (s.held || s.boundsW <= 0f || fullH <= 0f || s.x < 0f) return
        if (hypot(s.vx, s.vy) > 15f) return
        val now = SystemClock.uptimeMillis()
        if (now - ses.lastSaveAt < 1800L) return
        val fx = (s.x / s.boundsW).coerceIn(0f, 1f)
        val fy = (s.y / fullH).coerceIn(0f, 1f)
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
        return add(host(ses.owner, PetTouchFrame(a, ses, isBuddy = false)) { PetBody(ses) }, p)
    }

    private fun syncBuddyWindows(ses: Session) {
        if (session !== ses) return
        val bCfg = ses.settings.companion.buddy
        if (!bCfg.enabled) {
            PetEventManager.bindBuddySim(ses.sim, null)
            ses.buddyStageHideJob?.cancel()
            ses.buddyStageHideJob = null
            buddyWin = remove(buddyWin)
            buddyStageWin = remove(buddyStageWin)
            ses.buddySim = null
            ses.buddyArt = null
            return
        }

        val buddySettings = ses.settings.copy(
            kind = bCfg.buddyKind,
            packId = bCfg.buddyPackId ?: "",
            looks = mapOf(bCfg.buddyKind to com.example.pet.PetLook(palette = bCfg.buddyPalette)),
            size = (ses.settings.size * bCfg.buddySizeScale).coerceIn(0.45f, 1.65f)
        )
        val buddyD = ses.density * buddySettings.size
        val buddyArt = createArtFor(buddySettings, buddyD, live = true)
        val existingSim = ses.buddySim
        val buddySim = existingSim ?: PetSim(buddyD).apply {
            boundsW = ses.area.width().toFloat()
            boundsH = effectiveBoundsH(ses)
            greet = false
            x = (ses.sim.x + ses.sim.r * 2.5f).coerceIn(r * 1.4f, max(r * 1.4f, boundsW - r * 1.4f))
            y = ses.sim.y.coerceIn(r * 2.0f, max(r * 2.0f, boundsH - r * 1.6f))
        }
        buddySim.d = buddyD
        buddySim.art = buddyArt
        buddySim.petKind = bCfg.buddyKind
        buddySim.pokeZonesEnabled = ses.settings.companion.living.pokeZonesEnabled
        buddySim.livingEffectsEnabled = ses.settings.companion.living.effectsEnabled
        buddySim.tuning = buddySettings.tuning()
        buddySim.lines = linesFor(buddySettings)
        ses.buddySim = buddySim
        ses.buddyArt = buddyArt
        ses.wantBuddyFrame()

        if (buddyStageWin == null) {
            buddyStageWin = addBuddyStage(appContext, ses)
        } else {
            buddyStageWin?.let { w ->
                w.params.width = ses.stageW
                w.params.height = ses.stageH
                placeBuddyStage(ses, w.params)
                update(w)
            }
        }
        if (buddyWin == null) {
            buddyWin = addBuddyPet(appContext, ses)
        }
        PetEventManager.bindBuddySim(ses.sim, buddySim)
        buddySim.poke()
        followBuddy(ses)
    }

    private fun followBuddy(ses: Session) {
        if (session !== ses) return
        val bs = ses.buddySim ?: return
        buddyWin?.let { w ->
            val resized = ses.wantBuddyFrame()
            if (resized) {
                w.params.width = ses.buddyW
                w.params.height = ses.buddyH
            }
            if (placeBuddyPet(ses, w.params) || resized) update(w)
        }
        buddyStageWin?.let { w ->
            if (bs.speechVisible || particlesAlive(bs) || bs.trick == Trick.EAT) {
                ses.buddyStageHideJob?.cancel()
                ses.buddyStageHideJob = null
                if (placeBuddyStage(ses, w.params)) update(w)
                if (w.view.visibility != View.VISIBLE) w.view.visibility = View.VISIBLE
            } else if (w.view.visibility == View.VISIBLE && ses.buddyStageHideJob == null) {
                ses.buddyStageHideJob = scope?.launch {
                    delay(350)
                    ses.buddyStageHideJob = null
                    if (session === ses) w.view.visibility = View.GONE
                }
            }
        }
    }

    private fun addBuddyPet(a: Context, ses: Session): Win? {
        val p = params(ses.buddyW, ses.buddyH, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        if (Build.VERSION.SDK_INT >= 34) p.setCanPlayMoveAnimation(false)
        placeBuddyPet(ses, p)
        return add(host(ses.owner, PetTouchFrame(a, ses, isBuddy = true)) { BuddyPetBody(ses) }, p)
    }

    private fun placeBuddyPet(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val bs = ses.buddySim ?: return false
        val x = (ses.area.left + bs.x + ses.buddyFrame[0]).roundToInt()
        val y = (ses.area.top + bs.y + ses.buddyFrame[1]).roundToInt()
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun BuddyPetBody(ses: Session) {
        val bs = ses.buddySim ?: return
        val art = ses.buddyArt ?: return
        val opacity = ses.settings.opacity
        val haptic = LocalHapticFeedback.current
        SideEffect {
            bs.hapticLight = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            bs.hapticStrong = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        }
        LaunchedEffect(bs) { runPetLoop(bs) }
        LaunchedEffect(bs) { snapshotFlow { bs.frame }.collect { followBuddy(ses) } }

        Canvas(
            Modifier
                .fillMaxSize()
                .then(if (opacity < 0.99f) Modifier.graphicsLayer { alpha = opacity } else Modifier)
        ) {
            bs.frame
            translate(left = -ses.buddyFrame[0] - size.width / 2f, top = -ses.buddyFrame[1] - size.height / 2f) {
                drawPet(bs, art, particles = false)
            }
        }
    }

    private fun addBuddyStage(a: Context, ses: Session): Win? {
        val p = params(ses.stageW, ses.stageH, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        p.alpha = passThroughAlpha(a)
        placeBuddyStage(ses, p)
        val root = host(ses.owner, FrameLayout(a)) { BuddyStage(ses) }
        root.visibility = View.GONE
        return add(root, p)
    }

    private fun placeBuddyStage(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val bs = ses.buddySim ?: return false
        val x = (ses.area.left + bs.x - ses.stageW / 2f).roundToInt()
            .coerceIn(0, max(0, ses.screenW - ses.stageW))
        val y = (ses.area.top + bs.y - ses.stageUp).roundToInt()
        ses.buddyStageX = x
        ses.buddyStageY = y
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun BuddyStage(ses: Session) {
        val bs = ses.buddySim ?: return
        val art = ses.buddyArt ?: return
        val opacity = ses.settings.opacity
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                Canvas(
                    Modifier
                        .layoutId(ID_FX)
                        .then(if (opacity < 0.99f) Modifier.graphicsLayer { alpha = opacity } else Modifier)
                ) {
                    bs.frame
                    drawParticles(bs, art, (ses.buddyStageX - ses.area.left).toFloat(), (ses.buddyStageY - ses.area.top).toFloat())
                }
                AnimatedVisibility(
                    visible = bs.speechVisible,
                    modifier = Modifier.layoutId(ID_BUBBLE),
                    enter = fadeIn() + scaleIn(initialScale = 0.6f, transformOrigin = TransformOrigin(0.5f, 1f)),
                    exit = fadeOut() + scaleOut(targetScale = 0.8f, transformOrigin = TransformOrigin(0.5f, 1f))
                ) {
                    MascotSpeechBubble(bs.speechText)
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
                bs.frame
                fx.place(0, 0)
                if (bubble != null) {
                    val at = anchorAboveHead(bs, bubble.width, bubble.height, ses.area.width(), pad)
                    bubble.place(ses.area.left + at.x - ses.buddyStageX, ses.area.top + at.y - ses.buddyStageY)
                }
            }
        }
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

        Box(Modifier.fillMaxSize()) {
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
            if (s.positionLocked) {
                androidx.compose.material3.Text(
                    text = "🔒",
                    modifier = Modifier
                        .align(androidx.compose.ui.Alignment.TopEnd)
                        .padding(2.dp),
                    fontSize = 15.sp
                )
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
        val toyActive = PetEventManager.buddyController.toyState.value.active
        val arenaActive = PetEventManager.buddyController.arenaState.value.active
        val chaosActive = PetEventManager.chaosController.overlayState.value.hasVisuals
        ses.lastPeeOverlayActive = peeActive
        val shouldShow = (atm.active && ses.settings.companion.atmosphere.globalEnabled) || peeActive || toyActive || arenaActive || chaosActive
        val targetVis = if (shouldShow) View.VISIBLE else View.GONE
        if (w.view.visibility != targetVis) {
            w.view.visibility = targetVis
        }
    }

    @Composable
    private fun AtmosphereOverlay(ses: Session) {
        val ctrl = remember { PetEventManager.atmosphereController(appContext) }
        val state by ctrl.state.collectAsState()
        val toy by PetEventManager.buddyController.toyState.collectAsState()
        val arena by PetEventManager.buddyController.arenaState.collectAsState()
        val chaos by PetEventManager.chaosController.overlayState.collectAsState()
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
            if (arena.active) {
                drawBuddyArena(
                    arena = arena,
                    left = ses.area.left.toFloat(),
                    top = ses.area.top.toFloat(),
                    density = ses.density
                )
            }
            if (toy.active) {
                drawBuddyToy(
                    toy = toy,
                    left = ses.area.left.toFloat(),
                    top = ses.area.top.toFloat(),
                    cx = ses.area.left + toy.x,
                    cy = ses.area.top + toy.y,
                    density = ses.density
                )
            }
            if (chaos.hasVisuals) {
                drawChaosOverlay(
                    chaos = chaos,
                    left = ses.area.left.toFloat(),
                    top = ses.area.top.toFloat(),
                    viewWidth = size.width,
                    density = ses.density
                )
            }
        }
    }

    private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawChaosOverlay(
        chaos: com.example.companion.chaos.ChaosOverlayState,
        left: Float,
        top: Float,
        viewWidth: Float,
        density: Float
    ) {
        val themeColor = when (chaos.themeKind) {
            com.example.pet.PetKind.CINDER -> androidx.compose.ui.graphics.Color(0xFFFF6D00)
            com.example.pet.PetKind.FROST -> androidx.compose.ui.graphics.Color(0xFF4FC3F7)
            com.example.pet.PetKind.KITSU -> androidx.compose.ui.graphics.Color(0xFFFFAB40)
            com.example.pet.PetKind.GEMMY -> androidx.compose.ui.graphics.Color(0xFFE040FB)
            com.example.pet.PetKind.BEEP -> androidx.compose.ui.graphics.Color(0xFF00E676)
            com.example.pet.PetKind.MOCHI -> androidx.compose.ui.graphics.Color(0xFFFF80AB)
            com.example.pet.PetKind.MIST -> androidx.compose.ui.graphics.Color(0xFFB388FF)
            com.example.pet.PetKind.LOTL -> androidx.compose.ui.graphics.Color(0xFF18FFFF)
            com.example.pet.PetKind.PACK -> androidx.compose.ui.graphics.Color(0xFFFFD54F)
        }

        // 1. Pet-specific footprint & particle trails
        for (tp in chaos.trails) {
            val tx = left + tp.x
            val ty = top + tp.y
            when (tp.kind) {
                com.example.pet.PetKind.BEEP -> {
                    val sz = 6.5f * density
                    drawRect(
                        color = themeColor.copy(alpha = tp.alpha * 0.78f),
                        topLeft = androidx.compose.ui.geometry.Offset(tx - sz * 0.5f, ty - sz * 0.5f),
                        size = androidx.compose.ui.geometry.Size(sz, sz)
                    )
                }
                com.example.pet.PetKind.MOCHI,
                com.example.pet.PetKind.KITSU -> {
                    // Cute pawprint: main pad + 3 toe beans
                    val padR = 3.6f * density
                    val toeR = 1.6f * density
                    drawCircle(themeColor.copy(alpha = tp.alpha * 0.7f), padR, androidx.compose.ui.geometry.Offset(tx, ty))
                    drawCircle(themeColor.copy(alpha = tp.alpha * 0.7f), toeR, androidx.compose.ui.geometry.Offset(tx - 3.6f * density, ty - 4.2f * density))
                    drawCircle(themeColor.copy(alpha = tp.alpha * 0.7f), toeR, androidx.compose.ui.geometry.Offset(tx, ty - 5.2f * density))
                    drawCircle(themeColor.copy(alpha = tp.alpha * 0.7f), toeR, androidx.compose.ui.geometry.Offset(tx + 3.6f * density, ty - 4.2f * density))
                }
                com.example.pet.PetKind.FROST,
                com.example.pet.PetKind.GEMMY -> {
                    // Glowing crystal diamond
                    val dSz = 5.5f * density
                    withTransform({
                        translate(tx, ty)
                        rotate(45f, androidx.compose.ui.geometry.Offset.Zero)
                    }) {
                        drawRect(
                            color = themeColor.copy(alpha = tp.alpha * 0.75f),
                            topLeft = androidx.compose.ui.geometry.Offset(-dSz * 0.5f, -dSz * 0.5f),
                            size = androidx.compose.ui.geometry.Size(dSz, dSz)
                        )
                    }
                }
                else -> {
                    drawCircle(
                        color = themeColor.copy(alpha = tp.alpha * 0.45f),
                        radius = 6.2f * density,
                        center = androidx.compose.ui.geometry.Offset(tx, ty)
                    )
                    drawCircle(
                        color = themeColor.copy(alpha = tp.alpha * 0.8f),
                        radius = 3.5f * density,
                        center = androidx.compose.ui.geometry.Offset(tx, ty)
                    )
                }
            }
        }

        // 2. Screen-edge Trampoline Pad (legs + bounce mat + neon rim)
        if (chaos.trampolineActive) {
            val tx = left + chaos.trampolineX
            val ty = top + chaos.trampolineY
            val pw = 58f * density
            val ph = 11f * density
            val legH = 12f * density
            // Metal legs
            drawLine(
                color = androidx.compose.ui.graphics.Color(0xFFB0BEC5),
                start = androidx.compose.ui.geometry.Offset(tx - pw * 0.36f, ty + ph * 0.35f),
                end = androidx.compose.ui.geometry.Offset(tx - pw * 0.44f, ty + ph * 0.35f + legH),
                strokeWidth = 3f * density,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawLine(
                color = androidx.compose.ui.graphics.Color(0xFFB0BEC5),
                start = androidx.compose.ui.geometry.Offset(tx + pw * 0.36f, ty + ph * 0.35f),
                end = androidx.compose.ui.geometry.Offset(tx + pw * 0.44f, ty + ph * 0.35f + legH),
                strokeWidth = 3f * density,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            // Outer neon frame & dark mat
            drawRoundRect(
                color = themeColor.copy(alpha = 0.92f),
                topLeft = androidx.compose.ui.geometry.Offset(tx - pw * 0.5f, ty - ph * 0.5f),
                size = androidx.compose.ui.geometry.Size(pw, ph),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(ph * 0.5f, ph * 0.5f)
            )
            drawRoundRect(
                color = androidx.compose.ui.graphics.Color(0xFF1F1635),
                topLeft = androidx.compose.ui.geometry.Offset(tx - pw * 0.38f, ty - ph * 0.32f),
                size = androidx.compose.ui.geometry.Size(pw * 0.76f, ph * 0.55f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(ph * 0.25f, ph * 0.25f)
            )
            drawArenaBanner("BOING!", tx, ty - 18f * density, density)
        }

        // 3. Left & Right Swirling Gravity Portals
        if (chaos.portalsActive) {
            val pulse = 1f + 0.14f * kotlin.math.sin(chaos.portalPhase * 2f * Math.PI.toFloat())
            val prW = 14f * density * pulse
            val prH = 42f * density * pulse
            val lx = left + 2f * density
            val ly = top + chaos.portalLeftY - prH * 0.5f
            val rx = viewWidth - prW - 2f * density
            val ry = top + chaos.portalRightY - prH * 0.5f
            // Left Blue Portal
            drawOval(androidx.compose.ui.graphics.Color(0xFF40C4FF).copy(alpha = 0.38f), androidx.compose.ui.geometry.Offset(lx - 3f * density, ly - 4f * density), androidx.compose.ui.geometry.Size(prW + 6f * density, prH + 8f * density))
            drawOval(androidx.compose.ui.graphics.Color(0xFF00B0FF).copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(lx, ly), androidx.compose.ui.geometry.Size(prW, prH))
            drawOval(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(lx + prW * 0.25f, ly + prH * 0.2f), androidx.compose.ui.geometry.Size(prW * 0.5f, prH * 0.6f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * density))
            // Right Orange Portal
            drawOval(androidx.compose.ui.graphics.Color(0xFFFF9100).copy(alpha = 0.38f), androidx.compose.ui.geometry.Offset(rx - 3f * density, ry - 4f * density), androidx.compose.ui.geometry.Size(prW + 6f * density, prH + 8f * density))
            drawOval(androidx.compose.ui.graphics.Color(0xFFFF6D00).copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(rx, ry), androidx.compose.ui.geometry.Size(prW, prH))
            drawOval(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(rx + prW * 0.25f, ry + prH * 0.2f), androidx.compose.ui.geometry.Size(prW * 0.5f, prH * 0.6f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * density))
        }

        // 4. Gravity Magnet / Rotating Black Hole Vortex
        if (chaos.magnetActive) {
            val mx = left + chaos.magnetX
            val my = top + chaos.magnetY
            withTransform({
                translate(mx, my)
                rotate(chaos.magnetRotDeg, androidx.compose.ui.geometry.Offset.Zero)
            }) {
                drawCircle(
                    color = themeColor.copy(alpha = 0.32f),
                    radius = 36f * density,
                    center = androidx.compose.ui.geometry.Offset.Zero
                )
                for (arm in 0 until 4) {
                    val ang = (arm * 90f) * (Math.PI.toFloat() / 180f)
                    drawLine(
                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.82f),
                        start = androidx.compose.ui.geometry.Offset(kotlin.math.cos(ang) * 10f * density, kotlin.math.sin(ang) * 10f * density),
                        end = androidx.compose.ui.geometry.Offset(kotlin.math.cos(ang + 0.55f) * 32f * density, kotlin.math.sin(ang + 0.55f) * 32f * density),
                        strokeWidth = 2.6f * density,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                }
            }
            drawCircle(
                color = androidx.compose.ui.graphics.Color(0xFF120A24),
                radius = 15f * density,
                center = androidx.compose.ui.geometry.Offset(mx, my)
            )
            drawCircle(
                color = themeColor,
                radius = 17f * density,
                center = androidx.compose.ui.geometry.Offset(mx, my),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f * density)
            )
        }

        // 5. Earthquake Concentric Shockwave Rings + Ground Cracks
        if (chaos.shockwaveActive && chaos.shockwaveAlpha > 0f) {
            val sx = left + chaos.shockwaveX
            val sy = top + chaos.shockwaveY
            drawCircle(
                color = themeColor.copy(alpha = chaos.shockwaveAlpha * 0.85f),
                radius = chaos.shockwaveRadius,
                center = androidx.compose.ui.geometry.Offset(sx, sy),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.5f * density)
            )
            drawCircle(
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = chaos.shockwaveAlpha * 0.65f),
                radius = chaos.shockwaveRadius * 0.68f,
                center = androidx.compose.ui.geometry.Offset(sx, sy),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f * density)
            )
        }

        // 6. Tornado Swirling Funnel Rings
        if (chaos.tornadoActive) {
            val tx = left + chaos.tornadoX
            val ty = top + chaos.tornadoY
            for (ring in 0 until 4) {
                val frac = ring / 3f
                val rw = (22f + frac * 22f) * density
                val rh = (8f + frac * 4f) * density
                val wobble = kotlin.math.sin((chaos.tornadoPhase + frac) * 2f * Math.PI.toFloat()) * 6f * density
                val ry = ty + (18f - frac * 38f) * density
                drawOval(
                    color = themeColor.copy(alpha = 0.62f - frac * 0.1f),
                    topLeft = androidx.compose.ui.geometry.Offset(tx - rw + wobble, ry - rh),
                    size = androidx.compose.ui.geometry.Size(rw * 2f, rh * 2f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.4f * density)
                )
            }
        }

        // 7. Arcade Alien Saucer Targets, Dual-Core Laser Beams & Combo HUD
        for (tgt in chaos.targets) {
            val tx = left + tgt.x
            val ty = top + tgt.y
            val tr = tgt.radiusDp * density
            // Glowing saucer dome + rim + eyes
            drawCircle(
                color = androidx.compose.ui.graphics.Color(0xFFFF5252).copy(alpha = 0.25f),
                radius = tr * 1.25f,
                center = androidx.compose.ui.geometry.Offset(tx, ty)
            )
            drawOval(
                color = androidx.compose.ui.graphics.Color(0xFF7C4DFF),
                topLeft = androidx.compose.ui.geometry.Offset(tx - tr * 0.6f, ty - tr * 0.85f),
                size = androidx.compose.ui.geometry.Size(tr * 1.2f, tr * 0.9f)
            )
            drawOval(
                color = androidx.compose.ui.graphics.Color(0xFFFF5252),
                topLeft = androidx.compose.ui.geometry.Offset(tx - tr, ty - tr * 0.3f),
                size = androidx.compose.ui.geometry.Size(tr * 2f, tr * 0.72f)
            )
            drawCircle(androidx.compose.ui.graphics.Color(0xFFFFEA00), tr * 0.16f, androidx.compose.ui.geometry.Offset(tx - tr * 0.45f, ty + tr * 0.05f))
            drawCircle(androidx.compose.ui.graphics.Color(0xFFFFEA00), tr * 0.16f, androidx.compose.ui.geometry.Offset(tx, ty + tr * 0.08f))
            drawCircle(androidx.compose.ui.graphics.Color(0xFFFFEA00), tr * 0.16f, androidx.compose.ui.geometry.Offset(tx + tr * 0.45f, ty + tr * 0.05f))
        }
        for (b in chaos.beams) {
            drawLine(
                color = androidx.compose.ui.graphics.Color(b.colorHex).copy(alpha = b.alpha * 0.65f),
                start = androidx.compose.ui.geometry.Offset(left + b.x1, top + b.y1),
                end = androidx.compose.ui.geometry.Offset(left + b.x2, top + b.y2),
                strokeWidth = 7.5f * density,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawLine(
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = b.alpha),
                start = androidx.compose.ui.geometry.Offset(left + b.x1, top + b.y1),
                end = androidx.compose.ui.geometry.Offset(left + b.x2, top + b.y2),
                strokeWidth = 2.6f * density,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
        if (chaos.targets.isNotEmpty() || chaos.beams.isNotEmpty()) {
            drawArenaBanner("👾 ARCADE COMBO x${chaos.comboCount}", left + viewWidth * 0.5f, top + 64f * density, density)
        }
    }

    private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBuddyArena(
        arena: com.example.companion.buddy.BuddyArenaState,
        left: Float,
        top: Float,
        density: Float
    ) {
        when (arena.kind) {
            com.example.companion.buddy.BuddyArenaKind.RACE_TRACK -> {
                val xMin = left + min(arena.startX, arena.finishX) - 18f * density
                val xMax = left + max(arena.startX, arena.finishX) + 18f * density
                val yTop = top + min(arena.lane1Y, arena.lane2Y) - 28f * density
                val yBot = top + max(arena.lane1Y, arena.lane2Y) + 28f * density
                val yMid = (yTop + yBot) * 0.5f

                // Track surface
                drawRoundRect(
                    color = androidx.compose.ui.graphics.Color(0xFF1F1635).copy(alpha = 0.55f),
                    topLeft = androidx.compose.ui.geometry.Offset(xMin, yTop),
                    size = androidx.compose.ui.geometry.Size(xMax - xMin, yBot - yTop),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(14f * density, 14f * density)
                )
                drawRoundRect(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.65f),
                    topLeft = androidx.compose.ui.geometry.Offset(xMin, yTop),
                    size = androidx.compose.ui.geometry.Size(xMax - xMin, yBot - yTop),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(14f * density, 14f * density),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * density)
                )
                // Center dashed lane divider
                drawLine(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.65f),
                    start = androidx.compose.ui.geometry.Offset(xMin + 10f * density, yMid),
                    end = androidx.compose.ui.geometry.Offset(xMax - 10f * density, yMid),
                    strokeWidth = 2f * density,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f * density, 10f * density), 0f)
                )
                // Start line (green)
                val sx = left + arena.startX
                drawLine(
                    color = androidx.compose.ui.graphics.Color(0xFF00E676),
                    start = androidx.compose.ui.geometry.Offset(sx, yTop + 4f * density),
                    end = androidx.compose.ui.geometry.Offset(sx, yBot - 4f * density),
                    strokeWidth = 4f * density
                )
                // Checkered Finish line
                val fx = left + arena.finishX
                val sq = 7f * density
                val rows = ((yBot - yTop) / sq).toInt().coerceAtLeast(4)
                for (r in 0 until rows) {
                    for (c in 0..1) {
                        val isWhite = (r + c) % 2 == 0
                        drawRect(
                            color = if (isWhite) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color(0xFF181818),
                            topLeft = androidx.compose.ui.geometry.Offset(fx - sq + c * sq, yTop + r * sq),
                            size = androidx.compose.ui.geometry.Size(sq, sq)
                        )
                    }
                }
                drawArenaBanner(arena.bannerText, (xMin + xMax) * 0.5f, yTop - 16f * density, density)
            }

            com.example.companion.buddy.BuddyArenaKind.FOOTBALL_PITCH -> {
                val lgx = left + arena.leftGoalX
                val rgx = left + arena.rightGoalX
                val gTop = top + arena.goalTopY
                val gBot = top + arena.goalBottomY
                val pTop = gTop - 24f * density
                val pBot = gBot + 24f * density
                val midX = (lgx + rgx) * 0.5f
                val midY = (gTop + gBot) * 0.5f

                // Pitch surface
                drawRoundRect(
                    color = androidx.compose.ui.graphics.Color(0xFF1B5E20).copy(alpha = 0.40f),
                    topLeft = androidx.compose.ui.geometry.Offset(lgx, pTop),
                    size = androidx.compose.ui.geometry.Size(rgx - lgx, pBot - pTop),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f * density, 12f * density)
                )
                drawRoundRect(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.65f),
                    topLeft = androidx.compose.ui.geometry.Offset(lgx, pTop),
                    size = androidx.compose.ui.geometry.Size(rgx - lgx, pBot - pTop),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f * density, 12f * density),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * density)
                )
                // Halfway line + center circle
                drawLine(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.55f),
                    start = androidx.compose.ui.geometry.Offset(midX, pTop),
                    end = androidx.compose.ui.geometry.Offset(midX, pBot),
                    strokeWidth = 2f * density
                )
                drawCircle(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.55f),
                    radius = 28f * density,
                    center = androidx.compose.ui.geometry.Offset(midX, midY),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * density)
                )
                // Left & Right Goalposts + Net
                val goalW = 16f * density
                // Left goal
                drawRect(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f),
                    topLeft = androidx.compose.ui.geometry.Offset(lgx - goalW, gTop),
                    size = androidx.compose.ui.geometry.Size(goalW, gBot - gTop)
                )
                drawRect(
                    color = androidx.compose.ui.graphics.Color.White,
                    topLeft = androidx.compose.ui.geometry.Offset(lgx - goalW, gTop),
                    size = androidx.compose.ui.geometry.Size(goalW, gBot - gTop),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f * density)
                )
                // Right goal
                drawRect(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f),
                    topLeft = androidx.compose.ui.geometry.Offset(rgx, gTop),
                    size = androidx.compose.ui.geometry.Size(goalW, gBot - gTop)
                )
                drawRect(
                    color = androidx.compose.ui.graphics.Color.White,
                    topLeft = androidx.compose.ui.geometry.Offset(rgx, gTop),
                    size = androidx.compose.ui.geometry.Size(goalW, gBot - gTop),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f * density)
                )
                val header = "${arena.scoreLeft} - ${arena.scoreRight}  ${arena.bannerText}"
                drawArenaBanner(header, midX, pTop - 16f * density, density)
            }

            com.example.companion.buddy.BuddyArenaKind.TUG_OF_WAR -> {
                val lx = left + arena.ropeLeftX
                val ly = top + arena.ropeLeftY
                val rx = left + arena.ropeRightX
                val ry = top + arena.ropeRightY
                val kx = left + arena.ropeKnotX
                val ky = (ly + ry) * 0.5f
                val cx = left + arena.ropeCenterX

                // Center & win threshold lines
                drawLine(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.65f),
                    start = androidx.compose.ui.geometry.Offset(cx, ky - 32f * density),
                    end = androidx.compose.ui.geometry.Offset(cx, ky + 32f * density),
                    strokeWidth = 2.5f * density
                )
                drawLine(
                    color = androidx.compose.ui.graphics.Color(0xFFFF5252).copy(alpha = 0.7f),
                    start = androidx.compose.ui.geometry.Offset(cx - arena.ropeWinOffset, ky - 22f * density),
                    end = androidx.compose.ui.geometry.Offset(cx - arena.ropeWinOffset, ky + 22f * density),
                    strokeWidth = 2f * density
                )
                drawLine(
                    color = androidx.compose.ui.graphics.Color(0xFF40C4FF).copy(alpha = 0.7f),
                    start = androidx.compose.ui.geometry.Offset(cx + arena.ropeWinOffset, ky - 22f * density),
                    end = androidx.compose.ui.geometry.Offset(cx + arena.ropeWinOffset, ky + 22f * density),
                    strokeWidth = 2f * density
                )
                // Braided rope
                drawLine(
                    color = androidx.compose.ui.graphics.Color(0xFFD7A86E),
                    start = androidx.compose.ui.geometry.Offset(lx, ly),
                    end = androidx.compose.ui.geometry.Offset(rx, ry),
                    strokeWidth = 5.5f * density,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color = androidx.compose.ui.graphics.Color(0xFF8D5524),
                    start = androidx.compose.ui.geometry.Offset(lx, ly),
                    end = androidx.compose.ui.geometry.Offset(rx, ry),
                    strokeWidth = 2.2f * density,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
                )
                // Red center ribbon
                drawCircle(
                    color = androidx.compose.ui.graphics.Color(0xFFFF1744),
                    radius = 7f * density,
                    center = androidx.compose.ui.geometry.Offset(kx, ky)
                )
                drawArenaBanner(arena.bannerText, cx, ky - 44f * density, density)
            }

            com.example.companion.buddy.BuddyArenaKind.TAG_INDICATOR,
            com.example.companion.buddy.BuddyArenaKind.COMIC_BURST -> {
                drawArenaBanner(arena.bannerText, left + arena.trophyX, top + arena.trophyY, density)
            }

            com.example.companion.buddy.BuddyArenaKind.NONE -> Unit
        }
        if (arena.showTrophy) {
            drawArenaBanner("🏆", left + arena.trophyX, top + arena.trophyY, density)
        }
    }

    private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawArenaBanner(
        text: String,
        cx: Float,
        cy: Float,
        density: Float
    ) {
        if (text.isBlank()) return
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 13.5f * density
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val tw = paint.measureText(text)
        val padX = 12f * density
        val padY = 8f * density
        val boxW = tw + padX * 2f
        val boxH = 24f * density
        drawRoundRect(
            color = androidx.compose.ui.graphics.Color(0xFF1A102E).copy(alpha = 0.85f),
            topLeft = androidx.compose.ui.geometry.Offset(cx - boxW * 0.5f, cy - boxH * 0.5f),
            size = androidx.compose.ui.geometry.Size(boxW, boxH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f * density, 12f * density)
        )
        drawRoundRect(
            color = androidx.compose.ui.graphics.Color(0xFFFFD54F).copy(alpha = 0.85f),
            topLeft = androidx.compose.ui.geometry.Offset(cx - boxW * 0.5f, cy - boxH * 0.5f),
            size = androidx.compose.ui.geometry.Size(boxW, boxH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f * density, 12f * density),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f * density)
        )
        val fm = paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) * 0.5f
        drawContext.canvas.nativeCanvas.drawText(text, cx, baseline, paint)
    }

    private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBuddyToy(
        toy: com.example.companion.buddy.BuddyToyState,
        left: Float,
        top: Float,
        cx: Float,
        cy: Float,
        density: Float
    ) {
        val rad = toy.radiusDp * density
        // Render motion / yarn thread trail
        if (toy.trailPoints.size >= 2) {
            val trailColor = when (toy.kind) {
                com.example.companion.buddy.BuddyToyKind.YARN_BALL -> androidx.compose.ui.graphics.Color(0xFFFF80AB)
                com.example.companion.buddy.BuddyToyKind.STAR_DISC -> androidx.compose.ui.graphics.Color(0xFFFFD54F)
                else -> androidx.compose.ui.graphics.Color.White
            }
            for (i in 1 until toy.trailPoints.size) {
                val alpha = (i.toFloat() / toy.trailPoints.size) * 0.72f
                val p0 = toy.trailPoints[i - 1]
                val p1 = toy.trailPoints[i]
                drawLine(
                    color = trailColor.copy(alpha = alpha),
                    start = androidx.compose.ui.geometry.Offset(left + p0.first, top + p0.second),
                    end = androidx.compose.ui.geometry.Offset(left + p1.first, top + p1.second),
                    strokeWidth = (if (toy.kind == com.example.companion.buddy.BuddyToyKind.YARN_BALL) 3.2f else 4.5f) * density,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
        }
        // Soft ground shadow
        drawOval(
            color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.18f),
            topLeft = androidx.compose.ui.geometry.Offset(cx - rad * 0.85f, cy + rad * 0.9f),
            size = androidx.compose.ui.geometry.Size(rad * 1.7f, rad * 0.42f)
        )
        withTransform({
            translate(cx, cy)
            rotate(toy.rotDeg, androidx.compose.ui.geometry.Offset.Zero)
        }) {
            when (toy.kind) {
                com.example.companion.buddy.BuddyToyKind.SOCCER_BALL -> {
                    drawCircle(androidx.compose.ui.graphics.Color.White, radius = rad, center = androidx.compose.ui.geometry.Offset.Zero)
                    drawCircle(
                        color = androidx.compose.ui.graphics.Color(0xFF222222),
                        radius = rad,
                        center = androidx.compose.ui.geometry.Offset.Zero,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6f * density)
                    )
                    // Center pentagon patch + 5 outer patches
                    drawCircle(androidx.compose.ui.graphics.Color(0xFF222222), radius = rad * 0.34f, center = androidx.compose.ui.geometry.Offset.Zero)
                    for (k in 0 until 5) {
                        val ang = (k * 72f) * (Math.PI.toFloat() / 180f)
                        drawCircle(
                            color = androidx.compose.ui.graphics.Color(0xFF222222),
                            radius = rad * 0.22f,
                            center = androidx.compose.ui.geometry.Offset(
                                kotlin.math.cos(ang) * rad * 0.78f,
                                kotlin.math.sin(ang) * rad * 0.78f
                            )
                        )
                    }
                }
                com.example.companion.buddy.BuddyToyKind.YARN_BALL -> {
                    drawCircle(androidx.compose.ui.graphics.Color(0xFFFF6B9D), radius = rad, center = androidx.compose.ui.geometry.Offset.Zero)
                    drawCircle(
                        color = androidx.compose.ui.graphics.Color(0xFFAD1457),
                        radius = rad,
                        center = androidx.compose.ui.geometry.Offset.Zero,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f * density)
                    )
                    for (k in -1..1) {
                        drawLine(
                            color = androidx.compose.ui.graphics.Color(0xFFFFC1E3),
                            start = androidx.compose.ui.geometry.Offset(-rad * 0.7f, k * rad * 0.35f),
                            end = androidx.compose.ui.geometry.Offset(rad * 0.7f, -k * rad * 0.25f),
                            strokeWidth = 1.8f * density
                        )
                    }
                }
                com.example.companion.buddy.BuddyToyKind.STAR_DISC -> {
                    drawCircle(androidx.compose.ui.graphics.Color(0xFFFFD54F), radius = rad, center = androidx.compose.ui.geometry.Offset.Zero)
                    drawCircle(androidx.compose.ui.graphics.Color(0xFFFF8F00), radius = rad * 0.55f, center = androidx.compose.ui.geometry.Offset.Zero)
                    drawCircle(
                        color = androidx.compose.ui.graphics.Color(0xFFE65100),
                        radius = rad,
                        center = androidx.compose.ui.geometry.Offset.Zero,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f * density)
                    )
                }
                com.example.companion.buddy.BuddyToyKind.BEACH_BALL -> {
                    drawCircle(androidx.compose.ui.graphics.Color(0xFF4FC3F7), radius = rad, center = androidx.compose.ui.geometry.Offset.Zero)
                    drawCircle(androidx.compose.ui.graphics.Color(0xFFFFEE58), radius = rad * 0.55f, center = androidx.compose.ui.geometry.Offset.Zero)
                }
                com.example.companion.buddy.BuddyToyKind.COOKIE_TREAT -> {
                    val scale = when (toy.biteStage) {
                        0 -> 1.0f
                        1 -> 0.72f
                        else -> 0.44f
                    }
                    val cr = rad * scale
                    drawCircle(androidx.compose.ui.graphics.Color(0xFFD79B5B), radius = cr, center = androidx.compose.ui.geometry.Offset.Zero)
                    drawCircle(
                        color = androidx.compose.ui.graphics.Color(0xFF8D5524),
                        radius = cr,
                        center = androidx.compose.ui.geometry.Offset.Zero,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6f * density)
                    )
                    // Chocolate chips
                    val chip = cr * 0.16f
                    drawCircle(androidx.compose.ui.graphics.Color(0xFF4E2A14), radius = chip, center = androidx.compose.ui.geometry.Offset(-cr * 0.35f, -cr * 0.25f))
                    drawCircle(androidx.compose.ui.graphics.Color(0xFF4E2A14), radius = chip, center = androidx.compose.ui.geometry.Offset(cr * 0.32f, -cr * 0.18f))
                    drawCircle(androidx.compose.ui.graphics.Color(0xFF4E2A14), radius = chip, center = androidx.compose.ui.geometry.Offset(0f, cr * 0.34f))
                }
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
        val quickNoteText by PetPreferences.quickNote.collectAsState()
        val localMusicState by (PetEventManager.localMusicController?.state
            ?: kotlinx.coroutines.flow.MutableStateFlow(com.example.companion.music.LocalMusicState())).collectAsState()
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
                    },
                    positionLocked = s.positionLocked,
                    onToggleLock = {
                        s.positionLocked = !s.positionLocked
                        s.menuOpen = false
                        s.light()
                        s.say(if (s.positionLocked) "Position locked 🔒" else "Unlocked! 🔓", 1.8f)
                        s.poke()
                    },
                    videoMode = s.videoMode,
                    onToggleVideoMode = {
                        val next = !s.videoMode
                        s.videoMode = next
                        ses.buddySim?.videoMode = next
                        s.menuOpen = false
                        s.light()
                        if (next) {
                            s.speechVisible = false
                            s.endTrick()
                            s.vx = 0f
                            s.vy = 0f
                            // Perch quietly in the nearest corner
                            if (s.boundsW > 0f && s.boundsH > 0f) {
                                s.x = if (s.x < s.boundsW * 0.5f) s.r * 1.15f else (s.boundsW - s.r * 1.15f)
                                s.y = if (s.y < s.boundsH * 0.5f) s.r * 1.6f else (s.boundsH - s.r * 1.2f)
                            }
                        } else {
                            s.jump(140f)
                            s.say("Video mode off! Back to normal 🎬✨", 1.8f)
                        }
                        s.poke()
                    },
                    onClimbEdge = {
                        s.positionLocked = false
                        s.menuOpen = false
                        s.startTrick(Trick.CLIMB_EDGE)
                        s.poke()
                    },
                    onRoam = {
                        s.positionLocked = false
                        s.menuOpen = false
                        s.startTrick(Trick.WANDER)
                        s.poke()
                    },
                    onSpin = {
                        s.menuOpen = false
                        s.startTrick(Trick.SPIN)
                        s.poke()
                    },
                    onWave = {
                        s.menuOpen = false
                        s.startTrick(Trick.WAVE)
                        s.poke()
                    },
                    onGroom = {
                        s.menuOpen = false
                        s.startTrick(Trick.GROOM)
                        s.poke()
                    },
                    onStretch = {
                        s.menuOpen = false
                        s.startTrick(Trick.STRETCH)
                        s.poke()
                    },
                    onTriggerBuddy = { act ->
                        s.positionLocked = false
                        s.menuOpen = false
                        if (!ses.settings.companion.buddy.enabled) {
                            val cur = PetPreferences.settings.value
                            PetPreferences.updateSettings(
                                cur.copy(companion = cur.companion.copy(buddy = cur.companion.buddy.copy(enabled = true)))
                            )
                        }
                        PetEventManager.triggerBuddyActivity(act)
                        s.poke()
                    },
                    onTriggerChaos = { power ->
                        s.menuOpen = false
                        PetEventManager.chaosController.triggerPower(power, force = true)
                        s.poke()
                    },
                    onStartMiniGame = { kind ->
                        s.menuOpen = false
                        PetEventManager.miniGameController.startGame(kind)
                        s.poke()
                    },
                    onGrabClipboard = {
                        scope?.launch {
                            val m = menuWin
                            if (m != null) {
                                m.params.flags = m.params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                                update(m)
                                delay(110L)
                            }
                            val grabbed = PetEventManager.smartClipboard?.captureCurrentClipboard(showPill = true)
                            if (m != null) {
                                m.params.flags = m.params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                update(m)
                            }
                            s.menuOpen = false
                            if (grabbed != null) {
                                s.say("${grabbed.kind.emoji} ${grabbed.preview}", 2.0f)
                            } else {
                                s.say("Clipboard is empty! 📋", 1.8f)
                            }
                            s.poke()
                        }
                    },
                    quickNoteText = quickNoteText,
                    onQuickNoteChange = { text ->
                        PetPreferences.saveQuickNote(text)
                    },
                    onCopyQuickNote = { text ->
                        runCatching {
                            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Quick Note", text))
                            s.light()
                            s.say("Note copied! 📋", 1.8f)
                        }
                    },
                    onShareQuickNote = { text ->
                        s.menuOpen = false
                        runCatching {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, text)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            val chooser = Intent.createChooser(sendIntent, "Share Quick Note").apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            appContext.startActivity(chooser)
                        }
                    },
                    localMusicState = localMusicState,
                    onOpenMusicBrowser = {
                        PetEventManager.localMusicController?.refreshTracks()
                    },
                    onPlayLocalTrack = { track ->
                        PetEventManager.localMusicController?.playTrack(track)
                    },
                    onToggleLocalMusic = {
                        PetEventManager.localMusicController?.togglePlayPause()
                    },
                    onNextLocalMusic = {
                        PetEventManager.localMusicController?.playNext()
                    },
                    onStopLocalMusic = {
                        PetEventManager.localMusicController?.stop()
                    },
                    onOpenMusicPermission = {
                        s.menuOpen = false
                        openSettings()
                    },
                    onKeyboardFocusChanged = { open ->
                        menuWin?.let { m ->
                            val hadFlag = (m.params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0
                            if (open && hadFlag) {
                                m.params.flags = m.params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                                m.params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                update(m)
                            } else if (!open && !hadFlag) {
                                m.params.flags = m.params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                update(m)
                            }
                        }
                    },
                    onMenuInteraction = {
                        s.keepMenuOpen(30f)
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
        val effH = effectiveBoundsH(ses).roundToInt()
        val targetY = (ses.sim.y - ses.sim.r * 1.3f - h * 0.4f).roundToInt()
            .coerceIn(pad, max(pad, effH - h - pad))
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
                    },
                    onCopyOtp = { _, otp ->
                        runCatching {
                            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("OTP Code", otp))
                            ses.sim.light()
                            ses.sim.say("Copied $otp! 📋✨", 2.0f)
                        }
                    }
                )
            }
        }
    }

    // ---- interactive mini-game overlay window (Compact Centered Floating Card) ----

    private fun syncMiniGameWindow(ses: Session, active: Boolean) {
        if (session !== ses) return
        if (active) {
            val mg = PetEventManager.miniGameController.state.value
            val w = miniGameWin
            if (w == null) {
                val p = params(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                ).apply {
                    title = "AntiGem mini-game"
                }
                placeMiniGameWindow(ses, mg, p)
                miniGameWin = add(host(ses.owner, FrameLayout(appContext)) { MiniGameOverlay(ses) }, p)
                // Keep floating pet window ABOVE the game arena so the pet is always 100% visible inside!
                petWin = remove(petWin)
                petWin = addPet(appContext, ses)
            } else if (placeMiniGameWindow(ses, mg, w.params)) {
                update(w)
            }
        } else {
            miniGameWin = remove(miniGameWin)
        }
    }

    private fun placeMiniGameWindow(
        ses: Session,
        mg: com.example.companion.games.MiniGameState,
        p: WindowManager.LayoutParams
    ): Boolean {
        val targetX: Int
        val targetY: Int
        val targetW: Int
        if (mg.kind == com.example.companion.games.MiniGameKind.TIC_TAC_TOE ||
            mg.kind == com.example.companion.games.MiniGameKind.MEMORY_GRID
        ) {
            val approxW = (264f * ses.density).roundToInt()
            val approxH = (340f * ses.density).roundToInt()
            targetW = WindowManager.LayoutParams.WRAP_CONTENT
            targetX = ses.area.left + ((ses.area.width() - approxW) / 2)
            targetY = ses.area.top + ((ses.area.height() - approxH) * 0.54f).roundToInt()
        } else {
            targetW = ses.area.width()
            targetX = ses.area.left
            targetY = ses.area.top + mg.arenaTop.roundToInt()
        }
        if (p.x == targetX && p.y == targetY && p.width == targetW) return false
        p.width = targetW
        p.x = targetX
        p.y = targetY
        return true
    }

    @Composable
    private fun MiniGameOverlay(ses: Session) {
        val mg by PetEventManager.miniGameController.state.collectAsState()
        if (!mg.active) return
        val d = ses.density
        val isActionStrip = mg.kind == com.example.companion.games.MiniGameKind.FLAPPY_PET ||
            mg.kind == com.example.companion.games.MiniGameKind.PET_RUNNER
        AntiGemPetTheme {
            if (isActionStrip) {
                val hDp = (mg.arenaHeight / d).coerceAtLeast(180f).dp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(hDp)
                        .background(androidx.compose.ui.graphics.Color(0x14101830))
                ) {
                    // Transparent interactive Canvas spanning the exact full arena
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(mg.active, mg.gameOver, mg.kind) {
                                detectTapGestures {
                                    if (mg.kind == com.example.companion.games.MiniGameKind.FLAPPY_PET) {
                                        PetEventManager.miniGameController.onFlappyFlap()
                                    } else {
                                        PetEventManager.miniGameController.onRunnerJump()
                                    }
                                }
                            }
                    ) {
                        // Subtle translucent glass border
                        drawRoundRect(
                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.42f),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(20f * d, 20f * d),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6f * d)
                        )
                        if (mg.kind == com.example.companion.games.MiniGameKind.FLAPPY_PET) {
                            for (pipe in mg.flappyPipes) {
                                val px = pipe.x
                                val pw = pipe.widthDp * d
                                val topH = (pipe.gapCenterY - pipe.gapHalfH).coerceAtLeast(0f)
                                val botY = pipe.gapCenterY + pipe.gapHalfH
                                val botH = (size.height - botY).coerceAtLeast(0f)
                                val lipH = 10f * d
                                drawRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00E676),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.5f, 0f),
                                    size = androidx.compose.ui.geometry.Size(pw, topH)
                                )
                                drawRoundRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00C853),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.58f, (topH - lipH).coerceAtLeast(0f)),
                                    size = androidx.compose.ui.geometry.Size(pw * 1.16f, lipH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * d, 4f * d)
                                )
                                drawRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00E676),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.5f, botY),
                                    size = androidx.compose.ui.geometry.Size(pw, botH)
                                )
                                drawRoundRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00C853),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.58f, botY),
                                    size = androidx.compose.ui.geometry.Size(pw * 1.16f, lipH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * d, 4f * d)
                                )
                            }
                        } else {
                            val gy = mg.runnerGroundY
                            drawLine(
                                color = androidx.compose.ui.graphics.Color(0xFFFFD54F),
                                start = androidx.compose.ui.geometry.Offset(0f, gy),
                                end = androidx.compose.ui.geometry.Offset(size.width, gy),
                                strokeWidth = 3f * d
                            )
                            val dashPeriod = 32f * d
                            val shift = mg.runnerScrollPx % dashPeriod
                            var gx = -shift
                            while (gx < size.width) {
                                drawLine(
                                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.65f),
                                    start = androidx.compose.ui.geometry.Offset(gx, gy + 9f * d),
                                    end = androidx.compose.ui.geometry.Offset(gx + 14f * d, gy + 9f * d),
                                    strokeWidth = 2f * d
                                )
                                gx += dashPeriod
                            }
                            for (ob in mg.runnerObstacles) {
                                val ox = ob.x
                                val ow = ob.widthDp * d
                                val oh = ob.heightDp * d
                                val obBot = if (ob.isFlying) gy - 42f * d else gy
                                val obTop = obBot - oh
                                if (ob.isFlying) {
                                    drawOval(
                                        color = androidx.compose.ui.graphics.Color(0xFFFF5252),
                                        topLeft = androidx.compose.ui.geometry.Offset(ox - ow * 0.5f, obTop),
                                        size = androidx.compose.ui.geometry.Size(ow, oh)
                                    )
                                } else {
                                    drawRoundRect(
                                        color = androidx.compose.ui.graphics.Color(0xFF00E676),
                                        topLeft = androidx.compose.ui.geometry.Offset(ox - ow * 0.5f, obTop),
                                        size = androidx.compose.ui.geometry.Size(ow, oh),
                                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f * d, 5f * d)
                                    )
                                }
                            }
                        }
                    }

                    // Top Draggable HUD Pill (drag vertically anywhere on screen)
                    val hudShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier
                            .align(androidx.compose.ui.Alignment.TopCenter)
                            .padding(top = 6.dp)
                            .background(androidx.compose.ui.graphics.Color(0xFF1A102E).copy(alpha = 0.80f), hudShape)
                            .pointerInput(mg.kind) {
                                detectDragGestures { _, dragAmount ->
                                    PetEventManager.miniGameController.onArenaDrag(dragAmount.y)
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                    ) {
                        androidx.compose.material3.Text("⇅", color = androidx.compose.ui.graphics.Color(0xFFB39DDB), fontSize = 12.sp)
                        androidx.compose.material3.Text(
                            text = "${mg.kind.emoji} ${mg.streak} (Best ${mg.bestStreak})",
                            color = androidx.compose.ui.graphics.Color.White,
                            fontSize = 12.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                        androidx.compose.material3.Text(
                            text = mg.statusText,
                            color = androidx.compose.ui.graphics.Color(0xFFFFD54F),
                            fontSize = 11.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Box(
                            modifier = Modifier
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                .background(androidx.compose.ui.graphics.Color(0xFFFF5252))
                                .clickable { PetEventManager.miniGameController.stopGame() }
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            androidx.compose.material3.Text("✕", color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        }
                    }

                    if (mg.gameOver) {
                        Box(
                            modifier = Modifier
                                .align(androidx.compose.ui.Alignment.Center)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                .background(androidx.compose.ui.graphics.Color(0xFF00E676))
                                .clickable { PetEventManager.miniGameController.startGame(mg.kind) }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            androidx.compose.material3.Text(
                                "Play Again 🔄",
                                color = androidx.compose.ui.graphics.Color(0xFF102018),
                                fontSize = 13.sp,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold
                            )
                        }
                    }
                }
                return@AntiGemPetTheme
            }

            val cardShape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
            androidx.compose.foundation.layout.Column(
                modifier = Modifier
                    .background(androidx.compose.ui.graphics.Color(0xFF1A102E).copy(alpha = 0.94f), cardShape)
                    .padding(10.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                // Compact HUD header
                androidx.compose.foundation.layout.Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                ) {
                    androidx.compose.material3.Text(
                        text = "${mg.kind.emoji} ${mg.kind.title}",
                        color = androidx.compose.ui.graphics.Color(0xFFFFD54F),
                        fontSize = 13.5.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold
                    )
                    androidx.compose.material3.Text(
                        text = if (mg.kind == com.example.companion.games.MiniGameKind.TIC_TAC_TOE) {
                            "You ${mg.tttUserWins} - ${mg.tttPetWins} Pet"
                        } else {
                            "Score ${mg.streak} (Best ${mg.bestStreak})"
                        },
                        color = androidx.compose.ui.graphics.Color.White,
                        fontSize = 12.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                            .background(androidx.compose.ui.graphics.Color(0xFFFF5252))
                            .clickable { PetEventManager.miniGameController.stopGame() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        androidx.compose.material3.Text("✕", color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    }
                }
                androidx.compose.material3.Text(
                    text = mg.statusText,
                    color = androidx.compose.ui.graphics.Color(0xFFE1BEE7),
                    fontSize = 11.5.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                )

                // Compact Interactive Arena / Board
                when (mg.kind) {
                    com.example.companion.games.MiniGameKind.TIC_TAC_TOE -> {
                        androidx.compose.foundation.layout.Column(
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            for (r in 0 until 3) {
                                androidx.compose.foundation.layout.Row(
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                                ) {
                                    for (c in 0 until 3) {
                                        val idx = r * 3 + c
                                        val cell = mg.tttBoard.getOrElse(idx) { 0 }
                                        val isWin = idx in mg.tttWinLine
                                        val isPetHand = idx == mg.tttPetHandCell
                                        val cellShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
                                        Box(
                                            modifier = Modifier
                                                .size(70.dp)
                                                .clip(cellShape)
                                                .background(
                                                    when {
                                                        isWin -> androidx.compose.ui.graphics.Color(0xFF00E676).copy(alpha = 0.35f)
                                                        isPetHand -> androidx.compose.ui.graphics.Color(0xFF7C4DFF).copy(alpha = 0.55f)
                                                        else -> androidx.compose.ui.graphics.Color(0xFF2E1E4F)
                                                    }
                                                )
                                                .clickable(enabled = cell == 0 && mg.tttUserTurn && !mg.gameOver) {
                                                    PetEventManager.miniGameController.onTttCellTap(idx)
                                                },
                                            contentAlignment = androidx.compose.ui.Alignment.Center
                                        ) {
                                            when {
                                                isPetHand -> androidx.compose.material3.Text("🐾", fontSize = 30.sp)
                                                cell == 1 -> androidx.compose.material3.Text("❌", fontSize = 28.sp)
                                                cell == 2 -> androidx.compose.material3.Text("⭕", fontSize = 28.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    com.example.companion.games.MiniGameKind.FLAPPY_PET -> {
                        val wDp = (mg.arenaWidth / d).coerceAtLeast(240f).dp
                        val hDp = (mg.arenaHeight / d).coerceAtLeast(180f).dp
                        Canvas(
                            modifier = Modifier
                                .size(wDp, hDp)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                                .background(androidx.compose.ui.graphics.Color(0xFF102542))
                                .pointerInput(mg.active, mg.gameOver) {
                                    detectTapGestures {
                                        PetEventManager.miniGameController.onFlappyFlap()
                                    }
                                }
                        ) {
                            for (pipe in mg.flappyPipes) {
                                val px = pipe.x
                                val pw = pipe.widthDp * d
                                val topH = (pipe.gapCenterY - pipe.gapHalfH).coerceAtLeast(0f)
                                val botY = pipe.gapCenterY + pipe.gapHalfH
                                val botH = (size.height - botY).coerceAtLeast(0f)
                                val lipH = 10f * d
                                drawRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00E676),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.5f, 0f),
                                    size = androidx.compose.ui.geometry.Size(pw, topH)
                                )
                                drawRoundRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00C853),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.58f, (topH - lipH).coerceAtLeast(0f)),
                                    size = androidx.compose.ui.geometry.Size(pw * 1.16f, lipH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * d, 4f * d)
                                )
                                drawRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00E676),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.5f, botY),
                                    size = androidx.compose.ui.geometry.Size(pw, botH)
                                )
                                drawRoundRect(
                                    color = androidx.compose.ui.graphics.Color(0xFF00C853),
                                    topLeft = androidx.compose.ui.geometry.Offset(px - pw * 0.58f, botY),
                                    size = androidx.compose.ui.geometry.Size(pw * 1.16f, lipH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f * d, 4f * d)
                                )
                            }
                        }
                    }

                    com.example.companion.games.MiniGameKind.PET_RUNNER -> {
                        val wDp = (mg.arenaWidth / d).coerceAtLeast(240f).dp
                        val hDp = (mg.arenaHeight / d).coerceAtLeast(160f).dp
                        Canvas(
                            modifier = Modifier
                                .size(wDp, hDp)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                                .background(androidx.compose.ui.graphics.Color(0xFF1E1736))
                                .pointerInput(mg.active, mg.gameOver) {
                                    detectTapGestures {
                                        PetEventManager.miniGameController.onRunnerJump()
                                    }
                                }
                        ) {
                            val gy = mg.runnerGroundY
                            drawLine(
                                color = androidx.compose.ui.graphics.Color(0xFFFFD54F),
                                start = androidx.compose.ui.geometry.Offset(0f, gy),
                                end = androidx.compose.ui.geometry.Offset(size.width, gy),
                                strokeWidth = 3f * d
                            )
                            val dashPeriod = 32f * d
                            val shift = mg.runnerScrollPx % dashPeriod
                            var gx = -shift
                            while (gx < size.width) {
                                drawLine(
                                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.45f),
                                    start = androidx.compose.ui.geometry.Offset(gx, gy + 9f * d),
                                    end = androidx.compose.ui.geometry.Offset(gx + 14f * d, gy + 9f * d),
                                    strokeWidth = 2f * d
                                )
                                gx += dashPeriod
                            }
                            for (ob in mg.runnerObstacles) {
                                val ox = ob.x
                                val ow = ob.widthDp * d
                                val oh = ob.heightDp * d
                                val obBot = if (ob.isFlying) gy - 40f * d else gy
                                val obTop = obBot - oh
                                if (ob.isFlying) {
                                    drawOval(
                                        color = androidx.compose.ui.graphics.Color(0xFFFF5252),
                                        topLeft = androidx.compose.ui.geometry.Offset(ox - ow * 0.5f, obTop),
                                        size = androidx.compose.ui.geometry.Size(ow, oh)
                                    )
                                } else {
                                    drawRoundRect(
                                        color = androidx.compose.ui.graphics.Color(0xFF00E676),
                                        topLeft = androidx.compose.ui.geometry.Offset(ox - ow * 0.5f, obTop),
                                        size = androidx.compose.ui.geometry.Size(ow, oh),
                                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f * d, 5f * d)
                                    )
                                }
                            }
                        }
                    }

                    com.example.companion.games.MiniGameKind.MEMORY_GRID -> {
                        if (mg.memPhase == com.example.companion.games.MemoryGridPhase.MEMORISE) {
                            androidx.compose.foundation.layout.Row(
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                            ) {
                                androidx.compose.material3.Text(
                                    text = "Lv.${mg.memLevel}",
                                    color = androidx.compose.ui.graphics.Color(0xFF80DEEA),
                                    fontSize = 11.5.sp,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                                        .background(androidx.compose.ui.graphics.Color(0xFFFFD54F))
                                        .padding(horizontal = 10.dp, vertical = 2.dp)
                                ) {
                                    androidx.compose.material3.Text(
                                        text = "${mg.memCountdownSec}",
                                        color = androidx.compose.ui.graphics.Color(0xFF1A102E),
                                        fontSize = 13.sp,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                        androidx.compose.foundation.layout.Column(
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            for (r in 0 until 3) {
                                androidx.compose.foundation.layout.Row(
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                                ) {
                                    for (c in 0 until 3) {
                                        val idx = r * 3 + c
                                        val num = mg.memNumbers.getOrElse(idx) { 0 }
                                        val isCorrect = idx == mg.memCorrectCell
                                        val isSelected = idx == mg.memSelectedCell
                                        val isMischief = mg.memPhase == com.example.companion.games.MemoryGridPhase.FIND &&
                                            idx == mg.memMischiefCell
                                        val showNumber = when (mg.memPhase) {
                                            com.example.companion.games.MemoryGridPhase.MEMORISE -> true
                                            com.example.companion.games.MemoryGridPhase.FIND -> false
                                            com.example.companion.games.MemoryGridPhase.REVEALED -> true
                                        }
                                        val cellBg = when {
                                            mg.memPhase == com.example.companion.games.MemoryGridPhase.REVEALED && isCorrect ->
                                                androidx.compose.ui.graphics.Color(0xFF00E676).copy(alpha = 0.42f)
                                            mg.memPhase == com.example.companion.games.MemoryGridPhase.REVEALED && isSelected && !mg.memWonRound ->
                                                androidx.compose.ui.graphics.Color(0xFFFF5252).copy(alpha = 0.45f)
                                            isMischief ->
                                                androidx.compose.ui.graphics.Color(0xFF7C4DFF).copy(alpha = 0.42f)
                                            else -> androidx.compose.ui.graphics.Color(0xFF2E1E4F)
                                        }
                                        val cellShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
                                        Box(
                                            modifier = Modifier
                                                .size(70.dp)
                                                .clip(cellShape)
                                                .background(cellBg)
                                                .clickable(enabled = mg.memPhase == com.example.companion.games.MemoryGridPhase.FIND) {
                                                    PetEventManager.miniGameController.onMemoryCellTap(idx)
                                                },
                                            contentAlignment = androidx.compose.ui.Alignment.Center
                                        ) {
                                            when {
                                                showNumber && num > 0 -> {
                                                    val txtColor = when {
                                                        mg.memPhase == com.example.companion.games.MemoryGridPhase.REVEALED && isCorrect ->
                                                            androidx.compose.ui.graphics.Color(0xFF69F0AE)
                                                        mg.memPhase == com.example.companion.games.MemoryGridPhase.REVEALED && isSelected && !mg.memWonRound ->
                                                            androidx.compose.ui.graphics.Color(0xFFFF8A80)
                                                        else -> androidx.compose.ui.graphics.Color.White
                                                    }
                                                    androidx.compose.material3.Text(
                                                        text = "$num",
                                                        color = txtColor,
                                                        fontSize = 24.sp,
                                                        fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold
                                                    )
                                                }
                                                isMischief -> {
                                                    androidx.compose.material3.Text("👉", fontSize = 22.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    com.example.companion.games.MiniGameKind.NONE -> Unit
                }

                if (mg.gameOver) {
                    Box(
                        modifier = Modifier
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .background(androidx.compose.ui.graphics.Color(0xFF00E676))
                            .clickable { PetEventManager.miniGameController.startGame(mg.kind) }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        androidx.compose.material3.Text(
                            "Play Again 🔄",
                            color = androidx.compose.ui.graphics.Color(0xFF102018),
                            fontSize = 12.5.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }

    // ---- music-only floating micro-controls (Play/Pause & Next) ----

    private fun syncMusicControlsWindow(ses: Session) {
        if (session !== ses) return
        val show = ses.musicMicroVisible && !ses.sim.menuOpen && !ses.sim.videoMode
        if (show) {
            val w = musicControlsWin
            if (w == null) musicControlsWin = addMusicCtrlWin(appContext, ses)
            else if (placeMusicCtrlWin(ses, w.params)) update(w)
        } else {
            musicControlsWin = remove(musicControlsWin)
        }
    }

    private fun addMusicCtrlWin(a: Context, ses: Session): Win? {
        val p = params(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        )
        placeMusicCtrlWin(ses, p)
        return add(host(ses.owner, FrameLayout(a)) { MusicCtrlContent(ses) }, p)
    }

    private fun placeMusicCtrlWin(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val w = if (ses.musicCtrlSize.width > 0) ses.musicCtrlSize.width else (78f * ses.density).roundToInt()
        val h = if (ses.musicCtrlSize.height > 0) ses.musicCtrlSize.height else (38f * ses.density).roundToInt()
        val pad = (6f * ses.density).roundToInt()
        val preferLeft = ses.sim.x > ses.area.width() * 0.45f
        val targetX = if (preferLeft) {
            (ses.sim.x - ses.sim.r * 1.15f - w).roundToInt()
        } else {
            (ses.sim.x + ses.sim.r * 1.15f).roundToInt()
        }.coerceIn(pad, max(pad, ses.area.width() - w - pad))
        val effH = effectiveBoundsH(ses).roundToInt()
        val targetY = (ses.sim.y - ses.sim.r * 0.6f).roundToInt()
            .coerceIn(pad, max(pad, effH - h - pad))
        val x = ses.area.left + targetX
        val y = ses.area.top + targetY
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun MusicCtrlContent(ses: Session) {
        AntiGemPetTheme {
            androidx.compose.foundation.layout.Box(
                Modifier.onSizeChanged { sz ->
                    if (sz != ses.musicCtrlSize) {
                        ses.musicCtrlSize = sz
                        musicControlsWin?.let { w -> if (placeMusicCtrlWin(ses, w.params)) update(w) }
                    }
                }
            ) {
                com.example.pet.MusicMicroControlsPill(
                    isPlaying = ses.musicMicroPlaying,
                    onTogglePlayPause = {
                        if (ses.musicMicroLocal) {
                            PetEventManager.localMusicController?.togglePlayPause()
                        } else {
                            PetEventManager.mediaAndNotifHandler?.toggleExternalMusicPlayPause()
                        }
                    },
                    onNext = {
                        if (ses.musicMicroLocal) {
                            PetEventManager.localMusicController?.playNext()
                        } else {
                            PetEventManager.mediaAndNotifHandler?.skipExternalMusicNext()
                        }
                    }
                )
            }
        }
    }

    // ---- smart floating clipboard pill window ----

    private fun syncClipboardWindow(ses: Session) {
        if (session !== ses) return
        val enabled = ses.settings.companion.smartClipboardEnabled
        val show = enabled && ses.activeClip != null && !ses.sim.menuOpen
        if (show) {
            val c = clipboardWin
            if (c == null) clipboardWin = addClipWin(appContext, ses)
            else if (placeClipWin(ses, c.params)) update(c)
        } else {
            clipboardWin = remove(clipboardWin)
        }
    }

    private fun addClipWin(a: Context, ses: Session): Win? {
        val p = params(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        )
        placeClipWin(ses, p)
        return add(host(ses.owner, FrameLayout(a)) { ClipContent(ses) }, p)
    }

    private fun placeClipWin(ses: Session, p: WindowManager.LayoutParams): Boolean {
        val w = if (ses.clipSize.width > 0) ses.clipSize.width else (190f * ses.density).roundToInt()
        val h = if (ses.clipSize.height > 0) ses.clipSize.height else (44f * ses.density).roundToInt()
        val pad = (6f * ses.density).roundToInt()
        val preferRight = ses.sim.x < ses.area.width() * 0.60f
        val targetX = if (preferRight) {
            (ses.sim.x + ses.sim.r * 1.15f).roundToInt()
        } else {
            (ses.sim.x - ses.sim.r * 1.15f - w).roundToInt()
        }.coerceIn(pad, max(pad, ses.area.width() - w - pad))
        val effH = effectiveBoundsH(ses).roundToInt()
        val targetY = (ses.sim.y + ses.sim.r * 0.45f).roundToInt()
            .coerceIn(pad, max(pad, effH - h - pad))
        val x = ses.area.left + targetX
        val y = ses.area.top + targetY
        if (x == p.x && y == p.y) return false
        p.x = x
        p.y = y
        return true
    }

    @Composable
    private fun ClipContent(ses: Session) {
        val item = ses.activeClip ?: return
        AntiGemPetTheme {
            androidx.compose.foundation.layout.Box(
                Modifier.onSizeChanged { sz ->
                    if (sz != ses.clipSize) {
                        ses.clipSize = sz
                        clipboardWin?.let { c -> if (placeClipWin(ses, c.params)) update(c) }
                    }
                }
            ) {
                com.example.pet.ClipboardFloatingPill(
                    item = item,
                    onPrimaryAction = {
                        PetEventManager.smartClipboard?.performPrimaryAction(item)
                        PetEventManager.smartClipboard?.dismissPill()
                    },
                    onCopy = {
                        PetEventManager.smartClipboard?.copyToClipboard(item.text)
                        ses.sim.light()
                        ses.sim.say("Copied ${item.kind.emoji} ${item.preview}", 1.8f)
                    },
                    onDismiss = {
                        PetEventManager.smartClipboard?.dismissPill()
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

    private fun fullDisplayBottom(w: WindowManager, area: Rect): Int = runCatching {
        if (Build.VERSION.SDK_INT >= 30) {
            w.maximumWindowMetrics.bounds.bottom
        } else {
            val real = DisplayMetrics()
            @Suppress("DEPRECATION") w.defaultDisplay.getRealMetrics(real)
            real.heightPixels
        }
    }.getOrElse { area.bottom }.coerceAtLeast(area.bottom)

    private fun effectiveBoundsH(ses: Session): Float =
        (ses.area.height() - ses.keyboardInsetPx).toFloat().coerceAtLeast(ses.sim.r * 4.2f)

    @SuppressLint("PrivateApi")
    private fun detectKeyboardInsetPx(ses: Session, w: WindowManager): Int {
        var rawImePx = 0
        if (Build.VERSION.SDK_INT >= 30) {
            rawImePx = runCatching {
                w.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
            }.getOrDefault(0)
        }
        val immPx = runCatching {
            val imm = appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            val m = imm?.javaClass?.getMethod("getInputMethodWindowVisibleHeight")
            (m?.invoke(imm) as? Int) ?: 0
        }.getOrDefault(0)
        rawImePx = max(rawImePx, immPx)
        val navBar = (ses.displayBottomPx - ses.area.bottom).coerceAtLeast(0)
        val inset = (rawImePx - navBar).coerceAtLeast(0)
        val minKb = (48f * ses.density).roundToInt()
        return if (inset >= minKb) inset else 0
    }

    private fun applyKeyboardBounds(ses: Session, insetPx: Int) {
        if (session !== ses || insetPx == ses.keyboardInsetPx) return
        ses.keyboardInsetPx = insetPx
        val effH = effectiveBoundsH(ses)
        listOfNotNull(ses.sim, ses.buddySim).forEach { sim ->
            sim.boundsH = effH
            val maxAllowedY = (effH - sim.r * 1.5f).coerceAtLeast(sim.r * 1.9f)
            if (sim.y > maxAllowedY) {
                sim.y = maxAllowedY
                if (!sim.held) {
                    sim.vy = min(sim.vy, -75f * sim.d)
                    sim.jump(105f)
                }
                sim.poke()
            }
        }
    }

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
    private inner class PetTouchFrame(
        context: Context,
        private val ses: Session,
        private val isBuddy: Boolean = false
    ) : FrameLayout(context) {
        private val sim: PetSim get() = if (isBuddy) ses.buddySim!! else ses.sim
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
                    if (if (isBuddy) !ses.onBuddyBody(e.x, e.y) else !ses.onBody(e.x, e.y)) return false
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
                    val frameArr = if (isBuddy) ses.buddyFrame else ses.frame
                    downZone = sim.classifyTouchZone(e.x + frameArr[0], e.y + frameArr[1])
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain()
                    track(e)
                    sim.onPress(if (isBuddy) ses.buddySide(e.x) else ses.side(e.x), downZone)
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
                            if (!isBuddy) persistPosition(ses)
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

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            attachTouchableRegionInsets()
        }

        private fun attachTouchableRegionInsets() {
            runCatching {
                val listenerClass = Class.forName("android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
                val infoClass = Class.forName("android.view.ViewTreeObserver\$InternalInsetsInfo")
                val setTouchableInsetsMethod = infoClass.getMethod("setTouchableInsets", Int::class.javaPrimitiveType)
                val touchableRegionField = infoClass.getField("touchableRegion")
                val insetsRegionConst = infoClass.getField("TOUCHABLE_INSETS_REGION").getInt(null)
                val hitOut = FloatArray(4)

                val proxy = java.lang.reflect.Proxy.newProxyInstance(
                    listenerClass.classLoader,
                    arrayOf(listenerClass)
                ) { _, method, args ->
                    if (method.name == "onComputeInternalInsets" && args != null && args.isNotEmpty()) {
                        val info = args[0]
                        val curArt = if (isBuddy) ses.buddyArt else ses.art
                        val frameArr = if (isBuddy) ses.buddyFrame else ses.frame
                        if (curArt != null && curArt.hitFrame(sim, hitOut)) {
                            val region = touchableRegionField.get(info) as? android.graphics.Region
                            val l = (hitOut[0] - frameArr[0]).roundToInt().coerceAtLeast(0)
                            val t = (hitOut[1] - frameArr[1]).roundToInt().coerceAtLeast(0)
                            val r = (hitOut[2] - frameArr[0]).roundToInt().coerceAtLeast(l + 1)
                            val b = (hitOut[3] - frameArr[1]).roundToInt().coerceAtLeast(t + 1)
                            region?.set(l, t, r, b)
                            setTouchableInsetsMethod.invoke(info, insetsRegionConst)
                        }
                    }
                    null
                }
                val addMethod = viewTreeObserver.javaClass.getMethod("addOnComputeInternalInsetsListener", listenerClass)
                addMethod.invoke(viewTreeObserver, proxy)
            }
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
