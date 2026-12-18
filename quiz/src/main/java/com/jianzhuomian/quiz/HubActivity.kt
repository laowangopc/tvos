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
    private lateinit var reviewBtn: TextView
    private lateinit var msgBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        Study.init(this)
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
        reviewBtn = tvButton("错题本", 24f) { openReview() }.apply { setPadding(dp(44), dp(16), dp(44), dp(16)) }
        row.addView(reviewBtn, lp(WRAP, WRAP).apply { rightMargin = dp(24) })
        row.addView(tvButton("答题设置", 24f) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }.apply { setPadding(dp(44), dp(16), dp(44), dp(16)) }, lp(WRAP, WRAP))
        col.addView(row, lp(WRAP, WRAP))
        // 家人留言：有留言时才显示，在按钮下面单独一行
        msgBtn = tvButton("💌 家人留言", 20f) { startActivity(MessageActivity.intent(this, all = true)) }
            .apply { setPadding(dp(32), dp(10), dp(32), dp(10)) }
        col.addView(msgBtn, lp(WRAP, WRAP).apply { topMargin = dp(24) })
        // 左边是猫头鹰，轻轻上下浮动
        val owl = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.quiz_owl)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        android.animation.ObjectAnimator.ofFloat(owl, "translationY", 0f, -dpf(10f)).apply {
            duration = 1800; repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
        }.start()
        val stage = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        stage.addView(owl, lp(dp(280), dp(280)).apply { rightMargin = dp(56) })
        stage.addView(col, lp(WRAP, WRAP))
        root.addView(stage, FrameLayout.LayoutParams(MATCH, MATCH))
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
        val n = Study.mistakes().size
        reviewBtn.text = if (n > 0) "错题本 · $n" else "错题本"
        Messages.init(this)
        msgBtn.visibility = if (Messages.all().isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        if (Prefs.shouldLock()) startActivity(Intent(this, QuizActivity::class.java))
    }

    private fun openReview() {
        val n = Study.mistakes().size
        when {
            !License.has(this, Study.FEATURE) -> Pro.ask(this, "错题本",
                (if (n > 0) "已经记下了 $n 道答错的题。" else "孩子答错的题会自动记下来。") +
                    "开通后，错题会在之后的答题里再出现，连续答对 2 次才算掌握；也可以在这里专门练错题，家长在手机上能看到错题和学习报告。")
            n == 0 -> Ui.info(this, "错题本", "现在没有错题，继续保持！\n\n答错的题会自动记到这里。")
            else -> startActivity(Intent(this, QuizActivity::class.java)
                .putExtra(QuizActivity.EXTRA_PRACTICE, true).putExtra(QuizActivity.EXTRA_REVIEW, true))
        }
    }
}
