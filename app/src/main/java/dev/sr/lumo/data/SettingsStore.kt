package dev.sr.lumo.data

import android.content.Context
import androidx.core.content.edit

data class AppSettings(
    val teacherCooldownSec: Int = SettingsStore.DEFAULT_TEACHER_COOLDOWN_SEC,
    val guestCooldownSec: Int = SettingsStore.DEFAULT_GUEST_COOLDOWN_SEC,
    val showDebugHud: Boolean = SettingsStore.DEFAULT_SHOW_DEBUG_HUD,
    val adminPin: String = SettingsStore.DEFAULT_ADMIN_PIN,
    val matchThreshold: Float = SettingsStore.DEFAULT_MATCH_THRESHOLD,
    val minFaceWidthRatio: Float = SettingsStore.DEFAULT_MIN_FACE_WIDTH_RATIO,
    val cameraSource: String = SettingsStore.DEFAULT_CAMERA_SOURCE,
    val mirrorCamera: Boolean = SettingsStore.DEFAULT_MIRROR_CAMERA
)

class SettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun getSettings(): AppSettings = AppSettings(
        teacherCooldownSec = prefs.getInt(KEY_TEACHER_COOLDOWN_SEC, DEFAULT_TEACHER_COOLDOWN_SEC)
            .coerceIn(2, 60),
        guestCooldownSec = prefs.getInt(KEY_GUEST_COOLDOWN_SEC, DEFAULT_GUEST_COOLDOWN_SEC)
            .coerceIn(2, 30),
        showDebugHud = prefs.getBoolean(KEY_SHOW_DEBUG_HUD, DEFAULT_SHOW_DEBUG_HUD),
        adminPin = prefs.getString(KEY_ADMIN_PIN, DEFAULT_ADMIN_PIN)
            ?.takeIf { it.length == 4 }
            ?: DEFAULT_ADMIN_PIN,
        matchThreshold = prefs.getFloat(KEY_MATCH_THRESHOLD, DEFAULT_MATCH_THRESHOLD)
            .coerceIn(0.35f, 0.75f),
        minFaceWidthRatio = prefs.getFloat(KEY_MIN_FACE_WIDTH_RATIO, DEFAULT_MIN_FACE_WIDTH_RATIO)
            .coerceIn(0.08f, 0.28f),
        cameraSource = prefs.getString(KEY_CAMERA_SOURCE, DEFAULT_CAMERA_SOURCE)
            ?.takeIf { it == CAMERA_SOURCE_FRONT || it == CAMERA_SOURCE_BACK || it == CAMERA_SOURCE_EXTERNAL }
            ?: DEFAULT_CAMERA_SOURCE,
        mirrorCamera = prefs.getBoolean(KEY_MIRROR_CAMERA, DEFAULT_MIRROR_CAMERA)
    )

    fun setTeacherCooldownSec(seconds: Int): AppSettings {
        val clamped = seconds.coerceIn(2, 60)
        prefs.edit { putInt(KEY_TEACHER_COOLDOWN_SEC, clamped) }
        return getSettings()
    }

    fun setGuestCooldownSec(seconds: Int): AppSettings {
        val clamped = seconds.coerceIn(2, 30)
        prefs.edit { putInt(KEY_GUEST_COOLDOWN_SEC, clamped) }
        return getSettings()
    }

    fun setShowDebugHud(show: Boolean): AppSettings {
        prefs.edit { putBoolean(KEY_SHOW_DEBUG_HUD, show) }
        return getSettings()
    }

    fun setAdminPin(pin: String): AppSettings {
        if (pin.length == 4 && pin.all { it.isDigit() }) {
            prefs.edit { putString(KEY_ADMIN_PIN, pin) }
        }
        return getSettings()
    }

    fun setMatchThreshold(threshold: Float): AppSettings {
        val clamped = threshold.coerceIn(0.35f, 0.75f)
        prefs.edit { putFloat(KEY_MATCH_THRESHOLD, clamped) }
        return getSettings()
    }

    fun setMinFaceWidthRatio(ratio: Float): AppSettings {
        val clamped = ratio.coerceIn(0.08f, 0.28f)
        prefs.edit { putFloat(KEY_MIN_FACE_WIDTH_RATIO, clamped) }
        return getSettings()
    }

    fun setCameraSource(source: String): AppSettings {
        val normalized = when (source) {
            CAMERA_SOURCE_BACK -> CAMERA_SOURCE_BACK
            CAMERA_SOURCE_EXTERNAL -> CAMERA_SOURCE_EXTERNAL
            else -> CAMERA_SOURCE_FRONT
        }
        prefs.edit { putString(KEY_CAMERA_SOURCE, normalized) }
        return getSettings()
    }

    fun setMirrorCamera(mirror: Boolean): AppSettings {
        prefs.edit { putBoolean(KEY_MIRROR_CAMERA, mirror) }
        return getSettings()
    }

    companion object {
        private const val PREFS_NAME = "lumo_settings"
        private const val KEY_TEACHER_COOLDOWN_SEC = "teacher_cooldown_sec"
        private const val KEY_GUEST_COOLDOWN_SEC = "guest_cooldown_sec"
        private const val KEY_SHOW_DEBUG_HUD = "show_debug_hud"
        private const val KEY_ADMIN_PIN = "admin_pin"
        private const val KEY_MATCH_THRESHOLD = "match_threshold"
        private const val KEY_MIN_FACE_WIDTH_RATIO = "min_face_width_ratio"
        private const val KEY_CAMERA_SOURCE = "camera_source"
        private const val KEY_MIRROR_CAMERA = "mirror_camera"

        const val CAMERA_SOURCE_FRONT = "FRONT"
        const val CAMERA_SOURCE_BACK = "BACK"
        const val CAMERA_SOURCE_EXTERNAL = "EXTERNAL"

        const val DEFAULT_TEACHER_COOLDOWN_SEC = 10
        const val DEFAULT_GUEST_COOLDOWN_SEC = 5
        const val DEFAULT_SHOW_DEBUG_HUD = false
        const val DEFAULT_ADMIN_PIN = "1234"
        const val DEFAULT_MATCH_THRESHOLD = 0.55f
        const val DEFAULT_MIN_FACE_WIDTH_RATIO = 0.12f
        const val DEFAULT_CAMERA_SOURCE = CAMERA_SOURCE_FRONT
        const val DEFAULT_MIRROR_CAMERA = true
    }
}
