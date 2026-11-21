package com.jianzhuomian.enlighten

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*

/** 地图上一条虚线小路，经过各个点（点的坐标是这个控件里的像素） */
class TrailView(ctx: Context) : View(ctx) {
    var points: List<Pair<Float, Float>> = emptyList()
        set(v) { field = v; invalidate() }
    private val road = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = 0xFFFFFFFF.toInt()
    }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = 0xFFE9B872.toInt()
    }

    override fun onDraw(c: Canvas) {
        if (points.size < 2) return
        val path = Path()
        path.moveTo(points[0].first, points[0].second)
        for (i in 1 until points.size) {
            val (x0, y0) = points[i - 1]; val (x1, y1) = points[i]
            val mx = (x0 + x1) / 2
            path.cubicTo(mx, y0, mx, y1, x1, y1) // 弯弯的小路
        }
        road.strokeWidth = context.dpf(22f); road.alpha = 210
        c.drawPath(path, road)
        dash.strokeWidth = context.dpf(6f)
        dash.pathEffect = DashPathEffect(floatArrayOf(context.dpf(14f), context.dpf(12f)), 0f)
        c.drawPath(path, dash)
    }
}

object MapKit {
    /** 解码大背景图（不缓存，太大）：后台线程调用 */
    fun loadWide(ctx: Context, name: String, maxW: Int): Bitmap? = try {
        val open = { ctx.assets.open("img/$name.webp") }
        val stream = try { open() } catch (_: Exception) { ContentStore.file(ctx, "img/$name.webp")?.inputStream() } ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (o.outWidth / (s * 2) >= maxW) s *= 2
        val again = try { open() } catch (_: Exception) { ContentStore.file(ctx, "img/$name.webp")!!.inputStream() }
        again.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.RGB_565 }) }
    } catch (_: Exception) {
        null
    }

    /** 没有地图图片时的底色：柔和的渐变 */
    fun placeholderBg(color: Int) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFFE7F4FB.toInt(), 0xFFF3F9E8.toInt(), (color and 0x00FFFFFF) or 0x33000000))

    /**
     * 地图上的一个地点 / 关卡：圆形插图 + 名字 + 下面一行小字（星星或进度）。
     * img 为空时圆里写 badge（比如数学课的关卡编号）
     */
    fun stop(ctx: Context, img: String?, badge: String, name: String, note: String, color: Int, sizeDp: Int, locked: Boolean): LinearLayout {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            clipChildren = false
        }
        val size = ctx.dp(sizeDp)
        val circle = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(K.CARD); setStroke(ctx.dp(5), color) }
            setPadding(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
        }
        if (img != null) {
            val iv = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(circle(Pics.get(ctx, img, name, size)))
                if (locked) alpha = 0.45f
            }
            circle.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        } else {
            circle.addView(ctx.text(badge, sizeDp * 0.32f, if (locked) K.LOCK else color, bold = true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH, MATCH))
        }
        if (locked) circle.addView(ctx.text("🔒", sizeDp * 0.2f, K.INK).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(MATCH, MATCH))
        col.addView(circle, lp(size, size))
        val label = ctx.text(name, 17f, K.INK, bold = true).apply {
            gravity = Gravity.CENTER; maxLines = 1
            background = ctx.round(0xEEFFFFFF.toInt(), 14); setPadding(ctx.dp(12), ctx.dp(3), ctx.dp(12), ctx.dp(3))
        }
        col.addView(label, lp(WRAP, WRAP).apply { topMargin = ctx.dp(6) })
        // 星星、进度放在白色小标签上：地图背景花花绿绿，直接写字看不清
        if (note.isNotEmpty()) col.addView(ctx.text(note, 15f, if (locked) K.SUB else 0xFFE08A00.toInt(), bold = true).apply {
            gravity = Gravity.CENTER
            background = ctx.round(0xE6FFFFFF.toInt(), 12)
            setPadding(ctx.dp(10), ctx.dp(1), ctx.dp(10), ctx.dp(2))
        }, lp(WRAP, WRAP).apply { topMargin = ctx.dp(4) })
        // 选中时放大，并给圆圈加一圈橙色
        col.setOnFocusChangeListener { v, has ->
            v.animate().scaleX(if (has) 1.15f else 1f).scaleY(if (has) 1.15f else 1f).setDuration(160).start()
            (circle.background as GradientDrawable).setStroke(ctx.dp(if (has) 8 else 5), if (has) K.FOCUS else color)
            label.setTextColor(if (has) K.FOCUS else K.INK)
        }
        return col
    }

    fun stars(n: Int) = "★".repeat(n) + "☆".repeat(3 - n)

    /** 把方图裁成圆的（直接画出来，不依赖各电视对圆形裁剪的支持） */
    fun circle(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.BitmapShader(src, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
        }
        Canvas(out).drawCircle(size / 2f, size / 2f, size / 2f, p)
        return out
    }
}
