package com.tvos.launcher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.tvos.core.Apps
import com.tvos.core.Family

/**
 * 守护服务（无障碍）。只做两件事，都只依赖官方接口，不读取任何界面内容：
 *   1) 原厂桌面被顶到前台时，把简桌面切回来（解决"锁定默认桌面"的机型）。
 *   2) 顺便保活答题的前台服务，减少被系统清理导致不弹题。
 *
 * 无障碍服务进程系统一般不会清理，所以它比普通前台服务更可靠。
 * 家长不想要时，关闭无障碍开关即可；在家长模式下不抢桌面，避免干扰家长操作。
 */
class GuardAccessibilityService : AccessibilityService() {

    private var homePkgs: Set<String> = emptySet()
    private var homeRefreshedAt = 0L
    private var lastPull = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        Family.init(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        Layout.init(this)
        if (!Layout.guardHome) return
        if (Family.isParentMode()) return // 家长在操作，不抢
        if (!isOtherHome(pkg)) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastPull < 1500) return // 防抖，避免反复横跳
        lastPull = now
        try {
            startActivity(
                Intent(this, HomeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            )
        } catch (_: Exception) {
        }
    }

    override fun onInterrupt() {}

    /** 前台这个包是不是"别的桌面"（原厂桌面/其他 launcher） */
    private fun isOtherHome(pkg: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - homeRefreshedAt > 30_000) {
            homePkgs = Apps.homeApps(this).map { it.packageName }.toSet()
            homeRefreshedAt = now
        }
        return pkg in homePkgs && pkg != packageName
    }
}
