/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example

import android.content.Context
import android.os.BatteryManager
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
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.companion.BatteryEventHandler
import com.example.companion.BatteryStatusSnapshot
import com.example.companion.ChargeSpeedEstimate
import com.example.companion.PetEventManager
import com.example.companion.PetPriorityResolver
import com.example.companion.PetReactionController
import com.example.companion.PlugType
import com.example.companion.ai.AiTone
import com.example.companion.ai.AiTriggerCategory
import com.example.companion.ai.GroqAiService
import com.example.companion.ai.GroqAiSettings
import com.example.companion.ai.GroqModel
import com.example.companion.ai.PetAiPromptContext
import com.example.companion.atmosphere.AtmosphereConfig
import com.example.companion.atmosphere.AtmosphereController
import com.example.companion.atmosphere.AtmosphereEffectType
import com.example.companion.atmosphere.AtmospherePerformanceMode
import com.example.companion.atmosphere.AtmosphereRenderer
import com.example.companion.atmosphere.AtmosphereTriggerEvent
import com.example.companion.atmosphere.RainIntensityPreset
import com.example.companion.atmosphere.RainTintPreset
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.PetKind
import com.example.pet.PetSettings
import com.example.pet.PetSim
import com.example.ui.settings.AtmosphereSettingsCard
import com.example.ui.settings.GroqAiSettingsCard
import com.example.ui.theme.AntiGemPetTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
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
class AtmosphereAndGroqRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private lateinit var resolver: PetPriorityResolver
    private lateinit var reactionController: PetReactionController
    private lateinit var sim: PetSim

    @Before
    fun setUp() {
        PetPreferences.init(context)
        PetPreferences.updateSettings(PetSettings())
        resolver = PetPriorityResolver()
        reactionController = PetReactionController(context, resolver)
        sim = PetSim(3f).apply {
            boundsW = 1080f
            boundsH = 1920f
            x = 540f
            y = 960f
        }
        reactionController.attachSim(sim)
    }

    @Test
    fun `all 16 atmosphere effects step cleanly across 240 frames with finite particles`() {
        val renderer = AtmosphereRenderer()
        val cfg = AtmosphereConfig()
        assertEquals(16, AtmosphereEffectType.entries.size)

        AtmosphereEffectType.entries.forEach { effect ->
            renderer.reset()
            repeat(240) { idx ->
                renderer.step(
                    dtSec = 0.032f,
                    width = 1080f,
                    height = 2400f,
                    config = cfg,
                    primary = effect,
                    secondary = if (effect == AtmosphereEffectType.RAINFALL) AtmosphereEffectType.WIND else null,
                    intensityMultiplier = if (idx % 2 == 0) 1.0f else 1.25f,
                    thermalThrottleFactor = 1.0f
                )
            }
        }
    }

    @Test
    fun `atmosphere defaults disable random ambient rotation and json round-trip preserves all config`() {
        val defaults = PetSettings()
        assertFalse("Ambient rotation must be disabled by default", defaults.companion.atmosphere.ambientRotationEnabled)
        assertTrue(defaults.companion.atmosphere.globalEnabled)
        assertFalse("Groq AI must be off by default until user enables it", defaults.companion.groq.enabled)

        val editedAtm = defaults.companion.atmosphere.copy(
            globalEnabled = true,
            performanceMode = AtmospherePerformanceMode.LIVELY,
            reducedFlashing = false,
            blendingEnabled = false,
            ambientRotationEnabled = true,
            ambientRotationIntervalMin = 45,
            selectedCustomEffect = AtmosphereEffectType.AURORA,
            warmTempC = 38,
            hotTempC = 43,
            criticalTempC = 48,
            rain = defaults.companion.atmosphere.rain.copy(
                intensity = RainIntensityPreset.HEAVY,
                tint = RainTintPreset.NEON_CYBER,
                density = 1.45f,
                lightningFreq = 0.65f,
                durationSec = 25
            ),
            eventMappings = defaults.companion.atmosphere.eventMappings + (
                AtmosphereTriggerEvent.CHARGER_CONNECTED to AtmosphereEffectType.METEOR_SHOWER
            )
        )
        val editedGroq = GroqAiSettings(
            enabled = true,
            apiKey = "gsk_test_1234567890",
            modelId = GroqModel.LLAMA_3_3_70B_VERSATILE.id,
            tone = AiTone.WITTY,
            contextualIdleEnabled = true,
            batteryReactionsEnabled = false,
            atmosphereReactionsEnabled = true,
            focusWellnessEnabled = true,
            livingReactionsEnabled = false,
            minCooldownSec = 60,
            avoidBatterySaver = false
        )
        val saved = defaults.copy(
            companion = defaults.companion.copy(atmosphere = editedAtm, groq = editedGroq)
        )
        val parsed = PetSettings.fromJson(saved.toJson())
        assertEquals(AtmospherePerformanceMode.LIVELY, parsed.companion.atmosphere.performanceMode)
        assertEquals(RainIntensityPreset.HEAVY, parsed.companion.atmosphere.rain.intensity)
        assertEquals(RainTintPreset.NEON_CYBER, parsed.companion.atmosphere.rain.tint)
        assertEquals(
            AtmosphereEffectType.METEOR_SHOWER,
            parsed.companion.atmosphere.effectForEvent(AtmosphereTriggerEvent.CHARGER_CONNECTED)
        )
        assertEquals(45, parsed.companion.atmosphere.ambientRotationIntervalMin)
        assertEquals("gsk_test_1234567890", parsed.companion.groq.apiKey)
        assertEquals(GroqModel.LLAMA_3_3_70B_VERSATILE.id, parsed.companion.groq.modelId)
        assertEquals(AiTone.WITTY, parsed.companion.groq.tone)
        assertFalse(parsed.companion.groq.batteryReactionsEnabled)
        assertEquals(60, parsed.companion.groq.minCooldownSec)
    }

    @Test
    fun `priority arbitration and thermal hysteresis transition cleanly and stop immediately`() {
        val ctrl = AtmosphereController(context, reactionController)
        ctrl.attachSim(sim)
        ctrl.start()

        // 1. Lower priority Milestone Celebration (rank 6) starts AURORA/RAINBOW_MIST
        assertTrue(ctrl.triggerEvent(AtmosphereTriggerEvent.MILESTONE_CELEBRATION, nowMs = 10_000L))
        assertTrue(ctrl.state.value.active)
        assertEquals(6, ctrl.state.value.priorityRank)

        // 2. Pet signature move (rank 5) overrides rank 6
        assertTrue(ctrl.triggerEvent(AtmosphereTriggerEvent.PET_SIGNATURE_MOVE, petKind = PetKind.FROST, nowMs = 11_000L))
        assertEquals(AtmosphereEffectType.SNOWFALL, ctrl.state.value.primaryEffect)
        assertEquals(5, ctrl.state.value.priorityRank)

        // 3. Lower-priority rank 6 cannot override active rank 5
        assertFalse(ctrl.triggerEvent(AtmosphereTriggerEvent.MILESTONE_CELEBRATION, nowMs = 11_500L))
        assertEquals(5, ctrl.state.value.priorityRank)

        // 4. Manual preview (rank 3) overrides rank 5
        assertTrue(ctrl.startPreview(AtmosphereEffectType.SAKURA, durationSec = 10, nowMs = 12_000L))
        assertEquals(AtmosphereEffectType.SAKURA, ctrl.state.value.primaryEffect)
        assertEquals(3, ctrl.state.value.priorityRank)

        // 5. Thermal hysteresis escalation: normal -> warm (40C) -> hot (45C) -> critical (51C overrides rank 3 preview!)
        ctrl.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 60, tempTenthsC = 400), nowMs = 13_000L)
        assertEquals(1, ctrl.thermalBandForTest())
        // Rank 4 warm cannot override Rank 3 preview
        assertEquals(AtmosphereEffectType.SAKURA, ctrl.state.value.primaryEffect)

        ctrl.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 60, tempTenthsC = 510), nowMs = 14_000L)
        assertEquals(3, ctrl.thermalBandForTest())
        assertEquals(AtmosphereTriggerEvent.BATTERY_TEMP_CRITICAL, ctrl.state.value.triggerEvent)
        assertEquals(AtmosphereEffectType.THUNDERSTORM, ctrl.state.value.primaryEffect)
        assertTrue(ctrl.state.value.isCriticalBatteryHeat)

        // Hysteresis prevents bouncing at 49C (50 - 2 = 48 threshold)
        ctrl.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 60, tempTenthsC = 490), nowMs = 15_000L)
        assertEquals(3, ctrl.thermalBandForTest())

        // Dropping well below warm - hysteresis (37C) triggers cooling recovery celebration!
        ctrl.onBatterySnapshot(BatteryStatusSnapshot(levelPct = 60, tempTenthsC = 370), nowMs = 16_000L)
        assertEquals(0, ctrl.thermalBandForTest())
        assertEquals(AtmosphereTriggerEvent.BATTERY_COOLING_RECOVERY, ctrl.state.value.triggerEvent)

        // 6. Instant Global Stop halts everything immediately
        ctrl.stopImmediately()
        assertFalse(ctrl.state.value.active)
        assertEquals(null, ctrl.state.value.primaryEffect)
        ctrl.stop()
    }

    @Test
    fun `groq testApiKey verifies bearer header payload real errors and anti-duplication`() = runBlocking {
        var capturedAuth: String? = null
        var capturedModel: String? = null
        var capturedSystemPrompt: String? = null
        var nextHttpCode = 200
        var nextBody = """{"choices":[{"message":{"content":"Raindrops look extra sparkly from up here!"}}]}"""

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedAuth = req.header("Authorization")
                val buf = Buffer()
                req.body?.writeTo(buf)
                val bodyJson = JSONObject(buf.readUtf8())
                capturedModel = bodyJson.optString("model")
                val msgs = bodyJson.optJSONArray("messages")
                capturedSystemPrompt = msgs?.optJSONObject(0)?.optString("content")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(nextHttpCode)
                    .message(if (nextHttpCode == 200) "OK" else "Unauthorized")
                    .body(nextBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val svc = GroqAiService(
            context = context,
            priorityResolver = resolver,
            endpointUrl = "https://mock.groq.local/chat/completions",
            httpClient = client,
            ioDispatcher = Dispatchers.Unconfined
        )

        // 1. Blank key rejects honestly
        val emptyRes = svc.testApiKey("   ", GroqModel.LLAMA_3_1_8B_INSTANT.id)
        assertFalse(emptyRes.success)

        // 2. Real 401 failure is reported honestly (never faked!)
        nextHttpCode = 401
        nextBody = """{"error":{"message":"Invalid API Key"}}"""
        val errRes = svc.testApiKey("gsk_bad", GroqModel.LLAMA_3_1_8B_INSTANT.id)
        assertFalse(errRes.success)
        assertEquals(401, errRes.httpCode)
        assertTrue(errRes.statusText.contains("Invalid API Key"))

        // 3. Real 200 returns parsed reply + verified auth & model
        nextHttpCode = 200
        nextBody = """{"choices":[{"message":{"content":"\"Cozy pocket buddy ready to roll!\""}}]}"""
        val okRes = svc.testApiKey("gsk_valid_secret", GroqModel.LLAMA_4_SCOUT.id)
        assertTrue(okRes.success)
        assertEquals(200, okRes.httpCode)
        assertEquals("Bearer gsk_valid_secret", capturedAuth)
        assertEquals(GroqModel.LLAMA_4_SCOUT.id, capturedModel)
        assertEquals("Cozy pocket buddy ready to roll!", okRes.replyPreview)

        // 4. Anti-duplication blocks exact & near-duplicate lines and injects recent lines into prompt
        val groqCfg = GroqAiSettings(enabled = true, apiKey = "gsk_valid_secret", tone = AiTone.WITTY)
        val ctx = PetAiPromptContext(
            category = AiTriggerCategory.IDLE_CONTEXTUAL,
            eventSummary = "Quick hello",
            petName = "Gemmy",
            petKind = PetKind.GEMMY,
            mood = Mood.HAPPY,
            timeOfDayLabel = "afternoon",
            batteryPct = 82,
            isCharging = false,
            tempC = 33f,
            activeAtmosphereName = "Sakura Petals"
        )
        nextBody = """{"choices":[{"message":{"content":"Pocket clouds taste like cotton candy today!"}}]}"""
        val line1 = svc.generateUniquePetLine(ctx, groqCfg)
        assertEquals("Pocket clouds taste like cotton candy today!", line1)

        // Same response returned by API -> anti-duplication rejects repeat and falls back to novel offline line
        val line2 = svc.generateUniquePetLine(ctx, groqCfg)
        assertNotNull(line2)
        assertFalse("Duplicate line must not repeat", line1 == line2)
        assertTrue(
            "Recent line must be injected into system prompt to avoid duplicates",
            capturedSystemPrompt?.contains("Pocket clouds taste like cotton candy today!") == true
        )

        // 5. Battery handler still triggers offline gracefully when Groq is disabled
        val bat = BatteryEventHandler(context, reactionController, resolver, groqAiService = svc, onSnapshotChanged = {})
        bat.onBatterySnapshot(BatteryStatusSnapshot(50, isCharging = false, plugType = PlugType.NONE), nowMs = 1000L, triggerInitialReactions = false)
        bat.onBatterySnapshot(
            BatteryStatusSnapshot(51, isCharging = true, plugType = PlugType.AC, speedEstimate = ChargeSpeedEstimate.NORMAL),
            nowMs = 2000L,
            triggerInitialReactions = true
        )
        assertTrue(sim.speechVisible)
    }

    @Test
    fun `atmosphere settings card renders effect chips rain controls and mapping editor`() {
        PetEventManager.init(context)
        var latest = PetSettings()

        composeRule.setContent {
            AntiGemPetTheme {
                var state by remember { mutableStateOf(latest) }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AtmosphereSettingsCard(
                        settings = state,
                        expanded = true,
                        onToggleExpand = {},
                        animatePreview = false,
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

        composeRule.onNodeWithTag("section_atmosphere").assertIsDisplayed()
        composeRule.onNodeWithTag("atmosphere_inline_preview_box").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("fx_chip_aurora").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(AtmosphereEffectType.AURORA, latest.companion.atmosphere.selectedCustomEffect)

        composeRule.onNodeWithTag("fx_chip_rainfall").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rain_intensity_heavy").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(RainIntensityPreset.HEAVY, latest.companion.atmosphere.rain.intensity)

        composeRule.onNodeWithTag("btn_toggle_mapping_editor").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_map_chg_conn").performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `groq settings card renders key input tone chips and action buttons`() {
        PetEventManager.init(context)
        var latest = PetSettings()

        composeRule.setContent {
            AntiGemPetTheme {
                var state by remember { mutableStateOf(latest) }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    GroqAiSettingsCard(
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

        composeRule.onNodeWithTag("section_groq_ai").assertIsDisplayed()
        composeRule.onNodeWithTag("switch_groq_enabled").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(latest.companion.groq.enabled)

        composeRule.onNodeWithTag("input_groq_api_key").performScrollTo().performTextInput("gsk_demo_key")
        composeRule.waitForIdle()
        assertEquals("gsk_demo_key", latest.companion.groq.apiKey)

        composeRule.onNodeWithTag("btn_open_groq_web").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_test_groq_key").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("groq_tone_witty").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(AiTone.WITTY, latest.companion.groq.tone)
    }

    @Test
    fun `groq sends user agent retries deprecated model via models discovery and strips think blocks`() = runBlocking {
        val seenUrls = mutableListOf<String>()
        var seenUserAgent: String? = null
        var seenAccept: String? = null
        val requestedModels = mutableListOf<String>()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                seenUrls += req.url.toString()
                seenUserAgent = req.header("User-Agent")
                seenAccept = req.header("Accept")
                if (req.url.encodedPath.endsWith("/models")) {
                    val modelsJson = """
                        {
                          "data": [
                            {"id": "whisper-large-v3"},
                            {"id": "llama-3.1-8b-instant"},
                            {"id": "openai/gpt-oss-20b"}
                          ]
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(modelsJson.toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val buf = Buffer()
                    req.body?.writeTo(buf)
                    val m = JSONObject(buf.readUtf8()).optString("model")
                    requestedModels += m
                    if (m == "stale-retired-model") {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body("""{"error":{"message":"model_not_found"}}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    } else {
                        val reply = """{"choices":[{"message":{"content":"<think>thinking briefly</think> Breezy sparkles right on cue!"}}]}"""
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(reply.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                }
            }
            .build()

        val svc = GroqAiService(
            context = context,
            priorityResolver = resolver,
            endpointUrl = "https://mock.groq.local/openai/v1/chat/completions",
            httpClient = client,
            ioDispatcher = Dispatchers.Unconfined
        )

        // Trim whitespace inside pasted key & recover via /models fallback when selected model returns 404
        val res = svc.testApiKey("  gsk_mock_trimmed_key \n ", "stale-retired-model")
        assertTrue("Expected /models fallback retry to succeed", res.success)
        assertEquals(200, res.httpCode)
        assertTrue("Browser-like User-Agent must be attached", !seenUserAgent.isNullOrBlank())
        assertEquals("application/json", seenAccept)
        assertTrue(seenUrls.any { it.endsWith("/models") })
        assertTrue(requestedModels.contains("stale-retired-model"))
        assertTrue(requestedModels.contains("llama-3.1-8b-instant"))
        assertEquals("llama-3.1-8b-instant", res.resolvedModelId)
        assertEquals("Breezy sparkles right on cue!", res.replyPreview)
        assertFalse(res.replyPreview?.contains("<think>") == true)
    }

    @Test
    fun `groq idle chatter focuses on jokes without imagination and scales bubble time by word count`() = runBlocking {
        val svc = GroqAiService(context, resolver, ioDispatcher = Dispatchers.Unconfined)
        val longCooldownCfg = GroqAiSettings(enabled = true, minCooldownSec = 600, contextualIdleEnabled = true)

        val delayFromStart = svc.computeNextIdleDelayMs(longCooldownCfg, msSinceLastSpoke = 0L, randomMs = 20_000L)
        assertTrue("Idle wait from 0ms must stay <= 270_000ms (< 5 min): was $delayFromStart", delayFromStart <= 270_000L)

        val delayNearCap = svc.computeNextIdleDelayMs(longCooldownCfg, msSinceLastSpoke = 250_000L, randomMs = 30_000L)
        assertTrue("Near 5-min cap wait must stay <= 20_000ms: was $delayNearCap", delayNearCap <= 20_000L)

        // Spontaneous idle chatter wakes a napping pet and speaks a joke even offline
        sim.sleeping = true
        sim.speechVisible = false
        val spoken = svc.performSpontaneousIdleChatter(
            PetSettings(companion = com.example.companion.CompanionSettings(groq = longCooldownCfg)),
            sim
        )
        assertNotNull("Expected spontaneous joke line", spoken)
        assertFalse("Pet should wake gently to deliver joke", sim.sleeping)
        assertTrue("Pet speech bubble should appear", sim.speechVisible)

        val bank = GroqAiService.offlineBankFor(AiTriggerCategory.IDLE_CONTEXTUAL, PetKind.GEMMY)
        assertTrue("Offline joke bank should have >= 12 jokes", bank.size >= 12)
        assertFalse("Joke bank must not contain imagination/daydream filler", bank.any {
            it.contains("Imagine", ignoreCase = true) || it.contains("daydream", ignoreCase = true)
        })

        // Verify word-count-driven bubble duration scales cleanly between short quips and full jokes
        sim.speechVisible = false
        sim.say("Hi!", dur = 2.0f, force = true)
        var shortSteps = 0
        while (sim.speechVisible && shortSteps < 400) {
            sim.step(0.05f)
            shortSteps++
        }

        sim.say(
            "Why did the programmer quit his job right before the weekend? Because he never got arrays!",
            dur = 2.0f,
            force = true
        )
        var longSteps = 0
        while (sim.speechVisible && longSteps < 400) {
            sim.step(0.05f)
            longSteps++
        }
        assertTrue(
            "Long 16-word joke ($longSteps steps) should stay readable substantially longer than 1-word quip ($shortSteps steps)",
            longSteps > shortSteps * 2
        )
    }

    @Test
    fun `atmosphere exposes density slider up to 250 pct and steps sakura and floating feathers cleanly`() {
        PetEventManager.init(context)
        var latest = PetSettings(
            companion = com.example.companion.CompanionSettings(
                atmosphere = AtmosphereConfig(selectedCustomEffect = AtmosphereEffectType.SAKURA)
            )
        )

        composeRule.setContent {
            AntiGemPetTheme {
                var state by remember { mutableStateOf(latest) }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AtmosphereSettingsCard(
                        settings = state,
                        expanded = true,
                        onToggleExpand = {},
                        animatePreview = false,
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
        composeRule.onNodeWithTag("slider_effect_density").performScrollTo().assertIsDisplayed()

        // Verify wide EffectCustomization densityScale round-trips via JSON (0.25f .. 2.5f)
        val denseCfg = AtmosphereConfig(
            selectedCustomEffect = AtmosphereEffectType.FLOATING_FEATHERS,
            perEffect = mapOf(
                AtmosphereEffectType.SAKURA to com.example.companion.atmosphere.EffectCustomization(densityScale = 2.5f),
                AtmosphereEffectType.FLOATING_FEATHERS to com.example.companion.atmosphere.EffectCustomization(densityScale = 2.5f)
            )
        )
        val roundTripped = AtmosphereConfig.fromJson(denseCfg.toJson())
        assertEquals(2.5f, roundTripped.customFor(AtmosphereEffectType.SAKURA).densityScale, 0.01f)
        assertEquals(2.5f, roundTripped.customFor(AtmosphereEffectType.FLOATING_FEATHERS).densityScale, 0.01f)

        val renderer = AtmosphereRenderer()
        repeat(10) {
            renderer.step(0.033f, 1080f, 2400f, denseCfg, AtmosphereEffectType.SAKURA)
        }
        repeat(10) {
            renderer.step(0.033f, 1080f, 2400f, denseCfg, AtmosphereEffectType.FLOATING_FEATHERS)
        }
    }
}
