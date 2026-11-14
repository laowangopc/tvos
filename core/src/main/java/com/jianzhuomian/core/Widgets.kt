package com.jianzhuomian.core

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.DecelerateInterpolator

/** 焦点落在卡片上时，从左上到右下扫过的一道光泽 */
class SheenView(ctx: Context) : View(ctx) {
    private var t = 2f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var anim: ValueAnimator? = null

    fun play() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(-0.4f, 1.4f).apply {
            duration = 750
            startDelay = 80
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        if (t < -0.35f || t > 1.35f) return
        val w = width.toFloat()
        val h = height.toFloat()
        val x = t * (w + h)
        val band = w * 0.22f
        paint.shader = LinearGradient(
            x - band - h, 0f, x + band - h * 0.2f, h,
            intArrayOf(0, Art.withAlpha(Color.WHITE, 0x48), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, paint)
    }
}

/** 环形进度（剩余时间、解锁动画） */
class RingView(ctx: Context, private val strokeDp: Float = 3f) : View(ctx) {
    var progress = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var color = Color.WHITE
    var trackColor = Art.withAlpha(Color.WHITE, 0x33)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()

    fun animateTo(p: Float, ms: Long = 900) {
        ValueAnimator.ofFloat(progress, p).apply {
            duration = ms
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { progress = it.animatedValue as Float }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val s = context.dpf(strokeDp)
        paint.strokeWidth = s
        rect.set(s / 2, s / 2, width - s / 2, height - s / 2)
        paint.color = trackColor
        c.drawOval(rect, paint)
        paint.color = color
        c.drawArc(rect, -90f, 360f * progress, false, paint)
    }
}

/** 开关（代替“开/关”文字） */
class SwitchView(ctx: Context) : View(ctx) {
    var on = false
        set(v) {
            if (field == v) return
            field = v
            ValueAnimator.ofFloat(knob, if (v) 1f else 0f).apply {
                duration = 180
                addUpdateListener { knob = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    private var knob = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    fun set(v: Boolean) {
        on = v; knob = if (v) 1f else 0f; invalidate()
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        rect.set(0f, 0f, w, h)
        paint.color = if (knob < 0.5f) Art.withAlpha(P.dim, 0x66) else P.accent
        c.drawRoundRect(rect, h / 2, h / 2, paint)
        val r = h / 2 - context.dpf(3f)
        val cx = h / 2 + (w - h) * knob
        paint.color = Color.WHITE
        c.drawCircle(cx, h / 2, r, paint)
    }
}

/** 分段进度条（答题：需要答对几题） */
class SegmentBar(ctx: Context) : View(ctx) {
    var total = 3
        set(v) { field = v; invalidate() }
    var done = 0
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(c: Canvas) {
        if (total <= 0) return
        val gap = context.dpf(6f)
        val w = (width - gap * (total - 1)) / total
        val h = height.toFloat()
        for (i in 0 until total) {
            val x = i * (w + gap)
            rect.set(x, 0f, x + w, h)
            paint.color = if (i < done) P.accent else Art.withAlpha(P.text, 0x26)
            c.drawRoundRect(rect, h / 2, h / 2, paint)
        }
    }
}
