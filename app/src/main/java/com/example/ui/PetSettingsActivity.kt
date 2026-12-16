/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example.ui

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Surface
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.companion.PetEventManager
import com.example.data.PetPreferences
import com.example.pet.L
import com.example.pet.PetKind
import com.example.service.PetOverlayService
import com.example.service.PetTileService
import androidx.compose.ui.res.stringResource
import com.example.ui.settings.PackEditScreen
import com.example.ui.settings.PermissionManagerScreen
import com.example.ui.settings.PetEditScreen
import com.example.ui.settings.PetStoreScreen
import com.example.ui.settings.PetsSettingsScreen
import com.example.ui.settings.QuiltedTopBar
import com.example.ui.theme.AntiGemPetTheme
import com.example.ui.theme.AppColors

/**
 * Dedicated Settings Activity opened from:
 * - Android Quick Settings tile long-press / preferences (`QS_TILE_PREFERENCES`)
 * - The floating pet's long-press menu ("Settings")
 * - The foreground service's ongoing notification
 *
 * Opening or closing this Activity NEVER destroys the active floating pet session.
 */
class PetSettingsActivity : ComponentActivity() {

    private sealed interface Route {
        data object Home : Route
        data class EditPet(val kind: PetKind) : Route
        data class EditPack(val packId: String) : Route
        data object Store : Route
        data object Permissions : Route
    }

    private var promptOverlayTrigger by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        PetPreferences.init(this)
        promptOverlayTrigger = intent?.getBooleanExtra(EXTRA_PROMPT_OVERLAY_PERMISSION, false) == true

        setContent {
            AntiGemPetTheme {
                PetSettingsHost(
                    promptOverlayOnStart = promptOverlayTrigger,
                    onCloseActivity = { finish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_PROMPT_OVERLAY_PERMISSION, false)) {
            promptOverlayTrigger = true
        }
    }

    @Composable
    private fun PetSettingsHost(
        promptOverlayOnStart: Boolean,
        onCloseActivity: () -> Unit
    ) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current

        var route by remember { mutableStateOf<Route>(Route.Home) }
        var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
        var hasNotificationPermission by remember { mutableStateOf(checkNotificationPermission(context)) }
        var pendingEnableAfterOverlay by remember { mutableStateOf(promptOverlayOnStart) }

        val overlayLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            val granted = Settings.canDrawOverlays(context)
            hasOverlayPermission = granted
            if (granted && pendingEnableAfterOverlay) {
                pendingEnableAfterOverlay = false
                PetPreferences.setOverlayActive(true)
                PetOverlayService.start(context)
            }
            PetTileService.requestUpdate(context)
        }

        val notifLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            hasNotificationPermission = granted || Build.VERSION.SDK_INT < 33
        }

        val requestOverlayPermission: () -> Unit = {
            pendingEnableAfterOverlay = true
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            runCatching { overlayLauncher.launch(intent) }
                .onFailure {
                    runCatching {
                        overlayLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                    }
                }
        }

        val requestNotificationPermission: () -> Unit = {
            if (Build.VERSION.SDK_INT >= 33) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val requestAddTile: () -> Unit = {
            if (Build.VERSION.SDK_INT >= 33) {
                val sbm = context.getSystemService(StatusBarManager::class.java)
                val component = ComponentName(context, PetTileService::class.java)
                val icon = Icon.createWithResource(context, R.drawable.ic_tile_pet_active)
                sbm?.requestAddTileService(
                    component,
                    context.getString(R.string.qs_tile_label),
                    icon,
                    context.mainExecutor
                ) { result ->
                    val msg = when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> context.getString(R.string.qs_tile_added)
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> context.getString(R.string.qs_tile_already_added)
                        else -> null
                    }
                    msg?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                }
            }
        }

        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val overlayNow = Settings.canDrawOverlays(context)
                    hasOverlayPermission = overlayNow
                    hasNotificationPermission = checkNotificationPermission(context)
                    if (overlayNow && pendingEnableAfterOverlay) {
                        pendingEnableAfterOverlay = false
                        PetPreferences.setOverlayActive(true)
                        PetOverlayService.start(context)
                    }
                    PetTileService.requestUpdate(context)
                    val rotNow = if (Build.VERSION.SDK_INT >= 30) {
                        runCatching { display?.rotation }.getOrNull() ?: Surface.ROTATION_0
                    } else {
                        @Suppress("DEPRECATION")
                        runCatching { windowManager.defaultDisplay.rotation }.getOrNull() ?: Surface.ROTATION_0
                    }
                    PetEventManager.onDisplayRotationChanged(rotNow)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        LaunchedEffect(promptOverlayOnStart) {
            if (promptOverlayOnStart && !Settings.canDrawOverlays(context)) {
                requestOverlayPermission()
            }
        }

        BackHandler(enabled = route !is Route.Home) {
            route = Route.Home
        }

        val title = when (route) {
            is Route.Home -> L.pets.settings.title
            is Route.EditPet -> L.pets.settings.editTitle
            is Route.EditPack -> L.pets.settings.editTitle
            is Route.Store -> L.pets.store.title
            is Route.Permissions -> stringResource(R.string.permissions_title)
        }
        val subtitle = when (route) {
            is Route.Home -> L.pets.settings.subtitle
            is Route.EditPet -> L.pets.settings.editSubtitle
            is Route.EditPack -> L.pets.settings.editSubtitle
            is Route.Store -> L.pets.store.subtitle
            is Route.Permissions -> stringResource(R.string.permissions_subtitle)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(AppColors.background, AppColors.backgroundDeep)))
                .navigationBarsPadding()
        ) {
            QuiltedTopBar(
                title = title,
                subtitle = subtitle,
                onBack = {
                    if (route is Route.Home) onCloseActivity() else route = Route.Home
                },
                backContentDescription = L.common.back
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
            ) {
                when (val r = route) {
                    is Route.Home -> PetsSettingsScreen(
                        hasOverlayPermission = hasOverlayPermission,
                        hasNotificationPermission = hasNotificationPermission,
                        onRequestOverlayPermission = requestOverlayPermission,
                        onRequestNotificationPermission = requestNotificationPermission,
                        onRequestAddTile = requestAddTile,
                        onEditPet = { kind -> route = Route.EditPet(kind) },
                        onEditPack = { id -> route = Route.EditPack(id) },
                        onOpenStore = { route = Route.Store },
                        onOpenPermissions = { route = Route.Permissions }
                    )
                    is Route.EditPet -> PetEditScreen(
                        kind = r.kind,
                        onRequestOverlayPermission = requestOverlayPermission
                    )
                    is Route.EditPack -> PackEditScreen(
                        packId = r.packId,
                        onDeleted = { route = Route.Home },
                        onRequestOverlayPermission = requestOverlayPermission
                    )
                    is Route.Store -> PetStoreScreen(
                        onRequestOverlayPermission = requestOverlayPermission
                    )
                    is Route.Permissions -> PermissionManagerScreen(
                        hasOverlayPermission = hasOverlayPermission,
                        hasNotificationPermission = hasNotificationPermission,
                        onRequestOverlayPermission = requestOverlayPermission,
                        onRequestNotificationPermission = requestNotificationPermission
                    )
                }
            }
        }
    }

    private fun checkNotificationPermission(context: android.content.Context): Boolean {
        return Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val EXTRA_PROMPT_OVERLAY_PERMISSION = "com.example.extra.PROMPT_OVERLAY_PERMISSION"
    }
}
