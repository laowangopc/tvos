package com.tvos.quizlauncher

import android.content.Context
import android.util.Log
import org.json.JSONArray
import kotlin.random.Random

/**
 * 题库：读取 assets/questions/ 下所有 .json 文件。
 *
 * 每道题格式：{"s":"科目","g":年级1-12,"q":"题干","a":"正确答案","w":["干扰1","干扰2","干扰3"],"e":"解析(可选)"}
 *
 * 出题范围：孩子当前年级及往前两个年级（复习为主，当前年级的题出现概率加倍）。
 * 数学题另外由 [MathGen] 按年级自动生成，取之不尽。
 */
class QuestionBank(val all: List<Question>) {

    companion object {
        val SUBJECT_ORDER = listOf(
            "语文", "数学", "英语", "科学", "物理", "化学", "生物", "历史", "地理", "道德与法治", "思想政治"
        )
        const val MATH = "数学"

        @Volatile
        private var inst: QuestionBank? = null

        fun get(ctx: Context): QuestionBank =
            inst ?: synchronized(this) { inst ?: QuestionBank(load(ctx)).also { inst = it } }

        private fun load(ctx: Context): List<Question> {
            val out = ArrayList<Question>()
            val am = ctx.assets
            for (f in (am.list("questions") ?: emptyArray()).sorted()) {
                if (!f.endsWith(".json")) continue
                try {
                    val txt = am.open("questions/$f").bufferedReader(Charsets.UTF_8).use { it.readText() }
                    out += parse(txt, f)
                } catch (e: Exception) {
                    Log.e("QuestionBank", "题库文件格式错误：$f", e)
                }
            }
            return out
        }

        fun parse(json: String, fileTag: String): List<Question> {
            val arr = JSONArray(json)
            val out = ArrayList<Question>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val w = o.getJSONArray("w")
                out += Question(
                    id = o.optString("id", "$fileTag#$i"),
                    subject = o.getString("s"),
                    grade = o.getInt("g"),
                    text = o.getString("q"),
                    answer = o.getString("a"),
                    wrongs = (0 until w.length()).map { w.getString(it) },
                    explain = o.optString("e", "")
                )
            }
            return out
        }
    }

    fun window(grade: Int) = maxOf(1, grade - 2)..grade

    /** 当前年级可以出题的科目（数学总是有）。 */
    fun subjectsFor(grade: Int): List<String> {
        val w = window(grade)
        val s = all.asSequence().filter { it.grade in w }.map { it.subject }.toMutableSet()
        s += MATH
        return s.sortedBy { SUBJECT_ORDER.indexOf(it).let { i -> if (i < 0) 99 else i } }
    }

    fun next(grade: Int, disabled: Set<String>, recent: Set<String>, rnd: Random): Question {
        val subjects = subjectsFor(grade).filter { it !in disabled }.ifEmpty { listOf(MATH) }
        val subject = subjects[rnd.nextInt(subjects.size)]
        val w = window(grade)
        val pool = all.filter { it.subject == subject && it.grade in w }
        if (pool.isEmpty() || (subject == MATH && rnd.nextInt(100) < 65)) {
            return MathGen.generate(grade, rnd)
        }
        val fresh = pool.filter { it.id !in recent }.ifEmpty { pool }
        val weighted = fresh.flatMap { if (it.grade == grade) listOf(it, it) else listOf(it) }
        return weighted[rnd.nextInt(weighted.size)]
    }
}
