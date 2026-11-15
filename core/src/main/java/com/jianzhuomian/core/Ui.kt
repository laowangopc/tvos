package com.jianzhuomian.core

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
import android.graphics.drawable.Drawable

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

    /** 遥控器输入文字（电视会调起系统输入法） */
    fun input(ctx: Context, title: String, initial: String, hint: String = "", onOk: (String) -> Unit) {
        val act = ctx as? Activity
        if (act != null) {
            TvDialog.input(act, title, initial, hint, onOk); return
        }
        val et = EditText(ctx).apply {
            setText(initial)
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
        }
        dialog(ctx).setTitle(title).setView(et)
            .setPositiveButton("确定") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("取消", null)
            .show()
    }

    fun choose(ctx: Context, title: String, items: List<String>, onPick: (Int) -> Unit) {
        val act = ctx as? Activity
        if (act != null) TvDialog.choose(act, title, items, onPick)
        else dialog(ctx).setTitle(title).setItems(items.toTypedArray()) { _, w -> onPick(w) }.show()
    }

    fun confirm(ctx: Context, title: String, msg: String, ok: String = "确定", onOk: () -> Unit) {
        val act = ctx as? Activity
        if (act != null) TvDialog.confirm(act, title, msg, ok, onOk)
        else dialog(ctx).setTitle(title).setMessage(msg)
            .setPositiveButton(ok) { _, _ -> onOk() }
            .setNegativeButton("取消", null)
            .show()
    }

    fun info(ctx: Context, title: String, msg: String) {
        val act = ctx as? Activity
        if (act != null) TvDialog.info(act, title, msg)
        else dialog(ctx).setTitle(title).setMessage(msg).setPositiveButton("知道了", null).show()
    }
}

/**
 * 所有界面的基类：套用当前主题；主题在别处（比如另一个应用里）被修改后，回到前台时自动重建界面。
 */
open class TvActivity : Activity() {
    private var builtTheme: String? = null

    /** 本界面的毛玻璃背景源（可选）：调用 [installFrost] 指定背景层 */
    var frost: Frost? = null
        private set

    fun installFrost(backdrop: View, downscale: Int = 10): Frost = Frost(backdrop, downscale).also { frost = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        Screen.normalize(this)
        Ui.refresh(this)
        builtTheme = P.id
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(P.bg2)
    }

    override fun onResume() {
        super.onResume()
        Screen.normalize(this)
        Breath.resume()
        Ui.refresh(this)
        if (builtTheme != P.id) recreate()
    }

    override fun onPause() {
        Breath.pause()
        super.onPause()
    }

    /** 所有界面统一的按键反馈：确认键按下去有"按压"感，方向键到头了有"顶一下"的提示 */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        Motion.beforeKey(window, event)
        val handled = super.dispatchKeyEvent(event)
        Motion.afterKey(window, event, handled)
        return handled
    }

    override fun startActivity(intent: android.content.Intent?) {
        super.startActivity(intent)
        // 自家界面之间切换：统一的淡入淡出（打开别的应用时用系统默认动画）
        if (intent?.component?.packageName == packageName) overridePendingTransition(R.anim.tv_open_enter, R.anim.tv_open_exit)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.tv_close_enter, R.anim.tv_close_exit)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Screen.normalize(this)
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

/** 焦点亮面：同一个颜色，只有从上到下极轻微的明暗（像一块被顶灯照着的实体），不换色相 */
fun Context.accentFill(radiusDp: Int, base: Int = P.focus) = GradientDrawable(
    GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Flow.neighbor(base, 0f, 0.03f), base, Flow.neighbor(base, 0f, -0.07f))
).apply { cornerRadius = dpf(radiusDp.toFloat()) }

/** 列表行的焦点底：更亮的一层玻璃 + 细描边 */
fun Context.rowFocusBg(radiusDp: Int) = StateListDrawable().apply {
    val f = round(P.rowFocus, radiusDp, P.rowFocusEdge, 1)
    addState(intArrayOf(android.R.attr.state_focused), f)
    addState(intArrayOf(android.R.attr.state_pressed), f)
    addState(intArrayOf(), android.graphics.drawable.ColorDrawable(0))
}

/**
 * 页面背景：静止的深色渐变（上浅下深），没有任何流动的光。
 * 以前用会流动的彩色光团 + 毛玻璃，在大屏上看像蒙了一层雾、光在飘，已经去掉。
 */
fun TvActivity.flowBackdrop(@Suppress("UNUSED_PARAMETER") seed: Int? = null): View = View(this).apply {
    background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(P.bg1, P.bg2))
}

/** 半透明玻璃底 + 一圈极细的高光描边（比纯色块更有层次） */
fun Context.glass(radiusDp: Int, alpha: Int = if (P.light) 0xE6 else 0xB8) =
    round(P.glass(alpha), radiusDp, Art.withAlpha(if (P.light) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(), if (P.light) 0x10 else 0x1C), 1)

fun Context.glassFocusBg(radiusDp: Int, focused: Int = P.focus) = StateListDrawable().apply {
    val f = accentFill(radiusDp, focused)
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
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(28), dp(12), dp(28), dp(12))
        setOnClickListener { onClick() }
        // 文字颜色直接跟着焦点改（不用颜色状态表）：有的电视系统上状态表不生效，白底上还是白字
        setTextColor(P.text)
        scaleOnFocus(1.07f) { has -> setTextColor(if (has) P.onFocus else P.text) }
    }

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

fun hm(ms: Long): String {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    return "%02d:%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
}

/** 毛玻璃背景（需要所在界面调用过 installFrost，否则退化为普通玻璃） */
fun View.frostBg(radiusDp: Int, tint: Int? = null): Drawable =
    if (tint == null) FrostDrawable(this, context.dpf(radiusDp.toFloat()))
    else FrostDrawable(this, context.dpf(radiusDp.toFloat()), tint)

/** 可聚焦的毛玻璃：平时是玻璃，获得焦点时填充强调色 */
fun View.frostFocusBg(radiusDp: Int, focused: Int = P.focus): Drawable = StateListDrawable().apply {
    val f = context.accentFill(radiusDp, focused)
    addState(intArrayOf(android.R.attr.state_focused), f)
    addState(intArrayOf(android.R.attr.state_pressed), f)
    addState(intArrayOf(), frostBg(radiusDp))
}

/** 深色主题下给细体大字加一圈很淡的辉光，像发光的字 */
fun TextView.luminous(radiusDp: Float = 20f) {
    // 不再加辉光：文字阴影会被裁在文字框里，在电视上显出一块方形的暗/亮底
}

/** 深色主题下给大字加一点投影，增加层次 */
fun TextView.depth(radiusDp: Float = 12f) {
    // 只留很小、很近的投影，保证在亮背景上也看得清，又不会显出方块
    if (!P.light) setShadowLayer(context.dpf(1.5f), 0f, context.dpf(1f), Art.withAlpha(0xFF000000.toInt(), 0x66))
}

/** 极淡的文字渐变（从文字色过渡到一点点强调色），只在深色主题下使用 */
fun TextView.softGradient(tint: Int = P.accent, amount: Float = 0.28f) {
    if (P.light) return
    addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
        val tv = v as TextView
        tv.paint.shader = android.graphics.LinearGradient(0f, 0f, (r - l).toFloat(), (b - t).toFloat(),
            P.text, Art.mix(P.text, tint, amount), android.graphics.Shader.TileMode.CLAMP)
        tv.invalidate()
    }
}
