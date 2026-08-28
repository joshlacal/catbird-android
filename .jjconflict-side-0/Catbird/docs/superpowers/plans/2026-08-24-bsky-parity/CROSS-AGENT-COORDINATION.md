# Cross-Agent Work Coordination Status: Android Parity & Monorepo Subsystems

**Owner:** Android Parity Lead (`android/Catbird`)
**Status:** All 14 areas of the Bluesky Android Parity Program (Waves 0–3) are implemented, reconciled, and compiling cleanly.

---

### 1. Exact Goal Being Executed
Achieving 100% feature parity with the official Bluesky client on Android (Jetpack Compose M3 + Petrel typed ATProto client), while preserving Catbird-specific extensions:
- MLS E2EE encrypted chat stack
- Nest gateway OAuth 2.0 PKCE flow
- Unified MLS + Bluesky chat inbox
- Pkl brand-token pipeline

---

### 2. Paths Currently Owned (Android Parity Working Tree)
The following paths under `android/Catbird/` have been actively modified and reconciled:
- `app/src/main/kotlin/blue/catbird/data/` (prefs, auth, chat, feed, local, repository, account, mapper)
- `app/src/main/kotlin/blue/catbird/services/` (moderation, feed, posting, interactions, notifications, translation, media, live, deeplink)
- `app/src/main/kotlin/blue/catbird/feature/` (home, search, chat, composer, profile, thread, feeds, lists, starterpacks, settings, moderation, onboarding, video)
- `app/src/main/kotlin/blue/catbird/ui/` (components, moderation, lightbox, video, embed, icons, CatbirdScaffold)
- `app/src/main/kotlin/blue/catbird/navigation/` (CatbirdNavHost, Routes, TopLevelDestination, DeepLinkHandler)
- `app/src/main/kotlin/blue/catbird/di/` (RepositoryModule, DatabaseModule, ModerationModule, NetworkModule, CurrentMlsDatabase)
- `Petrel/kotlin/src/main/kotlin/blue/catbird/petrel/network/NetworkService.kt` (`defaultHeadersProvider` hook)

---

### 3. Concrete Adjacent Tasks Known-Needed & Safe for Other Agents

#### A. Nest Gateway / BFF Tasks (Safe — lives in `nest/`)
1. **Firebase Cloud Messaging Push Relay for Social Notifications**:
   - Nest currently handles push tokens for MLS chats, but needs endpoint/relay support to register FCM tokens with Bluesky's notification courier or forward incoming ATProto social notifications (`like`, `repost`, `follow`, `mention`, `reply`, `quote`).
2. **Gateway OAuth Session Adoption**:
   - Verify Nest handles progressive OAuth scopes and session renewal seamlessly across multi-account tokens without expiring background sessions.

#### B. iOS Parity & Swift-Petrel Alignment (Safe — lives in `ios/` and `Petrel/swift/`)
1. **Post Sharing URL Compatibility**:
   - Ensure iOS chat parser recognizes raw post URLs shared in MLS/Bluesky chats as interactive quote embeds without needing custom payload wrappers.
2. **DAG-CBOR CID Atomic Thread Publishing**:
   - Verify Swift Petrel client computes matching DAG-CBOR CIDs for atomic multi-post `com.atproto.repo.applyWrites`.
3. **Preferences Migration Rules**:
   - Ensure iOS client honors the rule that server-synced `getPreferences` values take precedence over device-local state on first sync.

#### C. Backend & End-to-End Test Automation (Safe — lives in `scripts/` or `tests/`)
1. **E2E MLS + Bluesky Dual-Stack Chat Validation**:
   - Extend `scripts/e2e_mls_chat.sh` to test message exchange where one side is on Android Compose and the other is on iOS/web.

---

### 4. No-Touch Areas (Do NOT mutate in Android working copy)
- **`android/Catbird/app/src/main/kotlin/blue/catbird/data/prefs/`** & **`services/moderation/`** (Normative shared infrastructure).
- **`android/Catbird/app/src/main/kotlin/blue/catbird/services/posting/PostingService.kt`** (Atomic DAG-CBOR applyWrites engine).
- **`android/Catbird/app/src/main/kotlin/blue/catbird/data/local/db/MLSDatabase.kt`** (Per-DID SQLCipher instance map).
- **`android/Catbird/mlsffi/`** (Rust UniFFI bindings).
- **Git HEAD mutations** (`jj` is sole VCS history writer per `AGENTS.md`).
