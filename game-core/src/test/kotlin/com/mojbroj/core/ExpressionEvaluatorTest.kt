package com.mojbroj.core

import com.mojbroj.core.model.SolutionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpressionEvaluatorTest {
    private val evaluator = ExpressionEvaluator()

    @Test
    fun `evaluate handles precedence and parentheses`() {
        val result = evaluator.evaluate("(25+75)*8")
        assertTrue(result.isSuccess)
        assertEquals(800, result.getOrThrow().result)
    }

    @Test
    fun `evaluate rejects non-integer division`() {
        val result = evaluator.evaluate("5/2")
        assertTrue(result.isFailure)
    }

    @Test
    fun `evaluate rejects negative intermediate result`() {
        val result = evaluator.evaluate("3-5")
        assertTrue(result.isFailure)
    }

    @Test
    fun `firstStep returns innermost operation of nested expression`() {
        assertEquals(SolutionStep(100, '+', 6, 106), evaluator.firstStep("((100+6)*3*75-50)/25"))
    }

    @Test
    fun `firstStep returns parenthesised operation first`() {
        assertEquals(SolutionStep(3, '+', 4, 7), evaluator.firstStep("2*(3+4)"))
    }

    @Test
    fun `firstStep respects operator precedence`() {
        assertEquals(SolutionStep(3, '*', 4, 12), evaluator.firstStep("2+3*4"))
    }

    @Test
    fun `firstStep returns null for a single number`() {
        assertNull(evaluator.firstStep("7"))
    }

    @Test
    fun `firstStep returns null for invalid input`() {
        assertNull(evaluator.firstStep(""))
        assertNull(evaluator.firstStep("2+"))
        assertNull(evaluator.firstStep("2+3+"))
        assertNull(evaluator.firstStep("(2+3"))
        assertNull(evaluator.firstStep("3-5"))
        assertNull(evaluator.firstStep("2a+3"))
    }
}
