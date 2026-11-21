package com.jianzhuomian.launcher

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import com.jianzhuomian.core.*
import java.io.File
import java.util.concurrent.Executors

/**
 * 首次设置向导：装好桌面后第一次打开时出现，一页清单，从上到下做完就可以交给孩子。
 *
 * 只需要先装「简桌面」一个应用：每日一练和电视管家由这里从 U 盘（或联网）装上，
 * 然后设家长密码、选年级、设为默认桌面、开启守护。每一项都会显示是否已完成，随时可以回来接着做。
 */
class SetupActivity : TvActivity() {

    companion object {
        private const val REQ_STORAGE = 11
        private val GRADES = listOf("学龄前", "一年级", "二年级", "三年级", "四年级", "五年级", "六年级",
            "初一", "初二", "初三", "高一", "高二", "高三")
    }

    private lateinit var ui: SettingsList
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var caps: Device.Capabilities? = null
    private var quiz: QuizStatus? = null
    private var installing: String? = null
    private var afterPermission: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Layout.init(this)
        ui = SettingsList(this, "开始使用", "从上到下做完\n就可以交给孩子了\n\n返回键：以后再设置", R.drawable.hero_setup) { build() }
        setContentView(ui.view)
        ui.render()
    }

    override fun onResume() {
        super.onResume()
        if (Family.pin != null && !Family.isParentMode()) {
            Pin.verify(this, onCancel = { finish() }) { Family.enterParentMode(); refresh() }
        }
        refresh() // 从系统设置、安装确认界面回来后，重新检查每一项
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun refresh() {
        io.execute {
            if (Family.pin == null) Family.pull()
            val c = Device.capabilities(this)
            val q = if (c.quizInstalled) Peers.quizStatus() else null
            handler.post {
                caps = c; quiz = q
                if (installing != null && Peers.installed(this, installing!!)) installing = null
                if (!isFinishing) ui.render()
            }
        }
    }

    // ---------------------------------------------------------------- 安装组件

    /** 先在 U 盘里找，找不到再联网下载；两种来源都要求签名和桌面一致 */
    private fun install(name: String, pkg: String, label: String) {
        if (installing != null) return
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            && afterPermission == null) {
            // 读 U 盘需要存储权限；不给也没关系，会改用联网下载
            afterPermission = { install(name, pkg, label) }
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        afterPermission = null
        installing = pkg
        ui.render("install:$name")
        io.execute {
            var apk: File? = Apk.findOnStorage(this, name, pkg)
            var why = "没有找到「$label」的安装包。\n\n请把 U 盘里的「简桌面」文件夹保持插在电视上再试一次" +
                (if (Update.configured) "，或者让电视连上网。" else "。")
            if (apk == null && Update.configured) {
                val app = Update.fetch()?.apps?.firstOrNull { it.pkg == pkg }
                if (app != null) {
                    val f = File(cacheDir, "$name.apk")
                    if (Update.download(app, f) && Apk.sameSigner(this, f, pkg)) apk = f
                    else { f.delete(); why = "下载「$label」失败，请检查电视的网络后再试。" }
                }
            }
            val started = apk != null && Apk.install(this, apk, pkg)
            handler.post {
                if (isFinishing) return@post
                if (!started) {
                    installing = null
                    Ui.info(this, "没有装上", if (apk != null) "系统没有允许安装。请在弹出的提示里允许「简桌面」安装应用，然后再点一次。" else why)
                    ui.render("install:$name")
                } else if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                    toast("请在接下来的提示里允许「简桌面」安装应用")
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE) afterPermission?.invoke()
    }

    // ---------------------------------------------------------------- 指引

    private fun steps(key: String): String {
        val s = DeviceProfile.match(this)?.steps?.get(key).orEmpty()
        return s.mapIndexed { i, t -> "${i + 1}. $t" }.joinToString("\n")
    }

    /** 先告诉家长进去之后要点什么，再跳到系统设置 */
    private fun guideThenOpen(title: String, key: String, fallback: String, action: String) {
        val text = steps(key).ifBlank { fallback }
        Ui.confirm(this, title, text, "去设置") {
            try {
                startActivity(Intent(action))
            } catch (_: Exception) {
                toast("这台电视打不开这个设置页，请按上面的步骤从电视的「设置」里进入")
            }
        }
    }

    // ---------------------------------------------------------------- 界面

    private fun SettingsList.build() {
        val act = this@SetupActivity
        val c = caps
        val done = "✓ 已完成"

        header("第 1 步 · 装上其他应用")
        for ((name, pkg, label, sub) in listOf(
            Quad("quiz", Peers.QUIZ, "每日一练", "定时出题，答对了才能继续看电视"),
            Quad("manager", Peers.MANAGER, "电视管家", "卸载应用、会员、手机远程管理、自动升级"),
            Quad("enlighten", Peers.ENLIGHTEN, "启蒙乐园（可选）", "学龄前识字、数学、英语、认识世界，学完一课也能看电视"),
        )) {
            val has = Peers.installed(act, pkg)
            action("install:$name", label, when {
                has -> "✓ 已安装"
                installing == pkg -> "正在安装…"
                else -> "安装 ▶"
            }, sub = sub) { if (!has) install(name, pkg, label) }
        }

        header("第 2 步 · 家长设置")
        action("pin", "家长密码", if (Family.pin != null) "✓ 已设置" else "设置 ▶",
            sub = "进入家长模式、改设置、卸载应用都要用它") {
            if (Family.pin == null) Pin.create(act) { Family.enterParentMode(); render("pin") }
            else Pin.create(act) { render("pin") }
        }
        if (Remote.configured || License.enabled || Update.configured) {
            action("legal", "隐私政策和用户协议", if (Legal.upToDate()) "✓ 已同意" else "查看 ▶",
                sub = "同意后才能使用会员、手机远程管理、自动升级；不同意也能用本机功能") {
                if (!Legal.upToDate()) Legal.ensure(act) { render("legal") }
            }
        }
        val q = quiz
        if (q != null) {
            choice("grade", "孩子的年级", (0..12).toList(), { GRADES[it] }, { q.grade.coerceIn(0, 12) },
                sub = "按年级出题，以后可以在每日一练的设置里改") { g ->
                io.execute { Peers.quizConfig(Bundle().apply { putInt("grade", g) }); refreshSoon() }
            }
            choice("interval", "看多久答一次题", listOf(15, 20, 30, 45, 60, 90), { "$it 分钟" },
                { listOf(15, 20, 30, 45, 60, 90).minByOrNull { v -> kotlin.math.abs(v - q.interval) }!! }) { m ->
                io.execute { Peers.quizConfig(Bundle().apply { putInt("interval", m) }); refreshSoon() }
            }
        }
        action("kidapps", "孩子可以用哪些应用", "${Family.kidApps().size} 个 ▶", sub = "没勾选的应用，孩子模式下不会出现在桌面上") {
            if (Family.pin == null) toast("请先设置家长密码")
            else startActivity(Intent(act, LauncherSettingsActivity::class.java))
        }

        header("第 3 步 · 让守护生效")
        // 很多电视（比如创维酷开）找不到这些设置入口：用电视管家的「一键开启」自动打开，不需要电脑
        if (Peers.installed(act, Peers.MANAGER) && (c?.isDefaultHome != true || c.accessibilityOn != true)) {
            action("oneclick", "一键开启（推荐）", "▶",
                sub = "自动设为默认桌面、开启无障碍守护和悬浮窗。需要先在开发者选项里打开「网络调试」") {
                if (!Peers.openOneClick(act)) toast("请先装上电视管家")
            }
        }
        action("home", "把简桌面设为默认桌面", if (c?.isDefaultHome == true) done else "去设置 ▶",
            sub = "按遥控器主页键时回到简桌面，而不是电视原来的桌面") {
            guideThenOpen("设为默认桌面", "home",
                "在接下来的页面里选择「简桌面」。\n如果电视没有这个页面：按遥控器主页键，选「简桌面」并选「始终」。",
                Settings.ACTION_HOME_SETTINGS)
        }
        action("guard", "开启无障碍守护", if (c?.accessibilityOn == true) done else "去开启 ▶",
            sub = "到点准时弹题、防止被原厂桌面顶替。只判断当前是哪个应用，不读取屏幕内容") {
            guideThenOpen("开启无障碍守护", "accessibility",
                "在接下来的页面里找到「简桌面」，把开关打开，并在确认框里选「确定」。",
                Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }
        action("whitelist", "加入自启动 / 后台白名单（可选）", "查看方法 ▶",
            sub = if (c?.accessibilityOn == true) "无障碍守护开着时一般不需要：答题守护被清理后会自动叫醒"
            else "防止电视清理后台时把答题守护关掉。各品牌位置不同") {
            Ui.info(act, "加入自启动 / 后台白名单",
                "「一键开启」已经设好了系统通用的后台运行权限和省电白名单。\n\n" +
                    "电视厂商自带的「自启动管理」「内存清理白名单」没有公开的设置方法，只能手动设置。开着无障碍守护时一般不需要：" +
                    "无障碍守护每 5 秒检查一次答题，答题守护被清理后会马上被叫醒。\n\n如果发现到点不弹题，再按下面的方法加入：\n" +
                    steps("whitelist").ifBlank {
                        "在电视的「设置 → 应用」或「电视管家/安全中心」里，找到自启动管理和后台清理白名单，把简桌面、每日一练、电视管家都加进去。"
                    })
        }

        header("完成")
        val missing = buildList {
            if (!Peers.installed(act, Peers.QUIZ)) add("还没有安装每日一练（不会出题）")
            if (Family.pin == null) add("还没有设置家长密码")
            if (c?.accessibilityOn == false) add("还没有开启无障碍守护（孩子在其他应用里时可能弹不出题）")
            if (c?.isDefaultHome == false) add("简桌面还不是默认桌面")
        }
        action("finish", "设置好了，交给孩子", "",
            sub = if (missing.isEmpty()) "会切换到孩子模式" else "还有 ${missing.size} 项没完成，也可以先用起来") {
            val go = {
                Layout.setupDone = true
                if (Family.pin != null) Family.enterKidMode()
                finish()
            }
            if (missing.isEmpty()) go()
            else Ui.confirm(act, "还有几项没完成", missing.joinToString("\n") { "• $it" } +
                "\n\n以后可以在「桌面设置 → 重新运行设置向导」里接着做。", "先这样") { go() }
        }
    }

    private fun refreshSoon() = handler.postDelayed({ refresh() }, 300)

    private data class Quad(val a: String, val b: String, val c: String, val d: String)
}
