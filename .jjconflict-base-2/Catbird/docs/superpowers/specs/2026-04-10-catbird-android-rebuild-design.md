# Catbird Android Rebuild — Design Spec

**Date:** 2026-04-10
**Status:** Approved
**Approach:** New Compose app shell with M3 Expressive theme, transplanted data layer, spec-driven MLS platform layer

---

## 1. Overview

Rebuild the Catbird Android app as a Material 3 Expressive Bluesky client with MLS encrypted messaging. MLS chat is the core feature; Bluesky client features come along via petrel-kotlin.

**Approach C (Hybrid):** New app shell + theme from scratch, transplant working data/services/DI layer from existing app, build new UI screens one by one, rewrite MLS platform layer against the MLS Client Protocol spec.

**Architecture:** Android-native (Approach B) — Hilt + ViewModel per screen, Repository pattern, StateFlow, Navigation Compose. iOS app is the UX reference, not the architecture reference.

---

## 2. Project Structure

**Package:** `blue.catbird`

```
app/src/main/kotlin/blue/catbird/
├── CatbirdApplication.kt          # Hilt app, WorkManager init
├── MainActivity.kt                 # Single activity, Compose host
│
├── di/                             # Hilt modules
│   ├── AppModule.kt               # Singletons (logger, context)
│   ├── DatabaseModule.kt          # Room + SQLCipher
│   ├── NetworkModule.kt           # Ktor client (petrel-kotlin)
│   ├── MLSModule.kt               # MLS services, FFI bridge
│   └── RepositoryModule.kt        # Repository bindings
│
├── theme/                          # M3 Expressive theme
│   ├── CatbirdTheme.kt            # MaterialTheme wrapper
│   ├── Color.kt                   # Dynamic color + accent options
│   ├── Type.kt                    # Roboto Flex variable font
│   ├── Shape.kt                   # Expressive shape tokens
│   └── Motion.kt                  # Expressive motion specs
│
├── navigation/                     # Navigation Compose
│   ├── CatbirdNavHost.kt          # NavHost with all routes
│   ├── TopLevelDestination.kt     # 4 tabs enum
│   └── Routes.kt                  # Type-safe route definitions
│
├── ui/                             # Shared UI components
│   ├── CatbirdScaffold.kt         # App shell (bottom bar + content)
│   ├── PostCard.kt                # Bluesky post rendering
│   ├── AvatarImage.kt             # Profile avatar
│   ├── MediaViewer.kt             # Image/video display
│   └── ...
│
├── feature/                        # Feature screens
│   ├── auth/                       # Login (OAuth)
│   ├── home/                       # Feed + feed picker drawer
│   ├── search/                     # Search & discovery
│   ├── notifications/              # Notification list
│   ├── chat/                       # MLS conversation list + detail
│   ├── profile/                    # Profile view
│   ├── composer/                   # Post composer
│   └── thread/                     # Thread view
│
├── data/                           # Transplanted + adapted
│   ├── auth/                       # AuthRepository, SessionManager
│   ├── local/db/                   # Room entities, DAOs, MLSDatabase
│   ├── repository/                 # Feed, Profile, Notification, Search, etc.
│   └── model/                      # Domain models
│
├── mls/                            # MLS platform layer (NEW, per spec)
│   ├── MLSClient.kt               # Thin wrapper around UniFFI
│   ├── MLSPlatformLayer.kt        # Implements OrchestratorCallbacks
│   ├── MLSSyncEngine.kt           # Sync loop (§6)
│   ├── MLSRecoveryManager.kt      # Recovery state machine (§8)
│   ├── MLSEventStream.kt          # WebSocket + DAG-CBOR (§7)
│   ├── MLSKeyPackageManager.kt    # Key package lifecycle (§3)
│   ├── MLSDeviceManager.kt        # Device registration (§3.1)
│   └── MLSMessageProcessor.kt     # Send/receive per spec (§5)
│
├── services/                       # Non-MLS services
│   ├── DeepLinkHandler.kt
│   └── MediaService.kt
│
├── util/                           # Utilities
│   ├── DateTimeUtils.kt
│   └── Extensions.kt
│
└── workers/                        # WorkManager
    ├── MLSSyncWorker.kt
    └── MLSKeyPackageWorker.kt
```

**Key decisions:**
- Single Activity, Compose host, no fragments
- ViewModel per screen with StateFlow
- Repository pattern — ViewModels never touch DB or network
- MLS layer is spec-driven (8 files), not a port of iOS (29 files)
- petrel-kotlin as module dependency (AT Protocol)
- mlsffi as module dependency (UniFFI bindings)

---

## 3. Theme — M3 Expressive with Roboto Flex

**Intensity level:** Excellent — stronger color, type, and shape while preserving standard navigation.

**Hero moments (max 2 per flow):**
1. Feed picker drawer — shape morph on open/close, grid items with expressive shapes
2. Chat send — message bubble animates in with spring physics

### Typography — Roboto Flex Variable Font

Width 140 headlines, Warm Flex body (wdth 104, GRAD 50).

| Role | Size | Weight | Width | Grade | Use |
|------|------|--------|-------|-------|-----|
| Headline Large | 32sp | 700 | 140 | — | Screen titles |
| Headline Medium | 28sp | 700 | 140 | — | Section headers |
| Title Large | 22sp | 600 | 130 | — | Card titles, feed names |
| Title Medium | 16sp | 500 | 115 | — | List item primary |
| Title Medium Emph | 16sp | 700 | 118 | — | Unread, selected states |
| Body Large | 16sp | 400 | 104 | 50 | Post body, messages |
| Body Medium | 14sp | 400 | 104 | 50 | Secondary content |
| Label Large Emph | 14sp | 600 | 112 | — | Buttons, action labels |
| Label Medium | 12sp | 500 | 100 | 50 | Timestamps, metadata |
| Label Small | 11sp | 500 | 100 | 50 | Badges, captions |

Body text uses `opsz` 14 for optimized letterforms at reading size.

Emphasized variants (M3 Expressive dual type scale) used for: selected bottom nav labels, unread conversation names, primary action buttons, active feed name.

### Color

- Dynamic color enabled (Material You from wallpaper)
- Fallback brand palette: Bluesky blue as primary seed
- Dark theme: two modes (dim / true black), mirroring iOS
- Accent color options: bluesky, twilight, lavender, sunrise, aurora, dusk, midnight

### Shape — Expressive Corners

- Post cards: 16dp rounded
- Feed picker grid items: 24dp rounded
- Bottom sheets: 28dp top corners
- FABs / pills: full stadium
- Chat bubbles: asymmetric — 20dp on 3 corners, 6dp on tail corner
- Navigation bar active indicator: full rounded (stadium)

### Motion

- Shared element transitions: feed list → thread detail
- Spring physics: chat message send animation
- Shape morph: bottom nav selection (M3 Expressive active indicator)
- Reduced-motion fallback: instant transitions, no spring, honor system `animationScale`

---

## 4. Navigation

**4 bottom tabs:**

| Tab | Label | Icon | Root Screen |
|-----|-------|------|-------------|
| Home | Home | House | Feed + top bar with feed picker |
| Search | Search | Magnifying glass | Search field + trending |
| Notifications | Alerts | Bell (badge count) | Notification list |
| Chats | Chats | Chat bubble (badge count) | MLS conversation list |

**Profile access:** Avatar button in top app bar (top-left on Home). No dedicated profile tab.

**Feed picker:** Tap current feed name in Home top bar → modal bottom sheet with grid of pinned + saved feeds.

**Navigation stack per tab:** Each tab maintains its own back stack. Switching tabs preserves state.

**Key flows:**
- Home → post → Thread → author → Profile
- Home → feed name → Feed picker sheet
- Search → result → Profile or Thread
- Notifications → notification → Thread or Profile
- Chats → conversation → Detail → Group detail / Add member
- Chats → FAB → New conversation
- Any screen → Post composer (modal/full screen)

**Deep links (carried over from existing):**
- `https://catbird.blue/oauth/callback` — OAuth
- `blue.catbird://` — conversations, profiles, E2E commands
- `https://bsky.app/` — profile, post, hashtag, search, notifications, messages

---

## 5. MLS Platform Layer

Built against `docs/MLS_CLIENT_PROTOCOL.md`, not ported from iOS.

### Architecture

```
UI (Compose screens)
  ↓ ViewModels (StateFlow)
MLS Platform Layer (8 files)
  ├── MLSClient.kt              — UniFFI wrapper, per-user context
  ├── MLSPlatformLayer.kt       — 8 callback interface implementations
  ├── MLSDeviceManager.kt       — §3: Device registration + key packages
  ├── MLSKeyPackageManager.kt   — §3.2: Key package lifecycle
  ├── MLSMessageProcessor.kt    — §5: Send/receive/recovery
  ├── MLSSyncEngine.kt          — §6: Sync loop + reconciliation
  ├── MLSEventStream.kt         — §7: WebSocket + DAG-CBOR
  └── MLSRecoveryManager.kt     — §8: State machine + deferred recovery
  ↓
catbird-mls UniFFI (OrchestratorBridge, MlsContext)
  ↓
Room/SQLCipher (per-user encrypted DB)
```

### MLSClient.kt
Wraps UniFFI `OrchestratorBridge` and `MlsContext`. One instance per user DID. Lazy context creation (§2 Phase 4). Database path: `<app_container>/mls-state/<didHash>.db`. Encryption key from Android Keystore.

### MLSPlatformLayer.kt
Implements: `OrchestratorStorageCallback`, `OrchestratorApiCallback`, `OrchestratorCredentialCallback`, `EpochSecretStorage`, `KeychainAccess`, `CredentialValidator`, `ExternalJoinAuthorizer`, `MlsLogger`. Routes storage → Room DAOs, API → Ktor/petrel-kotlin, credentials → Android Keystore.

### MLSDeviceManager.kt (§3.1)
`ensureDeviceRegistered()`: Check Keystore for credentials → if missing, create key package via FFI → `POST /registerDevice` → store credentials. Surface 429 to UI.

### MLSKeyPackageManager.kt (§3.2)
`syncKeyPackages()`, `replenishKeyPackages()`. WorkManager periodic. Target 50, replenish below 10. Key package inventory check (§8.7): zero everywhere → device re-registration.

### MLSMessageProcessor.kt (§5)
- `sendMessage()`: Pre-send sync (commit-only, 3 rounds x 50), encode JSON payload, encrypt via FFI, authoritative epoch from FFI, POST. On 409: lightweight sync recovery (§5.3), re-encrypt, retry once. Second 409 → NEEDS_REJOIN. **Never External Commit in send path.**
- `receiveMessage()`: Dedup, self-commit detection (SHA256), decrypt, parse payload, store.
- Own commit tracker: in-memory HashMap, 5-minute TTL minimum.
- Bluesky post embeds: resolve bsky.app URLs via petrel-kotlin `getPostThreadV2`, send as embed in MLS payload.

### MLSSyncEngine.kt (§6)
- 5-second interval (or SSE-triggered) via coroutine scope.
- `syncWithServer()`: Mutex lock, validate auth, circuit breaker, paginated conversation fetch, reconcile (add/remove/detect reset_generation), sync each conversation, run deferred recovery.
- `syncConversation()`: Fetch since lastSyncedSeq, verify local group, sort by (epoch, seq), process with failure tracking. 5 commit failures → NEEDS_REJOIN. 3 decryption failures → NEEDS_REJOIN.
- Circuit breaker: 5 failures → exponential backoff (30s base, 300s max).

### MLSEventStream.kt (§7)
- Subscription ticket via `POST /getSubscriptionTicket`.
- WebSocket `/subscribeEvents` with cursor, DAG-CBOR frames.
- Dispatch: message → receiveMessage, reaction → UI, typing → indicator, membershipChanged → refresh, groupReset → RESET_PENDING, newDevice → refresh.
- Reconnect: exponential backoff (1s → 30s max). Cursor persisted.

### MLSRecoveryManager.kt (§8)
- States: HEALTHY, EPOCH_BEHIND, GROUP_MISSING, NEEDS_REJOIN, RECOVERING, UNRECOVERABLE_LOCAL, RESET_PENDING.
- NEEDS_REJOIN, UNRECOVERABLE_LOCAL, RESET_PENDING persisted to Room.
- `recoverMissingGroup()` (§8.3): Welcome first → External Commit.
- `externalCommitRejoin()` (§8.4): Fetch GroupInfo FIRST, then delete local state, create/send/merge external commit, publish GroupInfo, history boundary, seed lastSyncedSeq.
- `deferredRecovery()` (§8.5): Post-sync. RESET_PENDING first, then NEEDS_REJOIN. 200ms between conversations.
- Global 30s minimum between External Commits. Per-conversation backoff [30s, 2m, 10m]. Max 3 attempts → UNRECOVERABLE_LOCAL → `POST /reportRecoveryFailure`.
- Remote data errors (§9.2): don't delete local state, don't retry, UNRECOVERABLE immediately.

### Room Schema (per-user SQLCipher DB)

| Entity | Key Fields |
|--------|------------|
| ConversationEntity | conversationId (PK), groupId, name, epoch, lastSyncedSeq, recoveryState, resetGeneration |
| MessageEntity | messageId (PK), conversationId (FK), senderDid, plaintext, embed, epoch, seq, timestamp, deliveryStatus |
| MemberEntity | id (PK), conversationId (FK), did, role, displayName, handle |
| PendingMessageEntity | messageId (PK), conversationId (FK), plaintextHash |
| OwnCommitEntity | commitHash (PK), timestamp |

### Constants (spec-exact)

```
EPOCH_DIVERGENCE_THRESHOLD      = 5
DECRYPTION_FAILURE_THRESHOLD    = 3
MAX_REJOIN_ATTEMPTS             = 3
MIN_REJOIN_INTERVAL_SEC         = 30 (global)
SEND_SYNC_BATCH_SIZE            = 50
SEND_SYNC_MAX_ROUNDS            = 3
OWN_COMMIT_TTL_SEC              = 300
SYNC_INTERVAL_SEC               = 5
SYNC_CIRCUIT_BREAKER_THRESHOLD  = 5
KEY_PACKAGE_TARGET              = 50
KEY_PACKAGE_LOW_THRESHOLD       = 10
REJOIN_BACKOFF                  = [30s, 2m, 10m]
```

---

## 6. Screens

### Home Tab

**Feed Screen:**
- Large top app bar, current feed name as Headline Large (wdth 140). Collapses on scroll.
- Avatar button top-left → profile.
- Feed name tappable → feed picker sheet.
- LazyColumn of PostCard items. Pull-to-refresh (M3 Expressive loading indicator).
- Infinite scroll with cursor pagination via petrel-kotlin `getTimeline`/`getFeed`.

**Feed Picker Bottom Sheet:**
- Modal bottom sheet, 28dp top corners.
- "Feeds" Headline Medium header.
- 2-column grid: pinned feeds, then saved feeds below divider.
- Each item: feed avatar + name (Title Large, wdth 130), 24dp rounded.
- Tap → select, dismiss, switch feed.
- Sources: `getSavedFeeds` + `getPreferences` via petrel-kotlin.

### Search Tab

- M3 SearchBar, expands on focus.
- Below: trending topics, suggested follows.
- Results tabbed: Posts / People / Feeds.
- petrel-kotlin `searchActors`, `searchPosts`.

### Notifications Tab

- LazyColumn grouped by type (likes, reposts, follows, mentions, replies).
- Avatar + action + post preview. Unread indicator.
- Pull-to-refresh. petrel-kotlin `listNotifications`.

### Chats Tab

**Conversation List:**
- LazyColumn of MLS conversations.
- Each: group avatar, name (emphasized if unread), last message preview, timestamp, unread badge.
- FAB: new conversation.
- Data from Room + MLSSyncEngine.

**Conversation Detail:**
- Top app bar: conversation name, member count, back. Tap name → group detail.
- Reversed LazyColumn. Asymmetric bubbles (sent right/blue, received left/surface).
- Content: text (Body Large warm flex), embedded Bluesky posts (PostCard inline), images (thumbnail grid → fullscreen), system messages (centered, muted).
- Input bar: text field + attach + send (M3 Expressive filled icon button, shape morph).
- Typing indicators. E2E encryption badge.
- Bluesky post sharing: paste bsky.app URL → resolve via `getPostThreadV2` → preview card → send as embed.

**New Conversation:**
- Search users (petrel-kotlin `searchActors`). Selected as chips.
- Optional group name. Create → §4.1.

**Group Detail:**
- Name (editable by admin), member list with roles.
- Add/remove members. Leave group.

### Profile

- Banner + avatar overlapping.
- Display name (Headline Medium wdth 140), handle, stats (posts/followers/following), bio.
- Follow button (M3 Expressive filled/outlined toggle).
- Tabs: Posts / Replies / Media / Likes (horizontal pager).
- petrel-kotlin `getProfile`, `getAuthorFeed`.

### Post Composer

- Full-screen or modal sheet.
- Text input + character count. Image/video attach. Quote post.
- petrel-kotlin `createRecord`.

### Thread View

- **Parent chain** above root: compact posts connected by continuous vertical line between avatars.
- **Root post**: larger text (Body Large), full engagement stats bar, timestamp. Visually distinct.
- **Replies** below root: flat list separated by dividers. No indentation.
- **Continued threads**: 2-3 connected replies, then "Continue thread >" link.
- petrel-kotlin `getPostThreadV2` / `getPostThreadOtherV2`.

### Media

- Images: Coil + zoomable composable (Telephoto or similar). Pinch-to-zoom, swipe to dismiss.
- Video: Media3/ExoPlayer in Compose wrapper, fullscreen controls.

---

## 7. Data Layer Transplant

"Copy" means literally copy the file from the existing app at `android/Catbird/app/src/main/kotlin/blue/catbird/` into the new project's equivalent package path. "Adapt" means the file needs modifications after copying (described per file).

### Copy as-is
- `di/AppModule.kt`, `di/NetworkModule.kt`, `di/CoroutineQualifiers.kt`
- `crypto/KeyStoreManager.kt`
- `workers/MLSKeyPackageWorker.kt`, `workers/MLSPushTokenSyncWorker.kt`
- `util/DateTimeUtils.kt`
- `network/RequestThrottlePlugin.kt`
- `services/deeplink/DeepLinkResult.kt`

### Copy + adapt
- `di/DatabaseModule.kt` — update entity list (PendingMessageEntity, OwnCommitEntity, recoveryState on ConversationEntity)
- `di/RepositoryModule.kt` — bind new repos, remove unused
- `di/MLSModule.kt` — rewire to new 8-file MLS layer
- `data/auth/AuthRepository.kt` — update navigation callback to new routes
- `data/auth/SessionManager.kt` — verify Ktor interceptor
- `data/repository/FeedRepository.kt` — add feed picker methods
- `data/repository/ProfileRepository.kt` — as-is
- `data/repository/NotificationRepository.kt` — as-is
- `data/repository/SearchRepository.kt` — as-is
- `data/repository/ThreadRepository.kt` — update to V2 endpoints
- `data/local/db/MLSDatabase.kt` — update entities, migration
- `data/local/db/dao/*` — keep, add PendingMessageDao, OwnCommitDao
- `data/local/db/entity/*` — keep, add recoveryState, new entities
- `workers/MLSSyncWorker.kt` — call new MLSSyncEngine

### New
- `mls/*` (8 files) — spec-driven MLS layer
- `feature/*` — all Compose screens
- `theme/*` — M3 Expressive theme
- `navigation/*` — Navigation Compose
- `ui/*` — shared components

### Delete (not carried over)
- `services/mls/*` (29 files) — replaced by 8-file spec layer
- `ui/chat/Bluesky*` — old non-MLS DM screens
- `ui/experimental/expressive/*` — superseded by real theme
- Jetchat remnants

### External modules (carried over)
- `petrel-kotlin` — already in settings.gradle.kts
- `mlsffi` — already configured, rebuild .so via `build-android.sh` if needed
- Generated lexicons (`blue.catbird.generated`)

---

## 8. Build Order

1. New project shell + theme + navigation skeleton
2. Copy `di/`, `data/`, `crypto/`, `util/`, `network/`, `workers/` packages
3. Build new MLS layer (8 files)
4. Wire DI modules to new MLS layer
5. Build screens one by one against existing repositories
