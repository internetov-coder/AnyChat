package com.anychat.app.nativeui.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.appearanceStore by preferencesDataStore("appearance")

enum class ThemePreference { SYSTEM, LIGHT, DARK }
enum class AccentPreference { VIOLET, BLUE, GREEN, AMBER, ROSE, MONOCHROME }

data class Appearance(
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val dynamicColors: Boolean = true,
    val accent: AccentPreference = AccentPreference.VIOLET,
    val haptics: Boolean = true,
)

class AppearancePreferences(context: Context) {
    private val store = context.applicationContext.appearanceStore
    private val themeKey = stringPreferencesKey("theme")
    private val dynamicKey = booleanPreferencesKey("dynamic_colors")
    private val accentKey = stringPreferencesKey("accent")
    private val hapticsKey = booleanPreferencesKey("haptics")

    val appearance = store.data.map { values ->
        Appearance(
            ThemePreference.entries.firstOrNull { it.name == values[themeKey] } ?: ThemePreference.SYSTEM,
            values[dynamicKey] ?: true,
            AccentPreference.entries.firstOrNull { it.name == values[accentKey] } ?: AccentPreference.VIOLET,
            values[hapticsKey] ?: true,
        )
    }

    suspend fun setTheme(theme: ThemePreference) {
        store.edit { it[themeKey] = theme.name }
    }

    suspend fun setAccent(accent: AccentPreference) {
        store.edit { it[accentKey] = accent.name; it[dynamicKey] = false }
    }

    suspend fun setDynamicColors(enabled: Boolean) {
        store.edit { it[dynamicKey] = enabled }
    }

    suspend fun setHaptics(enabled: Boolean) { store.edit { it[hapticsKey] = enabled } }
}
