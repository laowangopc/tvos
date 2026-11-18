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

    @Test fun thirtyCharsSixLessons() {
        assertEquals(30, hanzi.size)
        assertEquals(30, hanzi.map { it.c }.toSet().size)
        assertEquals(30, hanzi.map { it.img }.toSet().size)
        assertEquals(6, Courses.hanzi(hanzi).lessons.size)
    }

    @Test fun everyChoiceIsWellFormed() {
        for (seed in 0 until 200) for (course in Courses.all(hanzi)) for (l in course.lessons) {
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
        val learned = steps.filterIsInstance<Step.Learn>().map { it.h.c }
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
        val py = hanzi.associate { it.c to it.py }
        for (seed in 0 until 300) for (l in Courses.hanzi(hanzi).lessons) for (s in l.build(Random(seed))) if (s is Step.Choice) {
            val chars = s.options.map { o -> when (o) { is Opt.Char -> o.c; is Opt.Pic -> hanzi.first { it.img == o.img }.c; else -> "" } }
            assertEquals("${l.id} $chars", chars.size, chars.map { py[it] }.toSet().size)
        }
    }
}
