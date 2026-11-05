package com.tvos.launcher

import android.app.Application
import com.tvos.core.Family

class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.tvos.core.Screen.normalize(this)
        Family.init(this)
        Family.watchScreenOff(this)
        Layout.init(this)
    }
}
