package com.jianzhuomian.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * 开机后直接进简桌面（无障碍守护之外的第二道保险）。
 * 不少电视开机固定先进原厂桌面，不看默认桌面设置；开机广播到了就把简桌面叫出来，隔几秒再补一次。
 * 安卓 10 起后台弹界面需要「悬浮窗」权限（一键开启会打开）；没有权限时这里叫不出来，靠无障碍守护。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Layout.init(ctx)
        BootLog.add(ctx, "收到开机广播（${intent.action?.substringAfterLast('.')}）")
        if (!Layout.guardHome) { BootLog.add(ctx, "「被顶替时自动切回」已关闭，不切"); return }
        val app = ctx.applicationContext
        val pending = goAsync()
        val h = Handler(Looper.getMainLooper())
        fun open() {
            if (HomeActivity.shownAt != 0L) return
            try {
                app.startActivity(Intent(app, HomeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                BootLog.add(app, "开机广播：打开简桌面")
            } catch (e: Exception) {
                BootLog.add(app, "开机广播：打开简桌面失败 ${e.javaClass.simpleName}")
            }
        }
        open()
        h.postDelayed({ open() }, 3_000)
        h.postDelayed({ open(); pending.finish() }, 8_000)
    }
}
