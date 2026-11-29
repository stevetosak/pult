plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "net.tosak.pult.base"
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
    api(platform(libs.compose.bom))
    api(libs.compose.material3)
    api(libs.compose.ui)
    api(libs.compose.icons)
    api(libs.navigation.compose)
    implementation(libs.activity.compose)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
