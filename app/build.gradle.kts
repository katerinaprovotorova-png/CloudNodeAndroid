@file:Suppress("UnstableApiUsage")

plugins {
    id("com.android.application")
    id("kotlin-android")
    id("com.google.devtools.ksp")
    id("kotlin-parcelize")
    id("ru.ok.tracer") version "1.6.0"
}

// Явно указываем репозитории, чтобы библиотека гарантированно скачалась
repositories {
    google()
    mavenCentral()
    maven(url = "https://nexus-external.vkteam.ru/repository/maven-tracer-public-exposed")
    maven(url = "https://nexus-external.rustore.ru/repository/maven-rustore-exposed")
    maven(url = "https://ads.maven.yandex.net/")
}

setupApp()

tracer {
    create("defaultConfig") {
        pluginToken = System.getenv("TRACER_PLUGIN_TOKEN") ?: ""
        appToken = System.getenv("TRACER_APP_TOKEN") ?: ""
        uploadMapping = true
        uploadNativeSymbols = true
        uploadRetryCount = 2
    }
}

android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    ksp {
        arg("room.incremental", "true")
        arg("room.schemaLocation", "$projectDir/schemas")
    }
    bundle {
        language {
            enableSplit = false
        }
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
        resValues = true
        aidl = true
    }
    
    namespace = "io.nekohasekai.sagernet"
    
    defaultConfig {
        applicationId = "com.cloudnode.app"
        // Override only for isolated test builds, e.g.
        // ./gradlew assembleStandardRelease -PCLOUDNODE_API_BASE_URL=https://test-api.example
        val cloudNodeApiBaseUrl = providers.gradleProperty("CLOUDNODE_API_BASE_URL")
            .orElse("https://api.cloudnodes.ru:8443")
            .get()
        buildConfigField("String", "CLOUDNODE_API_BASE_URL", "\"$cloudNodeApiBaseUrl\"")
        val cloudNodeBannerAdUnitId = providers.gradleProperty("CLOUDNODE_BANNER_AD_UNIT_ID")
            .orElse("R-M-20422645-1")
            .get()
        val cloudNodeRewardedAdUnitId = providers.gradleProperty("CLOUDNODE_REWARDED_AD_UNIT_ID")
            .orElse("R-M-20422645-2")
            .get()
        buildConfigField("String", "CLOUDNODE_BANNER_AD_UNIT_ID", "\"$cloudNodeBannerAdUnitId\"")
        buildConfigField("String", "CLOUDNODE_REWARDED_AD_UNIT_ID", "\"$cloudNodeRewardedAdUnitId\"")
        buildConfigField("String", "MYTRACKER_SDK_KEY", "\"JGRkkopg0A/W2oleQtGH6t8+HmonGrxT/iug7w8tmFRoa1nJ7NLpG0Hfi+ZPIh3ejqG4NrwU6Wzk2Jb4Nw==\"")
    }
    
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    androidResources {
        generateLocaleConfig = true
    }

    // Принудительно отключаем придирчивую проверку версии Яндекса
    lint {
        disable.add("ObsoleteSdkInt")
    }
}

dependencies {
    implementation(fileTree("libs"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.6.4")
    implementation("androidx.core:core-ktx:1.9.0")
    implementation("androidx.recyclerview:recyclerview:1.3.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.fragment:fragment-ktx:1.5.6")
    implementation("androidx.browser:browser:1.5.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.navigation:navigation-fragment-ktx:2.5.3")
    implementation("androidx.navigation:navigation-ui-ktx:2.5.3")
    implementation("androidx.preference:preference-ktx:1.2.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.work:work-runtime-ktx:2.8.1")
    implementation("androidx.work:work-multiprocess:2.8.1")
    implementation("com.google.android.material:material:1.8.0")
    implementation("com.google.code.gson:gson:2.9.0")
    implementation("com.github.jenly1314:zxing-lite:2.1.1")
    implementation("com.blacksquircle.ui:editorkit:2.6.0")
    implementation("com.blacksquircle.ui:language-base:2.6.0")
    implementation("com.blacksquircle.ui:language-json:2.6.0")
    implementation("com.squareup.okhttp3:okhttp:5.0.0-alpha.3")
    implementation("org.yaml:snakeyaml:1.30")
    implementation("com.github.daniel-stoneuk:material-about-library:3.2.0-rc01")
    implementation("com.jakewharton:process-phoenix:2.1.2")
    implementation("com.esotericsoftware:kryo:5.2.1")
    implementation("com.google.guava:guava:31.0.1-android")
    implementation("org.ini4j:ini4j:0.5.4")
    implementation("com.simplecityapps:recyclerview-fastscroll:2.0.1") {
        exclude(group = "androidx.recyclerview")
        exclude(group = "androidx.appcompat")
    }
    implementation("androidx.room:room-runtime:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("com.github.MatrixDev.Roomigrant:RoomigrantLib:0.3.4")
    ksp("com.github.MatrixDev.Roomigrant:RoomigrantCompiler:0.3.4")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.3")
    
    // Актуальная версия Yandex Mobile Ads SDK
    implementation("com.yandex.android:mobileads:8.8.1")
    // Direct VK banner SDK for the Yandex-failure fallback.
    implementation("com.my.target:mytarget-sdk:5.45.3")
    // Yandex Mediation adapter for VK Ads block 2168217.
    implementation("com.yandex.ads.mediation:mobileads-mytarget:5.51.2.5")

    // MyTracker analytics SDK.
    implementation("com.my.tracker:mytracker-sdk:3.3.+")

    // Tracer: Java/Kotlin crashes, ANR, native crashes and crash-free metrics.
    implementation(platform("ru.ok.tracer:tracer-platform:1.6.0"))
    implementation("ru.ok.tracer:tracer-crash-report")
    implementation("ru.ok.tracer:tracer-crash-report-native")

    // RuStore in-app updates and ratings/reviews.
    implementation(platform("ru.rustore.sdk:bom:2026.12.01"))
    implementation("ru.rustore.sdk:appupdate")
    implementation("ru.rustore.sdk:review")
}
