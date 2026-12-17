/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SettingsApplications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.companion.MediaAndNotifHandler
import com.example.companion.ReminderEventHandler
import com.example.ui.theme.AppColors
import com.example.ui.theme.JakartaFontFamily
import com.example.ui.theme.NunitoFontFamily

/**
 * Dedicated Permission Manager screen showing Core and Optional Android permissions,
 * plain-English explanations, privacy assurances, and direct settings shortcuts.
 */
@Composable
fun PermissionManagerScreen(
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasUsageAccess by remember { mutableStateOf(ReminderEventHandler.hasUsageStatsPermission(context)) }
    var hasNotifListener by remember { mutableStateOf(MediaAndNotifHandler.hasNotificationListenerPermission(context)) }
    var hasAllFilesAccess by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
        )
    }
    var hasReadSms by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        )
    }
    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasReadSms = granted
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasUsageAccess = ReminderEventHandler.hasUsageStatsPermission(context)
                hasNotifListener = MediaAndNotifHandler.hasNotificationListenerPermission(context)
                hasAllFilesAccess = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
                hasReadSms = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
                com.example.companion.PetEventManager.onPetSettingsUpdated()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openUsageAccessSettings() {
        val pkgIntent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        runCatching { context.startActivity(pkgIntent) }
            .onFailure {
                runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            }
    }

    fun openNotificationListenerSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= 30) {
            val pkgIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
            runCatching { context.startActivity(pkgIntent) }
                .onFailure {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
        }
    }

    fun openAppNotifSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openAppInfoSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 820.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            PeachBannerCard {
                Icon(
                    imageVector = Icons.Outlined.Security,
                    contentDescription = null,
                    tint = AppColors.onBackground,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "All smart utility features work offline on your device. Optional permissions enhance specific utilities and are never required for core floating pet or battery features.",
                    fontFamily = JakartaFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    color = AppColors.onBackground
                )
            }

            PetSettingsCard(
                title = "Core Permissions",
                subtitle = "Needed to display the interactive floating pet above apps."
            ) {
                PermissionRowCard(
                    icon = Icons.Outlined.Layers,
                    title = "Display over other apps",
                    description = "Lets the floating pet appear above other apps. Touches outside the pet pass straight through.",
                    granted = hasOverlayPermission,
                    actionLabel = if (hasOverlayPermission) "Manage" else "Allow",
                    testTag = "perm_overlay_action",
                    onAction = onRequestOverlayPermission
                )
                if (Build.VERSION.SDK_INT >= 33) {
                    Spacer(Modifier.height(10.dp))
                    PermissionRowCard(
                        icon = Icons.Outlined.NotificationsNone,
                        title = "Foreground service notification",
                        description = "Shows the quiet ongoing shade shortcut to open settings or turn off the pet anytime.",
                        granted = hasNotificationPermission,
                        actionLabel = if (hasNotificationPermission) "Manage" else "Allow",
                        testTag = "perm_post_notif_action",
                        onAction = {
                            if (hasNotificationPermission) openAppNotifSettings()
                            else onRequestNotificationPermission()
                        }
                    )
                }
            }

            PetSettingsCard(
                title = "Optional Feature Permissions",
                subtitle = "Grant only the ones you want to use. Core pet, battery, focus, and hydration tools work without them."
            ) {
                PermissionRowCard(
                    icon = Icons.Outlined.Schedule,
                    title = "Usage Access (Screen Time for Eye Rest)",
                    description = "Optional: lets Eye Rest measure continuous screen-on duration cleanly alongside screen on/off events. No app history is collected or shared.",
                    granted = hasUsageAccess,
                    actionLabel = if (hasUsageAccess) "Granted" else "Enable",
                    testTag = "perm_usage_access_action",
                    onAction = ::openUsageAccessSettings
                )
                Spacer(Modifier.height(10.dp))
                PermissionRowCard(
                    icon = Icons.Outlined.NotificationsActive,
                    title = "Notification Access (Media & Selected App Alerts)",
                    description = "Optional: detects exact MediaSession playback for music dancing and displays clickable app shortcut badges & OTP codes for apps you allowlist.",
                    granted = hasNotifListener,
                    actionLabel = if (hasNotifListener) "Granted" else "Enable",
                    testTag = "perm_notif_listener_action",
                    onAction = ::openNotificationListenerSettings
                )
                Spacer(Modifier.height(10.dp))
                PermissionRowCard(
                    icon = Icons.Outlined.NotificationsActive,
                    title = "Read SMS (Full-Body OTP Code Detection)",
                    description = "Optional: reads the full SMS body when a Messages notification is shortened so 4/6/8-digit OTP verification codes are always caught and one-tap copied.",
                    granted = hasReadSms,
                    actionLabel = if (hasReadSms) "Granted" else "Allow",
                    testTag = "perm_read_sms_action",
                    onAction = { smsPermissionLauncher.launch(Manifest.permission.READ_SMS) }
                )
                if (Build.VERSION.SDK_INT >= 30) {
                    Spacer(Modifier.height(10.dp))
                    PermissionRowCard(
                        icon = Icons.Outlined.FolderOpen,
                        title = "All Files Access (Local Music Beat & Drop Sync)",
                        description = "Optional: automatically finds local audio files played in any music player so the pet can read real BPM, Bassline, Build-up (Riser) & Drops offline. Streaming tracks use MediaSession Sync automatically.",
                        granted = hasAllFilesAccess,
                        actionLabel = if (hasAllFilesAccess) "Granted" else "Allow",
                        testTag = "perm_all_files_action",
                        onAction = ::openAllFilesAccessSettings
                    )
                }
            }

            PetSettingsCard(
                title = "System App Settings",
                subtitle = "Shortcut to Android's system App Info page for this app."
            ) {
                PermissionRowCard(
                    icon = Icons.Outlined.SettingsApplications,
                    title = "Android App Info",
                    description = "Manage permissions, battery usage mode, defaults, or 'Allow restricted settings' on Android 13+ if Notification Access is locked.",
                    granted = false,
                    actionLabel = "Open App Info",
                    testTag = "perm_open_app_info",
                    onAction = ::openAppInfoSettings
                )
            }
        }
    }
}

@Composable
private fun PermissionRowCard(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit
) {
    RecessedSubCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (granted) Icons.Outlined.CheckCircle else icon,
                contentDescription = null,
                tint = if (granted) AppColors.lavenderInk else AppColors.onBackground,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = title,
                    fontFamily = NunitoFontFamily,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.onBackground
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    fontFamily = JakartaFontFamily,
                    fontSize = 11.5.sp,
                    lineHeight = 15.5.sp,
                    color = AppColors.textSecondary
                )
            }
            TactilePillButton(
                onClick = onAction,
                tone = if (granted) PillTone.Lavender else PillTone.Peach,
                minHeight = 48.dp,
                modifier = Modifier.testTag(testTag)
            ) {
                Text(
                    text = actionLabel,
                    fontFamily = NunitoFontFamily,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (granted) AppColors.lavenderInk else AppColors.onBackground
                )
            }
        }
    }
}
