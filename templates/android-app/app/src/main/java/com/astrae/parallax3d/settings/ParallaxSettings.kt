package com.astrae.parallax3d.settings

import android.content.Context
import android.content.SharedPreferences

enum class DepthPreset(
    val labelJa: String,
    val camAmpX: Float,
    val camAmpY: Float,
    val camDollyZ: Float,
    val yawDeg: Float,
    val pitchDeg: Float,
    val reliefScale: Float
) {
    LOW("低 (Low)", 0.24f, 0.14f, 0.10f, 3.8f, 2.4f, 0.65f),
    MEDIUM("中 (Med)", 0.42f, 0.24f, 0.18f, 6.5f, 4.0f, 1.00f),
    HIGH("高 (High)", 0.62f, 0.34f, 0.28f, 9.5f, 5.8f, 1.30f),
    EXTREME("極 (Max)", 0.85f, 0.46f, 0.38f, 13.0f, 8.0f, 1.65f);

    companion object {
        fun fromName(name: String?): DepthPreset =
            entries.firstOrNull { it.name == name } ?: HIGH
    }
}

class ParallaxSettings(context: Context) {
    val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var depthPreset: DepthPreset
        get() = DepthPreset.fromName(prefs.getString(KEY_PRESET, DepthPreset.HIGH.name))
        set(value) = prefs.edit().putString(KEY_PRESET, value.name).apply()

    var gyroSensitivity: Float
        get() = prefs.getFloat(KEY_GYRO_SENS, 1.15f)
        set(value) = prefs.edit().putFloat(KEY_GYRO_SENS, value.coerceIn(0.25f, 2.5f)).apply()

    var reliefMultiplier: Float
        get() = prefs.getFloat(KEY_RELIEF_MUL, 1.10f)
        set(value) = prefs.edit().putFloat(KEY_RELIEF_MUL, value.coerceIn(0.0f, 2.0f)).apply()

    var showAstrolabe3D: Boolean
        get() = prefs.getBoolean(KEY_ASTROLABE, true)
        set(value) = prefs.edit().putBoolean(KEY_ASTROLABE, value).apply()

    var showEmblems: Boolean
        get() = prefs.getBoolean(KEY_EMBLEMS, true)
        set(value) = prefs.edit().putBoolean(KEY_EMBLEMS, value).apply()

    var showParticles: Boolean
        get() = prefs.getBoolean(KEY_PARTICLES, true)
        set(value) = prefs.edit().putBoolean(KEY_PARTICLES, value).apply()

    var showGameHud: Boolean
        get() = prefs.getBoolean(KEY_GAME_HUD, true)
        set(value) = prefs.edit().putBoolean(KEY_GAME_HUD, value).apply()

    var activeSceneId: String
        get() = prefs.getString(KEY_SCENE_ID, DEFAULT_SCENE_ID) ?: DEFAULT_SCENE_ID
        set(value) = prefs.edit()
            .putString(KEY_SCENE_ID, value)
            .putLong(KEY_SCENE_VER, System.currentTimeMillis())
            .apply()

    val sceneVersion: Long
        get() = prefs.getLong(KEY_SCENE_VER, 0L)

    var geminiApiKey: String
        get() = prefs.getString(KEY_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    companion object {
        const val PREFS_NAME = "astrae_parallax_3d_prefs"
        const val DEFAULT_SCENE_ID = "kurosagi_mio"

        private const val KEY_PRESET = "depth_preset"
        private const val KEY_GYRO_SENS = "gyro_sensitivity"
        private const val KEY_RELIEF_MUL = "relief_multiplier"
        private const val KEY_ASTROLABE = "show_astrolabe_3d"
        private const val KEY_EMBLEMS = "show_emblems"
        private const val KEY_PARTICLES = "show_particles"
        private const val KEY_GAME_HUD = "show_game_hud"
        private const val KEY_SCENE_ID = "active_scene_id"
        private const val KEY_SCENE_VER = "scene_version"
        private const val KEY_API_KEY = "gemini_api_key"
    }
}
