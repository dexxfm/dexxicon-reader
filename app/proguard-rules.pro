# The libraries below bring their own rules (Media3, kotlinx.serialization, Room, Hilt, Compose),
# so this file only adds what nothing else covers. Don't keep a whole library here: it stops R8
# from removing or shortening any of it. `configanalyzer.html`, beside mapping.txt in
# app/build/outputs/mapping/release, shows how much each rule holds on to.

# Readium closes a downloaded book's file through Kotlin reflection on a lazy property
# (`::randomAccessFile.isLazyInitialized`), which needs the class, its metadata and the
# property's type as written.
-keep class org.readium.r2.shared.util.file.FileResource { *; }
-keepnames class org.readium.r2.shared.util.Try

# Readium's ZIP reader makes these with Class.newInstance().
-keepclassmembers class * implements org.readium.r2.shared.util.zip.compress.archivers.zip.ZipExtraField {
    public <init>();
}

# Android may bring the reader back after an app update from a state saved before it, which
# names these classes. Their names have to be the same in every version.
-keepnames class * extends androidx.fragment.app.Fragment
-keepnames class * implements android.os.Parcelable

# Some error messages depend on the name of the error ("…Timeout…"), and the log shows it.
-keepnames class * extends java.lang.Throwable

# junrar (CBR support) logs through slf4j-api with no binding bundled — that's fine.
-dontwarn org.slf4j.**

# issue #456 — Play in-app review (review-ktx, #408) refers to a compile-time-only Play services
# annotation that isn't on the classpath; nothing needs it at run time.
-dontwarn com.google.android.gms.common.annotation.NoNullnessRewrite

# issue #774 — ML Kit (translation, #619) builds itself from "registrars" that it creates by
# reflection from names in the manifest. Its own rule keeps only their names, and R8's full mode
# then drops their constructors and getComponents(), so ML Kit started with nothing in it and the
# first translation crashed. Keep what reflection needs.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    public java.util.List getComponents();
}
