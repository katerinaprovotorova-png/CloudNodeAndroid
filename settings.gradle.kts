pluginManagement {
    repositories {
        maven { url = uri("https://nexus-external.vkteam.ru/repository/maven-tracer-public-exposed") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

include(":app")
rootProject.name = "NB4A"
