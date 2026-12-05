import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

// KMP. commonMain holds the pure bits (Outcome/DexxiconError, htmlToPlainText,
// DexxiconDispatcher). androidMain keeps the Android-only crash reporting + the
// javax.inject qualifier annotations; the Hilt @Module that provides the dispatchers
// moved to :app (Hilt modules compile only where the components are).
kotlin {
    android {
        namespace = "net.dexxicon.reader.core.common"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 29
        // Match the rest of the project — the AGP KMP plugin otherwise targets the
        // running JDK (25), which can't be inlined into the target-17 modules.
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        // commonTest runs here as plain host unit tests (issue #465's panel finder), and as
        // iosSimulatorArm64Test on a Mac.
        withHostTestBuilder {}.configure {}
    }
    // No jvm() target: every consumer takes the Android or iOS variant, and Logger and
    // currentTimeMillis have no plain-JVM actuals.
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:model"))
        }
        androidMain.dependencies {
            implementation(libs.hilt.android)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
