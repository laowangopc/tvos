package com.jianzhuomian.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 开机 / 待机唤醒守护：刚开机的几分钟里把简桌面叫出来 */
class BootGuardTest {
    private val allow = setOf("com.jianzhuomian.launcher", "com.jianzhuomian.quiz", "com.android.systemui")
    private fun pull(since: Long, shown: Boolean = false, guard: Boolean = true, fg: String? = "com.coocaa.homepage",
                     otherHome: Boolean = false, pulledBefore: Boolean = false) =
        GuardAccessibilityService.bootShouldPull(since, shown, guard, fg, otherHome, pulledBefore, allow)

    @Test fun firstSecondsPullAnything() {
        assertTrue("唤醒后原厂主页（没登记成桌面）", pull(3_000))
        assertTrue("简桌面刚显示过，原厂主页又盖上来", pull(8_000, shown = true))
        assertTrue("还不知道前台是谁", pull(1_000, fg = null))
    }

    @Test fun laterOnlyKnownOffenders() {
        assertTrue("简桌面还没显示过", pull(60_000))
        assertTrue("被切走过又跑回来", pull(60_000, shown = true, pulledBefore = true))
        assertTrue("登记成桌面的原厂桌面", pull(60_000, shown = true, otherHome = true))
        assertFalse("简桌面显示过后孩子自己打开的应用", pull(60_000, shown = true, fg = "com.video.app"))
    }

    @Test fun neverPullOwnOrWhenOff() {
        assertFalse("开机先答题", pull(2_000, fg = "com.jianzhuomian.quiz"))
        assertFalse("系统界面", pull(2_000, fg = "com.android.systemui"))
        assertFalse("家长关掉了守护", pull(2_000, guard = false))
        assertFalse("过了 5 分钟交给平时的规则", pull(GuardAccessibilityService.BOOT_WINDOW_MS + 1, otherHome = true))
    }
}
