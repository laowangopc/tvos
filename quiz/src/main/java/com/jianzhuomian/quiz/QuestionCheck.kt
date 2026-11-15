package com.jianzhuomian.quiz

import org.json.JSONArray
import org.json.JSONObject

/**
 * 题目校验：内置题库和在线题库用同一套规则（与 tools/validate_questions.py 一致）。
 * 不合格的题直接跳过，不会让应用出错。
 */
object QuestionCheck {
    val SUBJECTS = setOf("语文", "拼音", "数学", "英语", "常识", "科学", "物理", "化学", "生物", "历史", "地理", "道德与法治", "思想政治")

    class Parsed(val questions: List<Question>, val skipped: Int)

    /** 同一道题的判定：科目 + 题干 */
    fun key(q: Question) = q.subject + "|" + q.text.trim()

    /** 题目 id 由内容决定：同一道题在内置和在线题库里 id 相同，"最近做过"的记录也就通用 */
    fun id(subject: String, text: String) = "q" + Integer.toHexString((subject + "|" + text.trim()).hashCode())

    fun parseArray(json: String, tag: String): Parsed {
        val arr = JSONArray(json)
        val out = ArrayList<Question>(arr.length())
        var skipped = 0
        for (i in 0 until arr.length()) {
            val q = arr.optJSONObject(i)?.let { parse(it) }
            if (q != null) out += q else skipped++
        }
        return Parsed(out, skipped)
    }

    /** 不合格返回 null */
    fun parse(o: JSONObject): Question? {
        val s = o.optString("s").trim()
        val g = o.optInt("g", -1)
        val q = o.optString("q").trim()
        val a = o.optString("a").trim()
        val w = o.optJSONArray("w") ?: return null
        if (s !in SUBJECTS || g !in GRADE_MIN..GRADE_MAX || q.isEmpty() || a.isEmpty() || q.length > 300) return null
        if (w.length() != 3) return null
        val wrongs = (0 until 3).map { w.optString(it).trim() }
        if (wrongs.any { it.isEmpty() || it.length > 120 } || a.length > 120) return null
        if ((wrongs + a).toSet().size != 4) return null
        return Question(id(s, q), s, g, q, a, wrongs, o.optString("e", "").trim().take(300))
    }

    fun toJson(q: Question): JSONObject = JSONObject()
        .put("s", q.subject).put("g", q.grade).put("q", q.text).put("a", q.answer)
        .put("w", JSONArray(q.wrongs)).apply { if (q.explain.isNotEmpty()) put("e", q.explain) }
}
