package com.jianzhuomian.enlighten

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import com.jianzhuomian.core.Pro
import org.junit.After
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

/** 仅在 -Pscreenshots 时运行：把各界面渲染成 PNG */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-xhdpi")
class ScreenshotTest {
    @Before
    fun setUp() {
        assumeTrue(System.getProperty("screenshots") == "1")
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ContentStore.readyOverride = true // 测试不联网：当作课程内容已经下载好
    }

    @After fun reset() { Pro.override = null; ContentStore.readyOverride = null }

    private fun snap(a: Activity, name: String) {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val v = a.window.decorView
        val bmp = Bitmap.createBitmap(v.width.takeIf { it > 0 } ?: 1920, v.height.takeIf { it > 0 } ?: 1080, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun lesson(course: String, i: Int): Activity = Robolectric.buildActivity(LessonActivity::class.java,
        Intent(RuntimeEnvironment.getApplication(), LessonActivity::class.java)
            .putExtra(LessonActivity.EXTRA_COURSE, course).putExtra(LessonActivity.EXTRA_LESSON, i)).setup().get()

    /** 点「下一个」跳过认字卡，到第 n 步 */
    private fun skip(a: Activity, n: Int) {
        repeat(n) {
            a.window.decorView.findViewWithTag<android.view.View>("next").performClick()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test fun homeFree() {
        Pro.override = false
        snap(Robolectric.buildActivity(HomeActivity::class.java).setup().get(), "1-home")
    }

    @Test fun learnCard() = snap(lesson(Courses.HANZI, 0), "2-learn")

    @Test fun choices() {
        val a = lesson(Courses.HANZI, 0)
        skip(a, 5)
        snap(a, "3-listen")
        // 第 2、3 道题是「看图找字」「看字找图」：直接造一课只有这两题的
        val b = lesson(Courses.HANZI, 0) as LessonActivity
        b.jumpTo(6)
        snap(b, "3-picture")
        b.jumpTo(7)
        snap(b, "3-char-to-picture")
    }

    @Test fun mathCount() = snap(lesson(Courses.MATH, 0), "4-count")
    @Test fun mathShape() = snap(lesson(Courses.MATH, 3), "5-shape")
    @Test fun mathCompare() = snap(lesson(Courses.MATH, 4), "6-compare")
    @Test fun mathAdd() = snap(lesson(Courses.MATH, 5), "7-add")

    @Test fun englishLearn() = snap(lesson("english", 1), "8-english-learn")

    @Test fun englishWord() {
        val a = lesson("english", 1) as LessonActivity
        a.jumpTo(6); snap(a, "8-english-word")
        a.jumpTo(7); snap(a, "8-english-big")
    }

    @Test fun worldLearnAndQuiz() {
        val a = lesson("world", 1) as LessonActivity
        snap(a, "9-world-learn")
        a.jumpTo(11); snap(a, "9-world-quiz")
    }

    @Test fun hanzi2() = snap(lesson("hanzi2", 2), "2-hanzi2-learn")

    @Test fun homeMember() {
        Pro.override = true
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        a.findViewById<android.view.View>(android.R.id.content).let { }
        snap(a, "1-home-member")
    }

    @Test fun newCourses() {
        for ((c, i) in listOf("hanzi4" to 0, "habits" to 0, "safety" to 1, "emotions" to 0, "colors" to 0, "senses" to 0,
                "opposites" to 0, "festivals" to 0, "culture" to 0)) {
            snap(lesson(c, i), "10-$c")
        }
    }

    @Test fun preparing() {
        ContentStore.readyOverride = false
        ContentStore.baseOverride = "http://127.0.0.1:9/none" // 连不上：停在「正在准备」或「没下载完」
        val a = Robolectric.buildActivity(LessonActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), LessonActivity::class.java)
                .putExtra(LessonActivity.EXTRA_COURSE, "animals").putExtra(LessonActivity.EXTRA_LESSON, 0)).setup().get()
        snap(a, "11-preparing")
        ContentStore.baseOverride = null
    }

    @Test fun finished() {
        val a = lesson(Courses.HANZI, 0) as LessonActivity
        a.jumpTo(999)
        snap(a, "12-finished")
    }

    @Test fun newMath() {
        val all = Learning.courses(RuntimeEnvironment.getApplication()).first { it.id == Courses.MATH }.lessons
        for ((n, name) in listOf(9 to "minus", 10 to "pattern", 11 to "clock", 7 to "count20")) {
            snap(lesson(Courses.MATH, all.indexOfFirst { it.id == "math-$n" }), "13-$name")
        }
    }

    /** 拼音、古诗：每种画面各截一张 */
    @Test fun pinyinAndPoems() {
        Pro.override = true
        val courses = Learning.courses(RuntimeEnvironment.getApplication())
        fun idx(course: String, id: String) = courses.first { it.id == course }.lessons.indexOfFirst { it.id == id }
        val py = lesson(Courses.PINYIN, idx(Courses.PINYIN, "pinyin-3")) as LessonActivity
        snap(py, "16-pinyin-learn")
        fun shoot(a: LessonActivity, name: String, pick: (Step) -> Boolean) {
            val i = (0 until 40).firstOrNull { a.stepAt(it)?.let(pick) == true } ?: return
            a.jumpTo(i); snap(a, name)
        }
        shoot(py, "16-pinyin-listen") { it is Step.Choice && it.prompt == Prompt.Listen }
        shoot(py, "16-pinyin-picture") { it is Step.Choice && it.prompt is Prompt.Picture }
        shoot(py, "16-pinyin-to-picture") { it is Step.Choice && it.prompt is Prompt.BigChar }
        val spell = lesson(Courses.PINYIN, idx(Courses.PINYIN, "pinyin-14")) as LessonActivity
        snap(spell, "17-spell-learn")
        shoot(spell, "17-spell-tone") { it is Step.Choice && it.prompt is Prompt.Picture }
        shoot(spell, "17-spell-read") { it is Step.Choice && it.prompt is Prompt.BigChar }
        val poem = lesson(Courses.POEMS, idx(Courses.POEMS, "poems-1")) as LessonActivity
        snap(poem, "18-poem")
        shoot(poem, "18-poem-next") { it is Step.Choice && it.extra == Courses.NEXT_LINE }
        shoot(poem, "18-poem-author") { it is Step.Choice && it.speech.endsWith("是谁写的？") }
        shoot(poem, "18-poem-listen") { it is Step.Choice && it.speech == Courses.LISTEN_PIC }
        val long = lesson(Courses.POEMS, idx(Courses.POEMS, "poems-5")) as LessonActivity
        snap(long, "18-poem-long")
        shoot(long, "18-poem-next-long") { it is Step.Choice && it.extra == Courses.NEXT_LINE && (it.prompt as Prompt.BigChar).c.length == 7 }
    }

    /** 英语进阶：字母卡、句子跟读卡、句子题；奖章墙、拿到新奖章 */
    @Test fun englishPlusAndBadges() {
        Pro.override = true
        val app = RuntimeEnvironment.getApplication()
        val courses = Learning.courses(app)
        fun idx(id: String) = courses.first { it.id == Courses.ENGLISH_PLUS }.lessons.indexOfFirst { it.id == id }
        fun shoot(a: LessonActivity, name: String, pick: (Step) -> Boolean) {
            val i = (0 until 40).firstOrNull { a.stepAt(it)?.let(pick) == true } ?: return
            a.jumpTo(i); snap(a, name)
        }
        val letters = lesson(Courses.ENGLISH_PLUS, idx("english2-1")) as LessonActivity
        snap(letters, "19-letter-learn")
        shoot(letters, "19-letter-listen") { it is Step.Choice && it.speech == Courses.WHICH_LETTER }
        shoot(letters, "19-letter-first") { it is Step.Choice && it.speech == Courses.FIRST_LETTER }
        val sent = lesson(Courses.ENGLISH_PLUS, idx("english2-6")) as LessonActivity
        snap(sent, "19-sentence-learn")
        shoot(sent, "19-sentence-pick") { it is Step.Choice && it.speech == Courses.WHICH_SENTENCE }

        app.getSharedPreferences("progress", android.content.Context.MODE_PRIVATE).edit()
            .putInt("hanzi-1", 3).putInt("hanzi-2", 3).putInt("hanzi-3", 2).putInt("math-1", 3).putInt("english-1", 3).commit()
        Rewards.setWish(app, "去公园玩一次", 20, 0)
        snap(Robolectric.buildActivity(BadgeActivity::class.java).setup().get(), "20-badges")
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup().resume().get()
        Celebrate.show(home, listOf(Rewards.BADGES[1]), null)
        snap(home, "20-new-badge")
    }

    /** 睡前故事：故事屋、题目页、故事页、睡前模式的晚安页、乐园首页的入口 */
    @Test fun bedtimeStories() {
        Pro.override = false
        val app = RuntimeEnvironment.getApplication()
        Stories.markHeard(app, "moon")
        snap(Robolectric.buildActivity(StoryListActivity::class.java).setup().get(), "21-story-list")
        val ids = Stories.all(app).take(3).map { it.id }
        val a = Robolectric.buildActivity(StoryActivity::class.java, StoryActivity.intent(app, ids, bedtime = true)).setup().get()
        a.jumpTo(0, -1); Thread.sleep(600); snap(a, "21-story-title")
        a.jumpTo(0, 2); Thread.sleep(600); snap(a, "21-story-page")
        a.jumpTo(1, 4); Thread.sleep(600); snap(a, "21-story-page-dim")
        a.showGoodnight(); Thread.sleep(300); snap(a, "21-story-goodnight")
        snap(Robolectric.buildActivity(HomeActivity::class.java).setup().get(), "21-home-entry")
    }

    /** 汉字笔顺：写到一半、跟着写、写好了 */
    @Test fun strokes() {
        val app = RuntimeEnvironment.getApplication()
        val a = Robolectric.buildActivity(StrokeActivity::class.java, StrokeActivity.intent(app, "画")).setup().get() as StrokeActivity
        a.stepTo(3, following = false); snap(a, "24-stroke-half")
        a.stepTo(4, following = true); snap(a, "24-stroke-follow")
        a.stepTo(8, following = false); snap(a, "24-stroke-done")
        snap(lesson(Courses.HANZI, 0), "24-learn-write-button")
    }

    /** 数学进阶：进位加法、比大小、认识钱、数钱、半点、应用题 */
    @Test fun math2() {
        Pro.override = true
        val app = RuntimeEnvironment.getApplication()
        val lessons = Learning.courses(app).first { it.id == Courses.MATH2 }.lessons
        for ((n, name) in listOf(3 to "add", 5 to "compare", 6 to "money", 7 to "count-money", 8 to "half", 9 to "word")) {
            snap(lesson(Courses.MATH2, lessons.indexOfFirst { it.id == "math2-$n" }), "23-math2-$name")
        }
    }

    /** 思维小游戏：列表、五个游戏、过关 */
    @Test fun mindGames() {
        Pro.override = true
        val app = RuntimeEnvironment.getApplication()
        Progress.save(app, Games.progressId("memory", 0), 3)
        snap(Robolectric.buildActivity(GamesActivity::class.java).setup().resume().get(), "22-games")
        for ((g, lv) in listOf("memory" to 1, "odd" to 0, "maze" to 1, "puzzle" to 1, "diff" to 1)) {
            val a = Robolectric.buildActivity(GameActivity::class.java, GameActivity.intent(app, g, lv)).setup().get()
            snap(a, "22-game-$g")
        }
    }

    @Test fun worldMap() {
        Pro.override = false
        snap(Robolectric.buildActivity(HomeActivity::class.java).setup().get(), "14-world-map")
        // 地图最后一段（第四张图）：上次停在古诗、停在最后一门课
        for ((course, name) in listOf("poems" to "14-world-map-poems", "culture" to "14-world-map-end")) {
            RuntimeEnvironment.getApplication().getSharedPreferences("map", android.content.Context.MODE_PRIVATE).edit()
                .putString("last_course", course).commit()
            snap(Robolectric.buildActivity(HomeActivity::class.java).setup().get(), name)
        }
    }

    @Test fun courseMap() {
        Pro.override = true
        val a = Robolectric.buildActivity(CourseMapActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), CourseMapActivity::class.java).putExtra(CourseMapActivity.EXTRA_COURSE, "hanzi")).setup().get()
        snap(a, "15-course-map")
    }
}
