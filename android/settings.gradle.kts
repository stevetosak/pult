pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        // The Core's Android library, which `make bind` writes. AGP refuses a
        // direct .aar file in a library module, so it comes from a local Maven
        // folder that holds only the artifact.
        maven {
            url = uri("../build/m2")
            metadataSources { artifact() }
            content { includeGroup("pult") }
        }
    }
}

rootProject.name = "pult"
include(":app", ":base", ":bridge", ":machines")
