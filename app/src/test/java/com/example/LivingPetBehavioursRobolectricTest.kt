/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.companion.CompanionSettings
import com.example.companion.EventPriority
import com.example.companion.HabitEventHandler
import com.example.companion.PetEventManager
import com.example.companion.PetPackAnimationMapper
import com.example.companion.PetPriorityResolver
import com.example.companion.PetReactionController
import com.example.companion.life.ActiveMessItem
import com.example.companion.life.BathroomKind
import com.example.companion.life.LivingDailyHabit
import com.example.companion.life.LivingFrequency
import com.example.companion.life.LivingIntensity
import com.example.companion.life.LivingPetController
import com.example.companion.life.LivingPetPersonalities
import com.example.companion.life.LivingPetRuntimeState
import com.example.companion.life.LivingPetSettings
import com.example.companion.life.TouchZone
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_CONFETTI
import com.example.pet.P_NOTE
import com.example.pet.PetKind
import com.example.pet.PetPower
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.pet.Trick
import com.example.pet.pack.PAnim
import com.example.pet.pack.PBox
import com.example.pet.pack.PFrame
import com.example.pet.pack.PackExt
import com.example.pet.pack.PackManifest
import com.example.pet.pack.PackStates
import com.example.ui.settings.LivingPetSettingsCard
import com.example.ui.theme.AntiGemPetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LivingPetBehavioursRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var resolver: PetPriorityResolver
    private lateinit var reactionController: PetReactionController
    private lateinit var habitHandler: HabitEventHandler
    private lateinit var controller: LivingPetController
    private lateinit var sim: PetSim

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PetPreferences.init(context)
        PetPreferences.updateSettings(PetSettings())
        PetPreferences.setSnoozeUntil(0L)
        PetPreferences.saveLivingState(LivingPetRuntimeState())

        resolver = PetPriorityResolver()
        reactionController = PetReactionController(context, resolver)
        habitHandler = HabitEventHandler(reactionController)
        controller = LivingPetController(context, reactionController, resolver, habitHandler)

        sim = newTestSim(PetKind.GEMMY)
        reactionController.attachSim(sim)
        controller.attachSim(sim)
    }

    private fun newTestSim(kind: PetKind): PetSim = PetSim(3f).apply {
        petKind = kind
        boundsW = 1080f
        boundsH = 2400f
        x = 540f
        y = 1200f
        greet = false
        time = 10f
    }

    private fun stepSimSeconds(targetSim: PetSim, seconds: Float, dt: Float = 0.05f) {
        val steps = (seconds / dt).toInt().coerceAtLeast(1)
        repeat(steps) { targetSim.step(dt) }
    }

    @Test
    fun `urination and defecation complete multi-phase sequences and drop messes for all 8 built-in pets`() {
        val builtIn = PetKind.entries.filter { it != PetKind.PACK }
        assertEquals(8, builtIn.size)

        for (kind in builtIn) {
            PetPreferences.saveLivingState(LivingPetRuntimeState())
            PetPreferences.updateSettings(PetSettings(kind = kind))

            val petSim = newTestSim(kind)
            controller.attachSim(petSim)

            // 1) Urination sequence: Phase 1 -> 2 -> 3 -> 4 (stream + puddle) -> 5 (finish)
            assertTrue("Pee trigger failed for $kind", controller.triggerBathroom(BathroomKind.PEE, forceTest = true))
            assertEquals(Trick.BATHROOM_PEE, petSim.trick)
            assertTrue(petSim.speechVisible)

            var sawPhase1 = false
            var sawPhase2 = false
            var sawPhase3 = false
            var sawPhase4 = false
            var sawStream = false
            var sawPhase5 = false
            repeat(115) {
                petSim.step(0.05f)
                when (petSim.bathroomPhase) {
                    1 -> sawPhase1 = true
                    2 -> sawPhase2 = true
                    3 -> sawPhase3 = true
                    4 -> {
                        sawPhase4 = true
                        if (petSim.streamIntensity > 0.1f) sawStream = true
                    }
                    5 -> sawPhase5 = true
                }
            }
            assertTrue("$kind pee missed phase 1", sawPhase1)
            assertTrue("$kind pee missed phase 2", sawPhase2)
            assertTrue("$kind pee missed phase 3", sawPhase3)
            assertTrue("$kind pee missed phase 4", sawPhase4)
            assertTrue("$kind pee had no streamIntensity", sawStream)
            assertTrue("$kind pee missed phase 5", sawPhase5)

            val afterPee = controller.runtimeState.value
            assertEquals(1, afterPee.activeMesses.size)
            assertEquals(BathroomKind.PEE, afterPee.activeMesses.first().kind)
            assertEquals(kind, afterPee.activeMesses.first().petKind)
            assertTrue(afterPee.cleanlinessPct < 100)

            // 2) Defecation sequence
            assertTrue("Poop trigger failed for $kind", controller.triggerBathroom(BathroomKind.POOP, forceTest = true))
            assertEquals(Trick.BATHROOM_POOP, petSim.trick)

            var maxStrain = 0f
            repeat(118) {
                petSim.step(0.05f)
                if (petSim.bathroomPhase == 4 && petSim.strainAmt > maxStrain) {
                    maxStrain = petSim.strainAmt
                }
            }
            assertTrue("$kind poop had zero strainAmt", maxStrain > 0.1f)

            val afterPoop = controller.runtimeState.value
            assertEquals(2, afterPoop.activeMesses.size)
            assertEquals(BathroomKind.POOP, afterPoop.activeMesses.last().kind)
        }
    }

    @Test
    fun `cleaning mess restores cleanliness reacts with CLEAN_REACT and prunes expired messes`() {
        assertTrue(controller.triggerBathroom(BathroomKind.PEE, forceTest = true))
        stepSimSeconds(sim, 5.6f)
        val messes = controller.activeMesses
        assertEquals(1, messes.size)
        val messId = messes.first().id

        assertTrue(controller.cleanMess(messId))
        assertTrue(controller.activeMesses.isEmpty())
        assertEquals(100, controller.runtimeState.value.cleanlinessPct)
        assertEquals(Trick.CLEAN_REACT, sim.trick)
        assertEquals(Mood.LOVE, sim.mood())

        // Auto-fade expiration pruning
        val now = 1_000_000L
        val dropped = controller.recordMessDropped(BathroomKind.POOP, 0.5f, 0.7f, nowMs = now)
        assertEquals(1, controller.activeMesses.size)
        controller.pruneExpiredMesses(nowMs = now + 5_000L)
        assertEquals(1, controller.activeMesses.size)
        controller.pruneExpiredMesses(nowMs = dropped.expiresAtMs + 10L)
        assertTrue(controller.activeMesses.isEmpty())
    }

    @Test
    fun `zone aware pokes classify hit zones and annoy or dizzy on repeated pokes`() {
        assertEquals(TouchZone.HEAD, sim.classifyTouchZone(0f, -sim.r * 0.6f))
        assertEquals(TouchZone.BELLY, sim.classifyTouchZone(0f, sim.r * 0.1f))
        assertEquals(TouchZone.TAIL_OR_EAR, sim.classifyTouchZone(-sim.r * 0.9f, 0f))
        assertEquals(TouchZone.LEFT_SIDE, sim.classifyTouchZone(-sim.r * 0.68f, 0.2f * sim.r))
        assertEquals(TouchZone.RIGHT_SIDE, sim.classifyTouchZone(sim.r * 0.68f, 0.2f * sim.r))

        // Head pat -> LOVE
        sim.onPress(0, TouchZone.HEAD)
        sim.onTap(TouchZone.HEAD)
        assertEquals(Mood.LOVE, sim.mood())
        assertTrue(sim.speechVisible)

        // Belly tickle -> HAPPY
        sim.time += 2.0f
        sim.onPress(0, TouchZone.BELLY)
        sim.onTap(TouchZone.BELLY)
        assertEquals(Mood.HAPPY, sim.mood())

        // 5 spaced pokes -> ANGRY
        sim.time += 2.0f
        repeat(5) { idx ->
            sim.time += 0.6f
            sim.onTap(TouchZone.RIGHT_SIDE)
            if (idx == 3) assertEquals(Mood.THINKING, sim.mood())
        }
        assertEquals(Mood.ANGRY, sim.mood())

        // 6 rapid pokes -> DIZZY
        sim.time += 2.0f
        repeat(6) {
            sim.time += 0.12f
            sim.onTap(TouchZone.HEAD)
        }
        assertEquals(Mood.DIZZY, sim.mood())
    }

    @Test
    fun `poking preserves sleep wake stretch eating music dance and bathroom privacy`() {
        // 1. Sleeping -> onPress wakes with STRETCH
        sim.sleeping = true
        sim.onPress(0, TouchZone.HEAD)
        assertFalse(sim.sleeping)
        assertEquals(Trick.STRETCH, sim.trick)
        assertTrue(sim.speechVisible)

        // 2. Eating -> poke keeps Trick.EAT intact
        sim.time += 2.5f
        sim.treat()
        assertEquals(Trick.EAT, sim.trick)
        sim.onTap(TouchZone.BELLY)
        assertEquals(Trick.EAT, sim.trick)

        // 3. Music dancing -> poke does not break musicDancing
        sim.time += 3.0f
        sim.endTrickForTestIfNeeded()
        sim.applyMusicBeat(
            hopPower = 180f,
            squashKick = 4f,
            tiltDeg = 12f,
            antennaDeg = 15f,
            legsDeg = 12f,
            poseVal = 0.4f,
            armL = 0.2f,
            armR = 0.2f,
            bpmHz = 2.0f,
            speedFactor = 1f,
            styleHint = 1
        )
        assertTrue(sim.musicDancing)
        sim.onTap(TouchZone.HEAD)
        assertTrue(sim.musicDancing)
        assertEquals(Mood.LOVE, sim.mood())

        // 4. Bathroom -> poke makes pet blush & still finishes drop
        sim.stopMusicChoreography()
        sim.time += 2.0f
        sim.startTrick(Trick.BATHROOM_PEE)
        sim.onTap(TouchZone.HEAD)
        assertEquals(Trick.BATHROOM_PEE, sim.trick)
        assertEquals(1f, sim.blushAmt, 0.01f)
    }

    private fun PetSim.endTrickForTestIfNeeded() {
        stepSimSeconds(this, 2.5f)
    }

    @Test
    fun `feeding tracks satiety and triggers picky full-tummy rejection after rapid treats`() {
        PetPreferences.saveLivingState(LivingPetRuntimeState(hungerPct = 80))
        controller.attachSim(sim)

        val now = 2_000_000L
        assertTrue(controller.tryFeedTreat(sim, nowMs = now))
        assertEquals(98, controller.runtimeState.value.hungerPct)

        assertTrue(controller.tryFeedTreat(sim, nowMs = now + 5_000L))
        assertTrue(controller.tryFeedTreat(sim, nowMs = now + 10_000L))
        // 4th rapid treat at >=98% triggers playful picky rejection
        assertFalse(controller.tryFeedTreat(sim, nowMs = now + 15_000L))
        assertTrue(sim.speechVisible)
    }

    @Test
    fun `daily habits trigger each quirk cleanly and remote aliases work`() {
        for (habit in LivingDailyHabit.entries) {
            val out = controller.triggerDailyHabit(habit, forceTest = true)
            assertEquals(habit, out)
            assertTrue(sim.speechVisible)
        }
        assertTrue(sim.remote("pee", 2000L))
        assertEquals(Trick.BATHROOM_PEE, sim.trick)
        assertTrue(sim.remote("poop", 2000L))
        assertEquals(Trick.BATHROOM_POOP, sim.trick)
        assertTrue(sim.remote("stretch", 1500L))
        assertEquals(Trick.STRETCH, sim.trick)
    }

    @Test
    fun `battery saver suppresses autonomous tickLifecycle and settings persist cleanly`() {
        PetPreferences.updateSettings(PetSettings().withPower(PetPower.SAVER))
        sim.trick = Trick.NONE
        sim.sleeping = false
        controller.tickLifecycle(nowMs = System.currentTimeMillis() + 999_999L, uptimeMs = 999_999L)
        assertEquals(Trick.NONE, sim.trick)

        val custom = PetSettings(
            companion = CompanionSettings(
                living = LivingPetSettings(
                    enabled = true,
                    bathroomEnabled = true,
                    urinationEnabled = true,
                    defecationEnabled = false,
                    bathroomFrequency = LivingFrequency.OFTEN,
                    autoCleanSec = 0,
                    pokeZonesEnabled = false,
                    dailyLifeEnabled = false,
                    feedingNeedsEnabled = false,
                    cleanlinessEnabled = false,
                    personalityStrength = LivingIntensity.EXPRESSIVE,
                    effectsEnabled = false
                )
            )
        )
        val roundTrip = PetSettings.fromJson(custom.toJson())
        assertEquals(custom.companion.living, roundTrip.companion.living)

        val runtime = LivingPetRuntimeState(
            lastUrinateMs = 1234L,
            lastPoopMs = 5678L,
            cleanlinessPct = 74,
            hungerPct = 62,
            activeMesses = listOf(ActiveMessItem("m1", BathroomKind.POOP, PetKind.KITSU, 0.35f, 0.72f, 100L, 9000L, true))
        )
        val rtParsed = LivingPetRuntimeState.fromJson(runtime.toJson())
        assertEquals(runtime, rtParsed)
    }

    @Test
    fun `picture pet pack mapper falls back gracefully when bathroom and living animations are missing`() {
        val idleAnim = PAnim(
            name = "idle",
            sheet = "sheet.png",
            frameW = 64,
            frameH = 64,
            cols = 1,
            box = PBox(0f, 0f, 64f, 64f),
            frames = listOf(PFrame(0, 150)),
            loop = true
        )
        val emptyManifest = PackManifest(
            id = "minimal",
            name = "Minimal",
            author = "Tester",
            license = "",
            source = "",
            pixelArt = false,
            scale = 1,
            canvasW = 100f,
            canvasH = 100f,
            anchorX = 50f,
            baseline = 100f,
            contentBox = PBox(0f, 0f, 100f, 100f),
            animations = mapOf("idle" to idleAnim),
            states = mapOf(PackStates.IDLE to listOf("idle")),
            tiers = emptyMap(),
            minDisplay = emptyMap(),
            autoReturn = emptyMap(),
            playMs = emptyMap(),
            wakeMs = null,
            reactions = emptyMap(),
            roamAnim = null,
            roamFaces = "front",
            sleepAfterMs = null,
            hitBoxes = null,
            idlePool = emptyList(),
            bonus = emptyMap(),
            ext = PackExt.EMPTY,
            warnings = emptyList()
        )
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(emptyManifest, PetPackAnimationMapper.UtilityAnimKey.BATHROOM_PEE))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(emptyManifest, PetPackAnimationMapper.UtilityAnimKey.BATHROOM_POOP))
        assertEquals("idle", PetPackAnimationMapper.resolveForManifest(emptyManifest, PetPackAnimationMapper.UtilityAnimKey.CLEAN_REACT))
        assertNotNull(LivingPetPersonalities.forKind(PetKind.PACK))
    }

    @Test
    fun `living pet settings card renders toggles frequency chips and interactive test buttons`() {
        var latest = PetSettings()
        PetEventManager.init(context)
        composeRule.setContent {
            AntiGemPetTheme {
                var state by remember { mutableStateOf(latest) }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    LivingPetSettingsCard(
                        settings = state,
                        expanded = true,
                        onToggleExpand = {},
                        onUpdate = { fn ->
                            state = fn(state)
                            latest = state
                            PetPreferences.updateSettings(state)
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("section_living_pet").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_test_pee").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_test_poop").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_test_habit").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_test_treat").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("chip_living_freq_often").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(LivingFrequency.OFTEN, latest.companion.living.bathroomFrequency)

        composeRule.onNodeWithTag("chip_living_fade_0").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, latest.companion.living.autoCleanSec)

        composeRule.onNodeWithTag("switch_living_enabled").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(latest.companion.living.enabled)
        composeRule.onNodeWithText("Off").assertExists()
    }
}
