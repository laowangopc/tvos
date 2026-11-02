package com.tvos.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tvos.core.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 桌面主界面：时钟 + 小组件 + 按分组排列的应用。
 * 孩子模式只显示家长允许的应用；家长模式显示全部，并可以长按（或按菜单键）管理应用。
 */
class HomeActivity : TvActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var wallView: ImageView
    private lateinit var scrim: View
    private lateinit var scroll: ScrollView
    private lateinit var header: LinearLayout
    private lateinit var groupsBox: LinearLayout
    private var clock: TextView? = null
    private var date: TextView? = null
    private var greet: TextView? = null
    private var studyBig: TextView? = null
    private var studySub: TextView? = null

    private var apps: List<AppEntry> = emptyList()
    private var appsDirty = true
    private var resumed = false
    private var shownParent: Boolean? = null
    private var quiz: QuizStatus? = null
    private var lastQuizOpen = 0L
    private var ticks = 0
    private var wallKey = ""

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
    private val dateFmt = SimpleDateFormat("M月d日  EEEE", Locale.CHINA)

    private val familyListener: () -> Unit = { if (resumed) render() }

    private val pkgReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            appsDirty = true
            if (resumed) {
                reloadApps(); render()
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            updateClock()
            if (shownParent != Family.isParentMode()) render() // 家长模式到期自动回到孩子模式
            if (ticks++ % 2 == 0) pollQuiz()
            handler.postDelayed(this, 1000)
        }
    }

    // ------------------------------------------------------------ 生命周期

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Layout.init(this)
        setContentView(buildShell())
        registerReceiver(pkgReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
        Family.addListener(familyListener)
    }

    override fun onDestroy() {
        Family.removeListener(familyListener)
        try {
            unregisterReceiver(pkgReceiver)
        } catch (_: Exception) {
        }
        io.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (appsDirty) reloadApps()
        applyWallpaper()
        render()
        handler.removeCallbacks(tick)
        handler.post(tick)
        refreshOnline()
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // 在桌面上又按了主页键：回到顶部第一个应用
        scroll.smoothScrollTo(0, 0)
        firstTile()?.requestFocus()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        scroll.smoothScrollTo(0, 0)
        firstTile()?.requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            val pkg = (currentFocus?.tag as? String)?.removePrefix("app:")
            val e = apps.firstOrNull { it.pkg == pkg }
            if (e != null) appMenu(e) else openSettings()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun reloadApps() {
        apps = Apps.launchable(this)
        Layout.sync(apps)
        appsDirty = false
    }

    // ------------------------------------------------------------ 外框

    private fun buildShell(): View {
        val root = FrameLayout(this)
        wallView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(wallView, FrameLayout.LayoutParams(MATCH, MATCH))
        scrim = View(this)
        root.addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))

        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipChildren = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(64), dp(30), dp(64), dp(48))
            clipChildren = false
            clipToPadding = false
        }
        header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        col.addView(header, lp(MATCH, WRAP))
        groupsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        col.addView(groupsBox, lp(MATCH, WRAP).apply { topMargin = dp(18) })
        scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    private fun applyWallpaper() {
        val id = Layout.wallpaper
        val key = "$id|${P.id}|${Layout.dim}|${Layout.cache("bing_day")}|${Wallpaper.customFile(this).lastModified()}"
        if (key == wallKey) return
        wallKey = key
        val d = Wallpaper.drawable(id, P)
        if (d != null) {
            wallView.scaleType = ImageView.ScaleType.FIT_XY
            wallView.setImageDrawable(d)
            scrim.background = null
        } else {
            val bmp = Wallpaper.loadImage(this, id)
            if (bmp != null) {
                wallView.scaleType = ImageView.ScaleType.CENTER_CROP
                wallView.setImageBitmap(bmp)
            } else {
                wallView.scaleType = ImageView.ScaleType.FIT_XY
                wallView.setImageDrawable(AuroraDrawable(P)) // 图片还没下载好时先用极光
            }
            // 遮罩：保证文字在任何图片上都看得清
            val base = if (P.light) 0xFFFFFF else 0x000000
            val a = (Layout.dim * 255 / 100).coerceIn(0, 230)
            scrim.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf((a shl 24) or base, ((a * 0.6).toInt() shl 24) or base, ((a + 40).coerceAtMost(240) shl 24) or base)
            )
        }
    }

    private fun refreshOnline() {
        if (Layout.showWeather && Weather.needsUpdate()) {
            io.execute { if (Weather.fetch()) handler.post { if (resumed) render() } }
        }
        if (Layout.wallpaper == "bing" && Wallpaper.bingNeedsUpdate()) {
            io.execute { if (Wallpaper.fetchBing(this)) handler.post { if (resumed) { applyWallpaper(); render() } } }
        }
    }

    // ------------------------------------------------------------ 渲染

    private fun render() {
        val focusTag = currentFocus?.tag as? String
        val parent = Family.isParentMode()
        shownParent = parent
        renderHeader(parent)
        renderGroups(parent)
        updateClock()
        updateStudy()
        val all = allFocusables(window.decorView)
        val target = all.firstOrNull { focusTag != null && it.tag == focusTag } ?: firstTile() ?: all.firstOrNull()
        target?.requestFocus()
    }

    private fun renderHeader(parent: Boolean) {
        header.removeAllViews()
        clock = null; date = null; greet = null; studyBig = null; studySub = null

        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        greet = text("", 20f, P.dim)
        left.addView(greet)
        when (Layout.clockStyle) {
            "big" -> clock = text("", 92f).apply {
                typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
                includeFontPadding = false
            }
            "small" -> clock = text("", 52f).apply {
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                includeFontPadding = false
            }
        }
        clock?.let { left.addView(it) }
        date = text("", 20f, P.dim)
        left.addView(date)
        header.addView(left, lp(0, WRAP, 1f))

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        val modeText = if (parent) {
            if (Family.isParentForever()) "家长模式" else "家长模式 · ${hm(Family.parentUntil())} 结束"
        } else "孩子模式"
        chips.addView(chip(modeText, "chip:mode") {
            if (Family.isParentMode()) {
                Family.enterKidMode(); render()
            } else Pin.verify(this, skipIfParent = false) { Family.enterParentMode(); render() }
        })
        if (parent) chips.addView(chip("桌面设置", "chip:settings") { openSettings() }, lp(WRAP, WRAP).apply { leftMargin = dp(12) })
        right.addView(chips, lp(WRAP, WRAP))

        val widgets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        if (Layout.showWeather) widgets.addView(weatherCard())
        if (Layout.showStudy && Peers.installed(this, Peers.QUIZ)) widgets.addView(studyCard())
        if (Layout.showSchedule && Layout.schedule.isNotEmpty()) widgets.addView(scheduleCard())
        if (widgets.childCount > 0) right.addView(widgets, lp(WRAP, WRAP).apply { topMargin = dp(18) })
        header.addView(right, lp(WRAP, WRAP))
    }

    private fun chip(label: String, tag: String, onClick: () -> Unit) = text(label, 16f).apply {
        this.tag = tag
        isFocusable = true
        isClickable = true
        background = focusBg(P.glass(), P.accent, 20)
        setTextColor(focusText(P.text, P.onAccent))
        setPadding(dp(18), dp(8), dp(18), dp(8))
        setOnClickListener { onClick() }
        scaleOnFocus(1.06f)
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = round(P.glass(), 18)
        setPadding(dp(20), dp(14), dp(20), dp(14))
        minimumWidth = dp(150)
        layoutParams = lp(WRAP, WRAP).apply { leftMargin = dp(14) }
    }

    private fun weatherCard(): View {
        val c = card()
        val w = Weather.cached()
        c.addView(text(Layout.city, 15f, P.dim))
        if (w == null) {
            c.addView(text("—", 30f))
            c.addView(text("天气获取中", 14f, P.dim))
        } else {
            c.addView(text("${w.temp}°", 30f).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) })
            c.addView(text("${w.text} · ${w.lo}°/${w.hi}°", 14f, P.dim))
        }
        return c
    }

    private fun studyCard(): View {
        val c = card().apply {
            tag = "w:study"
            isFocusable = true
            isClickable = true
            background = focusBg(P.glass(), P.cardFocus, 18, P.accent)
            setOnClickListener { Apps.launch(this@HomeActivity, Peers.QUIZ) }
            scaleOnFocus(1.05f)
        }
        c.addView(text("每日一练", 15f, P.dim))
        studyBig = text("", 26f)
        studySub = text("", 14f, P.dim)
        c.addView(studyBig)
        c.addView(studySub)
        return c
    }

    private fun scheduleCard(): View {
        val c = card()
        c.addView(text("今日安排", 15f, P.dim))
        val next = Layout.nextSchedule(timeFmt.format(Date()))
        if (next == null) {
            c.addView(text("都完成啦", 26f))
            c.addView(text("共 ${Layout.schedule.size} 项", 14f, P.dim))
        } else {
            c.addView(text(next.time, 26f))
            c.addView(text(next.text, 14f, P.dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(180) })
        }
        return c
    }

    private fun renderGroups(parent: Boolean) {
        groupsBox.removeAllViews()
        val kid = Family.kidApps()
        val visible = apps.filter { it.pkg !in Layout.hidden && (parent || it.pkg in kid) }.associateBy { it.pkg }
        val grid = Layout.layoutMode == "grid"
        var shown = 0
        for (g in Layout.groups) {
            val items = g.apps.mapNotNull { visible[it] }
            if (items.isEmpty()) continue
            shown++
            groupsBox.addView(text(g.name, 18f, P.dim, bold = true), lp(WRAP, WRAP).apply {
                topMargin = dp(if (shown == 1) 0 else 14); leftMargin = dp(4)
            })
            if (grid) addGrid(items, parent, kid) else addRow(items, parent, kid)
        }
        if (shown == 0) {
            groupsBox.addView(text(
                if (parent) "没有找到可以打开的应用"
                else "这里还没有应用\n家长切换到「家长模式」后，长按应用（或按菜单键）选择「允许孩子使用」",
                18f, P.dim
            ).apply { setLineSpacing(0f, 1.3f) }, lp(WRAP, WRAP).apply { topMargin = dp(20) })
        }
        if (Layout.wallpaper == "bing") {
            Layout.cache("bing_title")?.takeIf { it.isNotEmpty() }?.let {
                groupsBox.addView(text(it, 12f, P.dim).apply { gravity = Gravity.END }, lp(MATCH, WRAP).apply { topMargin = dp(24) })
            }
        }
    }

    private fun addRow(items: List<AppEntry>, parent: Boolean, kid: Set<String>) {
        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            setPadding(dp(12), dp(14), dp(12), dp(10))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        for (e in items) row.addView(tile(e, dp(200), parent, kid), lp(WRAP, WRAP).apply { rightMargin = dp(24) })
        hs.addView(row)
        groupsBox.addView(hs, lp(MATCH, WRAP).apply { leftMargin = -dp(12); rightMargin = -dp(12) })
    }

    private fun addGrid(items: List<AppEntry>, parent: Boolean, kid: Set<String>) {
        val cols = 5
        val gap = dp(22)
        val avail = resources.displayMetrics.widthPixels - dp(128)
        val w = (avail - gap * (cols - 1)) / cols
        items.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false // 获得焦点放大时不被裁掉
                setPadding(0, dp(12), 0, dp(4))
            }
            chunk.forEachIndexed { i, e ->
                row.addView(tile(e, w, parent, kid), lp(WRAP, WRAP).apply { if (i > 0) leftMargin = gap })
            }
            groupsBox.addView(row, lp(MATCH, WRAP))
        }
    }

    private fun tile(e: AppEntry, w: Int, parent: Boolean, kid: Set<String>): View {
        val h = w * 9 / 16
        val t = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isClickable = true
            tag = "app:${e.pkg}"
            setOnClickListener { open(e) }
            setOnLongClickListener { appMenu(e); true }
            scaleOnFocus(1.08f)
        }
        val card = FrameLayout(this).apply {
            isDuplicateParentStateEnabled = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), round(P.cardFocus, 14, P.accent, 3))
                addState(intArrayOf(), round(P.glass(), 14))
            }
            val p = dp(3)
            setPadding(p, p, p, p)
        }
        when {
            e.banner != null -> card.addView(ImageView(this).apply {
                setImageDrawable(e.banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dpf(11f))
                }
                clipToOutline = true
            }, FrameLayout.LayoutParams(MATCH, MATCH))
            e.icon != null -> card.addView(ImageView(this).apply {
                setImageDrawable(e.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, FrameLayout.LayoutParams(h * 6 / 10, h * 6 / 10, Gravity.CENTER))
            else -> card.addView(text(Layout.label(e).take(1), 40f, P.accent, bold = true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH, MATCH))
        }
        // 角标：家长模式下标出"新装的"和"孩子不可用"
        if (parent) {
            val badge = when {
                Layout.isNew(e.pkg) && e.pkg !in kid -> "新"
                e.pkg !in kid -> "仅家长"
                else -> null
            }
            if (badge != null) card.addView(text(badge, 12f, P.onAccent).apply {
                background = round(if (badge == "新") P.accent else P.dim, 8)
                setPadding(dp(8), dp(2), dp(8), dp(2))
            }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(6), dp(6), 0) })
        }
        t.addView(card, lp(w, h))
        t.addView(text(Layout.label(e), 17f).apply {
            isDuplicateParentStateEnabled = true
            setTextColor(focusText(P.dim, P.text))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }, lp(w, WRAP))
        return t
    }

    private fun updateClock() {
        val now = Date()
        clock?.text = timeFmt.format(now)
        date?.text = dateFmt.format(now)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        greet?.text = when {
            h < 5 -> "夜深了，早点休息"
            h < 11 -> "早上好"
            h < 13 -> "中午好"
            h < 18 -> "下午好"
            else -> "晚上好"
        }
    }

    // ------------------------------------------------------------ 答题联动

    private fun pollQuiz() {
        if (!Peers.installed(this, Peers.QUIZ)) {
            quiz = null; return
        }
        io.execute {
            val s = Peers.quizStatus()
            handler.post {
                quiz = s
                updateStudy()
                // 孩子模式下时间到了：直接把答题界面叫出来
                val now = SystemClock.elapsedRealtime()
                if (resumed && s?.locked == true && !Family.isParentMode() && now - lastQuizOpen > 4000) {
                    lastQuizOpen = now
                    Peers.openQuiz(this)
                }
            }
        }
    }

    private fun updateStudy() {
        val big = studyBig ?: return
        val s = quiz
        val now = System.currentTimeMillis()
        big.text = when {
            s == null -> "去练习"
            !s.enabled -> "已关闭"
            Family.isParentMode() -> "家长模式"
            s.paused -> "已暂停"
            s.locked || s.freeUntil <= now -> "该答题啦"
            else -> "还剩 ${(s.freeUntil - now + 59_999) / 60_000} 分钟"
        }
        studySub?.text = if (s == null) "" else "今天答对 ${s.todayCorrect} 题"
    }

    // ------------------------------------------------------------ 操作

    private fun open(e: AppEntry) {
        if (!Family.isParentMode() && quiz?.locked == true) {
            Peers.openQuiz(this); return
        }
        Apps.launch(this, e.pkg)
    }

    private fun openSettings() {
        Pin.verify(this) {
            Family.enterParentMode() // 家长在操作电视，期间不出题
            startActivity(Intent(this, LauncherSettingsActivity::class.java))
        }
    }

    private fun appMenu(e: AppEntry) {
        if (!Family.isParentMode()) {
            Pin.verify(this, skipIfParent = false) {
                Family.enterParentMode(); render(); appMenu(e)
            }
            return
        }
        val kidOk = e.pkg in Family.kidApps()
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "打开" to { Apps.launch(this, e.pkg) },
            (if (kidOk) "不让孩子使用" else "允许孩子使用") to { Family.setKidApp(e.pkg, !kidOk); render() },
            "移到分组…" to { chooseGroup(e) },
            "往前移" to { Layout.shift(e.pkg, -1); render() },
            "往后移" to { Layout.shift(e.pkg, 1); render() },
            "重命名" to {
                Ui.input(this, "重命名", Layout.label(e), "留空恢复原名") { Layout.rename(e.pkg, it); render() }
            },
            "从桌面隐藏" to {
                Layout.setHidden(e.pkg, true); render()
                android.widget.Toast.makeText(this, "可在 桌面设置 → 隐藏的应用 中恢复", android.widget.Toast.LENGTH_LONG).show()
            },
            "应用信息" to { Apps.openDetails(this, e.pkg) },
            "卸载" to { uninstall(e.pkg) },
        )
        Ui.choose(this, Layout.label(e), actions.map { it.first }) { actions[it].second() }
    }

    private fun chooseGroup(e: AppEntry) {
        val gs = Layout.groups
        Ui.choose(this, "移到分组", gs.map { if (it.apps.contains(e.pkg)) "${it.name}（当前）" else it.name }) {
            Layout.moveToGroup(e.pkg, gs[it].id); render()
        }
    }

    private fun uninstall(pkg: String) {
        // 优先交给电视管家处理（支持免确认卸载、防误删桌面等）
        if (Peers.installed(this, Peers.MANAGER) && Peers.openManager(this, uninstall = pkg)) return
        try {
            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
        } catch (_: Exception) {
            Apps.openDetails(this, pkg)
        }
    }

    // ------------------------------------------------------------ 焦点工具

    private fun firstTile(): View? = allFocusables(groupsBox).firstOrNull()

    private fun allFocusables(v: View): List<View> {
        val out = ArrayList<View>()
        fun walk(x: View) {
            if (x.isFocusable && x.visibility == View.VISIBLE && x.tag is String) out += x
            if (x is ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i))
        }
        walk(v)
        return out
    }
}
