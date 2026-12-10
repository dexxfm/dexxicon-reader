plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

apply(from = "$rootDir/gradle/android-common.gradle")

android {
    namespace = "net.dexxicon.reader.core.media"
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:network"))
    implementation(project(":core:datastore"))
    api(libs.media3.exoplayer)
    api(libs.media3.session)
    api(libs.media3.common)
    api(libs.media3.cast)
    api(libs.play.services.cast.framework)
    api(libs.androidx.mediarouter)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.core.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    // issue #614 — CastBookPlayerTest runs the Cast player's stand-in on a main looper.
    testImplementation(libs.robolectric)
}
