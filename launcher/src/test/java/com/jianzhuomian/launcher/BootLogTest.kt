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
        BootLog.add(ctx, "收到开机广播")
        BootLog.add(ctx, "无障碍守护已启动")
        val l = BootLog.lines(ctx)
        assertEquals(2, l.size)
        assertTrue(l[0], l[0].endsWith("收到开机广播"))
        repeat(100) { BootLog.add(ctx, "前台：x") }
        assertEquals("最多记 40 行", 40, BootLog.lines(ctx).size)
    }
}
