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
        versionCode = 101
        versionName = "1.0.1"

        // 只打 arm64，APK 体积直接砍掉四分之三
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // 固定签名：CI 每次运行都会重新生成随机 debug 证书，
    // 导致新包无法覆盖旧包（INSTALL_FAILED_UPDATE_INCOMPATIBLE）。
    // 这里提交一份固定的调试证书，保证每次构建签名一致，可以直接覆盖升级。
    signingConfigs {
        create("stable") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("stable")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("stable")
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
