package com.jianzhuomian.quiz

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 开机后启动守护服务；如果设置了"开机先答题"，开机即上锁。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx)
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED && Prefs.lockOnBoot) {
            Prefs.unlockedUntil = 0L // 只清掉答题解锁，不影响家长设置的暂停
        }
        GuardService.start(ctx)
    }
}
