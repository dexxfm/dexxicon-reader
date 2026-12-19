import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
}

apply(from = "$rootDir/gradle/android-common.gradle")

// issue #811, part 3 — llama.cpp for X-Ray's downloaded AI model on Android: llama.cpp v1.2.0,
// built from its pinned source by CMake (src/main/cpp/CMakeLists.txt), with a small JNI wrapper.
//
// The pinned NDK and CMake below aren't part of every machine's Android SDK. Without them this
// module builds no native library, and X-Ray reads the plain way (no AI) on phones without
// Gemini Nano. It's built wherever the pinned NDK is installed, or with
// -Pdexxicon.llamaNative=true (false skips it anywhere). The PR checks don't build it yet: that
// waits for the decision to add the NDK there (it adds minutes to every run).
val llamaNdk = "29.0.14206865"
val llamaCmake = "3.31.6"

val sdkDir: File? = run {
    val local = rootProject.file("local.properties")
    val fromLocal = if (local.exists()) Properties().apply { local.inputStream().use { load(it) } }.getProperty("sdk.dir") else null
    (fromLocal ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))?.let(::File)
}
val nativeBuild: Boolean = providers.gradleProperty("dexxicon.llamaNative").orNull?.toBoolean()
    ?: (sdkDir?.resolve("ndk/$llamaNdk")?.isDirectory == true)

android {
    namespace = "net.dexxicon.reader.core.llama"
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        if (nativeBuild) {
            // 64-bit only: phones with the 6 GB the model needs are 64-bit; x86_64 is for emulators.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_shared")
                }
            }
        }
    }
    if (nativeBuild) {
        ndkVersion = llamaNdk
        externalNativeBuild {
            cmake {
                path("src/main/cpp/CMakeLists.txt")
                version = llamaCmake
            }
        }
    }
}

dependencies {
    testImplementation(libs.junit)
}
