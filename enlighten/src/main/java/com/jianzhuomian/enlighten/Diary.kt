package com.jianzhuomian.enlighten

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 学习日记：每天学了几课、玩了几次小游戏、听了几个故事，以及最近学了什么。
 * 给家长的每周学习报告用（由「每日一练」取走，和答题情况一起上传给绑定的家长手机）。
 * 只留最近 [DAYS] 天，不记时间点，也不记孩子在别的应用里做了什么。
 */
object Diary {
    const val DAYS = 14
    const val RECENT = 10
    const val LESSON = "l"
    const val GAME = "g"
    const val STORY = "s"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("diary", Context.MODE_PRIVATE)
    fun day(d: Date = Date()): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)

    @Synchronized
    fun record(ctx: Context, kind: String, title: String, now: Date = Date()) {
        val today = day(now)
        val log = runCatching { JSONObject(sp(ctx).getString("log", "{}")!!) }.getOrDefault(JSONObject())
        val d = log.optJSONObject(today) ?: JSONObject()
        d.put(kind, d.optInt(kind) + 1)
        log.put(today, d)
        // 只留最近 DAYS 天
        val keep = log.keys().asSequence().toList().sorted().takeLast(DAYS).toSet()
        log.keys().asSequence().toList().filter { it !in keep }.forEach { log.remove(it) }
        val recent = runCatching { JSONArray(sp(ctx).getString("recent", "[]")) }.getOrDefault(JSONArray())
        val list = (0 until recent.length()).mapNotNull { recent.optJSONObject(it) }
            .filterNot { it.optString("k") == kind && it.optString("t") == title } // 同一样东西只留最新一次
        val out = JSONArray().put(JSONObject().put("k", kind).put("t", title.take(30)).put("d", today))
        list.take(RECENT - 1).forEach { out.put(it) }
        sp(ctx).edit().putString("log", log.toString()).putString("recent", out.toString()).apply()
    }

    /** 给家长报告的数据：最近 14 天每天各做了多少、最近学了什么、总星数、连续学习天数、奖章数 */
    fun export(ctx: Context, now: Date = Date()): JSONObject {
        val log = runCatching { JSONObject(sp(ctx).getString("log", "{}")!!) }.getOrDefault(JSONObject())
        val days = JSONArray()
        val c = Calendar.getInstance().apply { time = now; add(Calendar.DAY_OF_YEAR, -(DAYS - 1)) }
        repeat(DAYS) {
            val k = day(c.time)
            log.optJSONObject(k)?.let { d ->
                days.put(JSONObject().put("d", k).put(LESSON, d.optInt(LESSON)).put(GAME, d.optInt(GAME)).put(STORY, d.optInt(STORY)))
            }
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        val s = Rewards.stats(ctx, 0)
        return JSONObject().put("days", days)
            .put("recent", runCatching { JSONArray(sp(ctx).getString("recent", "[]")) }.getOrDefault(JSONArray()))
            .put("stars", s.stars).put("lessons", s.lessons).put("streak", s.streak)
            .put("badges", Rewards.earned(ctx).size)
    }
}
