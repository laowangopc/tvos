package com.tvos.quizlauncher

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** 统一配色：深色、低饱和，只有一个暖黄色作为焦点/强调色。 */
object C {
    val BG = Color.parseColor("#0E1621")
    val BG2 = Color.parseColor("#15243A")
    val CARD = Color.parseColor("#1C2A3D")
    val CARD_ROW_FOCUS = Color.parseColor("#2C4A70")
    val ACCENT = Color.parseColor("#FFC857")
    val TEXT = Color.parseColor("#EEF2F7")
    val TEXT_DIM = Color.parseColor("#8DA0B8")
    val TEXT_ON_ACCENT = Color.parseColor("#1A1A1A")
    val GOOD = Color.parseColor("#2FA874")
    val BAD = Color.parseColor("#D9534F")
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun Context.round(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radiusDp.toFloat())
        if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
    }

fun Context.focusBg(normal: Int, focused: Int, radiusDp: Int) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), round(focused, radiusDp))
    addState(intArrayOf(android.R.attr.state_pressed), round(focused, radiusDp))
    addState(intArrayOf(), round(normal, radiusDp))
}

fun focusText(normal: Int, focused: Int) = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
    intArrayOf(focused, normal)
)

fun Context.bgGradient() = GradientDrawable(
    GradientDrawable.Orientation.TL_BR, intArrayOf(C.BG2, C.BG)
)

fun View.scaleOnFocus(scale: Float = 1.06f) {
    setOnFocusChangeListener { v, has ->
        val s = if (has) scale else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(140).start()
    }
}

fun Context.text(s: CharSequence, sp: Float, color: Int = C.TEXT, bold: Boolean = false) =
    TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

/** 用 TextView 做的按钮：遥控器可聚焦，不受各厂商 Button 样式（全大写、奇怪背景）影响。 */
fun Context.tvButton(label: CharSequence, sp: Float = 22f, onClick: () -> Unit) =
    text(label, sp).apply {
        isFocusable = true
        isClickable = true
        gravity = Gravity.CENTER
        background = focusBg(C.CARD, C.ACCENT, 14)
        setTextColor(focusText(C.TEXT, C.TEXT_ON_ACCENT))
        setPadding(dp(24), dp(12), dp(24), dp(12))
        setOnClickListener { onClick() }
        scaleOnFocus(1.05f)
    }

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

val GRADE_NAMES = arrayOf(
    "一年级", "二年级", "三年级", "四年级", "五年级", "六年级",
    "初一", "初二", "初三", "高一", "高二", "高三"
)

fun gradeName(g: Int) = GRADE_NAMES[(g - 1).coerceIn(0, 11)]
