package com.mojbroj.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mojbroj.core.DifficultyMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal val Context.settingsDataStore by preferencesDataStore(name = "moj_broj_settings")

data class GameSettings(
    val roundDurationSec: Int = DEFAULT_ROUND_DURATION_SEC,
    val difficultyMode: DifficultyMode = DifficultyMode.STANDARD,
    val solvableOnly: Boolean = false
) {
    companion object {
        const val DEFAULT_ROUND_DURATION_SEC = 90
        val ROUND_DURATION_RANGE = 30..300
    }
}

class SettingsRepository(private val dataStore: DataStore<Preferences>) {
    private object Keys {
        val roundDurationSec = intPreferencesKey("round_duration_sec")
        val difficultyMode = stringPreferencesKey("difficulty_mode")
        val solvableOnly = booleanPreferencesKey("solvable_only")
    }

    // Stored values are clamped/validated on read, so a corrupt or outdated file falls back to defaults.
    val settings: Flow<GameSettings> = dataStore.data.map { prefs ->
        val defaults = GameSettings()
        GameSettings(
            roundDurationSec = (prefs[Keys.roundDurationSec] ?: defaults.roundDurationSec)
                .coerceIn(GameSettings.ROUND_DURATION_RANGE),
            difficultyMode = DifficultyMode.entries.firstOrNull { it.name == prefs[Keys.difficultyMode] }
                ?: defaults.difficultyMode,
            solvableOnly = prefs[Keys.solvableOnly] ?: defaults.solvableOnly
        )
    }

    suspend fun save(settings: GameSettings) {
        dataStore.edit { prefs ->
            prefs[Keys.roundDurationSec] = settings.roundDurationSec
            prefs[Keys.difficultyMode] = settings.difficultyMode.name
            prefs[Keys.solvableOnly] = settings.solvableOnly
        }
    }
}
