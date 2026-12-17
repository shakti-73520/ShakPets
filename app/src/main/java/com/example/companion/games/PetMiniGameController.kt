/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.games

import com.example.companion.sound.PetSoundEngine
import com.example.companion.sound.PetSoundEvent
import com.example.pet.Mood
import com.example.pet.P_CONFETTI
import com.example.pet.P_SPARKLE
import com.example.pet.PetSim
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
import kotlin.random.Random

enum class MiniGameKind(val title: String, val emoji: String) {
    NONE("", ""),
    TIC_TAC_TOE("Tic-Tac-Toe", "❌"),
    PET_RUNNER("Pet Runner", "🐾"),
    FLAPPY_PET("Flappy Pet", "🐦"),
    MEMORY_GRID("Memory Grid", "🧠")
}

enum class MemoryGridPhase {
    MEMORISE,
    FIND,
    REVEALED
}

data class RunnerObstacle(
    val x: Float,
    val widthDp: Float,
    val heightDp: Float,
    val isFlying: Boolean = false
)

data class FlappyPipe(
    val x: Float,
    val gapCenterY: Float,
    val gapHalfH: Float,
    val widthDp: Float = 40f,
    val passed: Boolean = false
)

data class MiniGameState(
    val active: Boolean = false,
    val kind: MiniGameKind = MiniGameKind.NONE,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val gameOver: Boolean = false,
    val statusText: String = "",
    // Tic-Tac-Toe state (0=empty, 1=You X, 2=Pet O)
    val tttBoard: List<Int> = List(9) { 0 },
    val tttUserTurn: Boolean = true,
    val tttWinLine: List<Int> = emptyList(),
    val tttUserWins: Int = 0,
    val tttPetWins: Int = 0,
    val tttPetHandCell: Int = -1,
    // Compact Arena dimensions (px, full-width horizontal strip, vertically draggable)
    val arenaLeft: Float = 0f,
    val arenaTop: Float = 0f,
    val arenaWidth: Float = 0f,
    val arenaHeight: Float = 0f,
    // Pet Runner state (local arena coordinates)
    val runnerGroundY: Float = 0f,
    val runnerObstacles: List<RunnerObstacle> = emptyList(),
    val runnerScrollPx: Float = 0f,
    // Flappy Pet state (local arena coordinates)
    val flappyPipes: List<FlappyPipe> = emptyList(),
    val flappyWaitingStart: Boolean = false,
    // Pet Memory Grid state
    val memNumbers: List<Int> = emptyList(),
    val memPhase: MemoryGridPhase = MemoryGridPhase.MEMORISE,
    val memLevel: Int = 1,
    val memCountdownSec: Int = 5,
    val memTargetNumber: Int = 0,
    val memCorrectCell: Int = -1,
    val memSelectedCell: Int = -1,
    val memMischiefCell: Int = -1,
    val memWonRound: Boolean = false
)

/**
 * Interactive mini-games controller using the live floating [PetSim]:
 * 1) Tic-Tac-Toe (Smart Minimax Pet AI + animated pet paw placing O)
 * 2) Pet Runner (Chrome Dino-style physics in a compact floating arena)
 * 3) Flappy Pet (Real Flappy Bird gravity/flap/reachable-pipe physics in a compact floating arena)
 */
internal class PetMiniGameController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var gameJob: Job? = null

    private var sim: PetSim? = null
    private val _state = MutableStateFlow(MiniGameState())
    val state: StateFlow<MiniGameState> = _state.asStateFlow()

    private var bestRunner = 0
    private var bestFlappy = 0
    private var bestMemory = 0
    private var memoryLevelCount = 1
    private var memoryStreakCount = 0
    private var tttUserWinsCount = 0
    private var tttPetWinsCount = 0

    // Local physics state for Runner & Flappy
    private var runnerLocalY = 0f
    private var runnerVelY = 0f
    private var flappyLocalY = 0f
    private var flappyVelY = 0f
    private var flappyStarted = false
    private var runnerPetLocalX = 0f
    private var flappyPetLocalX = 0f

    fun attachSim(primary: PetSim?) {
        sim = primary
        if (primary == null) stopGame()
    }

    fun startGame(kind: MiniGameKind) {
        val s = sim ?: return
        gameJob?.cancel()
        s.wakeForCompanion()
        s.positionLocked = false
        s.videoMode = false
        s.inMiniGame = kind != MiniGameKind.NONE
        s.vx = 0f
        s.vy = 0f
        s.hop = 0f
        s.hopV = 0f
        when (kind) {
            MiniGameKind.TIC_TAC_TOE -> launchTicTacToe(s)
            MiniGameKind.PET_RUNNER -> launchPetRunner(s)
            MiniGameKind.FLAPPY_PET -> launchFlappyPet(s)
            MiniGameKind.MEMORY_GRID -> launchMemoryGrid(s, resetProgress = true)
            MiniGameKind.NONE -> stopGame()
        }
    }

    fun stopGame() {
        gameJob?.cancel()
        gameJob = null
        sim?.let { s ->
            s.inMiniGame = false
            s.tilt.v = 0f
            s.hop = 0f
            s.hopV = 0f
        }
        _state.value = MiniGameState()
    }

    // ---- Tic-Tac-Toe (Smart Minimax Pet AI + Animated Paw) ----

    private fun launchTicTacToe(s: PetSim) {
        s.setMood(Mood.HAPPY, 2.5f)
        if (s.boundsW > 0f && s.boundsH > 0f) {
            // Park pet neatly above the centered 3x3 board so it watches & reaches down
            s.x = s.boundsW * 0.5f
            s.y = (s.boundsH * 0.23f).coerceIn(s.r * 2.0f, s.boundsH * 0.32f)
        }
        _state.value = MiniGameState(
            active = true,
            kind = MiniGameKind.TIC_TAC_TOE,
            streak = tttUserWinsCount,
            bestStreak = tttPetWinsCount,
            tttBoard = List(9) { 0 },
            tttUserTurn = true,
            tttWinLine = emptyList(),
            tttUserWins = tttUserWinsCount,
            tttPetWins = tttPetWinsCount,
            tttPetHandCell = -1,
            statusText = "Your turn (❌)! Tap a square!"
        )
    }

    fun onTttCellTap(index: Int) {
        val cur = _state.value
        val s = sim ?: return
        if (!cur.active || cur.kind != MiniGameKind.TIC_TAC_TOE || cur.gameOver || !cur.tttUserTurn) return
        if (index !in 0..8 || cur.tttBoard[index] != 0) return

        val nextBoard = cur.tttBoard.toMutableList().apply { this[index] = 1 }
        PetSoundEngine.play(s.petKind, PetSoundEvent.TAP)

        val userWin = findTttWinLine(nextBoard, 1)
        if (userWin != null) {
            tttUserWinsCount++
            s.setMood(Mood.SURPRISED, 2.0f)
            s.jump(160f)
            _state.value = cur.copy(
                tttBoard = nextBoard,
                tttUserTurn = false,
                tttWinLine = userWin,
                tttUserWins = tttUserWinsCount,
                streak = tttUserWinsCount,
                gameOver = true,
                statusText = "You win! 🎉 Rematch?"
            )
            return
        }
        if (nextBoard.none { it == 0 }) {
            _state.value = cur.copy(
                tttBoard = nextBoard,
                tttUserTurn = false,
                gameOver = true,
                statusText = "It's a draw! 🤝"
            )
            return
        }

        _state.value = cur.copy(
            tttBoard = nextBoard,
            tttUserTurn = false,
            statusText = "Pet is thinking… 🤔"
        )

        gameJob?.cancel()
        gameJob = scope.launch {
            delay(360L)
            val boardNow = _state.value.tttBoard.toMutableList()
            val aiMove = pickBestTttMove(boardNow)
            if (aiMove in 0..8 && boardNow[aiMove] == 0) {
                // Pet leans toward column & reaches its paw onto the chosen square!
                val col = aiMove % 3
                s.tilt.vel += (col - 1) * 90f
                s.squash.vel += 2.6f
                _state.value = _state.value.copy(
                    tttPetHandCell = aiMove,
                    statusText = "Pet places ⭕!"
                )
                delay(340L)
                boardNow[aiMove] = 2
                s.jump(115f)
                PetSoundEngine.play(s.petKind, PetSoundEvent.SPECIAL_MOVE)
            }
            val petWin = findTttWinLine(boardNow, 2)
            if (petWin != null) {
                tttPetWinsCount++
                s.setMood(Mood.LOVE, 2.4f)
                s.jump(215f)
                s.burst(P_SPARKLE, 6)
                PetSoundEngine.play(s.petKind, PetSoundEvent.GOAL_CHEER)
                _state.value = _state.value.copy(
                    tttBoard = boardNow,
                    tttUserTurn = false,
                    tttWinLine = petWin,
                    tttPetWins = tttPetWinsCount,
                    bestStreak = tttPetWinsCount,
                    tttPetHandCell = -1,
                    gameOver = true,
                    statusText = "Pet wins! 🏆⭕"
                )
            } else if (boardNow.none { it == 0 }) {
                _state.value = _state.value.copy(
                    tttBoard = boardNow,
                    tttUserTurn = false,
                    tttPetHandCell = -1,
                    gameOver = true,
                    statusText = "Draw! Good game! 🤝"
                )
            } else {
                _state.value = _state.value.copy(
                    tttBoard = boardNow,
                    tttUserTurn = true,
                    tttPetHandCell = -1,
                    statusText = "Your turn (❌)!"
                )
            }
        }
    }

    private fun pickBestTttMove(board: List<Int>): Int {
        var bestScore = Int.MIN_VALUE
        val bestMoves = mutableListOf<Int>()
        for (i in 0..8) {
            if (board[i] == 0) {
                val copy = board.toMutableList().apply { this[i] = 2 }
                val score = minimaxTtt(copy, isMax = false, depth = 0)
                if (score > bestScore) {
                    bestScore = score
                    bestMoves.clear()
                    bestMoves.add(i)
                } else if (score == bestScore) {
                    bestMoves.add(i)
                }
            }
        }
        return bestMoves.randomOrNull() ?: board.indexOfFirst { it == 0 }
    }

    private fun minimaxTtt(board: MutableList<Int>, isMax: Boolean, depth: Int): Int {
        if (findTttWinLine(board, 2) != null) return 10 - depth
        if (findTttWinLine(board, 1) != null) return depth - 10
        if (board.none { it == 0 }) return 0

        if (isMax) {
            var best = Int.MIN_VALUE
            for (i in 0..8) {
                if (board[i] == 0) {
                    board[i] = 2
                    best = maxOf(best, minimaxTtt(board, false, depth + 1))
                    board[i] = 0
                }
            }
            return best
        } else {
            var best = Int.MAX_VALUE
            for (i in 0..8) {
                if (board[i] == 0) {
                    board[i] = 1
                    best = minOf(best, minimaxTtt(board, true, depth + 1))
                    board[i] = 0
                }
            }
            return best
        }
    }

    private fun findTttWinLine(b: List<Int>, player: Int): List<Int>? {
        val lines = listOf(
            listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8),
            listOf(0, 3, 6), listOf(1, 4, 7), listOf(2, 5, 8),
            listOf(0, 4, 8), listOf(2, 4, 6)
        )
        return lines.firstOrNull { (a, c, d) -> b[a] == player && b[c] == player && b[d] == player }
    }

    fun onArenaDrag(dy: Float) {
        val cur = _state.value
        val s = sim ?: return
        if (!cur.active || cur.arenaHeight <= 0f) return
        val minT = 24f * s.d
        val maxT = (s.boundsH - cur.arenaHeight - 24f * s.d).coerceAtLeast(minT)
        val nextT = (cur.arenaTop + dy).coerceIn(minT, maxT)
        _state.value = cur.copy(arenaTop = nextT)
        if (cur.kind == MiniGameKind.PET_RUNNER) {
            s.y = nextT + runnerLocalY
        } else if (cur.kind == MiniGameKind.FLAPPY_PET) {
            s.y = nextT + flappyLocalY
        }
    }

    // ---- Pet Runner (Chrome Dino-style crisp physics in full-width transparent arena) ----

    fun onRunnerJump() {
        val cur = _state.value
        val s = sim ?: return
        if (!cur.active || cur.kind != MiniGameKind.PET_RUNNER || cur.gameOver) return
        val groundFootY = cur.runnerGroundY - s.r * 0.72f
        if (runnerLocalY >= groundFootY - 6f * s.d) {
            runnerVelY = -560f * s.d
            s.squash.vel -= 3.2f
            PetSoundEngine.play(s.petKind, PetSoundEvent.JUMP)
        }
    }

    private fun launchPetRunner(s: PetSim) {
        val screenW = s.boundsW.coerceAtLeast(320f)
        val screenH = s.boundsH.coerceAtLeast(420f)
        val arenaW = screenW
        val arenaH = 220f * s.d
        val arenaL = 0f
        val arenaT = (screenH - arenaH) * 0.44f
        val groundY = arenaH - 24f * s.d
        runnerPetLocalX = (62f * s.d).coerceAtLeast(s.r * 1.15f)
        runnerLocalY = groundY - s.r * 0.72f
        runnerVelY = 0f

        s.x = arenaL + runnerPetLocalX
        s.y = arenaT + runnerLocalY
        s.setMood(Mood.HAPPY, 5.0f)

        val obstacles = mutableListOf<RunnerObstacle>()
        var scrollPx = 0f
        var scoreTicks = 0
        var nextGapPx = 190f * s.d

        _state.value = MiniGameState(
            active = true,
            kind = MiniGameKind.PET_RUNNER,
            streak = 0,
            bestStreak = bestRunner,
            gameOver = false,
            arenaLeft = arenaL,
            arenaTop = arenaT,
            arenaWidth = arenaW,
            arenaHeight = arenaH,
            runnerGroundY = groundY,
            runnerObstacles = emptyList(),
            statusText = "Tap arena to jump! 🐾"
        )

        gameJob = scope.launch {
            val gravity = 1850f * s.d
            val groundFootY = groundY - s.r * 0.72f
            while (isActive) {
                val dt = 0.016f
                scoreTicks++
                val score = scoreTicks / 6
                if (score > bestRunner) bestRunner = score

                runnerVelY += gravity * dt
                runnerLocalY += runnerVelY * dt
                if (runnerLocalY >= groundFootY) {
                    runnerLocalY = groundFootY
                    runnerVelY = 0f
                }

                val curT = _state.value.arenaTop
                s.x = arenaL + runnerPetLocalX
                s.y = curT + runnerLocalY
                s.tilt.v = if (runnerLocalY < groundFootY - 2f) -8f else 0f

                val speed = (225f + (score * 2.2f).coerceAtMost(215f)) * s.d
                scrollPx += speed * dt
                nextGapPx -= speed * dt

                val iter = obstacles.listIterator()
                while (iter.hasNext()) {
                    val ob = iter.next()
                    val nx = ob.x - speed * dt
                    if (nx < -40f * s.d) iter.remove() else iter.set(ob.copy(x = nx))
                }
                if (nextGapPx <= 0f) {
                    val isFly = score >= 15 && Random.nextFloat() < 0.25f
                    val obW = if (isFly) 28f else (18f + Random.nextFloat() * 10f)
                    val obH = if (isFly) 18f else (26f + Random.nextFloat() * 16f)
                    obstacles.add(RunnerObstacle(x = arenaW + 24f * s.d, widthDp = obW, heightDp = obH, isFlying = isFly))
                    nextGapPx = (185f + Random.nextFloat() * 135f) * s.d
                }

                val petFeet = runnerLocalY + s.r * 0.56f
                val petHead = runnerLocalY - s.r * 0.52f
                val petL = runnerPetLocalX - s.r * 0.42f
                val petR = runnerPetLocalX + s.r * 0.42f
                var hit = false
                for (ob in obstacles) {
                    val hw = ob.widthDp * 0.42f * s.d
                    val obL = ob.x - hw
                    val obR = ob.x + hw
                    val obB = if (ob.isFlying) groundY - 42f * s.d else groundY
                    val obT = obB - ob.heightDp * s.d
                    if (petR > obL && petL < obR && petFeet > obT && petHead < obB) {
                        hit = true
                        break
                    }
                }

                if (hit) {
                    s.setMood(Mood.DIZZY, 2.0f)
                    s.strong()
                    s.burst(P_CONFETTI, 6)
                    PetSoundEngine.play(s.petKind, PetSoundEvent.PLAY_FIGHT_BUMP)
                    _state.value = _state.value.copy(
                        streak = score,
                        bestStreak = bestRunner,
                        gameOver = true,
                        runnerObstacles = obstacles.toList(),
                        runnerScrollPx = scrollPx,
                        statusText = "Bonk! Score: $score 🐾"
                    )
                    break
                }

                _state.value = _state.value.copy(
                    streak = score,
                    bestStreak = bestRunner,
                    runnerObstacles = obstacles.toList(),
                    runnerScrollPx = scrollPx
                )
                delay(16L)
            }
        }
    }

    // ---- Flappy Pet (Hover until 1st tap, real Flappy Bird physics & guaranteed-reachable pipe gaps) ----

    fun onFlappyFlap() {
        val cur = _state.value
        val s = sim ?: return
        if (!cur.active || cur.kind != MiniGameKind.FLAPPY_PET || cur.gameOver) return
        if (!flappyStarted) {
            flappyStarted = true
            _state.value = cur.copy(flappyWaitingStart = false, statusText = "Keep tapping! 🐦")
        }
        flappyVelY = -340f * s.d
        s.squash.vel -= 2.4f
        PetSoundEngine.play(s.petKind, PetSoundEvent.JUMP)
    }

    private fun launchFlappyPet(s: PetSim) {
        val screenW = s.boundsW.coerceAtLeast(320f)
        val screenH = s.boundsH.coerceAtLeast(420f)
        val arenaW = screenW
        val arenaH = 265f * s.d
        val arenaL = 0f
        val arenaT = (screenH - arenaH) * 0.44f

        flappyPetLocalX = (74f * s.d).coerceAtLeast(s.r * 1.15f)
        flappyLocalY = arenaH * 0.50f
        flappyVelY = 0f
        flappyStarted = false

        s.x = arenaL + flappyPetLocalX
        s.y = arenaT + flappyLocalY
        s.setMood(Mood.HAPPY, 5.0f)

        val pipes = mutableListOf<FlappyPipe>()
        var score = 0
        val gapHalf = 62f * s.d // 124dp generous gap
        var lastGapCenter = arenaH * 0.5f

        _state.value = MiniGameState(
            active = true,
            kind = MiniGameKind.FLAPPY_PET,
            streak = 0,
            bestStreak = bestFlappy,
            gameOver = false,
            arenaLeft = arenaL,
            arenaTop = arenaT,
            arenaWidth = arenaW,
            arenaHeight = arenaH,
            flappyPipes = emptyList(),
            flappyWaitingStart = true,
            statusText = "Tap arena to start & flap! 🐦"
        )

        gameJob = scope.launch {
            val gravity = 980f * s.d
            val minY = 22f * s.d
            val maxY = arenaH - 22f * s.d
            var nextPipeDist = 30f * s.d
            var hoverT = 0f
            while (isActive) {
                val dt = 0.016f
                val curT = _state.value.arenaTop
                if (!flappyStarted) {
                    hoverT += dt
                    val hoverOffset = kotlin.math.sin(hoverT * 5f) * 6f * s.d
                    s.x = arenaL + flappyPetLocalX
                    s.y = curT + flappyLocalY + hoverOffset
                    s.tilt.v = 0f
                    delay(16L)
                    continue
                }

                flappyVelY = (flappyVelY + gravity * dt).coerceAtMost(460f * s.d)
                flappyLocalY += flappyVelY * dt

                s.x = arenaL + flappyPetLocalX
                s.y = curT + flappyLocalY.coerceIn(minY, maxY)
                s.tilt.v = (flappyVelY / (16f * s.d)).coerceIn(-25f, 34f)

                val speed = (160f + (score * 3.2f).coerceAtMost(95f)) * s.d
                nextPipeDist -= speed * dt
                if (nextPipeDist <= 0f) {
                    val minCenter = gapHalf + 24f * s.d
                    val maxCenter = arenaH - gapHalf - 24f * s.d
                    val delta = (Random.nextFloat() * 2f - 1f) * 68f * s.d
                    val nextCenter = (lastGapCenter + delta).coerceIn(minCenter, maxCenter)
                    lastGapCenter = nextCenter
                    pipes.add(FlappyPipe(x = arenaW + 26f * s.d, gapCenterY = nextCenter, gapHalfH = gapHalf))
                    nextPipeDist = 195f * s.d
                }

                val iter = pipes.listIterator()
                var hit = flappyLocalY <= minY || flappyLocalY >= maxY
                while (iter.hasNext()) {
                    val p = iter.next()
                    var np = p.copy(x = p.x - speed * dt)
                    if (!np.passed && np.x < flappyPetLocalX) {
                        np = np.copy(passed = true)
                        score++
                        if (score > bestFlappy) bestFlappy = score
                        s.burst(P_SPARKLE, 3)
                        PetSoundEngine.play(s.petKind, PetSoundEvent.TAP)
                    }
                    val hw = np.widthDp * 0.42f * s.d
                    val petR = (s.r * 0.40f).coerceAtMost(20f * s.d)
                    if (flappyPetLocalX + petR > np.x - hw && flappyPetLocalX - petR < np.x + hw) {
                        if (flappyLocalY - petR < np.gapCenterY - np.gapHalfH || flappyLocalY + petR > np.gapCenterY + np.gapHalfH) {
                            hit = true
                        }
                    }
                    if (np.x < -45f * s.d) iter.remove() else iter.set(np)
                }

                if (hit) {
                    s.setMood(Mood.DIZZY, 2.0f)
                    s.strong()
                    s.burst(P_CONFETTI, 7)
                    PetSoundEngine.play(s.petKind, PetSoundEvent.PLAY_FIGHT_BUMP)
                    _state.value = _state.value.copy(
                        streak = score,
                        bestStreak = bestFlappy,
                        gameOver = true,
                        flappyPipes = pipes.toList(),
                        statusText = "Crashed! Score: $score 🐦"
                    )
                    break
                }

                _state.value = _state.value.copy(
                    streak = score,
                    bestStreak = bestFlappy,
                    flappyPipes = pipes.toList()
                )
                delay(16L)
            }
        }
    }

    // ---- Pet Memory Grid (3x3, Level 1=5s, Level 2=4s, Level 3+=3s, with Pet Mischief!) ----

    private fun launchMemoryGrid(s: PetSim, resetProgress: Boolean) {
        if (resetProgress) {
            memoryLevelCount = 1
            memoryStreakCount = 0
        }
        val level = memoryLevelCount.coerceIn(1, 3)
        val memoriseSec = when (level) {
            1 -> 5
            2 -> 4
            else -> 3
        }
        val shuffled = (1..9).shuffled()
        val targetNumber = Random.nextInt(1, 10)
        val correctCell = shuffled.indexOf(targetNumber)

        if (s.boundsW > 0f && s.boundsH > 0f) {
            s.x = s.boundsW * 0.5f
            s.y = (s.boundsH * 0.22f).coerceIn(s.r * 2.0f, s.boundsH * 0.30f)
        }
        s.setMood(Mood.HAPPY, 4.0f)
        s.say("Can you remember? 😏", 1.8f)

        _state.value = MiniGameState(
            active = true,
            kind = MiniGameKind.MEMORY_GRID,
            streak = memoryStreakCount,
            bestStreak = bestMemory,
            gameOver = false,
            memNumbers = shuffled,
            memPhase = MemoryGridPhase.MEMORISE,
            memLevel = level,
            memCountdownSec = memoriseSec,
            memTargetNumber = targetNumber,
            memCorrectCell = correctCell,
            memSelectedCell = -1,
            memMischiefCell = -1,
            memWonRound = false,
            statusText = "Lv.$level • Memorise in ${memoriseSec}s!"
        )

        gameJob = scope.launch {
            for (sec in memoriseSec downTo 1) {
                _state.value = _state.value.copy(
                    memCountdownSec = sec,
                    statusText = "Lv.$level • Memorise: $sec"
                )
                PetSoundEngine.play(s.petKind, PetSoundEvent.TAP)
                s.tilt.vel += (if (sec % 2 == 0) 1f else -1f) * 35f
                delay(1_000L)
            }

            // Phase 2: Hide all 9 numbers simultaneously & start Pet Mischief!
            val wrongCandidates = (0..8).filter { it != correctCell }
            val showMischief = wrongCandidates.isNotEmpty() && Random.nextFloat() < 0.72f
            val mischiefCell = if (showMischief) wrongCandidates.random() else -1

            s.setMood(Mood.ANGRY, 1.4f) // Suspicious squinting expression
            if (mischiefCell >= 0) {
                val col = mischiefCell % 3
                s.tilt.vel += (col - 1) * 95f
                s.say(
                    listOf(
                        "Psst… definitely that one! 😏",
                        "Trust me, it's right there! 🤫",
                        "100% sure it's this tile! 😜"
                    ).random(),
                    2.2f
                )
            } else {
                s.say("Hmm… forgot already? 👀", 1.8f)
            }

            _state.value = _state.value.copy(
                memPhase = MemoryGridPhase.FIND,
                memCountdownSec = 0,
                memMischiefCell = mischiefCell,
                statusText = "Where was number $targetNumber?"
            )
        }
    }

    fun onMemoryCellTap(index: Int) {
        val cur = _state.value
        val s = sim ?: return
        if (!cur.active || cur.kind != MiniGameKind.MEMORY_GRID || cur.memPhase != MemoryGridPhase.FIND) return
        if (index !in 0..8) return

        gameJob?.cancel()
        val won = index == cur.memCorrectCell
        if (won) {
            memoryStreakCount++
            if (memoryStreakCount > bestMemory) bestMemory = memoryStreakCount
            if (memoryLevelCount < 3) memoryLevelCount++
            s.setMood(Mood.SURPRISED, 2.2f)
            s.jump(165f)
            s.burst(P_SPARKLE, 6)
            PetSoundEngine.play(s.petKind, PetSoundEvent.TAP)
            s.say("Whoa! You beat my trick! 😲✨", 2.0f)
            _state.value = cur.copy(
                memPhase = MemoryGridPhase.REVEALED,
                memSelectedCell = index,
                memWonRound = true,
                streak = memoryStreakCount,
                bestStreak = bestMemory,
                gameOver = false,
                statusText = "Correct! Number ${cur.memTargetNumber} found! ✨"
            )
            gameJob = scope.launch {
                delay(1_350L)
                launchMemoryGrid(s, resetProgress = false)
            }
        } else {
            s.setMood(Mood.LOVE, 2.5f)
            s.jump(215f)
            s.burst(P_CONFETTI, 8)
            PetSoundEngine.play(s.petKind, PetSoundEvent.GOAL_CHEER)
            s.say("Haha! Gotcha! 😜🎉", 2.2f)
            _state.value = cur.copy(
                memPhase = MemoryGridPhase.REVEALED,
                memSelectedCell = index,
                memWonRound = false,
                streak = memoryStreakCount,
                bestStreak = bestMemory,
                gameOver = true,
                statusText = "Gotcha! ${cur.memTargetNumber} was at the green tile!"
            )
        }
    }
}
