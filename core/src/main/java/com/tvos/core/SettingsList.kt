package com.tvos.core

import android.app.Activity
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
 * 遥控器操作的设置列表：◀ ▶ 调整数值，OK 切换/确认。
 * 每次 [render] 都会整体重建，并把焦点恢复到同一个 key 的行上。
 */
class SettingsList(private val act: Activity, title: String, subtitle: String, private val build: SettingsList.() -> Unit) {

    private val list = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(act.dp(16), act.dp(36), act.dp(16), act.dp(56))
    }
    private val titleText = title
    private val subtitleText = subtitle

    val view: View = FrameLayout(act).apply {
        background = act.bgGradient()
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
        val holder = FrameLayout(act)
        holder.addView(list, FrameLayout.LayoutParams(act.dp(760), WRAP, Gravity.CENTER_HORIZONTAL))
        scroll.addView(holder, FrameLayout.LayoutParams(MATCH, WRAP))
        addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun render(focusKey: String? = (act.currentFocus?.tag as? String)) {
        list.removeAllViews()
        list.addView(act.text(titleText, 32f, bold = true))
        list.addView(act.text(subtitleText, 16f, P.dim).apply { setPadding(0, act.dp(6), 0, act.dp(4)) })
        build()
        val rows = (0 until list.childCount).map { list.getChildAt(it) }
        (rows.firstOrNull { focusKey != null && it.tag == focusKey } ?: rows.firstOrNull { it.isFocusable })
            ?.requestFocus()
    }

    fun header(t: String) {
        list.addView(act.text(t, 18f, P.accent, bold = true), lp(MATCH, WRAP).apply {
            topMargin = act.dp(26); bottomMargin = act.dp(2); leftMargin = act.dp(6)
        })
    }

    fun info(t: String) {
        list.addView(act.text(t, 17f, P.dim).apply {
            isFocusable = true // 让遥控器能滚动到这里
            background = act.focusBg(0, P.glass(), 10)
            setPadding(act.dp(22), act.dp(10), act.dp(22), act.dp(10))
            setLineSpacing(0f, 1.2f)
        }, lp(MATCH, WRAP).apply { topMargin = act.dp(4) })
    }

    private fun row(key: String, label: String, icon: Drawable?, sub: String?): Pair<LinearLayout, TextView> {
        val r = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            tag = key
            background = act.focusBg(P.glass(), P.cardFocus, 12, if (P.light) P.accent else 0)
            setPadding(act.dp(22), act.dp(14), act.dp(22), act.dp(14))
        }
        if (icon != null) {
            r.addView(ImageView(act).apply { setImageDrawable(icon) }, lp(act.dp(36), act.dp(36)).apply { rightMargin = act.dp(16) })
        }
        val texts = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(act.text(label, 20f).apply { maxLines = 2 })
        if (!sub.isNullOrEmpty()) texts.addView(act.text(sub, 14f, P.dim).apply { maxLines = 2 })
        r.addView(texts, lp(0, WRAP, 1f))
        val v = act.text("", 20f, P.accent)
        r.addView(v, lp(WRAP, WRAP).apply { leftMargin = act.dp(16) })
        list.addView(r, lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
        return r to v
    }

    /** 显示值总是重新从 get() 读取，所以 set 里拒绝修改也能正确显示 */
    fun toggle(
        key: String, label: String, get: () -> Boolean, icon: Drawable? = null, sub: String? = null,
        onText: String = "开", offText: String = "关", set: (Boolean) -> Unit
    ) {
        val (r, v) = row(key, label, icon, sub)
        fun show() {
            val on = get()
            v.text = if (on) onText else offText
            v.setTextColor(if (on) P.accent else P.dim)
        }
        show()
        r.setOnClickListener { set(!get()); show() }
    }

    fun <T> choice(
        key: String, label: String, values: List<T>, fmt: (T) -> String,
        get: () -> T, sub: String? = null, set: (T) -> Unit
    ) {
        val (r, v) = row(key, label, null, sub)
        fun show() { v.text = "‹  ${fmt(get())}  ›" }
        fun step(d: Int) {
            val idx = values.indexOf(get()).let { if (it < 0) 0 else it }
            val ni = (idx + d).coerceIn(0, values.size - 1)
            if (ni != idx) set(values[ni])
            show()
        }
        show()
        r.setOnKeyListener { _, code, ev ->
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
            if (ev.action == KeyEvent.ACTION_DOWN) step(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            true
        }
        r.setOnClickListener {
            val idx = values.indexOf(get())
            set(values[if (idx < 0 || idx + 1 >= values.size) 0 else idx + 1]); show()
        }
    }

    fun action(key: String, label: String, value: String = "", icon: Drawable? = null, sub: String? = null, onClick: () -> Unit) {
        val (r, v) = row(key, label, icon, sub)
        v.text = value
        r.setOnClickListener { onClick() }
    }
}
