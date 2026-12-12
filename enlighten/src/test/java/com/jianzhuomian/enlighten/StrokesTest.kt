package com.jianzhuomian.enlighten

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StrokesTest {
    private val ctx = RuntimeEnvironment.getApplication()

    @Test fun everyCourseCharHasStrokes() {
        val chars = File("src/main/assets/course").listFiles()!!.filter { it.name.startsWith("hanzi") }
            .flatMap { Courses.parseHanzi(it.readText()) }.map { it.c }
        assertTrue(chars.isNotEmpty())
        for (c in chars) {
            val ch = Strokes.get(ctx, c)!!
            assertEquals("$c 轮廓和中线一样多", ch.outlines.size, ch.medians.size)
            assertTrue(c, ch.outlines.isNotEmpty())
        }
        assertTrue("许可证随数据一起", File("src/main/assets/stroke/ARPHICPL.TXT").exists())
    }

    @Test fun strokeCountsAndDirections() {
        // 常见字的笔画数
        mapOf("日" to 4, "月" to 4, "山" to 3, "人" to 2, "口" to 3, "木" to 4, "田" to 5).forEach { (c, n) ->
            assertEquals(c, n, Strokes.get(ctx, c)!!.outlines.size)
        }
        // 「一」是横：向右；「山」第一笔是竖：向下
        val shan = Strokes.get(ctx, "山")!!
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_DOWN), Strokes.keysFor(shan.medians[0]))
        val mu = Strokes.get(ctx, "木")!!
        assertEquals("木 第一笔是横", setOf(KeyEvent.KEYCODE_DPAD_RIGHT), Strokes.keysFor(mu.medians[0]))
        assertEquals("木 第二笔是竖", setOf(KeyEvent.KEYCODE_DPAD_DOWN), Strokes.keysFor(mu.medians[1]))
        assertTrue("木 第三笔是撇：往左下", KeyEvent.KEYCODE_DPAD_LEFT in Strokes.keysFor(mu.medians[2]))
        assertTrue("木 第四笔是点：往右下", KeyEvent.KEYCODE_DPAD_RIGHT in Strokes.keysFor(mu.medians[3]))
    }
}
