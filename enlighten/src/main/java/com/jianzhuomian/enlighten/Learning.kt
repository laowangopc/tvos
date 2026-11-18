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

        fun hanzi(ctx: Context): List<Hanzi> = Courses.parseHanzi(
            ctx.assets.open("course/hanzi1.json").use { it.readBytes().toString(Charsets.UTF_8) })

        fun courses(ctx: Context) = Courses.all(hanzi(ctx))
    }
}
