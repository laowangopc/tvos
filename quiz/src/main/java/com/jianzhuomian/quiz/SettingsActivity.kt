package com.jianzhuomian.quiz

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.jianzhuomian.core.Pin
import com.jianzhuomian.core.SettingsList
import com.jianzhuomian.core.TvActivity
import com.jianzhuomian.core.Ui
import com.jianzhuomian.core.hm
import java.util.Calendar

/** 答题设置（家长）。 */
class SettingsActivity : TvActivity() {

    companion object {
        @Volatile
        var visible = false
        const val EXTRA_VERIFIED = "verified"
    }

    private lateinit var ui: SettingsList
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        ui = SettingsList(this, "答题设置", "◀ ▶ 调整数值\nOK 切换 · 返回键退出") { build() }
        setContentView(ui.view)
        if (intent.getBooleanExtra(EXTRA_VERIFIED, false)) show()
        else Pin.verify(this, onCancel = { finish() }) { show() }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (ready) ui.render()
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    private fun show() {
        ready = true
        ui.render(null)
    }

    private fun SettingsList.build() {
        header("出题规则")
        toggle("enabled", "定时出题", { Prefs.enabled }, sub = "只在孩子模式下生效") { Prefs.enabled = it }
        choice("grade", "孩子的年级", (GRADE_MIN..GRADE_MAX).toList(), ::gradeName, { Prefs.grade },
            sub = if (Prefs.grade == 0) "学龄前的题目很短，用图形和数字出题；孩子还不识字时，请家长陪着读题" else null) {
            Prefs.grade = it
            render("grade") // 科目列表随年级变化
        }
        choice("interval", "答对后可以看多久", listOf(5, 10, 15, 20, 30, 40, 45, 60, 90, 120),
            { "$it 分钟" }, { Prefs.intervalMin }) { Prefs.intervalMin = it }
        choice("count", "每轮要答对几题", (1..10).toList(), { "$it 题" }, { Prefs.questionsPerUnlock }) {
            Prefs.questionsPerUnlock = it
        }
        toggle("boot", "开机后先答题", { Prefs.lockOnBoot }) { Prefs.lockOnBoot = it }

        val bank = QuestionBank.peek()
        header("出题科目（${gradeName(Prefs.grade)}）")
        if (bank == null) {
            // 题库还在后台读：先显示别的设置，读好后刷新
            info("正在读取题库…")
            QuestionBank.preload(this@SettingsActivity) { runOnUiThread { if (!isFinishing) render() } }
        }
        val subjects = bank?.subjectsFor(Prefs.grade).orEmpty()
        for (s in subjects) {
            toggle("sub:$s", s, { s !in Prefs.disabledSubjects }) { on ->
                val d = Prefs.disabledSubjects.toMutableSet()
                if (on) d.remove(s) else d.add(s)
                if (subjects.all { it in d }) {
                    Toast.makeText(this@SettingsActivity, "至少保留一门科目", Toast.LENGTH_SHORT).show()
                } else {
                    Prefs.disabledSubjects = d
                }
            }
        }

        header("快捷操作")
        action("quiz_now", "马上出一轮题") { Prefs.lockNow(); finish() }
        action("pause", "暂停出题", if (Prefs.isPaused()) "到 ${hm(Prefs.pauseUntil)} ▶" else "未暂停 ▶") { pauseDialog() }

        header("权限")
        val overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@SettingsActivity)
        action("overlay", "在其他应用上层显示", if (overlay) "已开启" else "未开启 ▶",
            sub = "开启后孩子看视频时也会准时弹题") { requestOverlay() }

        header("在线题库")
        toggle("sync", "自动更新题库", { Prefs.syncEnabled }, sub = "每 12 小时检查一次，有新题自动下载") {
            Prefs.syncEnabled = it
            if (it) Prefs.syncCheckedAt = 0L
        }
        action("sync_now", "立即检查更新", syncSummary()) { syncNow() }
        action("sync_url", "题库地址", hostOf(Prefs.syncUrl) + " ▶", sub = Prefs.syncUrl.takeIf { it.length < 80 }) { editUrl() }
        if (Prefs.syncCount > 0) action("sync_clear", "只用内置题库", "删除在线题 ▶") {
            Ui.confirm(this@SettingsActivity, "删除在线题库？", "会删除已下载的 ${Prefs.syncCount} 道在线题，只保留内置题库。", "删除") {
                QuestionSync.clear(this@SettingsActivity); ui.render("sync_now")
            }
        }

        header("统计")
        info("今天答对 ${Prefs.todayCorrect} 题，答错 ${Prefs.todayWrong} 题\n累计答对 ${Prefs.totalCorrect} 题，答错 ${Prefs.totalWrong} 题")
        if (bank != null) info("题库共 ${bank.all.size} 道题（含在线题 ${Prefs.syncCount} 道，与内置重复的只算一次），另有数学题按年级自动生成")
    }

    private fun syncSummary(): String {
        val st = Prefs.syncStatus
        return when {
            Prefs.syncCount > 0 && Prefs.syncOk -> "在线 ${Prefs.syncCount} 题 · ${java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA).format(java.util.Date(Prefs.syncUpdatedAt))} ▶"
            st.isNotEmpty() && !Prefs.syncOk -> "$st ▶"
            Prefs.syncUrl.isBlank() -> "请先设置题库地址 ▶"
            else -> "未更新过 ▶"
        }
    }

    private fun hostOf(u: String) = if (u.isBlank()) "未设置" else try {
        val url = java.net.URL(u)
        if (u == QuestionSync.DEFAULT_URL) "默认（官方服务器）" else url.host
    } catch (_: Exception) {
        "地址无效"
    }

    private fun syncNow() {
        Toast.makeText(this, "正在检查题库更新…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = QuestionSync.sync(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                Ui.info(this, if (r.ok) "题库" else "更新失败", r.message +
                    if (!r.ok) "\n\n不影响使用：会继续用已有的题目。" else "")
                ui.render("sync_now")
            }
        }.start()
    }

    private fun editUrl() {
        Ui.choose(this, "题库地址", listOf("输入新地址", "恢复默认地址")) { w ->
            if (w == 0) Ui.input(this, "题库清单地址（https://…/index.json）", Prefs.syncUrl) { v ->
                if (!v.startsWith("https://")) Toast.makeText(this, "地址必须以 https:// 开头", Toast.LENGTH_LONG).show()
                else {
                    Prefs.syncUrl = v; Prefs.syncCheckedAt = 0L; ui.render("sync_url")
                }
            } else {
                Prefs.syncUrl = QuestionSync.DEFAULT_URL; Prefs.syncCheckedAt = 0L; ui.render("sync_url")
            }
        }
    }

    private fun pauseDialog() {
        val items = listOf("30 分钟", "1 小时", "2 小时", "4 小时", "到明天早上 7 点", "取消暂停")
        Ui.choose(this, "暂停出题", items) { w ->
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
            ui.render("pause")
        }
    }

    private fun requestOverlay() {
        if (Build.VERSION.SDK_INT < 23) {
            Toast.makeText(this, "这台电视的系统版本不需要单独开启", Toast.LENGTH_SHORT).show(); return
        }
        for (i in listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        )) {
            try {
                startActivity(i); return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        Ui.info(
            this, "这台电视不能在这里开启",
            "不开启也能正常使用：孩子回到桌面时一样会要求答题，只是不能在视频 App 里直接打断。\n\n" +
                "如果想开启，用电脑按《网络安装说明》运行一次配置脚本，会自动打开。"
        )
    }
}
