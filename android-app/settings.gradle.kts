pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "KeyboardWander"
include(":ipc-contract")
include(":core-ffi")
include(":pixel-board")
include(":multilingual")
include(":ime")
include(":sherpa-onnx-prebuilt")
include(":offline_ai")
include(":app-settings")
include(":app")
