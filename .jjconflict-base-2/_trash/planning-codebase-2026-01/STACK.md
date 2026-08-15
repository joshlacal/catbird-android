# Technology Stack

**Analysis Date:** 2026-01-30

## Languages

**Primary:**
- Kotlin 2.0.21 - Main application code, services, and UI
- Java (minimal) - Generated lexicon data classes, legacy interop

**Secondary:**
- Rust (via UniFFI) - MLSFFI native library for MLS encryption (in `mlsffi/` module)

## Runtime

**Environment:**
- Android 8.0 (API 26) minimum - Set via `minSdk` in `gradle/libs.versions.toml`
- Android 15 (API 35) target - Set via `targetSdk`
- Android 15 (API 35) compile - Set via `compileSdk`

**Package Manager:**
- Gradle 8.7.2 - Build tool via Android Gradle Plugin
- Lockfile: `gradle/wrapper/gradle-wrapper.jar` (gradle wrapper present)

**JVM Target:**
- Java 17 - All Kotlin compiled to Java 17 bytecode via `kotlinOptions { jvmTarget = "17" }`
- Desugaring enabled - `com.android.tools:desugar_jdk_libs 2.1.3` for Java 8+ APIs on older Android

## Frameworks

**Core UI:**
- Jetpack Compose 2024.10.01 (BOM) - Modern declarative UI framework
  - Material3 for design system
  - Compose Animation, Foundation, Runtime
  - Compose Icons Extended
  - Layout: `androidx.compose.foundation`

**Dependency Injection:**
- Hilt 2.52 - DI framework for Android/Kotlin
  - Hilt Navigation Compose 1.2.0 - Nav integration
  - Code generation via KSP (Kotlin Symbol Processing)

**Navigation:**
- Jetpack Navigation Compose 2.8.3 - Compose-based navigation

**Persistence:**
- Room 2.6.1 - Local database abstraction with SQLCipher
  - Room Runtime + RoomKtx for coroutines
  - Code generation via KSP

**Background Work:**
- WorkManager 2.9.0 - Background task scheduling
  - Hilt WorkManager integration 1.2.0

**Lifecycle & State:**
- Lifecycle Runtime Compose 2.8.7 - Compose-aware lifecycle
- Lifecycle ViewModel Compose - ViewModel state management
- Activity Compose 1.9.3 - Activity/Compose bridge

**Networking:**
- Ktor Client 3.0.2 - HTTP client library
  - Ktor Android engine - Mobile-optimized HTTP transport
  - Content Negotiation plugin - Automatic serialization
  - Logging plugin - Network debugging
  - HttpTimeout plugin - Request/connection timeouts

**Testing:**
- JUnit 4.13.2 - Unit testing framework
- Espresso 3.6.1 - UI/instrumentation testing
- Compose UI Test 1.7.5 - Compose-specific testing utilities
- Coroutines Test 1.9.0 - Coroutine testing support

**Build/Dev:**
- Kotlin Symbol Processing (KSP) 2.0.21-1.0.28 - Code generation (Hilt, Room)
- Kotlin Serialization Plugin - JSON serialization codegen
- Compose Compiler Plugin 2.0.21 - Compose-specific compilation

## Key Dependencies

**Critical:**
- `net.zetetic:android-database-sqlcipher 4.5.4` - Encrypted SQLite for MLS data at-rest
  - Used in `MLSDatabase.kt` with Android Keystore integration
- `net.java.dev.jna:jna 5.14.0` - Java Native Access for UniFFI Rust bindings
  - Bridges Kotlin to MLSFFI Rust library in `mlsffi/` module

**Infrastructure:**
- `androidx.core:core-ktx 1.15.0` - Android core libraries
- `androidx.appcompat:appcompat 1.7.0` - Backward compatibility
- `com.google.android.material:material 1.12.0` - Material Design components
- `androidx.security:security-crypto 1.1.0-alpha06` - Android Keystore integration for encryption keys

**Serialization & Parsing:**
- `org.jetbrains.kotlinx:kotlinx-serialization-json 1.7.3` - JSON serialization for requests/responses
- Generated lexicon data classes via `petrel-kotlin` module (from Bluesky lexicons)

**Logging:**
- `com.jakewharton.timber:timber 5.0.1` - Logging facade
  - Configured in `CatbirdApplication.kt`
  - Debug tree with line numbers in debug builds
  - Integrates with Ktor via custom Logger implementation

**Images:**
- `io.coil-kt:coil-compose 2.7.0` - Asynchronous image loading for Compose

**Coroutines:**
- `org.jetbrains.kotlinx:kotlinx-coroutines-core 1.9.0` - Async/concurrent operations
- `org.jetbrains.kotlinx:kotlinx-coroutines-android 1.9.0` - Android Dispatchers

**Native Libraries:**
- `mlsffi/` module - Rust FFI bindings for OpenMLS
  - Built separately, produces `.so` native libraries
  - Supports: arm64-v8a, armeabi-v7a, x86_64, x86 ABIs

## Configuration

**Environment:**
- Server defaults to `https://bsky.social` (Bluesky public server)
- MLS environment: Production (`did:web:mls.catbird.blue#atproto_mls`) or custom via `MLSEnvironment`
- Per-user database isolation via userDID (MLS conversations encrypted per-user)

**Build:**
- `gradle/libs.versions.toml` - Version catalogs for all dependencies
- `app/build.gradle.kts` - App module configuration
- `mlsffi/build.gradle.kts` - Rust FFI module configuration
- `gradle.properties` - Gradle daemon settings (2GB heap)

**Debug Configuration:**
- StrictMode enabled in `CatbirdApplication.onCreate()` for debug builds
- Network logging at HEADERS level in debug (via Ktor Logging plugin)
- Timber debug tree logs to Logcat with line numbers

## Platform Requirements

**Development:**
- Android Studio (Gradle build system integrated)
- Java 17 or higher for compilation
- NDK support for building/testing Rust native libraries (in mlsffi)

**Production:**
- Target: Android devices with API 26+
- Deployment: Google Play Store (APK/AAB format)
- Runtime permissions: Network (INTERNET), potentially storage for MLS database
- Hardware-backed keystore for SQLCipher encryption (fallback to software keystore on devices without hardware support)

---

*Stack analysis: 2026-01-30*
