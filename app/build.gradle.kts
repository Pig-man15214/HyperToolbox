plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// v41：版本号不再手写，避免换会话 / 换模型后漏掉「每轮 +1」。
// 历史规律：v34=33/2.22.0-full … v39=38/2.27.0-full；v40 那轮只改了备份逻辑，
// versionCode / versionName 没动 → 安装器显示和 v39 一模一样，分不清装的是哪版。
// 现在：优先读 -PappVersion=N（构建脚本显式传，最稳）；没传就从 out/ 里
// 已有的最大 vN 自动 +1 兜底。versionName 带 .vN 后缀，安装弹窗一眼可辨。
val appVersionOverride = (project.findProperty("appVersion") as String?)?.toIntOrNull()
val builtMax = file("/data/workspace/out").listFiles()
    ?.mapNotNull { f ->
        Regex("""满血工具箱-debug-v(\d+)\.apk""").find(f.name)
            ?.groupValues?.get(1)?.toIntOrNull()
    }?.maxOrNull() ?: 40
val appVer = appVersionOverride ?: (builtMax + 1)

android {
    namespace = "com.hyper.toolbox"
    compileSdk = 35
    buildToolsVersion = "35.0.1" // v66：本机 35.0.0 缺 aapt/zipalign 等 exe，改用已装好的 35.0.1

    defaultConfig {
        applicationId = "com.hyper.toolbox"
        minSdk = 29
        targetSdk = 35          // Android 15
        versionCode = appVer
        versionName = "2.27.0-full.v$appVer"
    }

    // 公开仓库只带「测试签」：signing/hyper-toolbox-test.jks，切勿用于正式分发，
    // 也不要与作者本地固定签名混用（两者证书不同，安装时不能互相覆盖）。
    // 作者本机实际编译时仍使用本地的固定签名 signing/hyper-toolbox.jks。
    signingConfigs {
        create("selfsign") {
            storeFile = file("../signing/hyper-toolbox-test.jks")
            storePassword = "hypertoolbox-test"
            keyAlias = "hypertoolbox"
            keyPassword = "hypertoolbox-test"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("selfsign")
        }
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("selfsign")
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
        resources.excludes += setOf(
            "META-INF/AL2.0",
            "META-INF/LGPL2.1",
            "META-INF/*.kotlin_module"
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    val bom = platform(libs.compose.bom)
    implementation(bom)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation("androidx.compose.foundation:foundation")
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation(libs.coroutines.android)

    // Shizuku：ADB / 无线调试 shell 身份
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // 可选：绕过 hiddenapi 限制（仅在具备 Shizuku / root 时有意义）
    implementation(libs.hiddenapibypass)

    // Google Play 服务：LocationSettingsRequest 的 resolution 对话框，
    // 就是「开启定位」按钮弹出的那个「位置信息精确度」确认框。
    // 无 GMS 的设备会走 try/catch 降级到 ACTION_LOCATION_SOURCE_SETTINGS。
    implementation("com.google.android.gms:play-services-location:21.3.0")

    // Dhizuku 官方客户端。
    // 必须引入：它的 AAR Manifest 自带 com.rosan.dhizuku.permission.API 声明和
    // <queries>，本应用才会出现在 Dhizuku「应用管理」里，且 Android 11+ 能看到
    // Dhizuku 的 provider / 授权 Activity。光反射探测不会让服务端登记本应用。
    // 选 2.5.4：init/requestPermission/binderWrapper/setDelegatedScopes 全都有，
    // 且 aar-metadata 的 minCompileSdk=1，能在 compileSdk 35 下编过。
    // 2.6.0 要求 SDK 37、2.7.0 要求 SDK 36，都需要换 AGP + 下载新 platform。
    implementation("io.github.iamr0s:Dhizuku-API:2.5.4")
}
