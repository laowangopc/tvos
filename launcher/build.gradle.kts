plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jianzhuomian.launcher"
    defaultConfig {
        applicationId = "com.jianzhuomian.launcher"
        versionCode = (findProperty("appVersionCode") as String).toInt()
        versionName = findProperty("appVersionName") as String
    }
}

apply(from = rootProject.file("gradle/tvos-app.gradle"))
