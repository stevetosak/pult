plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "net.tosak.pult.bridge"
    compileSdk {
        version = release(rootProject.extra["pult.compileSdk"] as Int) {
            minorApiLevel = rootProject.extra["pult.compileSdkMinor"] as Int
        }
    }
    defaultConfig {
        minSdk = rootProject.extra["pult.minSdk"] as Int
    }
}

dependencies {
    api(libs.pult.core) { artifact { type = "aar" } }
    api(libs.serialization.json)
    api(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
