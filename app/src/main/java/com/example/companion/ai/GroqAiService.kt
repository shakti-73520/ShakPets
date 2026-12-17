/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.companion.BatteryStatusSnapshot
import com.example.companion.EventPriority
import com.example.companion.PetPriorityResolver
import com.example.companion.life.LivingPetPersonalities
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.PetKind
import com.example.pet.PetPower
import com.example.pet.PetSim
import com.example.pet.Trick
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Groq AI Companion client & anti-duplication contextual speech coordinator.
 *
 * Uses the user-supplied Groq API key stored locally on-device. Never fabricates a test pass or
 * network reply: if offline, unconfigured, rate-limited, or Battery Saver is active, falls back
 * gracefully to built-in offline pet speech lines without interrupting animations or utilities.
 */
class GroqAiService(
    private val context: Context,
    private val priorityResolver: PetPriorityResolver,
    private val endpointUrl: String = DEFAULT_ENDPOINT,
    private val httpClient: OkHttpClient = defaultClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var simRef: PetSim? = null
    @Volatile
    private var screenOn = true
    @Volatile
    private var running = false
    @Volatile
    private var lastCallElapsedMs = 0L
    @Volatile
    private var lastSpokeElapsedMs = 0L
    @Volatile
    private var lastBatterySnap: BatteryStatusSnapshot = BatteryStatusSnapshot()
    @Volatile
    private var activeAtmosphereLabel: String? = null

    private var idleJob: Job? = null

    private val historyLock = Any()
    private val recentLines = ArrayDeque<String>(HISTORY_CAPACITY + 2)
    private val recentNormalized = HashSet<String>()

    private val _lastTestResult = MutableStateFlow<GroqTestResult?>(null)
    val lastTestResult: StateFlow<GroqTestResult?> = _lastTestResult.asStateFlow()

    private val _testingKey = MutableStateFlow(false)
    val testingKey: StateFlow<Boolean> = _testingKey.asStateFlow()

    private val _lastGeneratedLine = MutableStateFlow<String?>(null)
    val lastGeneratedLine: StateFlow<String?> = _lastGeneratedLine.asStateFlow()

    internal fun attachSim(sim: PetSim?) {
        simRef = sim
    }

    fun updateBatterySnapshot(snap: BatteryStatusSnapshot) {
        lastBatterySnap = snap
    }

    fun updateActiveAtmosphere(label: String?) {
        activeAtmosphereLabel = label
    }

    fun start() {
        if (running) return
        running = true
        lastSpokeElapsedMs = SystemClock.elapsedRealtime()
        scheduleIdleComments()
    }

    fun stop() {
        running = false
        idleJob?.cancel()
        idleJob = null
    }

    fun onSettingsChanged() {
        if (running) scheduleIdleComments()
    }

    fun onScreenStateChanged(isScreenOn: Boolean) {
        screenOn = isScreenOn
        if (!isScreenOn) {
            idleJob?.cancel()
            idleJob = null
        } else if (running) {
            scheduleIdleComments()
        }
    }

    fun resetHistory() {
        synchronized(historyLock) {
            recentLines.clear()
            recentNormalized.clear()
        }
    }

    internal fun recentHistorySnapshot(): List<String> = synchronized(historyLock) {
        recentLines.toList()
    }

    /**
     * Real HTTPS verification against Groq Chat Completions API.
     * Shows real HTTP code, latency, and error reason—never fakes success.
     */
    fun runTestApiKey(apiKey: String, modelId: String) {
        if (_testingKey.value) return
        scope.launch {
            _testingKey.value = true
            val result = testApiKey(apiKey, modelId)
            _lastTestResult.value = result
            _testingKey.value = false
        }
    }

    suspend fun testApiKey(apiKey: String, modelId: String): GroqTestResult {
        val trimmedKey = apiKey.filterNot { it.isWhitespace() }
        if (trimmedKey.isEmpty()) {
            return GroqTestResult(
                success = false,
                statusText = "Please paste a Groq API key first."
            )
        }
        val cleanModel = modelId.trim().ifEmpty { GroqModel.LLAMA_3_1_8B_INSTANT.id }
        val startMs = SystemClock.elapsedRealtime()
        return withContext(ioDispatcher) {
            runCatching {
                val first = executeTestChat(trimmedKey, cleanModel, startMs)
                if (first.success || first.httpCode in setOf(401, 403)) {
                    return@runCatching first
                }

                // If the selected model was deprecated/invalid (400/404/422) or returned empty output,
                // discover live chat models from GET /models + static fallbacks and retry cleanly.
                if (first.httpCode == 0 || first.httpCode in MODEL_RETRY_CODES || first.httpCode in 200..299) {
                    val discovered = fetchAvailableChatModels(trimmedKey)
                    val candidates = buildCandidateModels(cleanModel, discovered)
                    var lastAttempt = first
                    for (candidate in candidates) {
                        val retry = executeTestChat(trimmedKey, candidate, startMs)
                        if (retry.success) return@runCatching retry
                        lastAttempt = retry
                        if (retry.httpCode in setOf(401, 403)) return@runCatching retry
                    }
                    lastAttempt
                } else {
                    first
                }
            }.getOrElse { ex ->
                val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                GroqTestResult(
                    success = false,
                    latencyMs = latency,
                    statusText = "Network error: ${ex.message ?: ex.javaClass.simpleName}"
                )
            }
        }
    }

    private fun executeTestChat(trimmedKey: String, model: String, startMs: Long): GroqTestResult {
        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 120)
            put("temperature", 0.7)
            put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", "You are a tiny pocket pet. Reply with one cheerful greeting in 4-8 words, plain text.")
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", "Say hi cleanly to test connection.")
                    )
            )
        }
        val req = Request.Builder()
            .url(endpointUrl)
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .addHeader("User-Agent", USER_AGENT)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        return httpClient.newCall(req).execute().use { resp ->
            val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val raw = resp.body?.string().orEmpty()
            if (resp.isSuccessful) {
                val content = parseChoiceContent(raw)
                if (content.isNullOrBlank()) {
                    GroqTestResult(
                        success = false,
                        httpCode = resp.code,
                        latencyMs = latency,
                        statusText = "HTTP ${resp.code}, but reply was empty."
                    )
                } else {
                    val clean = sanitizeSpeechLine(content)
                    GroqTestResult(
                        success = true,
                        httpCode = resp.code,
                        latencyMs = latency,
                        statusText = "Connected ($model · ${latency}ms)",
                        replyPreview = clean,
                        resolvedModelId = model
                    )
                }
            } else {
                val apiMsg = parseErrorMessage(raw) ?: resp.message.ifBlank { "Request rejected" }
                GroqTestResult(
                    success = false,
                    httpCode = resp.code,
                    latencyMs = latency,
                    statusText = "HTTP ${resp.code}: $apiMsg"
                )
            }
        }
    }

    private fun fetchAvailableChatModels(trimmedKey: String): List<String> = runCatching {
        val req = Request.Builder()
            .url(modelsEndpointUrl())
            .addHeader("Authorization", "Bearer $trimmedKey")
            .addHeader("Accept", "application/json")
            .addHeader("User-Agent", USER_AGENT)
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val body = resp.body?.string().orEmpty()
            val data = JSONObject(body).optJSONArray("data") ?: return@use emptyList()
            val ids = ArrayList<String>(data.length())
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                if (id.isNotEmpty() && isSuitableChatModel(id)) {
                    ids += id
                }
            }
            ids
        }
    }.getOrDefault(emptyList())

    private fun modelsEndpointUrl(): String {
        val idx = endpointUrl.indexOf("/chat/completions")
        return if (idx >= 0) endpointUrl.substring(0, idx) + "/models" else DEFAULT_MODELS_ENDPOINT
    }

    private fun buildCandidateModels(failedModel: String, discovered: List<String>): List<String> {
        val ordered = LinkedHashSet<String>()
        for (pref in STATIC_FALLBACK_MODELS) {
            if (discovered.isEmpty() || pref in discovered) {
                ordered += pref
            }
        }
        for (id in discovered) {
            ordered += id
        }
        for (pref in STATIC_FALLBACK_MODELS) {
            ordered += pref
        }
        ordered.remove(failedModel)
        return ordered.take(5)
    }

    /**
     * Requests a fresh non-duplicated short line for a companion event and displays it cleanly in an
     * auto-disappearing bubble when appropriate, never blocking UI or replacing higher-priority alerts.
     */
    fun maybeSpeakContextualReaction(
        category: AiTriggerCategory,
        eventSummary: String,
        fallbackLines: List<String> = emptyList(),
        forceIgnoreCooldown: Boolean = false,
        durationSec: Float = 3.2f,
        bypassMenuCheck: Boolean = false
    ) {
        val settings = PetPreferences.settings.value
        val groq = settings.companion.groq
        if (!groq.enabled || !groq.hasKey || !groq.supportsCategory(category)) return
        if (groq.avoidBatterySaver && settings.power == PetPower.SAVER) return
        if (!settings.speech && !forceIgnoreCooldown) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val cooldownMs = groq.minCooldownSec.coerceIn(20, 600) * 1000L
        if (!forceIgnoreCooldown && nowElapsed - lastCallElapsedMs < cooldownMs) return

        val sim = simRef
        if (sim != null) {
            if (!forceIgnoreCooldown && (sim.sleeping || sim.menuOpen && !bypassMenuCheck)) return
            val ambient = priorityResolver.resolveAmbientState()
            if (!forceIgnoreCooldown && ambient.priority <= EventPriority.CRITICAL_BATTERY) return
        }

        lastCallElapsedMs = nowElapsed
        val ctx = buildContext(category, eventSummary, sim?.mood() ?: Mood.NORMAL)

        scope.launch {
            val line = generateUniquePetLine(ctx, groq, fallbackLines) ?: return@launch
            _lastGeneratedLine.value = line
            val liveSim = simRef ?: return@launch
            if (!liveSim.sleeping && (!liveSim.menuOpen || bypassMenuCheck)) {
                lastSpokeElapsedMs = SystemClock.elapsedRealtime()
                liveSim.say(line, dur = durationSec, force = forceIgnoreCooldown)
            }
        }
    }

    /**
     * Generates a one-shot AI quip for the Settings test/trigger button (even if overlay is currently off),
     * displaying it on the floating pet if attached and saving preview text cleanly in UI state.
     */
    fun triggerManualQuip(onComplete: ((String?) -> Unit)? = null) {
        val settings = PetPreferences.settings.value
        val groq = settings.companion.groq
        val sim = simRef
        val ctx = buildContext(
            category = AiTriggerCategory.IDLE_CONTEXTUAL,
            summary = "User tapped Ask AI Quip for a funny one-liner joke or clever pun",
            mood = sim?.mood() ?: Mood.HAPPY
        )
        scope.launch {
            val line = generateUniquePetLine(
                ctx = ctx,
                groq = groq,
                fallbackLines = offlineBankFor(AiTriggerCategory.IDLE_CONTEXTUAL, settings.kind)
            )
            _lastGeneratedLine.value = line
            if (line != null && simRef != null && !simRef!!.menuOpen) {
                lastSpokeElapsedMs = SystemClock.elapsedRealtime()
                simRef!!.say(line, dur = 2.8f, force = true)
            }
            onComplete?.invoke(line)
        }
    }

    suspend fun generateUniquePetLine(
        ctx: PetAiPromptContext,
        groq: GroqAiSettings,
        fallbackLines: List<String> = emptyList()
    ): String? {
        if (groq.enabled && groq.hasKey) {
            val apiCandidate = callGroqChat(ctx, groq)
            if (apiCandidate != null && recordIfNovel(apiCandidate)) {
                return apiCandidate
            }
        }
        val pool = if (fallbackLines.isNotEmpty()) fallbackLines else offlineBankFor(ctx.category, ctx.petKind)
        val offlinePick = pickNovelOffline(pool)
        if (offlinePick != null) recordIfNovel(offlinePick)
        return offlinePick
    }

    suspend fun directTwoPets(
        primaryName: String,
        buddyName: String,
        timeOfDay: String,
        batteryPct: Int
    ): BuddyAiDirective? {
        val groq = PetPreferences.settings.value.companion.groq
        if (!groq.enabled || !groq.hasKey || !groq.buddyDirectorEnabled) return null
        if (groq.avoidBatterySaver && PetPreferences.settings.value.power == com.example.pet.PetPower.SAVER) return null

        val key = groq.apiKey.filterNot { it.isWhitespace() }
        if (key.isEmpty()) return null
        val model = groq.modelId.trim().ifBlank { GroqModel.LLAMA_3_1_8B_INSTANT.id }

        val sysPrompt = "You direct two cute floating pocket pets ($primaryName and $buddyName) on an Android screen. " +
            "Tone: ${groq.tone.styleHint} " +
            "Pick ONE fun activity from: TALK, PLAY_FOOTBALL, PLAY_CATCH, PLAY_YARN, RACE, DANCE, PLAY_FIGHT, LOVE_HIGH_FIVE, CLIMB_TOGETHER, SHARE_TREAT. " +
            "Reply ONLY with valid JSON: {\"action\":\"...\",\"p\":\"short line <=9 words\",\"b\":\"short reply <=9 words\"}."
        val userPrompt = "Time: $timeOfDay, battery: ${if (batteryPct in 0..100) "$batteryPct%" else "unknown"}. Choose what both pets should do next!"

        val raw = withContext(ioDispatcher) {
            runCatching { executeChatRequest(key, model, sysPrompt, userPrompt).first }.getOrNull()
        } ?: return null

        return parseBuddyDirective(raw)
    }

    private fun parseBuddyDirective(raw: String): BuddyAiDirective? = runCatching {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = JSONObject(cleaned.substring(start, end + 1))
        val actStr = obj.optString("action", "TALK").uppercase().trim()
        val action = when (actStr) {
            "PLAY_FOOTBALL", "FOOTBALL" -> com.example.companion.buddy.BuddyInteractionType.PLAYING_FOOTBALL
            "PLAY_CATCH", "CATCH" -> com.example.companion.buddy.BuddyInteractionType.PLAYING_CATCH
            "PLAY_YARN", "YARN" -> com.example.companion.buddy.BuddyInteractionType.PLAYING_YARN
            "RACE" -> com.example.companion.buddy.BuddyInteractionType.RACING
            "DANCE", "DANCE_TOGETHER" -> com.example.companion.buddy.BuddyInteractionType.DANCING_TOGETHER
            "PLAY_FIGHT", "FIGHT" -> com.example.companion.buddy.BuddyInteractionType.PLAY_FIGHTING
            "LOVE_HIGH_FIVE", "LOVE" -> com.example.companion.buddy.BuddyInteractionType.LOVING_HIGH_FIVE
            "CLIMB_TOGETHER", "CLIMB" -> com.example.companion.buddy.BuddyInteractionType.WALKING_CLIMBING_TOGETHER
            "SHARE_TREAT", "TREAT" -> com.example.companion.buddy.BuddyInteractionType.SHARING_TREAT
            else -> com.example.companion.buddy.BuddyInteractionType.TALKING
        }
        val pLine = obj.optString("p", "").trim().take(64).ifBlank { null }
        val bLine = obj.optString("b", "").trim().take(64).ifBlank { null }
        BuddyAiDirective(action = action, primaryLine = pLine, buddyLine = bLine)
    }.getOrNull()

    private suspend fun callGroqChat(ctx: PetAiPromptContext, groq: GroqAiSettings): String? {
        val key = groq.apiKey.filterNot { it.isWhitespace() }
        if (key.isEmpty()) return null
        val recent = recentHistorySnapshot().takeLast(8)
        val selectedModel = groq.modelId.trim().ifBlank { GroqModel.LLAMA_3_1_8B_INSTANT.id }
        return withContext(ioDispatcher) {
            runCatching {
                val sysPrompt = buildSystemPrompt(ctx, groq, recent)
                val userPrompt = buildUserPrompt(ctx)
                val first = executeChatRequest(key, selectedModel, sysPrompt, userPrompt)
                if (first.first != null) return@runCatching first.first
                if (first.second in setOf(401, 403)) return@runCatching null

                if (first.second in MODEL_RETRY_CODES || first.second in 200..299) {
                    val discovered = fetchAvailableChatModels(key)
                    val candidates = buildCandidateModels(selectedModel, discovered)
                    for (candidate in candidates.take(3)) {
                        val retry = executeChatRequest(key, candidate, sysPrompt, userPrompt)
                        if (retry.first != null) return@runCatching retry.first
                        if (retry.second in setOf(401, 403)) return@runCatching null
                    }
                }
                null
            }.getOrNull()
        }
    }

    private fun executeChatRequest(
        key: String,
        model: String,
        sysPrompt: String,
        userPrompt: String
    ): Pair<String?, Int> {
        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 512)
            put("temperature", 0.94)
            put("top_p", 0.92)
            put("presence_penalty", 0.65)
            put("frequency_penalty", 0.55)
            if (model.contains("qwen3", ignoreCase = true)) {
                put("reasoning_effort", "none")
            } else if (model.contains("gpt-oss", ignoreCase = true)) {
                put("reasoning_effort", "low")
            }
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", sysPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt))
            )
        }
        val req = Request.Builder()
            .url(endpointUrl)
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .addHeader("User-Agent", USER_AGENT)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null to resp.code
            val raw = resp.body?.string().orEmpty()
            val text = parseChoiceContent(raw) ?: return@use null to resp.code
            val cleaned = sanitizeSpeechLine(text).takeIf { it.isNotBlank() }
            cleaned to resp.code
        }
    }

    internal fun buildSystemPrompt(
        ctx: PetAiPromptContext,
        groq: GroqAiSettings,
        recent: List<String>
    ): String {
        val avoidBlock = if (recent.isNotEmpty()) {
            " Never repeat, rephrase, or start similarly to these recent lines: " +
                recent.joinToString(" | ") { "\"$it\"" } + "."
        } else ""
        val roleDirective = if (ctx.category == AiTriggerCategory.IDLE_CONTEXTUAL) {
            "Tell ONE sharp, funny joke, clever pun, riddle, or comedy one-liner (setup + punchline welcome) in 6-26 words (under 170 chars). " +
                "No imaginative daydreams, no filler small-talk, no hashtags, no quotes, plain text only."
        } else {
            "Reply with ONE witty, punchy humorous line (or quick joke fitting the event) in <= 20 words (under 140 chars), plain text only, no hashtags, no quotes."
        }
        return "You are ${ctx.petName}, a witty tiny pocket comedian pet (${ctx.petKind.tag}). " +
            "Tone: ${groq.tone.styleHint} " +
            roleDirective +
            avoidBlock
    }

    internal fun buildUserPrompt(ctx: PetAiPromptContext): String {
        val parts = ArrayList<String>(6)
        parts += "Category: ${ctx.category.label}"
        parts += "Event: ${ctx.eventSummary}"
        parts += "Time: ${ctx.timeOfDayLabel}"
        parts += "Mood: ${ctx.mood.name.lowercase()}"
        if (ctx.batteryPct in 0..100) {
            val chg = if (ctx.isCharging) "charging" else "on battery"
            parts += "Battery: ${ctx.batteryPct}% ($chg, ${ctx.tempC.toInt()}C)"
        }
        ctx.activeAtmosphereName?.takeIf { it.isNotBlank() }?.let {
            parts += "Atmosphere: $it"
        }
        return parts.joinToString(". ")
    }

    internal fun computeNextIdleDelayMs(
        groq: GroqAiSettings,
        msSinceLastSpoke: Long,
        randomMs: Long = Random.nextLong(12_000L, 42_000L)
    ): Long {
        val floor = maxOf(groq.minCooldownSec.coerceIn(20, 600) * 1000L, 55_000L)
        val wanted = floor + randomMs.coerceAtLeast(0L)
        val elapsed = msSinceLastSpoke.coerceAtLeast(0L)
        val minRemaining = if (elapsed >= MAX_SILENCE_MS - 10_000L) 5_000L else 12_000L
        val maxUntilLimit = (MAX_SILENCE_MS - elapsed).coerceAtLeast(minRemaining)
        return minOf(wanted, maxUntilLimit)
    }

    private fun scheduleIdleComments() {
        idleJob?.cancel()
        val settings = PetPreferences.settings.value
        val groq = settings.companion.groq
        if (!running || !screenOn || !groq.enabled || !groq.contextualIdleEnabled) return

        idleJob = scope.launch {
            while (isActive && running) {
                val loopCfg = PetPreferences.settings.value.companion.groq
                val sinceSpoke = (SystemClock.elapsedRealtime() - lastSpokeElapsedMs).coerceAtLeast(0L)
                val waitMs = computeNextIdleDelayMs(loopCfg, sinceSpoke)
                delay(waitMs)
                val cur = PetPreferences.settings.value
                val g = cur.companion.groq
                if (!running || !screenOn || !g.enabled || !g.contextualIdleEnabled) continue
                if (g.avoidBatterySaver && cur.power == PetPower.SAVER) continue
                if (isQuietHoursOrSnoozed(cur.companion)) continue
                val sim = simRef ?: continue
                if (sim.held || sim.menuOpen || sim.speechVisible || sim.musicDancing ||
                    sim.trick == Trick.BATHROOM_PEE || sim.trick == Trick.BATHROOM_POOP
                ) continue
                val ambient = priorityResolver.resolveAmbientState()
                if (ambient.priority <= EventPriority.CRITICAL_BATTERY) continue

                performSpontaneousIdleChatter(cur, sim)
            }
        }
    }

    internal suspend fun performSpontaneousIdleChatter(cur: com.example.pet.PetSettings, sim: PetSim): String? {
        val g = cur.companion.groq
        val promptVariant = listOf(
            "Tell a genuinely funny short joke with a crisp setup and punchline",
            "Drop a clever pun or wordplay one-liner guaranteed to get a grin",
            "Share a witty short riddle with its hilarious answer in one line",
            "Tell a funny tech, coding, coffee, or phone-life joke in plain text",
            "Deliver a punchy deadpan comedy one-liner right on screen"
        ).random()
        if (sim.sleeping && !sim.held && !sim.menuOpen && !sim.musicDancing) {
            sim.wakeForCompanion()
        }
        val ctx = buildContext(AiTriggerCategory.IDLE_CONTEXTUAL, promptVariant, sim.mood())
        val line = generateUniquePetLine(
            ctx = ctx,
            groq = g,
            fallbackLines = offlineBankFor(AiTriggerCategory.IDLE_CONTEXTUAL, cur.kind)
        ) ?: return null

        val nowElapsed = SystemClock.elapsedRealtime()
        lastSpokeElapsedMs = nowElapsed
        lastCallElapsedMs = nowElapsed
        _lastGeneratedLine.value = line
        if (!sim.menuOpen && !sim.held) {
            sim.say(line, dur = 2.6f, force = false)
        }
        return line
    }

    private fun buildContext(category: AiTriggerCategory, summary: String, mood: Mood): PetAiPromptContext {
        val s = PetPreferences.settings.value
        val snap = lastBatterySnap
        return PetAiPromptContext(
            category = category,
            eventSummary = summary,
            petName = s.displayName(),
            petKind = s.kind,
            mood = mood,
            timeOfDayLabel = timeOfDayLabel(),
            batteryPct = snap.levelPct,
            isCharging = snap.isCharging,
            tempC = snap.tempC,
            activeAtmosphereName = activeAtmosphereLabel
        )
    }

    internal fun recordIfNovel(raw: String): Boolean {
        val clean = sanitizeSpeechLine(raw)
        if (clean.isEmpty()) return false
        val norm = normalizeLine(clean)
        synchronized(historyLock) {
            if (norm in recentNormalized) return false
            // Also block near-duplicate prefix matches (>80% same first 28 chars)
            val prefix = norm.take(28)
            if (prefix.length >= 14 && recentNormalized.any { it.startsWith(prefix) }) {
                return false
            }
            if (recentLines.size >= HISTORY_CAPACITY) {
                val dropped = recentLines.removeFirst()
                recentNormalized.remove(normalizeLine(dropped))
            }
            recentLines.addLast(clean)
            recentNormalized.add(norm)
            return true
        }
    }

    private fun pickNovelOffline(pool: List<String>): String? {
        if (pool.isEmpty()) return null
        val recentSet = synchronized(historyLock) { recentNormalized.toSet() }
        val fresh = pool.filter { normalizeLine(it) !in recentSet }
        return if (fresh.isNotEmpty()) fresh.random() else pool.random()
    }

    private fun isQuietHoursOrSnoozed(c: com.example.companion.CompanionSettings): Boolean {
        if (PetPreferences.snoozeUntilMs.value > System.currentTimeMillis()) return true
        if (!c.quietHoursEnabled) return false
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val start = c.quietStartHour
        val end = c.quietEndHour
        return if (start == end) true
        else if (start < end) hr in start until end
        else hr >= start || hr < end
    }

    private fun timeOfDayLabel(): String {
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hr) {
            in 5..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..20 -> "evening"
            else -> "late night"
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
        const val DEFAULT_MODELS_ENDPOINT = "https://api.groq.com/openai/v1/models"
        internal const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 AntiGemPet/1.0"
        internal const val MAX_SILENCE_MS = 270_000L // Never stay quiet past 4m30s (< 5m)
        private const val HISTORY_CAPACITY = 24
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val MODEL_RETRY_CODES = setOf(400, 404, 422)
        private val THINK_BLOCK_REGEX = Regex("(?is)<think>.*?</think>")
        private val UNCLOSED_THINK_REGEX = Regex("(?is)<think>.*$")
        private val STATIC_FALLBACK_MODELS = listOf(
            "llama-3.1-8b-instant",
            "llama-3.3-70b-versatile",
            "openai/gpt-oss-20b",
            "meta-llama/llama-4-scout-17b-16e-instruct",
            "qwen/qwen3-32b"
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(14, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        internal fun isSuitableChatModel(id: String): Boolean {
            val lo = id.lowercase()
            return !lo.contains("whisper") &&
                !lo.contains("tts") &&
                !lo.contains("guard") &&
                !lo.contains("safeguard") &&
                !lo.contains("orpheus") &&
                !lo.contains("playai") &&
                !lo.contains("embed")
        }

        internal fun sanitizeSpeechLine(text: String): String {
            var s = THINK_BLOCK_REGEX.replace(text, " ")
            s = UNCLOSED_THINK_REGEX.replace(s, " ")
            s = s.trim()
                .replace('\n', ' ')
                .replace('\r', ' ')
                .replace(Regex("\\s+"), " ")
            if ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) {
                if (s.length >= 2) s = s.substring(1, s.length - 1).trim()
            }
            if (s.length > 175) {
                val cut = s.lastIndexOf(' ', 170).takeIf { it > 60 } ?: 170
                s = s.substring(0, cut).trimEnd(',', ';', ':', ' ') + "…"
            }
            if (looksLikeMetaReasoning(s)) return ""
            return s
        }

        private fun looksLikeMetaReasoning(s: String): Boolean {
            val low = s.lowercase()
            return low.startsWith("we need to ") ||
                low.startsWith("i need to ") ||
                low.startsWith("let's think") ||
                low.startsWith("okay, let's") ||
                low.startsWith("the user ") ||
                low.contains("<=140 chars") ||
                low.contains("under 140 chars") ||
                low.contains("under 20 words") ||
                low.contains("plain text only, no hashtags")
        }

        internal fun normalizeLine(text: String): String =
            text.lowercase().replace(Regex("[^a-z0-9]"), "")

        internal fun parseChoiceContent(jsonBody: String): String? = runCatching {
            val root = JSONObject(jsonBody)
            val choices = root.optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null
            val msg = choices.getJSONObject(0).optJSONObject("message") ?: return null
            val rawObj = msg.opt("content")
            val textFromContent = when (rawObj) {
                is String -> rawObj
                is JSONArray -> buildString {
                    for (i in 0 until rawObj.length()) {
                        val part = rawObj.optJSONObject(i) ?: continue
                        val partText = part.optString("text", "")
                        if (partText.isNotBlank()) {
                            if (isNotEmpty()) append(' ')
                            append(partText)
                        }
                    }
                }
                else -> msg.optString("content", "")
            }
            val cleaned = THINK_BLOCK_REGEX.replace(textFromContent, " ")
                .let { UNCLOSED_THINK_REGEX.replace(it, " ") }
                .trim()
            cleaned.takeIf { it.isNotBlank() }
        }.getOrNull()

        internal fun parseErrorMessage(jsonBody: String): String? = runCatching {
            JSONObject(jsonBody).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
        }.getOrNull()

        internal fun offlineBankFor(cat: AiTriggerCategory, kind: PetKind): List<String> = when (cat) {
            AiTriggerCategory.IDLE_CONTEXTUAL -> listOf(
                "Why did the programmer quit his job? Because he didn't get arrays!",
                "What do screens eat for a midnight snack? Crisp micro-chips!",
                "My phone battery and my attention span share one hobby: dropping fast!",
                "Why don't skeletons ever fight? They simply don't have the guts!",
                "I tried catching fog yesterday—I mist!",
                "Why was the math book always stressed? Too many problems!",
                "How does a penguin build its cozy house? Igloos it together!",
                "Why did the Wi-Fi go to therapy? Too many dropped connections!",
                "Parallel lines have so much in common—it's a shame they never meet!",
                "Why don't keyboards ever sleep? They're stuck on two shifts!",
                "I told my alarm clock a joke—it hit snooze instead of laughing!",
                "Why did the coffee file a police report? It got mugged before noon!",
                "What do you call fake spaghetti? An impasta!",
                "Why did the pixel blush? It saw the browser's cookies!"
            )
            AiTriggerCategory.BATTERY_THERMAL -> listOf(
                "Keeping an eye on your battery health!",
                "Cozy breeze mode—let's keep things cool!",
                "Power check looking sharp right now!"
            )
            AiTriggerCategory.ATMOSPHERE -> listOf(
                "Ooh, look at this atmosphere across the screen!",
                "The whole display feels alive right now!",
                "So scenic! Loving this ambient mood!"
            )
            AiTriggerCategory.FOCUS_WELLNESS -> listOf(
                "Steady focus step by step—you've got this!",
                "Hydration and eye breaks keep superpowers charged!",
                "Awesome effort—your streak appreciates you!"
            )
            AiTriggerCategory.LIVING_INTERACTION -> LivingPetPersonalities.forKind(kind).headPatLines
        }
    }
}
