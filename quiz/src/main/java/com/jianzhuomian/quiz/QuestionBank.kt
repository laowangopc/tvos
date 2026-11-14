package com.jianzhuomian.quiz

import android.content.Context
import android.util.Log
import kotlin.random.Random

/**
 * 题库：内置的 assets/questions/ 目录下的题库，加上在线订阅下载的题库（见 [QuestionSync]）。
 *
 * 每道题格式：{"s":"科目","g":年级0-12（0=学龄前）,"q":"题干","a":"正确答案","w":["干扰1","干扰2","干扰3"],"e":"解析(可选)"}
 *
 * 出题范围：孩子当前年级及往前两个年级（复习为主，当前年级的题出现概率加倍）。
 * 学龄前只出学龄前的题；小学生也不会回头做学龄前的题（太简单）。
 * 数学题另外由 [MathGen] 按年级自动生成，取之不尽。
 */
class QuestionBank(val all: List<Question>) {

    companion object {
        val SUBJECT_ORDER = listOf(
            "语文", "数学", "英语", "常识", "科学", "物理", "化学", "生物", "历史", "地理", "道德与法治", "思想政治"
        )
        const val MATH = "数学"

        /** 清单文件（版本号 + 题库文件列表），不是题目 */
        const val MANIFEST = "index.json"

        @Volatile
        private var inst: QuestionBank? = null

        fun get(ctx: Context): QuestionBank =
            inst ?: synchronized(this) { inst ?: QuestionBank(load(ctx)).also { inst = it } }

        /** 在线题库更新后调用：下次出题时重新加载 */
        fun reload() = synchronized(this) { inst = null }

        /** 内置题库 + 在线题库。题干相同的题以在线版本为准（可以远程修正错题）。 */
        private fun load(ctx: Context): List<Question> {
            val byKey = LinkedHashMap<String, Question>()
            fun add(text: String, tag: String) = try {
                for (q in QuestionCheck.parseArray(text, tag).questions) byKey[QuestionCheck.key(q)] = q
            } catch (e: Exception) {
                Log.e("QuestionBank", "题库文件格式错误：$tag", e)
            }
            val am = ctx.assets
            for (f in (am.list("questions") ?: emptyArray()).sorted()) {
                if (!f.endsWith(".json") || f == MANIFEST) continue
                add(am.open("questions/$f").bufferedReader(Charsets.UTF_8).use { it.readText() }, f)
            }
            QuestionSync.dir(ctx).listFiles()?.filter { it.name.endsWith(".json") }?.sortedBy { it.name }?.forEach {
                add(it.readText(Charsets.UTF_8), "online/${it.name}")
            }
            return byKey.values.toList()
        }
    }

    fun window(grade: Int) = if (grade <= 0) 0..0 else maxOf(1, grade - 2)..grade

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
