/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.companion.PetEventManager
import com.example.data.PetPreferences
import com.example.ui.PetSettingsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Foreground service hosting the standalone floating pet overlay.
 *
 * Uses `START_STICKY` so Android restores the pet automatically if the process is recreated while
 * enabled, keeps its ongoing notification synchronized with the active pet name and actions, and
 * gracefully stops + updates the Quick Settings tile if overlay permission is revoked.
 */
class PetOverlayService : Service() {

    private var overlayManager: PetOverlayManager? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notifSyncJob: Job? = null
    private var screenReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PetPreferences.init(this)
        PetEventManager.init(this)
        ensureNotificationChannel()
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            PetPreferences.setOverlayActive(false)
            shutdownService()
            return START_NOT_STICKY
        }

        // If the system restarted us after a kill (null intent), only keep running if still enabled.
        if (intent == null && !PetPreferences.isOverlayActiveSync(this)) {
            shutdownService()
            return START_NOT_STICKY
        }

        val currentName = PetPreferences.getSettingsSync(this).displayName()
        promoteToForeground(currentName)

        if (!Settings.canDrawOverlays(this)) {
            PetPreferences.setOverlayActive(false)
            shutdownService()
            return START_NOT_STICKY
        }

        if (overlayManager == null) {
            overlayManager = PetOverlayManager(
                context = this,
                onHideRequested = {
                    PetPreferences.setOverlayActive(false)
                    shutdownService()
                },
                onPermissionRevoked = {
                    PetPreferences.setOverlayActive(false)
                    shutdownService()
                }
            )
        }

        val started = overlayManager?.start() == true
        if (!started) {
            PetPreferences.setOverlayActive(false)
            shutdownService()
            return START_NOT_STICKY
        }

        PetPreferences.setOverlayActive(true)
        _isRunning.value = true
        PetTileService.requestUpdate(this)

        if (notifSyncJob == null) {
            notifSyncJob = serviceScope.launch {
                PetPreferences.settings.collect { settings ->
                    PetEventManager.onPetSettingsUpdated()
                    if (_isRunning.value) {
                        val nm = getSystemService(NotificationManager::class.java)
                        nm?.notify(NOTIFICATION_ID, buildNotification(settings.displayName()))
                        PetTileService.requestUpdate(this@PetOverlayService)
                    }
                }
            }
        }

        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        PetEventManager.onDisplayRotationChanged(currentDisplayRotation())
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayRotation(): Int {
        return runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                display?.rotation ?: (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation ?: Surface.ROTATION_0
            } else {
                (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation ?: Surface.ROTATION_0
            }
        }.getOrDefault(Surface.ROTATION_0)
    }

    override fun onDestroy() {
        unregisterScreenReceiver()
        notifSyncJob?.cancel()
        notifSyncJob = null
        PetEventManager.stop()
        overlayManager?.stop()
        overlayManager = null
        serviceScope.cancel()
        _isRunning.value = false
        PetTileService.requestUpdate(this)
        super.onDestroy()
    }

    private fun shutdownService() {
        PetEventManager.stop()
        overlayManager?.stop()
        overlayManager = null
        _isRunning.value = false
        PetTileService.requestUpdate(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        val br = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> PetEventManager.onScreenStateChanged(false)
                    Intent.ACTION_SCREEN_ON -> PetEventManager.onScreenStateChanged(true)
                }
            }
        }
        screenReceiver = br
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, br, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun unregisterScreenReceiver() {
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
    }

    private fun promoteToForeground(petName: String) {
        val notification = buildNotification(petName)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.notif_channel_description)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    internal fun buildNotification(petName: String): Notification {
        val settingsIntent = Intent(this, PetSettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val settingsPi = PendingIntent.getActivity(
            this,
            REQ_SETTINGS,
            settingsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, PetOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            REQ_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_pet)
            .setContentTitle(getString(R.string.notif_title, petName))
            .setContentText(getString(R.string.notif_text))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(settingsPi)
            .addAction(0, getString(R.string.notif_action_settings), settingsPi)
            .addAction(0, getString(R.string.notif_action_turn_off), stopPi)
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.action.START_PET_OVERLAY"
        const val ACTION_STOP = "com.example.action.STOP_PET_OVERLAY"
        const val CHANNEL_ID = "antigem_pet_overlay_channel"
        const val NOTIFICATION_ID = 4107
        private const val REQ_SETTINGS = 101
        private const val REQ_STOP = 102

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            val intent = Intent(context, PetOverlayService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
            return true
        }

        fun stop(context: Context) {
            PetPreferences.setOverlayActive(false)
            if (_isRunning.value) {
                val intent = Intent(context, PetOverlayService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            } else {
                context.stopService(Intent(context, PetOverlayService::class.java))
                PetTileService.requestUpdate(context)
            }
        }
    }
}
