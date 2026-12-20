package com.mojbroj.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mojbroj.app.data.DailyChallengeRepository
import com.mojbroj.app.data.DailyChallengeState
import com.mojbroj.app.data.GameSettings
import com.mojbroj.app.data.PlayerStats
import com.mojbroj.app.data.SettingsRepository
import com.mojbroj.app.data.StatsRepository
import com.mojbroj.app.data.currentEpochDay
import com.mojbroj.app.data.dailyDataStore
import com.mojbroj.app.data.dataStore
import com.mojbroj.app.data.settingsDataStore
import com.mojbroj.core.DifficultyMode
import com.mojbroj.core.ExpressionEvaluator
import com.mojbroj.core.GameRoundGenerator
import com.mojbroj.core.SolutionEvaluator
import com.mojbroj.core.Solver
import com.mojbroj.core.model.EvaluationStatus
import com.mojbroj.core.model.GameRound
import com.mojbroj.core.model.SolutionStep
import com.mojbroj.core.model.SolverResult
import com.mojbroj.core.model.SubmittedSolution
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

enum class AppScreen {
    HOME,
    RULES,
    SETTINGS,
    GAME,
    RESULT
}

enum class RoundPhase {
    IDLE,
    IN_PROGRESS,
    SUBMITTED,
    TIME_UP,
    RESULT_SHOWN
}

data class UiState(
    val screen: AppScreen = AppScreen.HOME,
    val phase: RoundPhase = RoundPhase.IDLE,
    val currentRound: GameRound? = null,
    val expressionTokens: List<String> = emptyList(),
    val usedTileIndices: List<Int> = emptyList(),
    val roundDurationSec: Int = GameSettings.DEFAULT_ROUND_DURATION_SEC,
    val timerSec: Int = GameSettings.DEFAULT_ROUND_DURATION_SEC,
    val elapsedSec: Int = 0,
    val difficultyMode: DifficultyMode = DifficultyMode.STANDARD,
    val solvableOnly: Boolean = false,
    /** Set once the player asks for a hint this round; [hint] stays null if the best solution is a single number. */
    val hintUsed: Boolean = false,
    val hint: SolutionStep? = null,
    val isDailyRound: Boolean = false,
    val submitted: SubmittedSolution? = null,
    val solverResult: SolverResult? = null,
    val stats: PlayerStats = PlayerStats(),
    val daily: DailyChallengeState = DailyChallengeState(),
    val validationError: String? = null
) {
    val expression: String get() = expressionTokens.joinToString("")

    /** Kids mode has no countdown; the round ends only on submit. */
    val isTimedRound: Boolean get() = difficultyMode != DifficultyMode.KIDS

    /** True while the solver is computing the best solution off the main thread. */
    val isEvaluating: Boolean get() = phase == RoundPhase.SUBMITTED || phase == RoundPhase.TIME_UP

    /** Hints would make the shared daily challenge trivial, so they're off there. */
    val canHint: Boolean get() = phase == RoundPhase.IN_PROGRESS && !isDailyRound && !hintUsed

    val settings: GameSettings get() = GameSettings(roundDurationSec, difficultyMode, solvableOnly)
}

class MojBrojViewModel(
    private val statsRepository: StatsRepository,
    private val dailyRepository: DailyChallengeRepository,
    private val settingsRepository: SettingsRepository,
    private val roundGenerator: GameRoundGenerator = GameRoundGenerator(),
    private val expressionEvaluator: ExpressionEvaluator = ExpressionEvaluator(),
    private val solutionEvaluator: SolutionEvaluator = SolutionEvaluator(),
    private val solver: Solver = Solver(maxDurationMs = 1800L)
) : ViewModel() {
    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    private var timerJob: Job? = null

    // Solving starts as soon as the round begins, so the result is usually
    // ready by the time the player submits.
    private var solverDeferred: Deferred<SolverResult>? = null
    private var dailyEpochDay = -1L
    private var settingsChangedLocally = false

    init {
        viewModelScope.launch {
            statsRepository.stats.collect { stats ->
                _uiState.update { it.copy(stats = stats) }
            }
        }
        viewModelScope.launch {
            dailyRepository.state.collect { daily ->
                _uiState.update { it.copy(daily = daily) }
            }
        }
        // Loaded once: afterwards the UI state is the source of truth and writes go through to disk,
        // so a late emission of an older snapshot can't undo a newer change.
        viewModelScope.launch {
            settingsRepository.settings.first().let { settings ->
                if (settingsChangedLocally) return@let
                _uiState.update {
                    it.copy(
                        roundDurationSec = settings.roundDurationSec,
                        difficultyMode = settings.difficultyMode,
                        solvableOnly = settings.solvableOnly
                    )
                }
            }
        }
    }

    fun openHome() {
        _uiState.update { it.copy(screen = AppScreen.HOME) }
    }

    fun openRules() {
        _uiState.update { it.copy(screen = AppScreen.RULES) }
    }

    fun openSettings() {
        _uiState.update { it.copy(screen = AppScreen.SETTINGS) }
    }

    fun updateRoundDuration(value: Int) {
        val normalized = value.coerceIn(GameSettings.ROUND_DURATION_RANGE)
        updateSettings { it.copy(roundDurationSec = normalized, timerSec = normalized) }
    }

    fun updateDifficultyMode(mode: DifficultyMode) {
        updateSettings { it.copy(difficultyMode = mode) }
    }

    fun updateSolvableOnly(enabled: Boolean) {
        updateSettings { it.copy(solvableOnly = enabled) }
    }

    /** Updates the screen right away and persists in the background. */
    private fun updateSettings(transform: (UiState) -> UiState) {
        settingsChangedLocally = true
        _uiState.update(transform)
        val settings = _uiState.value.settings
        viewModelScope.launch { settingsRepository.save(settings) }
    }

    fun startGame(mode: DifficultyMode) {
        updateDifficultyMode(mode)
        startNewGame()
    }

    fun startNewGame() {
        val state = _uiState.value
        if (!state.solvableOnly) {
            beginRound(roundGenerator.createRound(state.difficultyMode), isDaily = false)
            return
        }
        viewModelScope.launch {
            val (round, solution) = withContext(Dispatchers.Default) {
                createSolvableRound(state.difficultyMode)
            }
            beginRound(round, isDaily = false, solution = solution)
        }
    }

    private fun createSolvableRound(mode: DifficultyMode): Pair<GameRound, SolverResult> {
        var last: Pair<GameRound, SolverResult>? = null
        repeat(SOLVABLE_MAX_ATTEMPTS) {
            val round = roundGenerator.createRound(mode)
            val solution = solver.solve(round)
            if (solution.distance == 0) return round to solution
            last = round to solution
        }
        // shortcut: after SOLVABLE_MAX_ATTEMPTS misses the last round is played as is; ~2.4% of rounds miss, so practically never.
        return last!!
    }

    fun showHint() {
        val state = _uiState.value
        if (!state.canHint) return
        val deferred = solverDeferred ?: return
        _uiState.update { it.copy(hintUsed = true) }
        viewModelScope.launch {
            val step = expressionEvaluator.firstStep(deferred.await().expression)
            _uiState.update {
                if (it.phase == RoundPhase.IN_PROGRESS && it.currentRound === state.currentRound) it.copy(hint = step) else it
            }
        }
    }

    fun startDailyChallenge() {
        val todayEpochDay = currentEpochDay()
        if (_uiState.value.daily.playedToday(todayEpochDay)) return
        val round = GameRoundGenerator(Random(todayEpochDay)).createRound(DifficultyMode.STANDARD)
        _uiState.update { it.copy(difficultyMode = DifficultyMode.STANDARD) }
        dailyEpochDay = todayEpochDay
        beginRound(round, isDaily = true)
        // Mark the attempt as used up front, so leaving or killing the app mid-round can't buy a retry.
        viewModelScope.launch {
            dailyRepository.recordResult(epochDay = todayEpochDay, distance = -1, isExact = false)
        }
    }

    private fun beginRound(round: GameRound, isDaily: Boolean, solution: SolverResult? = null) {
        timerJob?.cancel()
        solverDeferred?.cancel()
        solverDeferred = if (solution != null) {
            CompletableDeferred(solution)
        } else {
            viewModelScope.async(Dispatchers.Default) { solver.solve(round) }
        }
        val state = _uiState.value
        _uiState.update {
            it.copy(
                screen = AppScreen.GAME,
                phase = RoundPhase.IN_PROGRESS,
                currentRound = round,
                expressionTokens = emptyList(),
                usedTileIndices = emptyList(),
                timerSec = if (isDaily) DAILY_ROUND_DURATION_SEC else state.roundDurationSec,
                elapsedSec = 0,
                isDailyRound = isDaily,
                hintUsed = false,
                hint = null,
                submitted = null,
                solverResult = null,
                validationError = null
            )
        }
        startTimer()
    }

    fun appendToken(token: String) {
        if (_uiState.value.phase != RoundPhase.IN_PROGRESS) return
        _uiState.update { it.copy(expressionTokens = it.expressionTokens + token, validationError = null) }
    }

    /** Adds the number from the tapped tile, so with duplicates exactly that tile is spent. */
    fun appendNumber(tileIndex: Int) {
        val state = _uiState.value
        if (state.phase != RoundPhase.IN_PROGRESS) return
        val round = state.currentRound ?: return
        val number = round.numbers.getOrNull(tileIndex) ?: return
        if (tileIndex in state.usedTileIndices) return
        // Two numbers in a row would be read as one multi-digit number (2 then 5 -> 25).
        val last = state.expressionTokens.lastOrNull()
        if (last != null && (last.toIntOrNull() != null || last == ")")) return
        _uiState.update {
            it.copy(
                expressionTokens = it.expressionTokens + number.toString(),
                usedTileIndices = it.usedTileIndices + tileIndex,
                validationError = null
            )
        }
    }

    fun removeLastToken() {
        if (_uiState.value.phase != RoundPhase.IN_PROGRESS) return
        _uiState.update { current ->
            val removedNumber = current.expressionTokens.lastOrNull()?.toIntOrNull() != null
            current.copy(
                expressionTokens = current.expressionTokens.dropLast(1),
                usedTileIndices = if (removedNumber) current.usedTileIndices.dropLast(1) else current.usedTileIndices,
                validationError = null
            )
        }
    }

    fun submit() {
        val state = _uiState.value
        if (state.phase != RoundPhase.IN_PROGRESS) return
        evaluateRound(RoundPhase.SUBMITTED)
    }

    fun playAgain() {
        _uiState.update { it.copy(screen = AppScreen.HOME, phase = RoundPhase.IDLE, isDailyRound = false) }
    }

    fun exitCurrentGame() {
        timerJob?.cancel()
        solverDeferred?.cancel()
        solverDeferred = null
        _uiState.update {
            it.copy(
                screen = AppScreen.HOME,
                phase = RoundPhase.IDLE,
                currentRound = null,
                expressionTokens = emptyList(),
                usedTileIndices = emptyList(),
                timerSec = it.roundDurationSec,
                elapsedSec = 0,
                isDailyRound = false,
                hintUsed = false,
                hint = null,
                submitted = null,
                solverResult = null,
                validationError = null
            )
        }
    }

    private fun startTimer() {
        timerJob = viewModelScope.launch {
            while (_uiState.value.phase == RoundPhase.IN_PROGRESS) {
                delay(1000)
                if (_uiState.value.phase != RoundPhase.IN_PROGRESS) break
                _uiState.update { state ->
                    if (state.isTimedRound) {
                        state.copy(timerSec = state.timerSec - 1, elapsedSec = state.elapsedSec + 1)
                    } else {
                        state.copy(elapsedSec = state.elapsedSec + 1)
                    }
                }
                val state = _uiState.value
                if (state.isTimedRound && state.timerSec <= 0 && state.phase == RoundPhase.IN_PROGRESS) {
                    evaluateRound(RoundPhase.TIME_UP)
                    break
                }
            }
        }
    }

    private fun evaluateRound(submitPhase: RoundPhase) {
        timerJob?.cancel()
        val state = _uiState.value
        val round = state.currentRound ?: return
        val expression = state.expression

        _uiState.update { it.copy(phase = submitPhase) }

        viewModelScope.launch {
            val submitted = withContext(Dispatchers.Default) {
                solutionEvaluator.evaluate(round, expression)
            }
            val solverResult = solverDeferred?.await()
                ?: withContext(Dispatchers.Default) { solver.solve(round) }

            val isExact = submitted.status == EvaluationStatus.EXACT
            statsRepository.recordGame(
                distance = if (submitted.isValid) submitted.distance else 0,
                isExact = isExact,
                isValid = submitted.isValid,
                usedHint = state.hintUsed,
                solveTimeSec = _uiState.value.elapsedSec
            )
            if (state.isDailyRound) {
                dailyRepository.recordResult(
                    epochDay = dailyEpochDay,
                    distance = if (submitted.isValid) submitted.distance else -1,
                    isExact = isExact
                )
            }

            _uiState.update {
                it.copy(
                    phase = RoundPhase.RESULT_SHOWN,
                    screen = AppScreen.RESULT,
                    submitted = submitted,
                    solverResult = solverResult,
                    validationError = if (!submitted.isValid) "Nevalidan izraz ili nedozvoljeni brojevi." else null
                )
            }
        }
    }

    companion object {
        const val DAILY_ROUND_DURATION_SEC = 90
        private const val SOLVABLE_MAX_ATTEMPTS = 50
    }
}

class MojBrojViewModelFactory(private val context: Context) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return MojBrojViewModel(
            statsRepository = StatsRepository(context.dataStore),
            dailyRepository = DailyChallengeRepository(context.dailyDataStore),
            settingsRepository = SettingsRepository(context.settingsDataStore)
        ) as T
    }
}
