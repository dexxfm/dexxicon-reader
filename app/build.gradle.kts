import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.baselineprofile)
}

apply(from = "$rootDir/gradle/android-common.gradle")

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    // Kotlin package / R / BuildConfig namespace stays; only the install/Play identity changes.
    namespace = "net.dexxicon.reader"
    // issue #811, part 3: the NDK that strips the native libraries when they're packaged (llama.cpp's
    // are about 10x bigger with their symbols). The same one core/llama builds with; without it
    // installed, the libraries go in unstripped (a warning, not a failure).
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.dexxfm.dexxicon_reader"
        versionCode = 69
        versionName = "2.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Fall back to the debug key only for throw-away local `assembleRelease`
            // smoke builds. A *published* APK signed with a different key than the last
            // one forces users to uninstall (wiping all settings) to update — see the
            // taskGraph guard below, which fails any real release packaging without the
            // real keystore unless -PallowUnsignedRelease is passed.
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")

            // Ship symbol tables for the prebuilt .so libs (PDFium, AndroidX) so native
            // crash/ANR traces in Play Vitals are readable. Bundled into the AAB; Play
            // ingests them on upload.
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
        }
    }

    // The GitHub APK is for modern (64-bit ARM) phones only (#619): Google's translation engine
    // is ~16 MB per processor type, and a universal APK carries four copies (102 MB). Splits
    // never touch the Play bundle (Play already sends each phone its own copy), so they're
    // only switched on for `assembleRelease`, which leaves debug builds working on x86_64
    // emulators. Output: app/build/outputs/apk/release/app-arm64-v8a-release.apk.
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { it.substringAfterLast(':') == "assembleRelease" }
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "META-INF/DEPENDENCIES",
            "META-INF/LICENSE*",
        )
        // issue #811, part 3: llama.cpp's OpenCL library links against Khronos's loader, built only
        // to link to; the phone's own libOpenCL.so is the one used (core/llama's manifest).
        jniLibs.excludes += "**/libOpenCL.so"
    }
}

// Guard against shipping a release APK/AAB signed with the debug key. Every published
// build must carry the same signature or an in-place update is impossible and users have
// to uninstall — losing every setting. Fires only when a release packaging/signing task
// is actually scheduled; pass -PallowUnsignedRelease for a local build you won't distribute.
//
// Scoped to :app's own tasks (t.path, not just t.name) — every plain com.android.library
// module (:core:media/:core:reader) has its own harmless
// packageReleaseResources task (AAPT2 resource linking for its Release variant, not signing
// anything) that Gradle schedules as part of ordinary cross-variant graph resolution even
// for a plain `testDebugUnitTest testAndroidHostTest` run — an unqualified name check
// false-positived on those and broke CI's "Unit tests — all modules" step on any machine
// without keystore.properties (i.e. always on Codemagic, since that file is gitignored and
// only the android-release workflow's env group supplies it). Confirmed via
// `./gradlew testDebugUnitTest testAndroidHostTest --dry-run`: no :app:*Release* task is
// scheduled by that run at all, only the other modules' packageReleaseResources — so :app:
// scoping alone fixes the false positive without weakening the real guard.
gradle.taskGraph.whenReady {
    val packagingRelease = allTasks.any { t ->
        val n = t.name
        t.path.startsWith(":app:") && (n.startsWith("package") || n.startsWith("sign")) && n.contains("Release")
    }
    if (packagingRelease &&
        keystoreProps.getProperty("storeFile") == null &&
        !project.hasProperty("allowUnsignedRelease")
    ) {
        throw GradleException(
            "Release packaging needs keystore.properties + the release keystore so every " +
                "published build shares one signature. Without it the APK is debug-signed and " +
                "updating over a real release forces an uninstall, wiping user settings. " +
                "Add the keystore, or pass -PallowUnsignedRelease for a throw-away local build.",
        )
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:network"))
    implementation(project(":core:data"))
    implementation(project(":core:datastore"))
    implementation(project(":core:media"))
    // ServerAuthModule builds NativeAuthApi/TokenManager/ServerRepository directly (moved
    // here from :core:serverapi/:core:data — Hilt can't apply to a KMP module; see
    // ServerAuthModule's doc comment). CredentialStore is TokenManager's constructor param.
    implementation(project(":core:serverapi"))
    implementation(project(":core:security"))
    // DatabaseModule builds DexxiconDatabase directly (moved here from :core:database —
    // Hilt can't apply to a KMP module; see DatabaseModule's doc comment).
    implementation(project(":core:database"))

    implementation(libs.okhttp)
    // NetworkModule (moved here from :core:network — Hilt can't apply to a KMP module)
    // builds the HttpLoggingInterceptor directly, so it needs this on :app's own classpath.
    implementation(libs.okhttp.logging)
    // ServerAuthModule builds the shared :core:serverapi Ktor client with the OkHttp engine.
    implementation(libs.ktor.client.okhttp)
    implementation(libs.coil.network.okhttp)
    // Supplies the AppCompat theme attrs the Cast MediaRouteButton dialogs need.
    implementation(libs.androidx.appcompat)
    // issue #408 — Google Play's own rating popup.
    implementation(libs.play.review.ktx)

    // Phase 4 Stage J (issue #147): feature:servers/catalog/library/settings all became
    // unreachable from :app once Stage I repointed MainActivity at :shared's own App() —
    // that NavHost renders :shared's Home/Library/Settings/Servers/Catalog screens directly,
    // never these modules' own now-orphaned thin-wrapper composables/nav sections. Deleted.
    implementation(project(":feature:reader-epub"))
    implementation(project(":feature:reader-pdf"))
    implementation(project(":feature:reader-comic"))
    implementation(project(":feature:player"))

    // :app hosts :shared's App() directly (MainActivity) — see this file's Stage J comment
    // above for why the old feature:*/thin-wrapper layer is gone.
    implementation(project(":shared"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)
    ksp(libs.kotlin.metadata.jvm)

    implementation(libs.coil.compose)
    // Installs the bundled baseline profile on first run (and keeps it warm).
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}
