package com.jianzhuomian.enlighten

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.LruCache
import android.view.View
import com.jianzhuomian.core.dp
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 启蒙乐园的配色：明亮、暖，和桌面的深色主题分开（给小朋友看的） */
object K {
    const val BG = 0xFFFFF6E8.toInt()
    const val CARD = Color.WHITE
    const val LINE = 0xFFF0E2CC.toInt()
    const val INK = 0xFF3A2E26.toInt()
    const val SUB = 0xFF8A7A6A.toInt()
    const val FOCUS = 0xFFFF7A45.toInt()
    const val GOOD = 0xFF4CAF6E.toInt()
    const val STAR = 0xFFFFB400.toInt()
    const val LOCK = 0xFFB0A090.toInt()
}

/** 卡片背景：白底圆角，选中时一圈橙色粗边 */
fun Context.kidCard(radiusDp: Int = 28, fill: Int = K.CARD) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat(); setColor(fill); setStroke(dp(6), K.FOCUS)
    })
    addState(intArrayOf(), GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat(); setColor(fill); setStroke(dp(2), K.LINE)
    })
}

/**
 * 插图：assets/img/<名字>.webp（AI 生成后放进去）。
 * 还没有图的先画一张占位卡（彩色底 + 词），上线前换成正式插图。
 */
object Pics {
    /** 按内存算的缓存：最多用应用可用内存的 1/8（不超过 24MB），老电视内存小也不会撑爆 */
    private val cache = object : LruCache<String, Bitmap>(
        minOf(Runtime.getRuntime().maxMemory() / 8, 24L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** 提前在后台解码（下一题要用的图），换题时不卡 */
    fun prefetch(ctx: Context, wanted: List<Pair<String, Int>>) {
        val app = ctx.applicationContext
        io.execute {
            for ((img, size) in wanted) {
                val key = "$img@$size"
                if (cache.get(key) == null) load(app, img, size)?.let { cache.put(key, it) }
            }
        }
    }

    /** 应用里自带的内容插图（识字第 1 级的图，不联网也有）：小游戏用 */
    fun bundledContent(ctx: Context): List<String> = ctx.assets.list("img").orEmpty()
        .filter { it.endsWith(".webp") && !Regex("^(map_|icon_|bg_|storycover_|review_chest)").containsMatchIn(it) }
        .map { it.removeSuffix(".webp") }

    fun has(ctx: Context, img: String) = try {
        ctx.assets.open("img/$img.webp").close(); true
    } catch (_: Exception) {
        ContentStore.file(ctx, "img/$img.webp") != null
    }

    /** 打开插图：先找应用里自带的，再找下载好的 */
    private fun open(ctx: Context, img: String): java.io.InputStream? = try {
        ctx.assets.open("img/$img.webp")
    } catch (_: Exception) {
        ContentStore.file(ctx, "img/$img.webp")?.inputStream()
    }

    fun get(ctx: Context, img: String, word: String, size: Int): Bitmap {
        val key = "$img@$size"
        cache.get(key)?.let { return it }
        // 占位图不缓存：课程内容下载好以后要换成正式插图
        val bmp = load(ctx, img, size) ?: return placeholder(img, word, size)
        cache.put(key, bmp)
        return bmp
    }

    private fun load(ctx: Context, img: String, size: Int): Bitmap? {
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            (open(ctx, img) ?: return null).use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (o.outWidth / (s * 2) >= size) s *= 2
            (open(ctx, img) ?: return null).use {
                // 插图没有透明部分：用 RGB_565，内存只要一半
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.RGB_565 })
            }?.let { Bitmap.createScaledBitmap(it, size, size, true) }
        } catch (_: Exception) {
            null
        }
    }

    private fun placeholder(img: String, word: String, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val color = Courses.COLORS[Math.floorMod(img.hashCode(), Courses.COLORS.size)]
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; alpha = 60 }
        c.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.12f, size * 0.12f, p)
        p.alpha = 255
        p.typeface = Typeface.DEFAULT_BOLD
        p.textAlign = Paint.Align.CENTER
        p.textSize = size / (word.length.coerceAtLeast(2) + 0.6f)
        c.drawText(word, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2, p)
        return b
    }
}

/** 画 count 个同样的形状，自动排成几行 */
class ShapesView(ctx: Context, var shape: Shape, var color: Int, var count: Int, var crossed: Int = 0) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = K.INK; strokeCap = Paint.Cap.ROUND }

    override fun onDraw(canvas: Canvas) {
        if (count <= 0) return
        val w = width.toFloat(); val h = height.toFloat()
        val cols = when {
            count == 1 -> 1
            count <= 3 -> count
            count <= 4 -> 2
            else -> ceil(sqrt(count.toDouble() * w / h)).toInt().coerceIn(2, 5)
        }
        val rows = ceil(count / cols.toDouble()).toInt()
        val cell = min(w / cols, h / rows)
        val r = cell * (if (count == 1) 0.42f else 0.36f)
        val ox = (w - cell * cols) / 2; val oy = (h - cell * rows) / 2
        paint.color = color
        for (i in 0 until count) {
            val row = i / cols
            // 最后一行不满时居中
            val inRow = if (row == rows - 1) count - row * cols else cols
            val rowOx = ox + (cols - inRow) * cell / 2
            val cx = rowOx + (i % cols + 0.5f) * cell
            val cy = oy + (row + 0.5f) * cell
            // 减法：最后 crossed 个画淡一点，再打个叉（拿走了）
            val gone = i >= count - crossed
            paint.alpha = if (gone) 70 else 255
            draw(canvas, shape, cx, cy, r, paint)
            if (gone) {
                cross.strokeWidth = r * 0.22f
                canvas.drawLine(cx - r * 0.8f, cy - r * 0.8f, cx + r * 0.8f, cy + r * 0.8f, cross)
                canvas.drawLine(cx + r * 0.8f, cy - r * 0.8f, cx - r * 0.8f, cy + r * 0.8f, cross)
            }
        }
        paint.alpha = 255
    }

    companion object {
        fun draw(c: Canvas, s: Shape, cx: Float, cy: Float, r: Float, p: Paint) {
            when (s) {
                Shape.CIRCLE -> c.drawCircle(cx, cy, r, p)
                Shape.SQUARE -> c.drawRoundRect(RectF(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f), r * 0.12f, r * 0.12f, p)
                Shape.RECT -> c.drawRoundRect(RectF(cx - r * 1.05f, cy - r * 0.6f, cx + r * 1.05f, cy + r * 0.6f), r * 0.1f, r * 0.1f, p)
                Shape.TRIANGLE -> c.drawPath(Path().apply {
                    moveTo(cx, cy - r); lineTo(cx + r * 0.95f, cy + r * 0.72f); lineTo(cx - r * 0.95f, cy + r * 0.72f); close()
                }, p)
                Shape.STAR -> c.drawPath(Path().apply {
                    for (k in 0 until 10) {
                        val rr = if (k % 2 == 0) r else r * 0.45f
                        val a = Math.PI / 2 + k * Math.PI / 5
                        val x = cx + (rr * cos(a)).toFloat(); val y = cy - (rr * sin(a)).toFloat() + r * 0.08f
                        if (k == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }, p)
            }
        }
    }
}

/** 学习进度：每课得了几颗星（最好成绩） */
object Progress {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("progress", Context.MODE_PRIVATE)
    fun stars(ctx: Context, lesson: String) = sp(ctx).getInt(lesson, 0)
    fun save(ctx: Context, lesson: String, stars: Int) {
        if (stars > stars(ctx, lesson)) sp(ctx).edit().putInt(lesson, stars).apply()
    }

    /** 错得越少星越多。闯关复习更严：全对才三颗星 */
    fun starsFor(mistakes: Int, review: Boolean = false) = if (review) when {
        mistakes == 0 -> 3
        mistakes <= 2 -> 2
        else -> 1
    } else when {
        mistakes <= 1 -> 3
        mistakes <= 3 -> 2
        else -> 1
    }
}

/** 钟表：只画整点（时针指向几，分针指 12） */
class ClockView(ctx: Context, var hour: Int, var minute: Int = 0) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) * 0.45f
        p.style = Paint.Style.FILL; p.color = Color.WHITE
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.07f; p.color = K.FOCUS
        c.drawCircle(cx, cy, r, p)
        // 刻度和数字
        p.style = Paint.Style.FILL; p.color = K.INK; p.textAlign = Paint.Align.CENTER
        p.textSize = r * 0.2f; p.typeface = Typeface.DEFAULT_BOLD
        for (h in 1..12) {
            val a = Math.toRadians(h * 30.0 - 90)
            val tx = cx + (r * 0.78f * cos(a)).toFloat(); val ty = cy + (r * 0.78f * sin(a)).toFloat()
            c.drawText(h.toString(), tx, ty - (p.descent() + p.ascent()) / 2, p)
        }
        fun hand(angleDeg: Double, len: Float, w: Float, color: Int) {
            val a = Math.toRadians(angleDeg - 90)
            p.color = color; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.style = Paint.Style.STROKE
            c.drawLine(cx, cy, cx + (len * cos(a)).toFloat(), cy + (len * sin(a)).toFloat(), p)
        }
        hand(minute * 6.0, r * 0.68f, r * 0.06f, K.SUB)                       // 分针
        hand((hour % 12) * 30.0 + minute * 0.5, r * 0.45f, r * 0.1f, K.INK)   // 时针（半点时走到两个数中间）
        p.style = Paint.Style.FILL; p.color = K.FOCUS
        c.drawCircle(cx, cy, r * 0.07f, p)
    }
}

/**
 * 人民币：按「角」算（1 元 = 10 角）。1 角、5 角、1 元画成硬币，5 元、10 元、20 元画成纸币，上面写面值。
 * 只画示意图（颜色接近真钱），不画真钱的图案。
 */
class MoneyView(ctx: Context, var items: List<Int>) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    companion object {
        fun name(jiao: Int) = if (jiao >= 10) "${jiao / 10} 元" else "$jiao 角"
        private fun coin(jiao: Int) = jiao <= 10
        private fun color(jiao: Int) = when (jiao) {
            1 -> 0xFFC9CED6.toInt(); 5 -> 0xFFE9B949.toInt(); 10 -> 0xFFB8C0CC.toInt()
            50 -> 0xFFA77BC9.toInt(); 100 -> 0xFF5A8FD6.toInt(); else -> 0xFFC98B5A.toInt()
        }
    }

    override fun onDraw(c: Canvas) {
        if (items.isEmpty()) return
        val gap = width * 0.03f
        // 纸币宽、硬币窄：按宽度分配
        val units = items.sumOf { if (coin(it)) 1.0 else 1.8 }.toFloat()
        val unit = minOf((width - gap * (items.size + 1)) / units, height * 0.95f)
        val total = units * unit + gap * (items.size - 1)
        var x = (width - total) / 2
        val cy = height / 2f
        p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
        for (j in items) {
            if (coin(j)) {
                val r = unit * (if (j == 10) 0.48f else 0.4f)
                val cx = x + unit / 2
                p.style = Paint.Style.FILL; p.color = color(j); c.drawCircle(cx, cy, r, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.08f; p.color = 0x55000000; c.drawCircle(cx, cy, r * 0.86f, p)
                p.style = Paint.Style.FILL; p.color = K.INK; p.textSize = r * 0.62f
                c.drawText(name(j).replace(" ", ""), cx, cy - (p.descent() + p.ascent()) / 2, p)
                x += unit + gap
            } else {
                val w = unit * 1.8f; val h = unit * 0.9f
                val rect = RectF(x, cy - h / 2, x + w, cy + h / 2)
                p.style = Paint.Style.FILL; p.color = color(j); c.drawRoundRect(rect, h * 0.08f, h * 0.08f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.04f; p.color = 0x66FFFFFF
                c.drawRoundRect(RectF(rect.left + h * 0.08f, rect.top + h * 0.08f, rect.right - h * 0.08f, rect.bottom - h * 0.08f), h * 0.05f, h * 0.05f, p)
                p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textSize = h * 0.42f
                c.drawText(name(j).replace(" ", ""), rect.centerX(), cy - (p.descent() + p.ascent()) / 2, p)
                x += w + gap
            }
        }
    }

}
