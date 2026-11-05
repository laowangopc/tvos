package com.tvos.manager

import android.app.Application
import com.tvos.core.Family

class ManagerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.tvos.core.Screen.normalize(this)
        Family.init(this)
        Family.watchScreenOff(this)
    }
}
