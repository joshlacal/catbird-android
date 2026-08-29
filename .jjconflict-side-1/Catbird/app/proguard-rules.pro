# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# General optimizations
-optimizationpasses 5
-dontusemixedcaseclassnames
-dontskipnonpubliclibraryclasses
-verbose

# Preserve source file and line number information for better crash logs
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

# Keep all Compose classes
-keep class androidx.compose.** { *; }
-keep interface androidx.compose.** { *; }

# UniFFI Rust bindings
# Keep all generated Kotlin bindings from MLSFFI
-keep class blue.catbird.mls.** { *; }
-keep interface blue.catbird.mls.** { *; }
-keepclassmembers class blue.catbird.mls.** {
    *;
}

# Keep UniFFI callback interfaces
-keep interface uniffi.** { *; }

# JNA (Java Native Access)
# Required for UniFFI Rust bindings
-dontwarn java.awt.*
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** {
    <fields>;
    <methods>;
}

# Keep JNA native methods
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Ktor HTTP Client
-keep class io.ktor.** { *; }
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.atomicfu.**
-dontwarn io.netty.**
-dontwarn com.typesafe.**
-dontwarn org.slf4j.**

# Ktor serialization
-keep class io.ktor.serialization.** { *; }
-keep class io.ktor.client.plugins.** { *; }

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Kotlinx Serialization generated code
-keep,includedescriptorclasses class blue.catbird.**$$serializer { *; }
-keepclassmembers class blue.catbird.** {
    *** Companion;
}
-keepclasseswithmembers class blue.catbird.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Petrel AT Protocol generated models and serializers
-keep class blue.catbird.petrel.** { *; }
-keep interface blue.catbird.petrel.** { *; }
-keepclassmembers class blue.catbird.petrel.** {
    *;
}

# Catbird Brand tokens
-keep class blue.catbird.brand.** { *; }
-keepclassmembers class blue.catbird.brand.** {
    *;
}

# Room Database
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *
-dontwarn androidx.room.paging.**

# Hilt (Dependency Injection)
-keep class dagger.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$ViewComponentBuilderEntryPoint { *; }
-keep class * extends dagger.hilt.internal.GeneratedComponent { *; }

# Keep Hilt generated components
-keep class **_HiltModules { *; }
-keep class **_HiltComponents { *; }
-keep class **_Factory { *; }
-keep class **_MembersInjector { *; }

# Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}

# SQLCipher
-keep class net.sqlcipher.** { *; }
-keep class net.sqlcipher.database.** { *; }

# Timber Logging
-keep class timber.log.** { *; }
-dontwarn org.jetbrains.annotations.**

# Coil Image Loading
-keep class coil.** { *; }
-keep interface coil.** { *; }

# Android Architecture Components
-keep class * extends androidx.lifecycle.ViewModel { *; }
-keep class * extends androidx.lifecycle.AndroidViewModel { *; }

# Kotlin Coroutines
-dontwarn kotlinx.coroutines.**

# Remove Timber logging in release builds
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

# This is generated automatically by the Android Gradle plugin.
-dontwarn org.bouncycastle.jsse.BCSSLParameters
-dontwarn org.bouncycastle.jsse.BCSSLSocket
-dontwarn org.bouncycastle.jsse.provider.BouncyCastleJsseProvider
-dontwarn org.conscrypt.Conscrypt$Version
-dontwarn org.conscrypt.Conscrypt
-dontwarn org.conscrypt.ConscryptHostnameVerifier
-dontwarn org.openjsse.javax.net.ssl.SSLParameters
-dontwarn org.openjsse.javax.net.ssl.SSLSocket
-dontwarn org.openjsse.net.ssl.OpenJSSE

# Ktor: IntellijIdeaDebugDetector references java.lang.management.* which is
# JVM-only; safe to ignore on Android.
-dontwarn java.lang.management.**
-dontwarn io.ktor.util.debug.IntellijIdeaDebugDetector

# AndroidX Baseline Profile & ProfileInstaller
-keep class androidx.profileinstaller.** { *; }
-keep class * extends androidx.profileinstaller.ProfileInstallReceiver
-dontwarn androidx.profileinstaller.**
