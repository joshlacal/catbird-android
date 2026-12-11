# Android Catbird Implementation Plan

> **Historical design.** This document records the migration to the shared messaging core. For the current Android modules, native bundle and account setup, use the [Android guide](README.md).

## Executive Summary

This document outlines a comprehensive, production-ready implementation plan for adapting the Jetchat Android sample app into a full-featured Bluesky client with MLS encryption, mirroring the iOS Catbird architecture. The implementation leverages:

- **Petrel Kotlin client** (AT Protocol networking)
- **`catbird-mls` Rust crate with UniFFI Kotlin bindings** (MLS encryption)
- **iOS reference implementation** (16,460 lines of production-ready MLS services)

> Note: the canonical Android MLS regeneration workflow is now documented in
> `catbird-mls/ANDROID_BUILD_GUIDE.md`. The current monorepo path is
> `catbird-mls/build-android.sh` → `catbird-mls/build/android/mlsffi/` →
> `android/Catbird/mlsffi/`, with Kotlin bindings in `blue.catbird.mls` and
> native libraries named `libcatbird_mls.so`.

## 1. UniFFI Kotlin Binding Generation

### 1.1 Canonical local workflow

The monorepo now uses a single local regeneration path:

```bash
cd catbird-mls
./build-android.sh
```

That script is the source of truth for Android MLS artifacts. It:

1. Detects the Android NDK (or honors `ANDROID_NDK_HOME` / `ANDROID_NDK_ROOT`)
2. Builds `libcatbird_mls.so` for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`
3. Runs UniFFI using `catbird-mls/uniffi.toml`
4. Stages the canonical Android output under `catbird-mls/build/android/mlsffi/`
5. Syncs generated Kotlin and JNI libs into `android/Catbird/mlsffi/`
6. Cleans legacy top-level Android staging directories from previous workflows

The Android-facing wrapper is:

```bash
cd android/Catbird/mlsffi
./regenerate.sh
```

### 1.2 Canonical UniFFI seam

The Kotlin UniFFI settings live in `catbird-mls/uniffi.toml`:

```toml
[bindings.kotlin]
package_name = "blue.catbird.mls"
cdylib_name = "catbird_mls"
```

The Android seam contract is therefore:

- Kotlin package: `blue.catbird.mls`
- Native library name: `libcatbird_mls.so`
- Generated Kotlin entrypoint: `blue/catbird/mls/catbird_mls.kt`
- Android consumer module: `android/Catbird/mlsffi`

### 1.3 Android library module structure

```text
android/
└── Catbird/
    ├── app/
    ├── mlsffi/
    │   ├── build.gradle.kts
    │   ├── regenerate.sh
    │   └── src/main/
    │       ├── kotlin/blue/catbird/mls/catbird_mls.kt
    │       └── jniLibs/
    │           ├── arm64-v8a/libcatbird_mls.so
    │           ├── armeabi-v7a/libcatbird_mls.so
    │           ├── x86_64/libcatbird_mls.so
    │           └── x86/libcatbird_mls.so
    └── settings.gradle.kts
```

`android/Catbird/mlsffi/build.gradle.kts` is aligned to that output by using:

```kotlin
android {
    namespace = "blue.catbird.mls"

    defaultConfig {
        minSdk = 26
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }
    }

    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/kotlin")
            jniLibs.srcDirs("src/main/jniLibs")
        }
    }
}
```

The root Android settings include the module locally:

```kotlin
rootProject.name = "Catbird"
include(":app")
include(":mlsffi")
```

---

## 2. Petrel Kotlin Compilation & Integration

### 2.1 Build Verification

**Petrel Build Check Script** (`Petrel/verify-kotlin-build.sh`):
```bash
#!/bin/bash
set -e

cd "$(dirname "$0")/petrel-kotlin"

echo "Checking Petrel Kotlin build..."

# Clean build
./gradlew clean build

# Verify JAR output
if [ -f "build/libs/petrel-kotlin-0.1.0.jar" ]; then
  echo "✅ Petrel Kotlin JAR built successfully"
  ls -lh build/libs/
else
  echo "❌ Build failed - JAR not found"
  exit 1
fi

# Run tests
./gradlew test

echo "✅ Petrel Kotlin verified"
```

**Identified Issues:**
Based on the `build.gradle.kts`, the Petrel Kotlin client uses:
- Kotlin 1.9.22
- Kotlinx Serialization
- Ktor 3.0.2 (HTTP client)
- Coroutines 1.9.0

**No apparent issues**, but needs verification of:
1. Generated Lexicon models exist
2. OAuth/auth implementation
3. ATProtoClient actor equivalent

### 2.2 Dependency Management

**Add Petrel to App Module** (`android/Catbird/app/build.gradle.kts`):
```kotlin
dependencies {
    // Existing dependencies...

    // Petrel AT Protocol client
    implementation(project(":petrel"))

    // Petrel transitive dependencies (if needed)
    implementation("io.ktor:ktor-client-android:3.0.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}
```

### 2.3 Integration into Android Project

**Petrel Module Setup:**
```
android/Catbird/
├── petrel/                          # Symlink or copied module
│   ├── src/
│   │   └── main/
│   │       └── kotlin/
│   │           └── com/atproto/
│   │               ├── client/
│   │               │   ├── ATProtoClient.kt
│   │               │   ├── AuthService.kt
│   │               │   └── NetworkService.kt
│   │               └── generated/lexicons/
│   └── build.gradle.kts
└── settings.gradle.kts
```

**Option 1: Symlink** (preferred for monorepo):
```bash
cd android/Catbird
ln -s ../../Petrel/petrel-kotlin petrel
```

**Option 2: Gradle Composite Build** (`settings.gradle.kts`):
```kotlin
includeBuild("../../Petrel/petrel-kotlin") {
    dependencySubstitution {
        substitute(module("com.atproto:petrel-kotlin"))
            .using(project(":"))
    }
}
```

---

## 3. MLS Service Layer Architecture

### 3.1 Kotlin Class Structure (Mirroring iOS)

#### 3.1.1 MLSClient (Equivalent to Swift MLSClient.swift)

**File:** `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSClient.kt`

```kotlin
package blue.catbird.services.mls

import android.content.Context
import android.util.Log
import blue.catbird.mls.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import android.util.Base64

/**
 * Kotlin equivalent of iOS MLSClient.swift
 *
 * Manages UniFFI MLSContext instances with per-user isolation.
 * Uses Kotlin Coroutines instead of Swift Actors for thread safety.
 *
 * Key differences from iOS:
 * - Uses Mutex for synchronization (instead of Swift Actor)
 * - Android-specific storage paths (Context.filesDir)
 * - Lifecycle tied to Android Application class
 */
class MLSClient private constructor(
    private val applicationContext: Context
) {
    companion object {
        private const val TAG = "MLSClient"

        @Volatile
        private var instance: MLSClient? = null

        fun getInstance(context: Context): MLSClient {
            return instance ?: synchronized(this) {
                instance ?: MLSClient(context.applicationContext).also { instance = it }
            }
        }
    }

    // Per-user MLS contexts (same pattern as iOS)
    private val contexts = mutableMapOf<String, MlsContext>()
    private val contextMutex = Mutex()

    // MLS API client for server operations
    private var apiClient: MLSAPIClient? = null
    private var deviceManager: MLSDeviceManager? = null

    init {
        Log.i(TAG, "MLSClient initialized with per-user context isolation")
    }

    /**
     * Configure with API client (Phase 3/4)
     */
    fun configure(apiClient: MLSAPIClient, atProtoClient: ATProtoClient) {
        this.apiClient = apiClient
        this.deviceManager = MLSDeviceManager(
            apiClient = atProtoClient,
            mlsAPIClient = apiClient,
            mlsClient = this
        )
        Log.i(TAG, "MLSClient configured with API client and device manager")
    }

    /**
     * Normalize user DID to ensure consistent context lookup
     */
    private fun normalizeUserDID(userDID: String): String {
        return userDID.trim()
    }

    /**
     * Get or create context for user (with Mutex instead of Actor)
     */
    private suspend fun getContext(userDID: String): MlsContext = contextMutex.withLock {
        val normalized = normalizeUserDID(userDID)

        contexts[normalized] ?: run {
            Log.d(TAG, "Creating new MLS context for: ${normalized.take(20)}...")
            createContext(normalized).also { contexts[normalized] = it }
        }
    }

    /**
     * Create context with Android-specific storage path
     */
    private fun createContext(userDID: String): MlsContext {
        val mlsDir = File(applicationContext.filesDir, "mls-state")
        mlsDir.mkdirs()

        val didHash = userDID.toByteArray()
            .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP) }
            .replace("/", "_")
            .replace("+", "-")
            .replace("=", "")
            .take(64)

        val storagePath = File(mlsDir, "$didHash.db").absolutePath
        Log.i(TAG, "Using SQLite storage at: $storagePath")

        return try {
            MlsContext.newWithStorage(storagePath).also {
                // Set logger
                it.setLogger(MLSLoggerImplementation())

                // Set epoch secret storage
                it.setEpochSecretStorage(MLSEpochSecretStorageBridge(applicationContext))

                Log.i(TAG, "Created MlsContext with SQLite storage")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create context with storage, using memory", e)
            MlsContext()
        }
    }

    // MARK: Group Management (mirrors iOS API)

    /**
     * Create a new MLS group using bare DID as credential identity
     */
    suspend fun createGroup(
        userDID: String,
        configuration: MLSGroupConfiguration = MLSGroupConfiguration.default()
    ): ByteArray {
        Log.i(TAG, "createGroup START - user: ${userDID.take(20)}")

        val context = getContext(userDID)

        // Check bundle count before group creation
        val bundleCount = try {
            context.getKeyPackageBundleCount()
        } catch (e: Exception) {
            0u
        }
        Log.d(TAG, "Bundle count BEFORE group creation: $bundleCount")

        if (bundleCount == 0u) {
            Log.e(TAG, "CRITICAL: Context has 0 bundles before group creation!")
        }

        val identityBytes = userDID.toByteArray()
        val result = try {
            context.createGroup(identityBytes, configuration.toFFI())
        } catch (e: MlsError) {
            Log.e(TAG, "createGroup FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "createGroup SUCCESS - ID: ${result.groupId.toHex().take(16)}")
        return result.groupId
    }

    /**
     * Join an existing group using a welcome message
     */
    suspend fun joinGroup(
        userDID: String,
        welcome: ByteArray,
        identity: String = userDID,
        configuration: MLSGroupConfiguration = MLSGroupConfiguration.default()
    ): ByteArray {
        Log.i(TAG, "joinGroup START - user: ${userDID.take(20)}, identity: ${identity.take(30)}")

        val context = getContext(userDID)
        val identityBytes = identity.toByteArray()

        val result = try {
            context.processWelcome(welcome, identityBytes, configuration.toFFI())
        } catch (e: MlsError) {
            Log.e(TAG, "joinGroup FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "joinGroup SUCCESS - ID: ${result.groupId.toHex().take(16)}")
        return result.groupId
    }

    /**
     * Add members to an existing group
     */
    suspend fun addMembers(
        userDID: String,
        groupId: ByteArray,
        keyPackages: List<ByteArray>
    ): AddMembersResult {
        Log.i(TAG, "addMembers START - groupId: ${groupId.toHex().take(16)}, packages: ${keyPackages.size}")

        if (keyPackages.isEmpty()) {
            Log.e(TAG, "addMembers FAILED: No key packages provided")
            throw MLSError.OperationFailed
        }

        val context = getContext(userDID)
        val keyPackageData = keyPackages.map { KeyPackageData(it) }

        val result = try {
            context.addMembers(groupId, keyPackageData)
        } catch (e: MlsError) {
            Log.e(TAG, "addMembers FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "addMembers SUCCESS - commit: ${result.commitData.size} bytes, welcome: ${result.welcomeData.size} bytes")
        return result
    }

    /**
     * Encrypt a message for the group
     */
    suspend fun encryptMessage(
        userDID: String,
        groupId: ByteArray,
        plaintext: ByteArray
    ): EncryptResult {
        Log.i(TAG, "encryptMessage START - groupId: ${groupId.toHex().take(16)}, size: ${plaintext.size} bytes")

        val context = getContext(userDID)

        val result = try {
            context.encryptMessage(groupId, plaintext)
        } catch (e: MlsError) {
            Log.e(TAG, "encryptMessage FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "encryptMessage SUCCESS - ciphertext: ${result.ciphertext.size} bytes")
        return result
    }

    /**
     * Decrypt a message from the group
     */
    suspend fun decryptMessage(
        userDID: String,
        groupId: ByteArray,
        ciphertext: ByteArray,
        conversationID: String,
        messageID: String
    ): DecryptResult {
        Log.i(TAG, "decryptMessage START - groupId: ${groupId.toHex().take(16)}, messageID: $messageID")

        val context = getContext(userDID)

        return try {
            val result = context.decryptMessage(groupId, ciphertext)
            Log.i(TAG, "Decrypted ${result.plaintext.size} bytes")

            // TODO: Cache plaintext to database

            result
        } catch (e: MlsError) {
            val errorMessage = when (e) {
                is MlsError.DecryptionFailed -> e.message
                is MlsError.OpenMlsError -> e.message
                is MlsError.InvalidInput -> e.message
                else -> e.toString()
            }

            // Detect ratchet state desynchronization
            if (e is MlsError.DecryptionFailed) {
                Log.e(TAG, "RATCHET STATE DESYNC DETECTED: DecryptionFailed")
                throw MLSError.RatchetStateDesync(errorMessage)
            }

            if (errorMessage.contains("ratchet", ignoreCase = true) ||
                errorMessage.contains("InvalidSignature", ignoreCase = true) ||
                errorMessage.contains("SecretReuse", ignoreCase = true)) {
                Log.e(TAG, "RATCHET STATE DESYNC DETECTED: $errorMessage")
                throw MLSError.RatchetStateDesync(errorMessage)
            }

            Log.e(TAG, "Decryption failed: $errorMessage")
            throw MLSError.OperationFailed
        }
    }

    /**
     * Create a key package for this user
     */
    suspend fun createKeyPackage(
        userDID: String,
        identity: String = userDID
    ): ByteArray {
        Log.i(TAG, "createKeyPackage START - user: ${userDID.take(20)}, identity: ${identity.take(30)}")

        val context = getContext(userDID)
        val identityBytes = identity.toByteArray()

        val result = try {
            context.createKeyPackage(identityBytes)
        } catch (e: MlsError) {
            Log.e(TAG, "createKeyPackage FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        // Log bundle count after creation
        val bundleCount = try {
            context.getKeyPackageBundleCount()
        } catch (e: Exception) {
            0u
        }
        Log.d(TAG, "Bundle count after creation: $bundleCount")

        Log.i(TAG, "createKeyPackage SUCCESS - ${result.keyPackageData.size} bytes")
        return result.keyPackageData
    }

    /**
     * Get the current epoch for a group
     */
    suspend fun getEpoch(userDID: String, groupId: ByteArray): Long {
        val context = getContext(userDID)
        return try {
            context.getEpoch(groupId).toLong()
        } catch (e: MlsError) {
            Log.e(TAG, "getEpoch failed: ${e.message}")
            throw MLSError.OperationFailed
        }
    }

    /**
     * Process a commit message
     */
    suspend fun processCommit(
        userDID: String,
        groupId: ByteArray,
        commitData: ByteArray
    ): ProcessCommitResult {
        Log.i(TAG, "processCommit START - groupId: ${groupId.toHex().take(16)}, commit: ${commitData.size} bytes")

        val context = getContext(userDID)

        val result = try {
            context.processCommit(groupId, commitData)
        } catch (e: MlsError) {
            Log.e(TAG, "processCommit FAILED: ${e.message}")
            throw MLSError.OperationFailed
        }

        Log.i(TAG, "processCommit SUCCESS - newEpoch: ${result.newEpoch}")
        return result
    }

    /**
     * Clear all MLS storage for a specific user
     */
    suspend fun clearStorage(userDID: String) {
        val normalized = normalizeUserDID(userDID)
        Log.i(TAG, "Clearing MLS storage for user: $normalized")

        contextMutex.withLock {
            contexts.remove(normalized)
        }

        // Delete SQLite storage file
        val mlsDir = File(applicationContext.filesDir, "mls-state")
        val didHash = normalized.toByteArray()
            .let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP) }
            .replace("/", "_")
            .replace("+", "-")
            .replace("=", "")
            .take(64)

        val storageFile = File(mlsDir, "$didHash.db")
        listOf(storageFile, File("${storageFile.path}-wal"), File("${storageFile.path}-shm")).forEach { file ->
            if (file.exists()) {
                try {
                    file.delete()
                    Log.i(TAG, "Deleted SQLite file: ${file.name}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to delete ${file.name}: ${e.message}")
                }
            }
        }

        Log.i(TAG, "MLS storage cleared for $normalized")
    }
}

/**
 * Helper extension for byte array to hex string
 */
private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/**
 * MLS Group Configuration (mirrors iOS)
 */
data class MLSGroupConfiguration(
    val maxPastEpochs: UInt,
    val outOfOrderTolerance: UInt,
    val maximumForwardDistance: UInt,
    val useCiphertext: Boolean
) {
    companion object {
        fun default() = MLSGroupConfiguration(
            maxPastEpochs = 5u,
            outOfOrderTolerance = 10u,
            maximumForwardDistance = 2000u,
            useCiphertext = true
        )
    }

    fun toFFI() = GroupConfig(
        maxPastEpochs = maxPastEpochs,
        outOfOrderTolerance = outOfOrderTolerance,
        maximumForwardDistance = maximumForwardDistance
    )
}

/**
 * MLS Error types
 */
sealed class MLSError : Exception() {
    object OperationFailed : MLSError()
    data class RatchetStateDesync(override val message: String) : MLSError()
    object ConfigurationError : MLSError()
}
```

This implementation mirrors the iOS MLSClient.swift with key adaptations for Android:

1. **Singleton pattern** instead of Swift's shared static
2. **Mutex for synchronization** instead of Swift Actor
3. **Android-specific storage paths** using `Context.filesDir`
4. **Kotlin coroutines** for async operations
5. **Android logging** with `android.util.Log`

#### 3.1.2 MLSConversationManager

**File:** `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSConversationManager.kt`

High-level coordinator for MLS operations, mirroring iOS `MLSConversationManager.swift`.

**Key Features:**
- **Actor-like Concurrency:** Uses a single-threaded `CoroutineScope` (`Dispatchers.IO.limitedParallelism(1)`) to serialize operations, similar to Swift Actors.
- **State Management:** Exposes `conversations` via `StateFlow` for reactive UI updates.
- **Operation Coordination:** Uses `GroupOperationCoordinator` for per-group serialization and `ConversationProcessingCoordinator` for message processing.
- **Lifecycle Management:** Handles group creation, joining, leaving, and member additions.
- **Message Handling:** Manages encryption/decryption, pending messages, and deduplication.
- **Sync & Recovery:** Handles server synchronization, key package refreshing, and background cleanup.

#### 3.1.3 MLSAPIClient

**File:** `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSAPIClient.kt`

Handles all network communication with the MLS service via the PDS proxy.

**Key Features:**
- **Environment Configuration:** Supports Production and Custom environments.
- **AT Protocol Integration:** Uses Petrel `ATProtoClient` with `atproto-proxy` header for routing.
- **Lexicon Models:** Uses generated `BlueCatbirdMls*` models for type-safe API interaction.
- **Endpoints:**
  - `getConversations`, `createConversation`, `leaveConversation`
  - `addMembers`, `getWelcome`, `confirmWelcome`
  - `getMessages`, `sendMessage`
  - `publishKeyPackage`, `getKeyPackages`
  - `getEpoch`, `getCommits`
- **Resilience:** Implements retry logic for transient errors and handles authentication validation.

### 3.2 Database Architecture

**File:** `android/Catbird/app/src/main/kotlin/blue/catbird/data/local/db/MLSDatabase.kt`

Encrypted local storage using Room and SQLCipher, mirroring iOS GRDB implementation.

**Key Features:**
- **Encryption:** Uses SQLCipher with keys stored in Android Keystore for at-rest encryption.
- **Isolation:** Creates per-user databases based on DID hash to ensure data isolation.
- **Entities:**
  - `ConversationEntity`: Stores group metadata, epoch, and member list.
  - `MessageEntity`: Stores encrypted and decrypted messages.
  - `MemberEntity`: Stores member details.
  - `EpochKeyEntity`: Stores epoch secrets.
- **DAOs:** Provides data access objects for all entities.
- **Type Converters:** Handles `Date` and `ByteArray` conversions.

## 4. UI Layer (ViewModels)

### 4.1 ConversationListViewModel

**File:** `android/Catbird/app/src/main/kotlin/blue/catbird/ui/conversation/ConversationListViewModel.kt`

Manages the conversation list screen.

**Responsibilities:**
- **Data Loading:** Loads conversations from `ConversationRepository` with reactive updates.
- **Real-time Updates:** Subscribes to SSE events via `MLSEventStreamManager`.
- **Actions:** Handles creation, deletion, and refreshing of conversations.
- **State:** Exposes `ConversationListUiState` (Loading, Success, Error).

### 4.2 ConversationDetailViewModel

**File:** `android/Catbird/app/src/main/kotlin/blue/catbird/ui/conversation/ConversationDetailViewModel.kt`

Manages the conversation detail screen (chat view).

**Responsibilities:**
- **Message Loading:** Loads messages with pagination support.
- **Real-time Updates:** Handles incoming messages and typing indicators via SSE.
- **Sending:** Sends messages and handles retries.
- **Typing Indicators:** Manages local and remote typing states.
- **State:** Exposes `ConversationDetailUiState` including message groups and connection status.

### 4.3 MessageComposerViewModel

**File:** `android/Catbird/app/src/main/kotlin/blue/catbird/ui/composer/MessageComposerViewModel.kt`

Manages the message composition area.

**Responsibilities:**
- **Input Handling:** Manages text input and validation.
- **Drafts:** Saves and restores drafts using `SavedStateHandle`.
- **Attachments:** Handles attachment addition and removal (placeholder for future).
- **Sending:** Triggers message sending via repository.
- **State:** Exposes `ComposerUiState` with validation and error info.

## 5. Verification Plan

### 5.1 Automated Tests
- **Unit Tests:**
  - Verify `MLSClient` UniFFI bindings.
  - Test `MLSConversationManager` state transitions.
  - Test `MLSDatabase` encryption and migration.
- **Integration Tests:**
  - Verify `MLSAPIClient` against a mock MLS server.
  - Test end-to-end message flow (encrypt -> send -> receive -> decrypt).

### 5.2 Manual Verification
- **Build:** Verify the app builds successfully with all native libraries.
- **Startup:** Check database creation and key generation.
- **Flows:**
  - Create a new conversation.
  - Send and receive messages.
  - Verify persistence after app restart.
  - Check real-time updates with multiple clients.
