package com.jianzhuomian.enlighten

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Date

@RunWith(RobolectricTestRunner::class)
class DiaryTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test
    fun recordsPerDayAndRecent() {
        val now = Date()
        Diary.record(ctx, Diary.LESSON, "拼音 · 第 1 课", now)
        Diary.record(ctx, Diary.LESSON, "拼音 · 第 2 课", now)
        Diary.record(ctx, Diary.GAME, "迷宫 第 1 关", now)
        Diary.record(ctx, Diary.LESSON, "拼音 · 第 1 课", now) // 重复学：次数加，最近列表不重复
        val o = Diary.export(ctx, now)
        val d = o.getJSONArray("days").getJSONObject(0)
        assertEquals(Diary.day(now), d.getString("d"))
        assertEquals(3, d.getInt("l")); assertEquals(1, d.getInt("g")); assertEquals(0, d.getInt("s"))
        val r = o.getJSONArray("recent")
        assertEquals(3, r.length())
        assertEquals("拼音 · 第 1 课", r.getJSONObject(0).getString("t"))
    }

    @Test
    fun keepsTwoWeeks() {
        val day = 86_400_000L
        val start = System.currentTimeMillis() - 30 * day
        for (i in 0 until 30) Diary.record(ctx, Diary.STORY, "故事 $i", Date(start + i * day))
        val o = Diary.export(ctx, Date(start + 29 * day))
        assertEquals(Diary.DAYS, o.getJSONArray("days").length())
        assertEquals(Diary.RECENT, o.getJSONArray("recent").length())
    }
}
