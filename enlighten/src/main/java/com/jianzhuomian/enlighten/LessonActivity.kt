package com.jianzhuomian.enlighten

import android.content.Intent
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
    }

    private val handler = Handler(Looper.getMainLooper())
    private val learning = Learning()
    private lateinit var lesson: Lesson
    private lateinit var courseId: String
    private var lessonIndex = 0
    private lateinit var steps: List<Step>
    private var index = 0
    private var mistakes = 0
    private var busy = false

    private lateinit var title: TextView
    private lateinit var dots: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var listenBtn: TextView
    private var currentSpeech: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val course = Learning.courses(this).firstOrNull { it.id == intent.getStringExtra(EXTRA_COURSE) }
        val l = course?.lessons?.getOrNull(intent.getIntExtra(EXTRA_LESSON, 0))
        if (course == null || l == null) { finish(); return }
        lesson = l
        courseId = course.id
        lessonIndex = intent.getIntExtra(EXTRA_LESSON, 0)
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
        listenBtn = pill("再听一遍") { Voice.sayAll(currentSpeech) }
        top.addView(listenBtn, lp(WRAP, WRAP).apply { leftMargin = dp(28) })
        root.addView(top, lp(MATCH, WRAP))
        stage = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        root.clipChildren = false
        root.addView(stage, lp(MATCH, 0, 1f))
        setContentView(root)
        if (ContentStore.ready(this, course.id)) show() else prepare(course.id)
    }

    /** 第一次上这门课：先下载插图和录音 */
    private fun prepare(courseId: String) {
        stage.removeAllViews()
        listenBtn.visibility = View.GONE
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        col.addView(text("正在准备这一课的图片和声音…", 34f, K.INK, bold = true))
        val note = text("第一次上这门课需要下载，以后就不用了", 22f, K.SUB).apply { setPadding(0, dp(14), 0, 0) }
        col.addView(note)
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        Learning.io.execute {
            val ok = ContentStore.ensure(this, courseId) { done, total ->
                runOnUiThread {
                    if (!isFinishing && total > 0) note.text = "已下载 ${done * 100 / total}%（共 ${"%.1f".format(total / 1e6)}MB）"
                }
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (ok) { listenBtn.visibility = View.VISIBLE; show() } else prepareFailed(courseId)
            }
        }
    }

    private fun prepareFailed(courseId: String) {
        stage.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        col.addView(text("图片和声音没下载完", 34f, K.INK, bold = true))
        col.addView(text("请检查电视的网络。也可以先上课，没下载到的图片会用文字代替", 22f, K.SUB).apply { setPadding(0, dp(14), 0, dp(28)) })
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val retry = pill("再试一次") { prepare(courseId) }
        btns.addView(retry)
        btns.addView(pill("先上课") { listenBtn.visibility = View.VISIBLE; show() }, lp(WRAP, WRAP).apply { leftMargin = dp(24) })
        col.addView(btns)
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        retry.requestFocus()
    }

    override fun onResume() { super.onResume(); learning.start() }
    override fun onPause() { super.onPause(); learning.stop(); Voice.stop() }
    override fun onDestroy() { super.onDestroy(); handler.removeCallbacksAndMessages(null) }

    private fun say(s: List<String>, delay: Long = 300) {
        currentSpeech = s
        handler.postDelayed({ Voice.sayAll(s) }, delay)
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
            is Step.Learn -> showLearn(s.card)
            is Step.Poem -> showPoem(s)
            is Step.Choice -> showChoice(s)
        }
        // 下一题的图先在后台解码好
        steps.getOrNull(index + 1)?.let { Pics.prefetch(this, imagesOf(it)) }
    }

    private fun next() { index++; show() }

    /** 仅供截图测试：直接跳到第 i 步 */
    internal fun jumpTo(i: Int) { index = i; show() }

    /** 仅供测试 */
    internal fun stepAt(i: Int): Step? = steps.getOrNull(i)

    // ---------------------------------------------------------------- 认识新字

    /**
     * 大字的字号：一个字最大；词和英语单词按宽度缩小，保证一行放得下。
     * widthDp 是能用的宽度；汉字约一个字号宽，字母约 0.6 个字号宽
     */
    private fun bigSize(t: String, max: Float, widthDp: Float = 420f): Float {
        val em = t.sumOf { if (it.code < 0x2E80) 0.6 else 1.0 }.toFloat().coerceAtLeast(1f)
        val preferred = when {
            t.length <= 1 -> max
            t.length <= 3 -> max * 0.62f
            else -> max * 0.5f
        }
        return minOf(preferred, widthDp / em)
    }

    private fun TextView.oneLine() = apply { maxLines = 1; isSingleLine = true }

    private fun showLearn(h: Card) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(48), 0, dp(24), 0)
        }
        val picSize = dp(270)
        val pic = ImageView(this).apply {
            setImageBitmap(Pics.get(this@LessonActivity, h.img, h.caption.ifEmpty { h.big }, picSize))
            background = kidCard(32)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        row.addView(pic, lp(picSize + dp(32), picSize + dp(32)).apply { rightMargin = dp(56) })
        // 右边一列占满剩下的宽度：长的词（不跟陌生人走、strawberry）也能一行放下
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START }
        if (h.top.isNotEmpty()) right.addView(text(h.top, 34f, K.SUB))
        right.addView(text(h.big, bigSize(h.big, 140f, 400f), K.INK, bold = true).oneLine().apply { typeface = Typeface.DEFAULT_BOLD; includeFontPadding = false })
        if (h.caption.isNotEmpty()) right.addView(text(h.caption, 26f, K.SUB).apply { setPadding(0, dp(2), 0, 0) })
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(pill("听一听") { Voice.sayAll(h.speak) })
        // 识字课：可以看笔顺、跟着写
        if (courseId.startsWith(Courses.HANZI) && h.big.length == 1 && Strokes.has(this, h.big)) {
            btns.addView(pill("写一写") { startActivity(StrokeActivity.intent(this, h.big)) }, lp(WRAP, WRAP).apply { leftMargin = dp(16) })
        }
        val nextBtn = pill("下一个 ▶") { next() }.apply { tag = "next" }
        btns.addView(nextBtn, lp(WRAP, WRAP).apply { leftMargin = dp(16) })
        right.addView(btns, lp(WRAP, WRAP).apply { topMargin = dp(20) })
        row.addView(right, lp(0, WRAP, 1f))
        stage.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(pic, 0, 30f)
        Motion.enter(right, 120, 30f)
        nextBtn.requestFocus()
        say(h.speak)
    }

    // ---------------------------------------------------------------- 读古诗

    /** 左边插图，右边题目、作者和整首诗（每个字上面标拼音）；读到哪一句，哪一句就亮起来 */
    private fun showPoem(s: Step.Poem) {
        val p = s.poem
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(48), 0, dp(24), 0)
        }
        val picSize = dp(280)
        val pic = ImageView(this).apply {
            setImageBitmap(Pics.get(this@LessonActivity, p.img, p.title, picSize))
            background = kidCard(32)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        row.addView(pic, lp(picSize + dp(24), picSize + dp(24)).apply { rightMargin = dp(48) })
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right.addView(text(p.title, 32f, K.INK, bold = true))
        right.addView(text("${p.dynasty} · ${p.author}", 18f, K.SUB).apply { setPadding(0, 0, 0, dp(4)) })
        val lines = p.lines.mapIndexed { i, line ->
            val py = p.py.getOrNull(i)?.split(" ").orEmpty()
            val lineRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), 0, dp(8), dp(2))
            }
            line.forEachIndexed { j, ch ->
                val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                cell.addView(text(py.getOrElse(j) { "" }, 13f, K.SUB).apply { maxLines = 1; gravity = Gravity.CENTER })
                cell.addView(text(ch.toString(), 30f, K.INK, bold = true).apply { includeFontPadding = false; gravity = Gravity.CENTER })
                lineRow.addView(cell, lp(dp(54), WRAP))
            }
            right.addView(lineRow, lp(WRAP, WRAP))
            lineRow
        }
        val read = {
            currentSpeech = s.speak
            Voice.sayAll(s.speak) { k ->
                // 第 0 句是题目和作者；1～4 是诗句；-1 读完了
                lines.forEachIndexed { i, v -> v.background = if (i == k - 1) round(0x40FFB84B, 16) else null }
            }
        }
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(pill("听一听") { read() })
        val nextBtn = pill("下一个 ▶") { next() }.apply { tag = "next" }
        btns.addView(nextBtn, lp(WRAP, WRAP).apply { leftMargin = dp(20) })
        right.addView(btns, lp(WRAP, WRAP).apply { topMargin = dp(12) })
        row.addView(right, lp(0, WRAP, 1f))
        stage.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(pic, 0, 30f)
        Motion.enter(right, 120, 30f)
        nextBtn.requestFocus()
        handler.postDelayed({ read() }, 300)
    }

    // ---------------------------------------------------------------- 选一选

    /** 屏幕高度只有 540dp 左右：上面有题目时，选项卡片小一点 */
    private fun optionSize(s: Step.Choice) = when {
        s.prompt != Prompt.None -> if (s.options.size >= 4) dp(168) else dp(176)
        s.options.size <= 2 -> dp(280)
        s.options.size >= 4 -> dp(190)
        else -> dp(240)
    }

    /** 选项之间的空隙：4 个选项时收紧，一行放得下 */
    private fun optionGap(s: Step.Choice) = if (s.options.size >= 4) dp(10) else dp(22)

    /** 这一步要显示的插图和尺寸（和下面画界面时用的一致，提前解码才能用上缓存） */
    private fun imagesOf(step: Step): List<Pair<String, Int>> = when (step) {
        is Step.Learn -> listOf(step.card.img to dp(270))
        is Step.Poem -> listOf(step.poem.img to dp(280))
        is Step.Choice -> {
            val size = optionSize(step)
            val prompt = (step.prompt as? Prompt.Picture)?.let { listOf(it.img to dp(172)) }.orEmpty()
            prompt + step.options.filterIsInstance<Opt.Pic>().map { it.img to size - dp(32) }
        }
    }

    /** 选项是长句子（古诗接下句）：排成两行两列的宽卡片，字才够大 */
    private fun wideOptions(s: Step.Choice) = s.options.size == 4 && s.options.all { it is Opt.Text && it.t.length >= 5 }

    private fun showWideChoice(s: Step.Choice) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; clipChildren = false }
        promptView(s.prompt)?.let { col.addView(it.first, it.second) }
        val cards = ArrayList<View>()
        for (r in 0 until 2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
            for (c in 0 until 2) {
                val i = r * 2 + c
                val o = s.options[i] as Opt.Text
                val card = text(o.t, minOf(38f, 290f / o.t.length), K.INK, bold = true).oneLine().apply {
                    isFocusable = true; background = kidCard(28); gravity = Gravity.CENTER; includeFontPadding = false
                    setOnClickListener { choose(s, i, this) }
                    setOnFocusChangeListener { v, has ->
                        v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(160).start()
                        if (has && s.readOnFocus && !busy) Voice.say(o.spoken)
                    }
                }
                cards += card
                row.addView(card, lp(dp(340), dp(96)).apply { setMargins(dp(12), dp(8), dp(12), dp(8)) })
            }
            col.addView(row, lp(WRAP, WRAP))
        }
        (col.getChildAt(if (s.prompt == Prompt.None) 0 else 1).layoutParams as LinearLayout.LayoutParams).topMargin = dp(18)
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(col, 0, 24f)
        cards[0].requestFocus()
        say(s.speak)
    }

    private fun showChoice(s: Step.Choice) {
        if (wideOptions(s)) { showWideChoice(s); return }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; clipChildren = false }
        promptView(s.prompt)?.let { col.addView(it.first, it.second) }
        val opts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
        val size = optionSize(s)
        val cards = s.options.mapIndexed { i, o ->
            optionView(o, size).also { card ->
                card.setOnClickListener { choose(s, i, card) }
                if (s.readOnFocus) card.setOnFocusChangeListener { v, has ->
                    v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f).setDuration(160).start()
                    if (has && !busy) Voice.say(o.spoken)
                } else card.scaleOnFocus(1.08f)
                opts.addView(card, lp(size, size).apply { leftMargin = optionGap(s); rightMargin = optionGap(s) })
            }
        }
        col.addView(opts, lp(WRAP, WRAP).apply { topMargin = dp(if (s.prompt == Prompt.None) 0 else 22) })
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(col, 0, 24f)
        cards[cards.size / 2].requestFocus()
        say(s.speak)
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
        // 应用题这样的长句子：分两行写、字大一点
        is Prompt.BigChar -> if (p.c.length > 14) text(p.c, 32f, K.INK, bold = true).apply {
            gravity = Gravity.CENTER; maxLines = 2; setLineSpacing(0f, 1.2f)
            background = kidCard(24); setPadding(dp(28), dp(14), dp(28), dp(14))
        } to lp(dp(720), WRAP)
        else text(p.c, bigSize(p.c, 120f, 620f), K.INK, bold = true).oneLine().apply {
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
        is Prompt.Minus -> LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(ShapesView(context, p.shape, p.color, p.a, crossed = p.b).apply { background = kidCard(24) }, lp(dp(420), dp(156)))
            addView(text("＝ ？", 64f, K.INK, bold = true).apply { setPadding(dp(24), 0, 0, 0) })
        } to lp(WRAP, WRAP)
        is Prompt.Pattern -> LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = kidCard(24); setPadding(dp(16), dp(10), dp(16), dp(10))
            for (o in p.items) addView(ShapesView(context, o.shape, o.color, 1), lp(dp(92), dp(92)))
            addView(text("？", 64f, K.FOCUS, bold = true).apply { gravity = Gravity.CENTER }, lp(dp(92), dp(92)))
        } to lp(WRAP, WRAP)
        is Prompt.Clock -> ClockView(this, p.hour, p.minute) to lp(dp(180), dp(180))
        is Prompt.Money -> MoneyView(this, p.items).apply { background = kidCard(28) } to lp(dp(620), dp(170))
        Prompt.None -> null
    }

    private fun optionView(o: Opt, size: Int): View = when (o) {
        is Opt.Char -> text(o.c, if (size < dp(200)) 92f else 120f, K.INK, bold = true)
        is Opt.Num -> text(o.n.toString(), if (size < dp(200)) 92f else 120f, K.INK, bold = true)
        is Opt.Text -> text(o.t, bigSize(o.t, if (size < dp(200)) 92f else 120f, (size / resources.displayMetrics.density) - 40f), K.INK, bold = true).oneLine()
        is Opt.Pic -> ImageView(this).apply {
            setImageBitmap(Pics.get(this@LessonActivity, o.img, o.word, size - dp(32)))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        is Opt.Shapes -> ShapesView(this, o.shape, o.color, o.count).apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }
        is Opt.Money -> MoneyView(this, listOf(o.jiao)).apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }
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
            Voice.say(Phrases.PRAISE.random())
            handler.postDelayed({ next() }, 1300)
        } else {
            mistakes++
            Motion.shake(card)
            Voice.say(Phrases.AGAIN)
            // 听音题：再说一遍题目，提醒要找的是什么
            if (s.prompt is Prompt.Listen) handler.postDelayed({ Voice.sayAll(s.speak) }, 900)
        }
    }

    // ---------------------------------------------------------------- 学完了

    /** 接下来该学哪一课：同一门课的下一课，没有了就是下一门课的第 1 课；全部学完返回 null */
    private fun nextLesson(): Pair<Course, Int>? {
        val all = Learning.courses(this)
        val ci = all.indexOfFirst { it.id == courseId }
        if (ci < 0) return null
        if (lessonIndex + 1 < all[ci].lessons.size) return all[ci] to lessonIndex + 1
        return all.getOrNull(ci + 1)?.let { it to 0 }
    }

    private fun goTo(c: Course, i: Int) {
        // 会员课程：和首页一样，先说明再去开通
        if (i >= Courses.FREE_LESSONS && !Pro.on(this)) {
            Pro.ask(this, "完整课程", "每门课的第 1 课免费。开通后可以学全部 ${Learning.courses(this).sumOf { it.lessons.size }} 课，以后上新的课也都能学。")
            return
        }
        startActivity(Intent(this, LessonActivity::class.java).putExtra(EXTRA_COURSE, c.id).putExtra(EXTRA_LESSON, i))
        finish()
    }

    private fun finishLesson() {
        renderDots()
        val stars = Progress.starsFor(mistakes, lesson.review)
        Progress.save(this, lesson.id, stars)
        Diary.record(this, Diary.LESSON, title.text.toString())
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
        // 下一课：这门课的下一课；这门课学完了就接着下一门课的第 1 课
        val next = nextLesson()
        val nextBtn = next?.let { (c, i) ->
            val label = if (c.id == courseId) "下一课 ▶" else "下一门课：${c.name} ▶"
            pill(label) { goTo(c, i) }.also { btns.addView(it, lp(WRAP, WRAP).apply { leftMargin = dp(24) }) }
        }
        col.addView(btns)
        stage.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        Motion.enter(col, 0, 30f)
        (nextBtn ?: back).requestFocus()
        Voice.say(Phrases.done(stars))
        // 新奖章、心愿达成：等「学完啦」说完再庆祝
        stage.postDelayed({ if (!isFinishing) Celebrate.afterLesson(this) { (nextBtn ?: back).requestFocus() } }, 1800)
        // 学完一课算答完一轮题
        Learning.io.execute {
            val m = Peers.lessonDone()
            runOnUiThread {
                if (!isFinishing && m != null && m > 0) note.text = "可以继续看电视 $m 分钟啦"
            }
        }
    }
}
