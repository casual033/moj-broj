package com.mojbroj.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mojbroj.core.DifficultyMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RepositoriesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private fun store(name: String) =
        PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "$name.preferences_pb") }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `daily attempt recorded at start and finished later counts the day once`() = runBlocking {
        val repo = DailyChallengeRepository(store("daily"))

        repo.recordResult(epochDay = 100, distance = -1, isExact = false)
        repo.recordResult(epochDay = 100, distance = 0, isExact = true)

        val state = repo.state.first()
        assertEquals(1, state.dailyStreak)
        assertEquals(0, state.lastDistance)
        assertTrue(state.lastExact)
        assertTrue(state.playedToday(100))
    }

    @Test
    fun `daily streak grows on consecutive days and restarts after a gap`() = runBlocking {
        val repo = DailyChallengeRepository(store("daily"))

        repo.recordResult(epochDay = 100, distance = 3, isExact = false)
        repo.recordResult(epochDay = 101, distance = 0, isExact = true)
        assertEquals(2, repo.state.first().dailyStreak)

        repo.recordResult(epochDay = 105, distance = 1, isExact = false)
        val state = repo.state.first()
        assertEquals(1, state.dailyStreak)
        assertFalse(state.lastExact)
    }

    @Test
    fun `hinted exact solve counts as exact but resets the streak`() = runBlocking {
        val repo = StatsRepository(store("stats"))

        repo.recordGame(distance = 0, isExact = true, isValid = true, solveTimeSec = 10)
        repo.recordGame(distance = 0, isExact = true, isValid = true, solveTimeSec = 10)
        repo.recordGame(distance = 0, isExact = true, isValid = true, solveTimeSec = 10, usedHint = true)

        val stats = repo.stats.first()
        assertEquals(3, stats.exactSolutions)
        assertEquals(0, stats.currentStreak)
        assertEquals(2, stats.bestStreak)
    }

    @Test
    fun `invalid games count but do not move the averages`() = runBlocking {
        val repo = StatsRepository(store("stats"))

        repo.recordGame(distance = 4, isExact = false, isValid = true, solveTimeSec = 20)
        repo.recordGame(distance = 0, isExact = false, isValid = false, solveTimeSec = 90)

        val stats = repo.stats.first()
        assertEquals(2, stats.totalGames)
        assertEquals(1, stats.validGames)
        assertEquals(4f, stats.avgDistance)
        assertEquals(20f, stats.avgSolveTimeSec)
    }

    @Test
    fun `settings default when empty and fall back when stored values are bad`() = runBlocking {
        val dataStore = store("settings")
        val repo = SettingsRepository(dataStore)
        assertEquals(GameSettings(), repo.settings.first())

        dataStore.edit {
            it[stringPreferencesKey("difficulty_mode")] = "NOT_A_MODE"
            it[intPreferencesKey("round_duration_sec")] = 1
        }
        val settings = repo.settings.first()
        assertEquals(DifficultyMode.STANDARD, settings.difficultyMode)
        assertEquals(30, settings.roundDurationSec)
    }
}
