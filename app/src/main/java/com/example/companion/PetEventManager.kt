/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import android.content.Context
import com.example.companion.ai.GroqAiService
import com.example.companion.atmosphere.ActiveAtmosphereState
import com.example.companion.atmosphere.AtmosphereController
import com.example.companion.atmosphere.AtmosphereTriggerEvent
import com.example.companion.buddy.BuddyEcosystemController
import com.example.companion.context.AppContextHandler
import com.example.companion.life.LivingPetController
import com.example.companion.life.LivingPetRuntimeState
import com.example.companion.motion.LiveSensorTelemetry
import com.example.companion.motion.PetMotionEventManager
import com.example.companion.music.DanceChoreographyEngine
import com.example.companion.music.MusicFrameMetrics
import com.example.data.PetPreferences
import com.example.pet.PetSim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Single unified event coordination engine bridging Android system signals and companion
 * utility modules ([BatteryEventHandler], [FocusEventHandler], [ReminderEventHandler],
 * [MediaAndNotifHandler], [DanceChoreographyEngine], [HabitEventHandler],
 * [AtmosphereController], and [GroqAiService]) to the active [PetSim]
 * without inventing a separate animation engine or polling continuously.
 */
object PetEventManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var initialized = false
    @Volatile
    private var running = false
    @Volatile
    private var appContext: Context? = null

    val priorityResolver = PetPriorityResolver()
    val danceEngine = DanceChoreographyEngine(priorityResolver)
    val musicMetrics: StateFlow<MusicFrameMetrics> = danceEngine.metrics

    private var reactionController: PetReactionController? = null
    private var groqAiService: GroqAiService? = null
    private var atmosphereController: AtmosphereController? = null
    var batteryHandler: BatteryEventHandler? = null
        private set
    var focusHandler: FocusEventHandler? = null
        private set
    var reminderHandler: ReminderEventHandler? = null
        private set
    var mediaAndNotifHandler: MediaAndNotifHandler? = null
        private set
    var habitHandler: HabitEventHandler? = null
        private set
    var livingController: LivingPetController? = null
        private set
    var motionManager: PetMotionEventManager? = null
        private set
    internal var appContextHandler: AppContextHandler? = null
        private set
    internal val buddyController = BuddyEcosystemController()
    internal val chaosController = com.example.companion.chaos.ChaosEngineController()
    internal val miniGameController = com.example.companion.games.PetMiniGameController()
    internal var localMusicController: com.example.companion.music.LocalMusicController? = null
        private set
    internal var smartClipboard: com.example.companion.tools.SmartClipboardManager? = null
        private set
    private var boundPrimarySim: PetSim? = null

    private val _batteryStatus = MutableStateFlow(BatteryStatusSnapshot())
    val batteryStatus: StateFlow<BatteryStatusSnapshot> = _batteryStatus.asStateFlow()

    private val _pendingAppNotifications = MutableStateFlow<List<PendingAppNotification>>(emptyList())
    val pendingAppNotifications: StateFlow<List<PendingAppNotification>> = _pendingAppNotifications.asStateFlow()

    private val _mediaPlaying = MutableStateFlow(false)
    val mediaPlaying: StateFlow<Boolean> = _mediaPlaying.asStateFlow()

    private var badgeSyncJob: kotlinx.coroutines.Job? = null
    private var ambientRestoredJob: kotlinx.coroutines.Job? = null

    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        appContext = app
        PetPreferences.init(app)
        com.example.companion.sound.PetSoundEngine.init(app)
        val rc = PetReactionController(app, priorityResolver)
        reactionController = rc
        val groq = GroqAiService(app, priorityResolver)
        groqAiService = groq
        val atmosphere = AtmosphereController(app, rc, groq)
        atmosphereController = atmosphere
        danceEngine.attachContext(app)
        danceEngine.volumeProvider = {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            if (am != null) {
                val maxV = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val curV = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).coerceIn(0, maxV)
                curV.toFloat() / maxV.toFloat()
            } else 0.75f
        }
        val hh = HabitEventHandler(rc)
        habitHandler = hh
        batteryHandler = BatteryEventHandler(
            context = app,
            reactionController = rc,
            priorityResolver = priorityResolver,
            onSnapshotChanged = { snap ->
                _batteryStatus.value = snap
                groq.updateBatterySnapshot(snap)
                atmosphere.onBatterySnapshot(snap)
            },
            atmosphereController = atmosphere,
            groqAiService = groq
        )
        focusHandler = FocusEventHandler(app, rc, priorityResolver, hh, atmosphere, groq)
        reminderHandler = ReminderEventHandler(app, rc, priorityResolver, hh, atmosphere, groq)
        mediaAndNotifHandler = MediaAndNotifHandler(
            context = app,
            reactionController = rc,
            priorityResolver = priorityResolver,
            onMediaChanged = { playing -> _mediaPlaying.value = playing },
            onPendingNotifsChanged = { list -> _pendingAppNotifications.value = list },
            danceEngine = danceEngine
        )
        livingController = LivingPetController(
            context = app,
            reactionController = rc,
            priorityResolver = priorityResolver,
            habitHandler = hh,
            groqAiService = groq
        )
        motionManager = PetMotionEventManager(
            context = app,
            priorityResolver = priorityResolver,
            reactionController = rc,
            danceEngine = danceEngine
        )
        appContextHandler = AppContextHandler(
            context = app,
            priorityResolver = priorityResolver,
            reactionController = rc
        )
        buddyController.groqAiService = groq
        buddyController.batteryProvider = { _batteryStatus.value.levelPct }
        localMusicController = com.example.companion.music.LocalMusicController(app, danceEngine)
        smartClipboard = com.example.companion.tools.SmartClipboardManager(app)
        danceEngine.onOverDanceHeatTriggered = { _ ->
            if (PetPreferences.settings.value.companion.danceHeatEnabled) {
                atmosphere.triggerEvent(
                    event = AtmosphereTriggerEvent.DANCE_BODY_HEAT,
                    petKind = PetPreferences.settings.value.kind
                )
            }
        }
        danceEngine.onOverDancePeeTriggered = {
            if (PetPreferences.settings.value.companion.dancePeeEnabled) {
                livingController?.triggerBathroomFromDance()
            }
        }
        initialized = true
    }

    fun groqService(context: Context): GroqAiService {
        init(context)
        return groqAiService!!
    }

    fun atmosphereController(context: Context): AtmosphereController {
        init(context)
        return atmosphereController!!
    }

    fun atmosphereStateFlow(context: Context): StateFlow<ActiveAtmosphereState> {
        init(context)
        return atmosphereController!!.state
    }

    /** Called by PetOverlayService when the floating pet starts or resumes. */
    internal fun start(context: Context, sim: PetSim) {
        init(context)
        val rc = reactionController ?: return
        rc.attachSim(sim)
        danceEngine.attachSim(sim, PetPreferences.settings.value)
        livingController?.attachSim(sim)
        motionManager?.attachSim(sim)
        groqAiService?.attachSim(sim)
        atmosphereController?.attachSim(sim)
        chaosController.attach(sim, null)
        miniGameController.attachSim(sim)
        appContextHandler?.start(sim)
        sim.onSpecialStarted = { kind ->
            atmosphereController?.triggerEvent(AtmosphereTriggerEvent.PET_SIGNATURE_MOVE, petKind = kind)
        }
        if (!running) {
            running = true
            batteryHandler?.start()
            focusHandler?.start()
            reminderHandler?.start()
            mediaAndNotifHandler?.start()
            livingController?.start()
            motionManager?.start()
            groqAiService?.start()
            atmosphereController?.start()
            smartClipboard?.start()

            badgeSyncJob?.cancel()
            badgeSyncJob = scope.launch {
                combine(
                    PetPreferences.settings,
                    PetPreferences.focusState,
                    _pendingAppNotifications
                ) { settings, focus, notifs ->
                    computeBadgeCount(settings.companion, focus, notifs)
                }.collect { badge ->
                    rc.updateBadgeCount(badge)
                }
            }
        }
    }

    /** Called by PetOverlayService / PetOverlayManager when a new PetSim instance is bound. */
    internal fun bindSim(sim: PetSim?) {
        reactionController?.attachSim(sim)
        danceEngine.attachSim(sim, PetPreferences.settings.value)
        livingController?.attachSim(sim)
        motionManager?.attachSim(sim)
        groqAiService?.attachSim(sim)
        atmosphereController?.attachSim(sim)
        sim?.onSpecialStarted = { kind ->
            atmosphereController?.triggerEvent(AtmosphereTriggerEvent.PET_SIGNATURE_MOVE, petKind = kind)
        }
        if (sim != null) {
            appContextHandler?.start(sim)
            chaosController.attach(sim, null)
        } else {
            appContextHandler?.stop()
            chaosController.stop()
        }
    }

    internal fun bindBuddySim(primarySim: PetSim?, buddySim: PetSim?) {
        chaosController.updateBuddy(buddySim)
        danceEngine.attachBuddySim(buddySim)
        if (primarySim != null && buddySim != null) {
            boundPrimarySim = primarySim
            primarySim.collisionPeer = buddySim
            buddySim.collisionPeer = primarySim
            buddyController.attach(primarySim, buddySim)
        } else {
            boundPrimarySim = null
            primarySim?.collisionPeer = null
            buddySim?.collisionPeer = null
            buddyController.detach()
        }
    }

    /** Manually triggers a Buddy Ecosystem activity from Settings test buttons. */
    fun triggerBuddyActivity(type: com.example.companion.buddy.BuddyInteractionType) {
        buddyController.triggerActivity(type)
    }

    /** Attaches an interactive Settings preview pet when the floating overlay is not active. */
    internal fun attachPreviewSim(sim: PetSim?) {
        livingController?.attachPreviewSim(sim)
        motionManager?.attachPreviewSim(sim)
    }

    internal fun detachPreviewSim(sim: PetSim?) {
        livingController?.detachPreviewSim(sim)
        motionManager?.detachPreviewSim(sim)
    }

    /** Called when the floating pet is disabled or the service stops. Cancels all timers immediately. */
    fun stop() {
        running = false
        badgeSyncJob?.cancel()
        badgeSyncJob = null
        ambientRestoredJob?.cancel()
        ambientRestoredJob = null
        batteryHandler?.stop()
        focusHandler?.stop()
        reminderHandler?.stop()
        mediaAndNotifHandler?.stop()
        livingController?.stop()
        livingController?.attachSim(null)
        motionManager?.stop()
        motionManager?.attachSim(null)
        atmosphereController?.stop()
        atmosphereController?.attachSim(null)
        groqAiService?.stop()
        groqAiService?.attachSim(null)
        appContextHandler?.stop()
        boundPrimarySim?.collisionPeer = null
        boundPrimarySim = null
        danceEngine.attachBuddySim(null)
        buddyController.detach()
        chaosController.stop()
        miniGameController.stopGame()
        localMusicController?.stop()
        smartClipboard?.stop()
        danceEngine.stopAllLoops()
        reactionController?.attachSim(null)
    }

    fun livingRuntimeFlow(context: Context): StateFlow<LivingPetRuntimeState> {
        init(context)
        return livingController?.runtimeState ?: PetPreferences.livingState
    }

    fun motionTelemetryFlow(context: Context): StateFlow<LiveSensorTelemetry> {
        init(context)
        return motionManager!!.telemetry
    }

    /** Starts or stops the synthesized internal PCM rhythm showcase for testing dance styles & BPM telemetry. */
    fun toggleTestDance(context: Context): Boolean {
        init(context)
        return danceEngine.toggleTestDance(PetPreferences.settings.value)
    }

    /** Allows Settings UI to read a one-shot sticky battery snapshot even while floating pet is off. */
    fun refreshBatterySnapshotOnce(context: Context) {
        init(context)
        batteryHandler?.readStickySnapshotOnce()?.let {
            _batteryStatus.value = it
            groqAiService?.updateBatterySnapshot(it)
        }
    }

    fun onScreenStateChanged(screenOn: Boolean) {
        reminderHandler?.onScreenStateChanged(screenOn)
        mediaAndNotifHandler?.onScreenStateChanged(screenOn)
        livingController?.onScreenStateChanged(screenOn)
        motionManager?.onScreenStateChanged(screenOn)
        atmosphereController?.onScreenStateChanged(screenOn)
        groqAiService?.onScreenStateChanged(screenOn)
        appContextHandler?.onScreenStateChanged(screenOn)
        chaosController.onScreenStateChanged(screenOn)
    }

    fun onDisplayRotationChanged(rotation: Int) {
        motionManager?.onDisplayRotationChanged(rotation)
    }

    fun snoozeAlertsForMinutes(minutes: Int) {
        val until = if (minutes <= 0) 0L else System.currentTimeMillis() + minutes * 60_000L
        PetPreferences.setSnoozeUntil(until)
        if (until > 0L) {
            batteryHandler?.onSnoozed()
            reminderHandler?.snoozeAll(until)
            reactionController?.syncAmbientToSim()
            reactionController?.dispatch(
                PetReactionController.ReactionSpec(
                    eventType = CompanionEventType.HABIT_ACHIEVED,
                    mood = com.example.pet.Mood.SLEEP,
                    moodDurationSec = 2.2f,
                    trick = com.example.pet.Trick.YAWN,
                    speech = "Snoozing alerts for ${minutes}m!",
                    forceSpeech = true,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        } else {
            reactionController?.syncAmbientToSim()
            reactionController?.dispatch(
                PetReactionController.ReactionSpec(
                    eventType = CompanionEventType.HABIT_ACHIEVED,
                    mood = com.example.pet.Mood.HAPPY,
                    moodDurationSec = 2.2f,
                    trick = com.example.pet.Trick.HOP,
                    particleType = com.example.pet.P_SPARKLE,
                    particleCount = 5,
                    speech = "Alerts active again!",
                    forceSpeech = true,
                    jumpPower = 180f,
                    bypassQuietHours = true,
                    forcePreempt = true
                )
            )
        }
    }

    /** Fires a grand celebration burst on demand (e.g. from Settings preview button). */
    fun triggerTestCelebration(context: Context) {
        init(context)
        reactionController?.dispatch(
            PetReactionController.ReactionSpec(
                eventType = CompanionEventType.FOCUS_COMPLETED,
                mood = com.example.pet.Mood.LOVE,
                moodDurationSec = 3.5f,
                trick = com.example.pet.Trick.DANCE,
                particleType = com.example.pet.P_SPARKLE,
                particleCount = 12,
                confettiCount = 38,
                speech = "Woohoo! Party burst!",
                forceSpeech = true,
                closeMenu = true,
                jumpPower = 300f,
                hapticStrong = true,
                playAlertChime = true,
                bypassQuietHours = true,
                forcePreempt = true,
                systemToastFallback = true
            )
        )
    }

    fun onPetSettingsUpdated() {
        batteryHandler?.onSettingsChanged()
        focusHandler?.onSettingsChanged()
        reminderHandler?.onSettingsChanged()
        mediaAndNotifHandler?.onSettingsChanged()
        livingController?.onSettingsChanged()
        motionManager?.onSettingsChanged()
        atmosphereController?.onSettingsChanged()
        groqAiService?.onSettingsChanged()
        appContextHandler?.onSettingsUpdated()
        danceEngine.updateSettings(PetPreferences.settings.value)
        reactionController?.syncAmbientToSim()
    }

    internal fun scheduleAmbientRestore(delayMs: Long) {
        ambientRestoredJob?.cancel()
        ambientRestoredJob = scope.launch {
            kotlinx.coroutines.delay(delayMs.coerceAtLeast(300L))
            reactionController?.syncAmbientToSim()
        }
    }

    internal fun computeBadgeCount(
        companion: CompanionSettings,
        focus: FocusRuntimeState,
        notifs: List<PendingAppNotification>
    ): Int {
        // Explicit app-specific unread notifications take visual badge priority when enabled
        if (companion.notifAttentionEnabled && companion.notifShowCountBadge && notifs.isNotEmpty()) {
            return notifs.sumOf { it.count }.coerceAtLeast(1)
        }
        // Otherwise show completed focus count only when actively running a focus loop or when >= 1 during a session
        if (companion.focusEnabled && companion.focusShowBadge && focus.isActive && focus.completedToday > 0) {
            return focus.completedToday
        }
        return 0
    }
}
