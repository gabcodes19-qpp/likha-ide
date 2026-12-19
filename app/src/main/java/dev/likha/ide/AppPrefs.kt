package dev.likha.ide

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/** SharedPreferences facade for appearance, editor and workspace settings. */
class AppPrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var themeMode: String
        get() = prefs.getString(KEY_THEME_MODE, THEME_SYSTEM) ?: THEME_SYSTEM
        set(value) = prefs.edit().putString(KEY_THEME_MODE, normalizeTheme(value)).apply()

    var amoled: Boolean
        get() = prefs.getBoolean(KEY_AMOLED, false)
        set(value) = prefs.edit().putBoolean(KEY_AMOLED, value).apply()

    var dynamicColor: Boolean
        get() = prefs.getBoolean(KEY_DYNAMIC, true)
        set(value) = prefs.edit().putBoolean(KEY_DYNAMIC, value).apply()

    var fontSp: Float
        get() = prefs.getFloat(KEY_FONT_SP, DEFAULT_FONT_SP).coerceIn(MIN_FONT_SP, MAX_FONT_SP)
        set(value) = prefs.edit().putFloat(KEY_FONT_SP, value.coerceIn(MIN_FONT_SP, MAX_FONT_SP)).apply()

    var autoCheckUpdates: Boolean
        get() = prefs.getBoolean(KEY_UPDATE_AUTO, true)
        set(value) = prefs.edit().putBoolean(KEY_UPDATE_AUTO, value).apply()

    var lastUpdateCheck: Long
        get() = prefs.getLong(KEY_UPDATE_LAST_CHECK, 0L)
        set(value) = prefs.edit().putLong(KEY_UPDATE_LAST_CHECK, value).apply()

    /** Version the user asked not to be reminded about again. */
    var skippedUpdate: String
        get() = prefs.getString(KEY_UPDATE_SKIPPED, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_UPDATE_SKIPPED, value.orEmpty()).apply()

    val nightMode: Int
        get() = when (themeMode) {
            THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }

    companion object {
        const val PREFS_NAME = "likha_prefs"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_AMOLED = "amoled"
        const val KEY_DYNAMIC = "dynamic_color"
        const val KEY_FONT_SP = "editor_font_sp"
        const val KEY_UPDATE_AUTO = "update_auto_check"
        const val KEY_UPDATE_LAST_CHECK = "update_last_check"
        const val KEY_UPDATE_SKIPPED = "update_skipped_version"
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        const val MIN_FONT_SP = 10f
        const val MAX_FONT_SP = 26f
        const val DEFAULT_FONT_SP = 14f

        fun normalizeTheme(value: String): String = when (value) {
            THEME_LIGHT, THEME_DARK -> value
            else -> THEME_SYSTEM
        }
    }
}
