package com.jianzhuomian.core

import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/** 统一的动效：焦点回弹、淡入、答错抖动、答对脉冲 */
object Motion {
    val spring = OvershootInterpolator(1.6f)
    val ease = DecelerateInterpolator(2f)

    /** 焦点放大后停稳，再跟着全局节拍极轻微地呼吸（幅度不到 1%） */
    const val BREATH_SCALE = 0.008f

    fun focus(v: View, has: Boolean, scale: Float) {
        if (has) Light.glow(v)
        Breath.detach(v)
        // 注意：不要 cancel()，否则会打断同一个 View 上的淡入等其他动画
        val a = v.animate()
            .scaleX(if (has) scale else 1f).scaleY(if (has) scale else 1f)
            .translationZ(if (has) v.context.dpf(10f) else 0f)
            .setInterpolator(if (has) spring else ease)
            .setDuration(if (has) 280 else 180)
        if (has) a.withEndAction {
            if (v.isFocused) Breath.attach(v) { b ->
                val s = scale + BREATH_SCALE * b
                v.scaleX = s; v.scaleY = s
                v.translationZ = v.context.dpf(10f + 4f * b)
            }
        }
        a.start()
    }

    fun enter(v: View, delay: Long = 0, dy: Float = 28f, dx: Float = 0f) {
        v.alpha = 0f
        v.translationY = v.context.dpf(dy)
        v.translationX = v.context.dpf(dx)
        v.animate().alpha(1f).translationY(0f).translationX(0f)
            .setStartDelay(delay).setDuration(420).setInterpolator(ease).start()
    }

    fun shake(v: View) {
        val d = v.context.dpf(10f)
        ObjectAnimator.ofFloat(v, "translationX", 0f, d, -d * 0.8f, d * 0.6f, -d * 0.4f, d * 0.2f, 0f)
            .setDuration(420).start()
    }

    fun pulse(v: View) {
        v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).setInterpolator(ease).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(spring).start()
        }.start()
    }
}
