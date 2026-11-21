package com.jianzhuomian.launcher

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import com.jianzhuomian.core.*
import java.io.File

/** 桌面设置：外观、小组件、分组、孩子模式。需要家长模式。 */
class LauncherSettingsActivity : TvActivity() {

    private lateinit var ui: SettingsList
    private var apps: List<AppEntry> = emptyList()

    companion object {
        private const val REQ_PICK = 1
        private const val REQ_PERM = 2
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Layout.init(this)
        ui = SettingsList(this, "桌面设置", "◀ ▶ 调整数值\nOK 切换 · 返回键退出", R.drawable.hero_launcher_settings) { build() }
        setContentView(ui.view)
        ui.render(null)
        // 应用列表在后台读（只有「隐藏的应用」等几项用到），读好再刷新
        Thread {
            val list = try { Apps.launchable(this) } catch (_: Exception) { emptyList() }
            runOnUiThread { if (!isFinishing) { apps = list; ui.render() } }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        if (!Family.isParentMode()) {
            // 家长模式到期了：需要重新验证
            Pin.verify(this, onCancel = { finish() }) { Family.enterParentMode(); ui.render() }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun SettingsList.build() {
        val act = this@LauncherSettingsActivity

        val pro = Pro.on(act)
        header("外观")
        choice("theme", "主题配色", Themes.all, { if (pro || it.id in Pro.FREE_THEMES) it.name else "${it.name} · ${Pro.BADGE}" },
            { Themes.current() }, sub = "桌面、答题、管家同时生效") {
            if (!pro && it.id !in Pro.FREE_THEMES) {
                Pro.ask(act, "${it.name}主题", "免费版可以用夜空蓝和石墨黑，开通后可以用全部 ${Themes.all.size} 套配色。")
                return@choice
            }
            Family.put(Family.THEME, it.id)
            recreate()
        }
        choice("wallpaper", "壁纸", Wallpaper.CHOICES, { if (pro || it !in Wallpaper.PRO) Wallpaper.name(it) else "${Wallpaper.name(it)} · ${Pro.BADGE}" },
            { Layout.wallpaperShown },
            sub = if (Layout.wallpaperShown == "flow") "颜色会随焦点应用缓慢流动；如果觉得卡，可以换成静态的极光" else null) {
            if (!pro && it in Wallpaper.PRO) {
                Pro.ask(act, "自定义壁纸", "可以用自己的照片做桌面壁纸，比如全家福。")
                return@choice
            }
            Layout.wallpaper = it
            if (it == "bing" && Wallpaper.bingNeedsUpdate()) Thread { Wallpaper.fetchBing(act) }.start()
            render("wallpaper")
        }
        if (Layout.wallpaperShown == "custom") {
            val has = Wallpaper.customFile(act).exists()
            action("pick", "选择壁纸图片", if (has) "已设置 ▶" else "未设置 ▶", sub = "从 U 盘或下载目录选一张图片") { pickImage() }
        }
        if (Wallpaper.isImage(Layout.wallpaperShown)) {
            choice("dim", "壁纸暗化", listOf(0, 15, 25, 35, 45, 55, 65), { "$it%" }, { Layout.dim },
                sub = "让文字在图片上更清楚") { Layout.dim = it }
        }
        choice("clock", "时钟样式", listOf("big", "small", "none"),
            { mapOf("big" to "大号", "small" to "小号", "none" to "不显示")[it]!! }, { Layout.clockStyle }) { Layout.clockStyle = it }
        choice("layout", "应用排列", listOf("rows", "grid"),
            { if (it == "rows") "分组横排" else "网格" }, { Layout.layoutMode }) { Layout.layoutMode = it }

        header("小组件")
        if (pro) toggle("w_weather", "天气", { Layout.showWeather }, sub = "需要联网") { Layout.showWeather = it }
        else action("w_weather", "天气", "${Pro.BADGE} ▶") {
            Pro.ask(act, "天气小组件", "桌面上显示所在城市今天的天气和气温，出门前看一眼。")
        }
        if (pro && Layout.showWeather) {
            choice("city", "所在城市", Weather.CITIES.map { it.first }, { it }, { Layout.city }) { Layout.city = it }
        }
        toggle("w_study", "每日一练（剩余时间、今日答题）", { Layout.showStudy }) { Layout.showStudy = it }
        if (pro) toggle("w_schedule", "今日安排", { Layout.showSchedule }) { Layout.showSchedule = it }
        else action("w_schedule", "今日安排", "${Pro.BADGE} ▶") {
            Pro.ask(act, "今日安排", "在桌面上提醒孩子每天的安排，比如 19:30 洗澡、20:30 睡觉。")
        }
        if (pro && Layout.showSchedule) {
            action("schedule", "编辑今日安排", "${Layout.schedule.size} 项 ▶", sub = "每天重复，比如 19:30 洗澡") { editSchedule() }
        }

        header("分组")
        for (g in Layout.groups) {
            val n = g.apps.size
            action("group:${g.id}", g.name, "$n 个应用 ▶") { groupMenu(g) }
        }
        action("group_add", "新建分组", if (pro) "＋" else "${Pro.BADGE} ▶") {
            if (!pro) { Pro.ask(act, "应用分组", "按自己的习惯建分组、改名、调顺序，比如「动画片」「学习」。"); return@action }
            Ui.input(act, "新建分组", "", "比如：动画片") { if (it.isNotEmpty()) { Layout.addGroup(it); render("group_add") } }
        }

        header("孩子模式")
        choice("timeout", "家长模式自动结束", listOf(10, 30, 60, 120, 0),
            { if (it == 0) "不自动结束" else "$it 分钟后" }, { Family.getInt(Family.PARENT_TIMEOUT, 30) }) {
            Family.put(Family.PARENT_TIMEOUT, it.toString())
        }
        toggle("screen_off", "关屏后回到孩子模式", { Family.getBool(Family.SCREEN_OFF_KID, true) }) {
            Family.put(Family.SCREEN_OFF_KID, it)
        }
        action("pin", "修改家长密码", "▶") { Pin.create(act) {} }
        info("下面勾选的应用，孩子模式下会显示在桌面上：")
        for (a in apps) {
            toggle("kid:${a.pkg}", Layout.label(a), { a.pkg in Family.kidApps() }, a.icon,
                onText = "孩子可用", offText = "仅家长") {
                Family.setKidApp(a.pkg, it)
            }
        }

        val hidden = apps.filter { it.pkg in Layout.hidden }
        if (hidden.isNotEmpty()) {
            header("隐藏的应用")
            for (a in hidden) action("hid:${a.pkg}", Layout.label(a), "恢复显示", a.icon) {
                Layout.setHidden(a.pkg, false); render()
            }
        }

        header("系统")
        val isDefault = Apps.defaultHome(act) == packageName
        action("home", "设为默认桌面", if (isDefault) "已是默认" else "去设置 ▶") { setDefaultHome() }
        val guardOn = Device.guardAccessibilityOn(act)
        toggle("guard_home", "被顶替时自动切回简桌面", { Layout.guardHome },
            sub = if (guardOn) "无障碍守护已开启" else "需先开启无障碍守护（电视管家 → 设备检测）") { Layout.guardHome = it }
        action("bootlog", "开机记录", "查看 ▶", sub = "开机进不了简桌面时，拍下这一页发给客服") {
            val lines = BootLog.lines(act)
            val home = Apps.defaultHome(act) ?: "（没有设置）"
            val others = Apps.homeApps(act).map { it.packageName }.filter { it != packageName }
            Ui.info(act, "最近一次开机", (listOf("默认桌面：$home", "其他桌面：${others.joinToString().ifEmpty { "无" }}",
                "无障碍守护：${if (Device.guardAccessibilityOn(act)) "已开启" else "未开启"}", "") +
                lines.ifEmpty { listOf("还没有记录：开着无障碍守护重启一次电视再来看") }).joinToString("\n"))
        }
        if (Peers.installed(act, Peers.MANAGER)) action("manager", "打开电视管家", "▶", sub = "卸载应用、隐藏预装应用、安装新应用") {
            Peers.openManager(act)
        }
        action("setup", "重新运行设置向导", "▶", sub = "安装组件、默认桌面、无障碍守护等一步步检查") {
            startActivity(Intent(act, SetupActivity::class.java))
        }
        action("sys", "打开系统设置", "▶") {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) { toast("无法打开系统设置") }
        }
    }

    private fun groupMenu(g: Group) {
        if (!Pro.on(this)) { Pro.ask(this, "应用分组", "按自己的习惯建分组、改名、调顺序，比如「动画片」「学习」。"); return }
        val items = mutableListOf("重命名", "上移", "下移")
        if (g.id != Layout.OTHER) items += "删除分组（应用移到「其他」）"
        Ui.choose(this, g.name, items) { w ->
            when (w) {
                0 -> Ui.input(this, "重命名分组", g.name) { if (it.isNotEmpty()) { Layout.renameGroup(g.id, it); ui.render("group:${g.id}") } }
                1 -> { Layout.moveGroup(g.id, -1); ui.render("group:${g.id}") }
                2 -> { Layout.moveGroup(g.id, 1); ui.render("group:${g.id}") }
                3 -> { Layout.deleteGroup(g.id); ui.render("group_add") }
            }
        }
    }

    private fun editSchedule() {
        val items = Layout.schedule.map { "${it.time}  ${it.text}（删除）" } + "＋ 添加一项"
        Ui.choose(this, "今日安排", items) { w ->
            if (w < Layout.schedule.size) {
                Layout.removeSchedule(w); ui.render("schedule")
            } else {
                Ui.input(this, "时间（如 19:30）", "") { t ->
                    val m = Regex("""^(\d{1,2})[:：](\d{2})$""").find(t)
                    if (m == null) toast("时间格式应为 19:30") else {
                        val time = "%02d:%s".format(m.groupValues[1].toInt().coerceIn(0, 23), m.groupValues[2])
                        Ui.input(this, "$time 要做什么？", "") { x ->
                            if (x.isNotEmpty()) { Layout.addSchedule(time, x); ui.render("schedule") }
                        }
                    }
                }
            }
        }
    }

    private fun setDefaultHome() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS)); return
        } catch (_: Exception) {
        }
        Ui.info(
            this, "设为默认桌面",
            "方法一：按遥控器主页键，选「${getString(R.string.app_name)}」并选「始终」。\n\n" +
                "方法二：在「电视管家 → 设备检测」里点「一键开启」，自动设为默认桌面。"
        )
    }

    // ---- 自定义壁纸

    private fun pickImage() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        if (i.resolveActivity(packageManager) != null) {
            try {
                startActivityForResult(i, REQ_PICK); return
            } catch (_: Exception) {
            }
        }
        // 很多电视没有文件选择器：退而求其次，读取下载目录里的 wallpaper.jpg
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_PERM)
        } else loadFromDownloads()
    }

    private fun loadFromDownloads() {
        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val f = listOf("wallpaper.jpg", "wallpaper.png", "wallpaper.jpeg").map { File(dl, it) }.firstOrNull { it.exists() }
        if (f != null && Wallpaper.saveCustom(this, f)) {
            toast("已使用 ${f.name}"); ui.render("pick")
        } else Ui.info(
            this, "没有找到图片",
            "请把图片命名为 wallpaper.jpg，用 U 盘或电视的文件管理放到「下载（Download）」文件夹，再点一次这里。"
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQ_PICK && resultCode == RESULT_OK && uri != null) {
            if (Wallpaper.saveCustom(this, uri)) toast("壁纸已更换") else toast("读取图片失败")
            ui.render("pick")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM) loadFromDownloads()
    }
}
