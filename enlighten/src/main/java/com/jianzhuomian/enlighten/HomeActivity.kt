package com.jianzhuomian.enlighten

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*

/**
 * 首页：乐园大地图。四张地图拼成一长条，每门课是路上的一个个地点，
 * 遥控器左右键沿着小路走，按确定进入这门课的闯关路线。
 */
class HomeActivity : TvActivity() {
    companion object {
        /** 地图拼图：每张 1536x1024，按屏幕高度铺开 */
        val PANELS = listOf("map_1", "map_2", "map_3", "map_4")
        /** 每张地图上放几个地点 */
        const val PER_PANEL = 7
        private val XS = floatArrayOf(0.10f, 0.23f, 0.36f, 0.49f, 0.62f, 0.75f, 0.88f)
        private val YS = floatArrayOf(0.60f, 0.34f, 0.64f, 0.36f, 0.62f, 0.34f, 0.60f)
        private const val STOP_DP = 104
    }

    private val learning = Learning()
    private lateinit var sub: TextView
    private lateinit var map: FrameLayout
    private lateinit var scroll: HorizontalScrollView
    private val panels = ArrayList<ImageView>()
    private lateinit var badgeBtn: LinearLayout
    private lateinit var storyBtn: LinearLayout
    private lateinit var badgeTitle: TextView
    private lateinit var badgeNote: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(K.BG) }
        scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; clipChildren = false }
        map = FrameLayout(this).apply { clipChildren = false }
        scroll.addView(map, FrameLayout.LayoutParams(WRAP, MATCH))
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        // 左上角：名字和提示
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xE6FFF6E8.toInt(), 22)
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        head.addView(text("启蒙乐园", 34f, K.INK, bold = true))
        sub = text("今天想去哪里学？", 18f, K.SUB)
        head.addView(sub)
        root.addView(head, FrameLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(40); topMargin = dp(28) })
        // 右上角：我的奖章（心愿进度也写在这里）
        badgeBtn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
            id = View.generateViewId(); isFocusable = true
            background = kidCard(22, 0xE6FFFFFF.toInt()); setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { startActivity(Intent(this@HomeActivity, BadgeActivity::class.java)) }
            setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(150).start() }
        }
        badgeTitle = text("🏅 我的奖章", 22f, K.INK, bold = true)
        badgeNote = text("", 15f, K.SUB)
        badgeBtn.addView(badgeTitle); badgeBtn.addView(badgeNote)
        // 睡前故事：奖章左边
        storyBtn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
            id = View.generateViewId(); isFocusable = true
            background = kidCard(22, 0xE6FFFFFF.toInt()); setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { startActivity(Intent(this@HomeActivity, StoryListActivity::class.java)) }
            setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(150).start() }
            addView(text("🌙 睡前故事", 20f, K.INK, bold = true))
            addView(text("${Stories.all(this@HomeActivity).size} 个故事", 14f, K.SUB))
        }
        // 十万个为什么：和睡前故事同一个播放器
        val whyBtn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL; isFocusable = true
            background = kidCard(22, 0xE6FFFFFF.toInt()); setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { startActivity(Intent(this@HomeActivity, StoryListActivity::class.java).putExtra(StoryListActivity.EXTRA_SHELF, Shelf.WHYS.name)) }
            setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(150).start() }
            addView(text("❓ 为什么", 20f, K.INK, bold = true))
            addView(text("${Stories.all(this@HomeActivity, Shelf.WHYS).size} 个问题", 14f, K.SUB))
        }
        // 思维小游戏
        val gameBtn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL; isFocusable = true
            background = kidCard(22, 0xE6FFFFFF.toInt()); setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { startActivity(Intent(this@HomeActivity, GamesActivity::class.java)) }
            setOnFocusChangeListener { v, has -> v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(150).start() }
            addView(text("🧩 小游戏", 20f, K.INK, bold = true))
            addView(text("${Games.ALL.size} 个游戏", 14f, K.SUB))
        }
        val corner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        corner.addView(storyBtn, lp(WRAP, MATCH).apply { rightMargin = dp(12) })
        corner.addView(whyBtn, lp(WRAP, MATCH).apply { rightMargin = dp(12) })
        corner.addView(gameBtn, lp(WRAP, MATCH).apply { rightMargin = dp(12) })
        corner.addView(badgeBtn, lp(WRAP, WRAP))
        root.addView(corner, FrameLayout.LayoutParams(WRAP, WRAP, android.view.Gravity.END).apply { rightMargin = dp(40); topMargin = dp(28) })
        setContentView(root)
        loadPanels()
    }

    override fun onResume() {
        super.onResume()
        learning.start()
        render()
        Learning.io.execute {
            val q = Peers.quizStatus()
            val locked = q?.locked == true
            val s = Rewards.stats(this, q?.totalCorrect ?: 0)
            Rewards.check(this, s)
            val got = Rewards.earned(this).size
            val w = Rewards.wish(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                badgeTitle.text = "🏅 我的奖章 $got / ${Rewards.BADGES.size}"
                badgeNote.text = if (w == null) "一共 ${s.stars} 颗星" else if (w.done(s.stars)) "心愿达成啦！" else "心愿：${w.text} ★${w.got(s.stars)}/${w.goal}"
            }
            runOnUiThread { if (!isFinishing) sub.text = if (locked) "学完一课，就可以继续看电视啦" else "今天想去哪里学？" }
        }
    }

    override fun onPause() { super.onPause(); learning.stop() }

    private val h get() = resources.displayMetrics.heightPixels
    private val panelW get() = (h * 1.5f).toInt()

    /** 地图图片在后台解码，好了再换上（没有图片时是柔和的渐变底色） */
    private fun loadPanels() {
        for ((i, name) in PANELS.withIndex()) {
            Learning.io.execute {
                val bmp = MapKit.loadWide(this, name, panelW)
                runOnUiThread { if (!isFinishing && bmp != null) panels.getOrNull(i)?.setImageBitmap(bmp) }
            }
        }
    }

    private fun render() {
        val courses = Learning.courses(this)
        val focusedTag = currentFocus?.tag as? String ?: getSharedPreferences("map", MODE_PRIVATE).getString("last_course", null)
        map.removeAllViews()
        val n = maxOf(1, (courses.size + PER_PANEL - 1) / PER_PANEL)
        val bgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val oldBitmaps = panels.map { it.drawable }
        panels.clear()
        for (i in 0 until n) {
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = MapKit.placeholderBg(Courses.COLORS[i % Courses.COLORS.size])
                oldBitmaps.getOrNull(i)?.let { setImageDrawable(it) }
            }
            panels += iv
            bgRow.addView(iv, lp(panelW, h))
        }
        map.addView(bgRow, FrameLayout.LayoutParams(panelW * n, h))

        val stopPx = dp(STOP_DP)
        val points = courses.indices.map { i ->
            val p = i / PER_PANEL; val j = i % PER_PANEL
            (p + XS[j]) * panelW to YS[j] * h
        }
        map.addView(TrailView(this).apply { this.points = points }, FrameLayout.LayoutParams(panelW * n, h))

        val stops = courses.mapIndexed { i, c ->
            val earned = c.lessons.sumOf { Progress.stars(this, it.id) }
            val done = c.lessons.count { Progress.stars(this, it.id) > 0 }
            MapKit.stop(this, "icon_${c.id}", c.name.take(2), c.name, "★ $done / ${c.lessons.size} 关", c.color, STOP_DP, false).apply {
                id = View.generateViewId()
                tag = c.id
                contentDescription = "${c.name}，已得 $earned 颗星"
                setOnClickListener {
                    getSharedPreferences("map", MODE_PRIVATE).edit().putString("last_course", c.id).apply()
                    startActivity(Intent(this@HomeActivity, CourseMapActivity::class.java).putExtra(CourseMapActivity.EXTRA_COURSE, c.id))
                }
            }
        }
        stops.forEachIndexed { i, v ->
            val (x, y) = points[i]
            map.addView(v, FrameLayout.LayoutParams(dp(200), WRAP).apply {
                leftMargin = (x - dp(100)).toInt(); topMargin = (y - stopPx / 2f).toInt()
            })
            // 遥控器：左右键沿小路走；上下键不乱跳
            v.nextFocusRightId = stops.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusLeftId = stops.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusUpId = badgeBtn.id; v.nextFocusDownId = v.id
        }
        val focusStop = stops.firstOrNull { it.tag == focusedTag } ?: stops.firstOrNull()
        // 从奖章按钮按下键回到地图
        focusStop?.let { badgeBtn.nextFocusDownId = it.id; storyBtn.nextFocusDownId = it.id; storyBtn.nextFocusLeftId = it.id }
        focusStop?.requestFocus()
    }
}
