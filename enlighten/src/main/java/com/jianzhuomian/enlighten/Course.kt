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
    data class Pic(val img: String, val word: String) : Opt()
    data class Num(val n: Int) : Opt()
    /** count 个同样的形状（比多少时是一组） */
    data class Shapes(val shape: Shape, val color: Int, val count: Int = 1) : Opt()

    /** 选项的读法（焦点移到这个选项上时读出来） */
    val spoken: String get() = when (this) {
        is Char -> c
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
    data class BigChar(val c: String) : Prompt()
    data class Count(val shape: Shape, val color: Int, val n: Int) : Prompt()
    data class Sum(val a: Int, val b: Int, val shape: Shape, val color: Int) : Prompt()
    object None : Prompt()
}

sealed class Step {
    /** 认识一个新字 */
    class Learn(val h: Hanzi) : Step()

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
    ) : Step()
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
    fun all(hanzi: List<Hanzi>): List<String> {
        val out = LinkedHashSet<String>()
        for (h in hanzi) {
            out += h.say
            out += "找一找，哪个是“${h.c}”？"
            out += "这是${h.w}，它是哪个字？"
            out += "这个字读“${h.c}”，它是哪张图？"
        }
        for (n in 1..10) { out += n.toString(); out += "找一找，哪个是 $n？" }
        for (s in Shape.values()) { out += "数一数，有几个${s.thing}？"; out += "哪个是${s.label}？" }
        out += "哪边多？"; out += "哪边少？"
        for (a in 1..9) for (b in 1..(10 - a)) out += "$a 加 $b 等于几？"
        out += PRAISE; out += AGAIN
        for (s in 1..3) out += done(s)
        return out.toList()
    }
}

class Lesson(val id: String, val title: String, val sub: String, val build: (Random) -> List<Step>)

class Course(val id: String, val name: String, val desc: String, val color: Int, val lessons: List<Lesson>)

object Courses {
    const val HANZI = "hanzi"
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

    fun all(hanzi: List<Hanzi>): List<Course> = listOf(hanzi(hanzi), math())

    // ---------------------------------------------------------------- 识字

    fun hanzi(list: List<Hanzi>): Course {
        val lessons = list.chunked(5).mapIndexed { i, five ->
            // 干扰项：这一课和前面学过的字
            val pool = list.take((i + 1) * 5)
            Lesson("$HANZI-${i + 1}", "第 ${i + 1} 课", five.joinToString(" ") { it.c }) { rnd -> hanziSteps(five, pool, rnd) }
        }
        return Course(HANZI, "识字", "看图认字、听音找字", COLORS[0], lessons)
    }

    fun hanziSteps(five: List<Hanzi>, pool: List<Hanzi>, rnd: Random): List<Step> {
        val out = ArrayList<Step>()
        five.forEach { out += Step.Learn(it) }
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

    // ---------------------------------------------------------------- 数学启蒙

    fun math(): Course = Course(MATH, "数学启蒙", "数一数、认数字、认形状", COLORS[1], listOf(
        Lesson("$MATH-1", "数一数", "1 到 5") { r -> List(8) { count(1..5, r) } },
        Lesson("$MATH-2", "认数字", "1 到 10") { r -> List(8) { findNumber(r) } },
        Lesson("$MATH-3", "数一数", "6 到 10") { r -> List(8) { count(6..10, r) } },
        Lesson("$MATH-4", "认形状", "圆形、三角形……") { r -> List(8) { findShape(r) } },
        Lesson("$MATH-5", "比多少", "哪边多，哪边少") { r -> List(8) { compare(r) } },
        Lesson("$MATH-6", "加一加", "10 以内") { r -> List(8) { add(r) } },
    ))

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
