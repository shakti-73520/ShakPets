/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.service.quicksettings.TileService
import androidx.test.core.app.ApplicationProvider
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.PetKind
import com.example.pet.PetLook
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import com.example.pet.pack.PackInfo
import com.example.pet.pack.PackLook
import com.example.pet.pack.PetStore
import com.example.service.PetOverlayService
import com.example.service.PetTileService
import com.example.ui.PetSettingsActivity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AntiGemPetRobolectricTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `manifest has no launcher activity and registers quick settings tile and preferences`() {
        val pm = context.packageManager

        // Must NOT expose any MAIN/LAUNCHER activity (no app drawer icon / no Open button).
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(context.packageName)
        }
        val launcherMatches = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        assertTrue(
            "App must have NO ACTION_MAIN + CATEGORY_LAUNCHER activity, found: $launcherMatches",
            launcherMatches.isEmpty()
        )

        // Must expose PetSettingsActivity for QS_TILE_PREFERENCES.
        val prefsIntent = Intent(TileService.ACTION_QS_TILE_PREFERENCES).apply {
            setPackage(context.packageName)
        }
        val prefsMatches = pm.queryIntentActivities(prefsIntent, PackageManager.MATCH_ALL)
        assertTrue(
            "PetSettingsActivity must handle QS_TILE_PREFERENCES",
            prefsMatches.any { it.activityInfo.name == PetSettingsActivity::class.java.name }
        )

        // Must expose PetTileService for QS_TILE with BIND_QUICK_SETTINGS_TILE permission.
        val tileIntent = Intent(TileService.ACTION_QS_TILE).apply {
            setPackage(context.packageName)
        }
        val tileMatches = pm.queryIntentServices(tileIntent, PackageManager.MATCH_ALL)
        val tileServiceInfo = tileMatches.firstOrNull { it.serviceInfo.name == PetTileService::class.java.name }?.serviceInfo
        assertNotNull("PetTileService must handle ACTION_QS_TILE", tileServiceInfo)
        assertEquals(Manifest.permission.BIND_QUICK_SETTINGS_TILE, tileServiceInfo?.permission)

        // Must declare SYSTEM_ALERT_WINDOW and FOREGROUND_SERVICE_SPECIAL_USE permissions.
        val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(Manifest.permission.SYSTEM_ALERT_WINDOW in perms)
        assertTrue(Manifest.permission.FOREGROUND_SERVICE in perms)
        assertTrue(Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE in perms)
    }

    @Test
    fun `pet settings defaults and json round-trip preserve all fields`() {
        val defaults = PetSettings()
        assertEquals(PetKind.GEMMY, defaults.kind)
        assertEquals(1f, defaults.size, 0.001f)
        assertEquals(1f, defaults.opacity, 0.001f)
        assertEquals(50, defaults.sleepAfterS)
        assertEquals(5, defaults.restAfterS)
        assertEquals(30, defaults.idleFps)
        assertEquals(0, defaults.moveFps)
        assertEquals(PetPower.BALANCED, defaults.power)
        assertEquals(1, defaults.workAnim)

        val custom = defaults
            .copy(kind = PetKind.KITSU, size = 1.25f, opacity = 0.85f, activity = 3, wander = false, speech = false, workAnim = 2)
            .withPower(PetPower.SAVER)
            .withLook(PetKind.KITSU, PetLook(palette = 2, option = 1, nickname = "Foxy"))
            .withPackLook("capy", PackLook(look = 0, hue = 45f, sat = 1.2f, bright = 0.1f, speed = 1.3f, mirror = true, nickname = "Capy"))

        val parsed = PetSettings.fromJson(custom.toJson())
        assertEquals(PetKind.KITSU, parsed.kind)
        assertEquals(1.25f, parsed.size, 0.001f)
        assertEquals(0.85f, parsed.opacity, 0.001f)
        assertEquals(3, parsed.activity)
        assertFalse(parsed.wander)
        assertFalse(parsed.speech)
        assertEquals(2, parsed.workAnim)
        assertEquals(PetPower.SAVER, parsed.power)
        assertEquals(2, parsed.look(PetKind.KITSU).palette)
        assertEquals(1, parsed.look(PetKind.KITSU).option(PetKind.KITSU))
        assertEquals("Foxy", parsed.look(PetKind.KITSU).name(PetKind.KITSU))

        val parsedPackLook = parsed.packLook("capy")
        assertEquals(45f, parsedPackLook.hue, 0.01f)
        assertEquals(1.2f, parsedPackLook.sat, 0.01f)
        assertEquals(0.1f, parsedPackLook.bright, 0.01f)
        assertEquals(1.3f, parsedPackLook.speed, 0.01f)
        assertTrue(parsedPackLook.mirror)
        assertEquals("Capy", parsedPackLook.nickname)
    }

    @Test
    fun `pet preferences persists settings overlay active state and normalized screen position`() {
        PetPreferences.init(context)

        val custom = PetSettings(kind = PetKind.LOTL, size = 1.15f, haptics = false)
        PetPreferences.updateSettings(custom)
        PetPreferences.setOverlayActive(true)
        PetPreferences.savePosition(fx = 0.25f, fy = 0.72f, asleep = true)

        assertEquals(PetKind.LOTL, PetPreferences.getSettingsSync(context).kind)
        assertEquals(1.15f, PetPreferences.getSettingsSync(context).size, 0.001f)
        assertFalse(PetPreferences.getSettingsSync(context).haptics)
        assertTrue(PetPreferences.isOverlayActiveSync(context))

        val pos = PetPreferences.getPositionSync(context)
        assertTrue(pos.isValid)
        assertEquals(0.25f, pos.fx, 0.001f)
        assertEquals(0.72f, pos.fy, 0.001f)
        assertTrue(pos.asleep)

        PetPreferences.setOverlayActive(false)
        assertFalse(PetPreferences.isOverlayActiveSync(context))
    }

    @Test
    fun `pet sim reproduces original moods tricks reactions drag and rest power saving`() {
        assertEquals(8, PetKind.drawn.size)
        assertEquals(
            listOf("gemmy", "kitsu", "frost", "beep", "mochi", "cinder", "mist", "lotl"),
            PetKind.drawn.map { it.id }
        )

        val sim = PetSim(3f).apply {
            boundsW = 1080f
            boundsH = 2400f
            x = 540f
            y = 1200f
            greet = false
            time = 10f
        }

        // Double tap -> SPIN
        sim.onDoubleTap()
        assertEquals(Trick.SPIN, sim.trick)

        // Signature move -> SPECIAL
        sim.special()
        assertEquals(Trick.SPECIAL, sim.trick)

        // Treat -> EAT
        sim.treat()
        assertEquals(Trick.EAT, sim.trick)

        // Dance -> DANCE
        sim.dance()
        assertEquals(Trick.DANCE, sim.trick)

        // Nap -> SLEEP, press wakes it up
        sim.nap()
        assertEquals(Mood.SLEEP, sim.mood())
        sim.onPress()
        assertFalse(sim.sleeping)

        // Thinking toggle -> THINKING -> HAPPY celebration
        sim.time = 20f
        assertTrue(sim.toggleThinking())
        assertEquals(Mood.THINKING, sim.mood())
        assertFalse(sim.toggleThinking())
        assertEquals(Mood.HAPPY, sim.mood())

        // 5 rapid pokes -> ANGRY
        sim.time = 30f
        repeat(5) { sim.onTap() }
        assertEquals(Mood.ANGRY, sim.mood())

        // Drag and release preserves coordinates and imparts fling velocity
        sim.onDragStart()
        assertTrue(sim.held)
        sim.onDrag(dx = 120f, dy = -80f)
        assertTrue(sim.x > 540f)
        assertTrue(sim.y < 1200f)
        sim.onDragEnd(velX = 1200f, velY = -600f)
        assertFalse(sim.held)
        assertEquals(1200f, sim.vx, 0.01f)
        assertEquals(-600f, sim.vy, 0.01f)
    }

    @Test
    fun `pet store parses official bundled fallback catalog and github repo links`() {
        val raw = context.assets.open("pet_store_fallback_index.json").bufferedReader().use { it.readText() }
        val json = JSONObject(raw)
        val pets = json.getJSONArray("pets")
        assertEquals(6, pets.length())

        val ids = (0 until pets.length()).map { pets.getJSONObject(it).getString("id") }.toSet()
        assertEquals(setOf("capy", "hoot", "inky", "nibble", "pip", "sprout"), ids)

        // Verify default built-in repository points to shakti-73520/PetsPack
        assertEquals("shakti-73520/PetsPack", PetStore.DEFAULT_REPO)
        assertEquals("shakti-73520/PetsPack", PetStore.builtInSource().key)

        // Verify PetStore link parser handles GitHub repositories and raw index.json URLs.
        val gh = PetStore.parseLink("https://github.com/shakti-73520/PetsPack")
        assertNotNull(gh)
        assertEquals("shakti-73520/PetsPack", gh!!.key)

        val direct = PetStore.parseLink("https://example.com/custom/index.json")
        assertNotNull(direct)
        assertEquals("https://example.com/custom/index.json", direct!!.indexUrl)

        assertNull(PetStore.parseLink("not a url"))

        // Verify installed / update state detection
        val entry = PetStore.Entry(
            source = gh,
            id = "capy",
            name = "Capy",
            version = "1.0.0",
            description = "Capybara",
            authors = listOf("AntiGem"),
            license = "GPL-3.0",
            tags = listOf("animal"),
            emoji = "🐾",
            pixelArt = true,
            animations = 1,
            frames = 2,
            states = listOf("idle"),
            previewUrl = "",
            zipUrl = "https://example.com/capy.zip",
            zipFallbackUrl = "https://example.com/capy.zip",
            size = 1024L,
            sha256 = "abc123",
            link = "",
            minApp = ""
        )
        assertEquals(PetStore.State.GET, PetStore.stateOf(entry, emptyList()))

        val installedSame = PackInfo(
            id = "capy", name = "Capy", author = "AntiGem", license = "GPL-3.0", source = "",
            about = "", emoji = "🐾", pixelArt = true, animations = 1, frames = 2, cells = 2,
            bakedBytes = 1024L, diskBytes = 1024L, states = setOf("idle"), reactions = emptySet(),
            warnings = emptyList(), thumb = null, origin = "store", importedAt = 1L,
            looks = emptyList(), specialName = "", treat = "🍪",
            storeSource = gh.key, storeVersion = "1.0.0", storeSha = "abc123"
        )
        assertEquals(PetStore.State.INSTALLED, PetStore.stateOf(entry, listOf(installedSame)))

        val installedOld = installedSame.copy(storeSha = "old_sha")
        assertEquals(PetStore.State.UPDATE, PetStore.stateOf(entry, listOf(installedOld)))
    }

    @Test
    fun `overlay service builds synchronized notification with pet name and actions`() {
        val controller = Robolectric.buildService(PetOverlayService::class.java).create()
        val service = controller.get()
        val notification = service.buildNotification("Kitsu")

        val title = notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
        assertEquals("Kitsu is floating", title)
        assertEquals(2, notification.actions?.size ?: 0)
        assertEquals("Settings", notification.actions[0].title.toString())
        assertEquals("Turn off", notification.actions[1].title.toString())

        controller.destroy()
    }
}
