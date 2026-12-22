package com.anychat.app.nativeui.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.appearanceStore by preferencesDataStore("appearance")

enum class ThemePreference { SYSTEM, LIGHT, DARK }

data class Appearance(
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val dynamicColors: Boolean = true,
)

class AppearancePreferences(context: Context) {
    private val store = context.applicationContext.appearanceStore
    private val themeKey = stringPreferencesKey("theme")
    private val dynamicKey = booleanPreferencesKey("dynamic_colors")

    val appearance = store.data.map { values ->
        Appearance(
            ThemePreference.entries.firstOrNull { it.name == values[themeKey] } ?: ThemePreference.SYSTEM,
            values[dynamicKey] ?: true,
        )
    }

    suspend fun setTheme(theme: ThemePreference) {
        store.edit { it[themeKey] = theme.name }
    }

    suspend fun setDynamicColors(enabled: Boolean) {
        store.edit { it[dynamicKey] = enabled }
    }
}
