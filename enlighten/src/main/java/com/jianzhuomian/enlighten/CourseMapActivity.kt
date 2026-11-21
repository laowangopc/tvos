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
import kotlin.math.sin

/**
 * 一门课的闯关路线：弯弯的小路上，每课一关（插图 + 星星），每 3 关一个复习宝箱。
 * 第一次进来时在后台下载这门课的图片和声音。
 */
class CourseMapActivity : TvActivity() {
    companion object {
        const val EXTRA_COURSE = "course"
        private const val STOP_DP = 112
        private const val SPACING_DP = 170
    }

    private val learning = Learning()
    private lateinit var course: Course
    private lateinit var content: FrameLayout
    private lateinit var bg: ImageView
    private lateinit var note: TextView
    private var lastOpened = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        course = Learning.courses(this).firstOrNull { it.id == intent.getStringExtra(EXTRA_COURSE) } ?: run { finish(); return }
        val root = FrameLayout(this).apply { setBackgroundColor(K.BG) }
        bg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = MapKit.placeholderBg(course.color) }
        root.addView(bg, FrameLayout.LayoutParams(MATCH, MATCH))
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipChildren = false }
        content = FrameLayout(this).apply { clipChildren = false }
        scroll.addView(content, FrameLayout.LayoutParams(WRAP, MATCH))
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xE6FFF6E8.toInt(), 22)
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        head.addView(text(course.name, 30f, K.INK, bold = true))
        note = text(course.desc, 17f, K.SUB)
        head.addView(note)
        root.addView(head, FrameLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(40); topMargin = dp(28) })
        setContentView(root)
        loadBackground()
        prepare()
    }

    override fun onResume() {
        super.onResume()
        learning.start()
        render()
    }

    override fun onPause() { super.onPause(); learning.stop() }

    private fun loadBackground() = Learning.io.execute {
        val bmp = MapKit.loadWide(this, "bg_${course.id}", resources.displayMetrics.widthPixels)
        runOnUiThread { if (!isFinishing && bmp != null) bg.setImageBitmap(bmp) }
    }

    /** 这门课的图片和声音还没下载：在后台下载，好了刷新地图（关卡插图换上正式的） */
    private fun prepare() {
        if (ContentStore.ready(this, course.id)) { showStars(); return }
        note.text = "正在准备这门课的图片和声音…"
        Learning.io.execute {
            val ok = ContentStore.ensure(this, course.id) { done, total ->
                runOnUiThread { if (!isFinishing && total > 0) note.text = "正在准备图片和声音 ${done * 100 / total}%" }
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (ok) { loadBackground(); render() } else note.text = "图片和声音还没下载完，也可以先上课"
                showStars()
            }
        }
    }

    private fun showStars() {
        val earned = course.lessons.sumOf { Progress.stars(this, it.id) }
        note.text = "已得 $earned / ${course.lessons.size * 3} 颗星"
    }

    private fun render() {
        content.removeAllViews()
        val h = resources.displayMetrics.heightPixels
        val start = dp(140); val spacing = dp(SPACING_DP)
        val width = start * 2 + spacing * (course.lessons.size - 1)
        val points = course.lessons.indices.map { i ->
            (start + i * spacing).toFloat() to (h * 0.56f + h * 0.17f * sin(i * 0.95).toFloat())
        }
        content.addView(TrailView(this).apply { this.points = points }, FrameLayout.LayoutParams(width, h))
        val pro = Pro.on(this)
        var plain = 0
        val stops = course.lessons.mapIndexed { i, l ->
            if (!l.review) plain++
            val locked = !pro && i >= Courses.FREE_LESSONS
            val stars = Progress.stars(this, l.id)
            val name = if (l.review) l.title else if (course.id.startsWith(Courses.HANZI) || course.id == Courses.MATH) "第 $plain 关" else l.title
            val noteText = if (locked) Pro.BADGE else MapKit.stars(stars)
            MapKit.stop(this, l.cover, if (l.review) "★" else plain.toString(), name, noteText, course.color,
                if (l.review) STOP_DP + 8 else STOP_DP, locked).apply {
                id = View.generateViewId()
                tag = l.id
                setOnClickListener { open(i, locked) }
            }
        }
        stops.forEachIndexed { i, v ->
            val (x, y) = points[i]
            content.addView(v, FrameLayout.LayoutParams(dp(220), FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = (x - dp(110)).toInt(); topMargin = (y - dp(STOP_DP) / 2f).toInt()
            })
            v.nextFocusRightId = stops.getOrNull(i + 1)?.id ?: v.id
            v.nextFocusLeftId = stops.getOrNull(i - 1)?.id ?: v.id
            v.nextFocusUpId = v.id; v.nextFocusDownId = v.id
        }
        // 默认停在：刚学完那关的下一关；第一次来就是第一个还没得星的关
        val target = if (lastOpened >= 0) minOf(lastOpened + 1, stops.size - 1)
        else course.lessons.indexOfFirst { Progress.stars(this, it.id) == 0 }.takeIf { it >= 0 } ?: 0
        stops.getOrNull(target)?.requestFocus()
    }

    private fun open(i: Int, locked: Boolean) {
        if (locked) {
            Pro.ask(this, "完整课程", "每门课的第 1 关免费。开通后可以学全部 ${Learning.courses(this).sumOf { it.lessons.size }} 关，以后上新的课也都能学。")
            return
        }
        lastOpened = i
        startActivity(Intent(this, LessonActivity::class.java)
            .putExtra(LessonActivity.EXTRA_COURSE, course.id).putExtra(LessonActivity.EXTRA_LESSON, i))
    }
}
