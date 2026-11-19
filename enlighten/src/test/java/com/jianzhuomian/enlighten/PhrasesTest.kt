package com.jianzhuomian.enlighten

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** 课程里说的每句话都在清单里（这样才会有录音）；并把清单写到 build/phrases.txt 给 tools/gen_audio.py 用 */
@RunWith(RobolectricTestRunner::class)
class PhrasesTest {
    private val hanzi = Courses.parseHanzi(File("src/main/assets/course/hanzi1.json").readText())

    @Test fun everySpokenLineIsListed() {
        val all = Phrases.all(hanzi).toSet()
        for (seed in 0 until 100) for (c in Courses.all(hanzi)) for (l in c.lessons) for (s in l.build(Random(seed))) {
            when (s) {
                is Step.Learn -> assertTrue(s.h.say, s.h.say in all)
                is Step.Choice -> {
                    assertTrue(s.speech, s.speech in all)
                    if (s.readOnFocus) s.options.forEach { assertTrue(it.spoken, it.spoken in all) }
                }
            }
        }
        File("build").mkdirs()
        File("build/phrases.txt").writeText(Phrases.all(hanzi).joinToString("\n") { Voice.file(it) + "\t" + it } + "\n")
    }

    /** 录音文件名只由文字决定：和 tools/gen_audio.py 算法一致（SHA-1 前 16 位十六进制） */
    @Test fun fileNameIsStable() {
        assertTrue(Voice.file("真棒！").matches(Regex("audio/[0-9a-f]{16}\\.mp3")))
    }
}
