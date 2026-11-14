package com.jianzhuomian.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.AttributeSet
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
import android.widget.Toast
import com.jianzhuomian.core.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 桌面主界面（沉浸式）：
 * - 右上角是当前焦点应用的大图，整屏背景染上它的主色，切换时交叉淡化
 * - 左上是时钟和当前应用的名字、分组、权限
 * - 下方是按分组排列的应用行；焦点所在的行固定在同一位置，其他行变暗
 * 孩子模式只显示家长允许的应用；家长模式显示全部，长按 OK（或菜单键）管理应用。
 */
class HomeActivity : TvActivity() {

    companion object {
        /** 这次开机以来是否已经自动弹过设置向导 */
        private var setupShown = false
    }


    /** 关掉 ScrollView 自带的"把焦点滚进视野"，改为由我们把焦点行固定在锚点位置 */
    class AnchorScroll @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : ScrollView(c, a) {
        override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect?) = 0
    }

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var backdrop: FrameLayout
    private lateinit var shelf: FrameLayout
    private lateinit var shelfShadow: ShadowView
    private lateinit var spot: SpotlightView
    private var frostAnim: android.animation.ValueAnimator? = null
    private var floatAnim: android.animation.ValueAnimator? = null
    private var kenBurns: android.animation.ValueAnimator? = null
    private lateinit var wallView: ImageView
    private lateinit var flowView: FlowView
    private lateinit var scrim: View
    private val ambient = arrayOfNulls<ImageView>(2)
    private val heroArt = arrayOfNulls<ImageView>(2)
    private var front = 0
    private lateinit var topBar: LinearLayout
    private lateinit var hero: LinearLayout
    private lateinit var heroGreet: TextView
    private var heroClock: TextView? = null      // 小时
    private var heroClockMin: TextView? = null   // 分钟（中间的冒号随呼吸明灭）
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: LinearLayout
    private lateinit var heroHint: TextView
    private lateinit var rowsScroll: AnchorScroll
    private lateinit var rowsBox: LinearLayout
    private lateinit var caption: TextView
    private var timePill: TextView? = null
    private var studyRing: RingView? = null
    private var studyText: TextView? = null

    private var apps: List<AppEntry> = emptyList()
    private var appsDirty = true
    private var resumed = false
    private var firstShow = true
    private var pinAsked = false
    private var shownParent: Boolean? = null
    private var quiz: QuizStatus? = null
    private var lastQuizOpen = 0L
    private var ticks = 0
    private var wallKey = ""
    private var heroPkg: String? = null
    private var pendingHero: AppEntry? = null
    private val rows = ArrayList<View>()

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
    private val dateFmt = SimpleDateFormat("M月d日 EEEE", Locale.CHINA)

    private val familyListener: () -> Unit = { if (resumed) render() }
    private val heroRunnable = Runnable { pendingHero?.let { showHero(it) } }

    private val pkgReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            appsDirty = true
            Art.clearCache()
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
        if (firstShow) {
            firstShow = false
            Motion.enter(topBar, 0, -12f)
            Motion.enter(hero, 80, 0f, -24f)
            rows.forEachIndexed { i, r -> Motion.enter(r, 160L + i * 70L, 36f) }
        }
        handler.removeCallbacks(tick)
        handler.post(tick)
        kenBurns?.resume()
        refreshOnline()
        if (!Layout.setupDone && !setupShown) {
            // 第一次打开：进设置向导。每次开机只自动弹一次，家长按返回可以以后再设置
            setupShown = true
            startActivity(Intent(this, SetupActivity::class.java))
        } else if (Layout.setupDone) askPinOnce()
    }

    /**
     * 首次使用：还没有家长密码时，先请家长设一个。
     * 否则装好后直接把遥控器交给孩子，孩子第一次点到需要密码的地方，就能自己设一个密码。
     */
    private fun askPinOnce() {
        if (pinAsked) return
        pinAsked = true
        io.execute {
            if (Family.pin == null) Family.pull() // 可能已经在答题或管家里设置过
            val missing = Family.pin == null
            handler.post {
                if (!missing || !resumed || isFinishing) return@post
                Ui.confirm(this, "欢迎使用简桌面",
                    "请家长先设置一个 4 位密码。\n\n进入家长模式、修改设置、卸载应用都需要它；桌面、每日一练、电视管家共用同一个密码。",
                    "现在设置") {
                    Pin.create(this) {
                        Family.enterParentMode(); render()
                        // 带联网功能的版本：顺便征求隐私政策和用户协议的同意（不同意也能用本机功能）
                        if (Remote.configured || License.enabled || Update.configured) Legal.ensure(this) {}
                    }
                }
            }
        }
    }

    override fun onPause() {
        resumed = false
        floatAnim?.cancel()
        kenBurns?.pause()
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        firstTile()?.requestFocus() // 在桌面上又按了主页键：回到第一个应用
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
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
        val sw = resources.displayMetrics.widthPixels

        // 背景层（毛玻璃的取样源）：壁纸 + 遮罩 + 氛围色 + 焦点应用大图 + 暗角
        backdrop = FrameLayout(this)
        root.addView(backdrop, FrameLayout.LayoutParams(MATCH, MATCH))
        wallView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        backdrop.addView(wallView, FrameLayout.LayoutParams(MATCH, MATCH))
        scrim = View(this)
        backdrop.addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))
        // 流光：缓慢流动的同色系渐变，颜色随焦点应用平滑过渡
        flowView = FlowView(this)
        backdrop.addView(flowView, FrameLayout.LayoutParams(MATCH, MATCH))
        for (i in 0..1) {
            ambient[i] = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; alpha = 0f }
            backdrop.addView(ambient[i], FrameLayout.LayoutParams(MATCH, MATCH))
        }
        val artW = (sw * 0.72f).toInt() // 大图延伸到托盘下方，透过毛玻璃形成柔和光斑
        for (i in 0..1) {
            heroArt[i] = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; alpha = 0f }
            backdrop.addView(heroArt[i], FrameLayout.LayoutParams(artW, artW * 9 / 16, Gravity.TOP or Gravity.END))
        }
        backdrop.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Art.withAlpha(P.bg2, 0x78), Art.withAlpha(P.bg2, 0x18), 0))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        backdrop.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0, 0, Art.withAlpha(P.bg2, 0x20), Art.withAlpha(P.bg2, 0x60)))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        // 大图极慢地推近、拉远（约 22 秒往返），像在呼吸
        kenBurns = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 11_000
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener {
                val v = it.animatedValue as Float
                for (iv in heroArt) iv?.apply {
                    pivotX = width.toFloat(); pivotY = 0f
                    scaleX = 1f + 0.05f * v; scaleY = 1f + 0.05f * v
                    translationX = -dpf(12f) * v
                }
            }
            start()
        }
        installFrost(backdrop)
        flowView.onFrame = { if (flowView.visibility == View.VISIBLE) frost?.captureThrottled() }

        // 毛玻璃托盘：承载应用行，背后的大图和氛围色透过来变成柔和的光斑
        shelf = FrameLayout(this).apply { clipChildren = true }
        shelfShadow = ShadowView(this, 30f, 30f, 0f, Art.withAlpha(0xFF000000.toInt(), if (P.light) 0x30 else 0x90))
        root.addView(shelfShadow, FrameLayout.LayoutParams(MATCH, MATCH))
        val glassView = View(this)
        glassView.background = glassView.frostBg(30, P.glass(if (P.light) 0x70 else 0x48))
        shelf.addView(glassView, FrameLayout.LayoutParams(MATCH, MATCH))
        // 聚光：焦点卡片背后的一团光，像玻璃被它照亮
        spot = SpotlightView(this)
        shelf.addView(spot, FrameLayout.LayoutParams(MATCH, MATCH))
        rowsScroll = AnchorScroll(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        rowsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        rowsScroll.addView(rowsBox, FrameLayout.LayoutParams(MATCH, WRAP))
        shelf.addView(rowsScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(shelf, FrameLayout.LayoutParams(MATCH, MATCH))

        hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(hero, FrameLayout.LayoutParams((sw * 0.55f).toInt(), WRAP).apply {
            leftMargin = dp(64); topMargin = dp(80)
        })
        topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        root.addView(topBar, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            leftMargin = dp(56); rightMargin = dp(56); topMargin = dp(26)
        })
        caption = text("", 11f, P.dim).apply { alpha = 0.7f }
        root.addView(caption, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(24); bottomMargin = dp(12)
        })
        return root
    }

    /** 托盘的位置随时钟样式变化 */
    private fun placeShelf() {
        val top = dp(if (Layout.clockStyle == "big") 304 else 250)
        shelf.layoutParams = (shelf.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = top; leftMargin = dp(30); rightMargin = dp(30); bottomMargin = -dp(60)
        }
        shelfShadow.layoutParams = (shelfShadow.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = top - dp(30); leftMargin = 0; rightMargin = 0; bottomMargin = -dp(60)
        }
    }

    /** 背景在变化（大图交叉淡化）时，让毛玻璃逐帧跟着更新 */
    private fun refreshFrost(ms: Long = 600) {
        frostAnim?.cancel()
        frostAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            addUpdateListener { frost?.capture() }
            start()
        }
    }

    private fun applyWallpaper() {
        val id = Layout.wallpaper
        val key = "$id|${P.id}|${Layout.dim}|${Layout.cache("bing_day")}|${Wallpaper.customFile(this).lastModified()}"
        if (key == wallKey) return
        wallKey = key
        flowView.visibility = if (id == "flow") View.VISIBLE else View.GONE
        val d = if (id == "flow") android.graphics.drawable.ColorDrawable(P.bg2) else Wallpaper.drawable(id, P)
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
            val base = if (P.light) 0xFFFFFF else 0x000000
            val a = (Layout.dim * 255 / 100).coerceIn(0, 230)
            scrim.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf((a shl 24) or base, ((a * 0.6).toInt() shl 24) or base, ((a + 40).coerceAtMost(240) shl 24) or base))
        }
        caption.text = if (id == "bing") Layout.cache("bing_title") ?: "" else ""
        backdrop.post { frost?.capture() }
    }

    private fun refreshOnline() {
        if (Layout.showWeather && Weather.needsUpdate()) {
            io.execute { if (Weather.fetch()) handler.post { if (resumed) renderTopBar(Family.isParentMode()) } }
        }
        if (Layout.wallpaper == "bing" && Wallpaper.bingNeedsUpdate()) {
            io.execute { if (Wallpaper.fetchBing(this)) handler.post { if (resumed) applyWallpaper() } }
        }
    }

    // ------------------------------------------------------------ 渲染

    private fun render() {
        val focusTag = currentFocus?.tag as? String
        val parent = Family.isParentMode()
        shownParent = parent
        renderTopBar(parent)
        renderHeroText()
        renderRows(parent)
        updateClock()
        updateStudy()
        val target = allFocusables(window.decorView).firstOrNull { focusTag != null && it.tag == focusTag }
            ?: firstTile() ?: allFocusables(topBar).firstOrNull()
        target?.requestFocus()
        if (rows.isEmpty()) showEmptyHero(parent)
    }

    private fun pill(iconRes: Int?, label: String, tag: String? = null, onClick: (() -> Unit)? = null): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(16), dp(8))
            val tint = if (onClick != null) focusText(P.text, P.onAccent) else ColorStateList.valueOf(P.text)
            if (iconRes != null) addView(icon(iconRes, 18, tint).apply { isDuplicateParentStateEnabled = true },
                lp(dp(18), dp(18)).apply { rightMargin = dp(8) })
            addView(text(label, 15f).apply {
                isDuplicateParentStateEnabled = true
                setTextColor(tint)
            })
            if (onClick != null) {
                this.tag = tag
                isFocusable = true
                isClickable = true
                background = frostFocusBg(22)
                setOnClickListener { onClick() }
                scaleOnFocus(1.08f)
            } else background = frostBg(22)
        }

    private fun renderTopBar(parent: Boolean) {
        topBar.removeAllViews()
        timePill = null; studyRing = null; studyText = null
        val modeLabel = if (parent) {
            if (Family.isParentForever()) "家长模式" else "家长模式 · ${hm(Family.parentUntil())}"
        } else "孩子模式"
        topBar.addView(pill(if (parent) com.jianzhuomian.core.R.drawable.tv_ic_person else com.jianzhuomian.core.R.drawable.tv_ic_lock, modeLabel, "chip:mode") {
            if (Family.isParentMode()) {
                Family.enterKidMode(); render()
            } else Pin.verify(this, skipIfParent = false) { Family.enterParentMode(); render() }
        })
        topBar.addView(View(this), lp(0, 1, 1f))

        fun gap() = lp(WRAP, WRAP).apply { leftMargin = dp(10) }
        if (Layout.showSchedule) {
            Layout.nextSchedule(timeFmt.format(Date()))?.let {
                topBar.addView(pill(com.jianzhuomian.core.R.drawable.tv_ic_calendar, "${it.time}  ${it.text}"), gap())
            }
        }
        if (Layout.showStudy && Peers.installed(this, Peers.QUIZ)) {
            val p = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(16), dp(8))
                tag = "chip:study"
                isFocusable = true
                isClickable = true
                background = frostFocusBg(22)
                setOnClickListener { Apps.launch(this@HomeActivity, Peers.QUIZ) }
                scaleOnFocus(1.08f)
            }
            studyRing = RingView(this, 2.5f).apply { color = P.accent; trackColor = Art.withAlpha(P.text, 0x30) }
            p.addView(studyRing, lp(dp(18), dp(18)).apply { rightMargin = dp(8) })
            studyText = text("", 15f).apply { isDuplicateParentStateEnabled = true; setTextColor(focusText(P.text, P.onAccent)) }
            p.addView(studyText)
            topBar.addView(p, gap())
        }
        if (Layout.showWeather) {
            val w = Weather.cached()
            topBar.addView(pill(weatherIcon(w?.code), if (w == null) Layout.city else "${w.temp}°  ${w.text}"), gap())
        }
        if (Layout.clockStyle != "big") {
            timePill = text("", 22f).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
            if (Layout.clockStyle == "small") topBar.addView(timePill, gap().apply { leftMargin = dp(18) })
        }
        if (parent) topBar.addView(pill(com.jianzhuomian.core.R.drawable.tv_ic_gear, "设置", "chip:settings") { openSettings() }, gap())
    }

    private fun weatherIcon(code: Int?) = when (code) {
        null -> com.jianzhuomian.core.R.drawable.tv_ic_cloud
        0 -> com.jianzhuomian.core.R.drawable.tv_ic_sun
        1, 2 -> com.jianzhuomian.core.R.drawable.tv_ic_partly
        3 -> com.jianzhuomian.core.R.drawable.tv_ic_cloud
        45, 48 -> com.jianzhuomian.core.R.drawable.tv_ic_fog
        in 71..77, 85, 86 -> com.jianzhuomian.core.R.drawable.tv_ic_snow
        95, 96, 99 -> com.jianzhuomian.core.R.drawable.tv_ic_storm
        else -> com.jianzhuomian.core.R.drawable.tv_ic_rain
    }

    private fun renderHeroText() {
        hero.removeAllViews()
        heroGreet = text("", 17f, P.dim).apply { letterSpacing = 0.04f; depth(6f) }
        hero.addView(heroGreet)
        heroClock = null
        heroClockMin = null
        if (Layout.clockStyle == "big") {
            fun clockText(s: String) = text(s, 76f).apply {
                typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
                includeFontPadding = false
                letterSpacing = -0.02f
                luminous(22f)
            }
            val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            heroClock = clockText("")
            val colon = clockText(":").apply { setPadding(dp(2), 0, dp(2), 0) }
            heroClockMin = clockText("")
            box.addView(heroClock); box.addView(colon); box.addView(heroClockMin)
            // 冒号随全局呼吸缓缓明灭
            Breath.attach(colon) { b -> colon.alpha = 0.28f + 0.72f * b }
            hero.addView(box, lp(WRAP, WRAP).apply { topMargin = dp(2) })
        }
        heroTitle = text("", if (Layout.clockStyle == "big") 30f else 44f).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            depth(12f)
        }
        hero.addView(heroTitle, lp(WRAP, WRAP).apply { topMargin = dp(if (Layout.clockStyle == "big") 8 else 18) })
        val metaLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        heroMeta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        metaLine.addView(heroMeta)
        heroHint = text("", 13f, P.dim)
        metaLine.addView(heroHint, lp(WRAP, WRAP).apply { leftMargin = dp(14) })
        hero.addView(metaLine, lp(WRAP, WRAP).apply { topMargin = dp(10) })
        heroPkg = null
    }

    private fun metaChip(s: String, strong: Boolean = false) = text(s, 13f, if (strong) P.onAccent else P.text).apply {
        background = if (strong) round(P.accent, 10) else round(Art.withAlpha(P.text, 0x1E), 10)
        setPadding(dp(10), dp(3), dp(10), dp(3))
    }

    private fun showHero(e: AppEntry) {
        if (heroPkg == e.pkg) return
        heroPkg = e.pkg
        val parent = Family.isParentMode()
        heroTitle.text = Layout.label(e)
        heroMeta.removeAllViews()
        Layout.groupOf(e.pkg)?.let { heroMeta.addView(metaChip(it.name)) }
        val kid = e.pkg in Family.kidApps()
        if (parent) heroMeta.addView(metaChip(if (kid) "孩子可用" else "仅家长"), lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        if (parent && Layout.isNew(e.pkg)) heroMeta.addView(metaChip("新安装", true), lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        heroHint.text = if (parent) "OK 打开  ·  长按 OK 管理" else ""
        for (v in listOf(heroTitle, heroMeta.parent as View)) {
            v.alpha = 0f; v.translationY = dpf(10f)
            v.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(Motion.ease).start()
        }

        // 大图与氛围色交叉淡化
        val color = Art.dominant(e.pkg, e.banner ?: e.icon, P.accent)
        val src: Bitmap = Art.banner(e.pkg, e.banner, e.icon, color, 640, 360)
        val back = 1 - front
        val artW = heroArt[back]!!.layoutParams.width
        heroArt[back]!!.setImageBitmap(Art.heroArt(src, artW.coerceAtMost(960), artW.coerceAtMost(960) * 9 / 16))
        ambient[back]!!.setImageBitmap(Art.ambient(src))
        val artA = if (P.light) 0.75f else 0.9f
        val flowing = Layout.wallpaper == "flow"
        if (flowing) flowView.setPalette(Flow.palette(P, color))
        // 流光模式下氛围图只做点缀，主要的颜色变化交给流光
        val ambA = if (flowing) (if (P.light) 0.14f else 0.22f) else (if (P.light) 0.32f else 0.55f)
        heroArt[back]!!.animate().alpha(artA).setDuration(420).start()
        ambient[back]!!.animate().alpha(ambA).setDuration(520).start()
        heroArt[front]!!.animate().alpha(0f).setDuration(420).start()
        ambient[front]!!.animate().alpha(0f).setDuration(520).start()
        front = back
        refreshFrost(560)
    }

    private fun showEmptyHero(parent: Boolean) {
        heroTitle.text = if (parent) "没有找到可以打开的应用" else "这里还没有应用"
        heroMeta.removeAllViews()
        heroHint.text = if (parent) "" else "家长切换到「家长模式」后，长按应用选择「允许孩子使用」"
    }

    private fun renderRows(parent: Boolean) {
        rowsBox.removeAllViews()
        rows.clear()
        // 应用行从屏幕中下部开始
        placeShelf()
        rowsBox.setPadding(0, dp(18), 0, resources.displayMetrics.heightPixels)
        val kid = Family.kidApps()
        val visible = apps.filter { it.pkg !in Layout.hidden && (parent || it.pkg in kid) }.associateBy { it.pkg }
        val grid = Layout.layoutMode == "grid"
        for (g in Layout.groups) {
            val items = g.apps.mapNotNull { visible[it] }
            if (items.isEmpty()) continue
            if (grid) items.chunked(5).forEachIndexed { i, chunk -> addRow(if (i == 0) g.name else null, chunk, parent, kid, true) }
            else addRow(g.name, items, parent, kid, false)
        }
    }

    private fun addRow(title: String?, items: List<AppEntry>, parent: Boolean, kid: Set<String>, grid: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        if (title != null) row.addView(text(title, 15f, P.text, bold = true).apply {
            letterSpacing = 0.06f
            alpha = 0.85f
        }, lp(WRAP, WRAP).apply { leftMargin = dp(36) })
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val avail = resources.displayMetrics.widthPixels - dp(60) - dp(72)
        val w = if (grid) (avail - dp(22) * 4) / 5 else dp(180)
        items.forEachIndexed { i, e ->
            strip.addView(tile(e, w, row, parent, kid), lp(WRAP, WRAP).apply { if (i > 0) leftMargin = dp(22) })
        }
        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(dp(36), dp(16), dp(36), dp(22))
        }
        hs.addView(strip)
        row.addView(hs, lp(MATCH, WRAP))
        rowsBox.addView(row, lp(MATCH, WRAP).apply { bottomMargin = dp(4) })
        rows += row
    }

    private fun tile(e: AppEntry, w: Int, row: View, parent: Boolean, kid: Set<String>): View {
        val h = w * 9 / 16
        val color = Art.dominant(e.pkg, e.banner ?: e.icon, P.accent)
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isClickable = true
            tag = "app:${e.pkg}"
            clipChildren = false
            clipToPadding = false
            setOnClickListener { open(e) }
            setOnLongClickListener { appMenu(e); true }
        }
        val holder = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        // 焦点光晕：应用主色的柔光，落在卡片下方
        // 光晕视图的半径取宽高较小值的一半，保证渐变在边缘完全透明，不会出现硬边
        val gw = (w * 1.35f).toInt()
        val gh = (w * 0.95f).toInt()
        val glow = View(this).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = minOf(gw, gh) / 2f
                colors = intArrayOf(Art.withAlpha(color, 0xA0), Art.withAlpha(color, 0x40), Art.withAlpha(color, 0))
            }
            alpha = 0f
        }
        holder.addView(glow, FrameLayout.LayoutParams(gw, gh, Gravity.CENTER).apply { topMargin = dp(16) })
        // 投影：卡片"浮"在托盘上；获得焦点时抬起，阴影变大、下移
        val sb = dp(16)
        val shadow = ShadowView(this, 14f, 16f, 6f).apply { alpha = 0.55f }
        holder.addView(shadow, FrameLayout.LayoutParams(w + sb * 2, h + sb * 2 + dp(6)).apply {
            leftMargin = -sb; topMargin = -sb
        })
        val card = FrameLayout(this).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dpf(14f))
            }
            clipToOutline = true
        }
        card.addView(ImageView(this).apply {
            setImageBitmap(Art.banner(e.pkg, e.banner, e.icon, color, w, h, dpf(14f)))
            scaleType = ImageView.ScaleType.CENTER_CROP
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        val sheen = SheenView(this)
        card.addView(sheen, FrameLayout.LayoutParams(MATCH, MATCH))
        val border = RimView(this, 14f).apply { alpha = 0f }
        card.addView(border, FrameLayout.LayoutParams(MATCH, MATCH))
        if (parent) {
            val badge = when {
                Layout.isNew(e.pkg) && e.pkg !in kid -> "新"
                e.pkg !in kid -> "仅家长"
                else -> null
            }
            if (badge != null) card.addView(text(badge, 11f, if (badge == "新") P.onAccent else 0xFFFFFFFF.toInt()).apply {
                background = round(if (badge == "新") P.accent else Art.withAlpha(0xFF000000.toInt(), 0x88), 8)
                setPadding(dp(8), dp(2), dp(8), dp(2))
            }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(7), dp(7), 0) })
        }
        holder.addView(card, FrameLayout.LayoutParams(w, h))
        outer.addView(holder, lp(w, h))
        val label = text(Layout.label(e), 15f, P.dim).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        outer.addView(label, lp(w, WRAP))

        holder.cameraDistance = 7000 * resources.displayMetrics.density
        outer.setOnFocusChangeListener { _, has ->
            Motion.focus(holder, has, 1.1f)
            shadow.animate().alpha(if (has) 1f else 0.55f).translationY(if (has) dpf(12f) else 0f)
                .scaleX(if (has) 1.05f else 1f).scaleY(if (has) 1.05f else 1f).setDuration(280).start()
            if (has) startFloat(holder, shadow, sheen, border) else stopFloat(holder, shadow)
            Breath.detach(glow)
            glow.animate().alpha(if (has) 1f else 0f).setDuration(if (has) 320 else 160).withEndAction {
                // 停稳后光晕跟着呼吸一明一暗
                if (has && outer.isFocused) Breath.attach(glow) { b -> glow.alpha = 0.68f + 0.32f * b }
            }.start()
            border.animate().alpha(if (has) 1f else 0f).setDuration(160).start()
            label.setTextColor(if (has) P.text else P.dim)
            label.animate().translationY(if (has) dpf(6f) else 0f).setDuration(200).start()
            if (has) {
                sheen.play()
                onTileFocused(e, row)
                lightUp(outer, holder, color)
            }
        }
        return outer
    }

    /** 伪 3D：焦点卡片缓慢地倾斜摆动，阴影向相反方向移动，像被一盏顶灯照着 */
    private fun startFloat(card: View, shadow: View, sheen: View, rim: RimView) {
        floatAnim?.cancel()
        floatAnim = android.animation.ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 5200
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            startDelay = 300
            addUpdateListener {
                val t = it.animatedValue as Float
                val sx = kotlin.math.sin(t)
                val cy = kotlin.math.cos(t)
                card.rotationX = sx * 2.6f
                card.rotationY = cy * 3.4f
                shadow.translationX = -cy * dpf(6f)
                sheen.translationX = cy * dpf(10f)
                rim.tilt = cy * 3.4f
            }
            start()
        }
    }

    /** 把聚光移到焦点卡片背后（行会滚动到锚点，所以按滚动后的位置估算，稍后再校正一次） */
    private fun lightUp(tile: View, card: View, color: Int) {
        fun place(afterScroll: Boolean) {
            val tl = IntArray(2)
            val sl = IntArray(2)
            card.getLocationInWindow(tl)
            spot.getLocationInWindow(sl)
            var y = tl[1] - sl[1] + card.height / 2f
            if (afterScroll) {
                val row = rows.firstOrNull { r -> generateSequence(tile.parent) { it.parent }.any { it === r } }
                if (row != null) y += rowsScroll.scrollY - (row.top - rowsBox.paddingTop)
            }
            val x = tl[0] - sl[0] + card.width / 2f
            spot.moveTo(x, y + dpf(6f), card.width * 1.3f, color)
        }
        place(true)
        handler.postDelayed({ if (tile.isFocused) place(false) }, 360)
    }

    private fun stopFloat(card: View, shadow: View) {
        floatAnim?.cancel()
        card.animate().rotationX(0f).rotationY(0f).setDuration(200).start()
        shadow.animate().translationX(0f).setDuration(200).start()
    }

    private fun onTileFocused(e: AppEntry, row: View) {
        // 焦点行固定在锚点位置，其他行变暗
        rowsScroll.smoothScrollTo(0, row.top - rowsBox.paddingTop)
        for (r in rows) r.animate().alpha(if (r === row) 1f else 0.45f).setDuration(220).start()
        // 快速连按方向键时不必每一格都换大图
        pendingHero = e
        handler.removeCallbacks(heroRunnable)
        handler.postDelayed(heroRunnable, if (heroPkg == null) 0 else 110)
    }

    private fun updateClock() {
        val now = Date()
        val t = timeFmt.format(now)
        heroClock?.text = t.substring(0, 2)
        heroClockMin?.text = t.substring(3)
        timePill?.text = t
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greet = when {
            h < 5 -> "夜深了"
            h < 11 -> "早上好"
            h < 13 -> "中午好"
            h < 18 -> "下午好"
            else -> "晚上好"
        }
        heroGreet.text = "$greet  ·  ${dateFmt.format(now)}"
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
        val t = studyText ?: return
        val s = quiz
        val now = System.currentTimeMillis()
        val left = if (s != null) s.freeUntil - now else 0L
        t.text = when {
            s == null -> "每日一练"
            !s.enabled -> "答题已关闭"
            Family.isParentMode() -> "家长模式"
            s.paused -> "已暂停"
            s.locked || left <= 0 -> "该答题啦"
            else -> "还剩 ${(left + 59_999) / 60_000} 分钟"
        }
        // 快到点（不到 5 分钟）或需要答题时，圆环轻轻闪动提醒
        studyRing?.let { ring ->
            val urgent = s != null && s.enabled && !s.paused && !Family.isParentMode() && (s.locked || left <= 5 * 60_000L)
            if (urgent) Breath.attach(ring) { b -> ring.alpha = 0.4f + 0.6f * b } else {
                Breath.detach(ring); ring.alpha = 1f
            }
        }
        studyRing?.progress = when {
            s == null || !s.enabled || s.paused || Family.isParentMode() -> 1f
            s.locked || left <= 0 -> 0f
            else -> (left / (s.interval.coerceAtLeast(1) * 60_000f))
        }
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
            (if (kidOk) "不让孩子使用" else "允许孩子使用") to { Family.setKidApp(e.pkg, !kidOk); heroPkg = null; render() },
            "移到分组…" to { chooseGroup(e) },
            "往前移" to { Layout.shift(e.pkg, -1); render() },
            "往后移" to { Layout.shift(e.pkg, 1); render() },
            "重命名" to {
                Ui.input(this, "重命名", Layout.label(e), "留空恢复原名") { Layout.rename(e.pkg, it); heroPkg = null; render() }
            },
            "从桌面隐藏" to {
                Layout.setHidden(e.pkg, true); render()
                Toast.makeText(this, "可在 桌面设置 → 隐藏的应用 中恢复", Toast.LENGTH_LONG).show()
            },
            "应用信息" to { Apps.openDetails(this, e.pkg) },
            "卸载" to { uninstall(e.pkg) },
        )
        Ui.choose(this, Layout.label(e), actions.map { it.first }) { actions[it].second() }
    }

    private fun chooseGroup(e: AppEntry) {
        val gs = Layout.groups
        Ui.choose(this, "移到分组", gs.map { if (it.apps.contains(e.pkg)) "${it.name}（当前）" else it.name }) {
            Layout.moveToGroup(e.pkg, gs[it].id); heroPkg = null; render()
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

    private fun firstTile(): View? = allFocusables(rowsBox).firstOrNull()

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
