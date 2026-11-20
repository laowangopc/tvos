package com.jianzhuomian.enlighten

import org.json.JSONArray
import kotlin.random.Random

/** 一个字：字、拼音、对应的词、怎么读、图片名 */
data class Hanzi(val c: String, val py: String, val w: String, val say: String, val img: String)

/** 能画出来的形状（数一数、认形状、比多少都用它） */
enum class Shape(val label: String) {
    CIRCLE("圆形"), SQUARE("正方形"), TRIANGLE("三角形"), RECT("长方形"), STAR("星形");

    /** 数东西时的叫法 */
    val thing get() = when (this) {
        CIRCLE -> "圆点"; SQUARE -> "方块"; TRIANGLE -> "三角形"; RECT -> "长方块"; STAR -> "星星"
    }
}

/** 选项卡片上显示什么 */
sealed class Opt {
    data class Char(val c: String) : Opt()
    /** 一个词（英语单词等），字号按长度自动调 */
    data class Text(val t: String) : Opt()
    data class Pic(val img: String, val word: String) : Opt()
    data class Num(val n: Int) : Opt()
    /** count 个同样的形状（比多少时是一组） */
    data class Shapes(val shape: Shape, val color: Int, val count: Int = 1) : Opt()

    /** 选项的读法（焦点移到这个选项上时读出来） */
    val spoken: String get() = when (this) {
        is Char -> c
        is Text -> t
        is Pic -> word
        is Num -> n.toString()
        is Shapes -> if (count == 1) shape.label else "$count 个"
    }
}

/** 题目上方显示什么 */
sealed class Prompt {
    /** 只听声音（大喇叭） */
    object Listen : Prompt()
    data class Picture(val img: String, val word: String) : Prompt()
    /** 大字或单词 */
    data class BigChar(val c: String) : Prompt()
    data class Count(val shape: Shape, val color: Int, val n: Int) : Prompt()
    data class Sum(val a: Int, val b: Int, val shape: Shape, val color: Int) : Prompt()
    object None : Prompt()
}

/**
 * 认识一样新东西的卡片：左边插图，右边大字/单词。
 * top 是大字上面的小字（拼音），caption 是下面的说明（词、中文意思），speak 依次读出来
 */
class Card(val img: String, val big: String, val top: String, val caption: String, val speak: List<String>)

sealed class Step {
    /** 认识一样新东西 */
    class Learn(val card: Card) : Step()

    /**
     * 选一选。speech 是题目的读法；readOnFocus：焦点移到选项上时读出选项
     * （数字题读数字帮孩子认数；听音找字这类题不能读，否则就把答案说出来了）
     */
    class Choice(
        val prompt: Prompt,
        val speech: String,
        val options: List<Opt>,
        val answer: Int,
        val readOnFocus: Boolean = false,
        /** 题目之后再读的一句（英语题：先说「听一听」，再读英语单词） */
        val extra: String? = null,
    ) : Step() {
        val speak: List<String> get() = listOfNotNull(speech, extra)
    }
}

/** 课程里固定会说的话（表扬、鼓励、学完） */
object Phrases {
    val PRAISE = listOf("真棒！", "答对啦！", "你真厉害！", "太好了！")
    const val AGAIN = "再想想"
    fun done(stars: Int) = "学完啦，你得了 $stars 颗星！"

    /**
     * 应用可能说的每一句话。tools/gen_audio.py 按这个清单用 ElevenLabs 生成录音，
     * 打包进 assets/audio；清单以外的话（以后新加的）用电视自带的朗读。
     */
    fun all(courses: List<Course>): List<String> {
        val out = LinkedHashSet<String>(common())
        courses.forEach { out += it.phrases }
        return out.toList()
    }

    /** 每门课都会说的话：打包在应用里 */
    fun common(): List<String> = PRAISE + AGAIN + (1..3).map { done(it) }
}

class Lesson(val id: String, val title: String, val sub: String, val build: (Random) -> List<Step>)

/** phrases：这门课可能说的每一句话（用来生成录音） */
class Course(
    val id: String, val name: String, val desc: String, val color: Int, val lessons: List<Lesson>, val phrases: Set<String>,
    /** 这门课用到的插图（下载课程内容时用） */
    val images: Set<String> = emptySet(),
)

/** 看图认词的课（英语启蒙、认识世界）：一课几样东西，有的课后面还有几道常识题 */
class WordItem(val img: String, val word: String, val zh: String, val say: String)
class Quiz(val q: String, val a: String, val w: List<String>)
class WordLesson(val title: String, val items: List<WordItem>, val quiz: List<Quiz>)
class WordCourse(val id: String, val name: String, val desc: String, val lang: String, val lessons: List<WordLesson>)

/** 所有课程内容（从 assets/course/ 读出来） */
class Content(val hanzi: List<List<Hanzi>>, val words: List<WordCourse>)

object Courses {
    const val HANZI = "hanzi"

    /** 看图认词的课，按首页顺序排（文件在 assets/course/） */
    val WORD_FILES = listOf("english", "world", "animals", "places", "people", "things", "food", "play",
        "habits", "safety", "emotions", "colors", "senses", "opposites", "festivals", "culture")
    const val MATH = "math"

    /** 免费可以学的课数（每门课的前几课），其余是会员课程 */
    const val FREE_LESSONS = 1

    /** 选项的颜色：鲜艳、彼此分得开 */
    val COLORS = intArrayOf(0xFFFF8A5B.toInt(), 0xFF4FB0E8.toInt(), 0xFF4CAF6E.toInt(), 0xFFFFB84B.toInt(), 0xFFB57EDC.toInt(), 0xFFF06292.toInt())

    fun parseHanzi(json: String): List<Hanzi> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Hanzi(o.getString("c"), o.getString("py"), o.getString("w"), o.getString("say"), o.getString("img"))
        }
    }

    fun parseWords(json: String): WordCourse {
        val o = org.json.JSONObject(json)
        val ls = o.getJSONArray("lessons")
        return WordCourse(o.getString("id"), o.getString("name"), o.getString("desc"), o.getString("lang"),
            (0 until ls.length()).map { i ->
                val l = ls.getJSONObject(i)
                val its = l.getJSONArray("items")
                val qs = l.optJSONArray("quiz") ?: JSONArray()
                WordLesson(l.getString("title"),
                    (0 until its.length()).map { j ->
                        val x = its.getJSONObject(j)
                        WordItem(x.getString("img"), x.getString("word"), x.optString("zh"), x.optString("say"))
                    },
                    (0 until qs.length()).map { j ->
                        val q = qs.getJSONObject(j)
                        val w = q.getJSONArray("w")
                        Quiz(q.getString("q"), q.getString("a"), (0 until w.length()).map { w.getString(it) })
                    })
            })
    }

    /** 首页的课程顺序：识字各级、数学启蒙、英语启蒙、认识世界 */
    fun all(c: Content): List<Course> =
        c.hanzi.mapIndexed { i, list -> hanzi(list, i + 1) } + math() + c.words.mapIndexed { i, w -> words(w, COLORS[(i + 2) % COLORS.size]) }

    // ---------------------------------------------------------------- 识字

    /** 第 1 级沿用原来的编号（hanzi），学习进度不丢 */
    fun hanziId(level: Int) = if (level == 1) HANZI else "$HANZI$level"

    fun hanzi(list: List<Hanzi>, level: Int = 1): Course {
        val id = hanziId(level)
        val lessons = list.chunked(5).mapIndexed { i, five ->
            // 干扰项：这一课和前面学过的字
            val pool = list.take((i + 1) * 5)
            Lesson("$id-${i + 1}", "第 ${i + 1} 课", five.joinToString(" ") { it.c }) { rnd -> hanziSteps(five, pool, rnd) }
        }
        val phrases = LinkedHashSet<String>()
        for (h in list) {
            phrases += h.say
            phrases += "找一找，哪个是“${h.c}”？"
            phrases += "这是${h.w}，它是哪个字？"
            phrases += "这个字读“${h.c}”，它是哪张图？"
        }
        return Course(id, "识字 · 第 $level 级", "看图认字、听音找字", COLORS[0], lessons, phrases, list.map { it.img }.toSet())
    }

    fun hanziSteps(five: List<Hanzi>, pool: List<Hanzi>, rnd: Random): List<Step> {
        val out = ArrayList<Step>()
        five.forEach { out += Step.Learn(Card(it.img, it.c, it.py, it.w, listOf(it.say))) }
        // 每个字至少练一次，再多练一个；三种题型轮流
        val targets = five.shuffled(rnd) + five[rnd.nextInt(five.size)]
        targets.forEachIndexed { i, h ->
            // 同音字（比如「木」和「目」都读 mù）不放在一起：只听声音分不出来
            val others = ArrayList<Hanzi>()
            for (x in pool.shuffled(rnd)) {
                if (others.size == 2) break
                if (x.py != h.py && others.none { it.py == x.py }) others += x
            }
            val group = (others + h).shuffled(rnd)
            val ans = group.indexOf(h)
            out += when (i % 3) {
                0 -> Step.Choice(Prompt.Listen, "找一找，哪个是“${h.c}”？", group.map { Opt.Char(it.c) }, ans)
                1 -> Step.Choice(Prompt.Picture(h.img, h.w), "这是${h.w}，它是哪个字？", group.map { Opt.Char(it.c) }, ans)
                else -> Step.Choice(Prompt.BigChar(h.c), "这个字读“${h.c}”，它是哪张图？", group.map { Opt.Pic(it.img, it.w) }, ans)
            }
        }
        return out
    }

    // ---------------------------------------------------------------- 看图认词（英语启蒙、认识世界）

    const val LISTEN_EN = "听一听，是哪张图？"
    const val SAY_EN = "这个用英语怎么说？"

    fun words(w: WordCourse, color: Int): Course {
        val en = w.lang == "en"
        val lessons = w.lessons.mapIndexed { i, l ->
            val pool = w.lessons.take(i + 1).flatMap { it.items }
            val sub = l.items.joinToString(" ") { if (en) it.word else it.word }
            Lesson("${w.id}-${i + 1}", l.title, sub) { rnd -> wordSteps(l, pool, en, rnd) }
        }
        val phrases = LinkedHashSet<String>()
        if (en) { phrases += LISTEN_EN; phrases += SAY_EN }
        for (l in w.lessons) {
            for (it in l.items) {
                phrases += speakOf(it, en)
                if (!en) phrases += "找一找，哪个是${it.word}？"
            }
            l.quiz.forEach { phrases += it.q }
        }
        val images = w.lessons.flatMap { l -> l.items.map { it.img } + l.quiz.flatMap { it.w + it.a } }.toSet()
        return Course(w.id, w.name, w.desc, color, lessons, phrases, images)
    }

    /** 认词卡读什么：英语先读单词再读中文；中文读介绍 */
    fun speakOf(it: WordItem, en: Boolean) = if (en) listOf(it.word, it.zh) else listOf(it.say.ifEmpty { it.word })

    fun wordSteps(l: WordLesson, pool: List<WordItem>, en: Boolean, rnd: Random): List<Step> {
        val out = ArrayList<Step>()
        l.items.forEach { out += Step.Learn(Card(it.img, it.word, "", if (en) it.zh else "", speakOf(it, en))) }
        val targets = l.items.shuffled(rnd) + l.items[rnd.nextInt(l.items.size)]
        targets.forEachIndexed { i, x ->
            // 同一样东西可能在几课里都出现（比如火箭）：按图片去重
            val others = pool.filter { it.img != x.img && it.word != x.word }.distinctBy { it.img }.distinctBy { it.word }.shuffled(rnd).take(2)
            val group = (others + x).shuffled(rnd)
            val ans = group.indexOf(x)
            val pics = group.map { Opt.Pic(it.img, it.word) }
            out += if (!en) {
                Step.Choice(Prompt.Listen, "找一找，哪个是${x.word}？", pics, ans)
            } else when (i % 3) {
                0 -> Step.Choice(Prompt.Listen, LISTEN_EN, pics, ans, extra = x.word)
                // 选项是英语单词：焦点移到上面就读出来，不认识字母也能做
                1 -> Step.Choice(Prompt.Picture(x.img, x.word), SAY_EN, group.map { Opt.Text(it.word) }, ans, readOnFocus = true)
                else -> Step.Choice(Prompt.BigChar(x.word), x.word, pics, ans)
            }
        }
        // 常识题（认识世界）：放在最后
        val byImg = pool.associateBy { it.img }
        for (q in l.quiz.shuffled(rnd)) {
            val group = (q.w + q.a).shuffled(rnd)
            out += Step.Choice(Prompt.Listen, q.q, group.map { Opt.Pic(it, byImg[it]?.word ?: it) }, group.indexOf(q.a))
        }
        return out
    }

    // ---------------------------------------------------------------- 数学启蒙

    fun math(): Course = Course(MATH, "数学启蒙", "数一数、认数字、认形状", COLORS[1], mathLessons(), mathPhrases())

    private fun mathPhrases(): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in 1..10) { out += n.toString(); out += "找一找，哪个是 $n？" }
        for (s in Shape.values()) { out += "数一数，有几个${s.thing}？"; out += "哪个是${s.label}？" }
        out += "哪边多？"; out += "哪边少？"
        for (a in 1..9) for (b in 1..(10 - a)) out += "$a 加 $b 等于几？"
        return out
    }

    private fun mathLessons() = listOf(
        Lesson("$MATH-1", "数一数", "1 到 5") { r -> List(8) { count(1..5, r) } },
        Lesson("$MATH-2", "认数字", "1 到 10") { r -> List(8) { findNumber(r) } },
        Lesson("$MATH-3", "数一数", "6 到 10") { r -> List(8) { count(6..10, r) } },
        Lesson("$MATH-4", "认形状", "圆形、三角形……") { r -> List(8) { findShape(r) } },
        Lesson("$MATH-5", "比多少", "哪边多，哪边少") { r -> List(8) { compare(r) } },
        Lesson("$MATH-6", "加一加", "10 以内") { r -> List(8) { add(r) } },
    )

    private fun color(r: Random) = COLORS[r.nextInt(COLORS.size)]

    /** 三个不同的数字选项，答案在 range 里 */
    private fun numbers(n: Int, range: IntRange, r: Random): Pair<List<Opt>, Int> {
        val pool = (maxOf(1, range.first - 1)..minOf(10, range.last + 1)).filter { it != n }.shuffled(r).take(2)
        val nums = (pool + n).shuffled(r)
        return nums.map { Opt.Num(it) } to nums.indexOf(n)
    }

    fun count(range: IntRange, r: Random): Step.Choice {
        val n = range.random(r)
        val s = listOf(Shape.CIRCLE, Shape.STAR, Shape.TRIANGLE, Shape.SQUARE).random(r)
        val (opts, ans) = numbers(n, range, r)
        return Step.Choice(Prompt.Count(s, color(r), n), "数一数，有几个${s.thing}？", opts, ans, readOnFocus = true)
    }

    fun findNumber(r: Random): Step.Choice {
        val n = r.nextInt(1, 11)
        val (opts, ans) = numbers(n, 1..10, r)
        return Step.Choice(Prompt.Listen, "找一找，哪个是 $n？", opts, ans)
    }

    fun findShape(r: Random): Step.Choice {
        val group = Shape.values().toList().shuffled(r).take(3)
        val target = group[r.nextInt(3)]
        val c = color(r)
        return Step.Choice(Prompt.None, "哪个是${target.label}？", group.map { Opt.Shapes(it, c) }, group.indexOf(target))
    }

    fun compare(r: Random): Step.Choice {
        val a = r.nextInt(1, 9)
        var b = r.nextInt(1, 9)
        while (b == a) b = r.nextInt(1, 9)
        val s = listOf(Shape.CIRCLE, Shape.STAR, Shape.SQUARE).random(r)
        val more = r.nextBoolean()
        val opts = listOf(Opt.Shapes(s, COLORS[1], a), Opt.Shapes(s, COLORS[0], b))
        val ans = if (more == (a > b)) 0 else 1
        return Step.Choice(Prompt.None, if (more) "哪边多？" else "哪边少？", opts, ans)
    }

    fun add(r: Random): Step.Choice {
        val a = r.nextInt(1, 10)
        val b = r.nextInt(1, 11 - a)
        val (opts, ans) = numbers(a + b, 2..10, r)
        return Step.Choice(Prompt.Sum(a, b, Shape.CIRCLE, color(r)), "$a 加 $b 等于几？", opts, ans, readOnFocus = true)
    }
}
