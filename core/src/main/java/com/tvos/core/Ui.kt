package com.tvos.core

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** 当前配色（每个界面 onCreate/onResume 时刷新） */
val P: Palette get() = Ui.p

object Ui {
    var p: Palette = Themes.all[0]
        private set

    fun refresh(ctx: Context) {
        Family.init(ctx)
        p = Themes.current()
    }

    fun dialog(ctx: Context): AlertDialog.Builder = AlertDialog.Builder(
        ctx,
        if (p.light) android.R.style.Theme_Material_Light_Dialog_Alert
        else android.R.style.Theme_Material_Dialog_Alert
    )

    /** 遥控器输入文字：弹出带输入框的对话框（电视会调起系统输入法） */
    fun input(ctx: Context, title: String, initial: String, hint: String = "", onOk: (String) -> Unit) {
        val et = EditText(ctx).apply {
            setText(initial)
            setSelection(initial.length)
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
        }
        val box = LinearLayout(ctx).apply {
            setPadding(ctx.dp(24), ctx.dp(8), ctx.dp(24), 0)
            addView(et, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        dialog(ctx).setTitle(title).setView(box)
            .setPositiveButton("确定") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("取消", null)
            .show()
    }

    fun choose(ctx: Context, title: String, items: List<String>, onPick: (Int) -> Unit) {
        dialog(ctx).setTitle(title).setItems(items.toTypedArray()) { _, w -> onPick(w) }.show()
    }

    fun confirm(ctx: Context, title: String, msg: String, ok: String = "确定", onOk: () -> Unit) {
        dialog(ctx).setTitle(title).setMessage(msg)
            .setPositiveButton(ok) { _, _ -> onOk() }
            .setNegativeButton("取消", null)
            .show()
    }

    fun info(ctx: Context, title: String, msg: String) {
        dialog(ctx).setTitle(title).setMessage(msg).setPositiveButton("知道了", null).show()
    }
}

/**
 * 所有界面的基类：套用当前主题；主题在别处（比如另一个应用里）被修改后，回到前台时自动重建界面。
 */
open class TvActivity : Activity() {
    private var builtTheme: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.refresh(this)
        builtTheme = P.id
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(P.bg2)
    }

    override fun onResume() {
        super.onResume()
        Ui.refresh(this)
        if (builtTheme != P.id) recreate()
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun Context.round(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(radiusDp.toFloat())
        if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
    }

fun Context.focusBg(normal: Int, focused: Int, radiusDp: Int, focusStroke: Int = 0) = StateListDrawable().apply {
    val f = round(focused, radiusDp, focusStroke, if (focusStroke != 0) 3 else 0)
    addState(intArrayOf(android.R.attr.state_focused), f)
    addState(intArrayOf(android.R.attr.state_pressed), f)
    addState(intArrayOf(), round(normal, radiusDp))
}

fun focusText(normal: Int, focused: Int) = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
    intArrayOf(focused, normal)
)

fun Context.bgGradient() = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(P.bg1, P.bg2))

fun View.scaleOnFocus(scale: Float = 1.06f, extra: ((Boolean) -> Unit)? = null) {
    setOnFocusChangeListener { v, has ->
        Motion.focus(v, has, scale)
        extra?.invoke(has)
    }
}

/** 半透明玻璃底 + 一圈极细的高光描边（比纯色块更有层次） */
fun Context.glass(radiusDp: Int, alpha: Int = if (P.light) 0xE6 else 0xB8) =
    round(P.glass(alpha), radiusDp, Art.withAlpha(if (P.light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(), if (P.light) 0x10 else 0x1C), 1)

fun Context.glassFocusBg(radiusDp: Int, focused: Int = P.accent) = StateListDrawable().apply {
    val f = round(focused, radiusDp)
    addState(intArrayOf(android.R.attr.state_focused), f)
    addState(intArrayOf(android.R.attr.state_pressed), f)
    addState(intArrayOf(), glass(radiusDp))
}

fun Context.icon(res: Int, sizeDp: Int, tint: ColorStateList) = android.widget.ImageView(this).apply {
    setImageResource(res)
    imageTintList = tint
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

fun Context.text(s: CharSequence, sp: Float, color: Int = P.text, bold: Boolean = false) =
    TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

/** 用 TextView 做的按钮：遥控器可聚焦，不受各厂商 Button 样式影响。 */
fun Context.tvButton(label: CharSequence, sp: Float = 22f, onClick: () -> Unit) =
    text(label, sp).apply {
        isFocusable = true
        isClickable = true
        gravity = Gravity.CENTER
        background = glassFocusBg(30)
        setTextColor(focusText(P.text, P.onAccent))
        setPadding(dp(28), dp(12), dp(28), dp(12))
        setOnClickListener { onClick() }
        scaleOnFocus(1.07f)
    }

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

fun hm(ms: Long): String {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    return "%02d:%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
}
