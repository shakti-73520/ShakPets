/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.R
import com.example.data.PetPreferences
import com.example.ui.PetSettingsActivity

/**
 * Primary control for the standalone floating pet companion.
 *
 * - Tap toggles the floating pet foreground service ON/OFF.
 * - Active/inactive icons, tile state, and pet-name subtitle stay synchronized with persisted state.
 * - Long-pressing the tile opens [PetSettingsActivity] via `QS_TILE_PREFERENCES`.
 * - If overlay permission is missing when toggling ON, opens [PetSettingsActivity] so the user can
 *   grant "Display over other apps" in one tap.
 */
class PetTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        PetPreferences.init(this)
        syncTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        PetPreferences.init(this)
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        PetPreferences.init(this)
        val currentlyOn = isEffectivelyActive()
        if (currentlyOn) {
            PetPreferences.setOverlayActive(false)
            PetOverlayService.stop(this)
            syncTile(forceActive = false)
        } else {
            if (!Settings.canDrawOverlays(this)) {
                openSettingsForPermission()
                syncTile(forceActive = false)
            } else {
                PetPreferences.setOverlayActive(true)
                PetOverlayService.start(this)
                syncTile(forceActive = true)
            }
        }
    }

    private fun isEffectivelyActive(): Boolean {
        val permitted = Settings.canDrawOverlays(this)
        return permitted && (PetOverlayService.isRunning.value || PetPreferences.isOverlayActiveSync(this))
    }

    internal fun syncTile(forceActive: Boolean? = null) {
        val tile = qsTile ?: return
        val permitted = Settings.canDrawOverlays(this)
        val active = forceActive ?: (permitted && (PetOverlayService.isRunning.value || PetPreferences.isOverlayActiveSync(this)))

        // Reconcile persisted state if permission was revoked while tile was inactive.
        if (!permitted && PetPreferences.isOverlayActiveSync(this)) {
            PetPreferences.setOverlayActive(false)
        }

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(
            this,
            if (active) R.drawable.ic_tile_pet_active else R.drawable.ic_tile_pet_inactive
        )
        tile.label = getString(R.string.qs_tile_label)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                active -> PetPreferences.getSettingsSync(this).displayName()
                !permitted -> getString(R.string.qs_tile_subtitle_permission)
                else -> getString(R.string.qs_tile_subtitle_off)
            }
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openSettingsForPermission() {
        val intent = Intent(this, PetSettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PetSettingsActivity.EXTRA_PROMPT_OVERLAY_PERMISSION, true)
        }
        val launch = {
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = PendingIntent.getActivity(
                    this,
                    REQ_TILE_SETTINGS,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun(launch) else launch()
    }

    companion object {
        private const val REQ_TILE_SETTINGS = 202

        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, PetTileService::class.java)
                )
            }
        }
    }
}
