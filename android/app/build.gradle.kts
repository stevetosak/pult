import groovy.json.JsonSlurper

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
        resValues = true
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
            firebaseValues("net.tosak.pult.debug").forEach { (name, value) -> resValue("string", name, value) }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
        }
    }
}

/**
 * Spike: the strings FirebaseInitProvider reads at the app's start, from the
 * Firebase project's google-services.json. The file stays outside the
 * repository (PULT_PUSH_CONFIG names another place); without it the app
 * builds and runs, and Firebase is off.
 */
fun firebaseValues(packageName: String): Map<String, String> {
    val path = providers.environmentVariable("PULT_PUSH_CONFIG").orNull
        ?: "${System.getProperty("user.home")}/.config/pult-push/google-services.json"
    val text = providers.fileContents(layout.projectDirectory.file(path)).asText.orNull ?: return emptyMap()
    val config = JsonSlurper().parseText(text) as Map<*, *>
    val project = config["project_info"] as Map<*, *>
    val client = (config["client"] as List<*>).map { it as Map<*, *> }.first {
        val info = it["client_info"] as Map<*, *>
        (info["android_client_info"] as Map<*, *>)["package_name"] == packageName
    }
    val key = (client["api_key"] as List<*>).first() as Map<*, *>
    return mapOf(
        "google_app_id" to (client["client_info"] as Map<*, *>)["mobilesdk_app_id"] as String,
        "google_api_key" to key["current_key"] as String,
        "gcm_defaultSenderId" to project["project_number"] as String,
        "project_id" to project["project_id"] as String,
    )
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
    debugImplementation(libs.firebase.messaging)
    testImplementation(libs.junit)
}
