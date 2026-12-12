package com.jianzhuomian.quiz

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 家人留言（电视端）：家长在手机上写几句话、拍张照片，电视上弹出来给孩子看，还会读出来。
 *
 * 同步时服务器带来没看过的留言 → 照片先下载到本地 → 弹出留言画面 → 孩子看过之后，下次同步告诉服务器"已读"，
 * 家长手机上就显示"孩子看过了"。本地留最近 [KEEP] 条，可以在「每日一练」首页再翻出来看。
 */
object Messages {
    const val KEEP = 20
    private const val PREFS = "messages"

    class Msg(val id: Long, val from: String, val text: String, val photo: Boolean, val at: Long) {
        /** 显示用的称呼："妈妈的留言"；没填就是"家人的留言" */
        val title: String get() = "${from.ifBlank { "家人" }}的留言"

        /** 读出来的话 */
        val spoken: String get() = "${from.ifBlank { "家人" }}给你留言了。" + text

        fun toJson(): JSONObject = JSONObject().put("id", id).put("from", from).put("text", text)
            .put("photo", photo).put("at", at)

        companion object {
            fun from(o: JSONObject) = Msg(o.optLong("id", -1), o.optString("from").take(8),
                o.optString("text").take(200), o.optBoolean("photo"), o.optLong("at"))
        }
    }

    private lateinit var sp: SharedPreferences
    private lateinit var dir: File

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        dir = File(ctx.applicationContext.filesDir, "msg")
    }

    /** 最近的留言，新的在前 */
    @Synchronized
    fun all(): List<Msg> {
        val a = runCatching { JSONArray(sp.getString("list", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Msg::from) }.filter { it.id >= 0 }
    }

    /** 还没看过的留言，先来的在前 */
    fun unseen(): List<Msg> {
        val ids = ids("unseen")
        return all().filter { it.id in ids }.sortedBy { it.id }
    }

    fun photo(m: Msg): File? = File(dir, "${m.id}.jpg").takeIf { m.photo && it.isFile }

    /**
     * 收到服务器带来的留言。[download] 取照片（测试里替换掉）。照片没下载成功的留言先不收：服务器下次还会再带来。
     * 返回有没有新留言
     */
    @Synchronized
    fun receive(arr: JSONArray, download: (Long) -> ByteArray?): Boolean {
        val known = all()
        val knownIds = known.map { it.id }.toSet()
        val fresh = ArrayList<Msg>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i)?.let(Msg::from) ?: continue
            if (m.id < 0 || m.id in knownIds || fresh.any { it.id == m.id }) continue
            if (m.text.isBlank() && !m.photo) continue
            if (m.photo) {
                val bytes = download(m.id) ?: continue
                dir.mkdirs()
                try { File(dir, "${m.id}.jpg").writeBytes(bytes) } catch (_: Exception) { continue }
            }
            fresh += m
        }
        if (fresh.isEmpty()) return false
        val list = (fresh.sortedByDescending { it.id } + known).take(KEEP)
        // 挤出去的旧留言：照片也删掉
        val keepIds = list.map { it.id }.toSet()
        known.filter { it.id !in keepIds }.forEach { File(dir, "${it.id}.jpg").delete() }
        sp.edit()
            .putString("list", JSONArray(list.map { it.toJson() }).toString())
            .putString("unseen", (ids("unseen") + fresh.map { it.id }).filter { it in keepIds }.joinToString(","))
            .apply()
        return true
    }

    /** 孩子看过了：记下来，下次同步告诉服务器 */
    @Synchronized
    fun markSeen(id: Long) {
        val unseen = ids("unseen")
        if (id !in unseen) return
        sp.edit()
            .putString("unseen", (unseen - id).joinToString(","))
            .putString("seen_acks", (ids("seen_acks") + id).takeLast(100).joinToString(","))
            .apply()
    }

    /** 要告诉服务器"已读"的留言 */
    fun pendingAcks(): List<Long> = ids("seen_acks")

    /** 服务器收到了"已读" */
    @Synchronized
    fun acked(sent: List<Long>) {
        sp.edit().putString("seen_acks", (ids("seen_acks") - sent.toSet()).joinToString(",")).apply()
    }

    private fun ids(key: String): List<Long> = sp.getString(key, "")!!.split(",").mapNotNull { it.toLongOrNull() }

    /** 多久以前：刚刚 / 5 分钟前 / 2 小时前 / 3 天前（at 是服务器时间，单位秒） */
    fun ago(at: Long, now: Long = System.currentTimeMillis() / 1000): String {
        val s = (now - at).coerceAtLeast(0)
        return when {
            s < 60 -> "刚刚"
            s < 3600 -> "${s / 60} 分钟前"
            s < 86400 -> "${s / 3600} 小时前"
            else -> "${s / 86400} 天前"
        }
    }

    /** 仅供测试 */
    internal fun resetForTest(ctx: Context) {
        init(ctx)
        sp.edit().clear().commit()
        dir.deleteRecursively()
    }
}
