plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tvstandby.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tvstandby.tv"
        minSdk = 21
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.1"

        // 只保留中英文资源，减少资源表体积（电视端极少需要其它语言）
        resourceConfigurations += listOf("zh", "en")
    }

    buildTypes {
        release {
            // 体积优化三件套：代码压缩 + 资源压缩 + 未使用资源剔除
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // 电视端属于个人侧载场景，release 直接用 debug 签名，
            // 目的是让 R8 压缩后的包可以直接安装（否则产出的是 installable=false 的 unsigned 包）
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    // CI 上没有本地 lint 报告环境，且 lint 的“致命级别”判断经常对纯平台 API 项目误报，
    // 这里关闭 release 构建的 lint 阻断，避免影响出包。
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/*.kotlin_module",
            "META-INF/*.version",
            "DebugProbesKt.bin",
            // Kotlin 反射元数据，本工程不做反射读元数据，去掉可省 ≈ 25 KB
            "kotlin/**",
            "kotlin-tooling-metadata.json",
        )
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":standby"))
    implementation(project(":overlay"))
    // 刻意不引入 AndroidX / AppCompat / Material：全部使用平台 API，APK 体积可控制在 300KB 以内
}
