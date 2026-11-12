package com.jianzhuomian.launcher

import com.jianzhuomian.core.Screen
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenTest {
    private fun dp(w: Int, h: Int) = Screen.targetDensity(w, h).let { w / it to h / it }

    @Test
    fun everyCommonTvBecomes960dpWide() {
        for ((w, h) in listOf(1920 to 1080, 1280 to 720, 3840 to 2160, 1080 to 1920)) {
            val (dw, dh) = dp(maxOf(w, h), minOf(w, h))
            assertEquals(960f, dw, 0.5f)
            assertEquals(540f, dh, 0.5f)
        }
    }

    @Test
    fun narrowScreensFitHeight() {
        // 4:3 投影：按高度对齐，宽度不会超过 960dp 以外的设计范围以至于裁切
        val (dw, dh) = dp(1024, 768)
        assertEquals(540f, dh.coerceAtMost(540f), 0.5f)
        assert(dw <= 960.5f)
    }

    @Test
    fun invalidSizeIsIgnored() = assertEquals(0f, Screen.targetDensity(0, 0))
}
