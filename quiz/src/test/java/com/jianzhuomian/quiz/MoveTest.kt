package com.jianzhuomian.quiz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class MoveTest {
    private val min = 60_000L

    @Test fun countsContinuousWatching() {
        Move.reset(0); Move.seen(1)            // 刚开机：从现在开始算
        val start = 10 * min
        Move.seen(start)                       // 关屏超过 5 分钟后重新开始
        assertEquals(start, Move.watchSince)
        var t = start
        while (t < start + 29 * min) { t += 5_000; Move.seen(t) }
        assertFalse(Move.due(t, 30))
        while (t < start + 30 * min) { t += 5_000; Move.seen(t) }
        assertTrue(Move.due(t, 30))
        assertFalse("关闭时不弹", Move.due(t, 0))
        Move.reset(t)
        assertFalse(Move.due(t + min, 30))
    }

    @Test fun screenOffRestarts() {
        Move.reset(0); Move.seen(1)
        Move.seen(1 + 25 * min)                // 中间关屏 25 分钟
        assertFalse(Move.due(1 + 26 * min, 30))
    }

    @Test fun pickThreeMovesAndOneForEyes() {
        repeat(30) {
            val p = Move.pick(Random(it))
            assertEquals(Move.COUNT, p.size)
            assertEquals(p.size, p.toSet().size)
            assertTrue(p.last() in Move.EYES)
            assertTrue(p.dropLast(1).all { m -> m in Move.BODY })
        }
    }

    /** 把要录音的句子写到 build/move_phrases.txt，给 tools/gen_audio.py 用 */
    @Test fun exportPhrases() {
        val all = Move.phrases()
        assertEquals(all.size, all.toSet().size)
        File("build").mkdirs()
        File("build/move_phrases.txt").writeText(all.joinToString("\n") { Move.audioFile(it) + "\t" + it } + "\n")
    }
}
