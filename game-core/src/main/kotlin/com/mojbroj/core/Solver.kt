package com.mojbroj.core

import com.mojbroj.core.model.GameRound
import com.mojbroj.core.model.SolverResult
import kotlin.math.abs

class Solver(
    private val maxDurationMs: Long = 1200L
) {
    private sealed interface Expr {
        fun precedence(): Int
        fun render(): String
    }

    private data class ValueExpr(val value: Int) : Expr {
        override fun precedence(): Int = 3
        override fun render(): String = value.toString()
    }

    private data class BinaryExpr(val op: Char, val left: Expr, val right: Expr) : Expr {
        override fun precedence(): Int = if (op == '+' || op == '-') 1 else 2

        override fun render(): String {
            val leftText = renderChild(left, isRight = false)
            val rightText = renderChild(right, isRight = true)
            return "$leftText$op$rightText"
        }

        private fun renderChild(child: Expr, isRight: Boolean): String {
            val text = child.render()
            if (child !is BinaryExpr) return text
            if (child.precedence() < precedence()) return "($text)"
            if (isRight && child.precedence() == precedence() && (op == '-' || op == '/')) {
                return "($text)"
            }
            return text
        }
    }

    fun solve(round: GameRound): SolverResult {
        val start = System.nanoTime()
        val deadline = start + maxDurationMs * 1_000_000

        var best = SolverResult(
            expression = round.numbers.first().toString(),
            result = round.numbers.first(),
            distance = abs(round.target - round.numbers.first())
        )

        fun updateBest(value: Int, expression: Expr) {
            val distance = abs(round.target - value)
            val rendered = expression.render()
            if (distance < best.distance || (distance == best.distance && rendered.length < best.expression.length)) {
                best = SolverResult(expression = rendered, result = value, distance = distance)
            }
        }

        // Working set lives in two arrays; a merged pair is written into slot i and slot j takes the last item.
        val values = round.numbers.toIntArray()
        val exprs = Array<Expr>(values.size) { ValueExpr(values[it]) }

        fun sameNode(x: Int, y: Int) = values[x] == values[y] && exprs[x] == exprs[y]

        // Pairs made of nodes identical to an earlier pair produce the same subtrees, so skip them.
        fun isDuplicatePair(i: Int, j: Int): Boolean =
            (0 until i).any { sameNode(it, i) } || (0 until j).any { it != i && sameNode(it, j) }

        fun shouldStop() = best.distance == 0 || System.nanoTime() > deadline

        fun search(size: Int) {
            if (shouldStop()) return
            for (i in 0 until size) {
                for (j in i + 1 until size) {
                    if (isDuplicatePair(i, j)) continue
                    val a = values[i]
                    val b = values[j]
                    val ea = exprs[i]
                    val eb = exprs[j]
                    values[j] = values[size - 1]
                    exprs[j] = exprs[size - 1]

                    fun tryCandidate(value: Int, op: Char, left: Expr, right: Expr) {
                        if (best.distance == 0) return
                        // Most candidates sit on the last level and never win, so build the node lazily.
                        val canWin = abs(round.target - value) <= best.distance
                        if (!canWin && size == 2) return
                        val expression = BinaryExpr(op, left, right)
                        if (canWin) updateBest(value, expression)
                        values[i] = value
                        exprs[i] = expression
                        if (size > 2) search(size - 1)
                    }

                    // Trivial results (x*1, x/1, a-b == 0, a-b == b, a/b == b) are skipped: an expression
                    // without them gives the same value and renders shorter.
                    tryCandidate(a + b, '+', ea, eb)
                    if (a != 1 && b != 1) tryCandidate(a * b, '*', ea, eb)
                    if (a > b && a - b != b) tryCandidate(a - b, '-', ea, eb)
                    if (b > a && b - a != a) tryCandidate(b - a, '-', eb, ea)
                    if (b > 1 && a % b == 0 && a / b != b) tryCandidate(a / b, '/', ea, eb)
                    if (b > a && a > 1 && b % a == 0 && b / a != a) tryCandidate(b / a, '/', eb, ea)

                    values[i] = a
                    values[j] = b
                    exprs[i] = ea
                    exprs[j] = eb
                    if (shouldStop()) return
                }
            }
        }

        search(values.size)
        return best
    }
}
