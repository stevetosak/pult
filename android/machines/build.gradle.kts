plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "net.tosak.pult.machines"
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
    api(project(":base"))
    api(project(":bridge"))
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.termlib)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
