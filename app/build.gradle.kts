plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.nlhaiuy.davnil"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.nlhaiuy.davnil"
        minSdk = 36
        targetSdk = 36
        // 云端构建号作版本号，应用内更新靠它比较
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
        versionCode = build
        versionName = "0.1.$build"
        ndk { abiFilters += "arm64-v8a" }
        // 只有模拟器截图测试需要 x86_64，发布包不带
        if (System.getenv("DAVNIL_EMULATOR") != null) ndk { abiFilters += "x86_64" }
    }

    // 密钥只通过环境变量传入，不进仓库
    val keystore = System.getenv("KEYSTORE_FILE")
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }

    // 删掉没用到的代码和资源，安装包小一半左右
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        // 模拟器测试跑的也是压缩后的包，没有正式密钥时用调试签名
        if (System.getenv("DAVNIL_EMULATOR") != null && keystore == null) {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-navigation3:2.11.1")
    implementation("androidx.navigation3:navigation3-runtime:1.2.2")
    implementation("androidx.navigation3:navigation3-ui:1.2.2")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // 在线查看 zip 和 7z；xz 是 7z 常用的 LZMA 算法
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.13")
    implementation("me.zhanghai.android.libarchive:library:1.1.7")
    // 静默安装更新
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("dev.jdtech.mpv:libmpv:1.1.0")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.media3:media3-database:1.11.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("io.coil-kt.coil3:coil-gif:3.7.0")
    implementation("me.saket.telephoto:zoomable-image-coil3:0.19.0")

    testImplementation("junit:junit:4.13.2")
    // Android 自带 org.json，单元测试里需要真实实现
    testImplementation("org.json:json:20261213")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}
