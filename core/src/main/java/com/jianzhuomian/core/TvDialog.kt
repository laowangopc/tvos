package com.jianzhuomian.core

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 统一风格的弹窗：整屏是当前画面的模糊版本，中间是一张带投影的玻璃卡片。
 * 代替系统 AlertDialog（各厂商样式不一，而且很"平"）。
 */
open class TvDialog(protected val act: Activity) : Dialog(act, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {

    protected val card: LinearLayout
    private val shell: View
    private val dim: View

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = FrameLayout(act)
        // 背后：当前界面的模糊快照 + 压暗（出现时一起淡入，不会"啪"地一下盖上去）
        val back = FrameLayout(act)
        Blur.snapshot(act.window.decorView, 8, 6)?.let {
            back.addView(View(act).apply { background = BitmapDrawable(act.resources, it).apply { isFilterBitmap = true } },
                FrameLayout.LayoutParams(MATCH, MATCH))
        }
        back.addView(View(act).apply { setBackgroundColor(Art.withAlpha(Color.BLACK, if (P.light) 0x40 else 0x8C)) },
            FrameLayout.LayoutParams(MATCH, MATCH))
        dim = back
        root.addView(back, FrameLayout.LayoutParams(MATCH, MATCH))
        card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(32), act.dp(24), act.dp(32), act.dp(24))
            // 聚焦的按钮会放大：不能被卡片内边距裁掉
            clipToPadding = false
            clipChildren = false
            // 不透明的卡片：半透明叠在模糊背景上，经电视调色后颜色会变得很怪
            background = act.round(P.card, 26, Art.withAlpha(Color.WHITE, if (P.light) 0x30 else 0x1A), 1)
            minimumWidth = act.dp(420)
        }
        shell = act.withShadow(card, 26f, 20f, 10f, contentWidth = WRAP)
        root.addView(shell, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        setContentView(root)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    override fun show() {
        super.show()
        shell.scaleX = 0.95f; shell.scaleY = 0.95f; shell.alpha = 0f
        shell.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).setInterpolator(Motion.settle).start()
        dim.alpha = 0f
        dim.animate().alpha(1f).setDuration(200).start()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        Motion.beforeKey(window, event)
        val handled = super.dispatchKeyEvent(event)
        Motion.afterKey(window, event, handled)
        return handled
    }

    protected fun title(t: String) = card.addView(act.text(t, 24f).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }, lp(WRAP, WRAP))

    protected fun message(t: String) = card.addView(act.text(t, 17f, P.dim).apply {
        setLineSpacing(0f, 1.35f)
        maxWidth = act.dp(560)
        setPadding(0, act.dp(12), 0, 0)
    }, lp(WRAP, WRAP))

    protected fun buttons(vararg b: Pair<String, () -> Unit>, focus: Int = b.size - 1) {
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; clipChildren = false; clipToPadding = false }
        b.forEachIndexed { i, (label, fn) ->
            val v = act.tvButton(label, 18f) { dismiss(); fn() }.apply { minWidth = act.dp(112); setPadding(act.dp(24), act.dp(10), act.dp(24), act.dp(10)) }
            row.addView(v, lp(WRAP, WRAP).apply { if (i > 0) leftMargin = act.dp(14) })
            if (i == focus) v.post { v.requestFocus() }
        }
        card.addView(row, lp(MATCH, WRAP).apply { topMargin = act.dp(26) })
    }

    /** 菜单项：整行可聚焦 */
    protected fun menuRow(label: String, onClick: () -> Unit): TextView = act.text(label, 19f).apply {
        isFocusable = true
        isClickable = true
        gravity = Gravity.CENTER_VERTICAL
        minHeight = act.dp(54)
        setPadding(act.dp(20), 0, act.dp(20), 0)
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), act.accentFill(14))
            addState(intArrayOf(), android.graphics.drawable.ColorDrawable(0))
        }
        setTextColor(P.text)
        setOnClickListener { dismiss(); onClick() }
        scaleOnFocus(1f) { has -> setTextColor(if (has) P.onFocus else P.text) }
    }

    companion object {
        fun choose(act: Activity, t: String, items: List<String>, onPick: (Int) -> Unit) = object : TvDialog(act) {
            init {
                title(t)
                // 左右留白：焦点行放大时不会被裁掉
                val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, act.dp(14), 0, act.dp(8)) }
                items.forEachIndexed { i, s -> list.addView(menuRow(s) { onPick(i) }, lp(MATCH, WRAP).apply { topMargin = act.dp(4) }) }
                val sv = ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(list) }
                val maxH = (act.resources.displayMetrics.heightPixels * 0.62f).toInt()
                // 卡片本身不裁剪（按钮放大要露出来），所以列表外面套一层会裁剪的框，长菜单才不会画到卡片外面
                val box = object : FrameLayout(act) {
                    override fun onMeasure(w: Int, h: Int) =
                        super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
                }
                box.addView(sv, FrameLayout.LayoutParams(MATCH, WRAP))
                card.addView(box, lp(act.dp(440), WRAP))
                list.getChildAt(0)?.post { list.getChildAt(0)?.requestFocus() }
            }
        }.show()

        fun confirm(act: Activity, t: String, msg: String, ok: String, onOk: () -> Unit) = object : TvDialog(act) {
            init {
                title(t); message(msg)
                buttons("取消" to {}, ok to onOk)
            }
        }.show()

        fun info(act: Activity, t: String, msg: String) = object : TvDialog(act) {
            init {
                title(t); message(msg)
                buttons("知道了" to {})
            }
        }.show()

        /** 长文本阅读（协议、政策）：上下键滚动 */
        fun longText(act: Activity, t: String, text: String) = object : TvDialog(act) {
            init {
                title(t)
                val tv = act.text(text, 16f, P.dim).apply { setLineSpacing(0f, 1.4f) }
                val sv = ScrollView(act).apply {
                    isVerticalScrollBarEnabled = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                    addView(tv)
                }
                // 高度按屏幕留足余量（有的电视系统字号调大了，标题和按钮会更高）；超出的部分裁掉，不画到卡片外面
                val box = FrameLayout(act).apply { clipChildren = true }
                box.addView(sv, FrameLayout.LayoutParams(MATCH, MATCH))
                card.addView(box, lp(act.dp(620), (act.resources.displayMetrics.heightPixels * 0.44f).toInt()).apply { topMargin = act.dp(14) })
                buttons("关闭" to {})
                sv.post { sv.requestFocus() }
            }
        }.show()

        fun input(act: Activity, t: String, initial: String, hint: String, onOk: (String) -> Unit) = object : TvDialog(act) {
            init {
                title(t)
                val et = EditText(act).apply {
                    setText(initial)
                    setSelection(initial.length)
                    this.hint = hint
                    setHintTextColor(P.dim)
                    setTextColor(P.text)
                    textSize = 20f
                    inputType = InputType.TYPE_CLASS_TEXT
                    isSingleLine = true
                    background = act.focusBg(Art.withAlpha(P.text, 0x14), Art.withAlpha(P.text, 0x22), 14, P.accent)
                    setPadding(act.dp(18), act.dp(14), act.dp(18), act.dp(14))
                }
                card.addView(et, lp(act.dp(440), WRAP).apply { topMargin = act.dp(18) })
                buttons("取消" to {}, "确定" to { onOk(et.text.toString().trim()) }, focus = -1)
                et.post { et.requestFocus() }
            }
        }.show()
    }
}
