plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.wxgate.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.wxgate.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 83
        versionName = "7.19"
    }

    val upgradeKeystore = providers.environmentVariable("WXAI_SIGNING_STORE").orNull
    if (upgradeKeystore != null) {
        signingConfigs.getByName("debug").apply {
            storeFile = file(upgradeKeystore)
            storePassword = providers.environmentVariable("WXAI_SIGNING_STORE_PASSWORD").orElse("android").get()
            keyAlias = providers.environmentVariable("WXAI_SIGNING_KEY_ALIAS").orElse("androiddebugkey").get()
            keyPassword = providers.environmentVariable("WXAI_SIGNING_KEY_PASSWORD").orElse("android").get()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Personal build: signed with the debug key so it installs without a keystore.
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

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module")
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("com.google.android.material:material:1.12.0")

    // 微信 8.x 屏蔽了无障碍节点，只能靠「截屏 + 坐标操作」。
    // 跨用户（分身）执行 shell 靠内置 adb 客户端（libadb + 无线调试配对），不再需要 Shizuku。
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    // Android 16 的系统 Conscrypt 不再暴露 exportKeyingMaterial（配对要用 TLS exporter），
    // 自带一份公共 Conscrypt，libadb 检测到它会用这条路径。
    implementation("org.conscrypt:conscrypt-android:2.5.2")
    // 离线中文 OCR，不联网、不花 token
    implementation("com.google.mlkit:text-recognition-chinese:16.0.0")
}
