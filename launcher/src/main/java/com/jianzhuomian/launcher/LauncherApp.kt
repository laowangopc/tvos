package com.jianzhuomian.launcher

import android.app.Application
import com.jianzhuomian.core.Family

class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.jianzhuomian.core.Screen.normalize(this)
        Family.init(this)
        Family.watchScreenOff(this)
        Layout.init(this)
    }
}
