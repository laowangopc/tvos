package com.jianzhuomian.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.jianzhuomian.core.Apps
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Peers

/**
 * 守护服务（无障碍）。只依赖官方接口，不读取任何界面内容：
 *   1) 原厂桌面被顶到前台时，把简桌面切回来（解决"锁定默认桌面"的机型）。
 *   2) 定时答题的兜底：每 5 秒问一次答题应用"该不该答题"，该答题就把答题界面叫出来。
 *      Android 10 起，普通应用在后台弹界面需要"悬浮窗"权限，而不少电视根本不给开这个权限；
 *      无障碍服务由系统绑定，不受这个限制，所以孩子在视频 App 里也能准时弹题。
 *
 * 无障碍服务进程系统一般不会清理，所以它比普通前台服务更可靠。
 * 家长不想要时，关闭无障碍开关即可；在家长模式下不抢桌面、不弹题，避免干扰家长操作。
 */
class GuardAccessibilityService : AccessibilityService() {

    companion object {
        private const val QUIZ_CHECK_MS = 5_000L
        private const val QUIZ_GAP_MS = 6_000L
    }

    private var homePkgs: Set<String> = emptySet()
    private var homeRefreshedAt = 0L
    private var lastPull = 0L
    private var lastQuiz = 0L
    @Volatile private var foreground: String? = null

    private val main = Handler(Looper.getMainLooper())
    private var io: HandlerThread? = null
    private var ioHandler: Handler? = null

    private val quizTick = object : Runnable {
        override fun run() {
            checkQuiz()
            ioHandler?.postDelayed(this, QUIZ_CHECK_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Family.init(this)
        Layout.init(this)
        val t = HandlerThread("guard-quiz").also { it.start() }
        io = t
        ioHandler = Handler(t.looper).also { it.postDelayed(quizTick, QUIZ_CHECK_MS) }
    }

    override fun onDestroy() {
        ioHandler?.removeCallbacksAndMessages(null)
        io?.quitSafely()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        foreground = pkg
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

    /** 在后台线程里跑：查询答题状态要走跨进程调用 */
    private fun checkQuiz() {
        if (Family.isParentMode()) return
        if (foreground == Peers.QUIZ) return // 答题界面已经在前面了
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return
        val s = Peers.quizStatus() ?: return // 没装答题应用
        if (!s.locked) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastQuiz < QUIZ_GAP_MS) return
        lastQuiz = now
        main.post { Peers.openQuiz(this) }
    }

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
