package com.tvos.quizlauncher

import android.app.Activity
import android.content.Intent
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 纯净桌面：时钟 + 状态 + 家长挑选过的应用，没有广告、没有推荐位。 */
class HomeActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var greet: TextView
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var appRow: LinearLayout
    private lateinit var scroller: HorizontalScrollView
    private var lastQuizOpen = 0L
    private var focusedOnce = false

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
    private val dateFmt = SimpleDateFormat("M月d日  EEEE", Locale.CHINA)

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            if (Prefs.isLocked()) openQuiz()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        GuardService.start(this)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        loadApps()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // 已经在桌面又按了主页键：回到第一个应用
        scroller.smoothScrollTo(0, 0)
        appRow.getChildAt(if (appRow.childCount > 1) 1 else 0)?.requestFocus()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 桌面上按返回键什么也不做
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            openSettings(); return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun openQuiz(practice: Boolean = false) {
        if (!practice && QuizActivity.visible) return
        val now = SystemClock.elapsedRealtime()
        if (!practice && now - lastQuizOpen < 3000) return
        lastQuizOpen = now
        startActivity(Intent(this, QuizActivity::class.java).putExtra(QuizActivity.EXTRA_PRACTICE, practice))
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    // ------------------------------------------------------------ UI

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { background = bgGradient() }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(64), dp(44), dp(64), dp(36))
            // 应用卡片获得焦点时会放大，不能被父布局裁掉
            clipToPadding = false
            clipChildren = false
        }
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        greet = text("", 22f, C.TEXT_DIM)
        clock = text("", 96f).apply {
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            includeFontPadding = false
        }
        date = text("", 22f, C.TEXT_DIM)
        left.addView(greet)
        left.addView(clock)
        left.addView(date)
        top.addView(left, lp(0, WRAP, 1f))

        val status = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            background = round(C.CARD, 18)
            setPadding(dp(28), dp(18), dp(28), dp(18))
        }
        statusTitle = text("", 22f, C.ACCENT, bold = true)
        statusSub = text("", 16f, C.TEXT_DIM).apply { setPadding(0, dp(4), 0, 0) }
        status.addView(statusTitle)
        status.addView(statusSub)
        top.addView(status, lp(WRAP, WRAP).apply { topMargin = dp(16) })
        col.addView(top, lp(MATCH, WRAP))

        col.addView(View(this), lp(MATCH, 0, 1f))
        col.addView(text("我的应用", 18f, C.TEXT_DIM), lp(WRAP, WRAP).apply { leftMargin = dp(4) })

        scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            setPadding(dp(12), dp(16), dp(12), dp(16))
        }
        appRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        scroller.addView(appRow)
        col.addView(scroller, lp(MATCH, WRAP).apply { leftMargin = -dp(12); rightMargin = -dp(12) })
        return root
    }

    private fun tile(label: String, banner: Drawable?, icon: Drawable?, glyph: String?, onClick: () -> Unit): View {
        val w = dp(208)
        val h = dp(117)
        val t = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
            scaleOnFocus(1.08f)
        }
        val card = FrameLayout(this).apply {
            isDuplicateParentStateEnabled = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), round(C.CARD_ROW_FOCUS, 16, C.ACCENT, 3))
                addState(intArrayOf(), round(C.CARD, 16))
            }
            val p = dp(4)
            setPadding(p, p, p, p)
        }
        when {
            banner != null -> card.addView(ImageView(this).apply {
                setImageDrawable(banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dpf(12f))
                }
                clipToOutline = true
            }, FrameLayout.LayoutParams(MATCH, MATCH))
            icon != null -> card.addView(ImageView(this).apply {
                setImageDrawable(icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, FrameLayout.LayoutParams(dp(68), dp(68), Gravity.CENTER))
            else -> card.addView(text(glyph ?: "", 46f, C.ACCENT, bold = true).apply {
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        t.addView(card, lp(w, h))
        t.addView(text(label, 18f).apply {
            isDuplicateParentStateEnabled = true
            setTextColor(focusText(C.TEXT_DIM, C.TEXT))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }, lp(w, WRAP))
        t.layoutParams = lp(WRAP, WRAP).apply { rightMargin = dp(28) }
        return t
    }

    private fun loadApps() {
        val focusedPkg = (currentFocus?.tag as? String)
        appRow.removeAllViews()
        appRow.addView(tile("练一练", null, null, "练") { openQuiz(practice = true) }.apply { tag = "@practice" })

        val wl = Prefs.whitelist
        val apps = AppList.query(this).filter { it.pkg in wl }
        for (a in apps) {
            appRow.addView(tile(a.label, a.banner, a.icon, a.label.take(1)) {
                if (Prefs.isLocked()) openQuiz() else AppList.launch(this, a.pkg)
            }.apply { tag = a.pkg })
        }
        if (apps.isEmpty()) {
            appRow.addView(text("还没有添加应用\n请家长进入「家长设置」挑选要显示的应用", 18f, C.TEXT_DIM).apply {
                gravity = Gravity.CENTER_VERTICAL
                setLineSpacing(0f, 1.3f)
            }, lp(WRAP, dp(117)).apply { rightMargin = dp(28) })
        }
        appRow.addView(tile("家长设置", null, null, "设") { openSettings() }.apply { tag = "@settings" })

        val target = (0 until appRow.childCount).map { appRow.getChildAt(it) }
            .firstOrNull { focusedPkg != null && it.tag == focusedPkg }
        when {
            target != null -> target.requestFocus()
            !focusedOnce || currentFocus == null ->
                appRow.getChildAt(if (apps.isNotEmpty()) 1 else 0)?.requestFocus()
        }
        focusedOnce = true
    }

    private fun refresh() {
        val now = System.currentTimeMillis()
        val d = Date(now)
        clock.text = timeFmt.format(d)
        date.text = dateFmt.format(d)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        greet.text = when {
            h < 5 -> "夜深了，早点休息"
            h < 11 -> "早上好"
            h < 13 -> "中午好"
            h < 18 -> "下午好"
            else -> "晚上好"
        }
        when {
            !Prefs.enabled -> {
                statusTitle.text = "定时答题已关闭"
                statusSub.text = "可在家长设置中开启"
            }
            Prefs.isPaused(now) -> {
                statusTitle.text = "家长已暂停出题"
                statusSub.text = "${timeFmt.format(Date(Prefs.pauseUntil))} 恢复"
            }
            Prefs.isLocked(now) -> {
                statusTitle.text = "该答题啦"
                statusSub.text = "答对 ${Prefs.questionsPerUnlock} 道题就能继续"
            }
            else -> {
                val left = Prefs.unlockedUntil - now
                statusTitle.text = if (left < 60_000) "还可以看 ${left / 1000} 秒"
                else "还可以看 ${(left + 59_999) / 60_000} 分钟"
                statusSub.text = "时间到了要答 ${Prefs.questionsPerUnlock} 道题哦"
            }
        }
    }
}
