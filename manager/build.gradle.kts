plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tvos.manager"
    defaultConfig {
        applicationId = "com.tvos.manager"
        versionCode = 2
        versionName = "2.0.0"
    }
}

apply(from = rootProject.file("gradle/tvos-app.gradle"))
