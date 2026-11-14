plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 适配档案的在线地址：和题库共用一个 Gitee 公开仓库（gradle.properties 里的 questionsGiteeRepo）
val giteeRepo = (findProperty("questionsGiteeRepo") as String?)?.trim().orEmpty()
val profilesUrl = if (giteeRepo.isEmpty()) "" else "https://gitee.com/$giteeRepo/raw/master/device-profiles.json"

android {
    namespace = "com.jianzhuomian.manager"
    defaultConfig {
        applicationId = "com.jianzhuomian.manager"
        versionCode = (findProperty("appVersionCode") as String).toInt()
        versionName = findProperty("appVersionName") as String
        buildConfigField("String", "PROFILES_URL", "\"$profilesUrl\"")
    }
    buildFeatures {
        buildConfig = true
    }
}

apply(from = rootProject.file("gradle/tvos-app.gradle"))

dependencies {
    // 只用来生成会员开通二维码（纯 Java，无安卓依赖）
    implementation("com.google.zxing:core:3.5.3")
}
