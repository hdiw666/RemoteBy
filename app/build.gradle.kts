plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.remoteby.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.remoteby.app"
        // VNC(AVNC) 与 RDP(FreeRDP v6.5.0) native 运行库最低均支持 API 21。
        // ABI split 无法按 ABI 单独设 minSdk，统一降到 21 让 armeabi-v7a 包
        // 可安装到 Android 5.0+ 老设备；代码中的版本敏感调用已做 SDK 判断。
        minSdk = 21
        targetSdk = 35
        versionCode = 4
        versionName = "1.3.0"

        vectorDrawables {
            useSupportLibrary = true
        }

    }

    // VNC(libnative-vnc) 与 RDP(FreeRDP) 两套 native 库在 arm64-v8a 与
    // armeabi-v7a 下均齐全。按 ABI 分别产出独立 APK，并附一个 universal 包：
    //   app-arm64-v8a-*.apk / app-armeabi-v7a-*.apk / app-universal-*.apk
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/INDEX.LIST"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.11.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // SSH / SFTP：mwiede 维护的 JSch 分支，支持现代密钥交换算法
    implementation("com.github.mwiede:jsch:0.2.16")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
