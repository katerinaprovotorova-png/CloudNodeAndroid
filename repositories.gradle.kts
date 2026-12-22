repositories {
    google()
    mavenCentral()
    maven(url = "https://ads.maven.yandex.net/") {
        content {
            includeGroup("com.yandex.android")
            includeGroupAndSubgroups("com.yandex.ads")
        }
    }
    gradlePluginPortal()
    maven(url = "https://jitpack.io")
}