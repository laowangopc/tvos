package com.jianzhuomian.manager

import android.app.Application
import com.jianzhuomian.core.Family

class ManagerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.jianzhuomian.core.Screen.normalize(this)
        Family.init(this)
        Family.watchScreenOff(this)
    }
}
