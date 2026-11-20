package com.jianzhuomian.enlighten

import android.content.Intent
import android.os.Looper
import android.view.View
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 每门课的认字卡：右边的大字和「下一个」按钮都要显示出来，并且整张卡放得下 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-xhdpi")
class LayoutTest {
    @org.junit.After fun reset() { ContentStore.readyOverride = null }

    @Test fun learnCardFitsForEveryCourse() {
        ContentStore.readyOverride = true // 测试不联网：当作课程内容已经下载好
        // 电视遥控器是非触摸模式
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val cases = (listOf("hanzi", "hanzi2", "hanzi3", "hanzi4") + Courses.WORD_FILES).map { it to 0 } +
            // 最长的词：不跟陌生人走、水泥搅拌车、strawberry
            listOf("safety" to 1, "world" to 13, "english" to 11)
        for ((course, lesson) in cases) {
            val a = Robolectric.buildActivity(LessonActivity::class.java,
                Intent(RuntimeEnvironment.getApplication(), LessonActivity::class.java)
                    .putExtra(LessonActivity.EXTRA_COURSE, course).putExtra(LessonActivity.EXTRA_LESSON, lesson)).setup().get()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            val next = a.window.decorView.findViewWithTag<View>("next")
            val loc = IntArray(2).also { next.getLocationOnScreen(it) }
            assertTrue("$course：下一个按钮太窄 ${next.width}", next.width > 100)
            assertTrue("$course：按钮超出屏幕 ${loc[0] + next.width}/${a.window.decorView.width}",
                loc[0] + next.width <= a.window.decorView.width && loc[1] + next.height <= a.window.decorView.height)
            assertTrue("$course：焦点不在下一个", next.isFocused)
            // 大字一行放得下（没有被截掉）
            val big = (next.parent.parent as android.view.ViewGroup).let { col -> (0 until col.childCount).map { col.getChildAt(it) } }
                .filterIsInstance<android.widget.TextView>().maxByOrNull { it.textSize }!!
            assertTrue("$course：「${big.text}」放不下", big.layout.getEllipsisCount(0) == 0 && big.paint.measureText(big.text.toString()) <= big.width + 1)
        }
    }
}
