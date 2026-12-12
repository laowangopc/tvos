package com.jianzhuomian.enlighten

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*
import org.json.JSONObject
import kotlin.math.abs

/**
 * 汉字笔顺：数据来自 hanzi-writer-data（Arphic Public License，许可证在 assets/stroke/ARPHICPL.TXT），
 * 由 tools/build_strokes.py 取识字课用到的字。坐标 1024×1024，y 朝上。
 */
object Strokes {
    class Char(val outlines: List<Path>, val medians: List<List<FloatArray>>)

    @Volatile private var all: JSONObject? = null

    private fun data(ctx: Context): JSONObject = all ?: try {
        JSONObject(ctx.assets.open("stroke/strokes.json").use { it.readBytes().toString(Charsets.UTF_8) })
    } catch (_: Exception) {
        JSONObject()
    }.also { all = it }

    fun has(ctx: Context, c: String) = data(ctx).has(c)

    fun get(ctx: Context, c: String): Char? {
        val o = data(ctx).optJSONObject(c) ?: return null
        val s = o.getJSONArray("s"); val m = o.getJSONArray("m")
        return Char((0 until s.length()).map { svgPath(s.getString(it)) }, (0 until m.length()).map { i ->
            val pts = m.getJSONArray(i)
            (0 until pts.length()).map { j -> val p = pts.getJSONArray(j); floatArrayOf(p.getDouble(0).toFloat(), flipY(p.getDouble(1).toFloat())) }
        })
    }

    private fun flipY(y: Float) = 900f - y

    /** 笔画轮廓是 SVG 路径（只有 M L Q C Z），y 轴翻过来 */
    fun svgPath(d: String): Path {
        val path = Path()
        val t = Regex("[MLQCZ]|-?[0-9.]+").findAll(d).map { it.value }.toList()
        var i = 0
        var cmd = "M"
        fun num() = t[i++].toFloat()
        while (i < t.size) {
            if (t[i][0].isLetter()) cmd = t[i++]
            when (cmd) {
                "M" -> { val x = num(); val y = flipY(num()); path.moveTo(x, y) }
                "L" -> { val x = num(); val y = flipY(num()); path.lineTo(x, y) }
                "Q" -> { val x1 = num(); val y1 = flipY(num()); val x = num(); val y = flipY(num()); path.quadTo(x1, y1, x, y) }
                "C" -> { val x1 = num(); val y1 = flipY(num()); val x2 = num(); val y2 = flipY(num()); val x = num(); val y = flipY(num()); path.cubicTo(x1, y1, x2, y2, x, y) }
                "Z" -> path.close()
            }
        }
        return path
    }

    /** 一笔大概往哪个方向写：返回能接受的方向键（横 → 右；竖 → 下；斜的两个方向都算对） */
    fun keysFor(median: List<FloatArray>): Set<Int> {
        val a = median.first(); val b = median.last()
        val dx = b[0] - a[0]; val dy = b[1] - a[1] // 屏幕坐标：y 朝下
        val h = if (dx >= 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val v = if (dy >= 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        return when {
            abs(dx) > abs(dy) * 1.6f -> setOf(h)
            abs(dy) > abs(dx) * 1.6f -> setOf(v)
            else -> setOf(h, v)
        }
    }

    const val WATCH = "看一看，这个字是怎么写的"
    const val FOLLOW = "跟着写：用方向键按这一笔的方向"
    const val WRITE_DONE = "写好啦，你真棒！"
    fun phrases() = listOf(WATCH, FOLLOW, WRITE_DONE)
}

/** 田字格里写一个字：写好的笔画是黑色，正在写的这一笔是橙色、按中线慢慢画出来，还没写的是浅灰色 */
class StrokeView(ctx: Context, val ch: Strokes.Char) : View(ctx) {
    var done = 0
    /** 正在写的这一笔画到多少（0～1） */
    var progress = 0f
    var highlight = -1
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66E05A4A; style = Paint.Style.STROKE }
    private val gridDash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x44E05A4A; style = Paint.Style.STROKE }
    private val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8DED0.toInt() }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = K.INK }
    private val active = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = K.FOCUS }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FF7A45 }
    private val brush = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 150f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        val ox = (width - s) / 2; val oy = (height - s) / 2
        // 田字格
        grid.strokeWidth = s * 0.006f
        c.drawRect(ox, oy, ox + s, oy + s, grid)
        gridDash.strokeWidth = s * 0.004f; gridDash.pathEffect = DashPathEffect(floatArrayOf(s * 0.02f, s * 0.02f), 0f)
        c.drawLine(ox + s / 2, oy, ox + s / 2, oy + s, gridDash); c.drawLine(ox, oy + s / 2, ox + s, oy + s / 2, gridDash)
        c.drawLine(ox, oy, ox + s, oy + s, gridDash); c.drawLine(ox + s, oy, ox, oy + s, gridDash)
        c.save()
        c.translate(ox, oy); c.scale(s / 1024f, s / 1024f)
        ch.outlines.forEachIndexed { i, p ->
            when {
                i < done -> c.drawPath(p, ink)
                i == done && progress > 0f -> {
                    c.drawPath(p, if (i == highlight) hint else ghost)
                    // 沿中线画到 progress：用粗笔刷的形状裁出这一笔
                    val partial = partialMedian(ch.medians[i], progress)
                    val clip = Path()
                    brush.getFillPath(partial, clip)
                    c.save(); c.clipPath(clip); c.drawPath(p, active); c.restore()
                }
                i == highlight -> c.drawPath(p, hint)
                else -> c.drawPath(p, ghost)
            }
        }
        c.restore()
    }

    private fun partialMedian(pts: List<FloatArray>, t: Float): Path {
        val full = Path().apply { moveTo(pts[0][0], pts[0][1]); for (k in 1 until pts.size) lineTo(pts[k][0], pts[k][1]) }
        val pm = PathMeasure(full, false)
        val out = Path()
        pm.getSegment(0f, pm.length * t, out, true)
        if (pts.size == 1 || pm.length == 0f) out.addCircle(pts[0][0], pts[0][1], 1f, Path.Direction.CW)
        return out
    }

    /** 把第 done 笔画出来，画完回调 */
    fun animateStroke(ms: Long = 650, then: () -> Unit) {
        val a = ValueAnimator.ofFloat(0f, 1f).setDuration(ms)
        a.interpolator = LinearInterpolator()
        a.addUpdateListener { progress = it.animatedValue as Float; invalidate() }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) { done++; progress = 0f; highlight = -1; invalidate(); then() }
        })
        a.start()
    }
}

/**
 * 写一写：先「看一看」一笔一笔演示，再「跟着写」——每一笔按对方向键就写出来（按 OK 是请提示，直接写出来）。
 */
class StrokeActivity : TvActivity() {
    companion object {
        const val EXTRA_CHAR = "char"
        fun intent(ctx: Context, c: String) = Intent(ctx, StrokeActivity::class.java).putExtra(EXTRA_CHAR, c)
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var view: StrokeView
    private lateinit var status: TextView
    private lateinit var c: String
    private var following = false
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        c = intent.getStringExtra(EXTRA_CHAR) ?: ""
        val ch = Strokes.get(this, c) ?: run { finish(); return }
        val root = FrameLayout(this).apply { setBackgroundColor(K.BG) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        view = StrokeView(this, ch).apply { background = kidCard(28); setPadding(dp(16), dp(16), dp(16), dp(16)) }
        row.addView(view, lp(dp(400), dp(400)))
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(48), 0, 0, 0) }
        side.addView(text("写一写", 22f, K.SUB))
        side.addView(text(c, 96f, K.INK, bold = true))
        status = text("", 24f, K.INK, bold = true).apply { setPadding(0, dp(8), 0, dp(20)) }
        side.addView(status)
        side.addView(pill("看一看 ▶") { watch() }, lp(WRAP, WRAP).apply { bottomMargin = dp(14) })
        side.addView(pill("跟着写 ✍") { follow() }, lp(WRAP, WRAP).apply { bottomMargin = dp(14) })
        side.addView(text("跟着写：按这一笔的方向键\n横 →　竖 ↓　撇 ↙　点 ↘\n不会就按 OK 看提示", 18f, K.SUB).apply { setLineSpacing(0f, 1.3f) })
        row.addView(side, lp(dp(360), WRAP))
        root.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        (side.getChildAt(3)).requestFocus()
        watch()
    }

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); Voice.stop(); super.onDestroy() }

    private fun pill(label: String, onClick: () -> Unit) = text(label, 22f, K.INK, bold = true).apply {
        isFocusable = true; background = kidCard(24); setPadding(dp(26), dp(12), dp(26), dp(12))
        scaleOnFocus(1.06f); setOnClickListener { onClick() }
    }

    private fun total() = view.ch.outlines.size

    private fun updateStatus() {
        status.text = if (view.done >= total()) "写好啦！一共 ${total()} 笔" else "第 ${view.done + 1} 笔 / 共 ${total()} 笔"
    }

    /** 从头演示：一笔一笔写出来 */
    private fun watch() {
        following = false; busy = true
        view.done = 0; view.progress = 0f; view.highlight = -1; view.invalidate()
        Voice.say(Strokes.WATCH)
        fun step() {
            updateStatus()
            if (view.done >= total()) { busy = false; return }
            view.animateStroke { handler.postDelayed({ step() }, 250) }
        }
        handler.postDelayed({ step() }, 900)
    }

    /** 跟着写：亮出当前这一笔，等孩子按方向 */
    private fun follow() {
        handler.removeCallbacksAndMessages(null)
        following = true; busy = false
        view.done = 0; view.progress = 0f; view.highlight = 0; view.invalidate()
        updateStatus()
        Voice.say(Strokes.FOLLOW)
        view.requestFocus()
    }

    private fun writeNext() {
        busy = true
        view.animateStroke(500) {
            busy = false
            updateStatus()
            if (view.done >= total()) {
                following = false
                Voice.sayAll(listOf(Strokes.WRITE_DONE))
                Motion.pulse(view)
            } else view.highlight = view.done
            view.invalidate()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (following && event.action == KeyEvent.ACTION_DOWN && !busy) {
            val k = event.keyCode
            if (k in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
                if (k in Strokes.keysFor(view.ch.medians[view.done])) { Voice.say(Phrases.PRAISE.random()); writeNext() }
                else { Motion.shake(view, 6f, 260); Voice.say(Phrases.AGAIN) }
                return true
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) { writeNext(); return true }
        }
        return super.dispatchKeyEvent(event)
    }

    /** 仅供测试 */
    internal fun stepTo(done: Int, following: Boolean) {
        handler.removeCallbacksAndMessages(null)
        this.following = following; busy = false
        view.done = done; view.progress = 0f; view.highlight = if (following) done else -1
        updateStatus(); view.invalidate()
    }
}
