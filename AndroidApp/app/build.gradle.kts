import java.util.Properties
import java.io.StringReader

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// 发布签名：根目录 keystore.properties 存在时启用；不存在则退回 debug 签名（本地自用构建）
val keystorePropsFile = rootProject.file("keystore.properties")
val hasKeystore = keystorePropsFile.exists()
val keystoreProps = Properties().apply {
    if (hasKeystore) {
        // 文件可能带 UTF-8 BOM（Properties.load(InputStream) 会把 BOM 并入首键名 → 键取不到）
        val raw = keystorePropsFile.readText(Charsets.UTF_8).removePrefix("\uFEFF")
        StringReader(raw).use { load(it) }
    }
}

android {
    namespace = "com.usageguard"
    compileSdk = 36

    // 原生 shell 启动器（libusageguard_shell.so）：NDK 已装则编译，未装时跳过以免阻塞构建
    val ndkDir = file("${System.getenv("ANDROID_HOME") ?: ""}/ndk/28.2.13676358")
    if (ndkDir.exists()) {
        ndkVersion = "28.2.13676358"
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
            }
        }
    }

    defaultConfig {
        applicationId = "com.usageguard"
        minSdk = 26
        targetSdk = 36
        versionCode = 29
        versionName = "2.5.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            // 探针与启动器只在 arm64 真机使用
            abiFilters += "arm64-v8a"
        }
        if (ndkDir.exists()) {
            externalNativeBuild {
                cmake {
                    targets("usageguard_shell")
                }
            }
        }
    }

    signingConfigs {
        create("release") {
            if (hasKeystore) {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasKeystore) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        encoding = "UTF-8"
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // Shizuku 通道的自定义 AIDL（IShizukuShellBridge / ShizukuShellReply）
        aidl = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // repo1.maven.org 被墙卡死：Robolectric 运行时依赖（android-all）下载走阿里云 Central 镜像
                it.systemProperty("robolectric.dependency.repo.url", "https://maven.aliyun.com/repository/central")
                it.maxHeapSize = "1g"
            }
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs {
            // 启动器是 exec 二进制，必须从 APK 解出到 nativeLibraryDir（不能 dlopen）
            useLegacyPackaging = true
        }
    }
}


dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // 自研采集与无线 ADB 模块
    implementation(project(":core:adb"))
    implementation(project(":core:probe"))
    implementation("org.conscrypt:conscrypt-android:2.10.0")
    implementation("org.json:json:20240303")
    // Shizuku 通道所需的 API 与 provider
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.room:room-testing:2.6.1")

    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("androidx.compose.ui:ui-tooling")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // 真机测试用 UiAutomator：Android 14+ 移除了 InputManager.getInstance()，
    // Compose 测试框架依赖的 Espresso 事件注入在该类系统上无法初始化
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

