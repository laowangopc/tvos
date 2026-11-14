package com.jianzhuomian.core

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 流光配色：从主题和"种子色"（焦点应用的主色）出发，取相邻色相的同色系，
 * 饱和度和亮度都有上限 —— 有流动感，但不花哨。
 */
object Flow {
    private fun hsv(h: Float, s: Float, v: Float) = Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s, v))

    /**
     * 深色主题：底色用主题自己的色相（深而饱满），种子色只作为较亮的"光团"出现，
     * 这样暖色会显得像光，而不会被压暗成泥土色。
     * 浅色主题：所有颜色都很淡，只带一点色调。
     * 低饱和主题（如石墨黑）整体保持接近中性。
     */
    fun palette(p: Palette, seed: Int? = null): IntArray {
        val th = FloatArray(3).also { Color.colorToHSV(p.cardFocus, it) }
        val themeHue = th[0]
        val satK = (th[1] * 3f).coerceIn(0.25f, 1f)
        val seedHue = if (seed != null) FloatArray(3).also { Color.colorToHSV(seed, it) }[0]
        else themeHue + if (p.light) -40f else 50f
        return if (p.light) intArrayOf(
            hsv(themeHue, 0.14f * satK, 0.96f),
            hsv(seedHue, 0.24f * satK, 0.95f),
            hsv(themeHue + 30, 0.18f * satK, 0.94f),
            hsv(themeHue - 20, 0.12f * satK, 0.97f),
            hsv(seedHue + 35, 0.20f * satK, 0.93f),
        ) else intArrayOf(
            hsv(themeHue, 0.55f * satK, 0.27f),
            hsv(seedHue, 0.46f * satK, 0.55f),
            hsv(themeHue + 30, 0.48f * satK, 0.42f),
            hsv(themeHue - 25, 0.50f * satK, 0.19f),
            hsv(seedHue + 35, 0.40f * satK, 0.46f),
        )
    }

    /** 同一色系里的明暗变化（用于按钮、选项的斜向渐变）：色相只偏几度，主要靠明度 */
    fun neighbor(c: Int, dh: Float, dv: Float, ds: Float = 0f): Int {
        val hs = FloatArray(3)
        Color.colorToHSV(c, hs)
        return hsv(hs[0] + dh, (hs[1] + ds).coerceIn(0f, 1f), (hs[2] + dv).coerceIn(0f, 1f))
    }

    val grain: Bitmap by lazy {
        val s = 128
        val r = Random(11)
        val px = IntArray(s * s) {
            val v = r.nextInt(256)
            Color.argb(r.nextInt(12), v, v, v)
        }
        Bitmap.createBitmap(px, s, s, Bitmap.Config.ARGB_8888)
    }
}

/**
 * 流光背景：几团柔和的大色块沿各自很慢的轨迹漂移、呼吸，彼此晕染。
 * 在 1/8 分辨率上渲染再平滑放大（加细噪点防色带），每秒 20 帧，开销很低。
 * 不可见时自动暂停。
 */
class FlowView(ctx: Context, palette: IntArray = Flow.palette(P)) : View(ctx) {

    private var cur = palette.copyOf()
    private var from = palette.copyOf()
    private var to = palette.copyOf()
    private var mixAnim: ValueAnimator? = null

    private var small: Bitmap? = null
    private var smallCanvas: Canvas? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blit = Paint(Paint.FILTER_BITMAP_FLAG)
    private val grain = Paint().apply { shader = BitmapShader(Flow.grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    private val dst = Rect()
    private val start = SystemClock.uptimeMillis() - Random.nextLong(60_000)
    private var running = false
    // 低配电视：10 帧/秒（色块漂移很慢，肉眼几乎看不出差别）
    private val frameMs = if (Device.isLowEnd(ctx)) 100L else 50L

    /** 每画一帧回调一次（用于驱动毛玻璃跟着更新） */
    var onFrame: (() -> Unit)? = null

    // 光尘：十来颗非常淡、虚化的光点，缓慢上浮
    private val dust = Array(12) {
        val r = Random(100 + it)
        floatArrayOf(r.nextFloat(), r.nextFloat(), 0.012f + r.nextFloat() * 0.03f, 0.004f + r.nextFloat() * 0.008f, r.nextFloat() * 6.28f)
    }

    // 每团色块的运动参数：周期在 40~90 秒之间
    private val speed = floatArrayOf(0.115f, 0.083f, 0.097f, 0.070f, 0.131f)
    private val phase = floatArrayOf(0.0f, 1.7f, 3.1f, 4.4f, 5.6f)

    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            render()
            invalidate()
            onFrame?.invoke()
            postDelayed(this, frameMs)
        }
    }

    fun setPalette(p: IntArray, ms: Long = 1400) {
        from = cur.copyOf()
        to = p.copyOf()
        mixAnim?.cancel()
        mixAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            addUpdateListener {
                val t = it.animatedValue as Float
                for (i in cur.indices) cur[i] = Art.mix(from[i], to[i], t)
                if (!running) {
                    render(); invalidate(); onFrame?.invoke()
                }
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0 || h <= 0) return
        small = Bitmap.createBitmap((w / 8).coerceAtLeast(8), (h / 8).coerceAtLeast(8), Bitmap.Config.ARGB_8888)
        smallCanvas = Canvas(small!!)
        render()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        setRunning(visibility == VISIBLE)
    }

    override fun onDetachedFromWindow() {
        setRunning(false)
        super.onDetachedFromWindow()
    }

    private fun setRunning(r: Boolean) {
        if (r == running) return
        running = r
        removeCallbacks(frame)
        if (r) post(frame)
    }

    private fun render() {
        val c = smallCanvas ?: return
        val b = small ?: return
        val w = b.width.toFloat()
        val h = b.height.toFloat()
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        // 底色：两种颜色的斜向渐变，方向也在缓慢旋转
        val a = t * 0.02f
        paint.shader = LinearGradient(
            w * (0.5f - 0.6f * cos(a)), h * (0.5f - 0.6f * sin(a)),
            w * (0.5f + 0.6f * cos(a)), h * (0.5f + 0.6f * sin(a)),
            cur[3], cur[0], Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, paint)
        val base = min(w, h)
        for (i in 0 until 4) {
            val col = cur[(i + 1) % cur.size]
            val x = w * (0.5f + 0.42f * sin(t * speed[i] + phase[i]))
            val y = h * (0.5f + 0.40f * cos(t * speed[i] * 0.77f + phase[i] * 1.3f))
            val r = base * (0.75f + 0.18f * sin(t * 0.05f + i))
            // 色块浓度随全局呼吸轻微起伏
            val breath = Breath.value()
            paint.shader = RadialGradient(x, y, r, Art.withAlpha(col, (0xC0 + 0x2C * breath).toInt()), Art.withAlpha(col, 0), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, paint)
        }
        for ((i, d) in dust.withIndex()) {
            val px = w * ((d[0] + 0.02f * sin(t * 0.3f + d[4])) % 1f)
            val py = h * (1f - ((d[1] + t * d[3]) % 1f))
            val pr = w * d[2]
            val tw = 0.6f + 0.4f * sin(t * 0.8f + d[4] * 3f) // 轻微闪烁
            val lc = Art.mix(cur[(i % 4) + 1], Color.WHITE, 0.6f)
            paint.shader = RadialGradient(px, py, pr, Art.withAlpha(lc, ((if (P.light) 0x30 else 0x46) * tw).toInt()), 0, Shader.TileMode.CLAMP)
            c.drawCircle(px, py, pr, paint)
        }
    }

    override fun onDraw(c: Canvas) {
        val b = small ?: return
        dst.set(0, 0, width, height)
        c.drawBitmap(b, null, dst, blit)
        c.drawRect(dst, grain)
    }
}
