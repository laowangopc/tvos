package com.jianzhuomian.enlighten

import android.content.Context
import org.json.JSONObject

/**
 * 讲故事的两个书架：
 * - 睡前故事：原创短故事，一页一张全屏插图、一两句话、一段朗读。
 * - 十万个为什么：一个问题讲 4 页，最后一道小题。
 * 内容在 assets/course/<书架>.json；插图和录音和课程一样，第一次听时下载（下载包名就是书架名）。
 */
enum class Shelf(val file: String, val pack: String, val title: String, val icon: String, val coverPrefix: String, val introPrefix: String,
                 val sub: String) {
    STORIES("stories.json", "stories", "睡前故事", "🌙", "storycover_", "睡前故事：", "选一个故事听，或者用睡前模式连着听 3 个"),
    WHYS("whys.json", "whys", "十万个为什么", "❓", "whycover_", "十万个为什么：", "天为什么是蓝的？雨从哪里来？听完还有一道小题");

    val bedtime get() = this == STORIES
}

object Stories {
    const val PACK = "stories"
    /** 免费可以听的故事数（前几个），其余是会员故事 */
    const val FREE = 2
    /** 睡前模式连着讲几个 */
    const val BEDTIME_COUNT = 3

    const val END = "故事讲完啦，晚安。"
    const val GOODNIGHT = "该睡觉啦，闭上眼睛，晚安。"
    const val WHY_END = "你又知道了一个为什么！"
    fun intro(s: Story) = s.shelf.introPrefix + s.title

    class Page(val text: String, val img: String)
    /** 十万个为什么的小题：答案 a，干扰项 w */
    class Quiz(val q: String, val a: String, val w: List<String>)
    class Story(val id: String, val title: String, val pages: List<Page>, val shelf: Shelf = Shelf.STORIES, val quiz: Quiz? = null) {
        val cover get() = pages.first().img
        /** 书架上的封面小图：打包在应用里，不用等下载（tools/make_story_covers.py 生成） */
        val thumb get() = shelf.coverPrefix + id
    }

    fun parse(json: String, shelf: Shelf = Shelf.STORIES): List<Story> {
        val a = JSONObject(json).getJSONArray("stories")
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val ps = o.getJSONArray("pages")
            val q = o.optJSONObject("quiz")?.let { z ->
                val w = z.getJSONArray("w")
                Quiz(z.getString("q"), z.getString("a"), (0 until w.length()).map { w.getString(it) })
            }
            Story(o.getString("id"), o.getString("title"), (0 until ps.length()).map { j ->
                val p = ps.getJSONObject(j)
                Page(p.getString("text"), p.getString("img"))
            }, shelf, q)
        }
    }

    private val cached = java.util.concurrent.ConcurrentHashMap<Shelf, List<Story>>()

    fun all(ctx: Context, shelf: Shelf = Shelf.STORIES): List<Story> = cached[shelf] ?: try {
        parse(ctx.assets.open("course/${shelf.file}").use { it.readBytes().toString(Charsets.UTF_8) }, shelf)
    } catch (_: Exception) {
        emptyList()
    }.also { cached[shelf] = it }

    /** 会说的每一句话（生成录音用） */
    fun phrases(list: List<Story>): List<String> =
        listOf(END, GOODNIGHT, WHY_END) + list.flatMap { s ->
            listOf(intro(s)) + s.pages.map { it.text } + listOfNotNull(s.quiz?.q, s.quiz?.a) + s.quiz?.w.orEmpty()
        }

    fun images(list: List<Story>): List<String> = list.flatMap { s -> s.pages.map { it.img } }
    fun thumbs(list: List<Story>): List<String> = list.map { it.thumb }

    fun free(index: Int) = index < FREE

    // ---------------------------------------------------------------- 听过的故事

    private fun sp(ctx: Context) = ctx.getSharedPreferences("stories", Context.MODE_PRIVATE)
    private fun key(shelf: Shelf) = if (shelf == Shelf.STORIES) "heard" else "heard_${shelf.pack}"
    fun heard(ctx: Context, shelf: Shelf = Shelf.STORIES): Set<String> = sp(ctx).getStringSet(key(shelf), emptySet()) ?: emptySet()
    fun markHeard(ctx: Context, id: String, shelf: Shelf = Shelf.STORIES) {
        sp(ctx).edit().putStringSet(key(shelf), heard(ctx, shelf) + id).apply()
    }

    /** 睡前模式要讲的故事：能听的里面，先挑没听过的，不够再挑听过的 */
    fun bedtimePick(all: List<Story>, pro: Boolean, heard: Set<String>, n: Int = BEDTIME_COUNT, seed: Long = System.currentTimeMillis()): List<Story> {
        val allowed = all.filterIndexed { i, _ -> pro || free(i) }
        val r = kotlin.random.Random(seed)
        return (allowed.filter { it.id !in heard }.shuffled(r) + allowed.filter { it.id in heard }.shuffled(r)).take(n)
    }
}
