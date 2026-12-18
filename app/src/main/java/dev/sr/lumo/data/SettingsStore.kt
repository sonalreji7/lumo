package dev.sr.lumo.data

import android.content.Context
import androidx.core.content.edit

data class AppSettings(
    val teacherCooldownSec: Int = SettingsStore.DEFAULT_TEACHER_COOLDOWN_SEC,
    val guestCooldownSec: Int = SettingsStore.DEFAULT_GUEST_COOLDOWN_SEC,
    val showDebugHud: Boolean = SettingsStore.DEFAULT_SHOW_DEBUG_HUD,
    val adminPin: String = SettingsStore.DEFAULT_ADMIN_PIN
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
            ?: DEFAULT_ADMIN_PIN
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

    companion object {
        private const val PREFS_NAME = "lumo_settings"
        private const val KEY_TEACHER_COOLDOWN_SEC = "teacher_cooldown_sec"
        private const val KEY_GUEST_COOLDOWN_SEC = "guest_cooldown_sec"
        private const val KEY_SHOW_DEBUG_HUD = "show_debug_hud"
        private const val KEY_ADMIN_PIN = "admin_pin"

        const val DEFAULT_TEACHER_COOLDOWN_SEC = 10
        const val DEFAULT_GUEST_COOLDOWN_SEC = 5
        const val DEFAULT_SHOW_DEBUG_HUD = true
        const val DEFAULT_ADMIN_PIN = "1234"
    }
}
