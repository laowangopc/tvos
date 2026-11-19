package com.jianzhuomian.quiz

import com.jianzhuomian.core.Speech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTest {
    @Test
    fun mathIsReadInChinese() {
        assertEquals("3 加 5 等于几", Speech.math("3 + 5 = ?"))
        assertEquals("12 减 4 等于几", Speech.math("12 - 4 = ?"))
        assertEquals("6 乘 7 等于几", Speech.math("6 × 7 = ?"))
        assertEquals("(-3) 加 5 等于几", Speech.math("(-3) + 5 = ?")) // 负号不读成"减"
    }

    @Test
    fun countingDoesNotGiveAwayTheAnswer() {
        val s = Speech.say("● ● ● ● ●\n数一数，一共有几个？")
        assertTrue(s.contains("圆点"))
        assertFalse(s.contains("5") || s.contains("五"))
        assertTrue(s.contains("数一数"))
    }

    @Test
    fun patternIsReadShapeByShape() {
        assertEquals("圆点、三角形、圆点、三角形、圆点，接下来是哪个？",
            Speech.say("● ▲ ● ▲ ● ？\n接下来是哪个？"))
    }

    @Test
    fun scriptReadsOptionsWithLetters() {
        assertEquals("1 加 2 等于几。 A，3； B，4。", Speech.script("1 + 2 = ?", listOf("3", "4")))
    }

    @Test
    fun pinyinOptionsAreNotRead() {
        assertEquals("妈妈的“妈”，拼音是哪个？看屏幕，选一选。",
            Speech.script("妈妈的“妈”，拼音是哪个？", listOf("mā", "mǎ", "bā", "mō")))
        assertEquals("小马的“马”是第几声？ A，第三声； B，第一声。",
            Speech.script("小马的“马”（mǎ）是第几声？", listOf("第三声", "第一声")))
        assertEquals("下面哪个是声母？看屏幕，选一选。", Speech.script("下面哪个是声母？", listOf("b", "a", "o", "e")))
        // 英语单词照常读
        assertTrue(Speech.script("“熊猫”用英语怎么说？", listOf("panda", "tiger")).contains("panda"))
    }
}
