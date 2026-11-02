package com.tvos.quizlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

/** 家长设置：全部用遥控器操作。◀ ▶ 调整数值，OK 切换/确认。 */
class SettingsActivity : Activity() {

    companion object {
        @Volatile
        var visible = false
        const val EXTRA_VERIFIED = "verified"
    }

    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private var apps: List<AppEntry> = emptyList()
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val root = FrameLayout(this).apply { background = bgGradient() }
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(48))
        }
        val holder = FrameLayout(this)
        holder.addView(list, FrameLayout.LayoutParams(dp(720), WRAP, Gravity.CENTER_HORIZONTAL))
        scroll.addView(holder, FrameLayout.LayoutParams(MATCH, WRAP))
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)

        if (intent.getBooleanExtra(EXTRA_VERIFIED, false)) show()
        else Pin.verify(this, onCancel = { finish() }) { show() }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (ready) render((currentFocus?.tag as? String)) // 从系统设置回来时刷新权限状态
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    private fun show() {
        ready = true
        apps = AppList.query(this)
        render(null)
    }

    // ------------------------------------------------------------ 列表

    private fun render(focusKey: String?) {
        list.removeAllViews()
        list.addView(text("家长设置", 32f, bold = true))
        list.addView(text("遥控器 ◀ ▶ 调整数值，OK 键切换，返回键退出", 16f, C.TEXT_DIM).apply {
            setPadding(0, dp(6), 0, dp(4))
        })

        header("出题规则")
        toggle("enabled", "定时出题", { Prefs.enabled }) { Prefs.enabled = it }
        choice("grade", "孩子的年级", (1..12).toList(), ::gradeName, { Prefs.grade }) {
            Prefs.grade = it
            render("grade") // 科目列表随年级变化
        }
        choice("interval", "答对后可以看多久", listOf(5, 10, 15, 20, 30, 40, 45, 60, 90, 120),
            { "$it 分钟" }, { Prefs.intervalMin }) { Prefs.intervalMin = it }
        choice("count", "每轮要答对几题", (1..10).toList(), { "$it 题" }, { Prefs.questionsPerUnlock }) {
            Prefs.questionsPerUnlock = it
        }
        toggle("boot", "开机后先答题", { Prefs.lockOnBoot }) { Prefs.lockOnBoot = it }

        val bank = QuestionBank.get(this)
        val subjects = bank.subjectsFor(Prefs.grade)
        header("出题科目（${gradeName(Prefs.grade)}）")
        for (s in subjects) {
            toggle("sub:$s", s, { s !in Prefs.disabledSubjects }) { on ->
                val d = Prefs.disabledSubjects.toMutableSet()
                if (on) d.remove(s) else d.add(s)
                if (subjects.all { it in d }) {
                    Toast.makeText(this, "至少保留一门科目", Toast.LENGTH_SHORT).show()
                } else {
                    Prefs.disabledSubjects = d
                }
            }
        }

        header("桌面上显示的应用")
        if (apps.isEmpty()) info("没有找到可以启动的应用")
        for (a in apps) {
            toggle("app:${a.pkg}", a.label, { a.pkg in Prefs.whitelist }, a.icon, "显示", "隐藏") { on ->
                val w = Prefs.whitelist.toMutableSet()
                if (on) w.add(a.pkg) else w.remove(a.pkg)
                Prefs.whitelist = w
            }
        }

        header("快捷操作")
        action("quiz_now", "马上出一轮题", "") {
            Prefs.lockNow(); finish()
        }
        action("pause", "暂停出题", pauseText()) { pauseDialog() }
        action("pin", "修改家长密码", "") { Pin.create(this) {} }

        header("权限与系统")
        val overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        action("overlay", "在其他应用上层显示（看视频时也能弹题）", if (overlay) "已开启" else "未开启 ▶") {
            requestOverlay()
        }
        action("home", "设为默认桌面", if (isDefaultHome()) "已是默认" else "去设置 ▶") { openHomeSettings() }
        action("stock", "打开电视原来的桌面", "▶") { openOtherHome() }
        action("sys", "打开系统设置", "▶") {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "无法打开系统设置", Toast.LENGTH_SHORT).show()
            }
        }

        header("统计")
        info("累计答对 ${Prefs.totalCorrect} 题，答错 ${Prefs.totalWrong} 题")
        info("题库共 ${bank.all.size} 道题，另有数学题按年级自动生成")

        val target = (0 until list.childCount).map { list.getChildAt(it) }
            .firstOrNull { focusKey != null && it.tag == focusKey }
            ?: (0 until list.childCount).map { list.getChildAt(it) }.firstOrNull { it.isFocusable }
        target?.requestFocus()
    }

    private fun header(t: String) {
        list.addView(text(t, 18f, C.ACCENT, bold = true), lp(MATCH, WRAP).apply {
            topMargin = dp(26); bottomMargin = dp(2); leftMargin = dp(6)
        })
    }

    private fun info(t: String) {
        list.addView(text(t, 18f, C.TEXT_DIM).apply {
            isFocusable = true // 让遥控器能滚动到底部
            background = focusBg(0, C.CARD, 10)
            setPadding(dp(22), dp(10), dp(22), dp(10))
        }, lp(MATCH, WRAP).apply { topMargin = dp(4) })
    }

    private fun row(key: String, label: String, icon: Drawable? = null): Pair<LinearLayout, TextView> {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            tag = key
            background = focusBg(C.CARD, C.CARD_ROW_FOCUS, 12)
            setPadding(dp(22), dp(14), dp(22), dp(14))
        }
        if (icon != null) {
            r.addView(ImageView(this).apply { setImageDrawable(icon) }, lp(dp(34), dp(34)).apply { rightMargin = dp(16) })
        }
        r.addView(text(label, 20f).apply { maxLines = 2 }, lp(0, WRAP, 1f))
        val v = text("", 20f, C.ACCENT)
        r.addView(v, lp(WRAP, WRAP).apply { leftMargin = dp(16) })
        list.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        return r to v
    }

    /** 显示值总是重新从 get() 读取，所以 set 里拒绝修改也能正确显示 */
    private fun toggle(
        key: String, label: String, get: () -> Boolean, icon: Drawable? = null,
        onText: String = "开", offText: String = "关", set: (Boolean) -> Unit
    ) {
        val (r, v) = row(key, label, icon)
        fun show() {
            v.text = if (get()) onText else offText
            v.setTextColor(if (get()) C.ACCENT else C.TEXT_DIM)
        }
        show()
        r.setOnClickListener { set(!get()); show() }
    }

    private fun choice(
        key: String, label: String, values: List<Int>, fmt: (Int) -> String,
        get: () -> Int, set: (Int) -> Unit
    ) {
        val (r, v) = row(key, label)
        fun show() { v.text = "‹  ${fmt(get())}  ›" }
        fun step(d: Int) {
            val idx = values.indexOf(get()).let { if (it < 0) 0 else it }
            val ni = (idx + d).coerceIn(0, values.size - 1)
            if (ni != idx) set(values[ni])
            show()
        }
        show()
        r.setOnKeyListener { _, code, ev ->
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
            if (ev.action == KeyEvent.ACTION_DOWN) step(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            true
        }
        r.setOnClickListener {
            val idx = values.indexOf(get())
            set(values[if (idx < 0 || idx + 1 >= values.size) 0 else idx + 1]); show()
        }
    }

    private fun action(key: String, label: String, value: String, onClick: () -> Unit) {
        val (r, v) = row(key, label)
        v.text = value
        r.setOnClickListener { onClick() }
    }

    // ------------------------------------------------------------ 操作

    private fun pauseText(): String {
        if (!Prefs.isPaused()) return "未暂停"
        val c = Calendar.getInstance().apply { timeInMillis = Prefs.pauseUntil }
        return "到 %02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    private fun pauseDialog() {
        val items = arrayOf("30 分钟", "1 小时", "2 小时", "4 小时", "到明天早上 7 点", "取消暂停")
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("暂停出题")
            .setItems(items) { _, w ->
                when (w) {
                    0 -> Prefs.pauseFor(30)
                    1 -> Prefs.pauseFor(60)
                    2 -> Prefs.pauseFor(120)
                    3 -> Prefs.pauseFor(240)
                    4 -> {
                        val c = Calendar.getInstance()
                        if (c.get(Calendar.HOUR_OF_DAY) >= 7) c.add(Calendar.DAY_OF_YEAR, 1)
                        c.set(Calendar.HOUR_OF_DAY, 7); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0)
                        Prefs.pauseUntil = c.timeInMillis
                    }
                    5 -> Prefs.pauseUntil = 0L
                }
                render("pause")
            }
            .show()
    }

    private fun requestOverlay() {
        if (Build.VERSION.SDK_INT < 23) {
            Toast.makeText(this, "这台电视的系统版本不需要单独开启", Toast.LENGTH_SHORT).show(); return
        }
        val tries = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        )
        for (i in tries) {
            try {
                startActivity(i); return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("这台电视没有提供设置入口")
            .setMessage(
                "可以用电脑通过 adb 开启（只需一次）：\n\n" +
                    "adb shell appops set $packageName SYSTEM_ALERT_WINDOW allow\n\n" +
                    "不开启也能用：孩子按主页键回到桌面时一样会要求答题，只是不能在视频 App 里直接打断。"
            )
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun isDefaultHome(): Boolean {
        val ri = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )
        return ri?.activityInfo?.packageName == packageName
    }

    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS)); return
        } catch (_: Exception) {
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("设为默认桌面")
            .setMessage(
                "方法一：按遥控器主页键，在弹出的选择框里选「答题桌面」并选「始终」。\n\n" +
                    "方法二：在电视的 设置 → 应用 → 默认应用/开机桌面 中选择「答题桌面」。\n\n" +
                    "方法三（电脑 adb）：\nadb shell cmd package set-home-activity $packageName/.HomeActivity"
            )
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun openOtherHome() {
        val homes = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
        ).filter { it.activityInfo.packageName != packageName }
        if (homes.isEmpty()) {
            Toast.makeText(this, "没有找到其他桌面", Toast.LENGTH_SHORT).show(); return
        }
        fun go(i: Int) {
            val ai = homes[i].activityInfo
            if (Prefs.enabled && !Prefs.isPaused()) {
                Toast.makeText(this, "提示：定时出题仍在计时，需要的话请先「暂停出题」", Toast.LENGTH_LONG).show()
            }
            try {
                startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setComponent(ComponentName(ai.packageName, ai.name))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                Toast.makeText(this, "打不开", Toast.LENGTH_SHORT).show()
            }
        }
        if (homes.size == 1) go(0)
        else AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("选择桌面")
            .setItems(homes.map { it.loadLabel(packageManager).toString() }.toTypedArray()) { _, w -> go(w) }
            .show()
    }
}
