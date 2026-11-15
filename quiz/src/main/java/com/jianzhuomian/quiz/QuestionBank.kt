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
            "语文", "拼音", "数学", "英语", "常识", "科学", "物理", "化学", "生物", "历史", "地理", "道德与法治", "思想政治"
        )
        const val MATH = "数学"

        /** 清单文件（版本号 + 题库文件列表），不是题目 */
        const val MANIFEST = "index.json"

        @Volatile
        private var inst: QuestionBank? = null

        fun get(ctx: Context): QuestionBank =
            inst ?: synchronized(this) { inst ?: QuestionBank(load(ctx)).also { inst = it } }

        /** 已经加载好的题库；还没加载时返回 null（界面上不要等它，见 [preload]） */
        fun peek(): QuestionBank? = inst

        /**
         * 在后台线程把题库读进内存。一千多道题解析要几百毫秒，放在界面线程里，
         * 慢一点的电视上点开每日一练会黑屏、卡住。应用启动时就调用一次。
         */
        fun preload(ctx: Context, then: (() -> Unit)? = null) {
            val app = ctx.applicationContext
            if (inst != null) { then?.invoke(); return }
            Thread {
                try {
                    get(app)
                } catch (e: Throwable) {
                    Log.e("QuestionBank", "题库加载失败", e)
                }
                then?.invoke()
            }.start()
        }

        /**
         * 在线题库更新后调用（题库同步本来就在后台线程里）：就地读好新题库再替换，
         * 读好之前答题界面继续用旧的，不会出现"正在准备题目"。
         */
        fun reloadNow(ctx: Context) {
            val fresh = try { QuestionBank(load(ctx.applicationContext)) } catch (e: Throwable) { null }
            synchronized(this) { inst = fresh }
        }

        /** 清掉缓存：下次出题时在后台重新读 */
        fun reload() = synchronized(this) { inst = null }

        /** 内置题库 + 在线题库。题干相同的题以在线版本为准（可以远程修正错题）。 */
        private fun load(ctx: Context): List<Question> {
            val byKey = LinkedHashMap<String, Question>()
            fun add(text: String, tag: String) = try {
                for (q in QuestionCheck.parseArray(text, tag).questions) byKey[QuestionCheck.key(q)] = q
            } catch (e: Exception) {
                Log.e("QuestionBank", "题库文件格式错误：$tag", e)
            }
            val online = QuestionSync.dir(ctx).listFiles()?.filter { it.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
            val onlineNames = online.map { it.name }.toSet()
            val am = ctx.assets
            for (f in (am.list("questions") ?: emptyArray()).sorted()) {
                if (!f.endsWith(".json") || f == MANIFEST) continue
                // 在线题库里有同名文件（同一份题的更新版本）：内置的那份不用再解析，省一半时间
                if (f in onlineNames) continue
                add(am.open("questions/$f").bufferedReader(Charsets.UTF_8).use { it.readText() }, f)
            }
            online.forEach { add(it.readText(Charsets.UTF_8), "online/${it.name}") }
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

    /**
     * 出一道题。weight(科目) 是家长设置的占比档位（0 = 不出），科目按档位加权随机；
     * 数学里 calcPct% 是自动出的计算题，其余从题库里的概念题、应用题里出。
     */
    fun next(grade: Int, weight: (String) -> Int, calcPct: Int, recent: Set<String>, rnd: Random): Question {
        val subjects = subjectsFor(grade).map { it to weight(it).coerceAtLeast(0) }.filter { it.second > 0 }
            .ifEmpty { listOf(MATH to 1) }
        var r = rnd.nextInt(subjects.sumOf { it.second })
        val subject = subjects.first { (_, w) -> r -= w; r < 0 }.first
        val w = window(grade)
        val pool = all.filter { it.subject == subject && it.grade in w }
        if (pool.isEmpty() || (subject == MATH && rnd.nextInt(100) < calcPct)) {
            return MathGen.generate(grade, rnd)
        }
        val fresh = pool.filter { it.id !in recent }.ifEmpty { pool }
        val weighted = fresh.flatMap { if (it.grade == grade) listOf(it, it) else listOf(it) }
        return weighted[rnd.nextInt(weighted.size)]
    }
}
