plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 在线题库默认地址：由 gradle.properties 里的 questionsGiteeRepo 决定
val giteeRepo = (findProperty("questionsGiteeRepo") as String?)?.trim().orEmpty()
val questionsUrl = if (giteeRepo.isEmpty()) "" else "https://gitee.com/$giteeRepo/raw/master/index.json"

android {
    namespace = "com.jianzhuomian.quiz"
    defaultConfig {
        applicationId = "com.jianzhuomian.quiz"
        versionCode = (findProperty("appVersionCode") as String).toInt()
        versionName = findProperty("appVersionName") as String
        buildConfigField("String", "QUESTIONS_URL", "\"$questionsUrl\"")
    }
    buildFeatures {
        buildConfig = true
    }
}

apply(from = rootProject.file("gradle/tvos-app.gradle"))
