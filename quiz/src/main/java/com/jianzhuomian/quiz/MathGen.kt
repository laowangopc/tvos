package com.jianzhuomian.quiz

import java.math.BigDecimal
import kotlin.math.abs
import kotlin.random.Random

/**
 * 按年级随机生成数学题（对齐人教版大致进度），干扰项尽量用"常见错误"的结果，
 * 比如忘了进位、先加后乘、小数点点错位置等。
 */
object MathGen {

    internal class G(val text: String, val answer: String, val wrongs: List<String>, val explain: String)

    internal val GENS: Map<Int, List<(Random) -> G>> = mapOf(
        0 to listOf(::p0Count, ::p0Add, ::p0Sub, ::p0Biggest, ::p0Next, ::p0Pattern),
        1 to listOf(::g1Add, ::g1Sub, ::g1More),
        2 to listOf(::g2Add, ::g2Sub, ::g2Mul, ::g2Unit),
        3 to listOf(::g3Mul, ::g3Div, ::g3Perim, ::g3Time),
        4 to listOf(::g4Mul, ::g4Order, ::g4Area),
        5 to listOf(::g5DecMul, ::g5DecAdd, ::g5Eq1, ::g5Eq2),
        6 to listOf(::g6FracAdd, ::g6Pct, ::g6Circle, ::g6Ratio),
        7 to listOf(::g7Add, ::g7Mul, ::g7Eq),
        8 to listOf(::g8Sqrt, ::g8Pyth, ::g8Square, ::g8Linear),
        9 to listOf(::g9Roots, ::g9Disc, ::g9Vertex),
        10 to listOf(::g10Log, ::g10Subsets, ::g10Func),
        11 to listOf(::g11Arith, ::g11Geo, ::g11Sum),
        12 to listOf(::g12Deriv, ::g12Comb, ::g12Prob),
    )

    internal fun isValid(x: G) =
        x.answer.isNotBlank() && x.wrongs.size == 3 && x.wrongs.toSet().size == 3 &&
            x.answer !in x.wrongs && x.wrongs.none { it.isBlank() }

    fun generate(grade: Int, rnd: Random = Random.Default): Question {
        val g = grade.coerceIn(GRADE_MIN, GRADE_MAX)
        // 学龄前只出学龄前的题；一年级也不回头出学龄前的题
        val cands = (if (g == 0) 0..0 else maxOf(1, g - 1)..g).flatMap { GENS[it].orEmpty() }
        repeat(30) {
            val x = cands[rnd.nextInt(cands.size)](rnd)
            if (isValid(x)) return Question("gen", QuestionBank.MATH, g, x.text, x.answer, x.wrongs, x.explain)
        }
        val a = rnd.between(1, if (g == 0) 4 else 9)
        val b = rnd.between(1, if (g == 0) 4 else 9)
        val c = a + b
        return Question("gen", QuestionBank.MATH, g, "$a + $b = ?", "$c",
            listOf("${c + 1}", "${c - 1}", "${c + 2}"), "$a + $b = $c")
    }
}

// ---------------------------------------------------------------- 工具

private fun Random.between(a: Int, b: Int) = nextInt(a, b + 1)

private fun Random.nonZero(a: Int, b: Int): Int {
    while (true) {
        val v = between(a, b)
        if (v != 0) return v
    }
}

// ---------------------------------------------------------------- 学龄前
// 题目尽量不靠识字：用 ● ▲ ■ ★ 这几个所有中文字体都有的图形来数数、找规律；数字都在 10 以内。

private val SHAPES = listOf("●", "▲", "■", "★")

private fun p0Count(r: Random): MathGen.G {
    val n = r.between(2, 9)
    val s = SHAPES[r.nextInt(SHAPES.size)]
    return MathGen.G(List(n) { s }.joinToString(" ") + "\n数一数，一共有几个？", "$n", ints(n, r, 2, 1), "一个一个点着数，一共 $n 个。")
}

private fun p0Add(r: Random): MathGen.G {
    val a = r.between(1, 5)
    val b = r.between(1, 5)
    return MathGen.G("$a + $b = ?", "${a + b}", ints(a + b, r, 2, 1), "$a 再添上 $b，是 ${a + b}。")
}

private fun p0Sub(r: Random): MathGen.G {
    val a = r.between(3, 9)
    val b = r.between(1, a - 1)
    val thing = listOf("个苹果", "块糖", "个气球", "块饼干")[r.nextInt(4)]
    return MathGen.G("有 $a $thing，拿走 $b 个，还剩几个？", "${a - b}", ints(a - b, r, 2, 0, listOf(a + b)), "$a 去掉 $b，还剩 ${a - b}。")
}

private fun p0Biggest(r: Random): MathGen.G {
    val nums = (1..10).shuffled(r).take(4)
    val big = r.nextBoolean()
    val ans = if (big) nums.max() else nums.min()
    return MathGen.G("${nums.joinToString("、")}\n哪个数最${if (big) "大" else "小"}？", "$ans", nums.filter { it != ans }.map { "$it" },
        "从小到大排一排：${nums.sorted().joinToString("、")}，最${if (big) "大" else "小"}的是 $ans。")
}

private fun p0Next(r: Random): MathGen.G {
    val start = r.between(1, 6)
    return MathGen.G("${start}、${start + 1}、${start + 2}、？\n接下来是几？", "${start + 3}", ints(start + 3, r, 2, 1, listOf(start + 2)),
        "一个一个往后数：${start + 2} 后面是 ${start + 3}。")
}

private fun p0Pattern(r: Random): MathGen.G {
    val (a, b) = SHAPES.shuffled(r)
    val others = SHAPES.filter { it != a && it != b }
    return MathGen.G("$a $b $a $b $a ？\n接下来是哪个？", b, listOf(a) + others, "$a 和 $b 一个隔一个排队，$a 后面是 $b。")
}

/** 生成 3 个整数干扰项：优先用 traps（典型错误），不够再用正确答案附近的数补齐。 */
private fun ints(correct: Int, r: Random, spread: Int, min: Int = 0, traps: List<Int> = emptyList()): List<String> {
    val s = LinkedHashSet<Int>()
    for (t in traps) if (t != correct && t >= min) s += t
    var guard = 0
    while (s.size < 3 && guard++ < 200) {
        val d = r.between(-spread, spread)
        val v = correct + d
        if (d != 0 && v >= min) s += v
    }
    var k = 1
    while (s.size < 3) s += correct + spread + k++
    return s.take(3).map { it.toString() }
}

private const val ANY = Int.MIN_VALUE

/** 带括号的负数，如 (-3) */
private fun sgn(v: Int) = if (v < 0) "($v)" else "$v"

/** 小数格式化：dec(25, 1) = "2.5"，dec(100, 1) = "10" */
private fun dec(unscaled: Int, places: Int): String =
    BigDecimal.valueOf(unscaled.toLong(), places).stripTrailingZeros().toPlainString()

/** 多项式格式化：poly(1 to "x²", -5 to "x", 6 to "") = "x² - 5x + 6" */
private fun poly(vararg terms: Pair<Int, String>): String {
    val sb = StringBuilder()
    for ((c, v) in terms) {
        if (c == 0) continue
        val a = abs(c)
        val coef = if (v.isNotEmpty() && a == 1) "" else "$a"
        if (sb.isEmpty()) {
            if (c < 0) sb.append("-")
        } else {
            sb.append(if (c < 0) " - " else " + ")
        }
        sb.append(coef).append(v)
    }
    return if (sb.isEmpty()) "0" else sb.toString()
}

/** " + 3" / " - 3" */
private fun signed(v: Int) = if (v < 0) " - ${-v}" else " + $v"

private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) abs(a) else gcd(b, a % b)
private fun lcm(a: Int, b: Int) = a / gcd(a, b) * b

private class Frac private constructor(val n: Int, val d: Int) {
    companion object {
        fun of(n: Int, d: Int): Frac {
            val g = gcd(n, d).coerceAtLeast(1)
            val s = if (d < 0) -1 else 1
            return Frac(s * n / g, s * d / g)
        }
    }

    override fun toString() = if (d == 1) "$n" else "$n/$d"
}

private fun pow(b: Int, e: Int): Int {
    var r = 1
    repeat(e) { r *= b }
    return r
}

private fun choose(n: Int, k: Int): Int {
    var r = 1L
    for (i in 0 until k) r = r * (n - i) / (i + 1)
    return r.toInt()
}

// ---------------------------------------------------------------- 一年级

private fun g1Add(r: Random): MathGen.G {
    val a = r.between(1, 9)
    val b = r.between(1, 9)
    val c = a + b
    return MathGen.G("$a + $b = ?", "$c", ints(c, r, 2), "$a + $b = $c")
}

private fun g1Sub(r: Random): MathGen.G {
    val a = r.between(10, 18)
    val b = r.between(2, 9)
    val c = a - b
    return MathGen.G("$a - $b = ?", "$c", ints(c, r, 2, 0, listOf(a + b)), "$a - $b = $c")
}

private fun g1More(r: Random): MathGen.G {
    val a = r.between(3, 12)
    val b = r.between(2, 8)
    val c = a + b
    return MathGen.G("比 $a 多 $b 的数是几？", "$c", ints(c, r, 2, 0, listOf(a - b)),
        "比 $a 多 $b，用加法：$a + $b = $c")
}

// ---------------------------------------------------------------- 二年级

private fun g2Add(r: Random): MathGen.G {
    val a = r.between(15, 69)
    val b = r.between(12, 99 - a)
    val c = a + b
    val carry = a % 10 + b % 10 >= 10
    return MathGen.G("$a + $b = ?", "$c", ints(c, r, 3, 0, listOf(if (carry) c - 10 else c + 10)),
        if (carry) "个位相加满十，要向十位进 1：$a + $b = $c" else "$a + $b = $c")
}

private fun g2Sub(r: Random): MathGen.G {
    val a = r.between(31, 99)
    val b = r.between(11, a - 5)
    val c = a - b
    val borrow = a % 10 < b % 10
    return MathGen.G("$a - $b = ?", "$c", ints(c, r, 3, 0, listOf(if (borrow) c + 10 else c - 10)),
        if (borrow) "个位不够减，要从十位退 1：$a - $b = $c" else "$a - $b = $c")
}

private fun g2Mul(r: Random): MathGen.G {
    val a = r.between(2, 9)
    val b = r.between(2, 9)
    val c = a * b
    return MathGen.G("$a × $b = ?", "$c", ints(c, r, 2, 0, listOf(a * (b + 1), a * (b - 1), a + b)),
        "乘法口诀：$a × $b = $c")
}

private fun g2Unit(r: Random): MathGen.G {
    val (u1, u2, k) = listOf(Triple("米", "厘米", 100), Triple("元", "角", 10), Triple("角", "分", 10))
        .let { it[r.nextInt(it.size)] }
    val n = r.between(2, 9)
    val c = n * k
    return MathGen.G("$n $u1 = ? $u2", "$c",
        ints(c, r, 1, 1, listOf(c * 10, if (k >= 100) c / 10 else n, c + k)),
        "1 $u1 = $k $u2，所以 $n $u1 = $c $u2")
}

// ---------------------------------------------------------------- 三年级

private fun g3Mul(r: Random): MathGen.G {
    val a = r.between(12, 99)
    val b = r.between(2, 9)
    val c = a * b
    return MathGen.G("$a × $b = ?", "$c", ints(c, r, 5, 0, listOf(c + 10, c - 10, c - b)), "$a × $b = $c")
}

private fun g3Div(r: Random): MathGen.G {
    val b = r.between(3, 9)
    val q = r.between(2, 9)
    val rem = r.between(1, b - 1)
    val a = b * q + rem
    val w3 = if (rem + 1 < b) "$q……${rem + 1}" else "$q……${rem - 1}"
    return MathGen.G("$a ÷ $b = ?", "$q……$rem",
        listOf("${q + 1}……$rem", "${q - 1}……$rem", w3),
        "$b × $q = ${b * q}，$a - ${b * q} = $rem，余数要比除数小")
}

private fun g3Perim(r: Random): MathGen.G {
    val l = r.between(3, 15)
    val w = r.between(2, l - 1)
    val c = 2 * (l + w)
    return MathGen.G("长 $l 厘米、宽 $w 厘米的长方形，周长是多少厘米？", "$c",
        ints(c, r, 4, 1, listOf(l * w, l + w)), "长方形周长 = (长 + 宽) × 2 = ($l + $w) × 2 = $c")
}

private fun g3Time(r: Random): MathGen.G {
    val h = r.between(2, 5)
    val c = 60 * h
    return MathGen.G("$h 时 = ? 分", "$c", ints(c, r, 5, 1, listOf(100 * h, c - 60, c + 60)),
        "1 时 = 60 分，所以 $h 时 = $c 分")
}

// ---------------------------------------------------------------- 四年级

private fun g4Mul(r: Random): MathGen.G {
    val a = r.between(11, 49)
    val b = r.between(11, 29)
    val c = a * b
    return MathGen.G("$a × $b = ?", "$c", ints(c, r, 9, 0, listOf(c + 10, c - 10, c + a)), "$a × $b = $c")
}

private fun g4Order(r: Random): MathGen.G {
    val b = r.between(2, 9)
    val c = r.between(2, 9)
    return when (r.nextInt(3)) {
        0 -> {
            val a = r.between(10, 60)
            val ans = a + b * c
            MathGen.G("$a + $b × $c = ?", "$ans", ints(ans, r, 3, 0, listOf((a + b) * c, ans + c)),
                "先算乘法，再算加法：$b × $c = ${b * c}，$a + ${b * c} = $ans")
        }
        1 -> {
            val a = r.between(b * c + 5, b * c + 60)
            val ans = a - b * c
            MathGen.G("$a - $b × $c = ?", "$ans", ints(ans, r, 3, 0, listOf((a - b) * c, ans + c)),
                "先算乘法，再算减法：$b × $c = ${b * c}，$a - ${b * c} = $ans")
        }
        else -> {
            val a = r.between(3, 30)
            val ans = (a + b) * c
            MathGen.G("($a + $b) × $c = ?", "$ans", ints(ans, r, 4, 0, listOf(a + b * c, ans + c)),
                "先算括号里的：$a + $b = ${a + b}，再乘 $c 得 $ans")
        }
    }
}

private fun g4Area(r: Random): MathGen.G {
    val l = r.between(4, 25)
    val w = r.between(3, 15)
    val c = l * w
    return MathGen.G("长 $l 米、宽 $w 米的长方形，面积是多少平方米？", "$c",
        ints(c, r, 5, 1, listOf(2 * (l + w), l + w)), "长方形面积 = 长 × 宽 = $l × $w = $c")
}

// ---------------------------------------------------------------- 五年级

private fun g5DecMul(r: Random): MathGen.G {
    var n = r.between(11, 99)
    if (n % 10 == 0) n += 1
    val y = r.between(2, 9)
    val p = n * y
    val ans = dec(p, 1)
    return MathGen.G("${dec(n, 1)} × $y = ?", ans, listOf(dec(p, 0), dec(p, 2), dec(p + y, 1)),
        "先按整数算 $n × $y = $p，因数里有一位小数，积就点上一位小数：$ans")
}

private fun g5DecAdd(r: Random): MathGen.G {
    var a = r.between(11, 99)
    if (a % 10 == 0) a += 1
    var b = r.between(11, 99)
    if (b % 10 == 0) b += 1
    val sum = a * 10 + b
    val ans = dec(sum, 2)
    return MathGen.G("${dec(a, 1)} + ${dec(b, 2)} = ?", ans,
        listOf(dec(a + b, 2), dec(a + b, 1), dec(sum + 10, 2)),
        "小数加法要把小数点对齐：${dec(a, 1)} + ${dec(b, 2)} = $ans")
}

private fun g5Eq1(r: Random): MathGen.G {
    val x = r.between(5, 60)
    val a = r.between(5, 40)
    val b = x + a
    return MathGen.G("x + $a = $b，x = ?", "$x", ints(x, r, 3, 0, listOf(b + a)), "x = $b - $a = $x")
}

private fun g5Eq2(r: Random): MathGen.G {
    val a = r.between(2, 9)
    val x = r.between(2, 15)
    val b = a * x
    return MathGen.G("${a}x = $b，x = ?", "$x", ints(x, r, 2, 1, listOf(b - a)), "x = $b ÷ $a = $x")
}

// ---------------------------------------------------------------- 六年级

private fun g6FracAdd(r: Random): MathGen.G {
    val d1 = r.between(2, 6)
    var d2 = r.between(2, 6)
    while (d2 == d1) d2 = r.between(2, 6)
    val n1 = r.between(1, d1 - 1)
    val n2 = r.between(1, d2 - 1)
    val ans = Frac.of(n1 * d2 + n2 * d1, d1 * d2)
    val l = lcm(d1, d2)
    val s = n1 * (l / d1) + n2 * (l / d2)
    val reduced = Frac.of(s, l).toString()
    val tail = if (reduced != "$s/$l") " = $reduced" else ""
    return MathGen.G("$n1/$d1 + $n2/$d2 = ?", ans.toString(),
        listOf(
            Frac.of(n1 + n2, d1 + d2).toString(),
            Frac.of(n1 * n2, d1 * d2).toString(),
            Frac.of(n1 * d2 + n2 * d1 + 1, d1 * d2).toString()
        ),
        "异分母分数相加要先通分：${n1 * (l / d1)}/$l + ${n2 * (l / d2)}/$l = $s/$l$tail")
}

private fun g6Pct(r: Random): MathGen.G {
    val pct = listOf(10, 20, 25, 40, 50, 60, 75).let { it[r.nextInt(it.size)] }
    val base = 20 * r.between(1, 20)
    val ans = base * pct / 100
    return MathGen.G("$base 的 $pct% 是多少？", "$ans", ints(ans, r, 5, 1, listOf(base - ans, base * pct / 10)),
        "$base × $pct% = $ans")
}

private fun g6Circle(r: Random): MathGen.G {
    val rad = r.between(1, 10)
    val ans = dec(314 * rad * rad, 2)
    // r = 2 时周长和面积数值相同（都是 12.56），换一个干扰项
    val perim = if (rad == 2) dec(2 * 314 * rad * rad, 2) else dec(2 * 314 * rad, 2)
    return MathGen.G("半径 $rad 厘米的圆，面积是多少平方厘米？（π 取 3.14）", ans,
        listOf(perim, dec(314 * rad, 2), dec(314 * 4 * rad * rad, 2)),
        "S = πr² = 3.14 × $rad × $rad = $ans")
}

private fun g6Ratio(r: Random): MathGen.G {
    val a = r.between(2, 9)
    val k = r.between(2, 6)
    val x = r.between(2, 9)
    return MathGen.G("$a : x = ${a * k} : ${x * k}，x = ?", "$x", ints(x, r, 2, 1, listOf(x * k)),
        "比例的内项之积等于外项之积：${a * k}x = $a × ${x * k}，x = $x")
}

// ---------------------------------------------------------------- 初一

private fun g7Add(r: Random): MathGen.G {
    val a = r.nonZero(-20, 20)
    val b = r.nonZero(-20, 20)
    val c = a + b
    return MathGen.G("${sgn(a)} + ${sgn(b)} = ?", "$c", ints(c, r, 3, ANY, listOf(-c, a - b)),
        "${sgn(a)} + ${sgn(b)} = $c")
}

private fun g7Mul(r: Random): MathGen.G {
    var a = r.nonZero(-9, 9)
    val b = r.nonZero(-9, 9)
    if (a > 0 && b > 0) a = -a
    val c = a * b
    return MathGen.G("${sgn(a)} × ${sgn(b)} = ?", "$c", ints(c, r, 2, ANY, listOf(-c, a + b)),
        "同号得正，异号得负：${sgn(a)} × ${sgn(b)} = $c")
}

private fun g7Eq(r: Random): MathGen.G {
    val a = r.between(2, 9)
    val x = r.between(-9, 9)
    val b = r.nonZero(-20, 20)
    val c = a * x + b
    val traps = mutableListOf(-x)
    if ((c + b) % a == 0) traps += (c + b) / a // 移项忘了变号
    return MathGen.G("${a}x${signed(b)} = $c，x = ?", "$x", ints(x, r, 2, ANY, traps),
        "移项要变号：${a}x = $c${signed(-b)} = ${c - b}，x = $x")
}

// ---------------------------------------------------------------- 初二

private fun g8Sqrt(r: Random): MathGen.G {
    val n = r.between(11, 25)
    return MathGen.G("√${n * n} = ?", "$n", ints(n, r, 3, 1), "因为 $n² = ${n * n}，所以 √${n * n} = $n")
}

private fun g8Pyth(r: Random): MathGen.G {
    val t = listOf(
        intArrayOf(3, 4, 5), intArrayOf(6, 8, 10), intArrayOf(5, 12, 13), intArrayOf(8, 15, 17),
        intArrayOf(9, 12, 15), intArrayOf(7, 24, 25), intArrayOf(12, 16, 20), intArrayOf(9, 40, 41)
    ).let { it[r.nextInt(it.size)] }
    val (a, b, c) = Triple(t[0], t[1], t[2])
    return MathGen.G("直角三角形的两条直角边分别是 $a 和 $b，斜边长是多少？", "$c",
        ints(c, r, 2, 1, listOf(a + b, c + 1, c - 1)),
        "勾股定理：$a² + $b² = ${a * a + b * b} = $c²")
}

private fun g8Square(r: Random): MathGen.G {
    val a = r.between(2, 9)
    return MathGen.G("(x + $a)² = x² + □x + ${a * a}，□ = ?", "${2 * a}",
        ints(2 * a, r, 2, 1, listOf(a, a * a)), "完全平方公式：(x + a)² = x² + 2ax + a²，2 × $a = ${2 * a}")
}

private fun g8Linear(r: Random): MathGen.G {
    val k = r.nonZero(-5, 5)
    val b = r.between(-9, 9)
    val m = r.nonZero(-5, 5)
    val y = k * m + b
    return MathGen.G("一次函数 y = ${poly(k to "x", b to "")}，当 x = $m 时，y = ?", "$y",
        ints(y, r, 3, ANY, listOf(k * m - b, -y)), "把 x = $m 代入：y = $k × ${sgn(m)}${signed(b)} = $y")
}

// ---------------------------------------------------------------- 初三

private fun g9Roots(r: Random): MathGen.G {
    var p: Int
    var q: Int
    do {
        p = r.nonZero(-6, 6)
        q = r.nonZero(-6, 6)
    } while (p == q || p == -q)
    fun pair(x: Int, y: Int) = if (x < y) "x₁ = $x，x₂ = $y" else "x₁ = $y，x₂ = $x"
    val eq = "${poly(1 to "x²", -(p + q) to "x", p * q to "")} = 0"
    return MathGen.G("方程 $eq 的两个根是？", pair(p, q),
        listOf(pair(-p, -q), pair(p, -q), pair(-p, q)),
        "因式分解：(x${signed(-p)})(x${signed(-q)}) = 0，所以 x = $p 或 x = $q")
}

private fun g9Disc(r: Random): MathGen.G {
    val b = r.between(-8, 8)
    val c = r.nonZero(-9, 9)
    val d = b * b - 4 * c
    return MathGen.G("方程 ${poly(1 to "x²", b to "x", c to "")} = 0 的判别式 Δ = ?", "$d",
        ints(d, r, 4, ANY, listOf(b * b + 4 * c, -d)), "Δ = b² - 4ac = ${b * b} - 4 × 1 × ${sgn(c)} = $d")
}

private fun g9Vertex(r: Random): MathGen.G {
    val h = r.nonZero(-6, 6)
    val k = r.nonZero(-9, 9)
    return MathGen.G("二次函数 y = (x${signed(-h)})²${signed(k)} 的顶点坐标是？", "($h, $k)",
        listOf("(${-h}, $k)", "($h, ${-k})", "(${-h}, ${-k})"),
        "y = (x - h)² + k 的顶点是 (h, k)，所以顶点是 ($h, $k)")
}

// ---------------------------------------------------------------- 高一

private fun g10Log(r: Random): MathGen.G {
    val n = r.between(2, 10)
    val v = 1 shl n
    return MathGen.G("log₂ $v = ?", "$n", ints(n, r, 1, 0, listOf(v / 2)), "2 的 $n 次方 = $v，所以 log₂ $v = $n")
}

private fun g10Subsets(r: Random): MathGen.G {
    val n = r.between(2, 6)
    val ans = 1 shl n
    return MathGen.G("集合 {${(1..n).joinToString(", ")}} 的子集共有多少个？", "$ans",
        ints(ans, r, 2, 1, listOf(ans - 1, 2 * n, ans - 2)), "含 n 个元素的集合有 2ⁿ 个子集：2 的 $n 次方 = $ans")
}

private fun g10Func(r: Random): MathGen.G {
    val b = r.between(-5, 5)
    val c = r.between(-9, 9)
    val m = r.nonZero(-4, 4)
    val v = m * m + b * m + c
    return MathGen.G("f(x) = ${poly(1 to "x²", b to "x", c to "")}，f($m) = ?", "$v",
        ints(v, r, 3, ANY, listOf(-m * m + b * m + c)), "把 x = $m 代入：f($m) = $v")
}

// ---------------------------------------------------------------- 高二

private fun g11Arith(r: Random): MathGen.G {
    val a1 = r.between(-5, 10)
    val d = r.nonZero(-3, 5)
    val n = r.between(5, 20)
    val an = a1 + (n - 1) * d
    return MathGen.G("等差数列首项为 $a1，公差为 $d，第 $n 项是多少？", "$an",
        ints(an, r, 3, ANY, listOf(a1 + n * d, a1 + (n - 2) * d)),
        "aₙ = a₁ + (n - 1)d = $a1 + ${n - 1} × ${sgn(d)} = $an")
}

private fun g11Geo(r: Random): MathGen.G {
    val a1 = r.between(1, 3)
    val q = r.between(2, 3)
    val n = r.between(3, 6)
    val an = a1 * pow(q, n - 1)
    return MathGen.G("等比数列首项为 $a1，公比为 $q，第 $n 项是多少？", "$an",
        ints(an, r, 3, 1, listOf(a1 * pow(q, n), a1 * pow(q, n - 2), a1 * (n - 1) * q)),
        "aₙ = a₁ · qⁿ⁻¹ = $a1 × $q 的 ${n - 1} 次方 = $an")
}

private fun g11Sum(r: Random): MathGen.G {
    val a1 = r.between(1, 10)
    val d = r.between(1, 5)
    val n = r.between(5, 12)
    fun s(k: Int) = k * a1 + k * (k - 1) / 2 * d
    val ans = s(n)
    return MathGen.G("等差数列首项为 $a1，公差为 $d，前 $n 项和是多少？", "$ans",
        ints(ans, r, 4, 1, listOf(s(n + 1), s(n - 1))),
        "Sₙ = na₁ + n(n - 1)d / 2 = $n × $a1 + ${n * (n - 1) / 2} × $d = $ans")
}

// ---------------------------------------------------------------- 高三

private fun g12Deriv(r: Random): MathGen.G {
    val a = r.between(1, 3)
    val b = r.between(-3, 3)
    val c = r.between(-5, 5)
    val m = r.between(-2, 2)
    val d = 3 * a * m * m + 2 * b * m + c
    val fm = a * m * m * m + b * m * m + c * m
    val alt = 3 * a * m * m + b * m + c
    return MathGen.G("f(x) = ${poly(a to "x³", b to "x²", c to "x")}，f′($m) = ?", "$d",
        ints(d, r, 3, ANY, listOf(fm, alt)),
        "f′(x) = ${poly(3 * a to "x²", 2 * b to "x", c to "")}，代入 x = $m 得 $d")
}

private fun g12Comb(r: Random): MathGen.G {
    val n = r.between(4, 10)
    val k = r.between(2, 3)
    val ans = choose(n, k)
    val perm = (0 until k).fold(1) { acc, i -> acc * (n - i) }
    return MathGen.G("从 $n 个人中选出 $k 人（不排顺序），共有多少种选法？", "$ans",
        ints(ans, r, 3, 1, listOf(perm, choose(n, k - 1), ans + n)),
        "组合数 C($n, $k) = $ans；如果要排顺序才是排列数 $perm")
}

private fun g12Prob(r: Random): MathGen.G {
    val s = r.between(2, 12)
    val ways = 6 - abs(s - 7)
    return MathGen.G("同时掷两枚均匀的骰子，点数之和为 $s 的概率是？", Frac.of(ways, 36).toString(),
        listOf(Frac.of(1, 11).toString(), Frac.of(ways, 12).toString(), Frac.of(ways + 1, 36).toString()),
        "共 36 种等可能结果，和为 $s 的有 $ways 种，概率 = $ways/36" +
            Frac.of(ways, 36).toString().let { if (it != "$ways/36") " = $it" else "" })
}
