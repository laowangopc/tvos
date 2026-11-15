package com.jianzhuomian.quiz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WeightTest {
    private fun q(i: Int, s: String) = Question("$s$i", s, 3, "$s 题 $i", "a", listOf("b", "c", "d"))
    private val bank = QuestionBank((1..20).flatMap { listOf(q(it, "语文"), q(it, "英语"), q(it, QuestionBank.MATH)) })

    private fun count(weight: (String) -> Int, calc: Int = 65, n: Int = 6000): Map<String, Int> {
        val rnd = Random(1)
        val out = HashMap<String, Int>()
        repeat(n) {
            val x = bank.next(3, weight, calc, emptySet(), rnd)
            val k = if (x.id == "gen") "calc" else x.subject
            out[k] = (out[k] ?: 0) + 1
        }
        return out
    }

    @Test fun zeroWeightNeverAsked() {
        val c = count({ if (it == "英语") 0 else 2 })
        assertEquals(null, c["英语"])
    }

    @Test fun moreMeansMore() {
        // 语文「多」(4)，英语「少」(1)，数学「正常」(2) → 约 57% / 14% / 29%
        val c = count({ when (it) { "语文" -> 4; "英语" -> 1; else -> 2 } })
        val zh = c["语文"]!! / 6000.0
        val en = c["英语"]!! / 6000.0
        assertTrue("语文 $zh", zh in 0.52..0.62)
        assertTrue("英语 $en", en in 0.11..0.18)
    }

    @Test fun mathMix() {
        val c = count({ if (it == QuestionBank.MATH) 2 else 0 }, calc = 35)
        val calc = c["calc"]!! / 6000.0
        assertTrue("calc $calc", calc in 0.31..0.39)
    }

    @Test fun allZeroFallsBackToMath() {
        val c = count({ 0 }, n = 200)
        assertEquals(setOf("calc", QuestionBank.MATH), c.keys)
    }
}
