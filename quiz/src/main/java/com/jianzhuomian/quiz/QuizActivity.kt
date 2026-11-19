package com.jianzhuomian.quiz

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.jianzhuomian.core.*
import kotlin.random.Random

/**
 * 答题解锁界面。
 * - 普通模式：必须答对 N 道题才能关闭（返回键无效），答对后解锁设定的分钟数。
 * - 练一练模式：从桌面主动进入，随时可以按返回键退出。
 * - 错题练习：练一练的一种，只出错题本里的题。
 * 遥控器：方向键选择 + OK 确认，也可以直接按数字键 1~4。
 */
class QuizActivity : TvActivity() {

    companion object {
        @Volatile
        var visible = false
        const val EXTRA_PRACTICE = "practice"
        /** 错题练习：只出错题本里的题（会员功能，从每日一练首页进入） */
        const val EXTRA_REVIEW = "review"
        private var current: java.lang.ref.WeakReference<QuizActivity>? = null

        /** 家长在手机上加时/暂停了：正在显示的答题界面直接关掉（主线程调用） */
        fun closeIfUnlocked() {
            val a = current?.get() ?: return
            if (!a.isFinishing && !a.practice && !a.done && !Prefs.shouldLock()) a.finish()
        }
        private val LETTERS = arrayOf("A", "B", "C", "D")
    }

    /** 一个选项：字母圆标 + 文本 */
    private inner class Option(val i: Int) {
        val root = LinearLayout(this@QuizActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            minimumHeight = dp(76)
            setPadding(dp(18), dp(12), dp(24), dp(12))
            setOnClickListener { if (!answered) choose(i) }
            setOnFocusChangeListener { v, has -> Motion.focus(v, has, 1.03f) }
        }
        val badge = text(LETTERS[i], 18f, bold = true).apply {
            gravity = Gravity.CENTER
            isDuplicateParentStateEnabled = true
        }
        val label = text("", 23f).apply {
            maxLines = 3
            isDuplicateParentStateEnabled = true
            setLineSpacing(0f, 1.1f)
        }
        val mark = ImageView(this@QuizActivity).apply { visibility = View.GONE }

        init {
            root.addView(badge, lp(dp(40), dp(40)).apply { rightMargin = dp(18) })
            root.addView(label, lp(0, WRAP, 1f))
            root.addView(mark, lp(dp(26), dp(26)).apply { leftMargin = dp(12) })
            reset()
        }

        fun reset() {
            root.background = root.frostFocusBg(18)
            root.isFocusable = true
            badge.background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), round(Art.withAlpha(P.onFocus, 0x1C), 20))
                addState(intArrayOf(), round(Art.withAlpha(P.text, 0x1C), 20))
            }
            badge.setTextColor(focusText(P.text, P.onFocus))
            label.setTextColor(focusText(P.text, P.onFocus))
            mark.visibility = View.GONE
        }

        fun result(good: Boolean) {
            val c = if (good) P.good else P.bad
            root.background = round(c, 18)
            badge.background = round(Art.withAlpha(Color.WHITE, 0x33), 20)
            badge.setTextColor(Color.WHITE)
            label.setTextColor(Color.WHITE)
            mark.setImageResource(if (good) com.jianzhuomian.core.R.drawable.tv_ic_check else com.jianzhuomian.core.R.drawable.tv_ic_close)
            mark.imageTintList = ColorStateList.valueOf(Color.WHITE)
            mark.visibility = View.VISIBLE
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val rnd = Random(System.nanoTime())
    private var practice = false
    private var reviewOnly = false
    /** 这道题是不是错题本里的题（标题上会标出来） */
    private var isReview = false
    private var need = 3
    private var got = 0
    private var answered = false
    private var done = false
    private var q: Question? = null
    private var options: List<String> = emptyList()

    private lateinit var chip: TextView
    private lateinit var segments: SegmentBar
    private lateinit var practiceCount: TextView
    private lateinit var hint: TextView
    private lateinit var qCard: LinearLayout
    private lateinit var question: TextView
    private val opts = ArrayList<Option>()
    private val optRows = ArrayList<View>()
    private lateinit var feedback: TextView
    private lateinit var nextBtn: TextView
    private lateinit var quizPanel: View
    private lateinit var donePanel: View
    private lateinit var doneRing: RingView
    private lateinit var doneCheck: ImageView
    private lateinit var doneTitle: TextView
    private lateinit var doneText: TextView
    private lateinit var doneBtn: TextView
    private lateinit var burst: LightBurst
    private lateinit var readBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        practice = intent.getBooleanExtra(EXTRA_PRACTICE, false)
        reviewOnly = practice && intent.getBooleanExtra(EXTRA_REVIEW, false)
        Study.init(this)
        need = Prefs.questionsPerUnlock
        setContentView(buildUi())
        Speech.init(this) { ok ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                readBtn.visibility = if (ok) View.VISIBLE else View.GONE
                if (ok && autoRead() && !answered) readCurrent()
            }
        }
        updateHeader()
        nextQuestion()
        Motion.enter(quizPanel, 0, 24f)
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
        current = java.lang.ref.WeakReference(this)
        if (!practice && !done && !Prefs.shouldLock()) finish() // 例如家长解锁了或切到了家长模式
    }

    /** 把当前题目和选项读一遍 */
    /** 自动读题是会员功能；手动按「读题」免费 */
    private fun autoRead() = Prefs.autoRead && Pro.on(this)

    private fun readCurrent() {
        val qq = q ?: return
        Speech.speak(Speech.script(qq.text, options))
    }

    override fun onPause() {
        Speech.stop()
        visible = false
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (practice || done || !Prefs.shouldLock()) {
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
        val root = FrameLayout(this)
        root.addView(flowBackdrop(), FrameLayout.LayoutParams(MATCH, MATCH))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(62), dp(34), dp(62), dp(26))
            clipChildren = false
            clipToPadding = false
        }
        quizPanel = panel

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        chip = text("", 16f, P.text, bold = true).apply {
            background = frostBg(18)
            setPadding(dp(16), dp(7), dp(16), dp(7))
        }
        top.addView(chip)
        top.addView(View(this), lp(0, 1, 1f))
        segments = SegmentBar(this)
        top.addView(segments, lp(dp(160), dp(8)))
        practiceCount = text("", 18f, P.accent)
        top.addView(practiceCount)
        // 读题：电视有中文朗读功能时才显示
        readBtn = tvButton("读题", 15f) { readCurrent() }.apply { setPadding(dp(20), dp(7), dp(20), dp(7)); visibility = View.GONE }
        top.addView(readBtn, lp(WRAP, WRAP).apply { leftMargin = dp(28) })
        // 装了启蒙乐园：小朋友也可以去学一课，学完同样能看电视
        if (!practice && Peers.installed(this, Peers.ENLIGHTEN)) {
            top.addView(tvButton("去学一课", 15f) {
                Prefs.learningUntil = System.currentTimeMillis() + 90_000L
                if (Peers.openEnlighten(this)) finish()
            }.apply { setPadding(dp(20), dp(7), dp(20), dp(7)) }, lp(WRAP, WRAP).apply { leftMargin = dp(14) })
        }
        top.addView(tvButton("家长", 15f) { parentMenu() }.apply { setPadding(dp(20), dp(7), dp(20), dp(7)) },
            lp(WRAP, WRAP).apply { leftMargin = dp(14) })
        panel.addView(top, lp(MATCH, WRAP))

        hint = text("", 16f, P.dim).apply { setPadding(dp(4), dp(14), 0, 0) }
        panel.addView(hint)

        qCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(36), dp(22), dp(36), dp(22))
        }
        qCard.background = qCard.frostBg(24)
        question = text("", 32f).apply {
            depth(8f)
            setLineSpacing(0f, 1.25f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        qCard.addView(question, lp(MATCH, WRAP))
        // 题目卡片带投影，像浮在背景上
        val qWrap = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        qWrap.addView(ShadowView(this, 24f, 22f, 10f), FrameLayout.LayoutParams(MATCH, MATCH).apply {
            setMargins(-dp(22), -dp(22), -dp(22), -dp(32)) // 阴影向下偏 10dp
        })
        qWrap.addView(qCard, FrameLayout.LayoutParams(MATCH, MATCH))
        panel.addView(qWrap, lp(MATCH, 0, 1f).apply { topMargin = dp(12); bottomMargin = dp(10) })

        for (r in 0 until 2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
            for (c in 0 until 2) {
                val o = Option(r * 2 + c)
                opts += o
                row.addView(o.root, lp(0, WRAP, 1f).apply { setMargins(dp(9), dp(7), dp(9), dp(7)) })
            }
            panel.addView(row, lp(MATCH, WRAP))
            optRows += row
        }

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
        }
        feedback = text("", 18f).apply { maxLines = 3; setLineSpacing(0f, 1.2f) }
        bottom.addView(feedback, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
        nextBtn = tvButton("下一题", 19f) { nextQuestion() }.apply { visibility = View.GONE }
        bottom.addView(nextBtn, lp(WRAP, WRAP).apply { leftMargin = dp(16); rightMargin = dp(8) })
        panel.addView(bottom, lp(MATCH, WRAP))
        root.addView(panel, FrameLayout.LayoutParams(MATCH, MATCH))

        val dp2 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            clipChildren = false
        }
        val ringBox = FrameLayout(this).apply { clipChildren = false }
        // 圆环后面呼吸的光环
        ringBox.addView(HaloView(this, P.accent), FrameLayout.LayoutParams(dp(240), dp(240), Gravity.CENTER))
        doneRing = RingView(this, 6f).apply { color = P.accent; trackColor = Art.withAlpha(P.text, 0x22) }
        ringBox.addView(doneRing, FrameLayout.LayoutParams(dp(120), dp(120)))
        doneCheck = ImageView(this).apply {
            setImageResource(com.jianzhuomian.core.R.drawable.tv_ic_check)
            imageTintList = ColorStateList.valueOf(P.accent)
            scaleX = 0f; scaleY = 0f
        }
        ringBox.addView(doneCheck, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        dp2.addView(ringBox, lp(dp(120), dp(120)))
        doneTitle = text("太棒了！", 48f, P.text).apply {
            luminous(18f)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, dp(24), 0, 0)
        }
        dp2.addView(doneTitle, lp(WRAP, WRAP))
        doneText = text("", 20f, P.dim).apply { setPadding(0, dp(10), 0, dp(32)); gravity = Gravity.CENTER }
        dp2.addView(doneText, lp(WRAP, WRAP))
        doneBtn = tvButton("继续看电视", 22f) { finish() }.apply { setPadding(dp(48), dp(14), dp(48), dp(14)) }
        dp2.addView(doneBtn, lp(WRAP, WRAP))
        donePanel = dp2
        root.addView(dp2, FrameLayout.LayoutParams(MATCH, MATCH))
        burst = LightBurst(this)
        root.addView(burst, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    private fun updateHeader() {
        hint.text = if (reviewOnly) "错题练习：每道错题连续答对 2 次，就从错题本里移除"
        else if (practice) "练一练：想做几道做几道，按返回键退出"
        else "答对 $need 道题，就可以继续看电视啦"
        segments.visibility = if (practice) View.GONE else View.VISIBLE
        practiceCount.visibility = if (practice) View.VISIBLE else View.GONE
        updateProgress()
    }

    private fun updateProgress() {
        segments.total = need
        segments.done = got
        practiceCount.text = "已答对 $got 题"
    }

    private fun nextQuestion() {
        handler.removeCallbacksAndMessages(null)
        // 题库还没读进内存（刚开机、应用刚启动）：先把界面显示出来，后台读完再出题，不让屏幕黑着等
        if (!reviewOnly && QuestionBank.peek() == null) {
            question.text = "正在准备题目…"
            opts.forEach { it.root.visibility = View.INVISIBLE }
            QuestionBank.preload(this) { runOnUiThread { if (!isFinishing) nextQuestion() } }
            return
        }
        val recent = Prefs.recent()
        val review = if (reviewOnly) {
            val left = Study.mistakes().filter { it.q.id != q?.let(Study::keyOf) }
            if (left.isEmpty()) {
                Toast.makeText(this, if (Study.mistakes().isEmpty()) "错题都练完了，真棒！" else "错题练完一轮了", Toast.LENGTH_LONG).show()
                finish(); return
            }
            left[rnd.nextInt(left.size)].q
        } else Study.pickReview(License.has(this, Study.FEATURE), recent, rnd)
        isReview = review != null
        val qq = review ?: Pro.on(this).let { pro ->
            QuestionBank.get(this).next(Prefs.grade, { Prefs.effectiveWeight(it, pro) }, Prefs.effectiveCalcPct(pro), recent.toHashSet(), rnd)
        }
        if (qq.id != "gen") Prefs.pushRecent(qq.id)
        q = qq
        options = (qq.wrongs.take(3) + qq.answer).shuffled(rnd)
        chip.text = (if (isReview) "错题重练 · " else "") + "${qq.subject} · ${gradeName(qq.grade)}"
        question.text = qq.text
        opts.forEachIndexed { i, o ->
            o.reset()
            if (i < options.size) {
                o.root.visibility = View.VISIBLE
                o.label.text = options[i]
            } else {
                o.root.visibility = View.INVISIBLE
                o.root.isFocusable = false
            }
        }
        feedback.text = ""
        nextBtn.visibility = View.GONE
        answered = false
        // 新题目淡入
        // 动画加在卡片和"行"上，选项本身留给焦点动画，两者互不干扰
        for ((k, v) in (listOf<View>(qCard.parent as View) + optRows).withIndex()) {
            v.alpha = 0f
            v.translationY = dpf(14f)
            v.animate().alpha(1f).translationY(0f).setStartDelay(k * 40L).setDuration(300).setInterpolator(Motion.ease).start()
        }
        if (autoRead() && Speech.available) handler.postDelayed({ if (!answered) readCurrent() }, 400)
        opts[0].root.requestFocus()
    }

    private fun choose(i: Int) {
        val qq = q ?: return
        if (answered) return
        answered = true
        val correctIdx = options.indexOf(qq.answer)
        val ok = i == correctIdx
        Speech.stop()
        Study.record(qq, options[i])

        opts[correctIdx].result(true)
        if (!ok) opts[i].result(false)

        if (ok) {
            got++
            Prefs.recordAnswer(true)
            updateProgress()
            Motion.pulse(opts[correctIdx].root)
            val ol = IntArray(2)
            val bl = IntArray(2)
            opts[correctIdx].root.getLocationInWindow(ol)
            burst.getLocationInWindow(bl)
            burst.fire(ol[0] - bl[0] + opts[correctIdx].root.width / 2f, ol[1] - bl[1] + opts[correctIdx].root.height / 2f, P.good)
            feedback.setTextColor(P.good)
            feedback.text = if (qq.explain.isNotEmpty()) "答对啦！${qq.explain}" else "答对啦！"
            if (autoRead()) Speech.speak(Speech.say(feedback.text.toString()))
            if (!practice && got >= need) {
                handler.postDelayed({ showDone() }, 1300)
            } else {
                handler.postDelayed({ nextQuestion() }, if (qq.explain.isNotEmpty()) 2200L else 1300L)
            }
            opts[correctIdx].root.requestFocus()
        } else {
            Prefs.recordAnswer(false)
            Motion.shake(opts[i].root)
            feedback.setTextColor(P.text)
            feedback.text = "正确答案是 ${LETTERS[correctIdx]}：${qq.answer}" +
                if (qq.explain.isNotEmpty()) "\n${qq.explain}" else ""
            if (autoRead()) Speech.speak(Speech.say(feedback.text.toString()))
            nextBtn.visibility = View.VISIBLE
            nextBtn.requestFocus()
            opts.forEach { it.root.isFocusable = false }
        }
    }

    private fun showDone() {
        done = true
        val minutes = Prefs.intervalMin
        Prefs.unlockFor(minutes)
        quizPanel.animate().alpha(0f).setDuration(250).withEndAction { quizPanel.visibility = View.GONE }.start()
        donePanel.visibility = View.VISIBLE
        doneText.text = "答对了 $need 道题，可以继续看 $minutes 分钟"
        Motion.enter(donePanel, 150, 20f)
        doneRing.progress = 0f
        handler.postDelayed({ doneRing.animateTo(1f, 800) }, 250)
        doneCheck.animate().scaleX(1f).scaleY(1f).setStartDelay(900).setDuration(380).setInterpolator(Motion.spring).start()
        doneBtn.requestFocus()
        handler.postDelayed({ if (!isFinishing) finish() }, 6000)
    }

    // ------------------------------------------------------------ 家长

    private fun parentMenu() {
        Pin.verify(this, skipIfParent = false) {
            val items = listOf(
                "直接解锁 ${Prefs.intervalMin} 分钟",
                "切换到家长模式（家长用电视时不出题）",
                "暂停出题 2 小时",
                "换一道题",
                "打开答题设置"
            )
            Ui.choose(this, "家长操作", items) { which ->
                when (which) {
                    0 -> { Prefs.unlockFor(Prefs.intervalMin); finish() }
                    1 -> { Family.enterParentMode(); finish() }
                    2 -> { Prefs.pauseFor(120); finish() }
                    3 -> nextQuestion()
                    4 -> startActivity(
                        Intent(this, SettingsActivity::class.java)
                            .putExtra(SettingsActivity.EXTRA_VERIFIED, true)
                    )
                }
            }
        }
    }
}
