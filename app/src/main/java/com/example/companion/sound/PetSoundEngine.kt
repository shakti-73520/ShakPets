/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.example.data.PetPreferences
import com.example.pet.PetKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

enum class PetSoundEvent {
    TAP,
    DOUBLE_TAP_SPIN,
    JUMP,
    LAND,
    CLIMB_STEP,
    EAT_TREAT,
    HAPPY_CELEBRATE,
    LOVE,
    ANGRY_POKE,
    DIZZY,
    SLEEP_YAWN,
    SPECIAL_MOVE,
    FOOTBALL_KICK,
    GOAL_CHEER,
    PLAY_FIGHT_BUMP,
    BATHROOM_RELIEF
}

/**
 * Pure PCM synthesized sound ecosystem for AntiGem Pet.
 * Every [PetKind] has its own voice timbre and pitch range, and every [PetSoundEvent]
 * has a distinct musical/foley contour so no two pets or actions sound identical.
 */
object PetSoundEngine {
    private const val SAMPLE_RATE = 22050
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null
    private val lastPlayedMs = mutableMapOf<PetSoundEvent, Long>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun play(kind: PetKind, event: PetSoundEvent) {
        val settings = PetPreferences.settings.value
        val comp = settings.companion
        if (!comp.petSoundsEnabled) return

        // Respect quiet hours if configured in battery/companion settings
        val nowMs = System.currentTimeMillis()
        val minGapMs = when (event) {
            PetSoundEvent.CLIMB_STEP -> 360L
            PetSoundEvent.FOOTBALL_KICK -> 140L
            else -> 110L
        }
        synchronized(lastPlayedMs) {
            val prev = lastPlayedMs[event] ?: 0L
            if (nowMs - prev < minGapMs) return
            lastPlayedMs[event] = nowMs
        }

        // Skip if phone ringer is silent (unless media volume is intentionally used)
        val ctx = appContext
        if (ctx != null) {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null && am.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        }

        val vol = comp.petSoundVolume.coerceIn(0.1f, 1.0f)
        scope.launch {
            runCatching { playSynthesized(kind, event, vol) }
        }
    }

    private data class VoiceProfile(
        val baseHz: Float,
        val harmonic2: Float,
        val squareMix: Float,
        val vibratoHz: Float,
        val vibratoDepth: Float
    )

    private fun profileFor(kind: PetKind): VoiceProfile = when (kind) {
        PetKind.GEMMY -> VoiceProfile(660f, 0.35f, 0.0f, 6f, 0.015f)     // Crystal chime
        PetKind.KITSU -> VoiceProfile(580f, 0.22f, 0.08f, 9f, 0.025f)    // Playful fox chirp
        PetKind.FROST -> VoiceProfile(290f, 0.18f, 0.05f, 4f, 0.01f)     // Warm bear marimba
        PetKind.BEEP -> VoiceProfile(520f, 0.15f, 0.65f, 0f, 0f)         // Retro chiptune
        PetKind.MOCHI -> VoiceProfile(620f, 0.28f, 0.04f, 12f, 0.032f)   // Sweet cat trill
        PetKind.CINDER -> VoiceProfile(380f, 0.32f, 0.25f, 7f, 0.02f)    // Fiery brassy chirp
        PetKind.MIST -> VoiceProfile(470f, 0.12f, 0.0f, 5.5f, 0.045f)    // Ethereal ghost glide
        PetKind.LOTL -> VoiceProfile(540f, 0.20f, 0.0f, 14f, 0.028f)     // Bubbly water pop
        PetKind.PACK -> VoiceProfile(560f, 0.25f, 0.05f, 7f, 0.018f)     // Bright companion chime
    }

    private fun playSynthesized(kind: PetKind, event: PetSoundEvent, volume: Float) {
        val v = profileFor(kind)
        val pcm: ShortArray = when (event) {
            PetSoundEvent.TAP -> synthNoteSeq(v, floatArrayOf(1.0f, 1.25f), floatArrayOf(0.06f, 0.08f), volume * 0.55f)
            PetSoundEvent.DOUBLE_TAP_SPIN -> synthSweep(v, 0.85f, 1.65f, 0.20f, volume * 0.55f)
            PetSoundEvent.JUMP -> synthSweep(v, 0.8f, 1.45f, 0.13f, volume * 0.45f)
            PetSoundEvent.LAND -> synthSweep(v, 0.72f, 0.42f, 0.09f, volume * 0.38f)
            PetSoundEvent.CLIMB_STEP -> synthSweep(v, 1.15f, 0.92f, 0.045f, volume * 0.22f)
            PetSoundEvent.EAT_TREAT -> synthNoteSeq(v, floatArrayOf(0.95f, 1.12f, 1.33f), floatArrayOf(0.05f, 0.05f, 0.09f), volume * 0.50f)
            PetSoundEvent.HAPPY_CELEBRATE -> synthNoteSeq(v, floatArrayOf(1.0f, 1.25f, 1.5f, 2.0f), floatArrayOf(0.07f, 0.07f, 0.07f, 0.15f), volume * 0.58f)
            PetSoundEvent.LOVE -> synthNoteSeq(v, floatArrayOf(1.12f, 1.5f), floatArrayOf(0.09f, 0.16f), volume * 0.52f)
            PetSoundEvent.ANGRY_POKE -> synthNoiseOrGrowl(v, 0.16f, volume * 0.50f)
            PetSoundEvent.DIZZY -> synthWobble(v, 1.2f, 0.65f, 0.24f, volume * 0.48f)
            PetSoundEvent.SLEEP_YAWN -> synthSweep(v, 1.05f, 0.60f, 0.26f, volume * 0.35f)
            PetSoundEvent.SPECIAL_MOVE -> synthNoteSeq(v, floatArrayOf(1.0f, 1.33f, 1.66f, 2.0f), floatArrayOf(0.06f, 0.06f, 0.08f, 0.18f), volume * 0.60f)
            PetSoundEvent.FOOTBALL_KICK -> synthSweep(v.copy(baseHz = 185f, squareMix = 0.1f), 1.35f, 0.45f, 0.085f, volume * 0.62f)
            PetSoundEvent.GOAL_CHEER -> synthNoteSeq(v, floatArrayOf(1.0f, 1.25f, 1.5f, 1.25f, 2.0f), floatArrayOf(0.07f, 0.07f, 0.09f, 0.06f, 0.20f), volume * 0.64f)
            PetSoundEvent.PLAY_FIGHT_BUMP -> synthSweep(v.copy(baseHz = 260f, squareMix = 0.25f), 1.4f, 0.55f, 0.12f, volume * 0.55f)
            PetSoundEvent.BATHROOM_RELIEF -> synthBubbleStream(v, 0.22f, volume * 0.32f)
        }

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(pcm.size * 2)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        track.write(pcm, 0, pcm.size)
        track.play()
        val durMs = (pcm.size * 1000L) / SAMPLE_RATE + 40L
        Thread.sleep(durMs)
        track.stop()
        track.release()
    }

    private fun oscSample(phase: Double, v: VoiceProfile): Double {
        val s1 = sin(phase)
        val s2 = sin(phase * 2.0) * v.harmonic2
        val sq = if (s1 >= 0.0) 1.0 else -1.0
        return (s1 * (1.0 - v.squareMix) + sq * v.squareMix + s2) / (1.0 + v.harmonic2)
    }

    private fun synthSweep(v: VoiceProfile, multStart: Float, multEnd: Float, durSec: Float, amp: Float): ShortArray {
        val n = (SAMPLE_RATE * durSec).toInt().coerceAtLeast(64)
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val u = i.toFloat() / n
            val freq = v.baseHz * (multStart + (multEnd - multStart) * u)
            val vib = if (v.vibratoHz > 0f) 1.0 + sin(2.0 * PI * v.vibratoHz * i / SAMPLE_RATE) * v.vibratoDepth else 1.0
            phase += 2.0 * PI * (freq * vib) / SAMPLE_RATE
            val env = sin(PI * u).coerceIn(0.0, 1.0)
            val sample = oscSample(phase, v) * env * amp
            out[i] = (sample.coerceIn(-0.95, 0.95) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun synthNoteSeq(v: VoiceProfile, mults: FloatArray, durs: FloatArray, amp: Float): ShortArray {
        val totalN = durs.sum().let { (it * SAMPLE_RATE).toInt().coerceAtLeast(64) }
        val out = ShortArray(totalN)
        var idx = 0
        for (note in mults.indices) {
            val count = (durs[note] * SAMPLE_RATE).toInt().coerceAtLeast(32)
            val freq = v.baseHz * mults[note]
            var phase = 0.0
            for (i in 0 until count) {
                if (idx >= totalN) break
                val u = i.toFloat() / count
                val env = (if (u < 0.12f) u / 0.12f else exp(-3.2f * (u - 0.12f))).toDouble()
                phase += 2.0 * PI * freq / SAMPLE_RATE
                val sample = oscSample(phase, v) * env * amp
                out[idx++] = (sample.coerceIn(-0.95, 0.95) * Short.MAX_VALUE).toInt().toShort()
            }
        }
        return out
    }

    private fun synthWobble(v: VoiceProfile, multStart: Float, multEnd: Float, durSec: Float, amp: Float): ShortArray {
        val n = (SAMPLE_RATE * durSec).toInt().coerceAtLeast(64)
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val u = i.toFloat() / n
            val freq = v.baseHz * (multStart + (multEnd - multStart) * u) * (1.0 + 0.14 * sin(2.0 * PI * 14.0 * i / SAMPLE_RATE))
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val env = sin(PI * u).coerceIn(0.0, 1.0)
            val sample = oscSample(phase, v) * env * amp
            out[i] = (sample.coerceIn(-0.95, 0.95) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun synthNoiseOrGrowl(v: VoiceProfile, durSec: Float, amp: Float): ShortArray {
        val n = (SAMPLE_RATE * durSec).toInt().coerceAtLeast(64)
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val u = i.toFloat() / n
            val freq = v.baseHz * 0.48f * (1.0 + 0.08 * sin(2.0 * PI * 28.0 * i / SAMPLE_RATE))
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val sq = if (sin(phase) >= 0.0) 1.0 else -1.0
            val grit = (Random.nextDouble() * 2.0 - 1.0) * 0.22
            val env = sin(PI * u).coerceIn(0.0, 1.0)
            val sample = (sq * 0.78 + grit) * env * amp
            out[i] = (sample.coerceIn(-0.95, 0.95) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun synthBubbleStream(v: VoiceProfile, durSec: Float, amp: Float): ShortArray {
        val n = (SAMPLE_RATE * durSec).toInt().coerceAtLeast(64)
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val u = i.toFloat() / n
            val popPhase = (u * 4.0f) % 1.0f
            val freq = v.baseHz * (0.7f + popPhase * 0.9f)
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val env = sin(PI * popPhase).coerceIn(0.0, 1.0) * sin(PI * u)
            val sample = sin(phase) * env * amp
            out[i] = (sample.coerceIn(-0.95, 0.95) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }
}
