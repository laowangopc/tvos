package com.jianzhuomian.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.jianzhuomian.core.Apps
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Peers

/**
 * 守护服务（无障碍）。只依赖官方接口，不读取任何界面内容：
 *   1) 原厂桌面被顶到前台时，把简桌面切回来（解决"锁定默认桌面"的机型）。
 *      开机时更进一步：开机后几分钟内、简桌面还没显示过，前台不管是原厂桌面、直播信源还是开机广告，
 *      都把简桌面叫出来。很多电视开机先进原厂桌面，那时无障碍服务还没启动、收不到窗口切换，
 *      所以服务一连上就主动叫一次，再隔几秒补几次。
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
        /** 开机后这么久以内算「刚开机」 */
        const val BOOT_WINDOW_MS = 5 * 60_000L
        /** 服务连上后隔这些时间再补叫几次（原厂桌面可能比我们晚起来） */
        private val BOOT_RETRY_MS = longArrayOf(2_000, 5_000, 10_000, 20_000, 40_000, 60_000, 90_000, 120_000, 180_000)

        /**
         * 开机守护该不该把简桌面叫出来（只在刚开机的几分钟里）：
         * - 原厂桌面跑到前面：每次都切回来，家长模式也切（家长模式开机后还在，原厂桌面常常晚几秒又盖上来）
         * - 简桌面还没显示过：前台不管是谁（直播、开机广告、还不知道）都切，自己人除外
         */
        fun bootShouldPull(uptime: Long, homeShownAt: Long, guardOn: Boolean, foregroundPkg: String?, otherHome: Boolean, allow: Set<String>): Boolean {
            if (!guardOn || uptime >= BOOT_WINDOW_MS) return false
            if (otherHome) return true
            return homeShownAt == 0L && (foregroundPkg == null || foregroundPkg !in allow)
        }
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
        // 刚开机：原厂桌面多半已经在前面了，但不会再有窗口切换事件，主动叫一次并补几次
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) {
            Layout.init(this)
            BootLog.add(this, "无障碍守护已启动（切回简桌面：${if (Layout.guardHome) "开" else "关"}，${if (Family.isParentMode()) "家长模式" else "孩子模式"}）")
            bootPull()
            for (d in BOOT_RETRY_MS) main.postDelayed({ bootPull() }, d)
        } else {
            BootLog.add(this, "无障碍守护已启动（开机 ${SystemClock.elapsedRealtime() / 1000} 秒后才启动，太晚了）")
        }
    }

    /** 开机时不该被抢的：自己、几个兄弟应用、系统界面、输入法、权限弹窗 */
    private val bootAllow: Set<String> by lazy {
        val ime = try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .enabledInputMethodList.map { it.packageName }
        } catch (_: Exception) { emptyList() }
        (Peers.ALL + packageName + ime + listOf("android", "com.android.systemui", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "com.android.packageinstaller", "com.google.android.packageinstaller")).toSet()
    }

    private fun bootPull(pkg: String? = foreground) {
        Layout.init(this)
        val other = pkg != null && isOtherHome(pkg)
        if (!bootShouldPull(SystemClock.elapsedRealtime(), HomeActivity.shownAt, Layout.guardHome, pkg, other, bootAllow)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPull < 1500) return
        lastPull = now
        Log.i("Guard", "开机守护：前台是 $pkg，切到简桌面")
        try {
            startActivity(Intent(this, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            BootLog.add(this, "前台是 ${pkg ?: "（未知）"}${if (other) "（原厂桌面）" else ""}，切到简桌面")
        } catch (e: Exception) {
            BootLog.add(this, "切到简桌面失败：${e.javaClass.simpleName} ${e.message.orEmpty().take(60)}")
        }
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
        // 刚开机：原厂桌面每次出来都切回；简桌面还没出来过时，前台不管是谁（直播、开机广告）都切
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) {
            BootLog.addEarly(this, "前台：$pkg")
            bootPull(pkg)
            return
        }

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
