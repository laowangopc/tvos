package com.jianzhuomian.core

import android.app.Application
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.util.DisplayMetrics

/**
 * 屏幕适配：所有界面按 960×540dp 的"设计稿"排版，再整体缩放到真实屏幕。
 *
 * 电视厂商给的屏幕密度五花八门：同样是 1080p，有的报 xhdpi（=960dp 宽），有的报 tvdpi（≈1440dp 宽），
 * 720p 的盒子常报 mdpi（=1280dp 宽）。不处理的话，同一套界面在有的电视上挤成一团、在有的电视上只占左上角。
 * 这里直接改写本应用的 DisplayMetrics，让任何屏幕都恰好是 960dp 宽（窄屏时按 540dp 高对齐），
 * 系统字体缩放比例保持不变。
 */
object Screen {
    const val DESIGN_W = 960f
    const val DESIGN_H = 540f

    /** 系统原始的屏幕参数（设备检测里展示用，不受缩放影响） */
    val system: DisplayMetrics get() = Resources.getSystem().displayMetrics

    private var callbacksInstalled = false

    /** 目标密度：让长边 = 960dp，且短边不超过 540dp */
    fun targetDensity(widthPx: Int, heightPx: Int): Float {
        val w = maxOf(widthPx, heightPx).toFloat()
        val h = minOf(widthPx, heightPx).toFloat()
        if (w <= 0f || h <= 0f) return 0f
        return minOf(w / DESIGN_W, h / DESIGN_H)
    }

    fun normalize(ctx: Context) {
        val sys = system
        val target = targetDensity(sys.widthPixels, sys.heightPixels)
        if (target <= 0f) return
        val fontScale = if (sys.density > 0f) sys.scaledDensity / sys.density else 1f
        apply(ctx.resources.displayMetrics, target, fontScale)
        val app = ctx.applicationContext ?: return
        if (app !== ctx) apply(app.resources.displayMetrics, target, fontScale)
        if (!callbacksInstalled && app is Application) {
            callbacksInstalled = true
            // 系统改了字体大小/分辨率之后，系统会把 DisplayMetrics 改回去：再缩放一次
            app.registerComponentCallbacks(object : ComponentCallbacks {
                override fun onConfigurationChanged(newConfig: Configuration) = normalize(app)
                override fun onLowMemory() {}
            })
        }
    }

    private fun apply(dm: DisplayMetrics, density: Float, fontScale: Float) {
        dm.density = density
        dm.scaledDensity = density * fontScale
        dm.densityDpi = (density * 160 + 0.5f).toInt()
    }
}
