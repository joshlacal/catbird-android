# Project-specific R8/ProGuard rules for Catbird Android.
# Default rules come from proguard-android-optimize.txt; library-specific rules
# are merged from consumer ProGuard files (Hilt, Room, MLSFFI, etc.).

# Preserve source file and line number information for crash deobfuscation
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep Parcelables
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Keep Serializable classes
-keepnames class * implements java.io.Serializable
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    !private <fields>;
    !private <methods>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# UniFFI callback interfaces (blue.catbird.mls public API is kept by mlsffi/consumer-rules.pro)
-keep interface uniffi.** { *; }

# JNA (Java Native Access) required for UniFFI Rust bindings
-dontwarn java.awt.*
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** {
    <fields>;
    <methods>;
}

# Keep JNI / JNA native methods
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Kotlinx Serialization (conditional rules — library consumer rules in
# kotlinx-serialization-core handle Companion, INSTANCE, and serializer() so
# unused Petrel @Serializable models can be shrunk by R8)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-if @kotlinx.serialization.Serializable class blue.catbird.**
-keep,includedescriptorclasses class <1>$$serializer { *; }

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Database (consumer rules also cover RoomDatabase no-arg constructors)
-keep class * extends androidx.room.RoomDatabase {
    void <init>();
}
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *
-dontwarn androidx.room.paging.**

# Hilt entry points & generated component interfaces
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$ViewComponentBuilderEntryPoint { *; }
-keep class * extends dagger.hilt.internal.GeneratedComponent { *; }
-keep,allowobfuscation,allowshrinking @dagger.hilt.EntryPoint class *
-keep,allowobfuscation,allowshrinking @dagger.hilt.internal.ComponentEntryPoint class *
-keep,allowobfuscation,allowshrinking @dagger.hilt.internal.GeneratedEntryPoint class *
-keep,allowobfuscation,allowshrinking @dagger.hilt.android.EarlyEntryPoint class *

# Kotlin Coroutines service-loader names and atomic updater fields
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**

# Optional transitive JVM/server classes referenced by Ktor & Petrel
-dontwarn kotlinx.atomicfu.**
-dontwarn io.netty.**
-dontwarn com.typesafe.**
-dontwarn org.slf4j.**
-dontwarn org.jetbrains.annotations.**
-dontwarn java.lang.management.**
-dontwarn io.ktor.util.debug.IntellijIdeaDebugDetector
-dontwarn com.sun.net.httpserver.**

# Optional TLS providers referenced by OkHttp / Conscrypt checks
-dontwarn org.bouncycastle.jsse.BCSSLParameters
-dontwarn org.bouncycastle.jsse.BCSSLSocket
-dontwarn org.bouncycastle.jsse.provider.BouncyCastleJsseProvider
-dontwarn org.conscrypt.Conscrypt$Version
-dontwarn org.conscrypt.Conscrypt
-dontwarn org.conscrypt.ConscryptHostnameVerifier
-dontwarn org.openjsse.javax.net.ssl.SSLParameters
-dontwarn org.openjsse.javax.net.ssl.SSLSocket
-dontwarn org.openjsse.net.ssl.OpenJSSE

# Strip verbose/debug/info Timber logs in release builds
-assumenosideeffects class timber.log.Timber {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
}
-assumenosideeffects class timber.log.Timber$Forest {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
}

# AndroidX ProfileInstaller receiver (invoked by ART / Play Store via broadcast)
-keep class * extends androidx.profileinstaller.ProfileInstallReceiver {
    public <init>();
}
-dontwarn androidx.profileinstaller.**
