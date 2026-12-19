plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
}

// issue #708 — fails when a Kotlin file imports something it doesn't use; the compiler doesn't
// report those. `./gradlew checkUnusedImports`, also run on every pull request. The rule is picked
// in .editorconfig. `-Pfix` removes the imports instead of failing.
val ktlint = configurations.create("ktlint") {
    isCanBeConsumed = false
    attributes {
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(TargetJvmEnvironment.STANDARD_JVM))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
    }
}

dependencies { ktlint(libs.ktlint.cli) }

tasks.register<JavaExec>("checkUnusedImports") {
    group = "verification"
    description = "Fails when a Kotlin file has unused imports (-Pfix removes them)."
    val sources = fileTree(rootDir) {
        include("**/src/**/*.kt", "**/*.gradle.kts")
        // issue #811: llama.cpp's fetched source (Android .cxx, the iPhone's core/llama/llama.cpp) isn't ours.
        exclude("**/build/**", ".claude/**", ".gradle/**", "**/.cxx/**", "core/llama/llama.cpp/**")
    }
    classpath = ktlint
    mainClass = "com.pinterest.ktlint.Main"
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(".editorconfig")
    if (providers.gradleProperty("fix").isPresent) {
        args("--format")
    } else {
        // The report file only tells Gradle the check passed for these files, so it can be skipped.
        val report = layout.buildDirectory.file("reports/unused-imports.txt")
        outputs.file(report)
        doLast { report.get().asFile.writeText("No unused imports.\n") }
    }
    // The exact files, by standard input: ktlint's own patterns skip everything below a folder whose
    // name starts with a dot, such as a worktree in .claude.
    args("--relative", "--patterns-from-stdin=|")
    val root = rootDir
    doFirst {
        val paths = sources.files.joinToString("|") { it.relativeTo(root).invariantSeparatorsPath }
        standardInput = paths.byteInputStream()
    }
}
