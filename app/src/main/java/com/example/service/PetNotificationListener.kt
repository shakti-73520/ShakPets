/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.companion.PetEventManager
import com.example.data.PetPreferences

/**
 * Optional Android Notification Listener for:
 * - Accurate Music & Media session playback detection via `MediaSessionManager`.
 * - User-allowlisted app attention alerts & direct launch badges.
 *
 * Privacy guarantee: Never inspects, logs, or stores notification body text or personal content.
 * Only checks `sbn.packageName` against the user's explicit allowlist and passes the app's launch
 * `PendingIntent` if present.
 */
class PetNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        PetPreferences.init(this)
        PetEventManager.init(this)
        PetEventManager.mediaAndNotifHandler?.onSettingsChanged()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (sbn.isOngoing) return
        val isSummary = (sbn.notification?.flags?.and(android.app.Notification.FLAG_GROUP_SUMMARY) ?: 0) != 0
        if (isSummary) {
            val hasChild = runCatching {
                activeNotifications?.any {
                    !it.isOngoing &&
                        it.packageName == pkg &&
                        (it.notification?.flags?.and(android.app.Notification.FLAG_GROUP_SUMMARY) ?: 0) == 0
                } == true
            }.getOrDefault(false)
            if (hasChild) return
        }
        PetEventManager.init(this)
        val c = PetPreferences.settings.value.companion
        if (!c.notifAttentionEnabled || pkg !in c.notifAllowedPackages) return
        PetEventManager.mediaAndNotifHandler?.onNotificationPostedFromListener(
            packageName = pkg,
            contentIntent = sbn.notification?.contentIntent
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        val stillHasActive = runCatching {
            activeNotifications?.any { !it.isOngoing && it.packageName == pkg } == true
        }.getOrDefault(false)
        if (!stillHasActive) {
            PetEventManager.mediaAndNotifHandler?.onNotificationRemovedFromListener(pkg)
        }
    }
}
