package com.jianzhuomian.enlighten

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StoriesTest {
    private val stories = Stories.parse(File("src/main/assets/course/stories.json").readText())

    @Test fun tenStoriesSevenPages() {
        assertEquals(10, stories.size)
        assertEquals(stories.size, stories.map { it.id }.toSet().size)
        for (s in stories) {
            assertEquals(s.title, 7, s.pages.size)
            s.pages.forEachIndexed { i, p ->
                assertEquals("story_${s.id}_${i + 1}", p.img)
                assertTrue("一页别太长，字幕放得下：${p.text}", p.text.length in 8..40)
            }
            assertTrue("最后一页讲睡觉：${s.title}", s.pages.last().text.contains("睡") || s.pages.last().text.contains("晚安") || s.pages.last().text.contains("梦"))
        }
    }

    @Test fun everyLineHasAudio() {
        val ph = Stories.phrases(stories)
        assertTrue(Stories.END in ph && Stories.GOODNIGHT in ph)
        stories.forEach { s -> assertTrue(Stories.intro(s) in ph); s.pages.forEach { assertTrue(it.text in ph) } }
    }

    @Test fun bedtimePicksAllowedAndUnheardFirst() {
        val free = Stories.bedtimePick(stories, pro = false, heard = emptySet())
        assertEquals("免费版只在免费故事里挑", stories.take(Stories.FREE).map { it.id }.toSet(), free.map { it.id }.toSet())
        val heard = stories.take(8).map { it.id }.toSet()
        val pro = Stories.bedtimePick(stories, pro = true, heard = heard, seed = 1)
        assertEquals(Stories.BEDTIME_COUNT, pro.size)
        assertEquals("没听过的两个排在前面", stories.drop(8).map { it.id }.toSet(), pro.take(2).map { it.id }.toSet())
    }
}
