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
    @Test fun learnCardFitsForEveryCourse() {
        // 电视遥控器是非触摸模式
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        for (course in listOf("hanzi", "hanzi2", "hanzi3", "english", "world")) {
            val a = Robolectric.buildActivity(LessonActivity::class.java,
                Intent(RuntimeEnvironment.getApplication(), LessonActivity::class.java)
                    .putExtra(LessonActivity.EXTRA_COURSE, course).putExtra(LessonActivity.EXTRA_LESSON, 0)).setup().get()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            val next = a.window.decorView.findViewWithTag<View>("next")
            val loc = IntArray(2).also { next.getLocationOnScreen(it) }
            assertTrue("$course：下一个按钮太窄 ${next.width}", next.width > 100)
            assertTrue("$course：按钮超出屏幕 ${loc[0] + next.width}/${a.window.decorView.width}",
                loc[0] + next.width <= a.window.decorView.width && loc[1] + next.height <= a.window.decorView.height)
            assertTrue("$course：焦点不在下一个", next.isFocused)
        }
    }
}
