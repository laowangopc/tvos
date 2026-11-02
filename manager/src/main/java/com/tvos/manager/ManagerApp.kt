package com.tvos.manager

import android.app.Application
import com.tvos.core.Family

class ManagerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Family.init(this)
        Family.watchScreenOff(this)
    }
}
