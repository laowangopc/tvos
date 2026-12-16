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
        Courses.WORD_FILES.map { Courses.parseWords(File("src/main/assets/course/$it.json").readText()) },
        Courses.parsePinyin(File("src/main/assets/course/pinyin.json").readText()),
        Courses.parsePoems(File("src/main/assets/course/poems.json").readText()),
        Courses.parseEnglishPlus(File("src/main/assets/course/english2.json").readText()))
    private val courses = Courses.all(content)

    @Test fun thirtyCharsSixLessons() {
        assertEquals(30, hanzi.size)
        assertEquals(30, hanzi.map { it.c }.toSet().size)
        assertEquals(30, hanzi.map { it.img }.toSet().size)
        assertEquals(6, Courses.hanzi(hanzi).lessons.count { !it.review })
    }

    @Test fun everyChoiceIsWellFormed() {
        for (seed in 0 until 200) for (course in courses) for (l in course.lessons) {
            for (s in l.build(Random(seed))) if (s is Step.Choice) {
                assertTrue("${l.id} 答案越界", s.answer in s.options.indices)
                assertEquals("${l.id} 选项重复 ${s.options}", s.options.size, s.options.toSet().size)
                when (val p = s.prompt) {
                    is Prompt.Count -> assertEquals(p.n, (s.options[s.answer] as Opt.Num).n)
                    is Prompt.Sum -> assertEquals(p.a + p.b, (s.options[s.answer] as Opt.Num).n)
                    is Prompt.Minus -> assertEquals(p.a - p.b, (s.options[s.answer] as Opt.Num).n)
                    is Prompt.Clock -> assertEquals("${p.hour} 点" + if (p.minute == 30) "半" else "", (s.options[s.answer] as Opt.Text).t)
                    is Prompt.Pattern -> {
                        // 规律：第 6 个和周期前面的一样
                        val seq = p.items
                        val period = (1..3).first { k -> (k until seq.size).all { seq[it] == seq[it - k] } }
                        assertEquals(seq[5 - period], s.options[s.answer])
                    }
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
        assertEquals(listOf("hanzi", "hanzi2", "hanzi3", "hanzi4", "pinyin", "math", "math2", "poems", "english", "english2") + Courses.WORD_FILES.drop(1), courses.map { it.id })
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
            val steps = courses.first { it.id == w.id }.lessons.first { it.id == "${w.id}-${i + 1}" }.build(Random(i))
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

    @Test fun reviewLessonsEveryThree() {
        for (c in courses) {
            val plain = c.lessons.count { !it.review }
            assertEquals("${c.id} 复习课数量", plain / Courses.REVIEW_EVERY, c.lessons.count { it.review })
            c.lessons.forEachIndexed { i, l -> if (l.review) assertTrue("${c.id} 复习课位置", i % (Courses.REVIEW_EVERY + 1) == Courses.REVIEW_EVERY) }
            for (l in c.lessons.filter { it.review }) {
                val steps = l.build(Random(1))
                assertTrue("${l.id} 复习课只考不教", steps.none { it is Step.Learn })
                assertTrue("${l.id} 至少 ${Courses.REVIEW_QUESTIONS} 题", steps.size >= Courses.REVIEW_QUESTIONS)
            }
        }
    }

    @Test fun laterLessonsHaveFourOptionsAndLookalikes() {
        val h = courses.first { it.id == "hanzi" }
        val third = h.lessons.first { it.id == "hanzi-3" }.build(Random(3)).filterIsInstance<Step.Choice>()
        assertTrue(third.all { it.options.size == 4 })
        val first = h.lessons.first { it.id == "hanzi-1" }.build(Random(3)).filterIsInstance<Step.Choice>()
        assertTrue(first.all { it.options.size == 3 })
        // 「目」的题里会出现形近字（日、田、白……学过的）
        var sawLookalike = false
        for (seed in 0 until 50) for (st in h.lessons.first { it.id == "hanzi-2" }.build(Random(seed))) if (st is Step.Choice) {
            val chars = st.options.mapNotNull { (it as? Opt.Char)?.c }
            if ("目" in chars && chars.any { it in Courses.lookalikes("目") }) sawLookalike = true
        }
        assertTrue(sawLookalike)
    }

    @Test fun riddlesDoNotSayTheName() {
        val zebra = WordItem("zebra", "斑马", "", "斑马，身上黑白条纹")
        assertEquals("身上黑白条纹，是哪个？", Courses.riddle(zebra))
        assertEquals(null, Courses.riddle(WordItem("x", "风", "", "风")))
    }

    @Test fun reviewStarsAreStricter() {
        assertEquals(3, Progress.starsFor(1)); assertEquals(2, Progress.starsFor(1, review = true))
        assertEquals(3, Progress.starsFor(0, review = true))
    }

    // ---------------------------------------------------------------- 拼音、古诗

    @Test fun pinyinLessons() {
        val c = courses.first { it.id == Courses.PINYIN }
        // 13 课声母韵母 + 4 课拼一拼，每 3 课一个闯关复习
        assertEquals(17, c.lessons.count { !it.review })
        assertEquals(5, c.lessons.count { it.review })
        val items = content.pinyin.flatMap { it.items }
        assertEquals("拼音不能重复", items.size, items.map { it.p }.toSet().size)
        // 全部声母、单韵母、复韵母、鼻韵母都在
        for (p in "b p m f d t n l g k h j q x zh ch sh r z c s y w a o e i u ü ai ei ui ao ou iu ie üe er an en in un ün ang eng ing ong".split(" "))
            assertTrue(p, p in items.map { it.p })
        for (seed in 0 until 50) for (l in c.lessons) for (s in l.build(Random(seed)).filterIsInstance<Step.Choice>()) {
            // 选项里不能有两个读法一样的（只听声音分不出来）
            val texts = s.options.filterIsInstance<Opt.Text>().map { it.t }
            assertEquals("${l.id} $texts", texts.size, texts.toSet().size)
            if (s.prompt == Prompt.Listen) {
                val reads = texts.map { t -> items.firstOrNull { it.p == t }?.r ?: t }
                assertEquals("${l.id} $texts", reads.size, reads.toSet().size)
            }
        }
    }

    @Test fun syllableSplitAndTones() {
        assertEquals("sh + ān", Courses.splitSyllable("shān"))
        assertEquals("y + uè", Courses.splitSyllable("yuè"))
        assertEquals("ér", Courses.splitSyllable("ér"))
        repeat(20) {
            val t = Courses.otherTone("shān", Random(it))!!
            assertTrue(t, t != "shān" && t.startsWith("sh") && t.endsWith("n") && t.length == 4)
        }
    }

    @Test fun poemsAreComplete() {
        val poems = content.poems
        assertEquals(20, poems.size)
        assertEquals(poems.size, poems.map { it.title }.toSet().size)
        for (p in poems) {
            assertEquals(p.title, 4, p.lines.size)
            // 每个字上面都有拼音
            p.lines.zip(p.py).forEach { (l, py) -> assertEquals("${p.title} $l", l.length, py.split(" ").size) }
            assertTrue(p.lines.none { it.contains('，') || it.contains('。') })
        }
        val c = courses.first { it.id == Courses.POEMS }
        assertEquals(10, c.lessons.count { !it.review })
    }

    @Test fun poemNextLineAnswersAreRight() {
        val c = courses.first { it.id == Courses.POEMS }
        val next = content.poems.flatMap { p -> p.lines.zipWithNext() }.groupBy({ it.first }, { it.second })
        var checked = 0
        for (seed in 0 until 30) for (l in c.lessons) for (s in l.build(Random(seed)).filterIsInstance<Step.Choice>()) {
            if (s.extra != Courses.NEXT_LINE) continue
            val line = (s.prompt as Prompt.BigChar).c
            val answer = (s.options[s.answer] as Opt.Text).t
            assertTrue("$line → $answer", answer in next[line].orEmpty())
            assertEquals(4, s.options.map { (it as Opt.Text).t }.toSet().size)
            checked++
        }
        assertTrue(checked > 100)
    }

    // ---------------------------------------------------------------- 英语进阶

    @Test fun englishPlusLettersAndSentences() {
        val c = courses.first { it.id == Courses.ENGLISH_PLUS }
        val letters = content.englishPlus.flatMap { it.letters }
        assertEquals("26 个字母都有", ('A'..'Z').map { it.toString() }, letters.map { it.letter })
        for (seed in 0 until 40) for (l in c.lessons) for (s in l.build(Random(seed))) {
            when (s) {
                is Step.Learn -> if (s.card.big.contains(' ')) assertEquals("跟读：读两遍，中间说跟我读", Courses.FOLLOW_ME, s.card.speak[1])
                is Step.Choice -> {
                    val opts = s.options.map { it.spoken }
                    assertEquals("${l.id} $opts", opts.size, opts.toSet().size)
                    if (s.speech == Courses.FIRST_LETTER) {
                        val word = (s.prompt as Prompt.Picture).word
                        val letter = (s.options[s.answer] as Opt.Text).t.take(1)
                        assertTrue("$word 以 $letter 开头", word.startsWith(letter, ignoreCase = true))
                    }
                    if (s.speech == Courses.STARTS_WITH) {
                        val letter = (s.prompt as Prompt.BigChar).c.take(1)
                        s.options.forEachIndexed { i, o ->
                            assertEquals("${(o as Opt.Pic).word} / $letter", i == s.answer, o.word.startsWith(letter, ignoreCase = true))
                        }
                    }
                }
                else -> {}
            }
        }
    }

    // ---------------------------------------------------------------- 数学进阶

    @Test fun math2AnswersAreRight() {
        val r = Random(7)
        repeat(300) {
            for (carry in listOf(true, false)) {
                val s = Courses.add20(r, carry)
                val (a, b) = Regex("(\\d+) ＋ (\\d+)").find((s.prompt as Prompt.BigChar).c)!!.destructured
                assertEquals(a.toInt() + b.toInt(), (s.options[s.answer] as Opt.Num).n)
                assertEquals("进位：$a + $b", carry, a.toInt() % 10 + b.toInt() % 10 >= 10)
                assertTrue(a.toInt() + b.toInt() in 11..20)
            }
            val m = Courses.minus20(r)
            val (a, b) = Regex("(\\d+) － (\\d+)").find((m.prompt as Prompt.BigChar).c)!!.destructured
            assertEquals(a.toInt() - b.toInt(), (m.options[m.answer] as Opt.Num).n)
            val c = Courses.compareSign(r)
            val (x, y) = Regex("(\\d+)\\s+○\\s+(\\d+)").find((c.prompt as Prompt.BigChar).c)!!.destructured
            val want = when { x.toInt() > y.toInt() -> "＞"; x.toInt() < y.toInt() -> "＜"; else -> "＝" }
            assertEquals(want, (c.options[c.answer] as Opt.Text).t)
            val money = Courses.money(r, total = true)
            val sum = (money.prompt as Prompt.Money).items.sum() / 10
            assertEquals("$sum 元", (money.options[money.answer] as Opt.Text).t)
            assertTrue(sum <= 20)
            val clk = Courses.clockHalf(r)
            val p = clk.prompt as Prompt.Clock
            assertEquals(if (p.minute == 30) "${p.hour} 点半" else "${p.hour} 点", (clk.options[clk.answer] as Opt.Text).t)
            assertEquals(clk.options.size, clk.options.map { (it as Opt.Text).t }.toSet().size)
        }
        Courses.WORD_PROBLEMS.forEach { w ->
            val n = Regex("\\d+").findAll(w.q).map { it.value.toInt() }.toList()
            assertEquals(w.q, 2, n.size)
            assertTrue(w.q, w.a == n[0] + n[1] || w.a == n[0] - n[1])
        }
    }
}
