/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.example.data.PetPreferences

/**
 * Restores the floating pet overlay after reboot or package update when previously enabled
 * and overlay permission is still granted.
 */
class PetBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        PetPreferences.init(context)
        if (PetPreferences.isOverlayActiveSync(context) && Settings.canDrawOverlays(context)) {
            PetOverlayService.start(context)
        } else {
            PetTileService.requestUpdate(context)
        }
    }
}
