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
    /** 一张钱（按角算） */
    data class Money(val jiao: Int) : Opt()

    /** 选项的读法（焦点移到这个选项上时读出来） */
    val spoken: String get() = when (this) {
        is Char -> c
        is Text -> t
        is Pic -> word
        is Num -> n.toString()
        is Shapes -> if (count == 1) shape.label else "$count 个"
        is Money -> MoneyView.name(jiao)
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
    /** 减法：a 个形状，最后 b 个划掉 */
    data class Minus(val a: Int, val b: Int, val shape: Shape, val color: Int) : Prompt()
    /** 找规律：一排形状，最后一个是问号 */
    data class Pattern(val items: List<Opt.Shapes>) : Prompt()
    /** 认钟表：整点、半点 */
    data class Clock(val hour: Int, val minute: Int = 0) : Prompt()
    /** 几张钱（按角算） */
    data class Money(val items: List<Int>) : Prompt()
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

    /** 读一首古诗：左边插图，右边整首诗（带拼音），一句一句读 */
    class Poem(val poem: com.jianzhuomian.enlighten.Poem) : Step() {
        val speak: List<String> get() = listOf(poem.intro) + poem.lines
    }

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
    fun common(): List<String> = PRAISE + AGAIN + (1..3).map { done(it) } + Rewards.phrases() + Strokes.phrases() + Games.phrases()
}

/**
 * 一课。cover：地图上这一关显示的插图；review：闯关复习课（题多、选项多，全对才三颗星）
 */
class Lesson(
    val id: String, val title: String, val sub: String,
    val cover: String? = null, val review: Boolean = false,
    val build: (Random) -> List<Step>,
)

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

/** 拼音：p 拼音，r 读法（呼读音），w 例词，ch 例词里的那个字，py 例词拼音，img 插图 */
class PinyinItem(val p: String, val r: String, val w: String, val ch: String, val py: String, val img: String)
/** kind：声母 / 韵母 */
class PinyinLesson(val title: String, val kind: String, val items: List<PinyinItem>)

/** 一首古诗：每句一行，py 是每句的拼音（空格分开，一个字一个） */
class Poem(val id: String, val title: String, val dynasty: String, val author: String,
           val lines: List<String>, val py: List<String>, val img: String) {
    /** 读诗之前先读题目和作者 */
    val intro get() = "$title，${dynasty}代，$author"
}

/** 所有课程内容（从 assets/course/ 读出来） */
class Content(
    val hanzi: List<List<Hanzi>>, val words: List<WordCourse>,
    val pinyin: List<PinyinLesson> = emptyList(), val poems: List<Poem> = emptyList(),
    val englishPlus: List<EnLesson> = emptyList(),
)

/** 英语进阶：字母课（字母、单词、中文、图）和句子课（英文句子、中文、图） */
class EnLetter(val letter: String, val word: String, val zh: String, val img: String)
class EnSentence(val en: String, val zh: String, val img: String)
class EnLesson(val title: String, val letters: List<EnLetter>, val sentences: List<EnSentence>)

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

    fun parsePinyin(json: String): List<PinyinLesson> {
        val ls = org.json.JSONObject(json).getJSONArray("lessons")
        return (0 until ls.length()).map { i ->
            val l = ls.getJSONObject(i)
            val its = l.getJSONArray("items")
            PinyinLesson(l.getString("title"), l.getString("kind"), (0 until its.length()).map { j ->
                val x = its.getJSONObject(j)
                PinyinItem(x.getString("p"), x.getString("r"), x.getString("w"), x.getString("ch"), x.getString("py"), x.getString("img"))
            })
        }
    }

    fun parsePoems(json: String): List<Poem> {
        val ps = org.json.JSONObject(json).getJSONArray("poems")
        fun strs(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
        return (0 until ps.length()).map { i ->
            val o = ps.getJSONObject(i)
            Poem(o.getString("id"), o.getString("title"), o.getString("dynasty"), o.getString("author"),
                strs(o.getJSONArray("lines")), strs(o.getJSONArray("py")), o.getString("img"))
        }
    }

    /** 首页的课程顺序：识字各级、拼音、数学、古诗、看图认词的各门课 */
    fun all(c: Content): List<Course> =
        c.hanzi.mapIndexed { i, list -> hanzi(list, i + 1, c.hanzi.take(i).flatten()) } +
            listOfNotNull(if (c.pinyin.isEmpty()) null else pinyin(c.pinyin, c.hanzi.firstOrNull().orEmpty())) +
            math() + math2() +
            listOfNotNull(if (c.poems.isEmpty()) null else poems(c.poems)) +
            c.words.flatMapIndexed { i, w ->
                // 英语进阶排在英语启蒙后面
                listOf(words(w, COLORS[(i + 2) % COLORS.size])) +
                    if (w.id == "english" && c.englishPlus.isNotEmpty()) listOf(englishPlus(c.englishPlus)) else emptyList()
            }

    fun parseEnglishPlus(json: String): List<EnLesson> {
        val ls = org.json.JSONObject(json).getJSONArray("lessons")
        return (0 until ls.length()).map { i ->
            val l = ls.getJSONObject(i)
            val its = l.getJSONArray("items")
            val objs = (0 until its.length()).map { its.getJSONObject(it) }
            if (l.getString("kind") == "letters")
                EnLesson(l.getString("title"), objs.map { EnLetter(it.getString("letter"), it.getString("word"), it.getString("zh"), it.getString("img")) }, emptyList())
            else
                EnLesson(l.getString("title"), emptyList(), objs.map { EnSentence(it.getString("en"), it.getString("zh"), it.getString("img")) })
        }
    }

    /** 每学完几课插一个闯关复习 */
    const val REVIEW_EVERY = 3
    const val REVIEW_QUESTIONS = 10

    /** 前面每 [REVIEW_EVERY] 课后面插一个复习课（课程编号不变，学习进度不丢） */
    private fun withReviews(id: String, lessons: List<Lesson>, review: (k: Int, group: List<Int>) -> Lesson): List<Lesson> {
        val out = ArrayList<Lesson>()
        lessons.forEachIndexed { i, l ->
            out += l
            if ((i + 1) % REVIEW_EVERY == 0) out += review((i + 1) / REVIEW_EVERY, (i + 1 - REVIEW_EVERY..i).toList())
        }
        return out
    }

    /** 选项个数：前两课 3 个，后面 4 个 */
    fun optionCount(lessonIndex: Int) = if (lessonIndex < 2) 3 else 4

    // ---------------------------------------------------------------- 识字

    /** 第 1 级沿用原来的编号（hanzi），学习进度不丢 */
    fun hanziId(level: Int) = if (level == 1) HANZI else "$HANZI$level"

    /** 形近字：放在一起做干扰项，要看清楚才分得开 */
    val LOOKALIKE = listOf("日目田白百自", "人入大天太夫", "木本禾米术", "土士工王", "口日中回", "牛午", "手毛", "山出",
        "月用", "儿几", "鸟马乌", "鱼角", "叶吐", "虫中", "门问们", "火灭", "云去", "爸把", "妈吗", "哥歌", "跑抱", "跳挑",
        "看着", "吃乞", "推堆", "拉啦", "睡垂", "坐座", "走赶", "画面", "笑竺", "哭器")

    fun lookalikes(c: String): Set<String> = LOOKALIKE.filter { c in it }.flatMap { g -> g.map { it.toString() } }.toSet() - c

    /**
     * earlier：前面几级学过的字（也可以当干扰项，尤其是形近字）
     */
    fun hanzi(list: List<Hanzi>, level: Int = 1, earlier: List<Hanzi> = emptyList()): Course {
        val id = hanziId(level)
        val chunks = list.chunked(5)
        val plain = chunks.mapIndexed { i, five ->
            // 干扰项：前面几级 + 这一课和前面学过的字
            val pool = earlier + list.take((i + 1) * 5)
            Lesson("$id-${i + 1}", "第 ${i + 1} 课", five.joinToString(" ") { it.c }, cover = five[0].img) { rnd ->
                hanziSteps(five, pool, rnd, optionCount(i))
            }
        }
        val lessons = withReviews(id, plain) { k, group ->
            val chars = group.flatMap { chunks[it] }
            val pool = earlier + list.take((group.last() + 1) * 5)
            Lesson("$id-r$k", "闯关复习 $k", chars.joinToString("") { it.c }, cover = "review_chest", review = true) { rnd ->
                hanziReview(chars, pool, rnd)
            }
        }
        val phrases = LinkedHashSet<String>()
        for (h in list) {
            phrases += h.say
            phrases += "找一找，哪个是“${h.c}”？"
            phrases += "这是${h.w}，它是哪个字？"
            phrases += "这个字读“${h.c}”，它是哪张图？"
        }
        return Course(id, "识字 · 第 $level 级", "看图认字、听音找字", COLORS[0], lessons, phrases,
            (list + earlier).map { it.img }.toSet() + "review_chest")
    }

    /** 选干扰项：先放形近字，再随机；同音字不放在一起（只听声音分不出来） */
    private fun hanziGroup(h: Hanzi, pool: List<Hanzi>, n: Int, rnd: Random): List<Hanzi> {
        val near = lookalikes(h.c)
        val candidates = pool.filter { it.c != h.c }.distinctBy { it.c }.shuffled(rnd).sortedByDescending { it.c in near }
        val others = ArrayList<Hanzi>()
        for (x in candidates) {
            if (others.size == n - 1) break
            if (x.py != h.py && others.none { it.py == x.py }) others += x
        }
        return (others + h).shuffled(rnd)
    }

    private fun hanziChoice(h: Hanzi, pool: List<Hanzi>, n: Int, type: Int, rnd: Random): Step.Choice {
        val group = hanziGroup(h, pool, n, rnd)
        val ans = group.indexOf(h)
        return when (type % 3) {
            0 -> Step.Choice(Prompt.Listen, "找一找，哪个是“${h.c}”？", group.map { Opt.Char(it.c) }, ans)
            1 -> Step.Choice(Prompt.Picture(h.img, h.w), "这是${h.w}，它是哪个字？", group.map { Opt.Char(it.c) }, ans)
            else -> Step.Choice(Prompt.BigChar(h.c), "这个字读“${h.c}”，它是哪张图？", group.map { Opt.Pic(it.img, it.w) }, ans)
        }
    }

    fun hanziSteps(five: List<Hanzi>, pool: List<Hanzi>, rnd: Random, options: Int = 3): List<Step> {
        val out = ArrayList<Step>()
        five.forEach { out += Step.Learn(Card(it.img, it.c, it.py, it.w, listOf(it.say))) }
        // 每个字至少练一次，再多练一个；三种题型轮流
        val targets = five.shuffled(rnd) + five[rnd.nextInt(five.size)]
        targets.forEachIndexed { i, h -> out += hanziChoice(h, pool, options, i, rnd) }
        return out
    }

    /** 闯关复习：不再认字，直接考；每个字都考到，题型打乱，4 个选项 */
    fun hanziReview(chars: List<Hanzi>, pool: List<Hanzi>, rnd: Random): List<Step> {
        val targets = (chars.shuffled(rnd) + chars.shuffled(rnd)).take(maxOf(REVIEW_QUESTIONS, chars.size))
        return targets.mapIndexed { i, h -> hanziChoice(h, pool, 4, i + rnd.nextInt(3), rnd) }
    }

    // ---------------------------------------------------------------- 看图认词（英语启蒙、认识世界）

    const val LISTEN_EN = "听一听，是哪张图？"
    const val SAY_EN = "这个用英语怎么说？"

    /** 猜一猜：只说特点不说名字（「斑马，身上黑白条纹」→「身上黑白条纹，是哪个？」） */
    fun riddle(it: WordItem): String? {
        val desc = it.say.substringAfter("，", "").trim()
        return if (desc.isEmpty() || desc.startsWith(it.word)) null else "$desc，是哪个？"
    }

    fun words(w: WordCourse, color: Int): Course {
        val en = w.lang == "en"
        val plain = w.lessons.mapIndexed { i, l ->
            val pool = w.lessons.take(i + 1).flatMap { it.items }
            val sub = l.items.joinToString(" ") { it.word }
            Lesson("${w.id}-${i + 1}", l.title, sub, cover = l.items[0].img) { rnd -> wordSteps(l, pool, en, rnd, optionCount(i)) }
        }
        val lessons = withReviews(w.id, plain) { k, group ->
            val items = group.flatMap { w.lessons[it].items }
            val pool = w.lessons.take(group.last() + 1).flatMap { it.items }
            Lesson("${w.id}-r$k", "闯关复习 $k", group.joinToString("、") { w.lessons[it].title }, cover = "review_chest", review = true) { rnd ->
                wordReview(items, pool, en, rnd)
            }
        }
        val phrases = LinkedHashSet<String>()
        if (en) { phrases += LISTEN_EN; phrases += SAY_EN }
        for (l in w.lessons) {
            for (it in l.items) {
                phrases += speakOf(it, en)
                if (!en) { phrases += "找一找，哪个是${it.word}？"; riddle(it)?.let { r -> phrases += r } }
            }
            l.quiz.forEach { phrases += it.q }
        }
        val images = w.lessons.flatMap { l -> l.items.map { it.img } + l.quiz.flatMap { it.w + it.a } }.toSet() + "review_chest"
        return Course(w.id, w.name, w.desc, color, lessons, phrases, images)
    }

    /** 认词卡读什么：英语先读单词再读中文；中文读介绍 */
    fun speakOf(it: WordItem, en: Boolean) = if (en) listOf(it.word, it.zh) else listOf(it.say.ifEmpty { it.word })

    private fun wordChoice(x: WordItem, pool: List<WordItem>, en: Boolean, n: Int, type: Int, rnd: Random): Step.Choice {
        // 同一样东西可能在几课里都出现（比如火箭）：按图片去重
        val others = pool.filter { it.img != x.img && it.word != x.word }.distinctBy { it.img }.distinctBy { it.word }.shuffled(rnd).take(n - 1)
        val group = (others + x).shuffled(rnd)
        val ans = group.indexOf(x)
        val pics = group.map { Opt.Pic(it.img, it.word) }
        return if (!en) {
            // 一半听名字找图，一半只听特点猜（更难）
            val r = riddle(x)
            if (type % 2 == 1 && r != null) Step.Choice(Prompt.Listen, r, pics, ans)
            else Step.Choice(Prompt.Listen, "找一找，哪个是${x.word}？", pics, ans)
        } else when (type % 3) {
            0 -> Step.Choice(Prompt.Listen, LISTEN_EN, pics, ans, extra = x.word)
            // 选项是英语单词：焦点移到上面就读出来，不认识字母也能做
            1 -> Step.Choice(Prompt.Picture(x.img, x.word), SAY_EN, group.map { Opt.Text(it.word) }, ans, readOnFocus = true)
            else -> Step.Choice(Prompt.BigChar(x.word), x.word, pics, ans)
        }
    }

    fun wordSteps(l: WordLesson, pool: List<WordItem>, en: Boolean, rnd: Random, options: Int = 3): List<Step> {
        val out = ArrayList<Step>()
        l.items.forEach { out += Step.Learn(Card(it.img, it.word, "", if (en) it.zh else "", speakOf(it, en))) }
        val targets = l.items.shuffled(rnd) + l.items[rnd.nextInt(l.items.size)]
        targets.forEachIndexed { i, x -> out += wordChoice(x, pool, en, options, i, rnd) }
        // 常识题（认识世界）：放在最后
        val byImg = pool.associateBy { it.img }
        for (q in l.quiz.shuffled(rnd)) {
            val group = (q.w + q.a).shuffled(rnd)
            out += Step.Choice(Prompt.Listen, q.q, group.map { Opt.Pic(it, byImg[it]?.word ?: it) }, group.indexOf(q.a))
        }
        return out
    }

    /** 闯关复习：前几课的东西混在一起考，4 个选项 */
    fun wordReview(items: List<WordItem>, pool: List<WordItem>, en: Boolean, rnd: Random): List<Step> {
        val distinct = items.distinctBy { it.img }
        val targets = (distinct.shuffled(rnd) + distinct.shuffled(rnd)).take(maxOf(REVIEW_QUESTIONS, minOf(distinct.size, 15)))
        return targets.mapIndexed { i, x -> wordChoice(x, pool, en, minOf(4, pool.distinctBy { it.img }.size), i + rnd.nextInt(3), rnd) }
    }

    // ---------------------------------------------------------------- 数学启蒙

    fun math(): Course = Course(MATH, "数学启蒙", "数一数、加减法、找规律、认钟表", COLORS[1], mathLessons(), mathPhrases(), setOf("review_chest"))

    private fun mathPhrases(): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in 1..20) out += n.toString()
        for (n in 1..10) out += "找一找，哪个是 $n？"
        for (s in Shape.values()) { out += "数一数，有几个${s.thing}？"; out += "哪个是${s.label}？" }
        out += "哪边多？"; out += "哪边少？"; out += BIGGEST; out += SMALLEST; out += NEXT; out += WHAT_TIME
        for (a in 1..9) for (b in 1..(10 - a)) out += "$a 加 $b 等于几？"
        for (a in 2..10) for (b in 1 until a) out += "$a 减 $b 等于几？"
        for (h in 1..12) out += "$h 点"
        return out
    }

    const val BIGGEST = "哪个数最大？"
    const val SMALLEST = "哪个数最小？"
    const val NEXT = "接下来是哪个？"
    const val WHAT_TIME = "现在是几点？"

    private class MathLesson(val title: String, val sub: String, val gen: (Random) -> Step.Choice)

    private val MATH_LESSONS = listOf(
        MathLesson("数一数", "1 到 5") { count(1..5, it) },
        MathLesson("认数字", "1 到 10") { findNumber(it) },
        MathLesson("数一数", "6 到 10") { count(6..10, it) },
        MathLesson("认形状", "圆形、三角形……") { findShape(it) },
        MathLesson("比多少", "哪边多，哪边少") { compare(it) },
        MathLesson("加一加", "10 以内") { add(it) },
        MathLesson("数一数", "11 到 20") { count(11..20, it) },
        MathLesson("比大小", "哪个数最大") { biggest(it) },
        MathLesson("减一减", "10 以内") { minus(it) },
        MathLesson("找规律", "接下来是哪个") { pattern(it) },
        MathLesson("认钟表", "几点了") { clock(it) },
        MathLesson("算一算", "加法和减法") { if (it.nextBoolean()) add(it, 4) else minus(it, 4) },
    )

    private fun mathLessons(): List<Lesson> {
        val plain = MATH_LESSONS.mapIndexed { i, m -> Lesson("$MATH-${i + 1}", m.title, m.sub) { r -> List(8) { m.gen(r) } } }
        return withReviews(MATH, plain) { k, group ->
            val gens = group.map { MATH_LESSONS[it].gen }
            Lesson("$MATH-r$k", "闯关复习 $k", group.joinToString("、") { MATH_LESSONS[it].title }, cover = "review_chest", review = true) { r ->
                List(REVIEW_QUESTIONS) { gens[it % gens.size](r) }.shuffled(r)
            }
        }
    }

    private fun color(r: Random) = COLORS[r.nextInt(COLORS.size)]

    /** 几个不同的数字选项（默认 3 个），答案是 n，其余在答案附近 */
    private fun numbers(n: Int, range: IntRange, r: Random, count: Int = 3, max: Int = 20): Pair<List<Opt>, Int> {
        val pool = (maxOf(1, range.first - 2)..minOf(max, range.last + 2)).filter { it != n }.shuffled(r).take(count - 1)
        val nums = (pool + n).shuffled(r)
        return nums.map { Opt.Num(it) } to nums.indexOf(n)
    }

    fun count(range: IntRange, r: Random): Step.Choice {
        val n = range.random(r)
        val s = listOf(Shape.CIRCLE, Shape.STAR, Shape.TRIANGLE, Shape.SQUARE).random(r)
        val (opts, ans) = numbers(n, range, r, if (range.last > 10) 4 else 3)
        return Step.Choice(Prompt.Count(s, color(r), n), "数一数，有几个${s.thing}？", opts, ans, readOnFocus = true)
    }

    fun findNumber(r: Random): Step.Choice {
        val n = r.nextInt(1, 11)
        val (opts, ans) = numbers(n, 1..10, r, max = 10)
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

    fun add(r: Random, options: Int = 3): Step.Choice {
        val a = r.nextInt(1, 10)
        val b = r.nextInt(1, 11 - a)
        val (opts, ans) = numbers(a + b, 2..10, r, options, max = 12)
        return Step.Choice(Prompt.Sum(a, b, Shape.CIRCLE, color(r)), "$a 加 $b 等于几？", opts, ans, readOnFocus = true)
    }

    fun minus(r: Random, options: Int = 3): Step.Choice {
        val a = r.nextInt(2, 11)
        val b = r.nextInt(1, a)
        val (opts, ans) = numbers(a - b, 1 until a, r, options, max = 10)
        return Step.Choice(Prompt.Minus(a, b, Shape.CIRCLE, color(r)), "$a 减 $b 等于几？", opts, ans, readOnFocus = true)
    }

    /** 三个不同的数（1～20），问最大或最小 */
    fun biggest(r: Random): Step.Choice {
        val nums = (1..20).shuffled(r).take(3)
        val big = r.nextBoolean()
        val ans = nums.indexOf(if (big) nums.max() else nums.min())
        return Step.Choice(Prompt.None, if (big) BIGGEST else SMALLEST, nums.map { Opt.Num(it) }, ans, readOnFocus = true)
    }

    /** 找规律：ABAB、AAB、ABC 三种，给 5 个，问第 6 个 */
    fun pattern(r: Random): Step.Choice {
        val units = Shape.values().toList().shuffled(r).zip(COLORS.toList().shuffled(r)).take(3).map { (s, c) -> Opt.Shapes(s, c) }
        val rule = when (r.nextInt(3)) { 0 -> listOf(0, 1); 1 -> listOf(0, 0, 1); else -> listOf(0, 1, 2) }
        val seq = List(6) { units[rule[it % rule.size]] }
        val answer = seq[5]
        val group = (units.filter { it != answer }.take(2) + answer).shuffled(r)
        return Step.Choice(Prompt.Pattern(seq.take(5)), NEXT, group, group.indexOf(answer))
    }

    fun clock(r: Random): Step.Choice {
        val hours = (1..12).shuffled(r).take(3)
        val h = hours[0]
        val opts = hours.shuffled(r)
        return Step.Choice(Prompt.Clock(h), WHAT_TIME, opts.map { Opt.Text("$it 点") }, opts.indexOf(h), readOnFocus = true)
    }

    // ---------------------------------------------------------------- 拼音

    const val PINYIN = "pinyin"
    const val PINYIN_PIC = "看一看，这个拼音配哪张图？"
    const val SPELL_READ = "这个拼音读什么？是哪个字？"

    /** 拼音卡片读什么：「玻，菠萝的菠」 */
    fun pinyinSay(x: PinyinItem) = "${x.r}，${x.w}的${x.ch}"
    fun pinyinFind(x: PinyinItem) = "找一找，哪个是“${x.r}”？"
    fun pinyinPic(x: PinyinItem, kind: String) = "${x.w}的“${x.ch}”，是哪个$kind？"
    fun spellAsk(h: Hanzi) = "“${h.c}”的拼音是哪个？"

    /** 长得像、容易看错的拼音：放在一起做干扰项 */
    val PINYIN_LOOKALIKE = listOf(setOf("b", "d", "p", "q"), setOf("m", "n"), setOf("f", "t"), setOf("u", "n", "ü"),
        setOf("ie", "ei"), setOf("ui", "iu"), setOf("an", "ang"), setOf("en", "eng"), setOf("in", "ing"), setOf("un", "ün"),
        setOf("zh", "z"), setOf("ch", "c"), setOf("sh", "s"), setOf("ao", "ou"))

    private val INITIALS = listOf("zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h", "j", "q", "x", "r", "z", "c", "s", "y", "w")

    /** 音节拆成声母 + 韵母：shān → sh + ān（没有声母的直接返回） */
    fun splitSyllable(py: String): String {
        val ini = INITIALS.firstOrNull { py.startsWith(it) && py.length > it.length } ?: return py
        return "$ini + ${py.removePrefix(ini)}"
    }

    private val TONES = listOf("āáǎà", "ōóǒò", "ēéěè", "īíǐì", "ūúǔù", "ǖǘǚǜ")

    /** 同一个音节换一个声调（考声调：shān 和 shàn） */
    fun otherTone(py: String, r: Random): String? {
        for ((i, ch) in py.withIndex()) {
            val g = TONES.firstOrNull { ch in it } ?: continue
            val other = g.filter { it != ch }.random(r)
            return py.substring(0, i) + other + py.substring(i + 1)
        }
        return null
    }

    /** 一课的内容：先认，再出题。ask(随机数, 第几题) 出一道题；闯关复习把几课的 ask 混在一起 */
    private class LessonUnit(val title: String, val sub: String, val cover: String, val learn: List<Step>, val questions: Int,
                       val ask: (Random, Int) -> Step.Choice)

    private fun unitLessons(id: String, units: List<LessonUnit>): List<Lesson> {
        val plain = units.mapIndexed { i, u ->
            Lesson("$id-${i + 1}", u.title, u.sub, cover = u.cover) { r -> u.learn + List(u.questions) { k -> u.ask(r, k) } }
        }
        return withReviews(id, plain) { k, group ->
            Lesson("$id-r$k", "闯关复习 $k", group.joinToString("、") { units[it].title }, cover = "review_chest", review = true) { r ->
                List(REVIEW_QUESTIONS) { q -> units[group[q % group.size]].ask(r, q + r.nextInt(3)) }.shuffled(r)
            }
        }
    }

    /** spell：拼一拼用的字（识字第 1 级前 20 个，图和读音都有了） */
    fun pinyin(lessons: List<PinyinLesson>, spell: List<Hanzi>): Course {
        val units = ArrayList<LessonUnit>()
        lessons.forEachIndexed { i, l ->
            val pool = lessons.take(i + 1).flatMap { it.items }
            val n = optionCount(i)
            units += LessonUnit(l.title, l.items.joinToString(" ") { it.p }, l.items[0].img,
                l.items.map { Step.Learn(Card(it.img, it.p, "", "${it.w}  ${it.py}", listOf(pinyinSay(it)))) },
                l.items.size * 2) { r, k -> pinyinChoice(l.items[k % l.items.size], l.kind, pool, n, k / l.items.size + k, r) }
        }
        val chars = spell.filter { it.c.length == 1 && ' ' !in it.py }.take(20)
        chars.chunked(5).forEachIndexed { i, five ->
            val pool = chars.take((i + 1) * 5)
            units += LessonUnit("拼一拼 ${i + 1}", five.joinToString(" ") { it.py }, five[0].img,
                five.map { Step.Learn(Card(it.img, it.py, splitSyllable(it.py), "${it.c}  ${it.w}", listOf(it.say))) },
                8) { r, k -> spellChoice(five[k % five.size], pool, 4, k / five.size + k, r) }
        }
        val phrases = LinkedHashSet<String>()
        phrases += PINYIN_PIC; phrases += SPELL_READ
        for (l in lessons) for (x in l.items) { phrases += pinyinSay(x); phrases += pinyinFind(x); phrases += pinyinPic(x, l.kind) }
        for (h in chars) { phrases += h.say; phrases += spellAsk(h) }
        val images = lessons.flatMap { l -> l.items.map { it.img } }.toSet() + chars.map { it.img } + "review_chest"
        return Course(PINYIN, "拼音乐园", "声母、韵母、拼一拼", COLORS[4], unitLessons(PINYIN, units), phrases, images)
    }

    private fun pinyinChoice(x: PinyinItem, kind: String, pool: List<PinyinItem>, n: Int, type: Int, r: Random): Step.Choice {
        val near = PINYIN_LOOKALIKE.filter { x.p in it }.flatten().toSet()
        val others = pool.filter { it.p != x.p && it.r != x.r && it.img != x.img }.distinctBy { it.r }
            .shuffled(r).sortedByDescending { it.p in near }.take(n - 1)
        val group = (others + x).shuffled(r)
        val ans = group.indexOf(x)
        return when (type % 3) {
            0 -> Step.Choice(Prompt.Listen, pinyinFind(x), group.map { Opt.Text(it.p) }, ans)
            1 -> Step.Choice(Prompt.Picture(x.img, x.w), pinyinPic(x, kind), group.map { Opt.Text(it.p) }, ans)
            else -> Step.Choice(Prompt.BigChar(x.p), PINYIN_PIC, group.map { Opt.Pic(it.img, it.w) }, ans)
        }
    }

    private fun spellChoice(h: Hanzi, pool: List<Hanzi>, n: Int, type: Int, r: Random): Step.Choice {
        return if (type % 2 == 0) {
            // 看图选拼音：一个干扰项是同一个音节换声调
            val wrong = LinkedHashSet<String>()
            otherTone(h.py, r)?.let { wrong += it }
            pool.map { it.py }.filter { it != h.py }.shuffled(r).forEach { if (wrong.size < n - 1) wrong += it }
            val group = (wrong.toList().take(n - 1) + h.py).shuffled(r)
            Step.Choice(Prompt.Picture(h.img, h.w), spellAsk(h), group.map { Opt.Text(it) }, group.indexOf(h.py))
        } else {
            val others = pool.filter { it.c != h.c && it.py != h.py }.distinctBy { it.c }.shuffled(r).take(n - 1)
            val group = (others + h).shuffled(r)
            Step.Choice(Prompt.BigChar(h.py), SPELL_READ, group.map { Opt.Char(it.c) }, group.indexOf(h))
        }
    }

    // ---------------------------------------------------------------- 古诗

    const val POEMS = "poems"
    const val NEXT_LINE = "下一句是什么？"
    const val PIC_TITLE = "这幅图说的是哪首诗？"
    const val LISTEN_PIC = "听一听，这句诗说的是哪幅图？"
    fun whoWrote(p: Poem) = "《${p.title}》是谁写的？"

    /** 两首诗一课 */
    fun poems(all: List<Poem>): Course {
        val authors = all.map { it.author }.distinct()
        val units = all.chunked(2).mapIndexed { i, two ->
            val pool = all.take((i + 1) * 2)
            LessonUnit(two.joinToString("、") { it.title }, two.joinToString("  ") { "${it.dynasty} · ${it.author}" }, two[0].img,
                two.map { Step.Poem(it) }, 10) { r, k -> poemChoice(two[k % two.size], pool, authors, k / two.size + k, r) }
        }
        val phrases = LinkedHashSet<String>()
        phrases += NEXT_LINE; phrases += PIC_TITLE; phrases += LISTEN_PIC
        for (p in all) {
            phrases += p.intro; phrases += p.lines; phrases += p.title; phrases += whoWrote(p)
        }
        phrases += authors
        return Course(POEMS, "古诗启蒙", "读古诗、接下句、看图猜诗", COLORS[5], unitLessons(POEMS, units), phrases,
            all.map { it.img }.toSet() + "review_chest")
    }

    private fun poemChoice(p: Poem, pool: List<Poem>, authors: List<String>, type: Int, r: Random): Step.Choice {
        val n = minOf(4, pool.size)
        return when (type % 4) {
            // 接下句（出得最多）：干扰项尽量字数一样
            0, 2 -> {
                val i = r.nextInt(p.lines.size - 1)
                val answer = p.lines[i + 1]
                val lines = pool.flatMap { it.lines }.distinct().filter { it != answer && it != p.lines[i] }.shuffled(r)
                    .sortedByDescending { it.length == answer.length }.take(3)
                val group = (lines + answer).shuffled(r)
                Step.Choice(Prompt.BigChar(p.lines[i]), p.lines[i], group.map { Opt.Text(it) }, group.indexOf(answer),
                    readOnFocus = true, extra = NEXT_LINE)
            }
            1 -> if (r.nextBoolean()) {
                val group = (pool.filter { it != p }.shuffled(r).take(n - 1) + p).shuffled(r)
                Step.Choice(Prompt.Picture(p.img, p.title), PIC_TITLE, group.map { Opt.Text(it.title) }, group.indexOf(p), readOnFocus = true)
            } else {
                val group = (pool.filter { it != p }.shuffled(r).take(n - 1) + p).shuffled(r)
                Step.Choice(Prompt.Listen, LISTEN_PIC, group.map { Opt.Pic(it.img, it.title) }, group.indexOf(p), extra = p.lines.random(r))
            }
            else -> {
                val group = (authors.filter { it != p.author }.shuffled(r).take(3) + p.author).shuffled(r)
                Step.Choice(Prompt.Picture(p.img, p.title), whoWrote(p), group.map { Opt.Text(it) }, group.indexOf(p.author), readOnFocus = true)
            }
        }
    }

    // ---------------------------------------------------------------- 英语进阶：字母、句子、跟读

    const val ENGLISH_PLUS = "english2"
    const val FOLLOW_ME = "跟我读"
    const val WHICH_LETTER = "听一听，是哪个字母？"
    const val FIRST_LETTER = "这个单词是哪个字母开头的？"
    const val STARTS_WITH = "哪个是这个字母开头的？"
    const val WHICH_SENTENCE = "哪句话说的是这张图？"

    /** 字母卡读什么：「A, A is for apple.」；X 在单词里面：「X, X is in fox.」 */
    fun letterSay(x: EnLetter) = if (x.word.startsWith(x.letter, ignoreCase = true)) "${x.letter}, ${x.letter} is for ${x.word}." else "${x.letter}, ${x.letter} is in ${x.word}."
    fun letterName(x: EnLetter) = "The letter ${x.letter}."

    /** 长得像的字母放在一起做干扰项 */
    private val LETTER_NEAR = listOf("BDPQR", "MNW", "EF", "IJL", "OQCG", "UV", "XYZ", "HK", "ST")

    fun englishPlus(lessons: List<EnLesson>): Course {
        val units = ArrayList<LessonUnit>()
        lessons.forEachIndexed { i, l ->
            val n = optionCount(i)
            if (l.letters.isNotEmpty()) {
                val pool = lessons.take(i + 1).flatMap { it.letters }
                units += LessonUnit(l.title, l.letters.joinToString(" ") { it.letter }, l.letters[0].img,
                    l.letters.map { Step.Learn(Card(it.img, "${it.letter}${it.letter.lowercase()}", "", "${it.word}  ${it.zh}", listOf(letterSay(it)))) },
                    l.letters.size * 2) { r, k -> letterChoice(l.letters[k % l.letters.size], pool, n, k / l.letters.size + k, r) }
            } else {
                val pool = lessons.take(i + 1).flatMap { it.sentences }
                units += LessonUnit(l.title, l.sentences.first().en.substringBeforeLast(' ') + " …", l.sentences[0].img,
                    // 跟读：先读一遍，说「跟我读」，再读一遍，孩子跟着说
                    l.sentences.map { Step.Learn(Card(it.img, it.en, "", it.zh, listOf(it.en, FOLLOW_ME, it.en))) },
                    l.sentences.size * 2) { r, k -> sentenceChoice(l.sentences[k % l.sentences.size], pool, n, k / l.sentences.size + k, r) }
            }
        }
        val phrases = LinkedHashSet<String>()
        phrases += listOf(FOLLOW_ME, WHICH_LETTER, FIRST_LETTER, STARTS_WITH, WHICH_SENTENCE, LISTEN_EN)
        for (l in lessons) {
            for (x in l.letters) { phrases += letterSay(x); phrases += letterName(x); phrases += x.word }
            for (x in l.sentences) phrases += x.en
        }
        val images = lessons.flatMap { l -> l.letters.map { it.img } + l.sentences.map { it.img } }.toSet() + "review_chest"
        return Course(ENGLISH_PLUS, "英语进阶", "字母、小句子、跟我读", COLORS[3], unitLessons(ENGLISH_PLUS, units), phrases, images)
    }

    private fun letterChoice(x: EnLetter, pool: List<EnLetter>, n: Int, type: Int, r: Random): Step.Choice {
        val near = LETTER_NEAR.filter { x.letter in it }.flatMap { g -> g.map { it.toString() } }.toSet()
        // 字母选项：长得像的优先，可以是还没学到的字母
        val letters = (('A'..'Z').map { it.toString() } - x.letter).shuffled(r).sortedByDescending { it in near }.take(n - 1)
        val textOpts = (letters + x.letter).shuffled(r)
        val opts = textOpts.map { Opt.Text("$it${it.lowercase()}") }
        val ans = textOpts.indexOf(x.letter)
        val starts = x.word.startsWith(x.letter, ignoreCase = true)
        return when (if (starts) type % 3 else 0) {
            0 -> Step.Choice(Prompt.Listen, WHICH_LETTER, opts, ans, extra = letterName(x))
            1 -> Step.Choice(Prompt.Picture(x.img, x.word), FIRST_LETTER, opts, ans, extra = x.word)
            else -> {
                val others = pool.filter { it.img != x.img && !it.word.startsWith(x.letter, ignoreCase = true) }.shuffled(r).take(n - 1)
                val group = (others + x).shuffled(r)
                Step.Choice(Prompt.BigChar("${x.letter}${x.letter.lowercase()}"), STARTS_WITH, group.map { Opt.Pic(it.img, it.word) }, group.indexOf(x), readOnFocus = true)
            }
        }
    }

    private fun sentenceChoice(x: EnSentence, pool: List<EnSentence>, n: Int, type: Int, r: Random): Step.Choice {
        val others = pool.filter { it.img != x.img && it.en != x.en }.distinctBy { it.img }.shuffled(r).take(n - 1)
        val group = (others + x).shuffled(r)
        return if (type % 2 == 0) {
            Step.Choice(Prompt.Listen, LISTEN_EN, group.map { Opt.Pic(it.img, it.zh) }, group.indexOf(x), extra = x.en)
        } else {
            Step.Choice(Prompt.Picture(x.img, x.zh), WHICH_SENTENCE, group.map { Opt.Text(it.en) }, group.indexOf(x), readOnFocus = true)
        }
    }

    // ---------------------------------------------------------------- 数学进阶：20 以内、比大小、人民币、半点、应用题

    const val MATH2 = "math2"
    const val COMPARE_SIGN = "比一比，中间该填哪个符号？"
    const val HOW_MUCH = "数一数，一共是多少钱？"
    const val YUAN_IS = "1 元等于几角？"
    fun findMoney(jiao: Int) = "找一找，哪个是${MoneyView.name(jiao).replace(" ", "")}？"
    fun findNum(n: Int) = "找一找，哪个是 $n？"
    fun addAsk(a: Int, b: Int) = "$a 加 $b 等于几？"
    fun minusAsk(a: Int, b: Int) = "$a 减 $b 等于几？"
    fun halfHour(h: Int) = "$h 点半"
    fun clockLabel(h: Int, half: Boolean) = if (half) halfHour(h) else "$h 点"

    /** 应用题（一步加减，答案都在 20 以内） */
    class WordProblem(val q: String, val a: Int)
    val WORD_PROBLEMS = listOf(
        WordProblem("树上有 5 只小鸟，又飞来 3 只，现在有几只？", 8),
        WordProblem("盘子里有 9 个苹果，吃掉了 4 个，还剩几个？", 5),
        WordProblem("小明有 6 支铅笔，妈妈又给了他 7 支，一共有几支？", 13),
        WordProblem("池塘里有 12 只鸭子，游走了 5 只，还剩几只？", 7),
        WordProblem("左边有 8 个气球，右边有 8 个气球，一共有几个？", 16),
        WordProblem("书架上有 15 本书，借走了 6 本，还剩几本？", 9),
        WordProblem("小兔采了 9 个蘑菇，又采了 4 个，一共采了几个？", 13),
        WordProblem("车上有 11 个人，下去了 3 个，车上还有几个人？", 8),
        WordProblem("花园里有 7 朵红花和 6 朵黄花，一共有几朵花？", 13),
        WordProblem("妈妈买了 10 个鸡蛋，用掉了 4 个，还剩几个？", 6),
        WordProblem("小猫钓了 5 条鱼，小狗钓了 9 条鱼，它们一共钓了几条？", 14),
        WordProblem("教室里有 18 把椅子，搬走了 9 把，还剩几把？", 9),
        WordProblem("哥哥有 12 颗糖，分给弟弟 5 颗，哥哥还有几颗？", 7),
        WordProblem("一排种了 8 棵树，又种了 8 棵，一共种了几棵？", 16),
        WordProblem("小红跳绳跳了 9 下，又跳了 9 下，一共跳了几下？", 18),
        WordProblem("瓶子里有 14 颗星星，拿出了 7 颗，还剩几颗？", 7),
    )

    private val MATH2_LESSONS = listOf(
        MathLesson("认数字", "11 到 20") { findNum20(it) },
        MathLesson("加一加", "不进位") { add20(it, carry = false) },
        MathLesson("加一加", "进位加法") { add20(it, carry = true) },
        MathLesson("减一减", "20 以内") { minus20(it) },
        MathLesson("比大小", "＞ ＜ ＝") { compareSign(it) },
        MathLesson("认识钱", "元和角") { money(it, total = false) },
        MathLesson("数钱", "一共多少钱") { money(it, total = true) },
        MathLesson("认钟表", "整点和半点") { clockHalf(it) },
        MathLesson("应用题", "想一想，算一算") { wordProblem(it) },
    )

    fun math2(): Course {
        val plain = MATH2_LESSONS.mapIndexed { i, m -> Lesson("$MATH2-${i + 1}", m.title, m.sub) { r -> List(8) { m.gen(r) } } }
        val lessons = withReviews(MATH2, plain) { k, group ->
            val gens = group.map { MATH2_LESSONS[it].gen }
            Lesson("$MATH2-r$k", "闯关复习 $k", group.joinToString("、") { MATH2_LESSONS[it].title }, cover = "review_chest", review = true) { r ->
                List(REVIEW_QUESTIONS) { gens[it % gens.size](r) }.shuffled(r)
            }
        }
        return Course(MATH2, "数学进阶", "20 以内加减、认识钱、半点、应用题", COLORS[2], lessons, math2Phrases(), setOf("review_chest"))
    }

    private fun math2Phrases(): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in 11..20) { out += findNum(n); out += n.toString() }
        for (a in 1..19) for (b in 1..(20 - a)) if (a + b > 10) out += addAsk(a, b)
        for (a in 11..20) for (b in 1..a) if (a - b >= 0) out += minusAsk(a, b)
        out += COMPARE_SIGN; out += HOW_MUCH; out += YUAN_IS; out += WHAT_TIME
        for (j in MONEY) { out += findMoney(j); out += MoneyView.name(j) }
        for (y in 1..20) out += "$y 元"
        for (j in listOf(5, 10, 100)) out += "$j 角"
        for (h in 1..12) { out += halfHour(h); out += "$h 点" }
        WORD_PROBLEMS.forEach { out += it.q }
        return out
    }

    /** 1 角、5 角、1 元、5 元、10 元、20 元（按角算） */
    val MONEY = listOf(1, 5, 10, 50, 100, 200)

    fun findNum20(r: Random): Step.Choice {
        val n = r.nextInt(11, 21)
        val (opts, ans) = numbers(n, 11..20, r, 4, max = 20)
        return Step.Choice(Prompt.Listen, findNum(n), opts, ans)
    }

    /** carry：个位相加满十（8 + 5）；不进位（12 + 5） */
    fun add20(r: Random, carry: Boolean): Step.Choice {
        var a: Int; var b: Int
        while (true) {
            a = r.nextInt(1, 20); b = r.nextInt(1, 20)
            if (a + b > 20 || a + b <= 10) continue
            val c = a % 10 + b % 10 >= 10
            if (c == carry) break
        }
        val (opts, ans) = numbers(a + b, 11..20, r, 4, max = 20)
        return Step.Choice(Prompt.BigChar("$a ＋ $b ＝ ？"), addAsk(a, b), opts, ans, readOnFocus = true)
    }

    fun minus20(r: Random): Step.Choice {
        val a = r.nextInt(11, 21); val b = r.nextInt(1, a)
        val (opts, ans) = numbers(a - b, 1..20, r, 4, max = 20)
        return Step.Choice(Prompt.BigChar("$a － $b ＝ ？"), minusAsk(a, b), opts, ans, readOnFocus = true)
    }

    fun compareSign(r: Random): Step.Choice {
        val a = r.nextInt(1, 21)
        val b = if (r.nextInt(5) == 0) a else r.nextInt(1, 21)
        val sign = when { a > b -> "＞"; a < b -> "＜"; else -> "＝" }
        val opts = listOf("＞", "＜", "＝")
        return Step.Choice(Prompt.BigChar("$a  ○  $b"), COMPARE_SIGN, opts.map { Opt.Text(it) }, opts.indexOf(sign))
    }

    /** total = false：听名字找钱；true：几张钱一共多少元 */
    fun money(r: Random, total: Boolean): Step.Choice {
        if (!total) {
            if (r.nextInt(6) == 0) {
                val opts = listOf("10 角", "5 角", "100 角").shuffled(r)
                return Step.Choice(Prompt.None, YUAN_IS, opts.map { Opt.Text(it) }, opts.indexOf("10 角"), readOnFocus = true)
            }
            val group = MONEY.shuffled(r).take(4)
            val j = group[r.nextInt(group.size)]
            return Step.Choice(Prompt.None, findMoney(j), group.map { Opt.Money(it) }, group.indexOf(j))
        }
        // 只用元：1 元、5 元、10 元，一共不超过 20 元
        var items: List<Int>
        do {
            items = List(r.nextInt(2, 5)) { listOf(10, 10, 50, 100).random(r) }
        } while (items.sum() > 200)
        val yuan = items.sum() / 10
        val nums = ((maxOf(1, yuan - 4)..minOf(20, yuan + 4)).filter { it != yuan }.shuffled(r).take(3) + yuan).shuffled(r)
        return Step.Choice(Prompt.Money(items.sortedDescending()), HOW_MUCH, nums.map { Opt.Text("$it 元") }, nums.indexOf(yuan), readOnFocus = true)
    }

    fun clockHalf(r: Random): Step.Choice {
        val h = r.nextInt(1, 13)
        val half = r.nextBoolean()
        // 干扰项：同一个钟点的另一种（3 点 / 3 点半）和相邻的钟点
        val near = if (h == 12) 1 else h + 1
        val opts = listOf(clockLabel(h, half), clockLabel(h, !half), clockLabel(near, half)).distinct().shuffled(r)
        return Step.Choice(Prompt.Clock(h, if (half) 30 else 0), WHAT_TIME, opts.map { Opt.Text(it) }, opts.indexOf(clockLabel(h, half)), readOnFocus = true)
    }

    fun wordProblem(r: Random): Step.Choice {
        val w = WORD_PROBLEMS.random(r)
        val (opts, ans) = numbers(w.a, 1..20, r, 4, max = 20)
        return Step.Choice(Prompt.BigChar(w.q), w.q, opts, ans, readOnFocus = true)
    }
}
