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
        // 各 ABI flavor 会覆盖此值：arm64=23（so 不压缩，安装后省空间），
        // v7a/universal=21（兼容 Android 5.0+ 老设备，运行库最低支持版本）。
        minSdk = 21
        targetSdk = 35
        versionCode = 21
        versionName = "1.5.0fix1"

        // 只保留应用支持的语言资源，剔除依赖库（Compose/okhttp 等）自带的数十种语言字符串，
        // 对 debug/release 均生效，安全且能减小资源体积。
        resConfigs("zh", "zh-rCN", "en")

        vectorDrawables {
            useSupportLibrary = true
        }

    }

    // 按 ABI 用 productFlavor 分别构建，以便为每个包设不同的 minSdk：
    //  - arm64     : minSdk 23 → so 不压缩(extractNativeLibs=false)，安装后不额外解压、加载快
    //  - v7a       : minSdk 21 → 兼容 Android 5.0+ 老设备(系统强制解压 so)
    //  - universal : minSdk 21 → 兜底包，含全部 ABI
    // AGP 依据 minSdk 自动决定 jniLibs.useLegacyPackaging：minSdk<23 压缩，>=23 不压缩。
    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            minSdk = 23
            ndk { abiFilters += "arm64-v8a" }
        }
        create("v7a") {
            dimension = "abi"
            minSdk = 21
            ndk { abiFilters += "armeabi-v7a" }
        }
        create("universal") {
            dimension = "abi"
            minSdk = 21
        }
    }

    // 发布签名：沿用与历史版本相同的 debug.keystore，保证用户可直接覆盖安装、不掉登录态。
    signingConfigs {
        create("release") {
            storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // R8 代码压缩 + 资源压缩，显著减小 dex 与资源体积。
            // 反射 / JNI / 序列化相关类已在 proguard-rules.pro 中保留，功能不回退。
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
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
            excludes += "META-INF/versions/**/OSGI-INF/MANIFEST.MF"
            excludes += "META-INF/versions/**/OSGI-INF/"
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

    // Moonlight 串流：HTTPS 配对/应用列表/主机信息 + PIN 配对 AES 加密
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
