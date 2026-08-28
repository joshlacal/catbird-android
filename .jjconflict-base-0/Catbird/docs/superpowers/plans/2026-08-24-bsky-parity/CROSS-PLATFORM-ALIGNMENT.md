# Cross-Platform Alignment: Android ↔ iOS Parity & Nest Gateway

**Date:** 2026-08-24
**Android Status:** Waves 0–3 implemented and verified (`./gradlew :app:assembleDebug` and `:app:testDebugUnitTest` green).

---

### 1. Shared / Root / Petrel Files Touched
- **`Petrel/kotlin/src/main/kotlin/blue/catbird/petrel/network/NetworkService.kt`**: Added `var defaultHeadersProvider: (() -> Map<String, String>)? = null` hook in `performRequest` to dynamically inject `atproto-accept-labelers` headers on outgoing requests. No breaking changes or lexicon edits made to Petrel.
- **`nest` / BFF**: No local edits made to nest gateway files from Android yet. Nest needs Firebase Cloud Messaging push relay support to forward Bluesky social notifications (`like`, `repost`, `follow`, `mention`, `reply`, `quote`) alongside existing MLS chat push.

---

### 2. ATProto Contract Decisions Aligned with iOS
- **Post Sharing into Chat**: Aligned to share posts as URL text strings (e.g. `https://bsky.app/profile/.../post/...`) rather than introducing a custom rich embed payload, maintaining full cross-platform compatibility with iOS and web.
- **Atomic Thread Publishing**: Android computes local DAG-CBOR CIDs (`DagCbor.kt` + `Cid.kt`) for `app.bsky.feed.post` records, publishing multi-post threads as a single atomic `com.atproto.repo.applyWrites` transaction with pre-computed reply refs, root threadgates, and postgates.
- **Preferences Sync & Moderation**: Sourced entirely from server `getPreferences`/`putPreferences` (`app.bsky.actor.defs#savedFeedsPrefV2`, `contentLabelPref`, `mutedWordsPref`, `labelersPref`). Server values win on first sync.
- **5-Tab Shell & Secondary Drawer**: 5 tabs (`Home`, `Search`, `Chats`, `Notifications`, `Profile`) with combined unread badge count across MLS + Bluesky DMs. Feed drawer retained as secondary navigation.
- **Chat UX**: New-chat entry provides segmented control between Encrypted (MLS) and Bluesky DMs. MLS cryptographic history and message data are isolated from standard ATProto chat exports.
- **Auth & Session**: Gateway OAuth-only architecture; legacy password session endpoints and app passwords are excluded on client. All databases and local caches are strictly scoped per-DID.
