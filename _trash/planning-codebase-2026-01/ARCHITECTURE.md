# Architecture

**Analysis Date:** 2026-01-30

## Pattern Overview

**Overall:** Clean Architecture with MVVM (Model-View-ViewModel) and Repository Pattern

**Key Characteristics:**
- Layered separation: UI, Data, Domain layers with clear boundaries
- Reactive data flow using Kotlin Flow for state management
- Dependency injection via Hilt for testability and decoupling
- Jetpack Compose for declarative UI
- Database-driven architecture with Room (SQLCipher encryption) for persistence
- MLS (Messaging Layer Security) integration through native MLSFFI bindings

## Layers

**Presentation (UI) Layer:**
- Purpose: Compose-based declarative UI, state management, navigation
- Location: `blue.catbird.ui.*`
- Contains: Screens, ViewModels, Composables, navigation definitions
- Depends on: Domain layer (use cases), Data layer (repositories), Hilt DI
- Used by: Activity (MainActivity), Hilt navigation

**Domain Layer:**
- Purpose: Business logic, entities, use case interfaces
- Location: `blue.catbird.domain.*`
- Contains: Domain models, repository interfaces, use case definitions
- Depends on: Nothing (pure business logic, no framework dependencies)
- Used by: Presentation, Data layers

**Data Layer:**
- Purpose: Data access abstraction, repository implementations, network/database operations
- Location: `blue.catbird.data.*`
- Contains: Repository implementations, data sources (local/remote), entity mappings
- Depends on: Domain layer (models), external libraries (Room, OkHttp, etc.)
- Used by: Domain, Presentation layers

**Services Layer:**
- Purpose: Complex business operations spanning multiple domains
- Location: `blue.catbird.services.*`
- Contains: MLS management, key package management, sync engines
- Depends on: Data, Domain, MLSFFI native bindings
- Used by: Repositories, ViewModels, background workers

**Storage Layer:**
- Purpose: Local data persistence with encryption
- Location: `blue.catbird.storage.*`, `blue.catbird.data.local.*`
- Contains: Room database entities, DAOs, database providers
- Depends on: SQLCipher for encryption, Android framework
- Used by: Data layer repositories

## Data Flow

**User Authentication Flow:**

1. MainActivity starts → CatbirdApp composable launches
2. CatbirdNavHost presents authentication destination
3. AuthenticationScreen ViewModel calls AuthRepository.login()
4. AuthRepository hits remote API via NetworkService
5. SessionManager stores credentials, updates AuthState
6. Navigation pops auth route, shows ConversationList
7. MLSConversationManager initializes on first app access (lazy loading)

**Conversation Message Flow:**

1. ConversationDetailScreen subscribes to ConversationDetailViewModel.uiState
2. ViewModel observes MessageRepository.getMessages(conversationId)
3. MessageRepository queries MLSDatabase via MessageDao
4. Messages are fetched from local database with real-time updates via Flow
5. MLSSyncEngine periodically syncs new messages from server
6. MLSConversationManager decrypts messages via MLSFFI bindings
7. Decrypted messages emitted to UI layer, UI recomposes with new data

**State Management:**

- Flow-based: StateFlow for immutable UI state, SharedFlow for events
- ViewModel scope: Per-screen ViewModels hold UI state, clear on screen destroy
- Coroutine scope: IO dispatcher for database/network, Main for UI updates
- Lazy initialization: Database created on first access (user authentication)

## Key Abstractions

**ConversationRepository:**
- Purpose: Abstracts conversation data operations (create, sync, query)
- Examples: `blue.catbird.data.repository.ConversationRepository`, `ConversationRepositoryImpl`
- Pattern: Interface-based repository with Flow-based queries, Result-based mutations
- Used by: ConversationListViewModel, ConversationDetailViewModel

**MLSConversationManager:**
- Purpose: Core MLS group management, message encryption/decryption
- Examples: `blue.catbird.services.mls.MLSConversationManager`
- Pattern: Singleton manager with actor-based serialization (single IO dispatcher)
- Used by: Repositories, Services, background sync

**MLSClient:**
- Purpose: Low-level MLSFFI bindings for cryptographic operations
- Examples: `blue.catbird.services.mls.MLSClient`
- Pattern: Wrapper around native MLSFFI Rust library
- Used by: MLSConversationManager, MLSKeyPackageManager

**MLSDatabase:**
- Purpose: Local encrypted database for groups, messages, members
- Examples: `blue.catbird.data.local.db.MLSDatabase`
- Pattern: Room database with SQLCipher encryption, per-user isolation
- Used by: Repositories, Services

## Entry Points

**MainActivity:**
- Location: `blue.catbird.MainActivity`
- Triggers: App launch
- Responsibilities: Creates Activity, hosts CatbirdApp composable, lifecycle management

**CatbirdApplication:**
- Location: `blue.catbird.CatbirdApplication`
- Triggers: Before any Activity/code runs
- Responsibilities: Hilt initialization (@HiltAndroidApp), logging setup, StrictMode, background sync scheduling

**CatbirdApp:**
- Location: `blue.catbird.ui.CatbirdApp`
- Triggers: From MainActivity
- Responsibilities: Root composable, Material3 theme, navigation host, snackbar management

**CatbirdNavHost:**
- Location: `blue.catbird.ui.navigation.CatbirdNavHost`
- Triggers: From CatbirdApp
- Responsibilities: Route definitions, deep links, transitions, navigation orchestration

## Error Handling

**Strategy:** Result<T> monadic pattern with typed error hierarchies

**Patterns:**

- **Repository mutations:** Return Result<T> with sealed error types
  ```kotlin
  suspend fun createConversation(): Result<String>
  // On failure: Result.failure(MLSConversationError.CreationFailed(...))
  ```

- **ViewModel error collection:** ViewModels emit error states to UI
  ```kotlin
  val errorState: StateFlow<UIError?> = ...
  // UI observes and displays snackbars or dialogs
  ```

- **MLS operation failures:** MLSError sealed class with specific subtypes
  - `MLSConversationError.InvalidState`
  - `MLSConversationError.CreationFailed`
  - `MLSConversationError.SyncFailed`

- **Network errors:** Caught in repositories, transformed to domain errors
  - Retrofit exceptions converted to Result.failure()
  - IOException → network unavailable error
  - HTTP 4xx/5xx → specific error messages

## Cross-Cutting Concerns

**Logging:** Timber logging framework with tag-based filtering
- Setup: `CatbirdApplication.initializeLogging()`
- Pattern: `Timber.d("tag")`, `Timber.e("tag", exception)`
- MLSLogger: Custom logger bridging Kotlin/MLSFFI for MLS operations

**Validation:** Input validation in ViewModels and Repositories
- Conversation creation: Validates member DIDs, title non-empty
- Message sending: Validates message non-empty, conversation exists
- Pattern: Fail early with meaningful error messages

**Authentication:** Centralized SessionManager handling login/logout
- Location: `blue.catbird.data.auth.SessionManager`
- Pattern: Manages token refresh, DID storage, session lifecycle
- Integration: Checked at app startup, injected into repositories

**Database Encryption:** SQLCipher with Android Keystore integration
- Automatic key generation on first run
- Key stored in Android Keystore (hardware-backed if available)
- Database file encrypted at rest

---

*Architecture analysis: 2026-01-30*
