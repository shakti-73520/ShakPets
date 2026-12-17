/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.example.companion.PetPackAnimationMapper.UtilityAnimKey
import com.example.companion.PetReactionController.ReactionSpec
import com.example.companion.music.DanceChoreographyEngine
import com.example.companion.music.LocalTrackQuery
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_SPARKLE
import com.example.pet.Trick
import com.example.service.PetNotificationListener

/**
 * Event-driven handler for:
 * 1. Music & Media Dance Companion using [MediaSessionManager] (when Notification Access is granted)
 *    with [AudioManager.AudioPlaybackCallback] fallback on Android O+ and [DanceChoreographyEngine].
 *    Strictly zero microphone (`RECORD_AUDIO`) permission.
 * 2. App-specific Notification Attention tracking ONLY user-allowlisted packages (counts &
 *    launchable app shortcuts only — never reads or persists message contents).
 */
class MediaAndNotifHandler(
    private val context: Context,
    private val reactionController: PetReactionController,
    private val priorityResolver: PetPriorityResolver,
    private val onMediaChanged: (Boolean) -> Unit,
    private val onPendingNotifsChanged: (List<PendingAppNotification>) -> Unit,
    private val danceEngine: DanceChoreographyEngine = DanceChoreographyEngine(priorityResolver)
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var started = false
    private var screenOn = true
    private var mediaSessionRegistered = false
    private var audioCallbackRegistered = false
    private var currentlyPlaying = false
    private var lastTrackLabel: String? = null
    private var lastSourcePkg: String? = null

    private val activeControllers = mutableListOf<Pair<MediaController, MediaController.Callback>>()
    private val pendingByPackage = linkedMapOf<String, PendingAppNotification>()
    private val _musicQuickState = kotlinx.coroutines.flow.MutableStateFlow(MusicQuickControlState())
    val musicQuickState: kotlinx.coroutines.flow.StateFlow<MusicQuickControlState> = _musicQuickState

    data class MusicQuickControlState(
        val visible: Boolean = false,
        val isPlaying: Boolean = false,
        val title: String? = null
    )
    private var positionSyncScheduled = false
    private val positionSyncRunnable = object : Runnable {
        override fun run() {
            positionSyncScheduled = false
            if (started && currentlyPlaying && mediaSessionRegistered) {
                evaluatePlaybackState()
                schedulePositionSync()
            }
        }
    }

    private fun schedulePositionSync() {
        if (positionSyncScheduled || !started || !currentlyPlaying || !mediaSessionRegistered) return
        positionSyncScheduled = true
        mainHandler.postDelayed(positionSyncRunnable, 1500L)
    }

    private fun cancelPositionSync() {
        if (positionSyncScheduled) {
            mainHandler.removeCallbacks(positionSyncRunnable)
            positionSyncScheduled = false
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        attachControllers(list.orEmpty())
        evaluatePlaybackState()
    }

    private val audioPlaybackCallback: AudioManager.AudioPlaybackCallback? =
        if (Build.VERSION.SDK_INT >= 26) {
            object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
                    val hasMusic = configs.orEmpty().any { cfg ->
                        val usage = cfg.audioAttributes.usage
                        usage == android.media.AudioAttributes.USAGE_MEDIA ||
                            usage == android.media.AudioAttributes.USAGE_GAME
                    }
                    if (!mediaSessionRegistered) {
                        updateMediaPlaying(
                            playing = hasMusic,
                            speed = 1f,
                            positionMs = 0L,
                            trackTitle = null,
                            sourcePkg = null,
                            usingMediaSession = false
                        )
                    }
                }
            }
        } else null

    fun start() {
        started = true
        danceEngine.attachContext(context)
        syncMediaWatchers()
    }

    fun stop() {
        started = false
        teardownMediaWatchers()
        updateMediaPlaying(false)
        danceEngine.stopAllLoops()
        pendingByPackage.clear()
        onPendingNotifsChanged(emptyList())
    }

    fun onSettingsChanged() {
        if (!started) return
        val c = PetPreferences.settings.value.companion
        if (!c.notifAttentionEnabled && pendingByPackage.isNotEmpty()) {
            pendingByPackage.clear()
            onPendingNotifsChanged(emptyList())
        } else if (c.notifAttentionEnabled) {
            val pruned = pendingByPackage.keys.filter { it !in c.notifAllowedPackages }
            if (pruned.isNotEmpty()) {
                pruned.forEach { pendingByPackage.remove(it) }
                onPendingNotifsChanged(pendingByPackage.values.toList())
            }
        }
        danceEngine.attachContext(context)
        danceEngine.updateSettings(PetPreferences.settings.value)
        syncMediaWatchers()
        evaluatePlaybackState()
    }

    fun onScreenStateChanged(isScreenOn: Boolean) {
        screenOn = isScreenOn
        val c = PetPreferences.settings.value.companion
        if (!isScreenOn && !c.danceWhenScreenOff) {
            updateMediaPlaying(false)
            reactionController.syncAmbientToSim()
        } else if (started) {
            evaluatePlaybackState()
        }
    }

    private fun syncMediaWatchers() {
        val c = PetPreferences.settings.value.companion
        if (!started || !c.mediaDanceEnabled) {
            teardownMediaWatchers()
            updateMediaPlaying(false)
            return
        }

        if (hasNotificationListenerPermission(context)) {
            teardownAudioCallback()
            if (!mediaSessionRegistered) {
                runCatching {
                    val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    val cn = ComponentName(context, PetNotificationListener::class.java)
                    if (msm != null) {
                        msm.addOnActiveSessionsChangedListener(sessionsListener, cn, mainHandler)
                        attachControllers(msm.getActiveSessions(cn))
                        mediaSessionRegistered = true
                    }
                }
            }
            evaluatePlaybackState()
        } else {
            teardownMediaSessions()
            if (Build.VERSION.SDK_INT >= 26 && !audioCallbackRegistered) {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val cb = audioPlaybackCallback
                if (am != null && cb != null) {
                    runCatching {
                        am.registerAudioPlaybackCallback(cb, mainHandler)
                        audioCallbackRegistered = true
                        updateMediaPlaying(am.isMusicActive, usingMediaSession = false)
                    }
                }
            } else {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                updateMediaPlaying(am?.isMusicActive == true, usingMediaSession = false)
            }
        }
    }

    private fun teardownMediaWatchers() {
        cancelPositionSync()
        teardownMediaSessions()
        teardownAudioCallback()
    }

    private fun teardownMediaSessions() {
        detachControllers()
        if (mediaSessionRegistered) {
            runCatching {
                val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                msm?.removeOnActiveSessionsChangedListener(sessionsListener)
            }
            mediaSessionRegistered = false
        }
    }

    private fun teardownAudioCallback() {
        if (Build.VERSION.SDK_INT >= 26 && audioCallbackRegistered) {
            runCatching {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audioPlaybackCallback?.let { am?.unregisterAudioPlaybackCallback(it) }
            }
            audioCallbackRegistered = false
        }
    }

    private fun attachControllers(list: List<MediaController>) {
        detachControllers()
        list.forEach { ctrl ->
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    evaluatePlaybackState()
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    evaluatePlaybackState()
                }
            }
            runCatching { ctrl.registerCallback(cb, mainHandler) }
            activeControllers += ctrl to cb
        }
    }

    private fun detachControllers() {
        activeControllers.forEach { (ctrl, cb) ->
            runCatching { ctrl.unregisterCallback(cb) }
        }
        activeControllers.clear()
    }

    private fun evaluatePlaybackState() {
        if (!started || !PetPreferences.settings.value.companion.mediaDanceEnabled) {
            updateMediaPlaying(false)
            return
        }
        if (mediaSessionRegistered) {
            val active = activeControllers.firstOrNull { (ctrl, _) ->
                ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
            }?.first
            if (active != null) {
                val ps = active.playbackState
                val md = active.metadata
                val rawTitle = md?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                val rawArtist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                    ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
                val rawAlbum = md?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
                val durMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                val mediaUri = md?.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)?.takeIf { it.isNotBlank() }
                val label = when {
                    rawTitle != null && rawArtist != null -> "$rawTitle — $rawArtist"
                    rawTitle != null -> rawTitle
                    else -> resolveAppLabel(active.packageName)
                }
                val query = LocalTrackQuery(
                    title = rawTitle ?: label,
                    artist = rawArtist,
                    album = rawAlbum,
                    durationMs = durMs,
                    mediaUri = mediaUri,
                    sourcePackage = active.packageName
                )
                updateMediaPlaying(
                    playing = true,
                    speed = ps?.playbackSpeed ?: 1f,
                    positionMs = ps?.position ?: 0L,
                    positionElapsedMs = ps?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
                    trackTitle = label,
                    sourcePkg = active.packageName,
                    usingMediaSession = true,
                    trackQuery = query
                )
                _musicQuickState.value = if (isMusicOnlyApp(active.packageName)) {
                    MusicQuickControlState(visible = true, isPlaying = true, title = label)
                } else {
                    MusicQuickControlState(visible = false)
                }
            } else {
                updateMediaPlaying(false, usingMediaSession = true)
                val pausedMusic = activeControllers.firstOrNull { (ctrl, _) ->
                    ctrl.playbackState?.state == PlaybackState.STATE_PAUSED && isMusicOnlyApp(ctrl.packageName)
                }?.first
                _musicQuickState.value = if (pausedMusic != null) {
                    val t = pausedMusic.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    MusicQuickControlState(visible = false, isPlaying = false, title = t)
                } else {
                    MusicQuickControlState(visible = false)
                }
            }
        } else {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val active = am?.isMusicActive == true
            updateMediaPlaying(active, usingMediaSession = false)
            _musicQuickState.value = MusicQuickControlState(visible = active, isPlaying = active)
        }
    }

    private fun isMusicOnlyApp(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return true
        val lower = pkg.lowercase()
        val videoHints = listOf(
            "youtube", "netflix", "primevideo", "amazon.avod", "hotstar", "disney",
            "mxtech", "vlc", "tiktok", "musically", "instagram", "twitch",
            "bilibili", "jiocinema", "sonyliv", "zee5", "vimeo", "video", "gallery"
        )
        return videoHints.none { it in lower }
    }

    fun toggleExternalMusicPlayPause() {
        val ctrl = activeControllers.firstOrNull { (c, _) ->
            val st = c.playbackState?.state
            (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_PAUSED) && isMusicOnlyApp(c.packageName)
        }?.first
        if (ctrl != null) {
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) {
                ctrl.transportControls.pause()
            } else {
                ctrl.transportControls.play()
            }
            return
        }
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    fun skipExternalMusicNext() {
        val ctrl = activeControllers.firstOrNull { (c, _) ->
            c.playbackState?.state == PlaybackState.STATE_PLAYING && isMusicOnlyApp(c.packageName)
        }?.first
        if (ctrl != null) {
            ctrl.transportControls.skipToNext()
            return
        }
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, keyCode, 0))
    }

    internal fun updateMediaPlaying(
        playing: Boolean,
        speed: Float = 1f,
        positionMs: Long = 0L,
        positionElapsedMs: Long = SystemClock.elapsedRealtime(),
        trackTitle: String? = null,
        sourcePkg: String? = null,
        usingMediaSession: Boolean = mediaSessionRegistered,
        trackQuery: LocalTrackQuery? = null
    ) {
        val c = PetPreferences.settings.value.companion
        val allowScreen = screenOn || c.danceWhenScreenOff
        val effective = started && allowScreen && c.mediaDanceEnabled && playing
        val metadataChanged = effective && (trackTitle != lastTrackLabel || sourcePkg != lastSourcePkg)
        if (currentlyPlaying == effective && !metadataChanged) {
            // Still sync playback position / speed updates on seeks or resumes within the same track
            if (effective) {
                danceEngine.onPlaybackStateUpdated(
                    isPlaying = true,
                    speed = speed,
                    positionMs = positionMs,
                    track = trackTitle,
                    sourcePkg = sourcePkg,
                    usingMediaSession = usingMediaSession,
                    trackQuery = trackQuery,
                    positionElapsedRealtimeMs = positionElapsedMs
                )
            }
            return
        }

        currentlyPlaying = effective
        lastTrackLabel = if (effective) trackTitle else null
        lastSourcePkg = if (effective) sourcePkg else null

        onMediaChanged(effective)
        priorityResolver.setMediaDancing(effective)
        danceEngine.onPlaybackStateUpdated(
            isPlaying = effective,
            speed = speed,
            positionMs = positionMs,
            track = trackTitle,
            sourcePkg = sourcePkg,
            usingMediaSession = usingMediaSession,
            trackQuery = trackQuery,
            positionElapsedRealtimeMs = positionElapsedMs
        )

        if (!effective) {
            cancelPositionSync()
            reactionController.syncAmbientToSim()
        } else {
            schedulePositionSync()
        }
    }

    // ---- Allowlisted App Notifications (Privacy-preserving: count & launcher shortcut only) ----

    fun onNotificationPostedFromListener(
        packageName: String,
        contentIntent: android.app.PendingIntent?,
        otpCode: String? = null
    ) {
        if (!started) return
        if (packageName == context.packageName) return
        val c = PetPreferences.settings.value.companion
        if (!c.notifAttentionEnabled) return
        if (packageName !in c.notifAllowedPackages) return

        val label = resolveAppLabel(packageName)
        val existing = pendingByPackage[packageName]
        val nextCount = ((existing?.count ?: 0) + 1).coerceAtMost(99)
        val pickedIntent = selectPreferredContentIntent(contentIntent, existing?.contentIntent)
        val nowMs = System.currentTimeMillis()
        val pickedOtp = otpCode ?: existing?.otpCode?.takeIf { nowMs - existing.postedAtMs < 90_000L }
        pendingByPackage[packageName] = PendingAppNotification(
            packageName = packageName,
            appLabel = label,
            count = nextCount,
            postedAtMs = nowMs,
            contentIntent = pickedIntent,
            otpCode = pickedOtp
        )
        onPendingNotifsChanged(pendingByPackage.values.toList())

        val msg = when {
            c.notifQuietMode -> null
            !pickedOtp.isNullOrBlank() -> "$label OTP: $pickedOtp 🔑"
            else -> "$label alert!"
        }
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.NOTIFICATION_ATTENTION,
                mood = Mood.SURPRISED,
                moodDurationSec = 2.6f,
                trick = Trick.WAVE,
                particleType = P_SPARKLE,
                particleCount = 4,
                speech = msg,
                hapticLight = true,
                packAnim = UtilityAnimKey.NOTIFICATION
            )
        )
    }

    fun onNotificationRemovedFromListener(packageName: String) {
        if (pendingByPackage.remove(packageName) != null) {
            onPendingNotifsChanged(pendingByPackage.values.toList())
        }
    }

    /**
     * Opens the app for a pending notification icon click cleanly and clears its pending badge.
     */
    fun openPendingApp(packageName: String): Boolean {
        val entry = pendingByPackage.remove(packageName)
        val updatedNotifs = pendingByPackage.values.toList()
        val label = entry?.appLabel ?: resolveAppLabel(packageName)

        // Prefer launching notification's own Activity PendingIntent WITH explicit BAL opt-in on API 34+,
        // otherwise Android 14+ silently drops PendingIntent starts while returning normally.
        // Non-Activity PendingIntents (Broadcast/Service trampolines) are skipped so we don't trigger
        // Android 12+ trampoline blocks and instead fall straight through to the app launcher intent.
        var launched = false
        val pi = entry?.contentIntent
        if (pi != null && canLaunchActivity(pi)) {
            launched = sendPendingIntentWithBalOptIn(pi)
        }
        if (!launched) {
            launched = launchPackageDirectly(packageName)
        }

        onPendingNotifsChanged(updatedNotifs)
        reactionController.syncAmbientToSim()
        reactionController.dispatch(
            ReactionSpec(
                eventType = CompanionEventType.HABIT_ACHIEVED,
                mood = Mood.HAPPY,
                moodDurationSec = 2.0f,
                trick = Trick.HOP,
                particleType = P_SPARKLE,
                particleCount = 4,
                speech = if (launched) "Opening $label!" else "Couldn't open $label",
                jumpPower = 190f,
                hapticLight = true,
                bypassQuietHours = true,
                forcePreempt = true
            )
        )
        return launched
    }

    private fun canLaunchActivity(pi: PendingIntent): Boolean {
        return Build.VERSION.SDK_INT < 31 || pi.isActivity
    }

    private fun selectPreferredContentIntent(
        incoming: PendingIntent?,
        existing: PendingIntent?
    ): PendingIntent? {
        return when {
            incoming != null && canLaunchActivity(incoming) -> incoming
            existing != null && canLaunchActivity(existing) -> existing
            else -> incoming ?: existing
        }
    }

    private fun sendPendingIntentWithBalOptIn(pi: PendingIntent): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = ActivityOptions.makeBasic().apply {
                    @Suppress("DEPRECATION")
                    pendingIntentBackgroundActivityStartMode =
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                }.toBundle()
                pi.send(context, 0, null, null, null, null, options)
            } else {
                pi.send()
            }
        }.isSuccess
    }

    private fun launchPackageDirectly(packageName: String): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return false
        return runCatching { context.startActivity(launch) }.isSuccess
    }

    fun dismissPendingApp(packageName: String) {
        if (pendingByPackage.remove(packageName) != null) {
            onPendingNotifsChanged(pendingByPackage.values.toList())
        }
    }

    private fun resolveAppLabel(packageName: String): String {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= 33) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(packageName.substringAfterLast('.'))
    }

    companion object {
        fun hasNotificationListenerPermission(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?: return false
            val target = ComponentName(context, PetNotificationListener::class.java).flattenToString()
            val shortTarget = ComponentName(context, PetNotificationListener::class.java).flattenToShortString()
            return flat.split(':').any { it == target || it == shortTarget }
        }
    }
}
