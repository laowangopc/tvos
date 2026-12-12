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
    private val content = Content(
        generateSequence(1) { it + 1 }.map { File("src/main/assets/course/hanzi$it.json") }.takeWhile { it.exists() }.map { Courses.parseHanzi(it.readText()) }.toList(),
        Courses.WORD_FILES.map { Courses.parseWords(File("src/main/assets/course/$it.json").readText()) },
        Courses.parsePinyin(File("src/main/assets/course/pinyin.json").readText()),
        Courses.parsePoems(File("src/main/assets/course/poems.json").readText()),
        Courses.parseEnglishPlus(File("src/main/assets/course/english2.json").readText()))
    private val courses = Courses.all(content)

    @Test fun everySpokenLineIsListed() {
        val all = Phrases.all(courses).toSet()
        for (seed in 0 until 100) for (c in courses) for (l in c.lessons) for (s in l.build(Random(seed))) {
            when (s) {
                is Step.Learn -> s.card.speak.forEach { assertTrue(it, it in all) }
                is Step.Poem -> s.speak.forEach { assertTrue(it, it in all) }
                is Step.Choice -> {
                    s.speak.forEach { assertTrue(it, it in all) }
                    if (s.readOnFocus) s.options.forEach { assertTrue(it.spoken, it.spoken in all) }
                }
            }
        }
        File("build").mkdirs()
        // 两个书架：睡前故事、十万个为什么
        val shelves = Shelf.values().associateWith { Stories.parse(File("src/main/assets/course/${it.file}").readText(), it) }
        val stories = shelves.values.flatten()
        File("build/phrases.txt").writeText((Phrases.all(courses) + Stories.phrases(stories)).distinct()
            .joinToString("\n") { Voice.file(it) + "\t" + it } + "\n")
        // 每门课要用的文件（插图 + 录音），给 tools/build_content.py 决定哪些打包、哪些放到服务器上下载
        val packs = org.json.JSONObject()
        // 地图（乐园大地图、各门课的图标、复习宝箱）打包在应用里；各门课的闯关背景跟着课程下载。
        // 还没生成出来的图先不列（界面上用渐变底色代替）
        fun art(name: String) = File("../art/library/$name.webp").exists()
        // 故事封面小图也打包（故事屋一打开就有封面）
        val mapArt = (HomeActivity.PANELS + courses.map { "icon_${it.id}" } + "review_chest" + Stories.thumbs(stories)).filter(::art)
        packs.put("common", org.json.JSONArray(Phrases.common().map { Voice.file(it) } + mapArt.map { "img/$it.webp" }))
        val cs = org.json.JSONObject()
        for (c in courses) cs.put(c.id, org.json.JSONArray(
            (c.images - "review_chest").filter(::art).sorted().map { "img/$it.webp" } +
                listOf("bg_${c.id}").filter(::art).map { "img/$it.webp" } + c.phrases.map { Voice.file(it) }.distinct()))
        // 睡前故事：插图和录音一个下载包
        for ((shelf, list) in shelves) cs.put(shelf.pack, org.json.JSONArray(Stories.images(list).filter(::art).map { "img/$it.webp" } +
            Stories.phrases(list).map { Voice.file(it) }.distinct()))
        packs.put("courses", cs)
        File("build/packs.json").writeText(packs.toString(1))
    }

    /** 录音文件名只由文字决定：和 tools/gen_audio.py 算法一致（SHA-1 前 16 位十六进制） */
    @Test fun fileNameIsStable() {
        assertTrue(Voice.file("真棒！").matches(Regex("audio/[0-9a-f]{16}\\.mp3")))
    }
}
