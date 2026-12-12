package com.jianzhuomian.quiz

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * 学习记录：每天各科答对、答错多少（保留 30 天），以及错题本（最近 60 道）。
 *
 * 只存本机。开通会员并绑定了家长手机时，把汇总和错题同步给家长看（见 [RemoteSync]）。
 * 错题会在之后的答题里再出现（会员功能），连续答对 2 次就从错题本里移除。
 */
object Study {
    const val FEATURE = "report"
    private const val KEEP_DAYS = 30
    private const val MAX_MISTAKES = 60
    /** 错题答对几次算掌握 */
    private const val MASTER = 2
    /** 每道题有多大概率改出一道错题 */
    private const val REVIEW_CHANCE = 30

    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        if (!::sp.isInitialized) sp = ctx.applicationContext.getSharedPreferences("study", Context.MODE_PRIVATE)
    }

    class Mistake(
        val q: Question,
        val picked: String,
        val at: Long,
        val times: Int,
        val ok: Int,
    ) {
        fun json(): JSONObject = QuestionCheck.toJson(q)
            .put("id", q.id).put("picked", picked).put("at", at).put("times", times).put("ok", ok)
    }

    private fun day(t: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(t))

    // ---------------------------------------------------------------- 每日统计

    /** {"2026-11-14": {"语文": [对, 错], ...}, ...} */
    private fun days(): JSONObject = try {
        JSONObject(sp.getString("days", "{}")!!)
    } catch (_: Exception) {
        JSONObject()
    }

    // ---------------------------------------------------------------- 错题本

    fun mistakes(): List<Mistake> {
        val arr = try {
            JSONArray(sp.getString("mistakes", "[]")!!)
        } catch (_: Exception) {
            JSONArray()
        }
        val out = ArrayList<Mistake>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val q = QuestionCheck.parse(o) ?: continue
            // 自动生成的数学题没有固定 id：用题干算一个，保证同一道题能对上
            val id = o.optString("id").ifEmpty { q.id }
            out += Mistake(q.copy(id = id), o.optString("picked"), o.optLong("at"), o.optInt("times", 1), o.optInt("ok"))
        }
        return out
    }

    private fun saveMistakes(list: List<Mistake>, e: SharedPreferences.Editor) {
        e.putString("mistakes", JSONArray(list.takeLast(MAX_MISTAKES).map { it.json() }).toString())
    }

    /** 题目的稳定标识：自动生成的题用题干算 */
    fun keyOf(q: Question) = if (q.id == "gen") QuestionCheck.id(q.subject, q.text) else q.id

    /** 记录一次作答。picked 是孩子选的选项 */
    fun record(q: Question, picked: String, now: Long = System.currentTimeMillis()) {
        val correct = picked == q.answer
        val e = sp.edit()
        // 每日统计
        val d = days()
        val today = day(now)
        val subj = (d.optJSONObject(today) ?: JSONObject()).also { d.put(today, it) }
        val pair = subj.optJSONArray(q.subject) ?: JSONArray().put(0).put(0)
        pair.put(if (correct) 0 else 1, pair.optInt(if (correct) 0 else 1) + 1)
        subj.put(q.subject, pair)
        val cutoff = day(now - KEEP_DAYS * 86400_000L)
        val keep = JSONObject()
        for (k in d.keys()) if (k >= cutoff) keep.put(k, d.get(k))
        e.putString("days", keep.toString())
        // 错题本
        val key = keyOf(q)
        val list = mistakes().toMutableList()
        val i = list.indexOfFirst { it.q.id == key }
        if (correct) {
            if (i >= 0) {
                val m = list[i]
                if (m.ok + 1 >= MASTER) {
                    list.removeAt(i)
                    e.putInt("mastered", sp.getInt("mastered", 0) + 1)
                } else list[i] = Mistake(m.q, m.picked, m.at, m.times, m.ok + 1)
            }
        } else {
            val old = if (i >= 0) list.removeAt(i) else null
            // 又错了：答对次数清零，挪到最新
            list += Mistake(q.copy(id = key), picked, now, (old?.times ?: 0) + 1, 0)
        }
        saveMistakes(list, e)
        e.apply()
    }

    /** 这次要不要改出一道错题（会员功能）。recent 是最近做过的题，刚错的题不会马上再出 */
    fun pickReview(member: Boolean, recentIds: List<String>, rnd: Random, now: Long = System.currentTimeMillis()): Question? {
        if (!member || rnd.nextInt(100) >= REVIEW_CHANCE) return null
        val justSeen = recentIds.takeLast(5).toSet()
        // 隔开一会儿再复习：至少过 10 分钟
        val due = mistakes().filter { it.q.id !in justSeen && now - it.at > 10 * 60_000L }
        if (due.isEmpty()) return null
        // 错得越多越常出
        val weighted = due.flatMap { m -> List(m.times.coerceIn(1, 3)) { m } }
        return weighted[rnd.nextInt(weighted.size)].q
    }

    // ---------------------------------------------------------------- 给家长看的报告

    /** 最近 14 天每天各科对错 + 错题本（最新的 30 道）+ 累计掌握的错题数 */
    /** kid：启蒙乐园的学习日记（见 Peers.kidReport），放进报告里一起给家长看 */
    fun report(now: Long = System.currentTimeMillis(), kid: String? = null): JSONObject {
        val d = days()
        val daysOut = JSONArray()
        val c = Calendar.getInstance().apply { timeInMillis = now }
        c.add(Calendar.DAY_OF_YEAR, -13)
        repeat(14) {
            val k = day(c.timeInMillis)
            val subj = d.optJSONObject(k)
            if (subj != null && subj.length() > 0) daysOut.put(JSONObject().put("d", k).put("s", subj))
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        val ms = JSONArray()
        for (m in mistakes().takeLast(30).asReversed()) {
            ms.put(JSONObject().put("s", m.q.subject).put("g", m.q.grade).put("q", m.q.text).put("a", m.q.answer)
                .put("p", m.picked).put("t", m.times).put("at", m.at / 1000).apply { if (m.q.explain.isNotEmpty()) put("e", m.q.explain) })
        }
        return JSONObject().put("days", daysOut).put("mistakes", ms)
            .put("mistake_total", mistakes().size).put("mastered", sp.getInt("mastered", 0))
            .put("grade", Prefs.grade)
            .apply { kid?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { put("kid", it) } }
    }

    /** 报告有没有变（没变就不重复上传） */
    fun reportStamp(kid: String? = null): String =
        (sp.getString("days", "") + "|" + sp.getString("mistakes", "") + "|" + Prefs.grade + "|" + kid.orEmpty()).hashCode().toString()

    fun clear() = sp.edit().clear().apply()
}
