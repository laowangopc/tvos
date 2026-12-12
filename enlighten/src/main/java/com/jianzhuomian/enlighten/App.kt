package com.jianzhuomian.enlighten

import android.app.Application
import com.jianzhuomian.core.Family
import com.jianzhuomian.core.Speech

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        com.jianzhuomian.core.Screen.normalize(this)
        Family.init(this)
        Family.watchScreenOff(this)
        Speech.init(this)
        Voice.init(this)
        // 每日一练来取学习日记，放进给家长的每周报告
        Family.handlers["kid_report"] = { android.os.Bundle().apply { putString("json", Diary.export(this@App).toString()) } }
    }
}
