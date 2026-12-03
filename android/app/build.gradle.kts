plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.sekai.videosaver"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sekai.videosaver"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"

        // 只打 arm64，APK 体积直接砍掉四分之三
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            // 先用 debug 签名出可安装包，正式签名以后再说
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

    // ffmpeg-kit 依赖 legacy jniLibs 打包方式
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
}
