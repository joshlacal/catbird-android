# External Integrations

**Analysis Date:** 2026-01-30

## APIs & External Services

**Bluesky AT Protocol:**
- Bluesky Public Server (bsky.social)
  - SDK/Client: `com.atproto.client.ATProtoClient` (Petrel Kotlin generated client)
  - Auth: Session tokens (access JWT, refresh JWT)
  - Purpose: Authentication, profile data, social graph queries
  - Endpoint base: `https://bsky.social` (configurable)
  - Implementation: `AuthRepository.kt` handles login/session restore

**MLS Service:**
- MLS API Server
  - SDK/Client: `MLSAPIClient.kt` (custom wrapper around ATProtoClient)
  - Service DID: `did:web:mls.catbird.blue#atproto_mls` (production)
  - Auth: ATProto session tokens (DPoP headers if applicable)
  - Purpose: Group creation, message delivery, key package distribution, member management
  - Implementation: Routes through AT Protocol with `atproto-proxy` header for service routing
  - Endpoints used:
    - `blue.catbird.mls.getConversations` - List user's MLS conversations
    - `blue.catbird.mls.getMessages` - Fetch messages in conversation
    - `blue.catbird.mls.sendMessage` - Send encrypted message
    - `blue.catbird.mls.addMembers` - Add members to group
    - `blue.catbird.mls.subscribeConvoEvents` - Real-time events stream
    - `blue.catbird.mls.registerDevice` - Register device for MLS
    - `blue.catbird.mls.deleteDevice` - Unregister device
    - `blue.catbird.mls.getKeyPackages` - Fetch key packages for members
    - `blue.catbird.mls.publishKeyPackagesBatch` - Upload device key packages

## Data Storage

**Databases:**
- Room + SQLCipher (Encrypted SQLite)
  - Connection: `MLSDatabase.kt` with per-user database isolation
  - Client: Room ORM with DAOs
  - Location: App-private database files in Android app sandbox
  - Encryption: SQLCipher with keys stored in Android Keystore
  - Tables:
    - `ConversationEntity` - MLS group metadata
    - `MessageEntity` - Encrypted messages in conversations
    - `MemberEntity` - Group membership info
    - `EpochKeyEntity` - MLS epoch secrets for decryption
  - Database name pattern: `mls_database_[BASE64_USER_DID_HASH].db`
  - Thread-safety: Synchronized singleton per userDID via `DatabaseProvider`

**File Storage:**
- Android App Sandbox (private, encrypted at filesystem level on supported devices)
  - MLS state storage via Room database
  - No cloud sync (local-only for now)

**Caching:**
- Memory cache: MLS contexts in `MLSClient.getInstance()` singleton
- No distributed cache (single-device app)

## Authentication & Identity

**Auth Provider:**
- Custom AT Protocol authentication
  - Implementation: `AuthRepository.kt` handles login flow
  - Method: Username/password → JWT tokens (access + refresh)
  - Storage: Secure via `SessionManager.kt` (implementation details in codebase)
  - Session persistence: Attempted on app startup via `restoreSession()`

**User Identity:**
- Decentralized ID (DID) from AT Protocol
  - Format: `did:plc:...` (example: `did:plc:34x52srgxttjewbke5hguloh`)
  - Used for: MLS group membership, key package ownership, device registration
  - Stored in: Local session manager and Room database

**Device Registration:**
- MLS device management via `MLSDeviceManager.kt`
  - Registers device with MLS service via `blue.catbird.mls.registerDevice`
  - Uploads device key packages for group invitations
  - Tracks device identity for multi-device support

## Monitoring & Observability

**Error Tracking:**
- None detected - Comments suggest Crashlytics could be added
  - Build config checks for production logging setup in `CatbirdApplication.kt`
  - Currently disabled with TODO comments

**Logs:**
- Timber logging framework
  - Debug builds: Log to Logcat with line numbers
  - Release builds: Configured but production tree not implemented
  - HTTP logs: Ktor logging at HEADERS level (debug) / INFO level (release)
  - Rotate logs to Timber in: `CatbirdApplication.initializeLogging()`

## CI/CD & Deployment

**Hosting:**
- Android device/emulator via Android Studio
- No cloud deployment configuration detected

**CI Pipeline:**
- None detected in this Android module
- Build system: Gradle with standard Android build types (debug/release)

**Release Configuration:**
- Signing: Debug keystore configured for development
  - Release signing: TODO in `app/build.gradle.kts` (line 52)
  - Currently falls back to debug keystore for release builds
- Minification: ProGuard enabled in release builds
  - Consumer rules: `mlsffi/consumer-rules.pro`, `app/proguard-rules.pro`

## Environment Configuration

**Required env vars:**
- None hardcoded - Server endpoints are compile-time constants
- AT Protocol server: Configurable via `ATProtoClient(baseUrl: String)` constructor (defaults to `https://bsky.social`)
- MLS service: Configurable via `MLSEnvironment` (Production or Custom DID)

**Runtime Configuration:**
- Default credentials for debug keystore: `android` / `androiddebugkey` / `android` (stored in `debug_2.keystore`)
- Network timeouts via Ktor HttpClient:
  - Connect timeout: 30 seconds
  - Socket timeout: 30 seconds
  - Request timeout: 60 seconds

**Secrets location:**
- Android Keystore for SQLCipher database encryption keys
  - Key alias: `catbird_mls_db_key`
  - Hardware-backed on supported devices, software fallback elsewhere
- Keystore module: `net.zetetic:android-database-sqlcipher` integration in `MLSDatabase.kt`

## Webhooks & Callbacks

**Incoming:**
- Deep link handling in `MainActivity.onNewIntent()` for conversation/profile links
  - Currently parsed but not fully routed (TODO in code)

**Outgoing:**
- MLS event subscriptions via `MLSEventStreamManager.kt`
  - Endpoint: `blue.catbird.mls.subscribeConvoEvents`
  - Maintains cursor for resumable streams on reconnection
  - Real-time message/member update notifications from MLS server

**Background Sync:**
- WorkManager periodic sync job
  - Interval: 15 minutes minimum via `MLSSyncWorker`
  - Constraints: Requires active network connection
  - Automatic retry on failure via WorkManager policies
  - Scheduled in: `CatbirdApplication.scheduleBackgroundSync()`

## Multi-Account & Session Management

**Account Handling:**
- Per-user MLS database isolation via `DatabaseProvider`
  - Each user gets separate encrypted database
  - Database cleared on logout
- Session restore on app launch
  - Attempts to restore authenticated session from storage
  - Falls back to login screen if no session found
- Account switching not fully implemented (TODO in codebase)

## Network Architecture

**HTTP Client:**
- Ktor Client 3.0.2 with Android engine
  - Uses system proxy settings
  - Automatic redirect handling
  - JSON serialization via kotlinx.serialization
- User agent header: `Catbird/{VERSION_NAME} (Android)`

**AT Protocol Proxy:**
- MLS requests routed via `atproto-proxy` header
  - Value: MLS service DID (`did:web:mls.catbird.blue#atproto_mls`)
  - Allows MLS service to handle requests sent to PDS (bsky.social)

---

*Integration audit: 2026-01-30*
