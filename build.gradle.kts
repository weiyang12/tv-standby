// 顶层构建脚本：只声明插件版本，不做任何实际配置。
plugins {
    id("com.android.application") version "8.2.2" apply false
    id("com.android.library") version "8.2.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
}

// 所有子模块共用的编译参数（体积优化相关开关集中在这里）
tasks.register("cleanAll") {
    dependsOn("clean")
}
