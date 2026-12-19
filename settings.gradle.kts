pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ds-on-andr"

// 纯 Kotlin 领域与多智能体运行时模块，不依赖 Android SDK 即可编译与单测
include(":core")

// 仅当本机或 CI 配置了 Android SDK 时纳管 Android 宿主模块
val hasAndroidSdk = !System.getenv("ANDROID_HOME").isNullOrBlank() ||
    !System.getenv("ANDROID_SDK_ROOT").isNullOrBlank() ||
    file("local.properties").takeIf { it.exists() }?.readText()?.contains("sdk.dir=") == true

if (hasAndroidSdk) {
    include(":app")
}
