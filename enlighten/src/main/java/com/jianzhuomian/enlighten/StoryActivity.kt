package com.jianzhuomian.enlighten

import android.content.Intent
import android.graphics.drawable.GradientDrawable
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
import com.jianzhuomian.core.*

/**
 * 故事屋：选一个故事听，或者用「睡前模式」连着听几个（屏幕越来越暗、声音越来越小，讲完说晚安）。
 * 前 [Stories.FREE] 个故事免费，其余是会员故事。
 */
class StoryListActivity : TvActivity() {
    companion object { const val EXTRA_SHELF = "shelf" }
    private val shelf get() = Shelf.valueOf(intent.getStringExtra(EXTRA_SHELF) ?: Shelf.STORIES.name)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val stories = Stories.all(this, shelf)
        val heard = Stories.heard(this, shelf)
        val pro = Pro.on(this)
        // 选中的卡片会放大一点：不裁掉超出的部分，否则放大后的边框被挡住
        val root = FrameLayout(this).apply { setBackgroundColor(StoryActivity.NIGHT); clipChildren = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(48), dp(28), dp(48), dp(20)); clipChildren = false; clipToPadding = false
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        title.addView(text("${shelf.icon} ${shelf.title}", 38f, 0xFFFFFFFF.toInt(), bold = true))
        title.addView(text(shelf.sub, 18f, 0xFFB8BEE0.toInt()))
        top.addView(title, lp(0, WRAP, 1f))
        val bedtime = nightButton("睡前模式 ▶") {
            val list = Stories.bedtimePick(stories, pro, heard)
            startActivity(StoryActivity.intent(this, list.map { it.id }, bedtime = true))
        }
        if (shelf.bedtime) top.addView(bedtime, lp(WRAP, WRAP))
        col.addView(top, lp(MATCH, WRAP))

        val cards = ArrayList<View>()
        for ((rowIdx, row) in stories.chunked(5).withIndex()) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
            row.forEachIndexed { j, s ->
                val i = rowIdx * 5 + j
                val locked = !pro && !Stories.free(i)
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; isFocusable = true
                    background = StoryActivity.nightCard(this@StoryListActivity)
                    setPadding(dp(6), dp(6), dp(6), dp(8))
                    contentDescription = s.title
                }
                val cover = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = round(0xFF2E3360.toInt(), 14)
                    clipToOutline = true
                    if (locked) alpha = 0.55f
                }
                Learning.io.execute {
                    // 封面小图打包在应用里；万一没有，再用第 1 页的大图（下载过才有）
                    val bmp = MapKit.loadWide(this, s.thumb, dp(220)) ?: MapKit.loadWide(this, s.cover, dp(220))
                    runOnUiThread { if (!isFinishing && bmp != null) cover.setImageBitmap(bmp) }
                }
                card.addView(cover, lp(dp(144), dp(96)))
                val mark = when { locked -> "🔒 "; s.id in heard -> "✓ "; else -> "" }
                card.addView(text(mark + s.title, 14f, 0xFFFFFFFF.toInt(), bold = true).apply {
                    maxLines = 1; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
                })
                card.setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.07f else 1f).scaleY(if (has) 1.07f else 1f).setDuration(150).start() }
                card.setOnClickListener {
                    if (locked) Pro.ask(this, "全部${shelf.title}", "前 ${Stories.FREE} 个免费。开通后可以听全部 ${stories.size} 个" +
                        if (shelf.bedtime) "故事，睡前模式也会在所有故事里挑。" else "。")
                    else startActivity(StoryActivity.intent(this, listOf(s.id), bedtime = false, shelf = shelf))
                }
                cards += card
                // 一行 5 张：(156 + 12) × 5 = 840dp，电视最窄 960dp 减去两边 48dp 也放得下
                r.addView(card, lp(dp(156), WRAP).apply { setMargins(dp(6), dp(8), dp(6), dp(8)) })
            }
            col.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(if (rowIdx == 0) 16 else 4) })
        }
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        cards.firstOrNull()?.requestFocus()
    }

    private fun nightButton(label: String, onClick: () -> Unit) = text(label, 22f, StoryActivity.NIGHT, bold = true).apply {
        isFocusable = true
        background = round(0xFFFFD66B.toInt(), 26)
        setPadding(dp(28), dp(10), dp(28), dp(10))
        setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.08f else 1f).scaleY(if (has) 1.08f else 1f).setDuration(150).start() }
        setOnClickListener { onClick() }
    }
}

/**
 * 讲故事：全屏插图，下面是字幕，一页讲完自动翻到下一页。遥控器 ◀ ▶ 翻页，OK 暂停 / 继续。
 * 睡前模式连着讲几个故事，屏幕一点点变暗、声音一点点变小，最后说晚安，屏幕保持黑着。
 */
class StoryActivity : TvActivity() {
    companion object {
        const val EXTRA_IDS = "ids"
        const val EXTRA_BEDTIME = "bedtime"
        const val EXTRA_SHELF = "shelf"
        const val NIGHT = 0xFF171A33.toInt()
        /** 一页讲完，停一下再翻页 */
        private const val PAGE_GAP_MS = 1500L
        private const val TITLE_MS = 3500L

        fun intent(ctx: android.content.Context, ids: List<String>, bedtime: Boolean, shelf: Shelf = Shelf.STORIES) =
            Intent(ctx, StoryActivity::class.java).putExtra(EXTRA_IDS, ids.toTypedArray()).putExtra(EXTRA_BEDTIME, bedtime)
                .putExtra(EXTRA_SHELF, shelf.name)

        fun nightCard(ctx: android.content.Context) = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                cornerRadius = ctx.dp(18).toFloat(); setColor(0xFF2E3360.toInt()); setStroke(ctx.dp(4), 0xFFFFD66B.toInt())
            })
            addState(intArrayOf(), GradientDrawable().apply { cornerRadius = ctx.dp(18).toFloat(); setColor(0xFF232750.toInt()) })
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var stories: List<Stories.Story>
    private var bedtime = false
    private var storyIdx = 0
    /** -1 是题目页 */
    private var page = -1
    private var paused = false
    private var shelf = Shelf.STORIES
    /** 正在答最后的小题：方向键、OK 交给选项按钮 */
    private var inQuiz = false

    private lateinit var image: ImageView
    private lateinit var caption: TextView
    private lateinit var header: TextView
    private lateinit var center: LinearLayout
    private lateinit var dim: View
    private lateinit var pauseChip: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ids = intent.getStringArrayExtra(EXTRA_IDS)?.toList().orEmpty()
        shelf = Shelf.valueOf(intent.getStringExtra(EXTRA_SHELF) ?: Shelf.STORIES.name)
        val all = Stories.all(this, shelf).associateBy { it.id }
        stories = ids.mapNotNull { all[it] }
        bedtime = intent.getBooleanExtra(EXTRA_BEDTIME, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this).apply { setBackgroundColor(NIGHT) }
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))
        // 字幕下面一层渐暗，白字在什么图上都看得清
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC0B0D1F.toInt()))
        }, FrameLayout.LayoutParams(MATCH, dp(200), Gravity.BOTTOM))
        caption = text("", 30f, 0xFFFFFFFF.toInt(), bold = true).apply {
            gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f); setShadowLayer(dpf(4f), 0f, dpf(1f), 0xCC000000.toInt())
        }
        root.addView(caption, FrameLayout.LayoutParams(dp(760), WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(34) })
        header = text("", 16f, 0xDDFFFFFF.toInt()).apply {
            background = round(0x66000000, 16); setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        root.addView(header, FrameLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(32); topMargin = dp(24) })
        root.addView(text("◀ ▶ 翻页   OK 暂停", 14f, 0xAAFFFFFF.toInt()).apply {
            background = round(0x44000000, 14); setPadding(dp(12), dp(4), dp(12), dp(4))
        }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END).apply { rightMargin = dp(32); topMargin = dp(24) })
        // 题目页、结尾页：中间大字
        center = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE }
        root.addView(center, FrameLayout.LayoutParams(MATCH, MATCH))
        pauseChip = text("已暂停 · 按 OK 继续", 22f, 0xFFFFFFFF.toInt(), bold = true).apply {
            background = round(0xAA000000.toInt(), 24); setPadding(dp(24), dp(10), dp(24), dp(10)); visibility = View.GONE
        }
        root.addView(pauseChip, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        // 睡前模式：一层越来越不透明的黑
        dim = View(this).apply { setBackgroundColor(0xFF000000.toInt()); alpha = 0f; isClickable = false }
        root.addView(dim, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)

        if (stories.isEmpty()) { finish(); return }
        prepare()
    }

    /** 第一次听要下载插图和录音 */
    private fun prepare() {
        if (ContentStore.ready(this, shelf.pack)) { startStory(0); return }
        showCenter("正在准备故事…", "第一次听需要下载，以后就不用了")
        Learning.io.execute {
            ContentStore.ensure(this, shelf.pack) { done, total ->
                runOnUiThread { if (!isFinishing && total > 0) ((center.getChildAt(0) as? LinearLayout)?.getChildAt(1) as? TextView)?.text = "已下载 ${done * 100 / total}%" }
            }
            // 下载失败也能讲：没有的图用底色，没有的录音用电视朗读
            runOnUiThread { if (!isFinishing) startStory(0) }
        }
    }

    private fun showCenter(big: String, small: String) {
        center.removeAllViews()
        // 半透明深色底板：字放在花花的插图上也看得清
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = round(0x99141833.toInt(), 28); setPadding(dp(48), dp(22), dp(48), dp(22))
        }
        panel.addView(text(big, 46f, 0xFFFFFFFF.toInt(), bold = true).apply { gravity = Gravity.CENTER }, lp(WRAP, WRAP))
        panel.addView(text(small, 22f, 0xFFE8E2FF.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }, lp(WRAP, WRAP))
        center.addView(panel, lp(WRAP, WRAP))
        center.visibility = View.VISIBLE
        caption.text = ""
    }

    private fun loadImage(name: String) {
        Learning.io.execute {
            val bmp = MapKit.loadWide(this, name, resources.displayMetrics.widthPixels)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                image.alpha = 0f
                if (bmp != null) image.setImageBitmap(bmp) else image.setImageDrawable(null)
                image.animate().alpha(1f).setDuration(600).start()
            }
        }
    }

    private val story get() = stories[storyIdx]

    private fun startStory(i: Int) {
        storyIdx = i
        page = -1
        val s = story
        loadImage(s.cover)
        header.text = if (bedtime) "睡前模式 · 第 ${i + 1} / ${stories.size} 个故事" else shelf.title
        showCenter(s.title, if (bedtime) "睡前模式" else shelf.title)
        applyBedtime()
        speak(Stories.intro(s), TITLE_MS) { showPage(0) }
    }

    private fun showPage(p: Int) {
        handler.removeCallbacksAndMessages(null)
        val s = story
        if (p >= s.pages.size) { storyDone(); return }
        if (p < 0) { startStory(storyIdx); return }
        page = p
        center.visibility = View.GONE
        val pg = s.pages[p]
        loadImage(pg.img)
        caption.text = pg.text
        header.text = (if (bedtime) "睡前模式 · " else "") + "${s.title}  ${p + 1} / ${s.pages.size}"
        speak(pg.text, 0) { showPage(p + 1) }
    }

    /** 说一句，说完（录音放完）停一下再接着走；没有录音时按字数估一个时间 */
    private fun speak(text: String, atLeastMs: Long, then: () -> Unit) {
        if (paused) return
        val started = System.currentTimeMillis()
        var done = false
        val go = Runnable {
            if (done || paused) return@Runnable
            done = true
            then()
        }
        handler.postDelayed({
            Voice.sayAll(listOf(text)) { k ->
                if (k == -1) {
                    val wait = maxOf(PAGE_GAP_MS, atLeastMs - (System.currentTimeMillis() - started))
                    handler.postDelayed(go, wait)
                }
            }
        }, 400)
        // 保险：电视朗读不会回调，按字数估计一页讲多久
        handler.postDelayed(go, maxOf(atLeastMs, 400L + text.length * 330L + 2500L))
    }

    private fun storyDone() {
        val q = story.quiz
        if (q != null && !inQuiz) { showQuiz(q); return }
        inQuiz = false
        Stories.markHeard(this, story.id, shelf)
        if (storyIdx + 1 < stories.size) { startStory(storyIdx + 1); return }
        if (bedtime) { goodnight(); return }
        page = story.pages.size - 1
        showCenter("讲完啦", "按 OK 再听一遍，返回键回${shelf.title}")
        Voice.say(if (shelf.bedtime) Stories.END else Stories.WHY_END)
    }

    /** 十万个为什么：讲完考一道小题。焦点移到选项上就读出来（不认字也能答） */
    private fun showQuiz(q: Stories.Quiz) {
        handler.removeCallbacksAndMessages(null)
        inQuiz = true
        caption.text = ""
        center.removeAllViews()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = round(0xCC141833.toInt(), 28); setPadding(dp(40), dp(24), dp(40), dp(24))
        }
        panel.addView(text("想一想", 20f, 0xFFFFD66B.toInt(), bold = true))
        panel.addView(text(q.q, 34f, 0xFFFFFFFF.toInt(), bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(18)) })
        val opts = (q.w + q.a).shuffled()
        var first: View? = null
        for (o in opts) {
            val b = text(o, 24f, NIGHT, bold = true).apply {
                gravity = Gravity.CENTER; isFocusable = true
                background = round(0xFFFFFFFF.toInt(), 22); setPadding(dp(28), dp(12), dp(28), dp(12))
                setOnFocusChangeListener { v, has ->
                    v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(140).start()
                    (v as TextView).setBackgroundColor(0); v.background = round(if (has) 0xFFFFD66B.toInt() else 0xFFFFFFFF.toInt(), 22)
                    if (has) Voice.say(o)
                }
                setOnClickListener {
                    if (o == q.a) {
                        Voice.say(Phrases.PRAISE.random()); Motion.pulse(this)
                        handler.postDelayed({ storyDone() }, 1600)
                    } else { Motion.shake(this); Voice.say(Phrases.AGAIN) }
                }
            }
            if (first == null) first = b
            panel.addView(b, lp(dp(420), WRAP).apply { topMargin = dp(10) })
        }
        center.addView(panel, lp(WRAP, WRAP))
        center.visibility = View.VISIBLE
        handler.postDelayed({ first?.requestFocus(); Voice.say(q.q) }, 300)
    }

    /** 睡前模式：越往后越暗、声音越小 */
    private fun applyBedtime() {
        if (!bedtime) return
        val progress = storyIdx.toFloat() / stories.size.coerceAtLeast(1)
        dim.animate().alpha(0.5f * progress).setDuration(4000).start()
        Voice.volume = 1f - 0.45f * progress
    }

    private fun goodnight() {
        page = Int.MAX_VALUE
        header.text = "睡前模式 · 晚安"
        showCenter("🌙 晚安", "闭上眼睛，做个好梦")
        caption.text = ""
        image.animate().alpha(0.25f).setDuration(3000).start()
        Voice.say(Stories.GOODNIGHT)
        // 说完晚安，屏幕慢慢全黑，不再保持常亮（电视可以按自己的设置进入待机）
        handler.postDelayed({
            dim.animate().alpha(0.96f).setDuration(8000).start()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }, 6000)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (page == Int.MAX_VALUE) { finish(); return true } // 晚安画面：按什么键都退出
        if (inQuiz) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> { resume(); Voice.stop(); showPage(page + 1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { resume(); Voice.stop(); showPage(maxOf(0, page - 1)); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (center.visibility == View.VISIBLE && page >= story.pages.size - 1 && !bedtime && caption.text.isEmpty()) {
                    startStory(storyIdx); return true // 讲完了：再听一遍
                }
                if (paused) { resume(); showPage(page) } else pause()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun pause() {
        paused = true
        handler.removeCallbacksAndMessages(null)
        Voice.stop()
        pauseChip.visibility = View.VISIBLE
    }

    private fun resume() {
        paused = false
        pauseChip.visibility = View.GONE
    }

    override fun onPause() { super.onPause(); if (!isFinishing) pause() }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        Voice.stop()
        Voice.volume = 1f
        super.onDestroy()
    }

    /** 仅供截图测试 */
    internal fun jumpTo(story: Int, p: Int) { storyIdx = story; handler.removeCallbacksAndMessages(null); if (p < 0) startStory(story) else showPage(p) }
    internal fun showGoodnight() { handler.removeCallbacksAndMessages(null); goodnight() }
    internal fun showQuizNow() { story.quiz?.let { showQuiz(it) } }
}
