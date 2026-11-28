plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// The Android SDK levels come from ../toolchain.env, the one place that pins
// them for the Core's bind as well (make bind).
val toolchain: Map<String, String> = file("../toolchain.env").readLines()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .associate { it.substringBefore("=") to it.substringAfter("=") }
val platform = Regex("""android-(\d+)(?:\.(\d+))?""").matchEntire(toolchain.getValue("ANDROID_PLATFORM"))
    ?: error("toolchain.env: ANDROID_PLATFORM is not android-<api>[.<minor>]")
extra["pult.compileSdk"] = platform.groupValues[1].toInt()
extra["pult.compileSdkMinor"] = platform.groupValues[2].ifEmpty { "0" }.toInt()
extra["pult.minSdk"] = toolchain.getValue("ANDROID_MIN_API").toInt()
