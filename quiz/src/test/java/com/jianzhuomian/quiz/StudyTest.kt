package com.jianzhuomian.quiz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StudyTest {
    private val q = Question("q1", "语文", 1, "“上”的反义词？", "下", listOf("左", "右", "大"), "上下相对")

    @Before
    fun setUp() {
        Prefs.init(RuntimeEnvironment.getApplication())
        Study.init(RuntimeEnvironment.getApplication())
        Study.clear()
    }

    @Test
    fun mistakeIsRecordedAndMasteredAfterTwoCorrect() {
        Study.record(q, "左")
        assertEquals(1, Study.mistakes().size)
        assertEquals("左", Study.mistakes()[0].picked)
        Study.record(q, "下")
        assertEquals(1, Study.mistakes().size) // 答对一次还不算掌握
        Study.record(q, "右")                  // 又错了：重新计
        assertEquals(2, Study.mistakes()[0].times)
        Study.record(q, "下"); Study.record(q, "下")
        assertTrue(Study.mistakes().isEmpty())
        assertEquals(1, Study.report().getInt("mastered"))
    }

    @Test
    fun dailyStatsAndReport() {
        Study.record(q, "下"); Study.record(q, "左")
        val math = Question("gen", "数学", 1, "1 + 2 = ?", "3", listOf("2", "4", "5"))
        Study.record(math, "4")
        val r = Study.report()
        val day = r.getJSONArray("days").getJSONObject(0).getJSONObject("s")
        assertEquals(1, day.getJSONArray("语文").getInt(0))
        assertEquals(1, day.getJSONArray("语文").getInt(1))
        assertEquals(1, day.getJSONArray("数学").getInt(1))
        // 自动生成的题也能进错题本，题干相同就是同一道
        assertEquals(2, r.getJSONArray("mistakes").length())
        assertEquals("1 + 2 = ?", r.getJSONArray("mistakes").getJSONObject(0).getString("q"))
    }

    @Test
    fun reviewOnlyForMembersAndNotRightAway() {
        val t0 = 1_000_000_000_000L
        Study.record(q, "左", now = t0)
        val rnd = Random(1)
        repeat(50) { assertNull(Study.pickReview(false, emptyList(), rnd, t0 + 3600_000)) }
        repeat(50) { assertNull(Study.pickReview(true, emptyList(), rnd, t0 + 60_000)) } // 刚错的题不马上出
        val picked = (1..100).mapNotNull { Study.pickReview(true, emptyList(), rnd, t0 + 3600_000) }
        assertTrue(picked.isNotEmpty())
        assertNotNull(picked.first().answer)
    }

    @Test
    fun remoteSettingsCommands() {
        assertTrue(RemoteSync.apply("set_grade", 0)); assertEquals(0, Prefs.grade)
        assertTrue(RemoteSync.apply("set_interval", 45)); assertEquals(45, Prefs.intervalMin)
        assertTrue(RemoteSync.apply("set_count", 5)); assertEquals(5, Prefs.questionsPerUnlock)
        assertTrue(!RemoteSync.apply("set_grade", 13)); assertEquals(0, Prefs.grade)
        assertTrue(!RemoteSync.apply("set_count", 0))
    }
}
