package com.jianzhuomian.quiz

import android.app.Application
import android.os.Bundle
import com.jianzhuomian.core.Family

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        com.jianzhuomian.core.Screen.normalize(this)
        Prefs.init(this)
        Study.init(this)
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
                putInt("grade", Prefs.grade)
                putInt("total_correct", Prefs.totalCorrect) // 启蒙乐园的「答题」奖章用
                putBoolean("bedtime", Bedtime.current() == Bedtime.State.SLEEP && !Family.isParentMode())
            }
        }
        // 桌面的设置向导用它来设置年级、间隔等（只有同签名的应用能调用）
        Family.handlers["quiz_config"] = { b ->
            if (b != null) {
                if (b.containsKey("grade")) Prefs.grade = b.getInt("grade")
                if (b.containsKey("interval")) Prefs.intervalMin = b.getInt("interval").coerceIn(5, 120)
                if (b.containsKey("need")) Prefs.questionsPerUnlock = b.getInt("need").coerceIn(1, 10)
                if (b.containsKey("enabled")) Prefs.enabled = b.getBoolean("enabled")
            }
            Bundle()
        }
        // 启蒙乐园：上课时不弹题；学完一课算答完一轮
        Family.handlers["learning"] = {
            Prefs.learningUntil = System.currentTimeMillis() + 90_000L
            Bundle()
        }
        Family.handlers["lesson_done"] = {
            Prefs.learningUntil = 0L
            val m = Prefs.intervalMin
            if (Prefs.isLocked()) Prefs.unlockFor(m)
            Bundle().apply { putInt("minutes", if (Prefs.enabled) m else 0) }
        }
        GuardService.start(this)
        QuestionBank.preload(this) // 提前在后台读好题库，点开答题时不用等
    }
}
