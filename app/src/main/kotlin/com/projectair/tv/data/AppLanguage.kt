package com.projectair.tv.data

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * The language of this app, independent of the system language.
 *
 * Uses Android's per-app language support, which stores the choice and
 * restarts the screens itself. That exists from Android 13; on older versions
 * the app simply follows the system language.
 */
object AppLanguage {
    /** Languages the app is translated into, in the order they are offered. */
    val supported = listOf("en", "pl", "de", "fr", "es", "it", "nl")

    val isChangeable: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** The chosen language, or null when the app follows the system language. */
    fun current(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
        return if (locales.isEmpty) null else locales[0].language
    }

    /** Switches the app to [language], or back to the system language with null. */
    fun set(context: Context, language: String?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        context.getSystemService(LocaleManager::class.java).applicationLocales =
            if (language == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language)
    }

    /** The name of [language] in that language itself, e.g. "Polski". */
    fun displayName(language: String): String {
        val locale = Locale.forLanguageTag(language)
        return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    }
}
