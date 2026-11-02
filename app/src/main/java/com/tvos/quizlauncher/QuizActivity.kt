package com.tvos.quizlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.random.Random

/**
 * 答题解锁界面。
 * - 普通模式：必须答对 N 道题才能关闭（返回键无效），答对后解锁设定的分钟数。
 * - 练一练模式：从桌面主动进入，随时可以按返回键退出。
 * 遥控器：方向键选择 + OK 确认，也可以直接按数字键 1~4。
 */
class QuizActivity : Activity() {

    companion object {
        @Volatile
        var visible = false
        const val EXTRA_PRACTICE = "practice"
        private val LETTERS = arrayOf("A", "B", "C", "D")
    }

    private val handler = Handler(Looper.getMainLooper())
    private val rnd = Random(System.nanoTime())
    private var practice = false
    private var need = 3
    private var got = 0
    private var answered = false
    private var done = false
    private var q: Question? = null
    private var options: List<String> = emptyList()

    private lateinit var chip: TextView
    private lateinit var progress: TextView
    private lateinit var hint: TextView
    private lateinit var question: TextView
    private val optionViews = ArrayList<TextView>()
    private lateinit var feedback: TextView
    private lateinit var nextBtn: TextView
    private lateinit var quizPanel: View
    private lateinit var donePanel: View
    private lateinit var doneText: TextView
    private lateinit var doneBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        practice = intent.getBooleanExtra(EXTRA_PRACTICE, false)
        need = Prefs.questionsPerUnlock
        setContentView(buildUi())
        updateHeader()
        nextQuestion()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 正在"练一练"时时间到了：切换成正式答题
        if (practice && !intent.getBooleanExtra(EXTRA_PRACTICE, false)) {
            practice = false
            got = 0
            need = Prefs.questionsPerUnlock
            updateHeader()
        }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (!practice && !done && !Prefs.isLocked()) finish() // 例如家长在设置里解锁了
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (practice || done || !Prefs.isLocked()) {
            finish()
        } else {
            Toast.makeText(this, "再答对 ${need - got} 道题就可以继续啦", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val idx = when (keyCode) {
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_4 -> keyCode - KeyEvent.KEYCODE_1
            in KeyEvent.KEYCODE_NUMPAD_1..KeyEvent.KEYCODE_NUMPAD_4 -> keyCode - KeyEvent.KEYCODE_NUMPAD_1
            else -> -1
        }
        if (idx >= 0 && !done && !answered && idx < options.size) {
            choose(idx); return true
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            parentMenu(); return true
        }
        return super.onKeyDown(keyCode, event)
    }

    // ------------------------------------------------------------ UI

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { background = bgGradient() }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(64), dp(36), dp(64), dp(30))
        }
        quizPanel = panel

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chip = text("", 18f, C.TEXT).apply {
            background = round(C.CARD, 20)
            setPadding(dp(18), dp(6), dp(18), dp(6))
        }
        top.addView(chip)
        top.addView(View(this), lp(0, 1, 1f))
        progress = text("", 24f, C.ACCENT)
        top.addView(progress)
        val parentBtn = tvButton("家长", 16f) { parentMenu() }.apply {
            setPadding(dp(18), dp(6), dp(18), dp(6))
        }
        top.addView(parentBtn, lp(WRAP, WRAP).apply { leftMargin = dp(28) })
        panel.addView(top, lp(MATCH, WRAP))

        hint = text("", 18f, C.TEXT_DIM).apply { setPadding(0, dp(14), 0, 0) }
        panel.addView(hint)

        val qBox = FrameLayout(this)
        question = text("", 32f, C.TEXT).apply { setLineSpacing(0f, 1.25f) }
        qBox.addView(question, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER_VERTICAL))
        panel.addView(qBox, lp(MATCH, 0, 1f))

        for (r in 0 until 2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 2) {
                val i = r * 2 + c
                val v = text("", 24f).apply {
                    isFocusable = true
                    isClickable = true
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(72)
                    maxLines = 3
                    setPadding(dp(26), dp(14), dp(26), dp(14))
                    setOnClickListener { if (!answered) choose(i) }
                    scaleOnFocus(1.03f)
                }
                optionViews += v
                row.addView(v, lp(0, WRAP, 1f).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
            }
            panel.addView(row, lp(MATCH, WRAP))
        }

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
        }
        feedback = text("", 19f).apply { maxLines = 3; setLineSpacing(0f, 1.15f) }
        bottom.addView(feedback, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
        nextBtn = tvButton("下一题  ▶", 20f) { nextQuestion() }.apply { visibility = View.GONE }
        bottom.addView(nextBtn, lp(WRAP, WRAP).apply { leftMargin = dp(16); rightMargin = dp(8) })
        panel.addView(bottom, lp(MATCH, WRAP))

        root.addView(panel, FrameLayout.LayoutParams(MATCH, MATCH))

        val dp2 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        dp2.addView(text("太棒了！", 56f, C.ACCENT, bold = true), lp(WRAP, WRAP))
        doneText = text("", 24f, C.TEXT).apply { setPadding(0, dp(16), 0, dp(32)); gravity = Gravity.CENTER }
        dp2.addView(doneText, lp(WRAP, WRAP))
        doneBtn = tvButton("继续看电视", 24f) { finish() }.apply { setPadding(dp(48), dp(14), dp(48), dp(14)) }
        dp2.addView(doneBtn, lp(WRAP, WRAP))
        donePanel = dp2
        root.addView(dp2, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    private fun updateHeader() {
        hint.text = if (practice) "练一练：想做几道做几道，按返回键退出"
        else "答对 $need 道题，就可以继续看电视啦"
        updateProgress()
    }

    private fun updateProgress() {
        progress.text = if (practice) "已答对 $got 题"
        else (0 until need).joinToString(" ") { if (it < got) "★" else "☆" }
    }

    private fun resetOptionStyle(v: TextView) {
        v.background = focusBg(C.CARD, C.ACCENT, 14)
        v.setTextColor(focusText(C.TEXT, C.TEXT_ON_ACCENT))
        v.isFocusable = true
    }

    private fun nextQuestion() {
        handler.removeCallbacksAndMessages(null)
        val bank = QuestionBank.get(this)
        val qq = bank.next(Prefs.grade, Prefs.disabledSubjects, Prefs.recent().toHashSet(), rnd)
        if (qq.id != "gen") Prefs.pushRecent(qq.id)
        q = qq
        options = (qq.wrongs.take(3) + qq.answer).shuffled(rnd)
        chip.text = "${qq.subject} · ${gradeName(qq.grade)}"
        question.text = qq.text
        optionViews.forEachIndexed { i, v ->
            resetOptionStyle(v)
            if (i < options.size) {
                v.visibility = View.VISIBLE
                v.text = "${LETTERS[i]}.  ${options[i]}"
            } else {
                v.visibility = View.INVISIBLE
                v.isFocusable = false
            }
        }
        feedback.text = ""
        nextBtn.visibility = View.GONE
        answered = false
        optionViews[0].requestFocus()
    }

    private fun choose(i: Int) {
        val qq = q ?: return
        if (answered) return
        answered = true
        val correctIdx = options.indexOf(qq.answer)
        val ok = i == correctIdx

        optionViews[correctIdx].apply { background = round(C.GOOD, 14); setTextColor(Color.WHITE) }
        if (!ok) optionViews[i].apply { background = round(C.BAD, 14); setTextColor(Color.WHITE) }

        if (ok) {
            got++
            Prefs.totalCorrect = Prefs.totalCorrect + 1
            updateProgress()
            feedback.setTextColor(C.GOOD)
            feedback.text = if (qq.explain.isNotEmpty()) "✓ 答对啦！${qq.explain}" else "✓ 答对啦！"
            if (!practice && got >= need) {
                handler.postDelayed({ showDone() }, 1400)
            } else {
                handler.postDelayed({ nextQuestion() }, if (qq.explain.isNotEmpty()) 2200L else 1300L)
            }
            // 保持焦点在答对的选项上，避免焦点跳到"家长"按钮
            optionViews[correctIdx].requestFocus()
        } else {
            Prefs.totalWrong = Prefs.totalWrong + 1
            feedback.setTextColor(C.TEXT)
            feedback.text = "正确答案是 ${LETTERS[correctIdx]}：${qq.answer}" +
                if (qq.explain.isNotEmpty()) "\n${qq.explain}" else ""
            nextBtn.visibility = View.VISIBLE
            nextBtn.requestFocus()
            optionViews.forEach { it.isFocusable = false }
        }
    }

    private fun showDone() {
        done = true
        val minutes = Prefs.intervalMin
        Prefs.unlockFor(minutes)
        quizPanel.visibility = View.GONE
        donePanel.visibility = View.VISIBLE
        doneText.text = "答对了 $need 道题，可以继续看 $minutes 分钟"
        doneBtn.requestFocus()
        handler.postDelayed({ if (!isFinishing) finish() }, 5000)
    }

    // ------------------------------------------------------------ 家长

    private fun parentMenu() {
        Pin.verify(this) {
            val items = arrayOf(
                "直接解锁 ${Prefs.intervalMin} 分钟",
                "暂停出题 2 小时",
                "换一道题",
                "打开家长设置"
            )
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("家长操作")
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> { Prefs.unlockFor(Prefs.intervalMin); finish() }
                        1 -> { Prefs.pauseFor(120); finish() }
                        2 -> nextQuestion()
                        3 -> startActivity(
                            Intent(this, SettingsActivity::class.java)
                                .putExtra(SettingsActivity.EXTRA_VERIFIED, true)
                        )
                    }
                }
                .show()
        }
    }
}
