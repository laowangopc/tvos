plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 在线题库默认地址：自己服务器上的 /dist/questions/index.json（gradle.properties 的 remoteServer），可以用 questionsUrl 单独指定
val server = (findProperty("remoteServer") as String?)?.trim().orEmpty().trimEnd('/')
val questionsUrl = (findProperty("questionsUrl") as String?)?.trim().orEmpty()
    .ifEmpty { if (server.isEmpty()) "" else "$server/dist/questions/index.json" }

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
