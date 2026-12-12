package com.jianzhuomian.enlighten

import android.content.Context
import org.json.JSONObject

/**
 * 睡前故事：原创短故事，一页一张全屏插图、一两句话、一段朗读。
 * 内容在 assets/course/stories.json；插图和录音和课程一样，第一次听时下载（下载包名 stories）。
 */
object Stories {
    const val PACK = "stories"
    /** 免费可以听的故事数（前几个），其余是会员故事 */
    const val FREE = 2
    /** 睡前模式连着讲几个 */
    const val BEDTIME_COUNT = 3

    const val END = "故事讲完啦，晚安。"
    const val GOODNIGHT = "该睡觉啦，闭上眼睛，晚安。"
    fun intro(s: Story) = "睡前故事：${s.title}"

    class Page(val text: String, val img: String)
    class Story(val id: String, val title: String, val pages: List<Page>) {
        val cover get() = pages.first().img
        /** 故事屋里的封面小图：打包在应用里，不用等下载（tools/make_story_covers.py 生成） */
        val thumb get() = "storycover_$id"
    }

    fun parse(json: String): List<Story> {
        val a = JSONObject(json).getJSONArray("stories")
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val ps = o.getJSONArray("pages")
            Story(o.getString("id"), o.getString("title"), (0 until ps.length()).map { j ->
                val p = ps.getJSONObject(j)
                Page(p.getString("text"), p.getString("img"))
            })
        }
    }

    @Volatile private var cached: List<Story>? = null

    fun all(ctx: Context): List<Story> = cached ?: try {
        parse(ctx.assets.open("course/stories.json").use { it.readBytes().toString(Charsets.UTF_8) })
    } catch (_: Exception) {
        emptyList()
    }.also { cached = it }

    /** 会说的每一句话（生成录音用） */
    fun phrases(list: List<Story>): List<String> =
        listOf(END, GOODNIGHT) + list.flatMap { s -> listOf(intro(s)) + s.pages.map { it.text } }

    fun images(list: List<Story>): List<String> = list.flatMap { s -> s.pages.map { it.img } }
    fun thumbs(list: List<Story>): List<String> = list.map { it.thumb }

    fun free(index: Int) = index < FREE

    // ---------------------------------------------------------------- 听过的故事

    private fun sp(ctx: Context) = ctx.getSharedPreferences("stories", Context.MODE_PRIVATE)
    fun heard(ctx: Context): Set<String> = sp(ctx).getStringSet("heard", emptySet()) ?: emptySet()
    fun markHeard(ctx: Context, id: String) { sp(ctx).edit().putStringSet("heard", heard(ctx) + id).apply() }

    /** 睡前模式要讲的故事：能听的里面，先挑没听过的，不够再挑听过的 */
    fun bedtimePick(all: List<Story>, pro: Boolean, heard: Set<String>, n: Int = BEDTIME_COUNT, seed: Long = System.currentTimeMillis()): List<Story> {
        val allowed = all.filterIndexed { i, _ -> pro || free(i) }
        val r = kotlin.random.Random(seed)
        return (allowed.filter { it.id !in heard }.shuffled(r) + allowed.filter { it.id in heard }.shuffled(r)).take(n)
    }
}
