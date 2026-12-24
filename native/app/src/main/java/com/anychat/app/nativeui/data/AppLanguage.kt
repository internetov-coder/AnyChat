package com.anychat.app.nativeui.data

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import java.util.Locale

internal enum class AppLanguage(val tag: String, val nativeName: String? = null) {
    SYSTEM(""), ENGLISH("en", "English"), RUSSIAN("ru", "Русский"), UKRAINIAN("uk", "Українська"),
}

internal object AppLanguages {
    private const val PREFS = "app_language"
    private const val KEY = "language"

    fun selected(context: Context): AppLanguage {
        val tag = if (Build.VERSION.SDK_INT >= 33) systemTag(context)
        else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
        return AppLanguage.entries.firstOrNull { it.tag == tag } ?: AppLanguage.SYSTEM
    }

    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val language = selected(context)
        if (language == AppLanguage.SYSTEM) return context
        val configuration = Configuration(context.resources.configuration)
        val locale = Locale.forLanguageTag(language.tag)
        configuration.setLocales(LocaleList(locale))
        configuration.setLayoutDirection(locale)
        return context.createConfigurationContext(configuration)
    }

    fun set(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= 33) setSystemTag(context, language.tag)
        else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.tag).apply()
    }

    @RequiresApi(33)
    private fun systemTag(context: Context): String {
        val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
        return if (locales.isEmpty) "" else locales[0].language
    }

    @RequiresApi(33)
    private fun setSystemTag(context: Context, tag: String) {
        context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
    }
}
