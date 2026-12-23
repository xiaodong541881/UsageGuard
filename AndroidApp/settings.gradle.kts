pluginManagement {
    repositories {
        google()
        // repo1.maven.org / repo.maven.apache.org（同一 Cloudflare 前端）大文件下载会卡死 → 改用阿里云 Central 镜像
        maven { url = uri("https://maven.aliyun.com/repository/central") }
        // gradlePluginPortal() 被墙（000），Kotlin/KSP marker 均在 Central 镜像，AGP 在 google()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven { url = uri("https://maven.aliyun.com/repository/central") }
    }
}
rootProject.name = "UsageGuard"
include(":app")
include(":core:adb", ":core:probe")
