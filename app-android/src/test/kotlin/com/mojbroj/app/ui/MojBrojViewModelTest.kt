package com.mojbroj.app.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.mojbroj.app.data.DailyChallengeRepository
import com.mojbroj.app.data.SettingsRepository
import com.mojbroj.app.data.StatsRepository
import com.mojbroj.core.DifficultyMode
import com.mojbroj.core.GameRoundGenerator
import com.mojbroj.core.Solver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class MojBrojViewModelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    // Main runs on a test dispatcher whose clock nobody advances, so the round timer never ticks
    // unless a test asks for it; DataStore and the solver run on real threads.
    private val mainDispatcher = UnconfinedTestDispatcher()
    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val statsStore by lazy { store("stats") }
    private val dailyStore by lazy { store("daily") }
    private val settingsStore by lazy { store("settings") }

    @Before
    fun setUp() = Dispatchers.setMain(mainDispatcher)

    @After
    fun tearDown() {
        storeScope.cancel()
        Dispatchers.resetMain()
    }

    private fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = storeScope) { File(tmp.root, "$name.preferences_pb") }

    private fun viewModel() = MojBrojViewModel(
        statsRepository = StatsRepository(statsStore),
        dailyRepository = DailyChallengeRepository(dailyStore),
        settingsRepository = SettingsRepository(settingsStore),
        roundGenerator = GameRoundGenerator(Random(1))
    )

    private fun MojBrojViewModel.awaitState(predicate: (UiState) -> Boolean): UiState = runBlocking {
        withTimeout(5_000) { uiState.first(predicate) }
    }

    private val MojBrojViewModel.state get() = uiState.value

    @Test
    fun `number tile right after another number is ignored`() {
        val vm = viewModel()
        vm.startNewGame()

        vm.appendNumber(0)
        vm.appendNumber(1)

        assertEquals(listOf(0), vm.state.usedTileIndices)
        assertEquals(listOf(vm.state.currentRound!!.numbers[0].toString()), vm.state.expressionTokens)
    }

    @Test
    fun `number tile right after closing parenthesis is ignored`() {
        val vm = viewModel()
        vm.startNewGame()

        vm.appendToken("(")
        vm.appendNumber(0)
        vm.appendToken("+")
        vm.appendNumber(1)
        vm.appendToken(")")
        vm.appendNumber(2)

        assertEquals(listOf(0, 1), vm.state.usedTileIndices)
    }

    @Test
    fun `number tile after operator is accepted and backspace frees it`() {
        val vm = viewModel()
        vm.startNewGame()
        val numbers = vm.state.currentRound!!.numbers

        vm.appendNumber(0)
        vm.appendToken("+")
        vm.appendNumber(1)
        assertEquals("${numbers[0]}+${numbers[1]}", vm.state.expression)
        assertEquals(listOf(0, 1), vm.state.usedTileIndices)

        vm.removeLastToken()
        assertEquals(listOf(0), vm.state.usedTileIndices)
        vm.appendNumber(1)
        assertEquals(listOf(0, 1), vm.state.usedTileIndices)
    }

    @Test
    fun `leaving the daily challenge early still uses up today's attempt`() {
        val vm = viewModel()
        vm.startDailyChallenge()
        assertEquals(AppScreen.GAME, vm.state.screen)

        vm.exitCurrentGame()
        vm.awaitState { it.daily.playedToday() }

        vm.startDailyChallenge()
        assertEquals(AppScreen.HOME, vm.state.screen)
    }

    @Test
    fun `finishing the daily challenge records its result once`() {
        val vm = viewModel()
        vm.startDailyChallenge()
        val round = vm.state.currentRound!!

        vm.appendNumber(0)
        vm.submit()
        vm.awaitState { it.phase == RoundPhase.RESULT_SHOWN }

        val expected = abs(round.target - round.numbers[0])
        val daily = vm.awaitState { it.daily.lastDistance == expected }.daily
        assertEquals(1, daily.dailyStreak)
    }

    @Test
    fun `settings survive a new view model`() {
        val first = viewModel()
        first.updateRoundDuration(120)
        first.updateDifficultyMode(DifficultyMode.KIDS)
        first.updateSolvableOnly(true)
        runBlocking { SettingsRepository(settingsStore).settings.first { it.solvableOnly } }

        val second = viewModel()
        val state = second.awaitState { it.roundDurationSec == 120 }
        assertEquals(DifficultyMode.KIDS, state.difficultyMode)
        assertTrue(state.solvableOnly)
    }

    @Test
    fun `settings are clamped to valid ranges`() {
        val vm = viewModel()
        vm.updateRoundDuration(5)
        assertEquals(30, vm.state.roundDurationSec)

        vm.updateRoundDuration(1000)
        assertEquals(300, vm.state.roundDurationSec)
    }

    @Test
    fun `solvable only rounds have an exact solution`() {
        val vm = viewModel()
        vm.updateSolvableOnly(true)
        repeat(5) {
            vm.startNewGame()
            val round = vm.awaitState { it.phase == RoundPhase.IN_PROGRESS }.currentRound!!
            assertEquals(0, Solver(maxDurationMs = 3000).solve(round).distance)
            vm.exitCurrentGame()
        }
    }

    @Test
    fun `hint reveals one step built from the round's numbers, once`() {
        val vm = viewModel()
        vm.startNewGame()
        val round = vm.state.currentRound!!
        assertTrue(vm.state.canHint)

        vm.showHint()
        val hint = vm.awaitState { it.hint != null }.hint!!

        assertTrue(hint.left in round.numbers && hint.right in round.numbers)
        assertFalse(vm.state.canHint)
    }

    @Test
    fun `hint is not available in the daily challenge`() {
        val vm = viewModel()
        vm.startDailyChallenge()

        assertFalse(vm.state.canHint)
        vm.showHint()
        assertFalse(vm.state.hintUsed)
        assertNull(vm.state.hint)
    }

    @Test
    fun `new round clears the previous hint`() {
        val vm = viewModel()
        vm.startNewGame()
        vm.showHint()
        vm.awaitState { it.hint != null }

        vm.exitCurrentGame()
        vm.startNewGame()

        assertFalse(vm.state.hintUsed)
        assertNull(vm.state.hint)
        assertNotNull(vm.state.currentRound)
    }
}
