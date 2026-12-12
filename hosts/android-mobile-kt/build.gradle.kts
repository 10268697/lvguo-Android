plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "ink.pengfei.lvguo"
    compileSdk = 37
    compileSdkMinor = 2
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "ink.pengfei.lvguo"
        minSdk = 33
        targetSdk = 37
        versionCode = 3308
        versionName = "3.3.8"

        manifestPlaceholders["appLabel"] = "@string/app_name"
        manifestPlaceholders["updateChannel"] = "stable"
        // 分发渠道：github（CI Release，默认）/ site（分发渠道）。构建分发渠道变体：-PlvguoUpdateSource=site
        manifestPlaceholders["updateSource"] = (findProperty("lvguoUpdateSource") as String?) ?: "github"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildFeatures {
        compose = true
    }

    // CI 通过 Secrets 注入密钥；本地未配置时用 debug 签名，保证 assembleDebug 可用。
    signingConfigs {
        create("release") {
            val ks = System.getenv("LVGUO_KEYSTORE")
            if (ks != null && ks.isNotEmpty()) {
                storeFile = file(ks)
                storePassword = System.getenv("LVGUO_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("LVGUO_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("LVGUO_KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val hasReleaseKey = !System.getenv("LVGUO_KEYSTORE").isNullOrEmpty()
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
        }
    }

    packagingOptions {
        // 只保留 Core 的 arm64；miuix 自带的 x86_64 graphics.path.so
        // 会让安装器把主 ABI 选成 x86_64，导致 ARM 版 liblvguo_core.so 不被解压。
        // armeabi-v7a 不再打包（minSdk 33 的手机设备基本全为 arm64，减重约 1.8MB）。
        exclude("lib/x86/**")
        exclude("lib/x86_64/**")
        exclude("lib/armeabi/**")
        exclude("lib/armeabi-v7a/**")
        jniLibs {
            // 与旧构建脚本一致：解压 .so 到私有目录，兼容雷电 x86_64 的 ARM 转译加载。
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    sourceSets {
        getByName("main") {
            res.srcDirs("src/main/res", "../android-mobile/res")
            assets.srcDirs("src/main/assets")
            jniLibs.srcDirs("src/main/jniLibs")
        }
    }
}

configurations.all {
    // guava-android 已内建 ListenableFuture，排除其他库传递进来的空壳实现避免重复类。
    exclude(group = "com.google.guava", module = "listenablefuture")
}

dependencies {
    implementation(libs.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.material)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.miuix.nav)

    implementation(files("../android-mobile/libs/zxing-core-3.5.3.jar"))
    // Media3 1.5.1 的 ExoPlayer 用到了 Guava；这些 jar 无 AndroidX 包，和现代依赖不冲突。
    implementation(
        fileTree(
            mapOf(
                "dir" to "../android-mobile/third_party/hgtv_media3_dependencies",
                "include" to listOf("guava-*.jar", "failureaccess-*.jar"),
            ),
        ),
    )
    // 只复用锁定的 Media3 1.5.1 AAR 与其非 AndroidX 传递依赖。
    // 旧构建脚本里连带下载的 kotlin-stdlib 1.8 / lifecycle 2.3.1 / androidx.core 1.8
    // 会与 Kotlin 2.5 + activity-compose 1.13 冲突，改由 Gradle 解析新版。
    implementation(
        fileTree(
            mapOf(
                "dir" to "../android-mobile/third_party/hgtv_media3_dependencies",
                "include" to listOf("media3-*.aar"),
            ),
        ),
    )
}
