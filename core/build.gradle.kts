plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// 会员授权配置（gradle.properties）。公钥留空 = 开发版，不启用会员，所有功能可用
fun prop(name: String) = (findProperty(name) as String?)?.trim().orEmpty()
// 证书和升级包都从自己的服务器下载（gradle.properties 的 remoteServer），也可以用 licenseUrl / updateUrl 单独指定
val server = prop("remoteServer").trimEnd('/')
val licenseUrl = prop("licenseUrl").ifEmpty { if (server.isEmpty()) "" else "$server/l/" }
val updateUrl = prop("updateUrl").ifEmpty { if (server.isEmpty()) "" else "$server/dist/apk/update.json" }

android {
    namespace = "com.jianzhuomian.core"
    compileSdk = 34
    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "LICENSE_PUBLIC_KEY", "\"${prop("licensePublicKey")}\"")
        buildConfigField("String", "LICENSE_URL", "\"$licenseUrl\"")
        buildConfigField("String", "REMOTE_SERVER", "\"$server\"")
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
        buildConfigField("String", "OPERATOR_NAME", "\"${prop("operatorName")}\"")
        buildConfigField("String", "SUPPORT_CONTACT", "\"${prop("supportContact")}\"")
        buildConfigField("int", "VERSION_CODE", prop("appVersionCode"))
        buildConfigField("String", "VERSION_NAME", "\"${prop("appVersionName")}\"")
        buildConfigField("String", "LICENSE_BUY_URL", "\"${prop("licenseBuyUrl")}\"")
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
