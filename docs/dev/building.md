# Building from source

## Android

### Requirements

- JDK 17 or later (the Android Studio JBR works)
- Android SDK, platform 37, build-tools 36

`gradle.properties` sets `org.gradle.java.home` to the Android Studio JBR path on the Windows
development machine. On any other machine, or with a different JDK location, override it in your
own `~/.gradle/gradle.properties`, which takes precedence, rather than editing the committed
file:

```properties
org.gradle.java.home=/path/to/your/jdk-17-or-newer
```

### Build and test

```bash
./gradlew :app:assembleDebug
./gradlew testDebugUnitTest testAndroidHostTest jvmTest
./gradlew :app:lintDebug
```

Use `.\gradlew.bat` on Windows. Multiplatform modules keep their tests in `src/commonTest`,
`src/androidHostTest` or `src/jvmTest`; Android-only modules use `src/test`.

### Release builds

Release signing reads an untracked `keystore.properties` and its keystore. Without them
`assembleRelease` and `bundleRelease` fail, so that nothing published is signed with a different
key. For a local build you won't distribute, add `-PallowUnsignedRelease`, which signs with the
debug key.

```bash
./gradlew :app:assembleRelease   # signed APK for 64-bit ARM phones: app-arm64-v8a-release.apk
./gradlew :app:bundleRelease     # app bundle for Play Console
```

The release steps, including the store uploads, are in
[`.claude/commands/release.md`](../../.claude/commands/release.md).

## iOS

Needs a Mac with Xcode and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

1. Create `local.properties` in the repository root with `sdk.dir=` pointing at an Android SDK.
2. Run `xcodegen generate` in `iosApp/`. It first downloads llama.cpp's pinned source into
   `core/llama/llama.cpp` (X-Ray's AI model; `tools/llama/fetch_llama_cpp.sh`).
3. Copy `iosApp/Package.resolved` into
   `iosApp/Dexxicon.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/`.
4. Open `Dexxicon.xcodeproj` and build. The build compiles the shared Kotlin framework itself.

The first build downloads Kotlin/Native, so it is slow.

## Cloud backups

WebDAV backups work in every build. Google Drive, OneDrive and iCloud need the app registered
with Google, Microsoft and Apple; until then Settings › Backup lists each as "Not set up in this
version of the app yet". All the values go in
`core/serverapi/src/commonMain/kotlin/net/dexxicon/reader/core/serverapi/backup/CloudBackupApis.kt`.
Nothing else in the code needs changing; no client secret is used anywhere.

| Value | Where it comes from |
|---|---|
| `GoogleDriveOAuth.ANDROID_CLIENT_ID` | Google Cloud console, with the **Google Drive API** turned on. OAuth client of type *Android* for package `com.dexxfm.dexxicon_reader` with the release key's SHA-1, and a second one for `com.dexxfm.dexxicon_reader.debug` with the debug key's SHA-1. Paste either client ID: Play services matches the app by package and key, so the value only marks Google Drive as set up. |
| `GoogleDriveOAuth.IOS_CLIENT_ID` | Same project: OAuth client of type *iOS* for bundle ID `net.dexxicon.reader`. The sign-in comes back on the reversed client ID, which the system sign-in sheet catches, so no URL type is needed in `Info.plist`. |
| `OneDriveOAuth.CLIENT_ID` | Microsoft Entra admin center › App registrations: accounts in any organizational directory and personal Microsoft accounts. Platform *Mobile and desktop applications* with the redirect URI `dexxicon://onedrive-backup`; *Allow public client flows* on; delegated Microsoft Graph permissions `Files.ReadWrite.AppFolder` and `offline_access`. Paste the *Application (client) ID*. |
| `ICloudBackup.ENABLED` | `true`: the App ID has iCloud with iCloud Documents (container `iCloud.net.dexxicon.reader`) and the App Store profile was made again with it. The iCloud keys are in `iosApp/Dexxicon/Dexxicon.entitlements`: `com.apple.developer.icloud-container-identifiers` and `com.apple.developer.ubiquity-container-identifiers` (both `iCloud.net.dexxicon.reader`) and `com.apple.developer.icloud-services` (`CloudDocuments`). Turning iCloud off again means removing those keys too; an archive against a profile without iCloud fails (#696). |

The Google consent screen needs the scopes `.../auth/drive.appdata` and `email`; both are
non-sensitive, so no Google verification is needed. None of the three has been tried with a real
account yet: back up and restore with each on Android and iPhone before release.

## Project layout

| Folder | What's in it |
|---|---|
| `app` | The Android app: entry points, Hilt bindings, Android-only integrations |
| `iosApp` | The iOS app: native readers, audio playback, CarPlay |
| `shared` | Screens and navigation shared by both, in Compose Multiplatform |
| `core/*` | Models, networking, server APIs, data, database, settings, design system, media |
| `feature/*` | Android reader, player and annotation integrations |
| `baselineprofile` | Startup profile generation; see [Performance](performance.md) |

Build files are deliberately flat, with no `build-logic` or `buildSrc` convention plugins: with
Gradle 9.6 and AGP 9.4, an included build's precompiled plugins break the type-safe `libs`
version-catalog accessor in the first Android module. Shared Android configuration is in
`gradle/android-common.gradle`.

## Stack

Kotlin Multiplatform 2.4 · Compose Multiplatform · Material 3 · Ktor · Room · DataStore · Coil 3
· Hilt (Android) · Media3 · Readium (Kotlin and Swift toolkits) · Gradle 9.6 with AGP 9.4.
Versions are in `gradle/libs.versions.toml`.

Application ID `com.dexxfm.dexxicon_reader` on Android and `net.dexxicon.reader` on iOS.
Minimum versions: Android 10 (API 29) and iOS 16.

## Contributing

Open an issue first, then branch from `main` as `fix/<issue>-<name>` or
`feature/<issue>-<name>`. Add tests for logic that can be tested without a device, and update the
[docs](../README.md) when behaviour changes. [CLAUDE.md](../../CLAUDE.md) describes the workflow
in full.

Pull requests are built by `.github/workflows/pr-build.yml`. It also keeps the `release/dev`
branch, `main` plus every open pull request; never branch from it or target it.
