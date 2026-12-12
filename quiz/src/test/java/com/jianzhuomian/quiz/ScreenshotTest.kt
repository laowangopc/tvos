package com.jianzhuomian.quiz

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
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
import android.os.Looper
import java.io.File
import java.io.FileOutputStream

/** 仅在 -Pscreenshots 时运行：把各界面渲染成 PNG，便于在没有电视/模拟器时检查布局。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-xhdpi")
class ScreenshotTest {

    @Before
    fun setUp() {
        assumeTrue(System.getProperty("screenshots") == "1")
        Prefs.init(RuntimeEnvironment.getApplication())
        com.jianzhuomian.core.Family.init(RuntimeEnvironment.getApplication())
        com.jianzhuomian.core.Family.put(com.jianzhuomian.core.Family.PIN, "1234")
        com.jianzhuomian.core.Family.enterKidMode()
        // 电视遥控器是非触摸模式，这样焦点高亮才会显示
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    private fun snap(a: Activity, name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val v: View = a.window.decorView
        val w = v.width.takeIf { it > 0 } ?: 1920
        val h = v.height.takeIf { it > 0 } ?: 1080
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 家人留言：只有文字 / 照片加文字；首页出现「留言」按钮 */
    @Test
    fun messages() {
        val app = RuntimeEnvironment.getApplication()
        Messages.resetForTest(app)
        // 画一张「照片」当作手机拍的
        val bmp = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(0xFF8EC5FC.toInt())
            val p = android.graphics.Paint().apply { color = 0xFFFFD36E.toInt(); isAntiAlias = true }
            drawCircle(900f, 250f, 140f, p)
            p.color = 0xFF5DAA68.toInt(); drawRect(0f, 620f, 1200f, 900f, p)
        }
        val jpeg = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val now = System.currentTimeMillis() / 1000
        Messages.receive(org.json.JSONArray()
            .put(org.json.JSONObject().put("id", 1).put("from", "妈妈").put("text", "宝贝，妈妈今天加班，晚饭在锅里，热一下再吃。早点睡，爱你！").put("at", now - 600))
            .put(org.json.JSONObject().put("id", 2).put("from", "爸爸").put("text", "看，今天爸爸出差路过的大草原！").put("photo", true).put("at", now - 60))) { jpeg }
        val a = Robolectric.buildActivity(MessageActivity::class.java, MessageActivity.intent(app)).setup().get()
        snap(a, "12-message-text")
        a.findViewById<View>(android.R.id.content).let { root ->
            fun find(v: View): android.widget.TextView? = when {
                v is android.widget.TextView && v.text == "下一条" -> v
                v is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(root)!!.performClick()
        }
        snap(a, "12-message-photo")
        snap(Robolectric.buildActivity(HubActivity::class.java).setup().get(), "12-hub-with-messages")
    }

    /** 作息提醒：睡前提醒、到点锁屏 */
    @Test
    fun bedtime() {
        Prefs.bedtimeOn = true; Prefs.bedtimeSleep = 21 * 60; Prefs.bedtimeWake = 7 * 60
        snap(Robolectric.buildActivity(BedtimeActivity::class.java, BedtimeActivity.intent(RuntimeEnvironment.getApplication(), warn = true)).setup().get(), "11-bedtime-warn")
        // 锁屏：把睡觉时间设成「现在」，否则一打开发现不在睡觉时间就自己关了
        val now = Bedtime.nowMinutes()
        Prefs.bedtimeSleep = (now + 24 * 60 - 60) % (24 * 60); Prefs.bedtimeWake = (now + 60) % (24 * 60); Prefs.bedtimeFreeUntil = 0
        snap(Robolectric.buildActivity(BedtimeActivity::class.java, BedtimeActivity.intent(RuntimeEnvironment.getApplication(), warn = false)).setup().get(), "11-bedtime-lock")
    }

    /** 动一动：开场、做动作、做完 */
    @Test
    fun move() {
        Prefs.moveEvery = 30
        // 关掉动画：否则倒计时圆环一直在动，测试时钟跟着往前走，几个动作一下就做完了
        android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, 0f)
        val a = Robolectric.buildActivity(MoveActivity::class.java).setup().get()
        snap(a, "10-move-intro")
        a.jumpTo(0)
        snap(a, "10-move-1")
        a.jumpTo(3)
        snap(a, "10-move-4")
        a.jumpTo(Move.COUNT)
        snap(a, "10-move-done")
    }

    @Test
    fun hub() {
        Prefs.enabled = true
        Prefs.unlockFor(23)
        val a = Robolectric.buildActivity(HubActivity::class.java).setup().get()
        snap(a, "1-hub")
    }

    @Test
    fun quiz() {
        Prefs.lockNow()
        Prefs.grade = 3
        Prefs.questionsPerUnlock = 3
        val a = Robolectric.buildActivity(QuizActivity::class.java).setup().get()
        snap(a, "2-quiz")
        // 选一个错误答案，看看解析界面
        val opts = a.javaClass.getDeclaredField("options").apply { isAccessible = true }.get(a) as List<*>
        val q = a.javaClass.getDeclaredField("q").apply { isAccessible = true }.get(a) as Question
        val wrong = opts.indexOfFirst { it != q.answer }
        a.javaClass.getDeclaredMethod("choose", Int::class.java).apply { isAccessible = true }.invoke(a, wrong)
        snap(a, "3-quiz-wrong")
    }

    @Test
    fun quizHigh() {
        Prefs.lockNow()
        Prefs.grade = 9
        val a = Robolectric.buildActivity(QuizActivity::class.java).setup().get()
        snap(a, "4-quiz-grade9")
    }

    @Test
    fun done() {
        Prefs.lockNow()
        val a = Robolectric.buildActivity(QuizActivity::class.java).setup().get()
        a.javaClass.getDeclaredMethod("showDone").apply { isAccessible = true }.invoke(a)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        snap(a, "5-done")
    }

    @Test
    fun pinDialog() {
        Prefs.lockNow()
        val a = Robolectric.buildActivity(QuizActivity::class.java).setup().get()
        a.javaClass.getDeclaredMethod("parentMenu").apply { isAccessible = true }.invoke(a)
        shadowOf(Looper.getMainLooper()).idle()
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val v = d.window!!.decorView
        val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(0xFF0E1621.toInt()) }.also { v.draw(it) }
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        FileOutputStream(File(dir, "7-pin.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun settingsOnline() {
        com.jianzhuomian.core.Pro.override = true
        Prefs.syncCount = 52
        Prefs.syncOk = true
        Prefs.syncUpdatedAt = System.currentTimeMillis()
        val a = Robolectric.buildActivity(
            SettingsActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_VERIFIED, true)
        ).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.window.decorView.findViewWithTag<android.view.View>("sync_now").requestFocus()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        snap(a, "8-settings-online")
    }

    @Test
    fun settings() {
        val a = Robolectric.buildActivity(
            SettingsActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_VERIFIED, true)
        ).setup().get()
        snap(a, "6-settings")
    }

    @Test
    fun settingsWeights() {
        com.jianzhuomian.core.Pro.override = true
        Prefs.setWeight("语文", 4)
        Prefs.setWeight("英语", 1)
        val a = Robolectric.buildActivity(
            SettingsActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_VERIFIED, true)
        ).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.window.decorView.findViewWithTag<android.view.View>("math_mix")?.requestFocus()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        snap(a, "9-settings-weights")
    }

    @Test
    fun settingsPreschool() {
        com.jianzhuomian.core.Pro.override = true
        Prefs.grade = 0
        val a = Robolectric.buildActivity(
            SettingsActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_VERIFIED, true)
        ).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.window.decorView.findViewWithTag<android.view.View>("w:拼音")?.requestFocus()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        snap(a, "9-settings-preschool")
    }

    @Test
    fun settingsFree() {
        com.jianzhuomian.core.Pro.override = false
        Prefs.grade = 0
        val a = Robolectric.buildActivity(
            SettingsActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_VERIFIED, true)
        ).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.window.decorView.findViewWithTag<android.view.View>("weights")?.requestFocus()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        snap(a, "9-settings-free")
    }

    @org.junit.After
    fun resetPro() { com.jianzhuomian.core.Pro.override = null }
}
