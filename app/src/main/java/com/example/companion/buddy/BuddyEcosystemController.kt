/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.buddy

import com.example.companion.sound.PetSoundEngine
import com.example.companion.sound.PetSoundEvent
import com.example.data.PetPreferences
import com.example.pet.Mood
import com.example.pet.P_HEART
import com.example.pet.P_SMOKE
import com.example.pet.P_SPARKLE
import com.example.pet.PetSim
import com.example.pet.Trick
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Coordinates the real-physics 2-pet social & game ecosystem between the primary [PetSim] and buddy [PetSim]:
 * - Real 2D body collision (handled in [PetSim.resolvePeerCollision])
 * - Real Race with 2-lane track, starting line, finish flag, countdown, winner & song celebration
 * - Real Football match with left/right goalposts, scoreboard, dribbling, kicking, saves & goals
 * - Real Tug-of-War (pulling rope) with braided rope, center knot & physics tug
 * - Real-time local-song dance sync (mirrored in [com.example.companion.music.DanceChoreographyEngine])
 * - Catch, bouncy yarn ball, tag chase, play-fighting, climbing together, high-fives & treat sharing
 */
internal class BuddyEcosystemController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loopJob: Job? = null
    private var activeSequenceJob: Job? = null

    private var primary: PetSim? = null
    private var buddy: PetSim? = null
    private var lastInteractionMs = 0L
    private var lastComfortMs = 0L
    private var lastMirrorClimbMs = 0L

    var groqAiService: com.example.companion.ai.GroqAiService? = null
    var batteryProvider: (() -> Int)? = null
    private var lastAiDirectorMs = 0L

    private val _toyState = MutableStateFlow(BuddyToyState())
    val toyState: StateFlow<BuddyToyState> = _toyState.asStateFlow()

    private val _arenaState = MutableStateFlow(BuddyArenaState())
    val arenaState: StateFlow<BuddyArenaState> = _arenaState.asStateFlow()

    fun attach(primarySim: PetSim, buddySim: PetSim) {
        primary = primarySim
        buddy = buddySim
        lastInteractionMs = System.currentTimeMillis() - 8_000L
        startLoop()
    }

    fun detach() {
        loopJob?.cancel()
        loopJob = null
        activeSequenceJob?.cancel()
        activeSequenceJob = null
        _toyState.value = BuddyToyState()
        _arenaState.value = BuddyArenaState()
        primary = null
        buddy = null
    }

    /** Immediately launches a specific Buddy activity (e.g. from Settings test buttons). */
    fun triggerActivity(type: BuddyInteractionType) {
        activeSequenceJob?.cancel()
        _toyState.value = BuddyToyState()
        _arenaState.value = BuddyArenaState()

        scope.launch {
            // Wait briefly if buddy was just toggled ON in Settings and overlay is spawning
            var p = primary
            var b = buddy
            var waitMs = 0L
            while ((p == null || b == null) && waitMs < 1_600L) {
                delay(80L)
                waitMs += 80L
                p = primary
                b = buddy
            }
            if (p == null || b == null) return@launch
            p.wakeForCompanion()
            b.wakeForCompanion()
            p.endTrick()
            b.endTrick()
            lastInteractionMs = System.currentTimeMillis()
            dispatchInteraction(type, p, b, null, null)
        }
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopJob = scope.launch {
            while (isActive) {
                delay(1_200L)
                tickEcosystem()
            }
        }
    }

    private fun tickEcosystem() {
        val p = primary ?: return
        val b = buddy ?: return
        val cfg = PetPreferences.settings.value.companion.buddy
        if (!cfg.enabled) return
        if (p.held || b.held || p.videoMode || b.videoMode || p.inMiniGame) return

        val nowMs = System.currentTimeMillis()

        // 1. Sleep sync: if primary is sleeping, buddy gently settles nearby (without overlapping) and naps too.
        if (p.sleeping && !b.sleeping && b.trick == Trick.NONE && !p.musicDancing) {
            val dist = hypot(p.x - b.x, p.y - b.y)
            if (dist > (p.r + b.r) * 1.8f) {
                approach(b, p.x + (p.r + b.r) * 1.15f, p.y + p.r * 0.25f, speed = 68f)
            } else if (cfg.lovingCaringEnabled) {
                b.sleeping = true
                b.setMood(Mood.LOVE, 2.0f)
            }
            return
        }
        if (!p.sleeping && b.sleeping && b.idleFor() < 15f) {
            b.sleeping = false
        }

        // 2. Comfort reaction when primary is dizzy or angry
        if (cfg.lovingCaringEnabled && (p.mood() == Mood.DIZZY || p.mood() == Mood.ANGRY)) {
            if (nowMs - lastComfortMs >= 16_000L) {
                lastComfortMs = nowMs
                runComfortSequence(p, b)
                return
            }
        }

        // 3. Music Dancing Together is driven beat-by-beat by DanceChoreographyEngine!
        if (p.musicDancing && !p.musicPaused) {
            return
        }

        // 4. Mirror Edge Climbing
        if (cfg.walkingClimbingTogetherEnabled && p.isClimbing && b.trick == Trick.NONE) {
            if (nowMs - lastMirrorClimbMs >= 10_000L) {
                lastMirrorClimbMs = nowMs
                b.startTrick(Trick.CLIMB_EDGE)
            }
            return
        }

        // 5. Keep buddy gently within companion range if it drifts too far away
        val dist = hypot(p.x - b.x, p.y - b.y)
        if (dist > p.r * 9.5f && b.trick == Trick.NONE && p.trick == Trick.NONE && activeSequenceJob?.isActive != true) {
            approach(b, p.x + (if (b.x > p.x) 1f else -1f) * (p.r + b.r) * 1.35f, p.y, speed = 105f)
        }

        // 6. Periodic scheduled ecosystem interaction
        if (activeSequenceJob?.isActive == true) return
        if (p.trick != Trick.NONE || b.trick != Trick.NONE) return
        if (nowMs - lastInteractionMs < cfg.frequency.intervalMs) return

        val available = buildList {
            if (cfg.talkingEnabled) add(BuddyInteractionType.TALKING)
            if (cfg.playingChasingEnabled) {
                add(BuddyInteractionType.PLAYING_CHASE)
                add(BuddyInteractionType.PLAYING_FOOTBALL)
                add(BuddyInteractionType.PLAYING_CATCH)
                add(BuddyInteractionType.PLAYING_YARN)
                add(BuddyInteractionType.RACING)
                add(BuddyInteractionType.TUG_OF_WAR)
            }
            if (cfg.dancingTogetherEnabled) add(BuddyInteractionType.DANCING_TOGETHER)
            if (cfg.playFightingEnabled) add(BuddyInteractionType.PLAY_FIGHTING)
            if (cfg.walkingClimbingTogetherEnabled) add(BuddyInteractionType.WALKING_CLIMBING_TOGETHER)
            if (cfg.lovingCaringEnabled) {
                add(BuddyInteractionType.LOVING_HIGH_FIVE)
                add(BuddyInteractionType.SHARING_TREAT)
            }
        }
        if (available.isEmpty()) return

        lastInteractionMs = nowMs
        val groqCfg = PetPreferences.settings.value.companion.groq
        val aiReady = groqCfg.enabled && groqCfg.hasKey && groqCfg.buddyDirectorEnabled &&
            (nowMs - lastAiDirectorMs >= groqCfg.minCooldownSec * 1000L)

        if (aiReady && groqAiService != null) {
            lastAiDirectorMs = nowMs
            activeSequenceJob = scope.launch {
                val pName = p.petKind.id.replaceFirstChar { it.uppercase() }
                val bName = b.petKind.id.replaceFirstChar { it.uppercase() }
                val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                val tod = when (hour) {
                    in 5..11 -> "morning"
                    in 12..16 -> "afternoon"
                    in 17..20 -> "evening"
                    else -> "night"
                }
                val bat = batteryProvider?.invoke() ?: -1
                val directive = groqAiService?.directTwoPets(pName, bName, tod, bat)
                if (directive != null && available.contains(directive.action)) {
                    dispatchInteraction(directive.action, p, b, directive.primaryLine, directive.buddyLine)
                } else {
                    dispatchInteraction(available.random(), p, b, null, null)
                }
            }
            return
        }

        dispatchInteraction(available.random(), p, b, null, null)
    }

    private fun dispatchInteraction(
        pick: BuddyInteractionType,
        p: PetSim,
        b: PetSim,
        aiPrimaryLine: String?,
        aiBuddyLine: String?
    ) {
        when (pick) {
            BuddyInteractionType.TALKING -> runTalkingSequence(p, b, aiPrimaryLine, aiBuddyLine)
            BuddyInteractionType.PLAYING_CHASE -> runChaseSequence(p, b)
            BuddyInteractionType.PLAYING_FOOTBALL -> runFootballSequence(p, b)
            BuddyInteractionType.PLAYING_CATCH -> runCatchSequence(p, b)
            BuddyInteractionType.PLAYING_YARN -> runYarnSequence(p, b)
            BuddyInteractionType.RACING -> runRaceSequence(p, b)
            BuddyInteractionType.TUG_OF_WAR -> runTugOfWarSequence(p, b)
            BuddyInteractionType.DANCING_TOGETHER -> runDanceTogetherSequence(p, b)
            BuddyInteractionType.PLAY_FIGHTING -> runPlayFightSequence(p, b)
            BuddyInteractionType.WALKING_CLIMBING_TOGETHER -> runWalkClimbTogether(p, b)
            BuddyInteractionType.LOVING_HIGH_FIVE -> runLoveHighFiveSequence(p, b)
            BuddyInteractionType.SHARING_TREAT -> runShareTreatSequence(p, b)
        }
        if (pick != BuddyInteractionType.TALKING && !aiPrimaryLine.isNullOrBlank()) {
            p.say(aiPrimaryLine, 2.4f)
        }
    }

    private fun runTalkingSequence(
        p: PetSim,
        b: PetSim,
        customLine1: String? = null,
        customLine2: String? = null
    ) {
        val exchanges = listOf(
            "Hey buddy! How's the view up here?" to "Super cozy! Ready for an adventure! ✨",
            "Psst… want to race across the screen?" to "Ooh yes! You're on! 🏁",
            "You're looking extra cute today!" to "Hehe, right back at you! 💜",
            "What do you think our human is up to?" to "Probably something awesome! 👀✨",
            "High five! ✋" to "Bam! Best team ever! 🙌"
        )
        val fallback = exchanges.random()
        val line1 = customLine1 ?: fallback.first
        val line2 = customLine2 ?: fallback.second
        activeSequenceJob = scope.launch {
            moveNearEachOther(p, b, gap = (p.r + b.r) * 1.35f)
            delay(480L)
            if (p.held || b.held) return@launch
            p.setMood(Mood.HAPPY, 2.5f)
            p.startTrick(Trick.WAVE)
            p.say(line1, 2.4f)
            delay(1_850L)
            if (p.held || b.held) return@launch
            b.setMood(Mood.HAPPY, 2.5f)
            b.jump(160f)
            b.say(line2, 2.4f)
        }
    }

    private fun runChaseSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                if (p.boundsW <= 0f || p.boundsH <= 0f) return@launch
                val bChases = Random.nextBoolean()
                var chaser = if (bChases) b else p
                var runner = if (bChases) p else b
                chaser.setMood(Mood.HAPPY, 4.0f)
                chaser.say(listOf("Tag, you're it! 🏃✨", "Gonna catch you! 😜").random(), 1.8f)
                runner.setMood(Mood.SURPRISED, 1.8f)
                runner.jump(200f)

                val pad = p.r * 2.0f
                var tx = if (runner.x < p.boundsW * 0.5f) p.boundsW - pad else pad
                var ty = (runner.y + (Random.nextFloat() - 0.5f) * 180f * p.d).coerceIn(pad, p.boundsH - pad)
                var swaps = 0
                for (step in 0 until 110) {
                    if (p.held || b.held) return@launch
                    if (step % 26 == 0) {
                        tx = Random.nextFloat().let { pad + it * (p.boundsW - 2f * pad).coerceAtLeast(10f) }
                        ty = Random.nextFloat().let { pad + it * (p.boundsH - 2f * pad).coerceAtLeast(10f) }
                    }
                    steerToward(runner, tx, ty, speed = 215f)
                    steerToward(chaser, runner.x, runner.y, speed = 200f)
                    _arenaState.value = BuddyArenaState(
                        active = true,
                        kind = BuddyArenaKind.TAG_INDICATOR,
                        trophyX = chaser.x,
                        trophyY = chaser.y - chaser.r * 1.45f,
                        bannerText = "🏃 IT!"
                    )
                    if (hypot(chaser.x - runner.x, chaser.y - runner.y) <= (chaser.r + runner.r) * 1.05f && step > 14) {
                        chaser.burst(P_SPARKLE, 4)
                        runner.jump(185f)
                        if (swaps == 0) {
                            swaps++
                            chaser.say("Gotcha! Now YOU'RE it! 😆", 1.6f)
                            val tmp = chaser
                            chaser = runner
                            runner = tmp
                            tx = if (runner.x < p.boundsW * 0.5f) p.boundsW - pad else pad
                            delay(280L)
                        } else {
                            chaser.say("Tag! Good game! ✨", 1.8f)
                            delay(800L)
                            return@launch
                        }
                    }
                    delay(32L)
                }
                runner.setMood(Mood.HAPPY, 2.0f)
                runner.burst(P_SPARKLE, 4)
                runner.say("Haha, too fast! 😆", 1.8f)
            } finally {
                _arenaState.value = BuddyArenaState()
            }
        }
    }

    /**
     * Real Football Match:
     * - Draws left/right goalposts + net + live scoreboard
     * - Real ball velocity, bounce, friction, goalpost collision
     * - Pets run to the ball, kick it toward the opponent's goal, intercept & score!
     */
    private fun runFootballSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                if (p.boundsW <= 0f || p.boundsH <= 0f) return@launch
                val w = p.boundsW
                val h = p.boundsH
                val leftGoalX = max(p.r * 1.15f, 26f * p.d)
                val rightGoalX = min(w - p.r * 1.15f, w - 26f * p.d)
                val pitchCenterY = p.y.coerceIn(p.r * 3.2f, max(p.r * 3.2f, h - p.r * 2.5f))
                val goalHalfH = max(p.r * 1.35f, 44f * p.d)
                val goalTopY = (pitchCenterY - goalHalfH).coerceAtLeast(p.r * 1.6f)
                val goalBottomY = (pitchCenterY + goalHalfH).coerceAtMost(h - p.r * 1.2f)

                var scoreP = 0
                var scoreB = 0
                val pName = p.petKind.id.replaceFirstChar { it.uppercase() }
                val bName = b.petKind.id.replaceFirstChar { it.uppercase() }

                _arenaState.value = BuddyArenaState(
                    active = true,
                    kind = BuddyArenaKind.FOOTBALL_PITCH,
                    leftGoalX = leftGoalX,
                    rightGoalX = rightGoalX,
                    goalTopY = goalTopY,
                    goalBottomY = goalBottomY,
                    scoreLeft = 0,
                    scoreRight = 0,
                    bannerText = "⚽ KICKOFF!"
                )

                // Position primary on left half, buddy on right half
                val midX = w * 0.5f
                movePairTo(p, midX - p.r * 2.6f, pitchCenterY, b, midX + b.r * 2.6f, pitchCenterY, 190f, 1_400L)
                if (p.held || b.held) return@launch

                p.setMood(Mood.HAPPY, 8.0f)
                b.setMood(Mood.HAPPY, 8.0f)
                p.say("Match time! Defend your goal! ⚽", 1.9f)

                for (round in 0 until 2) {
                    if (p.held || b.held) return@launch
                    var bx = midX
                    var by = pitchCenterY + p.r * 0.45f
                    var bvx = (if (round % 2 == 0) 1f else -1f) * 90f * p.d
                    var bvy = (Random.nextFloat() - 0.5f) * 80f * p.d
                    var rot = 0f
                    var kickCooldown = 0
                    var goalScored = false

                    _arenaState.value = _arenaState.value.copy(
                        bannerText = if (round == 0) "⚽ PLAY!" else "⚽ ROUND 2!",
                        scoreLeft = scoreP,
                        scoreRight = scoreB
                    )

                    for (frame in 0 until 135) {
                        if (p.held || b.held) return@launch
                        val dt = 0.030f
                        bx += bvx * dt
                        by += bvy * dt
                        bvx *= 0.975f
                        bvy *= 0.975f
                        rot += bvx * dt * 2.4f

                        // Keep ball inside pitch vertically (bounce off sidelines)
                        val minBallY = max(goalTopY - p.r * 0.8f, p.r * 1.6f)
                        val maxBallY = min(goalBottomY + p.r * 0.8f, h - p.r * 1.1f)
                        if (by < minBallY) { by = minBallY; bvy = abs(bvy) * 0.85f }
                        if (by > maxBallY) { by = maxBallY; bvy = -abs(bvy) * 0.85f }

                        // Check GOAL!
                        if (bx <= leftGoalX && by in goalTopY..goalBottomY) {
                            scoreB++
                            goalScored = true
                            b.jump(230f)
                            b.burst(P_SPARKLE, 6)
                            b.burst(P_HEART, 4)
                            PetSoundEngine.play(b.petKind, PetSoundEvent.GOAL_CHEER)
                            _arenaState.value = _arenaState.value.copy(
                                scoreLeft = scoreP,
                                scoreRight = scoreB,
                                bannerText = "⚽ GOOOAL! $bName!"
                            )
                            b.say("GOOOAL! 🏆⚽", 2.0f)
                            delay(1_250L)
                            break
                        } else if (bx >= rightGoalX && by in goalTopY..goalBottomY) {
                            scoreP++
                            goalScored = true
                            p.jump(230f)
                            p.burst(P_SPARKLE, 6)
                            p.burst(P_HEART, 4)
                            PetSoundEngine.play(p.petKind, PetSoundEvent.GOAL_CHEER)
                            _arenaState.value = _arenaState.value.copy(
                                scoreLeft = scoreP,
                                scoreRight = scoreB,
                                bannerText = "⚽ GOOOAL! $pName!"
                            )
                            p.say("GOOOAL! 🏆⚽", 2.0f)
                            delay(1_250L)
                            break
                        }

                        // Bounce off back-wall outside goalposts
                        if (bx < leftGoalX) { bx = leftGoalX; bvx = abs(bvx) * 0.85f }
                        if (bx > rightGoalX) { bx = rightGoalX; bvx = -abs(bvx) * 0.85f }

                        // Both pets chase the ball & defend/attack!
                        val pTargetX = (bx - p.r * 0.55f).coerceIn(leftGoalX + p.r * 0.5f, rightGoalX - p.r * 0.5f)
                        val bTargetX = (bx + b.r * 0.55f).coerceIn(leftGoalX + b.r * 0.5f, rightGoalX - b.r * 0.5f)
                        steerToward(p, pTargetX, by, speed = 205f)
                        steerToward(b, bTargetX, by, speed = 205f)

                        if (kickCooldown > 0) kickCooldown--
                        if (kickCooldown == 0) {
                            val dP = hypot(p.x - bx, p.y + p.r * 0.35f - by)
                            val dB = hypot(b.x - bx, b.y + b.r * 0.35f - by)
                            val kicker: PetSim? = when {
                                dP < p.r * 1.15f && (dP <= dB || Random.nextFloat() < 0.6f) -> p
                                dB < b.r * 1.15f -> b
                                else -> null
                            }
                            if (kicker != null) {
                                kickCooldown = 14
                                val attackingRight = kicker === p
                                val aimX = if (attackingRight) rightGoalX else leftGoalX
                                val aimY = Random.nextFloat() * (goalBottomY - goalTopY) + goalTopY
                                val dx = aimX - bx
                                val dy = aimY - by
                                val dLen = hypot(dx, dy).coerceAtLeast(1f)
                                val kickSpeed = (340f + Random.nextFloat() * 140f) * p.d
                                bvx = dx / dLen * kickSpeed
                                bvy = dy / dLen * kickSpeed + (Random.nextFloat() - 0.5f) * 90f * p.d
                                kicker.jump(140f)
                                kicker.legs.vel += 290f
                                kicker.squash.vel += 4f
                                kicker.light()
                                kicker.burst(P_SPARKLE, 3)
                                PetSoundEngine.play(kicker.petKind, PetSoundEvent.FOOTBALL_KICK)
                            }
                        }

                        _toyState.value = BuddyToyState(
                            active = true,
                            kind = BuddyToyKind.SOCCER_BALL,
                            x = bx,
                            y = by,
                            rotDeg = rot
                        )
                        delay(30L)
                    }

                    if (!goalScored) {
                        _arenaState.value = _arenaState.value.copy(bannerText = "Great save! 🧤")
                        delay(700L)
                    }
                    // Reset positions for next kickoff
                    if (round == 0) {
                        movePairTo(p, midX - p.r * 2.4f, pitchCenterY, b, midX + b.r * 2.4f, pitchCenterY, 185f, 900L)
                    }
                }

                // Match final result!
                val finalBanner = when {
                    scoreP > scoreB -> "🏆 $pName WINS $scoreP-$scoreB!"
                    scoreB > scoreP -> "🏆 $bName WINS $scoreB-$scoreP!"
                    else -> "🤝 DRAW $scoreP-$scoreB!"
                }
                _arenaState.value = _arenaState.value.copy(bannerText = finalBanner)
                p.jump(195f)
                b.jump(195f)
                p.burst(P_SPARKLE, 5)
                b.burst(P_HEART, 5)
                delay(1_800L)
            } finally {
                _toyState.value = BuddyToyState()
                _arenaState.value = BuddyArenaState()
            }
        }
    }

    /**
     * Real Race:
     * - Draws 2-lane track, starting line, finish target flag
     * - Both pets line up at start, wait for 3..2..1..GO!
     * - Real frame-by-frame sprint with stamina bursts; real winner detected at finishX
     * - Winner celebrates with trophy, cheer, dance & asks to play a victory song!
     */
    private fun runRaceSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                if (p.boundsW <= 0f || p.boundsH <= 0f) return@launch
                val w = p.boundsW
                val h = p.boundsH
                val goRight = p.x < w * 0.5f
                val padX = max(p.r * 2.0f, 44f * p.d)
                val startX = if (goRight) padX else w - padX
                val finishX = if (goRight) w - padX else padX
                val midY = p.y.coerceIn(p.r * 3.0f, max(p.r * 3.0f, h - p.r * 3.0f))
                val laneSep = max(p.r * 2.25f, 64f * p.d)
                val lane1Y = (midY - laneSep * 0.5f).coerceIn(p.r * 1.8f, h - p.r * 3.2f)
                val lane2Y = (lane1Y + laneSep).coerceAtMost(h - p.r * 1.5f)

                _arenaState.value = BuddyArenaState(
                    active = true,
                    kind = BuddyArenaKind.RACE_TRACK,
                    startX = startX,
                    finishX = finishX,
                    lane1Y = lane1Y,
                    lane2Y = lane2Y,
                    goRight = goRight,
                    bannerText = "Line up at the start! 🏁"
                )

                // 1. Both pets physically run to the starting line
                movePairTo(p, startX, lane1Y, b, startX, lane2Y, speed = 195f, maxWaitMs = 2_000L)
                if (p.held || b.held) return@launch
                p.vx = 0f; p.vy = 0f
                b.vx = 0f; b.vy = 0f

                // 2. Countdown 3.. 2.. 1.. GO!
                for (count in listOf("3", "2", "1")) {
                    if (p.held || b.held) return@launch
                    _arenaState.value = _arenaState.value.copy(bannerText = count)
                    PetSoundEngine.play(p.petKind, PetSoundEvent.TAP)
                    p.squash.vel += 2.2f
                    b.squash.vel += 2.2f
                    delay(620L)
                }
                _arenaState.value = _arenaState.value.copy(bannerText = "GO! 🏁")
                p.say("Zoom! 💨", 1.1f)
                b.say("Here I go! 💨", 1.1f)

                // 3. Real frame-by-frame race!
                var pBurst = 1.0f
                var bBurst = 1.0f
                var winner: PetSim? = null
                val dir = if (goRight) 1f else -1f

                for (frame in 0 until 180) {
                    if (p.held || b.held) return@launch
                    if (frame % 10 == 0) {
                        pBurst = 0.78f + Random.nextFloat() * 0.58f
                        bBurst = 0.78f + Random.nextFloat() * 0.58f
                    }
                    val pSpeed = 215f * pBurst
                    val bSpeed = 215f * bBurst
                    steerToward(p, finishX + dir * 20f * p.d, lane1Y, speed = pSpeed)
                    steerToward(b, finishX + dir * 20f * b.d, lane2Y, speed = bSpeed)

                    if (frame % 12 == 0 && p.hop >= -2f * p.d) p.jump(125f)
                    if (frame % 12 == 6 && b.hop >= -2f * b.d) b.jump(125f)

                    val pCrossed = if (goRight) p.x >= finishX else p.x <= finishX
                    val bCrossed = if (goRight) b.x >= finishX else b.x <= finishX
                    if (pCrossed || bCrossed) {
                        winner = when {
                            pCrossed && !bCrossed -> p
                            bCrossed && !pCrossed -> b
                            else -> if (abs(p.x - finishX) <= abs(b.x - finishX)) p else b
                        }
                        break
                    }
                    delay(28L)
                }

                // 4. Winner celebration & song request!
                val winPet = winner ?: if (Random.nextBoolean()) p else b
                val losePet = if (winPet === p) b else p
                val winName = winPet.petKind.id.replaceFirstChar { it.uppercase() }

                p.vx = 0f; p.vy = 0f; b.vx = 0f; b.vy = 0f
                _arenaState.value = _arenaState.value.copy(
                    bannerText = "🏆 $winName WINS!",
                    showTrophy = true,
                    trophyX = winPet.x,
                    trophyY = winPet.y - winPet.r * 1.45f
                )
                winPet.setMood(Mood.LOVE, 3.5f)
                winPet.jump(240f)
                winPet.burst(P_SPARKLE, 7)
                winPet.burst(P_HEART, 5)
                winPet.startTrick(Trick.DANCE)
                PetSoundEngine.play(winPet.petKind, PetSoundEvent.GOAL_CHEER)
                winPet.say("I WON! 🏆 Play a victory song! 🎵", 2.8f)

                delay(650L)
                if (!losePet.held) {
                    losePet.setMood(Mood.HAPPY, 2.5f)
                    losePet.say("Whoa, so fast! Rematch! 🥈", 2.4f)
                }
                delay(2_100L)
            } finally {
                _arenaState.value = BuddyArenaState()
            }
        }
    }

    /**
     * Real Tug-of-War (Pulling Rope):
     * - Draws braided rope + red center knot + win flags
     * - Both pets lean back, kick up dust, and pull the knot in real-time physics!
     */
    private fun runTugOfWarSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                if (p.boundsW <= 0f || p.boundsH <= 0f) return@launch
                val centerX = p.boundsW * 0.5f
                val ropeY = p.y.coerceIn(p.r * 2.5f, max(p.r * 2.5f, p.boundsH - p.r * 2.0f))
                val halfSpan = max(p.r * 2.2f, 68f * p.d)
                val winOffset = max(p.r * 2.3f, 70f * p.d)

                movePairTo(p, centerX - halfSpan, ropeY, b, centerX + halfSpan, ropeY, speed = 185f, maxWaitMs = 1_600L)
                if (p.held || b.held) return@launch

                p.say("Ready… PULL! 🪢💪", 1.8f)
                b.say("You're going down! 😤🪢", 1.8f)

                var knotOffset = 0f
                var knotVel = 0f
                var winner: PetSim? = null

                for (frame in 0 until 150) {
                    if (p.held || b.held) return@launch
                    val dt = 0.032f
                    val pPull = (0.7f + Random.nextFloat() * 1.15f)
                    val bPull = (0.7f + Random.nextFloat() * 1.15f)
                    val netForce = (bPull - pPull) * 180f * p.d
                    knotVel = (knotVel * 0.88f) + netForce * dt
                    knotOffset += knotVel * dt

                    p.x = (centerX - halfSpan + knotOffset).coerceIn(p.r * 1.4f, p.boundsW - p.r * 3.5f)
                    b.x = (centerX + halfSpan + knotOffset).coerceIn(p.r * 3.5f, p.boundsW - p.r * 1.4f)
                    p.y = ropeY
                    b.y = ropeY
                    p.tilt.vel -= 22f
                    b.tilt.vel += 22f

                    if (frame % 10 == 0) {
                        p.burst(P_SMOKE, 1)
                        b.burst(P_SMOKE, 1)
                        p.squash.vel += 1.6f
                        b.squash.vel += 1.6f
                    }

                    _arenaState.value = BuddyArenaState(
                        active = true,
                        kind = BuddyArenaKind.TUG_OF_WAR,
                        ropeLeftX = p.x,
                        ropeLeftY = p.y,
                        ropeRightX = b.x,
                        ropeRightY = b.y,
                        ropeKnotX = centerX + knotOffset,
                        ropeCenterX = centerX,
                        ropeWinOffset = winOffset,
                        lane1Y = ropeY,
                        bannerText = "🪢 TUG OF WAR! PULL!"
                    )

                    if (knotOffset <= -winOffset) {
                        winner = p
                        break
                    } else if (knotOffset >= winOffset) {
                        winner = b
                        break
                    }
                    delay(32L)
                }

                val winPet = winner ?: if (knotOffset <= 0f) p else b
                val losePet = if (winPet === p) b else p
                val winName = winPet.petKind.id.replaceFirstChar { it.uppercase() }

                _arenaState.value = _arenaState.value.copy(
                    bannerText = "🏆 $winName WINS THE ROPE!",
                    showTrophy = true,
                    trophyX = winPet.x,
                    trophyY = winPet.y - winPet.r * 1.45f
                )
                winPet.setMood(Mood.HAPPY, 3.0f)
                winPet.jump(220f)
                winPet.burst(P_SPARKLE, 6)
                PetSoundEngine.play(winPet.petKind, PetSoundEvent.GOAL_CHEER)
                winPet.say("Pulled it! 💪🏆", 2.4f)

                losePet.setMood(Mood.DIZZY, 1.8f)
                losePet.jump(165f)
                losePet.burst(P_SMOKE, 4)
                losePet.say("Whoa! Tumbled! 😵‍💫", 2.0f)
                delay(1_800L)
            } finally {
                _arenaState.value = BuddyArenaState()
            }
        }
    }

    private fun runCatchSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                if (p.boundsW <= 0f || p.boundsH <= 0f) return@launch
                moveNearEachOther(p, b, gap = (p.r + b.r) * 2.5f)
                delay(480L)
                if (p.held || b.held) return@launch

                p.say("Catch! 🌟", 1.8f)
                var thrower = p
                var catcher = b
                var rot = 0f
                for (toss in 0 until 3) {
                    if (p.held || b.held) return@launch
                    thrower.jump(155f)
                    val sx = thrower.x
                    val sy = thrower.y - thrower.r * 0.4f
                    val ex = catcher.x
                    val ey = catcher.y - catcher.r * 0.4f
                    val steps = 24
                    val trail = ArrayList<Pair<Float, Float>>(14)
                    for (step in 1..steps) {
                        if (p.held || b.held) return@launch
                        val u = step.toFloat() / steps
                        val tx = sx + (ex - sx) * u
                        val arc = kotlin.math.sin(u * Math.PI.toFloat()) * (92f * p.d)
                        val ty = sy + (ey - sy) * u - arc
                        rot += 32f
                        trail.add(tx to ty)
                        if (trail.size > 12) trail.removeAt(0)
                        _toyState.value = BuddyToyState(
                            active = true,
                            kind = BuddyToyKind.STAR_DISC,
                            x = tx,
                            y = ty,
                            rotDeg = rot,
                            trailPoints = trail.toList()
                        )
                        delay(28L)
                    }
                    catcher.setMood(Mood.HAPPY, 1.8f)
                    catcher.jump(175f)
                    catcher.burst(P_SPARKLE, 3)
                    val tmp = thrower
                    thrower = catcher
                    catcher = tmp
                    delay(180L)
                }
            } finally {
                _toyState.value = BuddyToyState()
            }
        }
    }

    private fun runYarnSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                if (p.boundsW <= 0f || p.boundsH <= 0f) return@launch
                p.setMood(Mood.HAPPY, 3.8f)
                b.setMood(Mood.HAPPY, 3.8f)
                p.say("Ooh, a bouncy yarn ball! 🧶✨", 2.0f)

                var yx = ((p.x + b.x) * 0.5f).coerceIn(p.r * 2f, p.boundsW - p.r * 2f)
                var yy = ((p.y + b.y) * 0.5f).coerceIn(p.r * 2f, p.boundsH - p.r * 2f)
                var vx = (if (Random.nextBoolean()) 1f else -1f) * 195f * p.d
                var vy = -160f * p.d
                var rot = 0f
                val floorY = (maxOf(p.y, b.y) + p.r * 0.7f).coerceIn(p.r * 3f, p.boundsH - p.r * 1.6f)
                val yarnTrail = ArrayList<Pair<Float, Float>>(20)

                for (frame in 0 until 85) {
                    if (p.held || b.held) return@launch
                    val dt = 0.032f
                    vy += 680f * p.d * dt
                    yx += vx * dt
                    yy += vy * dt
                    if (yx < p.r * 1.5f) { yx = p.r * 1.5f; vx = abs(vx) }
                    if (yx > p.boundsW - p.r * 1.5f) { yx = p.boundsW - p.r * 1.5f; vx = -abs(vx) }
                    if (yy > floorY) { yy = floorY; vy = -abs(vy) * 0.84f - 65f * p.d }
                    rot += vx * dt * 2.2f
                    yarnTrail.add(yx to yy)
                    if (yarnTrail.size > 18) yarnTrail.removeAt(0)
                    _toyState.value = BuddyToyState(
                        active = true,
                        kind = BuddyToyKind.YARN_BALL,
                        x = yx,
                        y = yy,
                        rotDeg = rot,
                        trailPoints = yarnTrail.toList()
                    )
                    steerToward(p, yx - p.r * 1.15f, floorY - p.r * 0.4f, speed = 165f)
                    steerToward(b, yx + b.r * 1.15f, floorY - b.r * 0.4f, speed = 165f)
                    delay(32L)
                }
                b.jump(185f)
                b.burst(P_HEART, 3)
                b.say("Caught it! 🧶💕", 1.8f)
            } finally {
                _toyState.value = BuddyToyState()
            }
        }
    }

    private fun runDanceTogetherSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            moveNearEachOther(p, b, gap = (p.r + b.r) * 1.25f)
            delay(450L)
            if (p.held || b.held) return@launch
            p.setMood(Mood.HAPPY, 3.6f)
            b.setMood(Mood.HAPPY, 3.6f)
            p.startTrick(Trick.DANCE)
            b.startTrick(Trick.DANCE)
            p.burst(P_SPARKLE, 4)
            b.burst(P_SPARKLE, 4)
            p.say("Dance party! 💃✨", 2.0f)
            delay(1_100L)
            if (!b.held) b.say("Groovin' together! 🎶", 2.0f)
        }
    }

    private fun runPlayFightSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                moveNearEachOther(p, b, gap = (p.r + b.r) * 1.4f)
                delay(380L)
                if (p.held || b.held) return@launch
                // Charge toward each other — real physical collision in PetSim bounces them apart!
                val midX = (p.x + b.x) * 0.5f
                val midY = (p.y + b.y) * 0.5f
                for (step in 0 until 12) {
                    if (p.held || b.held) return@launch
                    steerToward(p, midX, midY, speed = 225f)
                    steerToward(b, midX, midY, speed = 225f)
                    delay(28L)
                }

                _arenaState.value = BuddyArenaState(
                    active = true,
                    kind = BuddyArenaKind.COMIC_BURST,
                    trophyX = (p.x + b.x) * 0.5f,
                    trophyY = (p.y + b.y) * 0.5f - p.r * 0.8f,
                    bannerText = "💥 BONK!"
                )
                p.light()
                p.burst(P_SMOKE, 4)
                b.burst(P_SPARKLE, 4)
                PetSoundEngine.play(p.petKind, PetSoundEvent.PLAY_FIGHT_BUMP)

                p.setMood(Mood.ANGRY, 1.4f)
                b.setMood(Mood.DIZZY, 1.6f)
                p.say("Hiyah! Play wrestle! 😤💥", 1.8f)
                delay(1_250L)
                _arenaState.value = BuddyArenaState()
                if (p.held || b.held) return@launch

                p.setMood(Mood.HAPPY, 2.2f)
                b.setMood(Mood.LOVE, 2.2f)
                p.jump(165f)
                b.jump(165f)
                p.burst(P_HEART, 3)
                b.burst(P_HEART, 3)
                b.say("Haha, good match buddy! 💖", 2.0f)
            } finally {
                _arenaState.value = BuddyArenaState()
            }
        }
    }

    private fun runWalkClimbTogether(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            val doClimb = Random.nextFloat() < 0.55f
            if (doClimb) {
                p.say("Let's climb the edges! 🧗✨", 2.1f)
                p.startTrick(Trick.CLIMB_EDGE)
                delay(350L)
                if (!b.held) b.startTrick(Trick.CLIMB_EDGE)
            } else {
                p.say("Let's go for a stroll! 🐾", 2.0f)
                p.startTrick(Trick.WANDER)
                delay(320L)
                if (!b.held) b.startTrick(Trick.WANDER)
            }
        }
    }

    private fun runLoveHighFiveSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                moveNearEachOther(p, b, gap = (p.r + b.r) * 1.05f)
                delay(480L)
                if (p.held || b.held) return@launch
                p.jump(185f)
                b.jump(185f)
                p.setMood(Mood.LOVE, 2.6f)
                b.setMood(Mood.LOVE, 2.6f)
                p.burst(P_HEART, 5)
                b.burst(P_HEART, 5)
                p.light()
                _arenaState.value = BuddyArenaState(
                    active = true,
                    kind = BuddyArenaKind.COMIC_BURST,
                    trophyX = (p.x + b.x) * 0.5f,
                    trophyY = (p.y + b.y) * 0.5f - p.r * 1.15f,
                    bannerText = "✋ HIGH FIVE!"
                )
                p.say("Best friends forever! 💖", 2.1f)
                delay(850L)
                if (!b.held) b.say("Love ya, buddy! 🥰", 2.1f)
                delay(450L)
            } finally {
                _arenaState.value = BuddyArenaState()
            }
        }
    }

    private fun runShareTreatSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            try {
                moveNearEachOther(p, b, gap = (p.r + b.r) * 1.35f)
                delay(450L)
                if (p.held || b.held) return@launch
                val cx = (p.x + b.x) * 0.5f
                val cy = maxOf(p.y, b.y) + p.r * 0.25f
                _toyState.value = BuddyToyState(
                    active = true,
                    kind = BuddyToyKind.COOKIE_TREAT,
                    x = cx,
                    y = cy,
                    radiusDp = 15f,
                    biteStage = 0
                )
                p.say("Here, let's share a cookie! 🍪✨", 2.2f)
                p.startTrick(Trick.EAT)
                delay(350L)
                if (!b.held) {
                    b.setMood(Mood.LOVE, 2.6f)
                    b.startTrick(Trick.EAT)
                    b.burst(P_HEART, 3)
                }
                delay(750L)
                _toyState.value = _toyState.value.copy(biteStage = 1)
                delay(750L)
                _toyState.value = _toyState.value.copy(biteStage = 2)
                delay(650L)
            } finally {
                _toyState.value = BuddyToyState()
            }
        }
    }

    private fun runComfortSequence(p: PetSim, b: PetSim) {
        activeSequenceJob = scope.launch {
            moveNearEachOther(p, b, gap = (p.r + b.r) * 1.15f)
            delay(450L)
            if (p.held || b.held) return@launch
            b.setMood(Mood.LOVE, 2.4f)
            b.burst(P_HEART, 4)
            b.say("Hey, are you okay? *pat pat* 💕", 2.3f)
        }
    }

    private suspend fun movePairTo(
        p: PetSim, px: Float, py: Float,
        b: PetSim, bx: Float, by: Float,
        speed: Float,
        maxWaitMs: Long
    ) {
        var elapsed = 0L
        while (elapsed < maxWaitMs) {
            if (p.held || b.held) return
            val dp = hypot(px - p.x, py - p.y)
            val db = hypot(bx - b.x, by - b.y)
            if (dp < 14f * p.d && db < 14f * b.d) break
            if (dp >= 10f * p.d) steerToward(p, px, py, speed) else { p.vx = 0f; p.vy = 0f }
            if (db >= 10f * b.d) steerToward(b, bx, by, speed) else { b.vx = 0f; b.vy = 0f }
            delay(32L)
            elapsed += 32L
        }
    }

    private fun moveNearEachOther(p: PetSim, b: PetSim, gap: Float) {
        val dir = if (b.x >= p.x) 1f else -1f
        val targetX = (p.x + dir * gap).coerceIn(b.r * 1.4f, maxOf(b.r * 1.4f, b.boundsW - b.r * 1.4f))
        val targetY = p.y.coerceIn(b.r * 2.0f, maxOf(b.r * 2.0f, b.boundsH - b.r * 1.6f))
        approach(b, targetX, targetY, speed = 155f)
    }

    private fun steerToward(actor: PetSim, tx: Float, ty: Float, speed: Float) {
        val dx = tx - actor.x
        val dy = ty - actor.y
        val dist = hypot(dx, dy)
        if (dist < 3f) {
            actor.vx = 0f
            actor.vy = 0f
            return
        }
        val s = minOf(speed * actor.d, dist * 4.5f)
        actor.vx = dx / dist * s
        actor.vy = dy / dist * s
    }

    private fun approach(actor: PetSim, tx: Float, ty: Float, speed: Float) {
        val dx = tx - actor.x
        val dy = ty - actor.y
        val dist = hypot(dx, dy)
        if (dist < 4f) return
        val s = minOf(speed * actor.d, dist * 2.4f)
        actor.vx = dx / dist * s
        actor.vy = dy / dist * s
        if (abs(dx) > 25f * actor.d && actor.hop >= -2f * actor.d) {
            actor.jump(120f)
        }
    }
}
