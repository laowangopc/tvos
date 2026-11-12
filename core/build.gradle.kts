plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// 会员授权配置（gradle.properties）。公钥留空 = 开发版，不启用会员，所有功能可用
fun prop(name: String) = (findProperty(name) as String?)?.trim().orEmpty()
val giteeRepo = prop("questionsGiteeRepo")
val licenseUrl = prop("licenseUrl").ifEmpty { if (giteeRepo.isEmpty()) "" else "https://gitee.com/$giteeRepo/raw/master/licenses/" }

android {
    namespace = "com.jianzhuomian.core"
    compileSdk = 34
    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "LICENSE_PUBLIC_KEY", "\"${prop("licensePublicKey")}\"")
        buildConfigField("String", "LICENSE_URL", "\"$licenseUrl\"")
        buildConfigField("String", "REMOTE_SERVER", "\"${prop("remoteServer").trimEnd('/')}\"")
        buildConfigField("String", "UPDATE_URL", "\"${prop("updateUrl").ifEmpty { if (giteeRepo.isEmpty()) "" else "https://gitee.com/$giteeRepo/raw/master/apk/update.json" }}\"")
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
