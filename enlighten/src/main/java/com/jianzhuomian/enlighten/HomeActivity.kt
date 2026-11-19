package com.jianzhuomian.enlighten

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jianzhuomian.core.*

/** 首页：每门课一行，一行里是一课一张卡片 */
class HomeActivity : TvActivity() {
    private val learning = Learning()
    private lateinit var sub: TextView
    private lateinit var list: LinearLayout
    private var lastFocus: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(K.BG) }
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(72), dp(44), dp(72), dp(44))
        }
        col.addView(text("启蒙乐园", 44f, K.INK, bold = true))
        sub = text("今天想学什么？", 22f, K.SUB).apply { setPadding(0, dp(6), 0, dp(18)) }
        col.addView(sub)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        scroll.addView(col)
        root.addView(scroll)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        learning.start()
        render()
        // 现在是不是该答题的时候：是的话提示学一课就能看电视
        Learning.io.execute {
            val locked = Peers.quizStatus()?.locked == true
            runOnUiThread {
                if (!isFinishing) sub.text = if (locked) "学完一课，就可以继续看电视啦" else "今天想学什么？"
            }
        }
    }

    override fun onPause() {
        super.onPause()
        learning.stop()
        lastFocus = currentFocus?.tag as? String
    }

    private fun render() {
        list.removeAllViews()
        val pro = Pro.on(this)
        var first: View? = null
        for (course in Learning.courses(this)) {
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(18), 0, dp(10))
                addView(View(context).apply { background = round(course.color, 8) }, lp(dp(16), dp(16)).apply { rightMargin = dp(12) })
                addView(text(course.name, 28f, K.INK, bold = true))
                addView(text("  " + course.desc, 18f, K.SUB))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(12), dp(8), dp(16)) }
            course.lessons.forEachIndexed { i, l ->
                val locked = !pro && i >= Courses.FREE_LESSONS
                val card = lessonCard(course, i, l, locked)
                if (first == null) first = card
                row.addView(card, lp(dp(230), dp(190)).apply { rightMargin = dp(24) })
            }
            list.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; clipToPadding = false; clipChildren = false
                addView(row)
            })
        }
        val want = lastFocus?.let { list.findViewWithTag<View>(it) } ?: first
        want?.requestFocus()
    }

    private fun lessonCard(course: Course, i: Int, l: Lesson, locked: Boolean): View {
        val stars = Progress.stars(this, l.id)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true
            tag = l.id
            background = kidCard()
            setPadding(dp(14), dp(14), dp(14), dp(14))
            scaleOnFocus(1.08f)
        }
        card.addView(text(l.title, 18f, if (locked) K.LOCK else course.color, bold = true))
        card.addView(text(l.sub, if (l.sub.length <= 10) 28f else 18f, if (locked) K.LOCK else K.INK, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)); typeface = Typeface.DEFAULT_BOLD
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        card.addView(text(if (locked) Pro.BADGE else "★".repeat(stars) + "☆".repeat(3 - stars), 22f, if (locked) K.LOCK else K.STAR))
        card.setOnClickListener {
            if (locked) {
                Pro.ask(this, "完整课程", "每门课的第 1 课免费。开通后可以学全部 ${Learning.courses(this).sumOf { it.lessons.size }} 课：识字、数学启蒙、英语启蒙、认识世界，以后上新的课也都能学。")
            } else {
                startActivity(Intent(this, LessonActivity::class.java)
                    .putExtra(LessonActivity.EXTRA_COURSE, course.id).putExtra(LessonActivity.EXTRA_LESSON, i))
            }
        }
        return card
    }
}
