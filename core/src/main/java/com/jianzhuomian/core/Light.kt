package com.jianzhuomian.core

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 统一光照：假设唯一的光源在左上方。
 * 所有高光、边缘光、阴影都按这个方向来画，画面才"立"得起来。
 */
object Light {
    /** 光线方向（度）：从左上照向右下 */
    const val ANGLE = 225f

    /** 焦点元素抬起时的辉光颜色（Android 9 以上系统阴影支持着色） */
    fun glow(v: View, color: Int = P.accent) {
        if (Build.VERSION.SDK_INT >= 28) {
            v.outlineSpotShadowColor = color
            v.outlineAmbientShadowColor = color
        }
    }
}

/**
 * 聚光：一团柔和的光，滑到焦点元素背后，像玻璃被它照亮。
 * 放在毛玻璃之上、内容之下。
 */
class SpotlightView(ctx: Context) : View(ctx) {
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var color = Color.WHITE
    private var shown = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var anim: ValueAnimator? = null
    private var breath = 1f

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Breath.attach(this) { breath = it; if (shown > 0f) invalidate() }
    }

    fun moveTo(x: Float, y: Float, r: Float, c: Int) {
        anim?.cancel()
        if (shown == 0f) {
            cx = x; cy = y; radius = r; color = c
        }
        val fx = cx
        val fy = cy
        val fr = radius
        val fs = shown
        val startColor = color
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                val t = it.animatedValue as Float
                cx = fx + (x - fx) * t
                cy = fy + (y - fy) * t
                radius = fr + (r - fr) * t
                color = Art.mix(startColor, c, t)
                shown = fs + (1f - fs) * t
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        if (shown <= 0f || radius <= 0f) return
        val core = Art.mix(color, Color.WHITE, if (P.light) 0.7f else 0.45f)
        val a = (if (P.light) 0.7f else 1f) * (0.78f + 0.22f * breath)
        paint.shader = RadialGradient(
            cx, cy, radius * (0.97f + 0.06f * breath),
            intArrayOf(Art.withAlpha(core, (0x5C * shown * a).toInt()), Art.withAlpha(color, (0x34 * shown * a).toInt()), 0),
            floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, radius * (0.97f + 0.06f * breath), paint)
    }
}

/**
 * 边缘光：焦点卡片的描边。朝光源一侧最亮、背光一侧变暗，随卡片倾斜而转动；
 * 表面再加一层很薄的"镀膜"高光。
 */
class RimView(ctx: Context, private val radiusDp: Float) : View(ctx) {
    var tilt = 0f
        set(v) { field = v; invalidate() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val coat = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val r = context.dpf(radiusDp)
        val sw = context.dpf(2f)
        rect.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2)
        // 光源方向随倾斜轻微转动
        val ang = Math.toRadians((Light.ANGLE + tilt * 8f).toDouble())
        val dx = (-cos(ang) * max(w, h) / 2).toFloat()
        val dy = (-sin(ang) * max(w, h) / 2).toFloat()
        val rim = if (P.light) P.accent else Color.WHITE
        stroke.strokeWidth = sw
        stroke.shader = LinearGradient(
            w / 2 + dx, h / 2 + dy, w / 2 - dx, h / 2 - dy,
            intArrayOf(Art.withAlpha(rim, 0xFF), Art.withAlpha(rim, 0x9A), Art.withAlpha(rim, 0x40), Art.withAlpha(rim, 0x80)),
            floatArrayOf(0f, 0.35f, 0.75f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(rect, r, r, stroke)
        // 表面镀膜：上缘一层很薄的亮光
        coat.shader = LinearGradient(0f, 0f, 0f, h * 0.42f, Art.withAlpha(Color.WHITE, 0x2C), 0, Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, r, r, coat)
    }
}

/** 答对时从某一点炸开的一圈光晕 */
class LightBurst(ctx: Context) : View(ctx) {
    private var x = 0f
    private var y = 0f
    private var t = 1f
    private var color = Color.WHITE
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun fire(px: Float, py: Float, c: Int) {
        x = px; y = py; color = c
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 750
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        if (t >= 1f) return
        val r = context.dpf(40f) + context.dpf(420f) * t
        val a = ((1f - t) * 0x70).toInt()
        paint.shader = RadialGradient(x, y, r,
            intArrayOf(Art.withAlpha(Color.WHITE, a), Art.withAlpha(color, a / 2), 0),
            floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, paint)
    }
}

/** 呼吸的光环（放在解锁圆环后面） */
class HaloView(ctx: Context, private val color: Int) : View(ctx) {
    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var anim: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 与全局呼吸节拍同步
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Breath.PERIOD
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { t = Breath.phase() - (Math.PI / 2).toFloat(); invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val r = width / 2f * (0.82f + 0.08f * sin(t))
        val a = (0x50 + 0x20 * sin(t)).toInt()
        paint.shader = RadialGradient(width / 2f, height / 2f, r,
            intArrayOf(Art.withAlpha(color, a), Art.withAlpha(color, a / 3), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(width / 2f, height / 2f, r, paint)
    }
}
