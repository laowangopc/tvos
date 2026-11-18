package com.jianzhuomian.enlighten

import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*
import kotlin.random.Random

/**
 * 上一课：先认识新字（识字课），再做几道选一选。答错了不扣分、可以再选；
 * 学完给星星，并且算答完一轮题，可以继续看电视。
 */
class LessonActivity : TvActivity() {
    companion object {
        const val EXTRA_COURSE = "course"
        const val EXTRA_LESSON = "lesson"
        private val PRAISE = listOf("真棒！", "答对啦！", "你真厉害！", "太好了！")
    }

    private val handler = Handler(Looper.getMainLooper())
    private val learning = Learning()
    private lateinit var lesson: Lesson
    private lateinit var steps: List<Step>
    private var index = 0
    private var mistakes = 0
    private var busy = false

    private lateinit var title: TextView
    private lateinit var dots: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var listenBtn: TextView
    private var currentSpeech = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val course = Learning.courses(this).firstOrNull { it.id == intent.getStringExtra(EXTRA_COURSE) }
        val l = course?.lessons?.getOrNull(intent.getIntExtra(EXTRA_LESSON, 0))
        if (course == null || l == null) { finish(); return }
        lesson = l
        steps = l.build(Random(System.nanoTime()))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(K.BG)
            setPadding(dp(64), dp(28), dp(64), dp(24))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title = text("${course.name} · ${l.title}", 24f, K.SUB, bold = true)
        top.addView(title)
        top.addView(View(this), lp(0, 1, 1f))
        dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(dots)
        listenBtn = pill("再听一遍") { Speech.speak(currentSpeech) }
        top.addView(listenBtn, lp(WRAP, WRAP).apply { leftMargin = dp(28) })
        root.addView(top, lp(MATCH, WRAP))
        stage = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        root.clipChildren = false
        root.addView(stage, lp(MATCH, 0, 1f))
        setContentView(root)
        show()
    }

    override fun onResume() { super.onResume(); learning.start() }
    override fun onPause() { super.onPause(); learning.stop(); Speech.stop() }
    override fun onDestroy() { super.onDestroy(); handler.removeCallbacksAndMessages(null) }

    private fun say(s: String, delay: Long = 300) {
        currentSpeech = s
        handler.postDelayed({ Speech.speak(s) }, delay)
    }

    private fun pill(label: String, onClick: () -> Unit) = text(label, 20f, K.INK, bold = true).apply {
        isFocusable = true
        background = kidCard(24)
        setPadding(dp(26), dp(12), dp(26), dp(12))
        scaleOnFocus(1.06f)
        setOnClickListener { onClick() }
    }

    private fun renderDots() {
        dots.removeAllViews()
        for (i in steps.indices) {
            val d = View(this).apply { background = round(if (i < index) K.GOOD else if (i == index) K.FOCUS else K.LINE, 6) }
            dots.addView(d, lp(dp(12), dp(12)).apply { leftMargin = dp(6) })
        }
    }

    private fun show() {
        busy = false
        handler.removeCallbacksAndMessages(null)
        stage.removeAllViews()
        if (index >= steps.size) { finishLesson(); return }
        renderDots()
        when (val s = steps[index]) {
            is Step.Learn -> showLearn(s.h)
            is Step.Choice -> showChoice(s)
        }
    }

    private fun next() { index++; show() }

    /** 仅供截图测试：直接跳到第 i 步 */
    internal fun jumpTo(i: Int) { index = i; show() }

    // ---------------------------------------------------------------- 认识新字

    private fun showLearn(h: Hanzi) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val picSize = dp(270)
        val pic = ImageView(this).apply {
            setImageBitmap(Pics.get(this@LessonActivity, h.img, h.w, picSize))
            background = kidCard(32)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        row.addView(pic, lp(picSize + dp(32), picSize + dp(32)).apply { rightMargin = dp(56) })
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        right.addView(text(h.py, 34f, K.SUB))
        right.addView(text(h.c, 140f, K.INK, bold = true).apply { typeface = Typeface.DEFAULT_BOLD; includeFontPadding = false })
        right.addView(text(h.w, 26f, K.SUB).apply { setPadding(0, dp(2), 0, dp(20)) })
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(pill("听一听") { Speech.speak(h.say) })
        val nextBtn = pill("下一个 ▶") { next() }.apply { tag = "next" }
        btns.addView(nextBtn, lp(WRAP, WRAP).apply { leftMargin = dp(20) })
        right.addView(btns)
        row.addView(right, lp(WRAP, WRAP))
        stage.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(pic, 0, 30f)
        Motion.enter(right, 120, 30f)
        nextBtn.requestFocus()
        say(h.say)
    }

    // ---------------------------------------------------------------- 选一选

    private fun showChoice(s: Step.Choice) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; clipChildren = false }
        promptView(s.prompt)?.let { col.addView(it.first, it.second) }
        val opts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
        // 屏幕高度只有 540dp 左右：上面有题目时，选项卡片小一点
        val size = when {
            s.prompt != Prompt.None -> dp(176)
            s.options.size <= 2 -> dp(280)
            else -> dp(240)
        }
        val cards = s.options.mapIndexed { i, o ->
            optionView(o, size).also { card ->
                card.setOnClickListener { choose(s, i, card) }
                if (s.readOnFocus) card.setOnFocusChangeListener { v, has ->
                    v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f).setDuration(160).start()
                    if (has && !busy) Speech.speak(o.spoken)
                } else card.scaleOnFocus(1.08f)
                opts.addView(card, lp(size, size).apply { leftMargin = dp(22); rightMargin = dp(22) })
            }
        }
        col.addView(opts, lp(WRAP, WRAP).apply { topMargin = dp(if (s.prompt == Prompt.None) 0 else 22) })
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(col, 0, 24f)
        cards[cards.size / 2].requestFocus()
        say(s.speech)
    }

    /** 题目区：图片 / 大字 / 要数的形状 / 算式 / 大喇叭 */
    private fun promptView(p: Prompt): Pair<View, LinearLayout.LayoutParams>? = when (p) {
        is Prompt.Listen -> text("🔊", 80f, K.FOCUS).apply {
            gravity = Gravity.CENTER
        } to lp(WRAP, WRAP)
        is Prompt.Picture -> ImageView(this).apply {
            setImageBitmap(Pics.get(this@LessonActivity, p.img, p.word, dp(172)))
            background = kidCard(28); setPadding(dp(10), dp(10), dp(10), dp(10))
        } to lp(dp(192), dp(192))
        is Prompt.BigChar -> text(p.c, 120f, K.INK, bold = true).apply {
            includeFontPadding = false; gravity = Gravity.CENTER
        } to lp(WRAP, WRAP)
        is Prompt.Count -> ShapesView(this, p.shape, p.color, p.n).apply { background = kidCard(28) } to lp(dp(600), dp(168))
        is Prompt.Sum -> LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(ShapesView(context, p.shape, p.color, p.a).apply { background = kidCard(24) }, lp(dp(230), dp(156)))
            addView(text("＋", 64f, K.INK, bold = true).apply { setPadding(dp(20), 0, dp(20), 0) })
            addView(ShapesView(context, p.shape, Courses.COLORS[(Courses.COLORS.indexOf(p.color) + 1) % Courses.COLORS.size], p.b)
                .apply { background = kidCard(24) }, lp(dp(230), dp(156)))
            addView(text("＝ ？", 64f, K.INK, bold = true).apply { setPadding(dp(20), 0, 0, 0) })
        } to lp(WRAP, WRAP)
        Prompt.None -> null
    }

    private fun optionView(o: Opt, size: Int): View = when (o) {
        is Opt.Char -> text(o.c, if (size < dp(200)) 92f else 120f, K.INK, bold = true)
        is Opt.Num -> text(o.n.toString(), if (size < dp(200)) 92f else 120f, K.INK, bold = true)
        is Opt.Pic -> ImageView(this).apply {
            setImageBitmap(Pics.get(this@LessonActivity, o.img, o.word, size - dp(32)))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        is Opt.Shapes -> ShapesView(this, o.shape, o.color, o.count).apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }
    }.apply {
        isFocusable = true
        background = kidCard(32)
        if (this is TextView) { gravity = Gravity.CENTER; includeFontPadding = false }
    }

    private fun choose(s: Step.Choice, i: Int, card: View) {
        if (busy) return
        if (i == s.answer) {
            busy = true
            card.background = kidCard(32, 0xFFE6F6EA.toInt())
            Motion.pulse(card)
            Speech.speak(PRAISE.random())
            handler.postDelayed({ next() }, 1300)
        } else {
            mistakes++
            Motion.shake(card)
            Speech.speak("再想想")
            // 听音题：再说一遍题目，提醒要找的是什么
            if (s.prompt is Prompt.Listen) handler.postDelayed({ Speech.speak(s.speech) }, 900)
        }
    }

    // ---------------------------------------------------------------- 学完了

    private fun finishLesson() {
        renderDots()
        val stars = Progress.starsFor(mistakes)
        Progress.save(this, lesson.id, stars)
        listenBtn.visibility = View.GONE
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        col.addView(text("★".repeat(stars) + "☆".repeat(3 - stars), 96f, K.STAR))
        col.addView(text("学完啦！", 52f, K.INK, bold = true).apply { setPadding(0, dp(8), 0, dp(10)) })
        val note = text("", 26f, K.SUB)
        col.addView(note)
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(30), 0, 0) }
        btns.addView(pill("再学一遍") { index = 0; mistakes = 0; steps = lesson.build(Random(System.nanoTime())); listenBtn.visibility = View.VISIBLE; show() })
        val back = pill("回到乐园") { finish() }
        btns.addView(back, lp(WRAP, WRAP).apply { leftMargin = dp(24) })
        col.addView(btns)
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(col, 0, 30f)
        back.requestFocus()
        Speech.speak("学完啦，你得了 $stars 颗星！")
        // 学完一课算答完一轮题
        Learning.io.execute {
            val m = Peers.lessonDone()
            runOnUiThread {
                if (!isFinishing && m != null && m > 0) note.text = "可以继续看电视 $m 分钟啦"
            }
        }
    }
}
