package com.mojbroj.core

import com.mojbroj.core.model.GameRound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SolverTest {
    @Test
    fun `solver finds exact solution when one exists`() {
        val solver = Solver(maxDurationMs = 3000)
        val round = GameRound(target = 800, numbers = listOf(25, 75, 8, 1, 2, 3))

        val result = solver.solve(round)
        assertEquals(0, result.distance)
        assertEquals(800, result.result)
    }

    @Test
    fun `solver finds exact solution that needs all six numbers`() {
        // ((100 + 6) * 3 * 75 - 50) / 25 = 952
        val round = GameRound(target = 952, numbers = listOf(25, 50, 75, 100, 3, 6))

        val result = Solver(maxDurationMs = 3000).solve(round)
        assertEquals(0, result.distance)
        assertEquals(952, result.result)
    }

    @Test
    fun `solver always returns some candidate`() {
        val solver = Solver(maxDurationMs = 1)
        val round = GameRound(target = 999, numbers = listOf(1, 1, 1, 1, 1, 1))

        val result = solver.solve(round)
        assertTrue(result.expression.isNotBlank())
    }

    @Test
    fun `solver returns true closest result when target is unreachable`() {
        // Six ones can reach at most (1+1+1)*(1+1+1) = 9.
        val round = GameRound(target = 999, numbers = listOf(1, 1, 1, 1, 1, 1))

        val result = Solver(maxDurationMs = 3000).solve(round)
        assertEquals(9, result.result)
        assertEquals(990, result.distance)
    }

    @Test
    fun `solver result is valid for random rounds`() {
        val generator = GameRoundGenerator(Random(1234))
        val evaluator = ExpressionEvaluator()
        val validator = ExpressionValidator()
        val solver = Solver(maxDurationMs = 3000)

        repeat(200) {
            val round = generator.createRound(if (it % 4 == 0) DifficultyMode.KIDS else DifficultyMode.STANDARD)
            val result = solver.solve(round)

            val evaluated = evaluator.evaluate(result.expression).getOrThrow()
            assertEquals("$round -> ${result.expression}", result.result, evaluated.result)
            assertTrue("$round -> ${result.expression}", validator.validateUsedNumbers(evaluated.tokens, round.numbers).isSuccess)
            assertEquals(abs(round.target - result.result), result.distance)
        }
    }

    @Test
    fun `solver is deterministic`() {
        val generator = GameRoundGenerator(Random(99))
        repeat(20) {
            val round = generator.createRound()
            assertEquals(Solver(maxDurationMs = 3000).solve(round), Solver(maxDurationMs = 3000).solve(round))
        }
    }
}
