package com.jianzhuomian.quiz

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jianzhuomian.core.*

/**
 * 家人留言：一条一条地看（照片 + 文字），打开时读出来。
 * 新留言到了自动弹出；在「每日一练」首页也能翻看最近的留言。
 */
class MessageActivity : TvActivity() {
    companion object {
        /** 翻看全部最近留言（从最新的开始）；不带时只看没看过的 */
        const val EXTRA_ALL = "all"
        @Volatile var visible = false

        fun intent(ctx: Context, all: Boolean = false) = Intent(ctx, MessageActivity::class.java)
            .putExtra(EXTRA_ALL, all).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** 文字越长字越小 */
        fun textSize(text: String): Float = when {
            text.length <= 16 -> 46f
            text.length <= 48 -> 36f
            text.length <= 100 -> 30f
            else -> 25f
        }
    }

    private var items: List<Messages.Msg> = emptyList()
    private var index = 0
    private lateinit var head: TextView
    private lateinit var body: LinearLayout
    private lateinit var prev: TextView
    private lateinit var next: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Messages.init(this)
        items = if (intent.getBooleanExtra(EXTRA_ALL, false)) Messages.all() else Messages.unseen()
        if (items.isEmpty()) { finish(); return }
        val root = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFFF4E3.toInt(), 0xFFFFE1E6.toInt()))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(64), dp(40), dp(64), dp(36))
        }
        head = text("", 26f, 0xFFB0485F.toInt()).apply { gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD }
        col.addView(head, lp(MATCH, WRAP))
        body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        col.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        prev = tvButton("上一条", 22f) { show(index - 1) }.apply { setPadding(dp(36), dp(12), dp(36), dp(12)) }
        btns.addView(prev, lp(WRAP, WRAP).apply { rightMargin = dp(24) })
        next = tvButton("知道了", 22f) { if (index < items.size - 1) show(index + 1) else finish() }
            .apply { setPadding(dp(44), dp(12), dp(44), dp(12)) }
        btns.addView(next, lp(WRAP, WRAP))
        col.addView(btns, lp(MATCH, WRAP))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        show(0)
    }

    private fun show(i: Int) {
        if (i !in items.indices) return
        index = i
        val m = items[i]
        Messages.markSeen(m.id)
        head.text = "💌 ${m.title} · ${Messages.ago(m.at)}" + if (items.size > 1) "  （${i + 1}/${items.size}）" else ""
        body.removeAllViews()
        val photo = Messages.photo(m)?.let { f ->
            // 按电视大小缩小解码，手机照片再大也不会占太多内存
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var s = 1
            while (o.outWidth / (s * 2) >= 1000 || o.outHeight / (s * 2) >= 1000) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        }
        if (photo != null) {
            val iv = ImageView(this).apply {
                setImageBitmap(photo); scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dpf(18f))
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            body.addView(iv, LinearLayout.LayoutParams(0, MATCH, if (m.text.isBlank()) 1f else 1.25f).apply {
                topMargin = dp(20); bottomMargin = dp(20)
            })
        }
        if (m.text.isNotBlank()) {
            val t = text(m.text, textSize(m.text) * (if (photo != null) 0.85f else 1f), 0xFF3B2A30.toInt()).apply {
                gravity = if (photo != null) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.CENTER
                setLineSpacing(0f, 1.25f)
            }
            body.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (photo != null) leftMargin = dp(40) })
        }
        prev.visibility = if (i > 0) View.VISIBLE else View.GONE
        next.text = if (i < items.size - 1) "下一条" else "知道了"
        next.requestFocus()
        Speech.speak(if (m.text.isBlank()) "${m.from.ifBlank { "家人" }}给你发了一张照片" else m.spoken)
    }

    override fun onResume() { super.onResume(); visible = true }

    override fun onPause() { visible = false; super.onPause() }

    override fun onDestroy() { Speech.stop(); super.onDestroy() }
}
