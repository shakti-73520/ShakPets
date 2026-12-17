/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Derived from AntiGem (https://github.com/antigem/antigem)
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 */
package com.example.data

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.companion.FocusPhase
import com.example.companion.FocusRuntimeState
import com.example.companion.HabitProgress
import com.example.companion.life.LivingPetRuntimeState
import com.example.companion.motion.MotionCalibrationData
import com.example.pet.PetSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val Context.petDataStore: DataStore<Preferences> by preferencesDataStore(name = "antigem_pet_prefs")

/**
 * Persistent storage for the standalone floating pet companion.
 *
 * Uses Jetpack DataStore for durable async persistence paired with a small SharedPreferences
 * mirror so Quick Settings [android.service.quicksettings.TileService] and [android.app.Service]
 * startup can read the latest state synchronously without blocking the main thread.
 */
object PetPreferences {
    private val KEY_SETTINGS_JSON = stringPreferencesKey("pet_settings_json")
    private val KEY_ACTIVE = booleanPreferencesKey("pet_overlay_active")
    private val KEY_POS_X = floatPreferencesKey("pet_pos_x_frac")
    private val KEY_POS_Y = floatPreferencesKey("pet_pos_y_frac")
    private val KEY_ASLEEP = booleanPreferencesKey("pet_asleep")
    private val KEY_SNOOZE_UNTIL = longPreferencesKey("companion_snooze_until")
    private val KEY_FOCUS_JSON = stringPreferencesKey("companion_focus_json")
    private val KEY_HABIT_JSON = stringPreferencesKey("companion_habit_json")
    private val KEY_REMINDER_JSON = stringPreferencesKey("companion_reminder_json")
    private val KEY_LIVING_JSON = stringPreferencesKey("companion_living_json")
    private val KEY_MOTION_CAL_JSON = stringPreferencesKey("companion_motion_cal_json")
    private val KEY_QUICK_NOTE = stringPreferencesKey("companion_quick_note")

    private const val SYNC_PREFS_NAME = "antigem_pet_sync_cache"
    private const val SYNC_SETTINGS_JSON = "pet_settings_json"
    private const val SYNC_ACTIVE = "pet_overlay_active"
    private const val SYNC_POS_X = "pet_pos_x_frac"
    private const val SYNC_POS_Y = "pet_pos_y_frac"
    private const val SYNC_ASLEEP = "pet_asleep"
    private const val SYNC_SNOOZE_UNTIL = "companion_snooze_until"
    private const val SYNC_FOCUS_JSON = "companion_focus_json"
    private const val SYNC_HABIT_JSON = "companion_habit_json"
    private const val SYNC_REMINDER_JSON = "companion_reminder_json"
    private const val SYNC_LIVING_JSON = "companion_living_json"
    private const val SYNC_MOTION_CAL_JSON = "companion_motion_cal_json"
    private const val SYNC_QUICK_NOTE = "companion_quick_note"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var syncPrefs: SharedPreferences? = null

    private val _settings = MutableStateFlow(PetSettings())
    val settings: StateFlow<PetSettings> = _settings.asStateFlow()

    private val _overlayActive = MutableStateFlow(false)
    val overlayActive: StateFlow<Boolean> = _overlayActive.asStateFlow()

    private val _snoozeUntilMs = MutableStateFlow(0L)
    val snoozeUntilMs: StateFlow<Long> = _snoozeUntilMs.asStateFlow()

    private val _focusState = MutableStateFlow(FocusRuntimeState())
    val focusState: StateFlow<FocusRuntimeState> = _focusState.asStateFlow()

    private val _habitProgress = MutableStateFlow(HabitProgress())
    val habitProgress: StateFlow<HabitProgress> = _habitProgress.asStateFlow()

    data class ReminderCheckpoint(
        val eyeActiveAccumMs: Long = 0L,
        val eyeLastTickMs: Long = 0L,
        val eyeSnoozeUntilMs: Long = 0L,
        val hydrationLastPromptMs: Long = 0L,
        val hydrationSnoozeUntilMs: Long = 0L
    )

    private val _reminderCheckpoint = MutableStateFlow(ReminderCheckpoint())
    val reminderCheckpoint: StateFlow<ReminderCheckpoint> = _reminderCheckpoint.asStateFlow()

    private val _livingState = MutableStateFlow(LivingPetRuntimeState())
    val livingState: StateFlow<LivingPetRuntimeState> = _livingState.asStateFlow()

    private val _motionCalibration = MutableStateFlow(MotionCalibrationData())
    val motionCalibration: StateFlow<MotionCalibrationData> = _motionCalibration.asStateFlow()

    private val _quickNote = MutableStateFlow("")
    val quickNote: StateFlow<String> = _quickNote.asStateFlow()

    /** Saved normalized screen position (0..1), or -1f when not yet saved. */
    data class SavedPosition(val fx: Float = -1f, val fy: Float = -1f, val asleep: Boolean = false) {
        val isValid: Boolean get() = fx in 0f..1f && fy in 0f..1f
    }

    private val _savedPosition = MutableStateFlow(SavedPosition())
    val savedPosition: StateFlow<SavedPosition> = _savedPosition.asStateFlow()

    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext != null) return
        appContext = app
        val prefs = app.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        syncPrefs = prefs

        // Hydrate synchronously from cache so TileService / Service have immediate accurate state.
        val cachedJson = prefs.getString(SYNC_SETTINGS_JSON, "") ?: ""
        _settings.value = PetSettings.fromJson(cachedJson)
        _overlayActive.value = prefs.getBoolean(SYNC_ACTIVE, false)
        _savedPosition.value = SavedPosition(
            fx = prefs.getFloat(SYNC_POS_X, -1f),
            fy = prefs.getFloat(SYNC_POS_Y, -1f),
            asleep = prefs.getBoolean(SYNC_ASLEEP, false)
        )
        _snoozeUntilMs.value = prefs.getLong(SYNC_SNOOZE_UNTIL, 0L)
        _focusState.value = parseFocusJson(prefs.getString(SYNC_FOCUS_JSON, "") ?: "")
        _habitProgress.value = parseHabitJson(prefs.getString(SYNC_HABIT_JSON, "") ?: "")
        _reminderCheckpoint.value = parseReminderJson(prefs.getString(SYNC_REMINDER_JSON, "") ?: "")
        _livingState.value = LivingPetRuntimeState.fromJson(prefs.getString(SYNC_LIVING_JSON, "") ?: "")
        _motionCalibration.value = MotionCalibrationData.fromJson(prefs.getString(SYNC_MOTION_CAL_JSON, "") ?: "")
        _quickNote.value = prefs.getString(SYNC_QUICK_NOTE, "") ?: ""

        // Reconcile with DataStore in the background.
        scope.launch {
            runCatching {
                val ds = app.petDataStore.data.first()
                ds[KEY_SETTINGS_JSON]?.let { json ->
                    if (json != cachedJson) {
                        val parsed = PetSettings.fromJson(json)
                        _settings.value = parsed
                        prefs.edit().putString(SYNC_SETTINGS_JSON, json).apply()
                    }
                }
                ds[KEY_ACTIVE]?.let { active ->
                    if (active != _overlayActive.value) {
                        _overlayActive.value = active
                        prefs.edit().putBoolean(SYNC_ACTIVE, active).apply()
                    }
                }
                val fx = ds[KEY_POS_X]
                val fy = ds[KEY_POS_Y]
                if (fx != null && fy != null) {
                    val asleep = ds[KEY_ASLEEP] ?: false
                    _savedPosition.value = SavedPosition(fx, fy, asleep)
                    prefs.edit()
                        .putFloat(SYNC_POS_X, fx)
                        .putFloat(SYNC_POS_Y, fy)
                        .putBoolean(SYNC_ASLEEP, asleep)
                        .apply()
                }
                ds[KEY_SNOOZE_UNTIL]?.let { sn ->
                    _snoozeUntilMs.value = sn
                    prefs.edit().putLong(SYNC_SNOOZE_UNTIL, sn).apply()
                }
                ds[KEY_FOCUS_JSON]?.let { fj ->
                    _focusState.value = parseFocusJson(fj)
                    prefs.edit().putString(SYNC_FOCUS_JSON, fj).apply()
                }
                ds[KEY_HABIT_JSON]?.let { hj ->
                    _habitProgress.value = parseHabitJson(hj)
                    prefs.edit().putString(SYNC_HABIT_JSON, hj).apply()
                }
                ds[KEY_REMINDER_JSON]?.let { rj ->
                    _reminderCheckpoint.value = parseReminderJson(rj)
                    prefs.edit().putString(SYNC_REMINDER_JSON, rj).apply()
                }
                ds[KEY_LIVING_JSON]?.let { lj ->
                    _livingState.value = LivingPetRuntimeState.fromJson(lj)
                    prefs.edit().putString(SYNC_LIVING_JSON, lj).apply()
                }
                ds[KEY_MOTION_CAL_JSON]?.let { mj ->
                    _motionCalibration.value = MotionCalibrationData.fromJson(mj)
                    prefs.edit().putString(SYNC_MOTION_CAL_JSON, mj).apply()
                }
            }
        }
    }

    fun updateSettings(newSettings: PetSettings) {
        _settings.value = newSettings
        val json = newSettings.toJson()
        syncPrefs?.edit()?.putString(SYNC_SETTINGS_JSON, json)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching {
                ctx.petDataStore.edit { it[KEY_SETTINGS_JSON] = json }
            }
        }
    }

    fun setOverlayActive(active: Boolean) {
        _overlayActive.value = active
        syncPrefs?.edit()?.putBoolean(SYNC_ACTIVE, active)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching {
                ctx.petDataStore.edit { it[KEY_ACTIVE] = active }
            }
        }
    }

    fun savePosition(fx: Float, fy: Float, asleep: Boolean) {
        val cfx = fx.coerceIn(0f, 1f)
        val cfy = fy.coerceIn(0f, 1f)
        _savedPosition.value = SavedPosition(cfx, cfy, asleep)
        syncPrefs?.edit()
            ?.putFloat(SYNC_POS_X, cfx)
            ?.putFloat(SYNC_POS_Y, cfy)
            ?.putBoolean(SYNC_ASLEEP, asleep)
            ?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching {
                ctx.petDataStore.edit {
                    it[KEY_POS_X] = cfx
                    it[KEY_POS_Y] = cfy
                    it[KEY_ASLEEP] = asleep
                }
            }
        }
    }

    fun setSnoozeUntil(untilMs: Long) {
        _snoozeUntilMs.value = untilMs
        syncPrefs?.edit()?.putLong(SYNC_SNOOZE_UNTIL, untilMs)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.petDataStore.edit { it[KEY_SNOOZE_UNTIL] = untilMs } }
        }
    }

    fun saveFocusState(state: FocusRuntimeState) {
        _focusState.value = state
        val json = focusToJson(state)
        syncPrefs?.edit()?.putString(SYNC_FOCUS_JSON, json)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.petDataStore.edit { it[KEY_FOCUS_JSON] = json } }
        }
    }

    fun saveHabitProgress(progress: HabitProgress) {
        _habitProgress.value = progress
        val json = habitToJson(progress)
        syncPrefs?.edit()?.putString(SYNC_HABIT_JSON, json)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.petDataStore.edit { it[KEY_HABIT_JSON] = json } }
        }
    }

    fun saveReminderCheckpoint(checkpoint: ReminderCheckpoint) {
        _reminderCheckpoint.value = checkpoint
        val json = reminderToJson(checkpoint)
        syncPrefs?.edit()?.putString(SYNC_REMINDER_JSON, json)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.petDataStore.edit { it[KEY_REMINDER_JSON] = json } }
        }
    }

    fun saveLivingState(state: LivingPetRuntimeState) {
        _livingState.value = state
        val json = state.toJson()
        syncPrefs?.edit()?.putString(SYNC_LIVING_JSON, json)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.petDataStore.edit { it[KEY_LIVING_JSON] = json } }
        }
    }

    fun saveMotionCalibration(cal: MotionCalibrationData) {
        _motionCalibration.value = cal
        val json = cal.toJson()
        syncPrefs?.edit()?.putString(SYNC_MOTION_CAL_JSON, json)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.petDataStore.edit { it[KEY_MOTION_CAL_JSON] = json } }
        }
    }

    fun saveQuickNote(text: String) {
        val clipped = text.take(4000)
        _quickNote.value = clipped
        syncPrefs?.edit()?.putString(SYNC_QUICK_NOTE, clipped)?.apply()
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.petDataStore.edit { it[KEY_QUICK_NOTE] = clipped } }
        }
    }

    fun isOverlayActiveSync(context: Context): Boolean {
        init(context)
        return _overlayActive.value
    }

    fun getSettingsSync(context: Context): PetSettings {
        init(context)
        return _settings.value
    }

    fun getPositionSync(context: Context): SavedPosition {
        init(context)
        return _savedPosition.value
    }

    private fun focusToJson(s: FocusRuntimeState): String = JSONObject().apply {
        put("phase", s.phase.name)
        put("paused", s.paused)
        put("target", s.targetEndMs)
        put("rem", s.remainingMs)
        put("done", s.completedToday)
        put("date", s.dateKey)
    }.toString()

    private fun parseFocusJson(json: String): FocusRuntimeState {
        if (json.isBlank()) return FocusRuntimeState()
        return runCatching {
            val o = JSONObject(json)
            val phase = runCatching { FocusPhase.valueOf(o.optString("phase", "IDLE")) }.getOrDefault(FocusPhase.IDLE)
            FocusRuntimeState(
                phase = phase,
                paused = o.optBoolean("paused", false),
                targetEndMs = o.optLong("target", 0L),
                remainingMs = o.optLong("rem", 0L),
                completedToday = o.optInt("done", 0),
                dateKey = o.optString("date", "")
            )
        }.getOrDefault(FocusRuntimeState())
    }

    private fun habitToJson(h: HabitProgress): String = JSONObject().apply {
        put("date", h.dateKey)
        put("streak", h.streakDays)
        put("lastQual", h.lastQualifiedDateKey)
        put("foc", h.focusDoneToday)
        put("hyd", h.hydrationDoneToday)
        put("eye", h.eyeBreaksDoneToday)
        put("care", h.careActionsToday)
        put("week", JSONArray(h.weeklyPoints))
    }.toString()

    private fun parseHabitJson(json: String): HabitProgress {
        if (json.isBlank()) return HabitProgress()
        return runCatching {
            val o = JSONObject(json)
            val weekArr = o.optJSONArray("week")
            val week = if (weekArr != null && weekArr.length() == 7) {
                List(7) { idx -> weekArr.optInt(idx, 0) }
            } else List(7) { 0 }
            HabitProgress(
                dateKey = o.optString("date", ""),
                streakDays = o.optInt("streak", 0),
                lastQualifiedDateKey = o.optString("lastQual", ""),
                focusDoneToday = o.optInt("foc", 0),
                hydrationDoneToday = o.optInt("hyd", 0),
                eyeBreaksDoneToday = o.optInt("eye", 0),
                careActionsToday = o.optInt("care", 0),
                weeklyPoints = week
            )
        }.getOrDefault(HabitProgress())
    }

    private fun reminderToJson(c: ReminderCheckpoint): String = JSONObject().apply {
        put("eyeAcc", c.eyeActiveAccumMs)
        put("eyeTick", c.eyeLastTickMs)
        put("eyeSnz", c.eyeSnoozeUntilMs)
        put("hydLast", c.hydrationLastPromptMs)
        put("hydSnz", c.hydrationSnoozeUntilMs)
    }.toString()

    private fun parseReminderJson(json: String): ReminderCheckpoint {
        if (json.isBlank()) return ReminderCheckpoint()
        return runCatching {
            val o = JSONObject(json)
            ReminderCheckpoint(
                eyeActiveAccumMs = o.optLong("eyeAcc", 0L),
                eyeLastTickMs = o.optLong("eyeTick", 0L),
                eyeSnoozeUntilMs = o.optLong("eyeSnz", 0L),
                hydrationLastPromptMs = o.optLong("hydLast", 0L),
                hydrationSnoozeUntilMs = o.optLong("hydSnz", 0L)
            )
        }.getOrDefault(ReminderCheckpoint())
    }
}
