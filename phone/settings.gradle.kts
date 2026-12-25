// Maven Central 对 GitHub Actions 会限流(429)。Gradle 只在 404 时换下一个仓库,限流时不会兜底,
// 所以 CI 上先走 Maven Central 的 GCS 镜像;本机照旧先走 Maven Central,镜像只在找不到时兜底(有的网络连不上 GCS)。
// settings 里 pluginManagement 先于别的块单独求值,两处各自判断。
pluginManagement {
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
    }
}
rootProject.name = "Mika"
include(":core", ":app")

// 和电脑、手表说话用的那一套(AIP v3、A2A、配对、连接路径):三端同一份,在仓库根,不抄
listOf("shared-protocol", "shared-transport").forEach {
    include(":$it")
    project(":$it").projectDir = file("../$it")
}
