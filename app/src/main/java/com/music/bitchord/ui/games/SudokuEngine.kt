package com.music.bitchord.ui.games

import kotlin.random.Random

enum class SudokuDifficulty(val label: String, val clues: Int) {
    EASY("easy", 40),
    MEDIUM("medium", 34),
    HARD("hard", 30),
    EXPERT("expert", 27),
    EXTREME("extreme", 24),
}

/** Puzzle generation and solving, on a flat 81-cell grid (0 = empty). */
object SudokuEngine {
    private const val ALL = 0x3FE // bits 1..9

    fun row(i: Int) = i / 9
    fun col(i: Int) = i % 9
    fun box(i: Int) = (i / 27) * 3 + (i % 9) / 3

    fun peers(a: Int, b: Int): Boolean =
        a != b && (row(a) == row(b) || col(a) == col(b) || box(a) == box(b))

    private class Masks(g: IntArray) {
        val rows = IntArray(9)
        val cols = IntArray(9)
        val boxes = IntArray(9)

        init {
            for (i in 0 until 81) if (g[i] != 0) set(i, g[i])
        }

        fun set(i: Int, d: Int) {
            val bit = 1 shl d
            rows[row(i)] = rows[row(i)] or bit
            cols[col(i)] = cols[col(i)] or bit
            boxes[box(i)] = boxes[box(i)] or bit
        }

        fun clear(i: Int, d: Int) {
            val bit = (1 shl d).inv()
            rows[row(i)] = rows[row(i)] and bit
            cols[col(i)] = cols[col(i)] and bit
            boxes[box(i)] = boxes[box(i)] and bit
        }

        fun candidates(i: Int): Int = ALL and (rows[row(i)] or cols[col(i)] or boxes[box(i)]).inv()
    }

    /** How many solutions [grid] has, counting no further than [limit]. */
    fun countSolutions(grid: IntArray, limit: Int = 2): Int {
        val g = grid.copyOf()
        return count(g, Masks(g), limit)
    }

    private fun count(g: IntArray, m: Masks, limit: Int): Int {
        var best = -1
        var bestMask = 0
        var bestCount = 10
        for (i in 0 until 81) {
            if (g[i] != 0) continue
            val c = m.candidates(i)
            val n = Integer.bitCount(c)
            if (n == 0) return 0
            if (n < bestCount) {
                best = i; bestMask = c; bestCount = n
                if (n == 1) break
            }
        }
        if (best < 0) return 1
        var total = 0
        for (d in 1..9) {
            if (bestMask and (1 shl d) == 0) continue
            g[best] = d
            m.set(best, d)
            total += count(g, m, limit - total)
            m.clear(best, d)
            g[best] = 0
            if (total >= limit) break
        }
        return total
    }

    private fun fill(g: IntArray, m: Masks, rnd: Random): Boolean {
        var best = -1
        var bestMask = 0
        var bestCount = 10
        for (i in 0 until 81) {
            if (g[i] != 0) continue
            val c = m.candidates(i)
            val n = Integer.bitCount(c)
            if (n == 0) return false
            if (n < bestCount) {
                best = i; bestMask = c; bestCount = n
            }
        }
        if (best < 0) return true
        for (d in (1..9).shuffled(rnd)) {
            if (bestMask and (1 shl d) == 0) continue
            g[best] = d
            m.set(best, d)
            if (fill(g, m, rnd)) return true
            m.clear(best, d)
            g[best] = 0
        }
        return false
    }

    /** A fresh puzzle with exactly one solution, and that solution. */
    fun generate(difficulty: SudokuDifficulty, rnd: Random = Random.Default): Pair<IntArray, IntArray> {
        val solution = IntArray(81)
        fill(solution, Masks(solution), rnd)
        val puzzle = solution.copyOf()
        var clues = 81
        for (i in (0 until 81).shuffled(rnd)) {
            if (clues <= difficulty.clues) break
            val keep = puzzle[i]
            puzzle[i] = 0
            if (countSolutions(puzzle, 2) != 1) puzzle[i] = keep else clues--
        }
        return puzzle to solution
    }
}
