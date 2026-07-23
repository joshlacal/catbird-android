# Codebase Concerns

**Analysis Date:** 2026-01-30

## Tech Debt

**Release Signing Configuration:**
- Issue: Using debug keystore for release builds instead of proper production signing
- Files: `android/Catbird/app/build.gradle.kts:50-62`
- Impact: App cannot be published to Google Play Store; all releases will be debuggable and lack proper identity
- Fix approach: Configure proper release keystore with distinct credentials, move keystore file outside of project tree, use environment variables or secure CI/CD secrets for passwords

**Database Migration Strategy:**
- Issue: Using `fallbackToDestructiveMigration()` for Room database - will delete all user data on schema changes
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/data/local/db/MLSDatabase.kt:103`
- Impact: User conversations and MLS state will be lost on any app update with schema changes; violates user trust and breaks MLS protocol state
- Fix approach: Design and implement proper Room migration files (v1→v2, v2→v3, etc.) before production release; test migration paths thoroughly

**Session Manager Lifecycle:**
- Issue: ATProto client session initialization in CatbirdApplication.onCreate() may fail silently with insufficient error propagation
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/CatbirdApplication.kt:56-77`
- Impact: App may start in "logged in" state but without valid ATProto credentials; MLS operations will fail with cryptic authentication errors
- Fix approach: Add explicit session validation before allowing MLS operations; implement proper auth state machine with clear failure states

## Known Bugs

**None explicitly documented** - However, inherited from iOS codebase:
- Issue: MLS account mismatch causing conversation sync failures (documented in Letta memory)
- Symptoms: Invitee sync logic incorrectly uses External Commit instead of Welcome, advancing epoch and making old messages undecryptable
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSConversationManager.kt:21-86`
- Trigger: Creating groups with multiple members; second device joining group sees user already in member list and assumes device sync
- Workaround: None - blocks multi-device MLS conversations

## Security Considerations

**Hardcoded Debug Credentials:**
- Risk: Debug keystore password hardcoded in build.gradle.kts
- Files: `android/Catbird/app/build.gradle.kts:57,59`
- Current mitigation: Only affects debug builds on local machines
- Recommendations: Never commit production keystore files or credentials; use Gradle properties files or CI/CD secrets; consider using Firebase App Distribution for testing instead of direct debug APK distribution

**Database Encryption Key Management:**
- Risk: Android Keystore integration exists, but key derivation may not survive factory reset or device wiping
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/data/local/db/MLSDatabase.kt:119-151`
- Current mitigation: SQLCipher encryption at rest; Android Keystore-backed AES key
- Recommendations: Test recovery scenarios after factory reset; implement key backup/recovery; document data loss expectations; consider adding "forgot device" flow to re-initialize MLS state

**Session Token Storage:**
- Risk: Access and refresh tokens stored in EncryptedSharedPreferences (assumed); no explicit rotation strategy
- Files: `android/Catbird/data/auth/SessionManager.kt` (not fully readable)
- Current mitigation: Android Keystore protects stored credentials
- Recommendations: Implement automatic token refresh before expiration; add token revocation on logout; monitor for token reuse attacks

## Performance Bottlenecks

**MLS FFI Generated Code Size:**
- Problem: Auto-generated UniFFI bindings file `mls_ffi.kt` is 3,977 lines - one of the largest files in codebase
- Files: `android/Catbird/mlsffi/src/main/kotlin/blue/catbird/mlsffi/mls_ffi.kt`
- Cause: Complete Rust FFI binding surface auto-generated from uniffi; all type converters, serialization, and error handling inline
- Improvement path: Monitor compile time impact; consider splitting into multiple generated files by feature (core, group, keys, etc.); evaluate if all converters are actually used at runtime

**Conversation State Management Memory:**
- Problem: MLSConversationManager uses multiple ConcurrentHashMaps for state tracking with no eviction policy
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSConversationManager.kt:44-47`
- Cause: `groupStates`, `conversationStates`, `pendingMessages`, `recentlySentMessages` all grow unbounded; no garbage collection for completed conversations
- Improvement path: Implement cache eviction (LRU or time-based); add background cleanup job (already exists but needs verification of what it cleans); limit map sizes with periodic pruning

**SSE Event Stream Memory Leaks:**
- Problem: MLSEventStreamManager maintains active subscriptions and event handlers per conversation with no automatic cleanup
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSEventStreamManager.kt:44,47`
- Cause: `activeSubscriptions` and `eventHandlers` Maps are never cleared when conversations are archived or deleted
- Improvement path: Implement lifecycle hooks to unsubscribe when conversations are closed; add WeakReference tracking for handlers; test with long-running sessions with 100+ conversations

## Fragile Areas

**MLSConversationManager Initialization:**
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSConversationManager.kt:60-78`
- Why fragile: Complex initialization sequence with multiple external dependencies (MLSClient, MLSAPIClient, MLSDatabase, userDID); no atomic guarantees; if any step fails, state is partially initialized
- Safe modification: Wrap entire initialization in try-catch with clear rollback; verify all dependencies are non-null before starting; add explicit "isInitialized" flag validation in all public methods
- Test coverage: Initialization test needs to verify: (1) all maps populated, (2) periodic sync job started, (3) cleanup job started, (4) database transaction completed

**AuthRepository Session Restoration:**
- Files: `android/Catbird/data/auth/AuthRepository.kt:33-54`
- Why fragile: Attempts to restore session and initialize MLS in one method; if MLS initialization fails, auth state becomes inconsistent (claims authenticated but MLS disabled)
- Safe modification: Split into two phases: (1) auth restoration, (2) deferred MLS initialization with explicit error handling; use result wrapper types instead of throwing
- Test coverage: Need tests for: (1) no session found, (2) session found but MLS init fails, (3) session found and MLS init succeeds, (4) session invalid/expired

**Multi-Account Support (Not Implemented):**
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/data/local/db/MLSDatabase.kt:73-105`
- Why fragile: Database implementation assumes single user per app instance (INSTANCE is static); no per-account database isolation at Dagger level
- Safe modification: Implement per-user database instances in Hilt; use SavedStateHandle or ViewModel scoping to track current user; test account switching scenarios
- Test coverage: Critical gaps - need tests for: (1) switching accounts without logout, (2) MLS state after account switch, (3) concurrent access from multiple accounts

## Scaling Limits

**Conversation Count Scaling:**
- Current capacity: ConcurrentHashMaps with no size limits; UI will render all conversations at once with ConversationListScreen
- Limit: 500+ active conversations will cause memory pressure and UI frame drops
- Scaling path: Implement pagination in ConversationListViewModel; use Room query with LIMIT/OFFSET; add virtual scrolling with LazyColumn; monitor conversation count metrics

**Message History Pagination:**
- Current capacity: ConversationDetailViewModel loads messages on demand (MESSAGES_PAGE_SIZE = 50) but all loaded messages stay in _messages StateFlow
- Limit: 10,000+ messages in single conversation will exceed memory budget
- Scaling path: Implement windowed loading (keep only current window + lookahead); add Room query with reverse pagination; use DiffUtil for efficient list updates

**SSE Event Backpressure:**
- Current capacity: MLSEventStreamManager processes events from HttpClient SSE stream without backpressure handling
- Limit: High message velocity (100+ messages/second) may cause OOM or event drops
- Scaling path: Add Flow-based rate limiting; implement buffering strategy; monitor Ktor client buffer sizes

## Dependencies at Risk

**UniFFI Runtime Stability:**
- Risk: MLSFFI depends on uniffi runtime and Rust FFI bindings; any Rust panics crash the entire Android process
- Impact: Single message decryption failure crashes app (no exception boundary between Rust and Kotlin)
- Migration plan: Implement exception wrapper in Kotlin FFI layer; add panic hook handler; consider vendoring uniffi if upstream changes break compatibility

**Ktor SSE Plugin Maturity:**
- Risk: Ktor SSE support is relatively new; reconnection logic and error handling may have edge cases
- Impact: Missed real-time message delivery if SSE stream disconnects unexpectedly
- Migration plan: Monitor Ktor releases; implement explicit heartbeat validation; add fallback polling mechanism for missed messages

## Test Coverage Gaps

**MLSConversationManager Synchronization:**
- What's not tested: Thread-safety of state maps under concurrent group creation/message sending; mutex contention under load
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSConversationManager.kt`
- Risk: Race conditions in multi-threaded MLS operations (group operations are serialized via actorScope but conversation/message operations may interleave)
- Priority: High - affects correctness of encrypted messaging

**Database Schema Evolution:**
- What's not tested: Room migration paths from v1→v2; fallbackToDestructiveMigration behavior on production devices
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/data/local/db/MLSDatabase.kt`
- Risk: Silent data loss on app updates; users will lose all MLS conversations without warning
- Priority: Critical - must fix before production release

**SSE Reconnection Logic:**
- What's not tested: Reconnection behavior after network switch; exponential backoff limits; cursor-based resumption accuracy
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/services/mls/MLSEventStreamManager.kt:31-39`
- Risk: Missed messages or duplicate delivery of messages during reconnection windows
- Priority: High - affects user experience and data consistency

**AuthRepository Error Recovery:**
- What's not tested: Session restore failure paths; MLS initialization failure recovery; cleanup on logout
- Files: `android/Catbird/data/auth/AuthRepository.kt`
- Risk: App may hang or get stuck in inconsistent auth state
- Priority: High - blocks user-facing reliability

**UI State Management with MLS:**
- What's not tested: ViewModel lifecycle during background SSE events; configuration changes (screen rotation) while MLS sync in progress
- Files: `android/Catbird/app/src/main/kotlin/blue/catbird/ui/conversation/ConversationDetailViewModel.kt`
- Risk: UI corruption, lost updates, or crashes when lifecycle events interrupt MLS operations
- Priority: Medium - impacts stability on rotation-heavy usage

---

*Concerns audit: 2026-01-30*
