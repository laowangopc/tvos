package com.jianzhuomian.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 开机守护：刚开机、简桌面还没显示过时，前台不管是谁都切回简桌面 */
class BootGuardTest {
    private val allow = setOf("com.jianzhuomian.launcher", "com.jianzhuomian.quiz", "com.android.systemui")
    private fun pull(uptime: Long, shown: Long = 0, guard: Boolean = true, fg: String? = "com.coocaa.homeshell") =
        GuardAccessibilityService.bootShouldPull(uptime, shown, guard, fg, allow)

    @Test fun pullsVendorHomeRightAfterBoot() {
        assertTrue(pull(30_000))
        assertTrue("直播信源、开机广告也切", pull(30_000, fg = "com.tianci.tv"))
        assertTrue("还不知道前台是谁（服务刚连上）", pull(30_000, fg = null))
    }

    @Test fun leavesAloneWhenNotNeeded() {
        assertFalse("简桌面已经显示过", pull(30_000, shown = 20_000))
        assertFalse("开机很久了", pull(GuardAccessibilityService.BOOT_WINDOW_MS + 1))
        assertFalse("家长关掉了守护", pull(30_000, guard = false))
        assertFalse("开机先答题", pull(30_000, fg = "com.jianzhuomian.quiz"))
        assertFalse("系统界面", pull(30_000, fg = "com.android.systemui"))
    }
}
