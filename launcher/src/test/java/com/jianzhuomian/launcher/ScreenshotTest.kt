package com.jianzhuomian.launcher

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Peers
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** 仅在 -Pscreenshots 时运行：用假应用把桌面渲染成截图。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-xhdpi")
class ScreenshotTest {

    private val fake = listOf(
        Triple(Peers.QUIZ, "每日一练", "#FFC857"),
        Triple("com.demo.kidsenglish", "少儿英语", "#7FB3FF"),
        Triple("com.demo.video", "影视大全", "#FF7A7A"),
        Triple("com.demo.music", "音乐", "#9BE7C4"),
        Triple("com.demo.cartoon.video", "动画片", "#FFB070"),
        Triple("com.demo.game", "益智小游戏", "#C9A7FF"),
        Triple("com.dangbeimarket", "当贝市场", "#5BC0EB"),
        Triple(Peers.MANAGER, "电视管家", "#FFC857"),
        Triple("com.demo.settings", "设置", "#A0A7B4"),
    )

    @Before
    fun setUp() {
        assumeTrue(System.getProperty("screenshots") == "1")
        val app = RuntimeEnvironment.getApplication()
        val spm = shadowOf(app.packageManager)
        fake.forEachIndexed { idx, (pkg, label, color) ->
            val bannerRes = app.resources.getIdentifier("demo_banner_${idx + 1}", "drawable", app.packageName)
            val ri = ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = pkg
                    name = "$pkg.Main"
                    nonLocalizedLabel = label
                    banner = bannerRes
                    applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label; banner = bannerRes }
                }
                nonLocalizedLabel = label
            }
            spm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), ri)
            spm.installPackage(android.content.pm.PackageInfo().apply {
                packageName = pkg
                applicationInfo = ri.activityInfo.applicationInfo
            })
            val icon = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(color), Color.parseColor("#33000000"))).apply {
                cornerRadius = 24f
                setSize(160, 160)
            }
            spm.setApplicationIcon(pkg, icon)
        }
        Family.init(app)
        Family.put(Family.PIN, "1234")
        Layout.init(app)
        Layout.setupDone = true
        Family.put(Family.KID_APPS, setOf(Peers.QUIZ, "com.demo.kidsenglish", "com.demo.cartoon.video", "com.demo.game"))
        Layout.init(app)
        Layout.addSchedule("19:30", "洗澡")
        Layout.addSchedule("21:00", "睡觉")
        Layout.putCache(
            "weather_json",
            """{"current":{"temperature_2m":18.4,"weather_code":2},"daily":{"temperature_2m_max":[21.0],"temperature_2m_min":[12.0]}}""",
            "weather_at"
        )
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    private fun snap(a: Activity, name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val v = a.window.decorView
        val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Robolectric 读不到假应用的横幅，这里直接把带示意横幅的应用列表塞给桌面 */
    private fun home(): HomeActivity {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val app = RuntimeEnvironment.getApplication()
        val list = fake.mapIndexed { i, (pkg, label, _) ->
            val res = app.resources.getIdentifier("demo_banner_${i + 1}", "drawable", app.packageName)
            com.jianzhuomian.core.AppEntry(pkg, label, app.getDrawable(res), null, false, -1)
        }.sortedBy { it.label }
        Layout.sync(list)
        HomeActivity::class.java.getDeclaredField("apps").apply { isAccessible = true }.set(a, list)
        com.jianzhuomian.core.Art.clearCache()
        HomeActivity::class.java.getDeclaredMethod("render").apply { isAccessible = true }.invoke(a)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        return a
    }

    @Test
    fun kidMode() {
        Family.enterKidMode()
        Family.put(Family.THEME, "midnight")
        Layout.wallpaper = "flow"
        snap(home(), "launcher-1-kid")
    }

    /** 第一次打开、还没有家长密码：先请家长设置 */
    @Test
    fun firstRunAsksForPin() {
        Family.put(Family.PIN, "")
        Family.enterKidMode()
        Family.put(Family.THEME, "midnight")
        Layout.wallpaper = "flow"
        val a = home()
        Thread.sleep(500) // 等后台线程查完密码
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        snapTop(a, "launcher-first-run")
    }

    /** 首次设置向导 */
    @Test
    fun setupWizard() {
        Family.put(Family.PIN, "")
        Family.put(Family.THEME, "midnight")
        snap(Robolectric.buildActivity(SetupActivity::class.java).setup().get().also { Thread.sleep(600) }, "launcher-setup")
    }

    /** 截取最上层窗口（对话框） */
    private fun snapTop(a: Activity, name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val base = a.window.decorView
        val bmp = Bitmap.createBitmap(base.width.coerceAtLeast(1), base.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        base.draw(c)
        org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView?.draw(c)
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 不同屏幕密度的电视：界面应当和 960dp 设计稿一致，只是整体缩放 */
    @Test
    @Config(qualifiers = "w1280dp-h720dp-land-mdpi")
    fun density720pMdpi() {
        Family.enterKidMode()
        Family.put(Family.THEME, "midnight")
        Layout.wallpaper = "flow"
        snap(home(), "launcher-density-720p-mdpi")
    }

    @Test
    @Config(qualifiers = "w1440dp-h810dp-land-tvdpi")
    fun density1080pTvdpi() {
        Family.enterKidMode()
        Family.put(Family.THEME, "midnight")
        Layout.wallpaper = "flow"
        snap(home(), "launcher-density-1080p-tvdpi")
    }

    @Test
    fun parentMode() {
        Family.enterParentMode()
        Family.put(Family.THEME, "aurora")
        Layout.wallpaper = "flow"
        snap(home(), "launcher-2-parent")
    }

    @Test
    fun gridLight() {
        Family.enterParentMode()
        Family.put(Family.THEME, "sand")
        Layout.wallpaper = "flow"
        Layout.layoutMode = "grid"
        Layout.clockStyle = "small"
        snap(home(), "launcher-3-grid-light")
        Layout.layoutMode = "rows"
        Layout.clockStyle = "big"
    }

    /** 插画壁纸：图片在后台线程解码，等一下再截图 */
    @Test
    fun artWallpapers() {
        Family.enterKidMode()
        Family.put(Family.THEME, "midnight")
        com.jianzhuomian.core.Pro.override = true
        try {
            for (w in listOf("art_night", "art_aurora")) {
                Layout.wallpaper = w
                Layout.dim = 25
                val a = home()
                Thread.sleep(800)
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
                snap(a, "launcher-wall-$w")
            }
        } finally {
            com.jianzhuomian.core.Pro.override = null
        }
    }

    /** 必应壁纸：出处文字在右上角，不压在应用上；家长模式写明到几点 */
    @Test
    fun bingCaption() {
        Family.enterParentMode()
        Family.put(Family.THEME, "midnight")
        com.jianzhuomian.core.Pro.override = true
        Layout.showWeather = true
        Layout.clockStyle = "small"
        Layout.layoutMode = "grid"
        Layout.wallpaper = "bing"
        Layout.putCache("bing_title", "法国普罗旺斯-阿尔卑斯-蔚蓝海岸大区尼斯 (© Sinpong Kaewkam/Getty Images)", "bing_title_at")
        Layout.putCache("bing_day", java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date()), "bing_at")
        val app = RuntimeEnvironment.getApplication()
        app.resources.openRawResource(R.drawable.wall_ocean).use { i -> Wallpaper.bingFile(app).outputStream().use { i.copyTo(it) } }
        val a = home()
        Thread.sleep(800)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        snap(a, "launcher-bing-caption")
    }

    @Test
    fun graphite() {
        Family.enterKidMode()
        Family.put(Family.THEME, "graphite")
        Layout.wallpaper = "solid"
        snap(home(), "launcher-4-graphite")
    }

    /** 焦点停在不同应用上：用于展示色彩随焦点流动 */
    @Test
    fun focusVariants() {
        Family.enterParentMode()
        Family.put(Family.THEME, "aurora")
        Layout.wallpaper = "flow"
        for ((pkg, name) in listOf("com.demo.video" to "launcher-7-focus-video", "com.demo.game" to "launcher-8-focus-game")) {
            val a = home()
            val v = a.window.decorView.findViewWithTag<android.view.View>("app:$pkg")
            v.requestFocus()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
            snap(a, name)
            a.finish()
        }
    }

    @Test
    fun appMenu() {
        Family.enterParentMode()
        Family.put(Family.THEME, "midnight")
        Layout.wallpaper = "flow"
        val a = home()
        val e = HomeActivity::class.java.getDeclaredField("apps").apply { isAccessible = true }.get(a) as List<*>
        HomeActivity::class.java.getDeclaredMethod("appMenu", com.jianzhuomian.core.AppEntry::class.java)
            .apply { isAccessible = true }.invoke(a, e.first { (it as com.jianzhuomian.core.AppEntry).label == "影视大全" })
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val v = d.window!!.decorView
        val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        FileOutputStream(File(dir, "launcher-6-menu.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun settings() {
        Family.enterParentMode()
        Family.put(Family.THEME, "midnight")
        val a = Robolectric.buildActivity(LauncherSettingsActivity::class.java).setup().resume().get()
        snap(a, "launcher-5-settings")
    }
}
