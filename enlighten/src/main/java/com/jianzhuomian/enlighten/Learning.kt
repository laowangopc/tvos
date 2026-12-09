package com.jianzhuomian.enlighten

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jianzhuomian.core.Peers
import java.util.concurrent.Executors

/**
 * 在启蒙乐园里时告诉每日一练「孩子在学习」：这段时间不弹答题。
 * 每 30 秒续一次；离开乐园（按主页键去看电视）后 90 秒内失效，到时间照常弹题。
 */
class Learning {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            io.execute { Peers.learning() }
            handler.postDelayed(this, 30_000L)
        }
    }

    fun start() { handler.removeCallbacks(tick); handler.post(tick) }
    fun stop() = handler.removeCallbacks(tick)

    companion object {
        val io = Executors.newSingleThreadExecutor()

        private fun read(ctx: Context, name: String) = ctx.assets.open("course/$name").use { it.readBytes().toString(Charsets.UTF_8) }

        @Volatile private var cached: List<Course>? = null

        /** 课程内容：识字各级 hanzi1.json、hanzi2.json……，看图认词 english.json、world.json */
        fun content(ctx: Context): Content {
            val files = ctx.assets.list("course").orEmpty().toSet()
            val hanzi = generateSequence(1) { it + 1 }.map { "hanzi$it.json" }.takeWhile { it in files }
                .map { Courses.parseHanzi(read(ctx, it)) }.toList()
            val words = Courses.WORD_FILES.map { "$it.json" }.filter { it in files }.map { Courses.parseWords(read(ctx, it)) }
            val pinyin = if ("pinyin.json" in files) Courses.parsePinyin(read(ctx, "pinyin.json")) else emptyList()
            val poems = if ("poems.json" in files) Courses.parsePoems(read(ctx, "poems.json")) else emptyList()
            val englishPlus = if ("english2.json" in files) Courses.parseEnglishPlus(read(ctx, "english2.json")) else emptyList()
            return Content(hanzi, words, pinyin, poems, englishPlus)
        }

        fun courses(ctx: Context): List<Course> = cached ?: Courses.all(content(ctx)).also { cached = it }
    }
}
