import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

// Phase 4 restructure (issue #126) — KMP. SyncStateStore (KoSyncRepository/NativeProgressSync's
// "last synced" timestamps, both now commonMain in :core:data) moves to commonMain on
// DataStore's multiplatform Preferences API (androidx.datastore:datastore-preferences-core) —
// its `PreferenceDataStoreFactory.createWithPath` takes an okio.Path file location instead of
// the Android-only `Context.preferencesDataStore` extension, so each platform supplies its own
// producer (androidMain: Context.filesDir; iosMain: NSDocumentDirectory).
//
// AppPreferencesStore, ReaderPreferencesStore and PlayerPreferencesStore (Stage H, issue #145)
// followed the same move once :shared's Book Defaults screens needed to read/write them —
// nothing Android-only remained in any of the three once the DataStore path resolution moved
// behind the same expect/actual as SyncStateStore's.
//
// No Hilt/KSP plugin here — same reason as :core:data: the Hilt Gradle plugin refuses to
// apply to a KMP module. Hilt's :app-level KSP pass still wires up @Inject constructors
// living in androidMain just fine (same as :core:data's androidMain classes today).
kotlin {
    android {
        namespace = "net.dexxicon.reader.core.datastore"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 29
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        withHostTestBuilder {}.configure {}
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:model"))
            implementation(project(":core:common"))
            implementation(libs.androidx.datastore.preferences.core)
            implementation(libs.okio)
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.truth)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
