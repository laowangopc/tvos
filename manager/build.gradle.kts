plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 适配档案的在线地址：自己服务器上的 /dist/device-profiles.json（gradle.properties 的 remoteServer）
val server = (findProperty("remoteServer") as String?)?.trim().orEmpty().trimEnd('/')
val profilesUrl = if (server.isEmpty()) "" else "$server/dist/device-profiles.json"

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
    // 「一键开启」：连接电视自己的调试服务执行配置命令，代替家长用电脑敲 adb（纯 Kotlin，Apache 2.0）
    implementation("dev.mobile:dadb:1.2.10")
}
