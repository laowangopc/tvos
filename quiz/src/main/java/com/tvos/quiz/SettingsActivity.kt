package com.tvos.quiz

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.tvos.core.Pin
import com.tvos.core.SettingsList
import com.tvos.core.TvActivity
import com.tvos.core.Ui
import com.tvos.core.hm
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
        ui = SettingsList(this, "答题设置", "遥控器 ◀ ▶ 调整数值，OK 键切换，返回键退出") { build() }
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

        val bank = QuestionBank.get(this@SettingsActivity)
        val subjects = bank.subjectsFor(Prefs.grade)
        header("出题科目（${gradeName(Prefs.grade)}）")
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
        action("pause", "暂停出题", if (Prefs.isPaused()) "到 ${hm(Prefs.pauseUntil)}" else "未暂停") { pauseDialog() }

        header("权限")
        val overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@SettingsActivity)
        action("overlay", "在其他应用上层显示", if (overlay) "已开启" else "未开启 ▶",
            sub = "开启后孩子看视频时也会准时弹题") { requestOverlay() }

        header("统计")
        info("今天答对 ${Prefs.todayCorrect} 题，答错 ${Prefs.todayWrong} 题\n累计答对 ${Prefs.totalCorrect} 题，答错 ${Prefs.totalWrong} 题")
        info("题库共 ${bank.all.size} 道题，另有数学题按年级自动生成")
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
            this, "这台电视没有提供设置入口",
            "可以用电脑通过 adb 开启（只需一次）：\n\nadb shell appops set $packageName SYSTEM_ALERT_WINDOW allow\n\n" +
                "不开启也能用：孩子回到桌面时一样会要求答题，只是不能在视频 App 里直接打断。"
        )
    }
}
