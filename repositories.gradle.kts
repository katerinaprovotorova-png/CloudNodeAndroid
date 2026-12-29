repositories {
    google()
    mavenCentral()
    exclusiveContent {
        forRepository {
            maven {
                name = "RuStore"
                url = uri("https://nexus-external.rustore.ru/repository/maven-rustore-exposed")
            }
        }
        filter {
            includeGroupByRegex("ru\\.rustore\\.sdk(\\..*)?")
        }
    }
    maven(url = "https://nexus-external.vkteam.ru/repository/maven-tracer-public-exposed")
    maven(url = "https://ads.maven.yandex.net/")
    gradlePluginPortal()
    maven(url = "https://jitpack.io")
}