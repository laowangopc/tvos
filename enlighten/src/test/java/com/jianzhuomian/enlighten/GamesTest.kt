package com.jianzhuomian.enlighten

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GamesTest {
    @Test fun mazesAlwaysSolvableAndPerfect() {
        for (lv in 0 until Games.LEVELS) repeat(50) { seed ->
            val n = Games.mazeSize(lv)
            val m = Games.maze(n, Random(seed))
            val d = m.shortest()
            assertTrue("能从左上走到右下", d >= 2 * (n - 1))
            // 完美迷宫：n×n 个格子之间正好 n×n-1 条通道（没有环，不会绕圈）
            var open = 0
            for (r in 0 until n) for (c in 0 until n) { if (m.open(r, c, 2) && c < n - 1) open++; if (m.open(r, c, 4) && r < n - 1) open++ }
            assertEquals(n * n - 1, open)
            // 外圈封死
            for (i in 0 until n) { assertTrue(!m.open(0, i, 1)); assertTrue(!m.open(n - 1, i, 4)); assertTrue(!m.open(i, 0, 8)); assertTrue(!m.open(i, n - 1, 2)) }
        }
    }

    @Test fun puzzleShuffledAndMinSwaps() {
        for (lv in 0 until Games.LEVELS) repeat(50) { seed ->
            val n = Games.puzzleSize(lv)
            val a = Games.shuffled(n, Random(seed))
            assertEquals((0 until n * n).toSet(), a.toSet())
            assertTrue("打乱了", a.withIndex().any { (i, v) -> i != v })
        }
        assertEquals(1, Games.minSwaps(intArrayOf(1, 0, 2, 3)))
        assertEquals(2, Games.minSwaps(intArrayOf(1, 2, 0, 3)))
        assertEquals(0, Games.minSwaps(intArrayOf(0, 1, 2, 3)))
    }

    @Test fun starsAndLevels() {
        assertEquals(3, Games.memoryStars(6, 8)); assertEquals(2, Games.memoryStars(6, 12)); assertEquals(1, Games.memoryStars(6, 13))
        assertEquals(3, Games.mistakeStars(0)); assertEquals(1, Games.mistakeStars(5))
        assertEquals(3, Games.mazeStars(10, 12)); assertEquals(1, Games.mazeStars(10, 30))
        assertTrue(Games.free(0) && !Games.free(1))
        assertTrue("每关的牌放得下", (0 until Games.LEVELS).all { Games.memoryPairs(it) * 2 <= 16 })
        assertTrue(Phrases.common().containsAll(Games.phrases()))
    }
}
