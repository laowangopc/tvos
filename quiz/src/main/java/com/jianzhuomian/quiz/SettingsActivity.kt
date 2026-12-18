package com.jianzhuomian.quiz

import com.jianzhuomian.core.Speech
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.jianzhuomian.core.Pin
import com.jianzhuomian.core.Pro
import com.jianzhuomian.core.SettingsList
import com.jianzhuomian.core.TvActivity
import com.jianzhuomian.core.Ui
import com.jianzhuomian.core.hm
import java.util.Calendar

/** 答题设置（家长）。 */
class SettingsActivity : TvActivity() {
    private var speechChecked = false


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
        ui = SettingsList(this, "答题设置", "◀ ▶ 调整数值\nOK 切换 · 返回键退出", R.drawable.hero_quiz_settings) { build() }
        setContentView(ui.view)
        Speech.init(this) { runOnUiThread { speechChecked = true; if (!isFinishing && ready) ui.render() } }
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
        header("出题科目和占比（${gradeName(Prefs.grade)}）")
        if (bank == null) {
            // 题库还在后台读：先显示别的设置，读好后刷新
            info("正在读取题库…")
            QuestionBank.preload(this@SettingsActivity) { runOnUiThread { if (!isFinishing) render() } }
        }
        val subjects = bank?.subjectsFor(Prefs.grade).orEmpty()
        val act = this@SettingsActivity
        if (!Pro.on(act)) {
            // 免费版：各科平均出题，不出会员专项
            val free = subjects.filter { it !in Prefs.PRO_SUBJECTS }
            if (free.isNotEmpty()) info("现在每门科目平均出题：${free.joinToString("、")}，各约 ${100 / free.size}%。")
            action("weights", "调整每门科目的占比", "${Pro.BADGE} ▶", sub = "比如语文多出、英语少出，数学多出应用题") {
                Pro.ask(act, "出题占比", "可以按孩子的情况调整：每门科目选「不出 / 少 / 正常 / 多」，数学可以选计算为主或多出应用题。")
            }
            for (s in subjects.filter { it in Prefs.PRO_SUBJECTS }) {
                action("w:$s", "$s 专项", "${Pro.BADGE} ▶", sub = "幼小衔接：听字找拼音、声调、声母韵母，共 120 题") {
                    Pro.ask(act, "$s 专项", "学龄前拼音专项 120 题：听字找拼音、分辨四个声调、找声母和韵母、b d p q 不再混。开通后默认多出。")
                }
            }
        } else {
            val total = subjects.sumOf { Prefs.weight(it) }.coerceAtLeast(1)
            val names = mapOf(0 to "不出", 1 to "少", 2 to "正常", 4 to "多")
            for (s in subjects) {
                choice("w:$s", s, Prefs.WEIGHTS, { w ->
                    if (w == 0) "不出" else "${names[w]} · 约 ${Math.round(w * 100f / (total - Prefs.weight(s) + w))}%"
                }, { Prefs.weight(s) }) { w ->
                    if (w == 0 && subjects.all { it == s || Prefs.weight(it) == 0 }) {
                        Toast.makeText(act, "至少保留一门科目", Toast.LENGTH_SHORT).show()
                    } else {
                        Prefs.setWeight(s, w)
                        render("w:$s") // 其他科目的百分比跟着变
                    }
                }
            }
            if (QuestionBank.MATH in subjects && Prefs.weight(QuestionBank.MATH) > 0) {
                choice("math_mix", "数学题型", listOf(85, 65, 35), {
                    when (it) { 85 -> "计算为主"; 65 -> "均衡"; else -> "多出应用题" }
                }, { listOf(85, 65, 35).minByOrNull { v -> kotlin.math.abs(v - Prefs.mathCalcPct) }!! },
                    sub = "计算题按年级自动出，应用题、概念题来自题库") { Prefs.mathCalcPct = it }
            }
        }

        header("作息提醒")
        toggle("bedtime", "到点提醒睡觉", { Prefs.bedtimeOn },
            sub = "睡前 ${Bedtime.WARN_MIN} 分钟提醒一次，到了睡觉时间锁住电视，直到起床时间。只在孩子模式下生效，家长输入密码可以临时解锁") {
            Prefs.bedtimeOn = it; render("bedtime")
        }
        if (Prefs.bedtimeOn) {
            choice("bed_sleep", "睡觉时间", Bedtime.SLEEP_CHOICES, { Bedtime.hm(it) }, { Prefs.bedtimeSleep }) { Prefs.bedtimeSleep = it }
            choice("bed_wake", "起床时间", Bedtime.WAKE_CHOICES, { Bedtime.hm(it) }, { Prefs.bedtimeWake }) { Prefs.bedtimeWake = it }
        }

        header("动一动")
        choice("move", "看电视时起来活动", Move.CHOICES, { if (it == 0) "关闭" else "每 $it 分钟" }, { Prefs.moveEvery },
            sub = "连续看一段时间后，猫头鹰带着做 1 分钟伸展、看远处，保护眼睛。只在孩子模式下生效") { Prefs.moveEvery = it }

        header("快捷操作")
        action("quiz_now", "马上出一轮题") { Prefs.lockNow(); finish() }
        action("pause", "暂停出题", if (Prefs.isPaused()) "到 ${hm(Prefs.pauseUntil)} ▶" else "未暂停 ▶") { pauseDialog() }

        header("读题")
        when {
            !speechChecked -> info("正在检查这台电视能不能朗读…")
            Speech.available && Pro.on(this@SettingsActivity) -> toggle("auto_read", "自动读题", { Prefs.autoRead },
                sub = "每道新题自动读一遍题目和选项；不打开时，可以在答题界面按「读题」") { Prefs.autoRead = it }
            Speech.available -> action("auto_read", "自动读题", "${Pro.BADGE} ▶", sub = "现在可以在答题界面按「读题」，读一遍题目和选项") {
                Pro.ask(this@SettingsActivity, "自动读题", "每道新题自动读一遍，答对答错也会说出来。孩子还不识字时，不用家长陪着读。")
            }
            else -> info("这台电视没有自带中文朗读功能，暂时不能读题。")
        }

        header("权限")
        val overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@SettingsActivity)
        action("overlay", "在其他应用上层显示", if (overlay) "已开启" else "未开启 ▶",
            sub = "开启后孩子看视频时也会准时弹题") { requestOverlay() }

        // 题库：家长只需要知道「会自动更新、现在多少题」。地址、内置/在线之分这些对家长没有意义，不再显示
        header("题库")
        if (Pro.on(this@SettingsActivity)) {
            toggle("sync", "自动更新题库", { Prefs.syncEnabled }, sub = "有新题时自动下载") {
                Prefs.syncEnabled = it
                if (it) Prefs.syncCheckedAt = 0L
            }
            action("sync_now", "立即检查更新", syncSummary()) { syncNow() }
        } else {
            action("sync", "在线更新题库", "${Pro.BADGE} ▶", sub = "现在用的是应用自带的题库，升级应用时一起更新") {
                Pro.ask(this@SettingsActivity, "在线更新题库", "题库会持续加新题，开通后电视自动下载，不用等应用升级。")
            }
        }

        header("统计")
        info("今天答对 ${Prefs.todayCorrect} 题，答错 ${Prefs.todayWrong} 题\n累计答对 ${Prefs.totalCorrect} 题，答错 ${Prefs.totalWrong} 题")
        if (bank != null) info("题库共 ${bank.all.size} 道题，数学题另外按年级自动出")
    }

    private fun syncSummary(): String {
        val st = Prefs.syncStatus
        return when {
            Prefs.syncCount > 0 && Prefs.syncOk -> "${java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA).format(java.util.Date(Prefs.syncUpdatedAt))}已更新"
            st.isNotEmpty() && !Prefs.syncOk -> "暂时没能更新"
            else -> ""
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
