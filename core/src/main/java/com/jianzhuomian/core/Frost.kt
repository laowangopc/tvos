package com.jianzhuomian.core

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import kotlin.random.Random

/** 快速模糊：三次盒式模糊 ≈ 高斯模糊，作用在缩小后的小图上，几毫秒就能完成。 */
object Blur {
    fun box(bmp: Bitmap, radius: Int, passes: Int = 3): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val a = IntArray(w * h)
        val b = IntArray(w * h)
        bmp.getPixels(a, 0, w, 0, 0, w, h)
        repeat(passes) {
            pass(a, b, w, h, radius, true)
            pass(b, a, w, h, radius, false)
        }
        val out = if (bmp.isMutable) bmp else bmp.copy(Bitmap.Config.ARGB_8888, true)
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val len = if (horizontal) w else h
        val lines = if (horizontal) h else w
        val div = 2 * r + 1
        for (line in 0 until lines) {
            fun idx(i: Int): Int {
                val c = i.coerceIn(0, len - 1)
                return if (horizontal) line * w + c else c * w + line
            }
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) {
                val p = src[idx(i)]
                sa += p ushr 24; sr += (p shr 16) and 0xFF; sg += (p shr 8) and 0xFF; sb += p and 0xFF
            }
            for (i in 0 until len) {
                dst[idx(i)] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val pOut = src[idx(i - r)]
                val pIn = src[idx(i + r + 1)]
                sa += (pIn ushr 24) - (pOut ushr 24)
                sr += ((pIn shr 16) and 0xFF) - ((pOut shr 16) and 0xFF)
                sg += ((pIn shr 8) and 0xFF) - ((pOut shr 8) and 0xFF)
                sb += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
    }

    /** 把一个 View（及其子树）缩小绘制并模糊 */
    fun snapshot(v: View, downscale: Int, radius: Int): Bitmap? {
        if (v.width <= 0 || v.height <= 0) return null
        val w = (v.width / downscale).coerceAtLeast(1)
        val h = (v.height / downscale).coerceAtLeast(1)
        return try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.scale(w / v.width.toFloat(), h / v.height.toFloat())
            v.draw(c)
            box(bmp, radius)
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * 毛玻璃的"背景源"：对背景层拍一张缩小的模糊快照，所有玻璃面板都从这张图里取自己背后的那一块。
 * 背景变化时调用 [capture]；页面滚动时会自动重绘玻璃，让它始终对齐背后的画面。
 */
class Frost(val source: View, private val downscale: Int = 10, private val radius: Int = 5) {
    private val lowEnd = Device.isLowEnd(source.context)
    var bitmap: Bitmap? = null
        private set
    private val hosts = ArrayList<WeakReference<View>>()

    init {
        source.viewTreeObserver.addOnScrollChangedListener { invalidateHosts() }
        source.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            var lastW = 0
            var lastH = 0
            override fun onGlobalLayout() {
                if (source.width != lastW || source.height != lastH) {
                    lastW = source.width; lastH = source.height
                    capture()
                }
            }
        })
    }

    private var lastCapture = 0L

    /** 背景在持续流动时用：限制在约 10 帧/秒（玻璃是模糊的，再高也看不出差别） */
    fun captureThrottled(minIntervalMs: Long = 100) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastCapture < if (lowEnd) minIntervalMs * 2 else minIntervalMs) return
        lastCapture = now
        capture()
    }

    fun capture() {
        Blur.snapshot(source, downscale, radius)?.let { bitmap = it }
        invalidateHosts()
    }

    fun register(v: View) {
        if (hosts.none { it.get() === v }) {
            hosts.removeAll { it.get() == null }
            hosts += WeakReference(v)
        }
    }

    fun invalidateHosts() = hosts.forEach { it.get()?.invalidate() }
}

/** 细微噪点：让玻璃有磨砂质感，而不是一块平滑的色块 */
private object Noise {
    val bitmap: Bitmap by lazy {
        val s = 96
        val r = Random(7)
        val px = IntArray(s * s) {
            val v = r.nextInt(256)
            Color.argb(r.nextInt(10), v, v, v)
        }
        Bitmap.createBitmap(px, s, s, Bitmap.Config.ARGB_8888)
    }
}

/**
 * 毛玻璃底：背后模糊画面 + 着色 + 顶部高光 + 噪点 + 斜面描边（上亮下暗，形成厚度感）。
 * 所在界面没有 [Frost] 时退化为普通半透明玻璃。
 */
class FrostDrawable(
    private val host: View,
    private val radius: Float,
    private val tint: Int = P.glass(if (P.light) 0x8C else 0x66),
    private val highlight: Int = if (P.light) 0x55 else 0x26,
) : Drawable() {
    private val img = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val noise = Paint().apply { shader = BitmapShader(Noise.bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    private val m = Matrix()
    private val rect = RectF()
    private val hl = IntArray(2)
    private val sl = IntArray(2)
    private var shaderFor: Bitmap? = null

    override fun draw(c: Canvas) {
        rect.set(bounds)
        val f = (host.context as? TvActivity)?.frost
        f?.register(host)
        val bmp = f?.bitmap
        if (bmp != null && f.source.width > 0) {
            if (shaderFor !== bmp) {
                img.shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                shaderFor = bmp
            }
            host.getLocationInWindow(hl)
            f.source.getLocationInWindow(sl)
            m.setScale(f.source.width / bmp.width.toFloat(), f.source.height / bmp.height.toFloat())
            m.postTranslate((sl[0] - hl[0]).toFloat(), (sl[1] - hl[1]).toFloat())
            img.shader.setLocalMatrix(m)
            c.drawRoundRect(rect, radius, radius, img)
            fill.shader = null
            fill.color = tint
        } else {
            fill.shader = null
            fill.color = P.glass(if (P.light) 0xE0 else 0xC0)
        }
        c.drawRoundRect(rect, radius, radius, fill)
        // 顶部高光
        fill.shader = LinearGradient(0f, rect.top, 0f, rect.top + rect.height() * 0.55f,
            Art.withAlpha(Color.WHITE, highlight), 0, Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, radius, radius, fill)
        c.drawRoundRect(rect, radius, radius, noise)
        // 左上角的镜面反光（光源在左上）
        val spec = minOf(rect.width(), rect.height() * 2.2f) * 0.55f
        fill.shader = android.graphics.RadialGradient(rect.left + rect.width() * 0.08f, rect.top, spec,
            Art.withAlpha(Color.WHITE, if (P.light) 0x40 else 0x1C), 0, Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, radius, radius, fill)
        // 斜面描边：沿光线方向，左上亮、右下暗
        val sw = host.context.dpf(1f)
        edge.strokeWidth = sw
        edge.shader = LinearGradient(rect.left, rect.top, rect.left + rect.width() * 0.6f, rect.bottom,
            intArrayOf(Art.withAlpha(Color.WHITE, if (P.light) 0xDD else 0x70), Art.withAlpha(Color.WHITE, 0x10), Art.withAlpha(Color.BLACK, 0x34)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        rect.inset(sw / 2, sw / 2)
        c.drawRoundRect(rect, radius, radius, edge)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * 柔和投影：用模糊遮罩画出的阴影位图，比系统阴影在深色背景上明显得多。
 * 这个 View 要比被投影的内容四周各大 blur，底部再多 dy。
 */
class ShadowView(
    ctx: android.content.Context,
    private val radiusDp: Float,
    private val blurDp: Float,
    private val dyDp: Float,
    private val color: Int = Art.withAlpha(Color.BLACK, if (P.light) 0x40 else 0xB0),
) : View(ctx) {
    private var bmp: Bitmap? = null

    /** 阴影不参与决定父布局大小：只在父布局给出确定尺寸时才占位 */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fun size(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(size(widthMeasureSpec), size(heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0 || h <= 0) return
        val blur = context.dpf(blurDp)
        val dy = context.dpf(dyDp)
        val r = context.dpf(radiusDp)
        bmp = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8).also {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = Color.BLACK
                    maskFilter = BlurMaskFilter(blur * 0.8f, BlurMaskFilter.Blur.NORMAL)
                }
                Canvas(it).drawRoundRect(RectF(blur, blur + dy, w - blur, h - blur), r, r, p)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        paint.color = color
        c.drawBitmap(b, 0f, 0f, paint)
    }
}

/** 给内容加投影：返回一个包装层，四周留出阴影的空间 */
fun android.content.Context.withShadow(
    content: View, radiusDp: Float, blurDp: Float = 18f, dyDp: Float = 8f, contentWidth: Int = MATCH
): android.widget.FrameLayout =
    android.widget.FrameLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        addView(ShadowView(context, radiusDp, blurDp, dyDp), android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        val b = dp(blurDp.toInt())
        addView(content, android.widget.FrameLayout.LayoutParams(contentWidth, WRAP).apply {
            setMargins(b, b, b, b + dp(dyDp.toInt()))
        })
    }
