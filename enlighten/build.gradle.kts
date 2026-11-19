plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jianzhuomian.enlighten"
    defaultConfig {
        applicationId = "com.jianzhuomian.enlighten"
        versionCode = (findProperty("appVersionCode") as String).toInt()
        versionName = findProperty("appVersionName") as String
    }
}

apply(from = rootProject.file("gradle/tvos-app.gradle"))
