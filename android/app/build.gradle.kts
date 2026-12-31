plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "cn.wqwlkj.gitbook"
    compileSdk = 36

    defaultConfig {
        applicationId = "cn.wqwlkj.gitbook"
        // 发版时更新版本号，并在仓库根目录 VERSIONS.md 登记一行
        minSdk = 28
        targetSdk = 35
        versionCode = 10
        versionName = "0.2.8"
    }

    buildTypes {
        release {
            // R8 混淆 + 资源收缩：debug 包 121MB → release 约 50MB（dex 57MB 压到 ~10MB）
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 用 debug 签名发布，覆盖安装测试机无需重装
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // foxlet-translate：离线翻译引擎（Bergamot + Mozilla 模型），MIT
    implementation(files("libs/foxlet-v0.5.0.aar"))
}
