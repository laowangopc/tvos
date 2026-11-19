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
    }
}
