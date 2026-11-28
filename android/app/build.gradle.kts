plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "net.tosak.pult"
    compileSdk {
        version = release(rootProject.extra["pult.compileSdk"] as Int) {
            minorApiLevel = rootProject.extra["pult.compileSdkMinor"] as Int
        }
    }
    defaultConfig {
        applicationId = "net.tosak.pult"
        minSdk = rootProject.extra["pult.minSdk"] as Int
        targetSdk = rootProject.extra["pult.compileSdk"] as Int
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":base"))
    implementation(project(":bridge"))
    implementation(project(":machines"))
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.fragment.ktx)
    implementation(libs.biometric)
    implementation(libs.lifecycle.process)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
}
