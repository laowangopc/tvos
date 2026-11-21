package com.jianzhuomian.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BootLogTest {
    @Test fun recordsStepsOfThisBoot() {
        val ctx = RuntimeEnvironment.getApplication()
        BootLog.start(ctx, "待机唤醒")
        BootLog.add(ctx, "屏幕点亮")
        BootLog.add(ctx, "前台：com.coocaa.homepage")
        val l = BootLog.lines(ctx)
        assertEquals(3, l.size)
        assertTrue(l[0], l[0].startsWith("待机唤醒"))
        assertTrue(l[1], l[1].endsWith("屏幕点亮"))
        repeat(100) { BootLog.add(ctx, "前台：x") }
        assertEquals("最多记 40 行", 40, BootLog.lines(ctx).size)
    }
}
