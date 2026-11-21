package com.jianzhuomian.launcher

import android.content.Context
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 开机记录：最近一次开机或待机唤醒后几分钟里，开机广播、无障碍守护、前台是谁、切回简桌面这些事
 * 发生在第几秒。开机进不了简桌面时，家长在「桌面设置 → 开机记录」拍张照，就知道卡在哪一步。
 */
object BootLog {
    private const val PREFS = "boot_log"
    private const val MAX = 40

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 这次开机的时间（精确到 10 秒），用来判断是不是新的一次开机 */
    private fun bootId() = ((System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 10_000).toString()

    /** 开始新的一轮记录（开机、待机唤醒），旧的清掉 */
    @Synchronized
    fun start(ctx: Context, title: String) {
        val now = SystemClock.elapsedRealtime()
        val clock = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date())
        sp(ctx).edit().putString("boot", bootId()).putLong("start", now)
            .putString("lines", "$title：$clock（开机后 ${now / 1000} 秒）").apply()
    }

    @Synchronized
    fun add(ctx: Context, msg: String) {
        val sp = sp(ctx)
        // 重新开过机：从这次开机算起
        if (sp.getString("boot", "") != bootId()) start(ctx, "开机")
        val old = sp.getString("lines", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        if (old.size >= MAX) return
        val sec = (SystemClock.elapsedRealtime() - sp.getLong("start", 0L)) / 1000
        sp.edit().putString("lines", (old + "第 $sec 秒  $msg").joinToString("\n")).apply()
    }

    /** 只在刚开机 / 刚唤醒的几分钟里记（平时不记，免得刷屏） */
    fun addEarly(ctx: Context, msg: String) {
        if (GuardAccessibilityService.inWindow()) add(ctx, msg)
    }

    fun lines(ctx: Context): List<String> =
        sp(ctx).getString("lines", "").orEmpty().split('\n').filter { it.isNotEmpty() }
}
