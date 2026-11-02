plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tvos.quizlauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tvos.quizlauncher"
        // Android 5.0+，覆盖绝大多数国产 Android 电视/盒子
        minSdk = 21
        // 家用侧载应用：targetSdk 28 可以避开新系统对前台服务、后台弹窗的额外限制
        targetSdk = 28
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // 家用侧载，直接用 debug 签名，免去配置签名文件
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // ./gradlew testDebugUnitTest -Pscreenshots 会把界面截图输出到 app/build/screenshots
                it.systemProperty("screenshots", if (project.hasProperty("screenshots")) "1" else "0")
                it.systemProperty("screenshotDir", layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
            }
        }
    }
    lint {
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
