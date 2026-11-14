package com.jianzhuomian.core

import android.animation.ObjectAnimator
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import java.util.WeakHashMap

/**
 * 统一的动效：焦点、按键反馈、淡入、答错抖动、答对脉冲。
 *
 * 原则：动画只在"发生了什么"时出现（焦点移动、按键、内容变化），结束后画面完全静止。
 * 带文字的元素不做持续的缩放或位移——电视上文字会跟着亚像素抖动，看起来像在漂。
 * 持续的"呼吸"只允许改透明度和光晕（见 [Breath]）。
 */
object Motion {
    /** 有明显回弹：弹窗出现、完成对勾 */
    val spring = OvershootInterpolator(1.6f)
    /** 轻微回弹后停稳：焦点放大 */
    val settle = OvershootInterpolator(0.9f)
    val ease = DecelerateInterpolator(2f)

    /** 每个可聚焦元素停稳时的放大倍数（按下、松开时要用） */
    private val focusScale = WeakHashMap<View, Float>()

    fun focus(v: View, has: Boolean, scale: Float) {
        if (has && scale > 1f) unclip(v)
        focusScale[v] = scale
        // 注意：不要 cancel()，否则会打断同一个 View 上的淡入等其他动画
        v.animate()
            .scaleX(if (has) scale else 1f).scaleY(if (has) scale else 1f)
            // 只有放大的元素才"抬起来"投下阴影；不放大的整行是半透明的，系统阴影会从底下透出一块灰
            .translationZ(if (has && scale > 1f) v.context.dpf(10f) else 0f)
            .setInterpolator(if (has) settle else ease)
            .setStartDelay(0)
            .setDuration(if (has) 240 else 160)
            .start()
    }

    /**
     * 放大的元素会超出原来的位置：让外面几层容器不要把它裁掉（否则圆角会被切成直角）。
     * 遇到滚动容器就停下——滚动容器必须裁剪，不然列表内容会画到外面去。
     */
    private fun unclip(v: View) {
        var p = v.parent
        var depth = 0
        while (p is ViewGroup && depth < 3) {
            if (p is ScrollView || p is HorizontalScrollView) break
            p.clipChildren = false
            p.clipToPadding = false
            p = p.parent
            depth++
        }
    }

    /** 按下确认键：焦点元素轻轻"按下去"，松开弹回。宽的元素（整行）按像素算，不会缩得太夸张 */
    private fun press(v: View, down: Boolean) {
        val s = focusScale[v] ?: return
        val dip = if (v.width > 0) minOf(0.045f, v.context.dpf(5f) * 2 / v.width) else 0.045f
        val to = when {
            down -> s - dip
            v.isFocused -> s
            else -> 1f
        }
        v.animate().scaleX(to).scaleY(to)
            .setInterpolator(if (down) ease else settle)
            .setStartDelay(0)
            .setDuration(if (down) 90 else 220)
            .start()
    }

    /** 方向键按到头了：焦点元素朝那个方向轻轻顶一下再回来，告诉用户"这边没有了" */
    private fun bump(v: View, dx: Int, dy: Int) {
        val d = v.context.dpf(7f)
        val prop = if (dx != 0) "translationX" else "translationY"
        val base = if (dx != 0) v.translationX else v.translationY
        val sign = (dx + dy).toFloat()
        ObjectAnimator.ofFloat(v, prop, base, base + d * sign, base - d * 0.25f * sign, base).apply {
            duration = 260
            interpolator = ease
            start()
        }
    }

    private fun isConfirm(code: Int) =
        code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

    /** 在把按键交给界面之前调用（界面和弹窗的 dispatchKeyEvent 里） */
    fun beforeKey(window: Window?, e: KeyEvent) {
        if (!isConfirm(e.keyCode)) return
        val v = window?.currentFocus ?: return
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) press(v, true)
        else if (e.action == KeyEvent.ACTION_UP) press(v, false)
    }

    /** 界面处理完按键之后调用：没有任何东西响应方向键，而且那个方向上没有可去的地方，就顶一下 */
    fun afterKey(window: Window?, e: KeyEvent, handled: Boolean) {
        if (handled || e.action != KeyEvent.ACTION_DOWN || e.repeatCount != 0) return
        val (dir, dx, dy) = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Triple(View.FOCUS_LEFT, -1, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> Triple(View.FOCUS_RIGHT, 1, 0)
            KeyEvent.KEYCODE_DPAD_UP -> Triple(View.FOCUS_UP, 0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> Triple(View.FOCUS_DOWN, 0, 1)
            else -> return
        }
        val v = window?.currentFocus ?: return
        if (focusScale[v] == null) return
        if (v.focusSearch(dir) == null) bump(v, dx, dy)
    }

    fun enter(v: View, delay: Long = 0, dy: Float = 28f, dx: Float = 0f) {
        v.alpha = 0f
        v.translationY = v.context.dpf(dy)
        v.translationX = v.context.dpf(dx)
        v.animate().alpha(1f).translationY(0f).translationX(0f)
            .setStartDelay(delay).setDuration(360).setInterpolator(ease).start()
    }

    fun shake(v: View, dp: Float = 10f, ms: Long = 420) {
        val d = v.context.dpf(dp)
        ObjectAnimator.ofFloat(v, "translationX", 0f, d, -d * 0.8f, d * 0.6f, -d * 0.4f, d * 0.2f, 0f)
            .setDuration(ms).start()
    }

    fun pulse(v: View) {
        val s = if (v.isFocused) focusScale[v] ?: 1f else 1f
        v.animate().scaleX(s * 1.05f).scaleY(s * 1.05f).setDuration(120).setInterpolator(ease).withEndAction {
            v.animate().scaleX(s).scaleY(s).setDuration(260).setInterpolator(settle).start()
        }.start()
    }

    /** 内容换了（比如换了一个数值）：轻轻淡入，不位移 */
    fun swap(v: View) {
        v.alpha = 0.2f
        v.animate().alpha(1f).setDuration(180).setInterpolator(ease).start()
    }
}

/** 文字没变就不动它：setText 每次都会触发重新排版，每秒刷新的时钟不该让整行重排 */
fun TextView.setTextIfChanged(s: CharSequence) {
    if (text?.toString() != s.toString()) text = s
}

/** 等宽数字：时钟、倒计时的数字变化时，宽度不变，旁边的东西不会被挤来挤去 */
fun TextView.tabularDigits() {
    fontFeatureSettings = "tnum"
}
