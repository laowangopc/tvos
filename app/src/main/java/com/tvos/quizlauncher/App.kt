package com.tvos.quizlauncher

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        GuardService.start(this)
    }
}
