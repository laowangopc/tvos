package com.jianzhuomian.core

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos

/**
 * 全局呼吸节拍：6.4 秒一次（接近人平静时的呼吸频率）。
 * 所有"呼吸"效果都读同一个相位，整个界面像在同一口气里起伏。
 */
object Breath {
    const val PERIOD = 6400L

    /** 0 → 1 → 0 的平滑曲线（吸气 → 呼气） */
    fun value(now: Long = SystemClock.uptimeMillis()): Float {
        val t = (now % PERIOD) / PERIOD.toFloat()
        return 0.5f - 0.5f * cos(t * 2f * Math.PI.toFloat())
    }

    /** 当前相位（弧度），给需要自己画的 View 用 */
    fun phase(now: Long = SystemClock.uptimeMillis()) = (now % PERIOD) / PERIOD.toFloat() * 2f * Math.PI.toFloat()

    private val subs = LinkedHashMap<View, (Float) -> Unit>()
    private var ticker: ValueAnimator? = null
    private var paused = false

    /** 界面进入后台时暂停（桌面常驻后台，不能在孩子看视频时还在跑动画） */
    fun pause() {
        paused = true
        ticker?.pause()
    }

    fun resume() {
        paused = false
        ticker?.resume()
    }
    private val detachWatcher = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) = detach(v)
    }

    /** 让某个 View 跟着呼吸；View 离开窗口时自动解除 */
    fun attach(v: View, fn: (Float) -> Unit) {
        if (!subs.containsKey(v)) v.addOnAttachStateChangeListener(detachWatcher)
        subs[v] = fn
        fn(value())
        if (ticker == null) {
            ticker = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = PERIOD
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val b = value()
                    for (f in subs.values.toList()) f(b)
                }
                start()
                if (paused) pause()
            }
        }
    }

    fun detach(v: View) {
        if (subs.remove(v) != null) v.removeOnAttachStateChangeListener(detachWatcher)
        if (subs.isEmpty()) {
            ticker?.cancel(); ticker = null
        }
    }
}
