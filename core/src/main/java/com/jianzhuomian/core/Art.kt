package com.jianzhuomian.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.max

/** 视觉素材的生成与处理：主色提取、自动横幅、渐隐大图、氛围模糊。全部在本地完成，结果带缓存。 */
object Art {

    // 后台线程预先生成、界面线程读取：用加锁的表
    private val colors: MutableMap<String, Int> = java.util.Collections.synchronizedMap(HashMap())
    private val banners: MutableMap<String, Bitmap> = java.util.Collections.synchronizedMap(HashMap())

    fun clearCache() {
        colors.clear(); banners.clear()
    }

    fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    fun darken(c: Int, f: Float) = Color.rgb(
        (Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt()
    )

    fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )

    fun draw(d: Drawable, w: Int, h: Int, crop: Boolean = true): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val iw = d.intrinsicWidth
        val ih = d.intrinsicHeight
        if (crop && iw > 0 && ih > 0) {
            val s = max(w.toFloat() / iw, h.toFloat() / ih)
            val dw = (iw * s).toInt()
            val dh = (ih * s).toInt()
            d.setBounds((w - dw) / 2, (h - dh) / 2, (w - dw) / 2 + dw, (h - dh) / 2 + dh)
        } else d.setBounds(0, 0, w, h)
        d.draw(c)
        return bmp
    }

    /** 提取图标/横幅的主色：按饱和度加权平均，太灰太暗时用 fallback */
    fun dominant(key: String, d: Drawable?, fallback: Int): Int = colors.getOrPut(key) {
        if (d == null) return@getOrPut fallback
        val bmp = try {
            draw(d, 24, 24, crop = false)
        } catch (_: Throwable) {
            return@getOrPut fallback
        }
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var wsum = 0.0
        val hsv = FloatArray(3)
        for (y in 0 until 24) for (x in 0 until 24) {
            val p = bmp.getPixel(x, y)
            if (Color.alpha(p) < 128) continue
            Color.colorToHSV(p, hsv)
            val w = (hsv[1] * hsv[2]).toDouble().let { it * it } + 0.002
            r += Color.red(p) * w; g += Color.green(p) * w; b += Color.blue(p) * w; wsum += w
        }
        if (wsum < 0.05) return@getOrPut fallback
        val c = Color.rgb((r / wsum).toInt(), (g / wsum).toInt(), (b / wsum).toInt())
        Color.colorToHSV(c, hsv)
        if (hsv[1] < 0.12f) return@getOrPut fallback
        // 统一亮度和饱和度，避免荧光色或脏色
        hsv[1] = hsv[1].coerceIn(0.35f, 0.75f)
        hsv[2] = hsv[2].coerceIn(0.55f, 0.85f)
        Color.HSVToColor(hsv)
    }

    /** 横幅能不能直接铺满做成大图（标志型横幅和只有图标的应用不适合放大成整块背景） */
    fun fullBleed(banner: Drawable?): Boolean = banner != null && try {
        !logoLike(banner, draw(banner, 64, 36))
    } catch (_: Throwable) {
        false
    }

    /** 应用的横幅：有电视横幅就用它；只有图标的应用自动生成"主色渐变 + 图标"的横幅 */
    fun banner(key: String, banner: Drawable?, icon: Drawable?, color: Int, w: Int, h: Int, radius: Float = 0f): Bitmap =
        banners.getOrPut("$key@$w@$radius") { rounded(rawBanner(banner, icon, color, w, h), radius) }

    /** 把圆角直接画进图片里（不依赖硬件加速的轮廓裁剪，任何电视上都是圆角） */
    fun rounded(src: Bitmap, r: Float): Bitmap {
        if (r <= 0f) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = android.graphics.BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        Canvas(out).drawRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), r, r, p)
        return out
    }

    /** 横幅是不是"标志"型：比例和 16:9 差很多，或者四角透明（只有文字/标志，没有底图） */
    private fun logoLike(d: Drawable, full: Bitmap?): Boolean {
        val iw = d.intrinsicWidth
        val ih = d.intrinsicHeight
        // 没有固定尺寸的（矢量、渐变）可以任意缩放铺满，只看四角是否透明
        if (iw > 0 && ih > 0) {
            val r = iw.toFloat() / ih
            if (r < 1.45f || r > 2.2f) return true
        }
        val b = full ?: return false
        val pts = listOf(2 to 2, b.width - 3 to 2, 2 to b.height - 3, b.width - 3 to b.height - 3)
        return pts.count { (x, y) -> Color.alpha(b.getPixel(x, y)) < 200 } >= 2
    }

    /**
     * 所有应用卡片用同一种样式（不管应用有没有电视横幅）：
     *   底：把应用图标放大、模糊成整块颜色，铺满卡片；
     *   前：应用图标，统一大小、统一圆角居中。图标本身不是方块（四角透明）的，垫一块浅色底板。
     * 以前有横幅的应用铺满横幅、没有的只画个小图标，一排卡片看起来参差不齐。
     */
    private fun rawBanner(banner: Drawable?, icon: Drawable?, color: Int, w: Int, h: Int): Bitmap {
        val art = icon ?: banner
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        // 底：图标颜色的柔和铺底
        val back = try {
            art?.let { blur(blur(draw(it, 8, 6))) }
        } catch (_: Throwable) {
            null
        }
        if (back != null) c.drawBitmap(back, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), p)
        else c.drawBitmap(background(color, w, h), 0f, 0f, p)
        // 压暗一点、上亮下暗，让前面的图标更突出
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), withAlpha(Color.BLACK, 0x30), withAlpha(Color.BLACK, 0x78), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        if (art == null) return bmp
        // 前：统一大小、统一圆角的图标
        val size = (h * 0.5f).toInt()
        val r = size * 0.22f
        val left = (w - size) / 2f
        val top = (h - size) / 2f
        try {
            val raw = fit(art, size, size)
            val square = cornersOpaque(raw)
            val dst = RectF(left, top, left + size, top + size)
            if (square) {
                p.shader = android.graphics.BitmapShader(raw, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(android.graphics.Matrix().apply { setTranslate(left, top) })
                }
                c.drawRoundRect(dst, r, r, p)
                p.shader = null
            } else {
                // 不是方块的图标：浅色圆角底板 + 图标缩小放在中间
                p.color = withAlpha(Color.WHITE, 0xF0)
                c.drawRoundRect(dst, r, r, p)
                val inner = (size * 0.72f).toInt()
                val small = fit(art, inner, inner)
                c.drawBitmap(small, left + (size - inner) / 2f, top + (size - inner) / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
            }
        } catch (_: Throwable) {
        }
        return bmp
    }

    /** 按原比例完整放进 w×h（不拉伸、不裁切） */
    private fun fit(d: Drawable, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val iw = d.intrinsicWidth.takeIf { it > 0 } ?: w
        val ih = d.intrinsicHeight.takeIf { it > 0 } ?: h
        val k = minOf(w.toFloat() / iw, h.toFloat() / ih)
        val dw = (iw * k).toInt()
        val dh = (ih * k).toInt()
        d.setBounds((w - dw) / 2, (h - dh) / 2, (w - dw) / 2 + dw, (h - dh) / 2 + dh)
        d.draw(Canvas(bmp))
        return bmp
    }

    /** 没有图标时的底：应用主色的柔和渐变（压暗、降饱和，在电视上不刺眼） */
    private fun background(color: Int, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val base = mix(color, Color.rgb(40, 42, 48), 0.35f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), darken(base, 0.62f), darken(base, 0.38f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        return bmp
    }

    /** 图标是不是一整块方形（四个角附近都不透明） */
    private fun cornersOpaque(b: Bitmap): Boolean {
        val m = (b.width * 0.12f).toInt().coerceAtLeast(1)
        val pts = listOf(m to m, b.width - 1 - m to m, m to b.height - 1 - m, b.width - 1 - m to b.height - 1 - m)
        return pts.all { (x, y) -> Color.alpha(b.getPixel(x, y)) > 200 }
    }

    /** 首页右上角的大图：左侧和底部渐隐到透明，叠在任何背景上都自然 */
    fun heroArt(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val s = max(w.toFloat() / src.width, h.toFloat() / src.height)
        val dw = src.width * s
        val dh = src.height * s
        c.drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        val m = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        m.shader = LinearGradient(0f, 0f, w * 0.55f, 0f, 0, Color.BLACK, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), m)
        m.shader = LinearGradient(0f, h * 0.35f, 0f, h.toFloat(), Color.BLACK, 0, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), m)
        return out
    }

    /** 整屏氛围色：把横幅缩成极小的图再模糊，放大后就是柔和的色块 */
    fun ambient(src: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(src, 24, 14, true)
        return blur(blur(small))
    }

    private fun blur(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var bl = 0; var n = 0
            for (dy in -2..2) for (dx in -2..2) {
                val xx = x + dx
                val yy = y + dy
                if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue
                val p = px[yy * w + xx]
                r += Color.red(p); g += Color.green(p); bl += Color.blue(p); n++
            }
            out[y * w + x] = Color.rgb(r / n, g / n, bl / n)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
}

/** 程序绘制的"极光"背景：主题底色上叠几团柔和的光晕，不需要任何图片资源。 */
class AuroraDrawable(private val p: Palette, private val intensity: Float = 1f) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        paint.shader = LinearGradient(0f, 0f, w, h, p.bg1, p.bg2, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        val strong = ((if (p.light) 0x55 else 0x3A) * intensity).toInt()
        blob(c, w * 0.12f, h * 0.05f, w * 0.55f, p.accent, strong)
        blob(c, w * 0.95f, h * 0.95f, w * 0.65f, p.cardFocus, ((if (p.light) 0x99 else 0xB0) * intensity).toInt())
        blob(c, w * 0.78f, h * 0.10f, w * 0.30f, p.accent, strong / 2)
    }

    private fun blob(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Int) {
        paint.shader = RadialGradient(x, y, r, Art.withAlpha(color, alpha), Art.withAlpha(color, 0), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
