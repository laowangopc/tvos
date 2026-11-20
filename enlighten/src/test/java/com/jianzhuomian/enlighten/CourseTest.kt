package com.jianzhuomian.enlighten

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class CourseTest {
    private val hanzi = Courses.parseHanzi(File("src/main/assets/course/hanzi1.json").readText())
    private val content = Content(
        generateSequence(1) { it + 1 }.map { File("src/main/assets/course/hanzi$it.json") }.takeWhile { it.exists() }.map { Courses.parseHanzi(it.readText()) }.toList(),
        Courses.WORD_FILES.map { Courses.parseWords(File("src/main/assets/course/$it.json").readText()) })
    private val courses = Courses.all(content)

    @Test fun thirtyCharsSixLessons() {
        assertEquals(30, hanzi.size)
        assertEquals(30, hanzi.map { it.c }.toSet().size)
        assertEquals(30, hanzi.map { it.img }.toSet().size)
        assertEquals(6, Courses.hanzi(hanzi).lessons.size)
    }

    @Test fun everyChoiceIsWellFormed() {
        for (seed in 0 until 200) for (course in courses) for (l in course.lessons) {
            for (s in l.build(Random(seed))) if (s is Step.Choice) {
                assertTrue("${l.id} 答案越界", s.answer in s.options.indices)
                assertEquals("${l.id} 选项重复 ${s.options}", s.options.size, s.options.toSet().size)
                when (val p = s.prompt) {
                    is Prompt.Count -> assertEquals(p.n, (s.options[s.answer] as Opt.Num).n)
                    is Prompt.Sum -> assertEquals(p.a + p.b, (s.options[s.answer] as Opt.Num).n)
                    else -> {}
                }
            }
        }
    }

    @Test fun hanziLessonTeachesThenPractisesEveryChar() {
        val l = Courses.hanzi(hanzi).lessons[2]
        val steps = l.build(Random(7))
        val learned = steps.filterIsInstance<Step.Learn>().map { it.card.big }
        assertEquals(5, learned.size)
        val practised = steps.filterIsInstance<Step.Choice>().map { s ->
            when (val o = s.options[s.answer]) { is Opt.Char -> o.c; is Opt.Pic -> hanzi.first { it.img == o.img }.c; else -> "" }
        }.toSet()
        assertEquals(learned.toSet(), practised)
    }

    @Test fun compareAnswerIsRight() {
        repeat(300) { seed ->
            val s = Courses.compare(Random(seed))
            val a = (s.options[0] as Opt.Shapes).count; val b = (s.options[1] as Opt.Shapes).count
            val picked = if (s.answer == 0) a else b; val other = if (s.answer == 0) b else a
            if (s.speech == "哪边多？") assertTrue(picked > other) else assertTrue(picked < other)
        }
    }

    @Test fun stars() {
        assertEquals(3, Progress.starsFor(0)); assertEquals(3, Progress.starsFor(1))
        assertEquals(2, Progress.starsFor(3)); assertEquals(1, Progress.starsFor(6))
    }

    @Test fun homophonesNeverTogether() {
        for (level in content.hanzi.indices) {
            val list = content.hanzi[level]
            val py = list.associate { it.c to it.py }
            for (seed in 0 until 300) for (l in Courses.hanzi(list, level + 1).lessons) for (s in l.build(Random(seed))) if (s is Step.Choice) {
                val chars = s.options.map { o -> when (o) { is Opt.Char -> o.c; is Opt.Pic -> list.first { it.img == o.img }.c; else -> "" } }
                assertEquals("${l.id} $chars", chars.size, chars.map { py[it] }.toSet().size)
            }
        }
    }

    @Test fun allCoursesPresent() {
        assertEquals(listOf("hanzi", "hanzi2", "hanzi3", "hanzi4", "math") + Courses.WORD_FILES, courses.map { it.id })
        // 每级识字是 5 的倍数（每课 5 个字），字不重复，各级之间也不重复
        for (c in content.hanzi) { assertEquals(0, c.size % 5); assertEquals(c.size, c.map { it.c }.toSet().size) }
        val all = content.hanzi.flatten().map { it.c }
        assertEquals(all.size, all.toSet().size)
        // 课程编号不能重复（学习进度按编号存）
        val ids = courses.flatMap { it.lessons.map { l -> l.id } }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun wordLessonsTeachEveryItemAndQuizAtTheEnd() {
        for (w in content.words) for ((i, wl) in w.lessons.withIndex()) {
            val steps = courses.first { it.id == w.id }.lessons[i].build(Random(i))
            assertEquals(wl.items.map { it.word }, steps.filterIsInstance<Step.Learn>().map { it.card.big })
            val choices = steps.filterIsInstance<Step.Choice>()
            val practised = choices.map { s -> (s.options[s.answer] as? Opt.Pic)?.img ?: wl.items.first { it.word == (s.options[s.answer] as Opt.Text).t }.img }.toSet()
            assertTrue(wl.items.map { it.img }.toSet().all { it in practised })
            if (wl.quiz.isNotEmpty()) assertEquals(wl.quiz.map { it.q }.toSet(), choices.takeLast(wl.quiz.size).map { it.speech }.toSet())
        }
    }

    @Test fun englishListenReadsTheWord() {
        val en = courses.first { it.id == "english" }
        for (seed in 0 until 50) for (s in en.lessons[0].build(Random(seed))) if (s is Step.Choice && s.prompt == Prompt.Listen) {
            assertEquals(Courses.LISTEN_EN, s.speech)
            assertEquals((s.options[s.answer] as Opt.Pic).word, s.extra)
        }
    }
}
