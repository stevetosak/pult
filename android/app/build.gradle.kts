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
        // A release takes both from its tag (scripts/version.sh); a local
        // build keeps these.
        versionCode = providers.environmentVariable("PULT_VERSION_CODE").orNull?.toInt() ?: 1
        versionName = providers.environmentVariable("PULT_VERSION_NAME").orNull ?: "0.1.0"
    }
    buildFeatures {
        compose = true
    }
    // The release key comes from the environment: CI decodes it from its
    // secrets. Without PULT_SIGNING_KEYSTORE the release build is unsigned. A
    // signed build runs with --no-configuration-cache, so the password is
    // never written into the cache.
    val keystore = providers.environmentVariable("PULT_SIGNING_KEYSTORE").orNull
    if (keystore != null) {
        val password = providers.environmentVariable("PULT_SIGNING_PASSWORD").get()
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = password
            keyAlias = "pult"
            keyPassword = password
        }
    }
    buildTypes {
        // The debug build is a separate app, so it installs beside a release
        // without touching the release's data.
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
        }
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
