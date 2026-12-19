import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
}

// Phase 2 Slice 1 (issue #62): the shared Compose Multiplatform UI — app shell + native
// sign-in — wired to the Phase 1 data layer (:core:data/:core:serverapi/:core:security via
// AppContainer, di/AppContainer.kt). commonMain holds the composables and the manual
// (non-Hilt) composition root; androidMain/iosMain each supply the platform primitives
// AppContainer needs (Ktor engine, CredentialStore, the Room database builder).
//
// No `jvm()` target: it was a harmless Phase 0 leftover while :shared only depended on the
// pure-Kotlin :core:model, but :core:security/:core:serverapi/:core:data/:core:database
// (needed from here on) only target androidLibrary + iOS — there's no plain-JVM variant of
// them to resolve against, and nothing in this project ever built or consumed :shared's jvm
// target.

kotlin {
    android {
        namespace = "net.dexxicon.reader.shared"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 29
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        // Plain unit tests live in src/androidHostTest (commonTest runs there too).
        // issue #811 — Android's Log answers nothing there, so code that logs (X-Ray's AI on a bad answer) runs.
        withHostTestBuilder {}.configure { isReturnDefaultValues = true }
    }

    val xcfName = "SharedKit"
    iosArm64 { binaries.framework { baseName = xcfName; isStatic = true } }
    iosSimulatorArm64 { binaries.framework { baseName = xcfName; isStatic = true } }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
            // issue #544 — ServerCheckTest.
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        commonMain.dependencies {
            implementation(project(":core:model"))
            implementation(project(":core:common"))
            implementation(project(":core:network"))
            implementation(project(":core:security"))
            implementation(project(":core:serverapi"))
            implementation(project(":core:database"))
            implementation(project(":core:data"))
            // SyncStateStore (AppContainer's KoSyncRepository/NativeProgressSync, issue #126) —
            // also brings AppPreferencesStore/AndroidDownloadRepository into scope for the
            // androidMain actual below (KMP dependency resolution exposes a dependency's own
            // androidMain declarations to this module's androidMain automatically).
            implementation(project(":core:datastore"))
            // Phase 4 restructure (issue #126) — design tokens, the pill nav bar/rail, and the
            // Book Detail-shared cover/format components now live in one place instead of two
            // copies; see core/designsystem/build.gradle.kts's own doc comment.
            implementation(project(":core:designsystem"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            // Phase 4 (issue #115) — the adaptive nav shell's Home/Library/Settings icons.
            // compose.material3 alone doesn't bundle these (only a handful of glyphs ship
            // there); this is the same extended icon set native's own
            // navigation/TopLevelDestination.kt already draws Icons.Filled.Home/Settings and
            // Icons.AutoMirrored.Filled.LibraryBooks from, so both platforms render the
            // identical glyph.
            implementation(libs.compose.material.icons.extended)
            // Common BackHandler (closes the full-screen cover viewer on both platforms).
            implementation(libs.compose.ui.backhandler)
            implementation(libs.navigation.compose.multiplatform)
            implementation(libs.kotlinx.serialization.json)
            // issue #266 — the Highlights list's "Sep 20, 2026" dates, in the device's time zone.
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.ktor.client.core)
            // Pkce (Slice 2, issue #70) — pure-Kotlin SHA-256 + secure random, works
            // identically on Android and iOS. See the libs.versions.toml doc comment.
            implementation(libs.kotlincrypto.hash.sha2)
            implementation(libs.kotlincrypto.random)
            // Cover images (issue #78) — the Ktor fetcher reuses AppContainer's own
            // authenticated HttpClient rather than a second, unauthenticated one.
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
            // issue #811 — X-Ray keeps what it found about a book in a file, written and read as a
            // stream: a long book's file is many megabytes.
            implementation(libs.okio)
            implementation(libs.kotlinx.serialization.json.okio)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.okhttp)
            // issue #628 — automatic backups, and Google Drive sign-in through Play services.
            implementation(libs.androidx.work.runtime.ktx)
            implementation(libs.play.services.auth)
            // issue #619 — translation on the phone, in the EPUB reader's look-up sheet.
            implementation(libs.mlkit.translate)
            // issue #811 — X-Ray reads the book with Gemini Nano where the phone has it.
            implementation(libs.mlkit.genai.prompt)
            // issue #811, part 3 — llama.cpp for the downloaded model, on phones without Gemini Nano.
            implementation(project(":core:llama"))
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.truth)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}
