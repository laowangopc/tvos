package com.jianzhuomian.core

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * tvOS 风格的设置页：左侧大标题，右侧按分组排列的卡片列表。
 * 遥控器 ◀ ▶ 调整数值，OK 切换/确认。每次 [render] 整体重建，并把焦点恢复到同一个 key 的行上。
 */
class SettingsList(
    private val act: Activity,
    private val title: String,
    private val subtitle: String,
    /** 左栏标题下方的插画（drawable 资源），0 表示不放 */
    private val hero: Int = 0,
    private val build: SettingsList.() -> Unit
) {
    private val list = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, act.dp(56), act.dp(8), act.dp(80))
    }
    private companion object {
        const val CARD_RADIUS = 22
        const val CARD_PAD = 6
    }

    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; clipChildren = false }
    private var card: LinearLayout? = null
    private var firstRender = true

    val view: View = FrameLayout(act).apply {
        // 流光背景，同时作为毛玻璃的取样源
        val backdrop: View = (act as? TvActivity)?.flowBackdrop() ?: View(act).apply { background = AuroraDrawable(P, 1.1f) }
        addView(backdrop, FrameLayout.LayoutParams(MATCH, MATCH))
        val cols = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(act.dp(64), 0, act.dp(56), 0)
        }
        val left = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, act.dp(64), act.dp(40), 0)
        }
        left.addView(act.text(title, 40f).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) })
        left.addView(act.text(subtitle, 15f, P.dim).apply { setPadding(0, act.dp(12), 0, 0); setLineSpacing(0f, 1.3f) })
        if (hero != 0) left.addView(ImageView(act).apply {
            setImageResource(hero)
            scaleType = ImageView.ScaleType.FIT_START
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(act.dp(210), act.dp(210)).apply { topMargin = act.dp(28) })
        cols.addView(left, lp(act.dp(300), MATCH))
        list.clipChildren = false
        scroll.addView(list, FrameLayout.LayoutParams(MATCH, WRAP))
        cols.addView(scroll, lp(0, MATCH, 1f))
        addView(cols, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun render(focusKey: String? = (act.currentFocus?.tag as? String)) {
        list.removeAllViews()
        card = null
        build()
        val rows = ArrayList<View>()
        fun walk(v: View) {
            if (v.isFocusable && v.tag is String) rows += v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(list)
        (rows.firstOrNull { focusKey != null && it.tag == focusKey } ?: rows.firstOrNull())?.requestFocus()
        if (firstRender) {
            firstRender = false
            for (i in 0 until minOf(list.childCount, 6)) Motion.enter(list.getChildAt(i), i * 50L, 20f)
        }
    }

    private fun currentCard(): LinearLayout = card ?: newCard()

    private fun newCard(): LinearLayout {
        val c = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(CARD_PAD), act.dp(CARD_PAD), act.dp(CARD_PAD), act.dp(CARD_PAD))
            clipChildren = false
            clipToPadding = false
        }
        c.background = c.frostBg(CARD_RADIUS)
        // 毛玻璃卡片 + 柔和投影；用负边距抵消阴影留白，保持对齐
        val blur = 16
        val wrap = act.withShadow(c, CARD_RADIUS.toFloat(), blur.toFloat(), 8f)
        list.addView(wrap, lp(MATCH, WRAP).apply {
            leftMargin = -act.dp(blur); rightMargin = -act.dp(blur); topMargin = -act.dp(blur); bottomMargin = -act.dp(blur)
        })
        card = c
        return c
    }

    fun header(t: String) {
        list.addView(act.text(t, 14f, P.dim, bold = true).apply {
            letterSpacing = 0.08f
        }, lp(MATCH, WRAP).apply {
            topMargin = act.dp(if (list.childCount == 0) 0 else 28); bottomMargin = act.dp(10); leftMargin = act.dp(16)
        })
        newCard()
    }

    /**
     * 一段说明文字。同一张卡片里连续的几段说明合成一段（段落之间留半行空），
     * 不再一条一条分开，看起来像一个列表。
     */
    fun info(t: String) {
        val c = currentCard()
        val last = if (c.childCount > 0) c.getChildAt(c.childCount - 1) else null
        if (last is TextView && (last.tag as? String)?.startsWith("info:") == true) {
            val sb = android.text.SpannableStringBuilder(last.text)
            sb.append("\n")
            val gap = sb.length
            sb.append("\n")
            sb.setSpan(android.text.style.RelativeSizeSpan(0.45f), gap, gap + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append(t)
            last.text = sb
            return
        }
        c.addView(act.text(t, 15f, P.dim).apply {
            tag = "info:${t.hashCode()}"
            isFocusable = true // 让遥控器能滚动到这里
            // 说明文字不是可操作的行：选中时不加底色（否则一段说明看起来被切成了几块），只把字提亮
            setOnFocusChangeListener { v, has -> (v as android.widget.TextView).setTextColor(if (has) P.text else P.dim) }
            setPadding(act.dp(18), act.dp(12), act.dp(18), act.dp(12))
            setLineSpacing(0f, 1.3f)
        }, lp(MATCH, WRAP))
    }

    /** 卡片里放一个自定义内容（比如二维码），居中显示 */
    fun custom(v: View, width: Int = WRAP, height: Int = WRAP) {
        currentCard().addView(FrameLayout(act).apply {
            setPadding(act.dp(18), act.dp(14), act.dp(18), act.dp(14))
            addView(v, FrameLayout.LayoutParams(width, height, android.view.Gravity.CENTER))
        }, lp(MATCH, WRAP))
    }

    private class Row(val root: LinearLayout, val right: LinearLayout)

    private fun row(key: String, label: String, icon: Drawable?, sub: String?): Row {
        val c = currentCard()
        if (c.childCount > 0) c.addView(View(act).apply { setBackgroundColor(Art.withAlpha(P.text, 0x12)) },
            lp(MATCH, 1).apply { leftMargin = act.dp(18); rightMargin = act.dp(18) })
        val r = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            tag = key
            minimumHeight = act.dp(58)
            // 行的圆角 = 卡片圆角 − 卡片内边距：两条弧线同心，贴着卡片角的行不会和卡片的弧"打架"
            background = act.rowFocusBg(CARD_RADIUS - CARD_PAD)
            setPadding(act.dp(18), act.dp(10), act.dp(18), act.dp(10))
            // 整行不放大：行在卡片里，放大会顶出卡片边缘，文字也会发虚。靠底色和抬起的阴影表示焦点
            scaleOnFocus(1f)
        }
        if (icon != null) {
            r.addView(ImageView(act).apply { setImageDrawable(icon) }, lp(act.dp(36), act.dp(36)).apply { rightMargin = act.dp(16) })
        }
        val texts = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(act.text(label, 19f).apply { maxLines = 2 })
        if (!sub.isNullOrEmpty()) texts.addView(act.text(sub, 13f, P.dim).apply { maxLines = 2; setPadding(0, act.dp(2), 0, 0) })
        r.addView(texts, lp(0, WRAP, 1f))
        val right = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r.addView(right, lp(WRAP, WRAP).apply { leftMargin = act.dp(16) })
        c.addView(r, lp(MATCH, WRAP))
        return Row(r, right)
    }

    private fun valueText(s: String, color: Int = P.dim): TextView = act.text(s, 17f, color)

    private fun chevron() = act.icon(R.drawable.tv_ic_chevron, 18, android.content.res.ColorStateList.valueOf(P.dim)).apply {
        alpha = 0.7f
        (layoutParams as LinearLayout.LayoutParams).leftMargin = act.dp(8)
    }

    /** 显示值总是重新从 get() 读取，所以 set 里拒绝修改也能正确显示 */
    fun toggle(
        key: String, label: String, get: () -> Boolean, icon: Drawable? = null, sub: String? = null,
        onText: String = "开", offText: String = "关", set: (Boolean) -> Unit
    ) {
        val r = row(key, label, icon, sub)
        val caption = if (onText != "开" || offText != "关") valueText("").also {
            r.right.addView(it, lp(WRAP, WRAP).apply { rightMargin = act.dp(14) })
        } else null
        val sw = SwitchView(act)
        r.right.addView(sw, lp(act.dp(46), act.dp(26)))
        fun show() {
            val on = get()
            sw.on = on
            caption?.text = if (on) onText else offText
            caption?.setTextColor(if (on) P.accent else P.dim)
        }
        sw.set(get())
        show()
        r.root.setOnClickListener { set(!get()); show() }
    }

    /** 选项到头了：数值左右晃一下 */
    private fun atEnd(v: View) = Motion.shake(v, 5f, 260)

    fun <T> choice(
        key: String, label: String, values: List<T>, fmt: (T) -> String,
        get: () -> T, sub: String? = null, set: (T) -> Unit
    ) {
        val r = row(key, label, null, sub)
        val left = valueText("‹", P.dim).apply { alpha = 0.6f }
        val v = valueText("", P.accent).apply { setPadding(act.dp(12), 0, act.dp(12), 0) }
        val right = valueText("›", P.dim).apply { alpha = 0.6f }
        r.right.addView(left); r.right.addView(v); r.right.addView(right)
        fun show() { v.text = fmt(get()) }
        fun step(d: Int) {
            val idx = values.indexOf(get()).let { if (it < 0) 0 else it }
            val ni = (idx + d).coerceIn(0, values.size - 1)
            if (ni == idx) atEnd(v)
            if (ni != idx) {
                set(values[ni])
                Motion.swap(v)
                // 箭头朝调整的方向点一下，告诉用户"收到了"
                val arrow = if (d < 0) left else right
                arrow.animate().cancel()
                arrow.translationX = act.dpf(4f * d)
                arrow.alpha = 1f
                arrow.animate().translationX(0f).alpha(0.6f).setDuration(220).setInterpolator(Motion.ease).start()
            }
            show()
        }
        show()
        r.root.setOnKeyListener { _, code, ev ->
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
            if (ev.action == KeyEvent.ACTION_DOWN) step(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            true
        }
        r.root.setOnClickListener {
            val idx = values.indexOf(get())
            set(values[if (idx < 0 || idx + 1 >= values.size) 0 else idx + 1]); show()
            Motion.swap(v)
        }
    }

    /**
     * 一行可以点的项。value 以「▶」结尾表示点了会打开新页面或弹窗：显示右箭头（「▶」本身不显示）。
     * 其他的（直接执行的操作、只是展示状态的行）不显示箭头，免得让人以为还能点进去。
     */
    fun action(key: String, label: String, value: String = "", icon: Drawable? = null, sub: String? = null, onClick: () -> Unit) {
        val r = row(key, label, icon, sub)
        val opens = value.endsWith("▶")
        val clean = value.removeSuffix("▶").trim()
        if (clean.isNotEmpty()) r.right.addView(valueText(clean, if (opens) P.accent else P.dim))
        if (opens) r.right.addView(chevron())
        r.root.setOnClickListener { onClick() }
    }
}
