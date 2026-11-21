package com.jianzhuomian.launcher

import android.content.Context
import android.os.SystemClock

/**
 * 开机记录：每次开机后几分钟里，开机广播、无障碍守护、切回简桌面这些事发生在开机后第几秒。
 * 开机进不了简桌面时，家长在「桌面设置 → 开机记录」拍张照，就知道卡在哪一步。只存最近一次开机。
 */
object BootLog {
    private const val PREFS = "boot_log"
    private const val MAX = 40

    /** 这次开机的时间（精确到 10 秒），用来判断是不是新的一次开机 */
    private fun bootId() = ((System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 10_000).toString()

    @Synchronized
    fun add(ctx: Context, msg: String) {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = bootId()
        val old = if (sp.getString("boot", "") == id) sp.getString("lines", "").orEmpty().split('\n').filter { it.isNotEmpty() } else emptyList()
        if (old.size >= MAX) return
        val line = "${SystemClock.elapsedRealtime() / 1000} 秒  $msg"
        sp.edit().putString("boot", id).putString("lines", (old + line).joinToString("\n")).apply()
    }

    /** 只在开机后几分钟里记（平时不记，免得刷屏） */
    fun addEarly(ctx: Context, msg: String) {
        if (SystemClock.elapsedRealtime() < GuardAccessibilityService.BOOT_WINDOW_MS) add(ctx, msg)
    }

    fun lines(ctx: Context): List<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lines", "").orEmpty().split('\n').filter { it.isNotEmpty() }
}
