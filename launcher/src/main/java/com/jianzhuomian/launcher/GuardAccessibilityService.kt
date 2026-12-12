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
 *      开机、待机唤醒时更进一步：遥控器「关机」多数电视其实是待机，再开机是唤醒（不会有开机广播），
 *      酷开等电视唤醒后会自己打开原厂主页，而且这个主页不登记成「桌面」，平时的规则认不出来。
 *      所以开机或屏幕点亮后的几分钟里：头 20 秒前台出现谁都切回简桌面，之后被切走过的应用再出来也切回；
 *      服务刚连上、屏幕刚点亮时主动叫一次，再隔几秒补几次。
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
        /** 开机 / 屏幕点亮后这么久以内算「刚开机」 */
        const val BOOT_WINDOW_MS = 5 * 60_000L
        /** 刚开机的头这么久：前台出现谁都切回（孩子来不及自己打开别的应用） */
        const val STRICT_MS = 20_000L
        /** 隔这些时间再补叫几次（原厂主页可能比我们晚起来） */
        private val BOOT_RETRY_MS = longArrayOf(1_000, 3_000, 6_000, 10_000, 15_000, 20_000, 40_000, 60_000, 120_000)

        /** 这一轮「刚开机」从什么时候算（elapsedRealtime；0 表示从开机算起，屏幕点亮时更新） */
        @Volatile var windowStart = 0L

        /**
         * 刚开机或待机唤醒后，该不该把简桌面叫出来：
         * - 自己人（简桌面、几个兄弟应用、系统界面、输入法）：不切
         * - 原厂桌面、这一轮被切走过又回来的应用：切（家长模式也切）
         * - 头 20 秒：前台是谁都切；之后只在简桌面还没显示过时切
         */
        fun bootShouldPull(sinceStart: Long, homeShown: Boolean, guardOn: Boolean, foregroundPkg: String?,
                           otherHome: Boolean, pulledBefore: Boolean, allow: Set<String>): Boolean {
            if (!guardOn || sinceStart >= BOOT_WINDOW_MS) return false
            if (foregroundPkg != null && foregroundPkg in allow) return false
            if (otherHome || pulledBefore) return true
            if (sinceStart < STRICT_MS) return true
            return !homeShown
        }

        fun sinceStart(now: Long = SystemClock.elapsedRealtime()) = now - windowStart
        fun inWindow(now: Long = SystemClock.elapsedRealtime()) = sinceStart(now) < BOOT_WINDOW_MS
    }

    /** 这一轮被切走过的应用（原厂主页认不出是桌面，靠它：被切走后又跑出来就再切） */
    private val pulledFrom = HashSet<String>()
    private val retryToken = Any()

    /** 屏幕点亮（待机唤醒）：重新开始一轮「刚开机」 */
    private val screenOn = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            windowStart = SystemClock.elapsedRealtime()
            pulledFrom.clear()
            BootLog.start(this@GuardAccessibilityService, "待机唤醒")
            Layout.init(this@GuardAccessibilityService)
            BootLog.add(this@GuardAccessibilityService, "屏幕点亮（切回简桌面：${if (Layout.guardHome) "开" else "关"}，前台：${foreground ?: "未知"}）")
            startRetries()
        }
    }

    private fun startRetries() {
        main.removeCallbacksAndMessages(retryToken)
        bootPull()
        for (d in BOOT_RETRY_MS) main.postAtTime({ bootPull() }, retryToken, SystemClock.uptimeMillis() + d)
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
        registerReceiver(screenOn, android.content.IntentFilter(Intent.ACTION_SCREEN_ON))
        // 刚开机：原厂主页多半已经在前面了，但不会再有窗口切换事件，主动叫一次并补几次
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) {
            windowStart = 0L
            BootLog.add(this, "无障碍守护已启动（切回简桌面：${if (Layout.guardHome) "开" else "关"}，${if (Family.isParentMode()) "家长模式" else "孩子模式"}）")
            startRetries()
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
        val now = SystemClock.elapsedRealtime()
        val shown = HomeActivity.lastShownAt > windowStart && HomeActivity.lastShownAt != 0L
        if (!bootShouldPull(sinceStart(now), shown, Layout.guardHome, pkg, other, pkg != null && pkg in pulledFrom, bootAllow)) return
        if (pkg == null && HomeActivity.resumedNow) return // 简桌面已经在前面
        if (now - lastPull < 1500) return
        lastPull = now
        pkg?.let { pulledFrom += it }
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
        try { unregisterReceiver(screenOn) } catch (_: Exception) {}
        main.removeCallbacksAndMessages(retryToken)
        ioHandler?.removeCallbacksAndMessages(null)
        io?.quitSafely()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        foreground = pkg
        if (pkg == packageName) return
        // 刚开机 / 待机唤醒：按开机的规则切回
        if (inWindow()) {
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
        if (!s.locked && !s.bedtime) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastQuiz < QUIZ_GAP_MS) return
        lastQuiz = now
        main.post { if (s.bedtime) Peers.openBedtime(this) else Peers.openQuiz(this) }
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
