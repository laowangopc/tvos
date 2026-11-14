package com.jianzhuomian.quiz

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*

/** 答题应用的首页（从桌面点开时看到的）：开始练习、今日统计、答题设置。 */
class HubActivity : TvActivity() {

    private lateinit var status: TextView
    private lateinit var stats: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val root = FrameLayout(this)
        root.addView(flowBackdrop(), FrameLayout.LayoutParams(MATCH, MATCH))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        col.addView(text("每日一练", 56f, P.text).apply {
            typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
        }, lp(WRAP, WRAP))
        status = text("", 22f, P.text).apply { setPadding(0, dp(18), 0, dp(4)); gravity = Gravity.CENTER }
        col.addView(status, lp(WRAP, WRAP))
        stats = text("", 18f, P.dim).apply { gravity = Gravity.CENTER }
        col.addView(stats, lp(WRAP, WRAP))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(40), 0, 0) }
        val start = tvButton("开始练习", 24f) {
            startActivity(Intent(this, QuizActivity::class.java).putExtra(QuizActivity.EXTRA_PRACTICE, true))
        }.apply { setPadding(dp(44), dp(16), dp(44), dp(16)) }
        row.addView(start, lp(WRAP, WRAP).apply { rightMargin = dp(24) })
        row.addView(tvButton("答题设置", 24f) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }.apply { setPadding(dp(44), dp(16), dp(44), dp(16)) }, lp(WRAP, WRAP))
        col.addView(row, lp(WRAP, WRAP))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        start.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        val now = System.currentTimeMillis()
        status.text = when {
            !Prefs.enabled -> "定时答题已关闭"
            Family.isParentMode() -> "家长模式中，不会出题"
            Prefs.isPaused(now) -> "家长已暂停出题，${hm(Prefs.pauseUntil)} 恢复"
            Prefs.isLocked(now) -> "该答题啦"
            else -> "还可以看 ${(Prefs.unlockedUntil - now + 59_999) / 60_000} 分钟"
        }
        stats.text = "${gradeName(Prefs.grade)} · 今天答对 ${Prefs.todayCorrect} 题，答错 ${Prefs.todayWrong} 题"
        if (Prefs.shouldLock()) startActivity(Intent(this, QuizActivity::class.java))
    }
}
