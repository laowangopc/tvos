package com.jianzhuomian.quiz

import android.app.Application
import android.os.Bundle
import com.jianzhuomian.core.Family

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        com.jianzhuomian.core.Screen.normalize(this)
        Prefs.init(this)
        Family.init(this)
        Family.watchScreenOff(this)
        // 桌面通过这个接口询问"现在要不要答题、还能看多久"
        Family.handlers["quiz_status"] = {
            Bundle().apply {
                putBoolean("locked", Prefs.shouldLock())
                putBoolean("enabled", Prefs.enabled)
                putBoolean("paused", Prefs.isPaused())
                putLong("free_until", Prefs.freeUntil())
                putInt("need", Prefs.questionsPerUnlock)
                putInt("today_correct", Prefs.todayCorrect)
                putInt("today_wrong", Prefs.todayWrong)
                putInt("interval", Prefs.intervalMin)
            }
        }
        GuardService.start(this)
    }
}
