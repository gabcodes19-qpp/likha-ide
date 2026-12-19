package dev.likha.core.workspace

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * App-level locale selection shared by the app, the MCP service and notifications. Tagalog is
 * the default for every device; English is opt-in from Settings.
 */
object LikhaLocale {
    const val PREFS = "likha_prefs"
    const val KEY_LANGUAGE = "language"
    const val TAGALOG = "tl"
    const val ENGLISH = "en"

    fun currentTag(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, TAGALOG)
        return if (saved == ENGLISH) ENGLISH else TAGALOG
    }

    fun setLanguage(context: Context, tag: String) {
        val normalized = if (tag == ENGLISH) ENGLISH else TAGALOG
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, normalized)
            .apply()
    }

    fun localeFor(tag: String): Locale = if (tag == ENGLISH) Locale.US else Locale("tl", "PH")

    fun wrap(base: Context): Context {
        val tag = currentTag(base)
        val locale = localeFor(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    fun wrapForTag(base: Context, tag: String): Context {
        val locale = localeFor(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
