/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.music

/**
 * Selectable dance personalities for the real-time Music & Dancing Engine.
 */
enum class DanceStyle(
    val id: String,
    val label: String,
    val description: String
) {
    AUTOMATIC("auto", "Automatic", "Selects movements & energy dynamically from the music"),
    CUTE_BOUNCE("cute", "Cute Bounce", "Adorable rhythmic hopping & cheerful bounce"),
    GROOVE("groove", "Groove", "Smooth left-right body sway & rhythmic head bob"),
    ENERGETIC("energetic", "Energetic", "Powerful jumps, spins & rapid beat moves"),
    DISCO("disco", "Disco", "Playful alternating side-to-side poses & sparkles"),
    KAWAII("kawaii", "Kawaii", "Tiny hops, sweet head tilts & heart bursts"),
    ROBOT("robot", "Robot", "Crisp mechanical beat-quantized snaps & pauses"),
    CRAZY("crazy", "Crazy Dance", "Expressive combos & signature drop flourishes");

    companion object {
        fun of(id: String?): DanceStyle = entries.firstOrNull { it.id == id } ?: AUTOMATIC
    }
}

enum class BeatSensitivity(
    val id: String,
    val label: String,
    val fluxMultiplier: Float
) {
    LOW("low", "Low", 1.62f),
    MEDIUM("medium", "Medium", 1.34f),
    HIGH("high", "High", 1.14f);

    companion object {
        fun of(id: String?): BeatSensitivity = entries.firstOrNull { it.id == id } ?: MEDIUM
    }
}

enum class DanceIntensity(
    val id: String,
    val label: String,
    val amplitudeScale: Float
) {
    GENTLE("gentle", "Gentle", 0.65f),
    NORMAL("normal", "Normal", 1.0f),
    ENERGETIC("energetic", "Energetic", 1.35f);

    companion object {
        fun of(id: String?): DanceIntensity = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class AudioAnalysisMode(
    val id: String,
    val label: String
) {
    AUTO("auto", "Automatic"),
    SUPPORTED_INTERNAL_AUDIO("internal", "Supported internal audio analysis"),
    MEDIA_STATE_FALLBACK("fallback", "Media-state fallback");

    companion object {
        fun of(id: String?): AudioAnalysisMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class MusicalEventType {
    REGULAR_BEAT,
    STRONG_KICK,
    BASS_HIT,
    SNARE,
    HI_HAT,
    MUSIC_DROP,
    BUILDUP_RISER,
    BASSLINE_GROOVE,
    QUIET_PASSAGE,
    CHORUS,
    BEAT_PAUSE,
    SONG_TRANSITION
}

enum class DanceMovement(val label: String) {
    SMALL_BOUNCE("Small Bounce"),
    DEEP_SQUASH_JUMP("Deep Squash Jump"),
    HEAVY_BASS_DROP("Heavy Bass Drop"),
    SNARE_SNAP("Snare Snap"),
    HI_HAT_TICK("Hi-Hat Accent"),
    ALTERNATING_SWAY("Left-Right Groove"),
    DROP_SPECIAL("Drop Signature Move"),
    BUILDUP_RISER_CHARGE("Build-Up (Riser)"),
    BASSLINE_SHAKE("Bassline Floor Shake"),
    RHYTHMIC_BOUNCE("Rhythmic Bounce"),
    QUIET_SWAY("Gentle Sway"),
    FREEZE_POSE("Beat Freeze"),
    CHORUS_COMBO("Chorus Combo"),
    SPIN_FLOURISH("Spin Flourish"),
    SIDE_SHUFFLE("Stage Side Shuffle"),
    MOONWALK_GLIDE("Moonwalk Glide"),
    FIGURE_8_GROOVE("Figure-8 Groove"),
    BOX_STEP("Four-Beat Box Step"),
    ZIGZAG_HOP("Zig-Zag Stage Hop"),
    CHARLESTON_KICK("Charleston Step-Kick"),
    DISCO_POINT_SWEEP("Disco Star Sweep"),
    SHOULDER_SHIMMY("Shoulder Shimmy"),
    ROBOT_LOCK_POP("Robot Lock & Pop"),
    KAWAII_WIGGLE("Kawaii Twirl Step"),
    CRISS_CROSS_HOP("Criss-Cross Hop"),
    VICTORY_LEAP("High-Volume Stage Leap"),
    MOONWALK_SPIN("Moonwalk & Spin"),
    BODY_ROLL_WAVE("Body Roll Wave"),
    SALSA_TWIST("Salsa Hip Twist"),
    SHUFFLE_RUNNING_MAN("Running Man Shuffle"),
    BREAKDANCE_FREEZE("Breakdance Freeze"),
    HEADBANG_PUMP("Headbang Beat Pump"),
    WALTZ_SWAY_TURN("Waltz Graceful Turn"),
    HIP_HOP_BOUNCE_LOW("Hip-Hop Low Bounce"),
    STAR_JUMP_BURST("Star Jump Burst"),
    SHIMMY_SHAKE_FAST("Rapid Shimmy Shake"),
    VOCAL_SING_GROOVE("Singing Lip-Sync Groove"),
    GLIDE_STEP_CROSS("Glide & Cross Step"),
    FLAMENCO_STOMP_CLAP("Stomp & Snap Accent"),
    SKANK_STEP_SKATE("Skate Step Glide"),
    TORNADO_TWIRL("Tornado Twirl"),
    DOUBLE_BOUNCE_POP("Double-Bounce Pop")
}

enum class AudioAnalysisAvailability(
    val label: String,
    val supportsPcmBpm: Boolean
) {
    IDLE("Idle (No music playing)", false),
    DEMO_PCM_ACTIVE("Live DSP Audio Stream (FFT + Vocal/Drop/Riser)", true),
    LOCAL_FILE_PCM_ACTIVE("Local Audio File Sync (Real Waveform + BPM)", true),
    INTERNAL_PCM_ACTIVE("Supported Internal Audio Analysis", true),
    MEDIA_SESSION_FALLBACK("Streaming / MediaSession Sync (Non-local track)", false),
    AUDIO_CALLBACK_FALLBACK("AudioPlayback Sync (Volume & Phrase Cadence)", false)
}

/**
 * Immutable live snapshot exposed to the Music & Dancing Settings UI and telemetry observers.
 * [estimatedBpm] is strictly null when real waveform/PCM analysis is unavailable (never invented).
 */
data class MusicFrameMetrics(
    val isPlaying: Boolean = false,
    val estimatedBpm: Float? = null,
    val bpmConfidence: Float = 0f,
    val rmsEnergy: Float = 0f,
    val bassEnergy: Float = 0f,
    val midEnergy: Float = 0f,
    val trebleEnergy: Float = 0f,
    val vocalEnergy: Float = 0f,
    val beatDetected: Boolean = false,
    val strongBeat: Boolean = false,
    val lastEvent: MusicalEventType? = null,
    val isQuietSection: Boolean = false,
    val isDropSection: Boolean = false,
    val isBuildupSection: Boolean = false,
    val buildupIntensity: Float = 0f,
    val isBasslineSection: Boolean = false,
    val basslineIntensity: Float = 0f,
    val isChorusSection: Boolean = false,
    val bpmTrend: Int = 0, // -1 = slowing, 0 = steady, +1 = accelerating
    val beatPhase: Float = 0f,
    val mediaVolumePct: Int = 75,
    val effectiveIntensity: Float = 1f,
    val phraseName: String = "Idle",
    val availability: AudioAnalysisAvailability = AudioAnalysisAvailability.IDLE,
    val beatStatusLabel: String = "Waiting for music",
    val trackTitle: String? = null,
    val sourcePackage: String? = null,
    val localFileMatchedName: String? = null,
    val localFileScanNote: String? = null,
    val activeStyle: DanceStyle = DanceStyle.AUTOMATIC,
    val currentMoveLabel: String = "Idle",
    val testStreamRunning: Boolean = false
)
