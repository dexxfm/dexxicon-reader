import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
}

// KMP. commonMain holds the platform-agnostic pieces: AuthHeaderProvider (Ktor's Url type,
// not OkHttp's), ConnectivityMonitor's expect declaration, and the Ktor HttpClient + auth plugin
// every server call goes through. androidMain keeps AuthInterceptor, PersistentCookieJar,
// ReadiumHttpClient and the DexxiconHttpClient qualifier (real OkHttp Interceptor/CookieJar:
// Readium's own HTTP client needs them), plus ConnectivityMonitor's actual.
// iosMain supplies ConnectivityMonitor's actual. The Ktor engines are made in :app and :shared.
//
// No Hilt/KSP plugin here — the Hilt Gradle plugin refuses to apply to a KMP module at all
// ("can only be applied to an Android project"), so NetworkModule (the @Module with the
// @Provides functions) moved to :app, same as :core:common's DispatchersModule. The
// `@Inject constructor` classes that remain here (AuthInterceptor, PersistentCookieJar,
// ConnectivityMonitor) need no local KSP processing for that — same as :core:common's
// CrashReporter/DiagnosticsArchive — Hilt aggregates modules at :app.
kotlin {
    android {
        // Plain unit tests live in src/androidHostTest (commonTest runs there too).
        withHostTestBuilder {}.configure {}
        namespace = "net.dexxicon.reader.core.network"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 29
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
            // api: AuthHeaderProvider's public interface exposes io.ktor.http.Url, so every
            // consumer (e.g. :core:data's AuthHeaderProviderImpl) needs this type visible too.
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        androidMain.dependencies {
            implementation(project(":core:security"))
            // ProfileSpace (issue #937): each profile has its own cookies.
            implementation(project(":core:common"))
            api(libs.okhttp)
            api(libs.readium.shared)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.hilt.android)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            // issue #507 — HostHealthTest drives the Ktor client against a mock engine.
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
        iosMain.dependencies {
            implementation(libs.connectivity.core)
            implementation(libs.connectivity.apple)
        }
    }
}
