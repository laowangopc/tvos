package com.tvos.quizlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MathGenTest {

    @Test
    fun everyGeneratorProducesValidQuestions() {
        val r = Random(42)
        for ((grade, gens) in MathGen.GENS) {
            gens.forEachIndexed { idx, gen ->
                var ok = 0
                repeat(3000) {
                    val g = gen(r)
                    if (MathGen.isValid(g)) ok++
                }
                // 偶尔撞车由 generate() 重试兜底，但绝大多数都应直接合格
                assertTrue("grade $grade gen #$idx valid only $ok/3000", ok > 2700)
            }
        }
    }

    @Test
    fun generateAlwaysReturnsFourDistinctOptions() {
        val r = Random(7)
        for (grade in 1..12) repeat(2000) {
            val q = MathGen.generate(grade, r)
            val opts = q.wrongs + q.answer
            assertEquals(4, opts.toSet().size)
            assertEquals("数学", q.subject)
        }
    }

    @Test
    fun simpleArithmeticAnswersAreCorrect() {
        val r = Random(1)
        val re = Regex("""^(\d+) ([+\-×]) (\d+) = \?$""")
        for (grade in 1..4) repeat(2000) {
            val q = MathGen.generate(grade, r)
            val m = re.find(q.text) ?: return@repeat
            val (a, op, b) = m.destructured
            val expect = when (op) {
                "+" -> a.toInt() + b.toInt()
                "-" -> a.toInt() - b.toInt()
                else -> a.toInt() * b.toInt()
            }
            assertEquals(q.text, expect.toString(), q.answer)
        }
    }

    @Test
    fun divisionWithRemainderIsCorrect() {
        val r = Random(3)
        val re = Regex("""^(\d+) ÷ (\d+) = \?$""")
        repeat(3000) {
            val q = MathGen.generate(3, r)
            val m = re.find(q.text) ?: return@repeat
            val (a, b) = m.destructured
            assertEquals("${a.toInt() / b.toInt()}……${a.toInt() % b.toInt()}", q.answer)
        }
    }
}
