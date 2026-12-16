/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.atmosphere

import com.example.pet.PetKind
import org.json.JSONObject

enum class AtmosphereEffectType(
    val id: String,
    val label: String,
    val emoji: String,
    val defaultDurationSec: Int,
    val defaultCooldownSec: Int,
    val description: String
) {
    RAINFALL("rainfall", "Rainfall", "🌧️", 16, 45, "Wind-angled streaks, bottom splashes & mist"),
    SNOWFALL("snowfall", "Snowfall", "❄️", 18, 50, "Soft crystals & drifting winter air"),
    SAKURA("sakura", "Sakura Petals", "🌸", 18, 50, "Notched pink blossoms tumbling on breeze"),
    AUTUMN("autumn", "Autumn Leaves", "🍂", 18, 50, "Pointed maple leaves swirling in gusts"),
    FIREFLIES("fireflies", "Fireflies", "✨", 18, 45, "Warm pulsing bioluminescent night orbs"),
    THUNDERSTORM("thunderstorm", "Thunderstorm", "⛈️", 14, 60, "Heavy rain, mist & branching lightning"),
    UNDERWATER("underwater", "Underwater", "🫧", 16, 50, "Rising refractive bubbles & caustic rays"),
    AURORA("aurora", "Aurora Sky", "🌌", 20, 60, "Flowing northern light curtains & stars"),
    METEOR_SHOWER("meteor_shower", "Meteor Shower", "🌠", 16, 55, "Diagonal shooting stars with bright tails"),
    WIND("wind", "Wind Breeze", "🍃", 12, 40, "Sweeping air ribbons & carried dust motes"),
    MAGICAL_DUST("magical_dust", "Magical Dust", "🪄", 15, 45, "Diamond sparkles & pastel prism bokeh"),
    COSMIC_SPACE("cosmic_space", "Cosmic Nebula", "🪐", 20, 60, "Deep nebula clouds, starfield & micro-comets"),
    PIXEL_GLITCH("pixel_glitch", "Pixel Glitch", "👾", 8, 55, "Safe non-strobing RGB bars & pixel bits"),
    FLOATING_FEATHERS("floating_feathers", "Floating Feathers", "🪶", 18, 50, "Pendulum-rocking quills drifting down"),
    RAINBOW_MIST("rainbow_mist", "Rainbow Mist", "🌈", 16, 45, "Pastel spectrum mist bands & prism glints"),
    FALLING_EMBERS("falling_embers", "Falling Embers", "🔥", 14, 50, "Warm drifting sparks & ambient glow");

    companion object {
        fun of(id: String?): AtmosphereEffectType = entries.firstOrNull { it.id == id } ?: RAINFALL
    }
}

enum class AtmosphereTriggerEvent(
    val id: String,
    val label: String,
    val defaultEffect: AtmosphereEffectType,
    val priorityRank: Int,
    val defaultEnabled: Boolean = true
) {
    BATTERY_TEMP_CRITICAL("bat_crit_temp", "Critical Battery Heat", AtmosphereEffectType.THUNDERSTORM, 1, true),
    BATTERY_TEMP_HOT("bat_hot_temp", "Hot Battery Warning", AtmosphereEffectType.RAINFALL, 2, true),
    BATTERY_TEMP_WARM("bat_warm_temp", "Warm Battery Notice", AtmosphereEffectType.RAINFALL, 4, true),
    BATTERY_COOLING_RECOVERY("bat_cool_rec", "Battery Cooled Recovery", AtmosphereEffectType.RAINBOW_MIST, 4, true),
    CHARGER_CONNECTED("chg_conn", "Charger Connected", AtmosphereEffectType.MAGICAL_DUST, 4, true),
    CHARGE_TARGET_REACHED("chg_tgt", "Charge Target Reached", AtmosphereEffectType.AURORA, 4, true),
    FULL_CHARGE_100("chg_100", "Full Charge 100%", AtmosphereEffectType.METEOR_SHOWER, 6, true),
    LOW_BATTERY("bat_low", "Low Battery Alert", AtmosphereEffectType.FALLING_EMBERS, 4, true),
    POWER_SAVER("pwr_saver", "Power Saver / Sleep Mood", AtmosphereEffectType.FIREFLIES, 4, false),
    PET_SIGNATURE_MOVE("pet_special", "Pet Signature Move", AtmosphereEffectType.MAGICAL_DUST, 5, true),
    DANCE_BODY_HEAT("dance_heat", "Dance Workout Heat", AtmosphereEffectType.FALLING_EMBERS, 5, true),
    MILESTONE_CELEBRATION("milestone", "Focus & Habit Celebration", AtmosphereEffectType.RAINBOW_MIST, 6, true),
    AMBIENT_ROTATION("ambient_rot", "Ambient Rotation", AtmosphereEffectType.SAKURA, 7, false);

    companion object {
        fun of(id: String?): AtmosphereTriggerEvent? = entries.firstOrNull { it.id == id }

        fun defaultMappings(): Map<AtmosphereTriggerEvent, AtmosphereEffectType> =
            entries.associateWith { it.defaultEffect }

        fun petDefaultFor(kind: PetKind): AtmosphereEffectType = when (kind) {
            PetKind.GEMMY -> AtmosphereEffectType.MAGICAL_DUST
            PetKind.KITSU -> AtmosphereEffectType.FIREFLIES
            PetKind.FROST -> AtmosphereEffectType.SNOWFALL
            PetKind.BEEP -> AtmosphereEffectType.PIXEL_GLITCH
            PetKind.MOCHI -> AtmosphereEffectType.SAKURA
            PetKind.CINDER -> AtmosphereEffectType.FALLING_EMBERS
            PetKind.MIST -> AtmosphereEffectType.COSMIC_SPACE
            PetKind.LOTL -> AtmosphereEffectType.UNDERWATER
            PetKind.PACK -> AtmosphereEffectType.RAINBOW_MIST
        }
    }
}

enum class AtmospherePerformanceMode(
    val id: String,
    val label: String,
    val targetFps: Int,
    val particleFactor: Float
) {
    SAVER("saver", "Battery Saver (24fps)", 24, 0.45f),
    BALANCED("balanced", "Balanced (36fps)", 36, 0.80f),
    LIVELY("lively", "Lively (48fps)", 48, 1.0f),
    ALWAYS_ON("always_on", "Ultra Smooth (60fps)", 60, 1.15f);

    companion object {
        fun of(id: String?): AtmospherePerformanceMode = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class RainIntensityPreset(val id: String, val label: String, val factor: Float) {
    GENTLE("gentle", "Gentle Drizzle", 0.55f),
    NORMAL("normal", "Steady Rain", 0.90f),
    HEAVY("heavy", "Heavy Downpour", 1.30f),
    CLOUDBURST("storm", "Cloudburst", 1.60f);

    companion object {
        fun of(id: String?): RainIntensityPreset = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class RainTintPreset(val id: String, val label: String, val argbPrimary: Long, val argbMist: Long) {
    COOL_BLUE("blue", "Cool Rain Blue", 0xFF3E9BFFL, 0xFF28558CL),
    AQUA_TEAL("aqua", "Aqua Mint", 0xFF1BBFB4L, 0xFF1F6368L),
    SLATE_STORM("slate", "Storm Silver", 0xFF5D769EL, 0xFF23324AL),
    NEON_CYBER("neon", "Cyber Lavender", 0xFF7B57E8L, 0xFF3D256EL);

    companion object {
        fun of(id: String?): RainTintPreset = entries.firstOrNull { it.id == id } ?: COOL_BLUE
    }
}

data class RainCustomSettings(
    val intensity: RainIntensityPreset = RainIntensityPreset.NORMAL,
    val density: Float = 1.0f, // 0.35..1.8
    val dropletSize: Float = 1.0f, // 0.6..1.8
    val speedScale: Float = 1.0f, // 0.5..1.8
    val windDirection: Float = 0.25f, // -1.0 (left) .. 1.0 (right)
    val diagonalAngleDeg: Float = 12f, // 0..32 deg
    val splashIntensity: Float = 1.0f, // 0..1.6
    val mistAmount: Float = 0.55f, // 0..1.0
    val lightningFreq: Float = 0.25f, // 0..1.0 (capped safe non-strobing)
    val tint: RainTintPreset = RainTintPreset.COOL_BLUE,
    val transparency: Float = 0.85f, // 0.25..1.0
    val durationSec: Int = 18
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("int", intensity.id)
        put("den", density.toDouble())
        put("sz", dropletSize.toDouble())
        put("spd", speedScale.toDouble())
        put("wind", windDirection.toDouble())
        put("ang", diagonalAngleDeg.toDouble())
        put("spl", splashIntensity.toDouble())
        put("mist", mistAmount.toDouble())
        put("ltn", lightningFreq.toDouble())
        put("tint", tint.id)
        put("tr", transparency.toDouble())
        put("dur", durationSec)
    }

    companion object {
        fun fromJson(o: JSONObject?): RainCustomSettings {
            if (o == null) return RainCustomSettings()
            return RainCustomSettings(
                intensity = RainIntensityPreset.of(o.optString("int", "normal")),
                density = o.optDouble("den", 1.0).toFloat().coerceIn(0.3f, 2.0f),
                dropletSize = o.optDouble("sz", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                speedScale = o.optDouble("spd", 1.0).toFloat().coerceIn(0.4f, 2.0f),
                windDirection = o.optDouble("wind", 0.25).toFloat().coerceIn(-1f, 1f),
                diagonalAngleDeg = o.optDouble("ang", 12.0).toFloat().coerceIn(0f, 34f),
                splashIntensity = o.optDouble("spl", 1.0).toFloat().coerceIn(0f, 1.8f),
                mistAmount = o.optDouble("mist", 0.55).toFloat().coerceIn(0f, 1f),
                lightningFreq = o.optDouble("ltn", 0.25).toFloat().coerceIn(0f, 1f),
                tint = RainTintPreset.of(o.optString("tint", "blue")),
                transparency = o.optDouble("tr", 0.85).toFloat().coerceIn(0.2f, 1f),
                durationSec = o.optInt("dur", 18).coerceIn(5, 90)
            )
        }
    }
}

data class EffectCustomization(
    val enabled: Boolean = true,
    val durationSec: Int = 16,
    val cooldownSec: Int = 45,
    val opacity: Float = 0.88f,
    val speedScale: Float = 1.0f,
    val particleScale: Float = 1.0f,
    val densityScale: Float = 1.0f,
    val brightness: Float = 1.0f,
    val paletteVariant: Int = 0,
    val fadeInSec: Float = 0.9f,
    val fadeOutSec: Float = 1.2f
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("en", enabled)
        put("dur", durationSec)
        put("cd", cooldownSec)
        put("op", opacity.toDouble())
        put("spd", speedScale.toDouble())
        put("sz", particleScale.toDouble())
        put("den", densityScale.toDouble())
        put("brt", brightness.toDouble())
        put("pal", paletteVariant)
        put("fi", fadeInSec.toDouble())
        put("fo", fadeOutSec.toDouble())
    }

    companion object {
        fun defaultFor(type: AtmosphereEffectType): EffectCustomization = EffectCustomization(
            enabled = true,
            durationSec = type.defaultDurationSec,
            cooldownSec = type.defaultCooldownSec
        )

        fun fromJson(o: JSONObject?, type: AtmosphereEffectType): EffectCustomization {
            if (o == null) return defaultFor(type)
            return EffectCustomization(
                enabled = o.optBoolean("en", true),
                durationSec = o.optInt("dur", type.defaultDurationSec).coerceIn(4, 90),
                cooldownSec = o.optInt("cd", type.defaultCooldownSec).coerceIn(0, 600),
                opacity = o.optDouble("op", 0.88).toFloat().coerceIn(0.2f, 1f),
                speedScale = o.optDouble("spd", 1.0).toFloat().coerceIn(0.4f, 2f),
                particleScale = o.optDouble("sz", 1.0).toFloat().coerceIn(0.5f, 1.8f),
                densityScale = o.optDouble("den", 1.0).toFloat().coerceIn(0.25f, 2.5f),
                brightness = o.optDouble("brt", 1.0).toFloat().coerceIn(0.5f, 1.3f),
                paletteVariant = o.optInt("pal", 0).coerceIn(0, 3),
                fadeInSec = o.optDouble("fi", 0.9).toFloat().coerceIn(0.2f, 3f),
                fadeOutSec = o.optDouble("fo", 1.2).toFloat().coerceIn(0.3f, 3.5f)
            )
        }
    }
}

data class AtmosphereConfig(
    val globalEnabled: Boolean = true,
    val performanceMode: AtmospherePerformanceMode = AtmospherePerformanceMode.BALANCED,
    val reducedFlashing: Boolean = true,
    val blendingEnabled: Boolean = true,
    val ambientRotationEnabled: Boolean = false, // Disabled by default per strict control rules!
    val ambientRotationIntervalMin: Int = 20, // 10, 20, 45
    val selectedCustomEffect: AtmosphereEffectType = AtmosphereEffectType.RAINFALL,
    val warmTempC: Int = 40,
    val hotTempC: Int = 45,
    val criticalTempC: Int = 50,
    val hysteresisC: Int = 2,
    val rain: RainCustomSettings = RainCustomSettings(),
    val triggerEnabled: Map<AtmosphereTriggerEvent, Boolean> = AtmosphereTriggerEvent.entries.associateWith { it.defaultEnabled },
    val eventMappings: Map<AtmosphereTriggerEvent, AtmosphereEffectType> = AtmosphereTriggerEvent.defaultMappings(),
    val perEffect: Map<AtmosphereEffectType, EffectCustomization> = emptyMap()
) {
    fun isTriggerEnabled(event: AtmosphereTriggerEvent): Boolean =
        triggerEnabled[event] ?: event.defaultEnabled

    fun effectForEvent(event: AtmosphereTriggerEvent, petKind: PetKind = PetKind.GEMMY): AtmosphereEffectType {
        val mapped = eventMappings[event]
        return if (event == AtmosphereTriggerEvent.PET_SIGNATURE_MOVE && (mapped == null || mapped == AtmosphereTriggerEvent.PET_SIGNATURE_MOVE.defaultEffect)) {
            AtmosphereTriggerEvent.petDefaultFor(petKind)
        } else {
            mapped ?: event.defaultEffect
        }
    }

    fun customFor(type: AtmosphereEffectType): EffectCustomization =
        perEffect[type] ?: EffectCustomization.defaultFor(type)

    fun toJson(): JSONObject = JSONObject().apply {
        put("gOn", globalEnabled)
        put("perf", performanceMode.id)
        put("redFlash", reducedFlashing)
        put("blend", blendingEnabled)
        put("ambRot", ambientRotationEnabled)
        put("ambMin", ambientRotationIntervalMin)
        put("selFx", selectedCustomEffect.id)
        put("wC", warmTempC)
        put("hC", hotTempC)
        put("cC", criticalTempC)
        put("hys", hysteresisC)
        put("rain", rain.toJson())

        val trigJson = JSONObject()
        triggerEnabled.forEach { (k, v) -> trigJson.put(k.id, v) }
        put("trig", trigJson)

        val mapJson = JSONObject()
        eventMappings.forEach { (k, v) -> mapJson.put(k.id, v.id) }
        put("map", mapJson)

        val fxJson = JSONObject()
        perEffect.forEach { (k, v) -> fxJson.put(k.id, v.toJson()) }
        put("fx", fxJson)
    }

    companion object {
        val AMBIENT_INTERVALS_MIN = listOf(10, 20, 45)
        val THERMAL_WARM_OPTIONS = listOf(38, 40, 42)
        val THERMAL_HOT_OPTIONS = listOf(43, 45, 47)
        val THERMAL_CRIT_OPTIONS = listOf(48, 50, 52)

        fun fromJson(o: JSONObject?): AtmosphereConfig {
            if (o == null) return AtmosphereConfig()
            val trigMap = LinkedHashMap<AtmosphereTriggerEvent, Boolean>()
            val trigObj = o.optJSONObject("trig")
            AtmosphereTriggerEvent.entries.forEach { ev ->
                trigMap[ev] = trigObj?.optBoolean(ev.id, ev.defaultEnabled) ?: ev.defaultEnabled
            }
            val evMap = LinkedHashMap<AtmosphereTriggerEvent, AtmosphereEffectType>()
            val mapObj = o.optJSONObject("map")
            AtmosphereTriggerEvent.entries.forEach { ev ->
                val raw = mapObj?.optString(ev.id, "")
                evMap[ev] = if (raw.isNullOrBlank()) ev.defaultEffect else AtmosphereEffectType.of(raw)
            }
            val fxMap = LinkedHashMap<AtmosphereEffectType, EffectCustomization>()
            val fxObj = o.optJSONObject("fx")
            if (fxObj != null) {
                AtmosphereEffectType.entries.forEach { fx ->
                    fxObj.optJSONObject(fx.id)?.let { item ->
                        fxMap[fx] = EffectCustomization.fromJson(item, fx)
                    }
                }
            }
            return AtmosphereConfig(
                globalEnabled = o.optBoolean("gOn", true),
                performanceMode = AtmospherePerformanceMode.of(o.optString("perf", "balanced")),
                reducedFlashing = o.optBoolean("redFlash", true),
                blendingEnabled = o.optBoolean("blend", true),
                ambientRotationEnabled = o.optBoolean("ambRot", false),
                ambientRotationIntervalMin = o.optInt("ambMin", 20).coerceIn(5, 120),
                selectedCustomEffect = AtmosphereEffectType.of(o.optString("selFx", "rainfall")),
                warmTempC = o.optInt("wC", 40).coerceIn(35, 45),
                hotTempC = o.optInt("hC", 45).coerceIn(40, 50),
                criticalTempC = o.optInt("cC", 50).coerceIn(45, 56),
                hysteresisC = o.optInt("hys", 2).coerceIn(1, 5),
                rain = RainCustomSettings.fromJson(o.optJSONObject("rain")),
                triggerEnabled = trigMap,
                eventMappings = evMap,
                perEffect = fxMap
            )
        }
    }
}

data class ActiveAtmosphereState(
    val active: Boolean = false,
    val primaryEffect: AtmosphereEffectType? = null,
    val secondaryEffect: AtmosphereEffectType? = null,
    val triggerEvent: AtmosphereTriggerEvent? = null,
    val priorityRank: Int = 99,
    val isPreview: Boolean = false,
    val isCriticalBatteryHeat: Boolean = false,
    val thermalBand: Int = 0, // 0=normal, 1=warm, 2=hot, 3=critical
    val intensityMultiplier: Float = 1f,
    val alpha: Float = 0f,
    val reasonLabel: String = "",
    val remainingSec: Int = 0
)
