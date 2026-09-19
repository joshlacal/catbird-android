# 01 — Shared Infrastructure (INFRA-1..4)

Program: Catbird Android parity with official Bluesky app (social-app).
Area: the four shared-infrastructure workstreams every other area depends on.

- **INFRA-1** PreferencesRepository — server-synced `app.bsky.actor.getPreferences` / `putPreferences`
- **INFRA-2** ModerationEngine — Kotlin port of `@atproto/api` moderation decisions + labeler definitions
- **INFRA-3** Multi-account — multi-session SessionManager, per-DID DB scoping, account switcher
- **INFRA-4** PostShadowManager / ProfileShadowManager — centralized optimistic interaction state

> **This document is normative for INFRA-1..4.** Where it conflicts with any other plan doc in this program, this one wins. The consolidated public API every other doc must cite is the **[Normative interface appendix](#normative-interface-appendix-infra-14-canon)** at the end of this file.

All source references verified against:
- Parity target: `social-app/src` (commit checked out at `/Users/joshlacalamito/Developer/Catbird+Petrel/social-app`)
- Android: `android/Catbird/app/src/main/kotlin/blue/catbird`
- SDK: `Petrel/kotlin/src/main/kotlin/blue/catbird/petrel` (typed generated client; call shape `atProtoClient.app.bsky.actor.getPreferences(params)` returning `ATProtoResponse<T>(responseCode, data, errorBody)`)

---

## Part 1 — Feature Spec

### INFRA-1: Server-synced preferences

**Source:** `social-app/src/state/queries/preferences/index.ts`, `const.ts`, `types.ts`, `moderation.ts`, `useThreadPreferences.ts`; SDK actions referenced from `@bsky/sdk` (`getPreferences`, `putPreferences`, `set*`/`addSavedFeeds`/`upsertMutedWords` etc.).

#### 1.1 Preference fetch and assembly

The official app fetches all account preferences from the PDS in one call and assembles a typed `BskyPreferences` bundle:

- Endpoint: `app.bsky.actor.getPreferences` (GET, auth required). The response is a heterogeneous array of `$type`-tagged preference objects (`app.bsky.actor.defs#adultContentPref`, `#contentLabelPref`, `#savedFeedsPrefV2`, `#savedFeedsPref` (legacy), `#personalDetailsPref`, `#declaredAgePref` (read-only), `#feedViewPref`, `#threadViewPref`, `#interestsPref`, `#mutedWordsPref`, `#hiddenPostsPref`, `#bskyAppStatePref`, `#labelersPref`, `#postInteractionSettingsPref`, `#verificationPrefs`, `#liveEventPreferences`).
- Assembly rules (`index.ts:99-116`):
  - `savedFeeds` filtered to drop entries of `type === 'unknown'`.
  - `feedViewPrefs` is the `feed: "home"` entry merged over defaults `{hideReplies:false, hideRepliesByUnfollowed:true(legacy,ignored), hideRepliesByLikeCount:0(legacy,ignored), hideReposts:false, hideQuotePosts:false}` (`const.ts:20-28`). "home" is the historical name of the Following feed.
  - `threadViewPrefs` merged over defaults `{sort:'hotness', lab_treeViewEnabled:false}` (`const.ts:30-33`). Valid sorts: `hotness | oldest | newest | most-likes | random` (`types.ts:17-21`).
  - `userAge` computed from `birthDate` when present.
- Caching semantics: 15s stale time, refetch on window focus, infinite GC, structural sharing (`index.ts:63-68`). Logged-out users get `DEFAULT_LOGGED_OUT_PREFERENCES` where every known label defaults to `hide` and `adultContentEnabled:false` (`const.ts:15-18, 35-66`).
- Labeler side effects on every fetch (`index.ts:75-93`): subscribed labeler DIDs are (a) persisted to per-account local storage so the *next cold start* can stamp headers before prefs load, and (b) applied to the appview client so subsequent appview reads carry `atproto-accept-labelers` immediately. The Bluesky moderation authority DID is excluded from the per-instance list because it flows through the global app-labelers set with a `;redact` suffix (`session/moderation.ts:51-58`).

**Acceptance criteria**
- One repository call yields a typed preferences bundle with the merge/default rules above.
- Unknown/unrecognized `$type` entries in the preferences array are **round-tripped unmodified** on every write (the sdk write pattern is read-modify-write over the raw array; dropping unknown prefs destroys other clients' data). Petrel-kotlin models this as `AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(JsonElement)` — it must be preserved on `putPreferences`.
- Fetch failures fall back to last-known cached bundle; a never-fetched account uses logged-out defaults.
- After fetch, subscribed labeler DIDs are cached per-DID and applied as `atproto-accept-labelers` request headers for appview calls.

#### 1.2 Preference mutations

All mutations follow read-modify-write against the raw array then invalidate/refetch (`index.ts` mutations, each `client.call(<sdk action>)` then `invalidateQueries(preferencesQueryKey)`):

| Mutation | Behavior | Record touched |
|---|---|---|
| `setContentLabelPref(label, visibility, labelerDid?)` | Upserts a `#contentLabelPref {label, visibility, labelerDid?}`; global when `labelerDid` undefined | contentLabelPref |
| `setAdultContentEnabled(enabled)` | Upserts `#adultContentPref {enabled}` | adultContentPref |
| `setFeedViewPrefs(partial)` | Merges partial into the `feed:"home"` `#feedViewPref` (`index.ts:234-251`) | feedViewPref |
| `setThreadViewPrefs(partial)` | Merges into `#threadViewPref` | threadViewPref |
| `overwriteSavedFeeds(feeds)` | Replaces `#savedFeedsPrefV2.items` wholesale (used by drag-reorder) | savedFeedsPrefV2 |
| `addSavedFeeds([{type,value,pinned}])` | Appends with generated TID `id`s | savedFeedsPrefV2 |
| `updateSavedFeeds(feeds)` | Updates matching `id`s (pin/unpin) | savedFeedsPrefV2 |
| `removeSavedFeeds([id])` | Removes by `id` | savedFeedsPrefV2 |
| `replaceForYouWithDiscoverFeed` | Composite: remove one config, add/update pinned Discover (`index.ts:325-362`) | savedFeedsPrefV2 |
| `upsertMutedWords / updateMutedWord / removeMutedWord(s)` | CRUD over `#mutedWordsPref.items`; each `MutedWord {id?, value, targets:[content\|tag], actorTarget?('all'\|'exclude-following'), expiresAt?}` | mutedWordsPref |
| `hidePost / unhidePost (uri)` | Adds/removes uri in `#hiddenPostsPref.items` (mutation lives in the sdk; consumed by post menus) | hiddenPostsPref |
| `queueNudges / dismissNudges (names)` | Mutates `#bskyAppStatePref.queuedNudges` | bskyAppStatePref |
| `setActiveProgressGuide(guide?)` | Sets/clears `#bskyAppStatePref.activeProgressGuide` | bskyAppStatePref |
| `setIsBetaUser(bool)` | Sets `#bskyAppStatePref.isBetaUser` | bskyAppStatePref |
| `setVerificationPrefs({hideBadges})` | Upserts `#verificationPrefs` | verificationPrefs |
| `setInterests(tags)` | Upserts `#interestsPref.tags` (onboarding) | interestsPref |
| `setBirthDate(date)` | Upserts `#personalDetailsPref.birthDate`; drives `userAge` and adult-content gating | personalDetailsPref |
| clear-all (`useClearPreferencesMutation`) | `putPreferences({preferences: []})` — dev/testing surface | all |

SavedFeeds v2 model (verified in petrel-kotlin `AppBskyActorDefsSavedFeed`): `{id: String (TID), type: "feed"|"list"|"timeline", value: String (at-uri or "following"), pinned: Boolean}`. The v1 `#savedFeedsPref {pinned[], saved[]}` is legacy and only migrated-from, never written by the modern client.

**Acceptance criteria**
- Every mutation is atomic w.r.t. the whole preferences array (serialize concurrent writers behind a mutex; last-write-wins on the server is accepted).
- Mutations optimistically update the local bundle, then refetch to reconcile; failure surfaces an error and rolls back to the pre-mutation bundle.
- Muted-word writes must sanitize per sdk behavior: leading `#` stripped into a `tag` target.

#### 1.3 Edge cases the code reveals
- Age gating: when age assurance denies full access, moderation prefs are overridden read-side (adult content forced off) without writing anything (`index.ts:119-139`). Android: out of scope for v1 but the read path must support an override transform.
- `birthDate` string↔Date coercion on cache hydration (`index.ts:142-147`).
- `feedViewPrefs.hideRepliesByUnfollowed/hideRepliesByLikeCount` are legacy: read, never enforced.
- Thread prefs: `useThreadPreferences.ts` reads sort with local overrides for the v2 thread UI; unknown sorts must pass through (string, not enum-restricted).

---

### INFRA-2: ModerationEngine

**Source:** social-app consumes the sdk's decision engine everywhere (`moderatePost`, `moderateProfile` — grep hits across `src/state/queries/post-feed.ts`, `notifications/feed.ts`, `usePostThread/views.ts`, `search-posts-v2.ts`, `actor-autocomplete.ts`, messages screens); presentation in `src/components/moderation/*` (`ContentHider.tsx`, `PostHider.tsx`, `ScreenHider.tsx`, `PostAlerts.tsx`, `ProfileHeaderAlerts.tsx`, `LabelsOnMe.tsx`, `LabelPreference.tsx`, `ModerationDetailsDialog.tsx`); labeler config in `src/state/queries/preferences/moderation.ts` and `src/state/session/{moderation,additional-moderation-authorities}.ts`; descriptions in `src/lib/moderation/*`.

#### 2.1 Decision model (port target)

The engine takes a subject + `ModerationOpts {userDid, prefs: ModerationPrefs, labelDefs: Map<labelerDid, List<InterpretedLabelValueDefinition>>}` and produces a `ModerationDecision` holding an ordered list of causes. `decision.ui(context)` collapses causes into a `ModerationUI`. (These are the upstream **TypeScript** names; the Kotlin port's canonical names are `ModerationUi` and `InterpretedLabelDefinition` — see the Normative interface appendix, §A2.)

- Contexts: `profileList`, `profileView`, `avatar`, `banner`, `displayName`, `contentList`, `contentView`, `contentMedia`.
- `ModerationUI` fields: `filter` (remove from listings), `blur` (cover with interstitial), `alert` (negative warning chip), `inform` (neutral chip), `noOverride` (interstitial cannot be expanded).
- Cause types and priority (highest wins for blur attribution): `!hide` label (3) > `blocking`/`blocked-by`/`block-other` (4) > hard label like `porn` when hide (5) > `muted` (6) > `mute-word`/`hidden` (6) > labels with warn (7-8).
- Behavior of a label is determined by its definition: `blurs: content|media|none`, `severity: alert|inform|none`, `defaultSetting: ignore|warn|hide`, `adultOnly: Boolean`, plus which target it applies to (account labels flow to profile+content of that account; profile labels only to profile surfaces; post labels to content surfaces).
- Global (bundled) label definitions: `!hide` (hide-all, noOverride, non-configurable), `!warn` (blur, non-configurable), `!no-unauthenticated` (logged-out hiding), `porn` (blur media, adult), `sexual` (blur media, adult), `nudity` (blur media, non-adult default warn), `graphic-media` (blur media, adult). All others come from labeler service definitions.
- `neg: true` labels negate a previously applied label (already handled in Android's `ContentFilterService.shouldHidePost` — keep).
- `adultOnly` labels behave as `hide` whenever `adultContentEnabled == false`.
- Self-authored content is never filtered by the viewer's own account-level mute/block causes but labels still show (sdk behavior; social-app relies on it for "labels on me" — `LabelsOnMe.tsx`).
- No-op guarantee: absence of causes yields a UI with all flags false (render unmodified).

Muted-word matching (sdk semantics, consumed by feed/thread/notifications):
- Targets: `content` matches post text + alt text facets; `tag` matches hashtags only.
- Case-insensitive; single-token words match on word boundaries (punctuation-insensitive); multi-word phrases match as substring; words longer than the post are skipped.
- `expiresAt` in the past disables the word; `actorTarget: "exclude-following"` skips posts whose author the viewer follows.

Blocks/mutes/hidden posts as causes:
- `viewer.blocking` / `viewer.blockedBy` / `viewer.blockingByList` → filter + blur everywhere, noOverride on content.
- `viewer.muted` / `viewer.mutedByList` → filter in listings, blur with override in thread/profile.
- `moderationPrefs.hiddenPosts` (uris) → filter + blur (contentList) with override.

#### 2.2 Labeler definitions

- `useMyLabelersQuery` (`preferences/moderation.ts:9-36`): labeler DID set = app labelers (global constant, Bluesky moderation authority + geolocation-mandated authorities) ∪ subscribed labelers from prefs; optionally excluding non-configurable authorities.
- Definitions fetched via `app.bsky.labeler.getServices` `{dids, detailed:true}` → `LabelerViewDetailed.policies.labelValueDefinitions`, interpreted per labeler (`interpretLabelValueDefinitions`) into the `labelDefs` map keyed by creator DID (`preferences/moderation.ts:38-51`). Petrel-kotlin: `AppBskyLabelerGetServices` with output views union `LabelerView | LabelerViewDetailed`; `ComAtprotoLabelDefsLabelValueDefinition {identifier, severity, blurs, defaultSetting?, adultOnly?, locales[]}`.
- Subscription limit: max 20 labelers (sdk-enforced; UI blocks subscribing past the cap).
- Regional mandatory authorities (`additional-moderation-authorities.ts`): a static country→labeler-DID table applied by geolocation; these are non-configurable (user cannot lower their settings) and are merged into the app-labelers header set.
- Header plumbing: every appview request carries `atproto-accept-labelers: did1, did2;redact, ...` where the global authority gets `;redact`. PDS/chat clients send none (`session/moderation.ts` comments; `clients.ts`).

**Acceptance criteria**
- `moderatePost(post, opts)` and `moderateProfile(profile, opts)` return decisions whose `ui(context)` drives: feed filtering (drop when `contentList.filter`), content interstitials (blur + reveal unless `noOverride`), media blur (contentMedia), avatar blur, alert/inform chips with source attribution ("Labeled by X").
- Label preference resolution order: per-labeler `contentLabelPref` > global `contentLabelPref` > definition `defaultSetting` > `warn`.
- Definitions cached (Room) and refreshed opportunistically; a labeler that fails to load falls back to global label behaviors only.

#### 2.3 Presentation contracts (consumed by other areas; specified here for the shared composables)
- `ContentHider` (`ContentHider.tsx`): wraps content; when `modui.blur`, renders a labeled cover with "Show"/"Hide" toggle, hidden when `noOverride`; taps expose `ModerationDetailsDialog` data (cause name, description, labeler).
- `PostHider` (`PostHider.tsx`): same for feed post rows; filtered rows never mount.
- `PostAlerts`/`ProfileHeaderAlerts`: chips for `alert`/`inform` causes.
- `ScreenHider` (`ScreenHider.tsx`): whole-screen interstitial for profile views (blocking/blocked-by/`!hide`).

---

### INFRA-3: Multi-account sessions

**Source:** `social-app/src/state/session/{index.tsx,reducer.ts,types.ts,session-core.ts,util.ts}`, `src/state/persisted/schema.ts`.

#### 3.1 Behavior inventory
- The app persists an **accounts list** plus a `currentAccount` reference (`persisted/schema.ts:60-66`); each `SessionAccount` carries did, handle, service URL, email/emailConfirmed, tokens.
- API surface (`session/types.ts`): `createAccount`, `login`, `logoutCurrentAccount` (keeps the account in the list, drops its tokens), `logoutEveryAccount`, `resumeSession(account, isSwitchingAccounts)`, `removeAccount`, `partialRefreshSession`, `refreshSession`.
- Reducer invariants (`reducer.ts`): stale session bundles can't mutate current state (guard at `reducer.ts:81-93`); `network-error` refresh events are treated as transient and never log the user out (`reducer.ts:90-93`); an `expired` event clears that account's tokens and, if it is current, logs out to the public state.
- Switching accounts: `resumeSession` builds a fresh client bundle for the target account, then dispatches `switched-to-account` — the old account remains in the list with valid tokens (fast switch-back, no re-auth).
- On becoming current, an account's moderation is configured synchronously from the per-DID labeler cache before any request (`session/moderation.ts:72-94`).
- Per-account scoping: preferences cache, labeler cache, drafts, notification state are all keyed by DID in device storage (`accountStorage.set([did, 'labelers'], ...)`).

#### 3.2 Android current state (verified)
- `data/auth/SessionManager.kt` — exactly one session slot in EncryptedSharedPreferences (single `user_did` key). Legacy token fields retained for migration only.
- `data/auth/AndroidGatewaySessionStore.kt` — **already multi-DID capable**: `saveSession(did, sessionId)`, `getSession(did)`, `getAllDids()`, `getCurrentDid()/setCurrentDid(did?)`. The gateway (nest) session store is the canonical auth state.
- `AuthRepository` restores by `gatewaySessionStore.getCurrentDid()`, runs MLS init on all auth paths (verified), exposes single `AuthState {Loading, Authenticated(did), Unauthenticated}`.
- `di/DatabaseModule.kt` — `provideMLSDatabase` resolves DID **once at app start** (`sessionManager.getSession()?.did ?: "anonymous"`) and `MLSDatabase.create` is a global `INSTANCE` singleton that **ignores the userDID argument when already set** (`MLSDatabase.kt:553-555`) — the documented cross-account leak. `DatabaseProvider` (same file, lines 260-325) already maintains a correct per-DID map but callers largely inject the singleton DAOs.
- `AppDatabase` is one global unencrypted-name DB (`catbird_app.db`); `cached_posts`/`feed_cursors` rows carry an `ownerDid` in `FeedRepository`, but the outbox and DB file are not account-scoped.

**Acceptance criteria**
- N accounts persist concurrently (gateway session id per DID and/or OAuth tokens per DID); switching does not destroy the outgoing account's session.
- Every per-user store — MLSDatabase (file per DID, already true modulo the singleton bug), AppDatabase rows, preferences cache, shadow caches, WorkManager jobs — is keyed by DID; switching accounts swaps them atomically and MLS re-initializes for the incoming DID (preserve existing `initializeMLSCore` flow).
- Logout of current account keeps other accounts; "remove account" additionally deletes its local data (gateway session, MLS DB via existing `clearMLSData`).
- The MLSDatabase singleton bug is fixed: two different DIDs can never receive the same database instance.
- **Preserve Catbird-specific auth**: nest gateway OAuth (Chrome Custom Tabs) remains the login path; MLS lifecycle hooks run on switch exactly as they run on login today.

---

### INFRA-4: Post/Profile shadow (optimistic interaction state)

**Source:** `social-app/src/state/cache/post-shadow.ts`, `profile-shadow.ts`, `types.ts`.

#### 4.1 Post shadow
- Shadow fields (`post-shadow.ts:23-32`): `likeUri` (`'pending'` sentinel while the write is in flight, then real at-uri, `undefined` = unliked), `repostUri` (same), `isDeleted` (renders tombstone `POST_TOMBSTONE`), `embed` (quote-embed replacement, e.g. detached quotes), `pinned`, `optimisticReplyCount`, `bookmarked`.
- Merge math (`mergeShadow`, lines 79-168): counts derive from the delta between the post's server `viewer` state and the shadow (`wasLiked` vs `isLiked` → ±1), clamped ≥ 0; reply count is absolute-set; `viewer.like/repost/pinned/bookmarked` overridden only when the key is present in the shadow (a tri-state "unset / set-to-null / set-to-value" distinction — `'likeUri' in shadow`).
- Update fanout (`updatePostShadow`, lines 170-182): one call updates every cached copy of the post URI across feeds, notifications, threads, search, quotes, bookmarks, then emits a per-URI event; every mounted view of that post re-merges. This is the single writer for like/unlike, repost, delete, bookmark, pin, embed-detach, optimistic reply counts.
- Embed replacement only applies when shadow embed's type matches the post embed's type (record / recordWithMedia) — lines 128-143. Its one real use is quote detachment: `useToggleQuoteDetachmentMutation` (`state/queries/postgate/index.ts:167-255`) writes a detached-quote embed onto the *quoting* post's shadow, then upserts `app.bsky.feed.postgate.detachedEmbeddingUris` on the quoted post.
- Thread mute is a sibling optimistic cache in social-app (`state/cache/thread-mutes.tsx`, seeded from `post.viewer.threadMuted`, consumed by `feed-manip.ts:37,47,368` to drop muted-thread slices). **Android divergence:** rather than a second cache, Android folds both of these into `PostShadow` as `threadMuted` and `detachedQuoteUris` (Task 7) so one manager remains the single writer for all per-post optimistic state.

#### 4.2 Profile shadow
- Fields (`profile-shadow.ts:42-51`): `followingUri`, `muted`, `mutedOnlyReposts`, `blockingUri`, `verification`, `status`, `activitySubscription`; merged into `viewer.*` the same tri-state way.
- `usePostAuthorShadowFilter` (lines 147-214): feeds listen for block/mute shadow updates of any rendered author and drop that author's posts live.
- Non-React consumers can subscribe to all updates (`listenProfileShadowUpdate`).

#### 4.3 Android current state (verified)
- `services/feed/PostShadowManager.kt` exists (ConcurrentHashMap + SharedFlow) but has **zero call sites** — dead code. Its merge model is wrong for parity (stores absolute counts, no tri-state, no tombstone/pinned/embed).
- Five ViewModels hand-roll optimistic state with the literal sentinel `"optimistic_temp_uri"` and per-VM `rawPosts` copies: `feature/home/FeedViewModel.kt` (lines 213-267), `feature/thread/ThreadViewModel.kt`, `feature/profile/ProfileViewModel.kt`, `feature/feeds/FeedDetailViewModel.kt`, `feature/bookmarks/BookmarksViewModel.kt`. State diverges across screens (liking in thread doesn't update the feed).
- `services/interactions/PostInteractionService.kt` performs the record writes (`like/unlike/repost/unrepost/reply` via `com.atproto.repo.createRecord/deleteRecord`) and returns real URIs — a good seam to hang shadow commits on.

**Acceptance criteria**
- One process-wide manager per interaction domain (post, profile); a like performed on any screen is reflected on every screen rendering that URI within one frame-ish (Flow emission).
- In-flight writes use a `Pending` marker (not a fake uri string); failure rolls the shadow entry back; success replaces `Pending` with the server uri.
- Tombstone (`isDeleted`) removes the post from all listings and renders "post deleted" in thread contexts.
- Shadows are cleared on account switch (INFRA-3) and never persisted.

---

## Part 2 — Gap Table

| # | Spec feature | Android status | Android reference |
|---|---|---|---|
| 1.1 | `getPreferences` fetch + typed bundle assembly | **absent** — no call site anywhere | (none; typed API ready in `petrel/generated/.../AppBskyActorGetPreferences.kt`) |
| 1.1 | Defaults (home feed prefs, thread sort, logged-out label defaults) | **partial** — device-local equivalents with different defaults | `data/settings/SettingsRepository.kt:96-118,202-218` |
| 1.1 | Labeler DID caching + `atproto-accept-labelers` header | **absent** | no header support wired; `petrel/network/NetworkService.kt` |
| 1.2 | `putPreferences` read-modify-write, unknown-pref preservation | **absent** — no `putPreferences` call in app | — |
| 1.2 | Content-label prefs (per label, per labeler) | **partial** — device-local 3-state per label, never sent, never enforced in feeds | `SettingsRepository.kt:108-117`, `feature/settings/ModerationSettingsViewModel.kt` |
| 1.2 | Adult content toggle | **partial** — device-local only | `SettingsRepository.kt:98-102` |
| 1.2 | Saved feeds v2 (pin/unpin/reorder/add/remove) | **partial** — feeds read via `getActorFeeds`/local list, no savedFeedsPrefV2 write | `feature/home/FeedViewModel.kt` (`loadSavedFeeds`), `data/repository/FeedRepository.kt` |
| 1.2 | Muted words CRUD + matching | **absent** | — |
| 1.2 | Hidden posts | **partial** — `FeedTuner.TunerSettings.hiddenPosts` plumbed but always empty; no persistence | `services/feed/FeedTuner.kt:38,82` |
| 1.2 | Feed view prefs (hideReplies/hideReposts/hideQuotePosts) | **partial** — device-local toggles enforced client-side, not synced | `SettingsRepository.kt:204-218`, `FeedViewModel.kt:26-31` |
| 1.2 | Thread view prefs (sort + `lab_treeViewEnabled`) | **partial** — device-local enum, missing `hotness`/`random`; no tree-view flag at all | `SettingsRepository.kt:40-49,104-106` |
| 1.2 | Birth date (`#personalDetailsPref`) | **absent** | — |
| 1.2 | Interests, verification prefs, bskyAppState (nudges/NUX), postInteractionSettings | **absent** | — |
| 2.1 | Moderation decision engine (`moderatePost`/`moderateProfile`, contexts, causes) | **absent** — only a flat label→SHOW/WARN/HIDE filter exists, and it is dead code | `services/moderation/ContentFilterService.kt` (no call sites), `domain/model/ModerationModels.kt:20-45` |
| 2.1 | Muted-word matcher | **absent** | — |
| 2.1 | Block/mute/hidden causes in feeds | **partial** — `FeedTuner.shouldShow` supports sets, but tuner is dead code and sets are never populated | `services/feed/FeedTuner.kt:81-88` |
| 2.2 | `app.bsky.labeler.getServices` + label definitions | **absent** — typed client exists, unused | `petrel/generated/.../AppBskyLabelerGetServices.kt` |
| 2.2 | Labeler subscription management (max 20) | **absent** | — |
| 2.3 | ContentHider/PostHider/alert chips/ScreenHider | **absent** — no blur interstitials anywhere | `ui/` (none) |
| 2.x | Reporting, mute/block actor, muted+blocked lists | **present** (raw-JSON impl) | `data/repository/ModerationRepository.kt` (uses `performRequest<JsonElement>` — migrate) |
| 3.1 | Multi-account persistence + fast switching | **absent** — single slot | `data/auth/SessionManager.kt:38-121` |
| 3.1 | Gateway store multi-DID primitives | **present** (unused beyond current DID) | `data/auth/AndroidGatewaySessionStore.kt:40-68` |
| 3.1 | Per-DID MLSDatabase isolation | **partial + bug** — per-DID file naming exists but global `INSTANCE` ignores DID; singleton DAO providers pin app-start DID | `data/local/db/MLSDatabase.kt:538-560`, `di/DatabaseModule.kt:102-213` |
| 3.1 | Per-DID AppDatabase scoping | **partial** — `ownerDid` on cached feed rows only; outbox unscoped | `data/local/entities/*.kt`, `data/outbox/*` |
| 3.1 | Account switcher UI | **absent** | `feature/settings/AccountSettingsScreen.kt` (single account) |
| 4.1 | Central post shadow with tri-state merge + fanout | **absent (dead code)** — per-VM `"optimistic_temp_uri"` sentinels instead | `services/feed/PostShadowManager.kt` (0 call sites); `feature/home/FeedViewModel.kt:213-267` et al. |
| 4.1 | Tombstone / pinned / embed-detach / optimistic reply count | **absent** | — |
| 4.1 | Thread mute (`viewer.threadMuted`) + detached-quote shadow | **absent** — no mute-thread action, no postgate write | — |
| 4.2 | Profile shadow (follow/mute/block fanout, author filter) | **absent** — per-VM follow toggles | `feature/profile/ProfileViewModel.kt` |

---

## Part 3 — Implementation Plan

**Goal:** Land the four shared-infrastructure systems (server prefs, moderation engine, multi-account, interaction shadows) as typed, tested, Hilt-injected singletons that every parity area (feeds, thread, profile, settings, notifications, search) can consume, while preserving Catbird's nest-gateway OAuth and MLS stack.

**Architecture:** Repositories own network + Room persistence and expose `StateFlow`/`Flow` state; two new process singletons (`PostShadowManager`, `ProfileShadowManager`) provide optimistic overlays that ViewModels `combine` with repository data; a pure-Kotlin `ModerationEngine` (no Android deps) computes decisions from the preferences bundle + cached labeler definitions. Multi-account lands as an `AccountManager` layered on the existing `AndroidGatewaySessionStore`, with all per-user storage resolved through per-DID providers instead of app-start singletons.

**Tech Stack:** Kotlin 2.x, Jetpack Compose + Material 3 (incl. adaptive), Hilt, Room (+SQLCipher for MLS), petrel-kotlin typed client (`atProtoClient.app.bsky.*`), kotlinx.serialization, Timber, WorkManager, JUnit4 + MockK + Robolectric, Compose UI Test.

**Spec:** Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/01-infra.md`).

**Global Constraints:** Kotlin 2.x, 4-space indent, `kotlin.code.style=official`; Compose M3 + adaptive; Hilt DI; Room; prefer petrel-kotlin typed client over `performRequest<JsonElement>` (migrate raw call sites when touched); Timber logging; minSdk 26; Conventional Commits sealed via jj (`feat:`, `fix:` …); never hand-edit `petrel/generated` or `mlsffi` outputs; MLS chat and nest gateway OAuth are load-bearing and must keep working after every task.

---

### Task 1: Preferences domain model + union mapper

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/prefs/model/BskyPreferences.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/prefs/model/PreferencesMapper.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/prefs/PreferencesMapperTest.kt`

**Interfaces:**
- Consumes: `blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion` (all 17 variants incl. `Unexpected`), `AppBskyActorDefsSavedFeed`, `AppBskyActorDefsMutedWord`, `AppBskyActorDefsContentLabelPref`.
- Produces:
```kotlin
enum class LabelPreference { IGNORE, WARN, HIDE }   // wire values "ignore"/"warn"/"hide"
data class SavedFeed(val id: String, val type: SavedFeedType, val value: String, val pinned: Boolean)
enum class SavedFeedType { FEED, LIST, TIMELINE, UNKNOWN }
data class MutedWord(
    val id: String?, val value: String, val targets: Set<MutedWordTarget>,
    val actorTarget: String?, val expiresAt: Instant?,
)
enum class MutedWordTarget { CONTENT, TAG }
data class ModerationPrefs(
    val adultContentEnabled: Boolean,
    val labels: Map<String, LabelPreference>,                    // global
    val labelersPrefs: Map<String, Map<String, LabelPreference>>, // labelerDid -> label -> pref
    val labelers: List<String>,                                   // subscribed labeler DIDs
    val mutedWords: List<MutedWord>,
    val hiddenPosts: Set<String>,
)
data class FeedViewPrefs(val hideReplies: Boolean, val hideReposts: Boolean, val hideQuotePosts: Boolean)
data class ThreadViewPrefs(
    val sort: String,             // "hotness"|"oldest"|"newest"|"most-likes"|"random"|passthrough
    val treeViewEnabled: Boolean, // wire field lab_treeViewEnabled
)
data class BskyPreferences(
    val moderationPrefs: ModerationPrefs,
    val savedFeeds: List<SavedFeed>,
    val feedViewPrefs: FeedViewPrefs,
    val threadViewPrefs: ThreadViewPrefs,
    val interests: List<String>,
    val birthDate: Instant?,
    val verificationHideBadges: Boolean,
    val postInteractionSettings: AppBskyActorDefsPostInteractionSettingsPref?,
    /** Raw entries this model does not interpret (incl. Unexpected) — MUST be re-emitted on write. */
    val passthrough: List<AppBskyActorDefsPreferencesPreferencesUnion>,
)
object PreferencesMapper {
    fun fromUnion(raw: List<AppBskyActorDefsPreferencesPreferencesUnion>): BskyPreferences
    fun toUnion(prefs: BskyPreferences): List<AppBskyActorDefsPreferencesPreferencesUnion>
    val LOGGED_OUT_DEFAULTS: BskyPreferences   // every default label -> HIDE, adult off (spec 1.1)
    val DEFAULT_HOME_FEED_PREFS: FeedViewPrefs // all false
    val DEFAULT_THREAD_VIEW_PREFS: ThreadViewPrefs // sort = "hotness", treeViewEnabled = false
}
```

**Depends on:** —
**Size:** M

- [ ] Implement `fromUnion`: fold the array; `SavedFeedsPrefV2` → items with `type` mapped and `UNKNOWN` **filtered out of `savedFeeds` but kept in `passthrough`** (spec 1.1); `FeedViewPref` used only when `feed == "home"`, merged over `DEFAULT_HOME_FEED_PREFS`; `ThreadViewPref` → `ThreadViewPrefs(sort = sort ?: "hotness", treeViewEnabled = labTreeViewEnabled ?: false)`; `ContentLabelPref` split into global vs per-labeler maps by `labelerDid`; legacy `SavedFeedsPref` (v1) goes to `passthrough` untouched. `DeclaredAgePref` is read-only → passthrough.
- [ ] Implement `toUnion` as the exact inverse: emit one union entry per non-default interpreted section **plus every passthrough entry verbatim**; round-trip property `toUnion(fromUnion(x))` must preserve any entry it does not semantically edit.
- [ ] Sanitize muted words on construction: strip leading `#` and add `TAG` target (spec 1.2).
- [ ] `PreferencesMapperTest`: round-trip with an `Unexpected(JsonElement)` entry; savedFeeds unknown-type filtering; home-feed default merge. Representative test:
```kotlin
@Test
fun `unknown preference types survive a round trip`() {
    val unknown = AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(
        buildJsonObject { put("\$type", "app.bsky.actor.defs#futurePref"); put("x", 1) }
    )
    val adult = AppBskyActorDefsPreferencesPreferencesUnion.AdultContentPref(
        AppBskyActorDefsAdultContentPref(enabled = true)
    )
    val model = PreferencesMapper.fromUnion(listOf(unknown, adult))
    assertTrue(model.moderationPrefs.adultContentEnabled)
    val out = PreferencesMapper.toUnion(model)
    assertTrue(out.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected })
}
```

---

### Task 2: PreferencesRepository (fetch, cache, mutate) — INFRA-1 core

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/prefs/PreferencesRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/local/entities/PreferencesCacheEntity.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/local/dao/PreferencesCacheDao.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/local/db/AppDatabase.kt` (add entity + DAO, bump version, migration)
- Modify: `app/src/main/kotlin/blue/catbird/di/RepositoryModule.kt` (provide repository), `app/src/main/kotlin/blue/catbird/di/DatabaseModule.kt` (provide DAO)
- Test: `app/src/test/kotlin/blue/catbird/data/prefs/PreferencesRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` typed calls `app.bsky.actor.getPreferences(AppBskyActorGetPreferencesParameters())` / `putPreferences(AppBskyActorPutPreferencesInput(preferences))`; `PreferencesMapper` (Task 1); `AuthRepository.authState` for current DID.
- Produces:
```kotlin
@Singleton
class PreferencesRepository @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val dao: PreferencesCacheDao,
    private val authRepository: AuthRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** SWR: cached bundle immediately, revalidated on subscribe/refresh. Logged-out => LOGGED_OUT_DEFAULTS. */
    val preferences: StateFlow<BskyPreferences>
    suspend fun refresh(): Result<BskyPreferences>

    suspend fun setAdultContentEnabled(enabled: Boolean): Result<Unit>
    suspend fun setContentLabelPref(label: String, pref: LabelPreference, labelerDid: String?): Result<Unit>
    suspend fun setFeedViewPrefs(transform: (FeedViewPrefs) -> FeedViewPrefs): Result<Unit>
    /** Partial write: null argument = leave that field untouched. Replaces the old setThreadViewSort. */
    suspend fun setThreadViewPrefs(sort: String? = null, treeViewEnabled: Boolean? = null): Result<Unit>
    suspend fun overwriteSavedFeeds(feeds: List<SavedFeed>): Result<Unit>
    suspend fun addSavedFeeds(feeds: List<SavedFeed>): Result<Unit>        // ids generated via Tid.next()
    suspend fun updateSavedFeeds(feeds: List<SavedFeed>): Result<Unit>
    suspend fun removeSavedFeeds(ids: List<String>): Result<Unit>
    suspend fun upsertMutedWords(words: List<MutedWord>): Result<Unit>
    suspend fun updateMutedWord(word: MutedWord): Result<Unit>
    suspend fun removeMutedWords(words: List<MutedWord>): Result<Unit>
    suspend fun hidePost(uri: String): Result<Unit>
    suspend fun unhidePost(uri: String): Result<Unit>
    suspend fun addLabeler(did: String): Result<Unit>                       // enforce max 20
    suspend fun removeLabeler(did: String): Result<Unit>
    suspend fun setVerificationHideBadges(hide: Boolean): Result<Unit>
    suspend fun setInterests(tags: List<String>): Result<Unit>
    suspend fun setBirthDate(date: LocalDate): Result<Unit>                 // #personalDetailsPref.birthDate
}
```

**Consumer contract (normative for every other plan doc):** `preferences` is a **non-null** `StateFlow<BskyPreferences>` seeded with `PreferencesMapper.LOGGED_OUT_DEFAULTS`. There are **no per-field accessor methods** — consumers derive their own flows with `preferences.map { it.<field> }.distinctUntilChanged()`. Writes go only through the explicit mutators listed above.
**Depends on:** Task 1
**Size:** L

- [ ] Room cache: `PreferencesCacheEntity(ownerDid: String @PrimaryKey, rawJson: String, fetchedAtMs: Long)` storing the **raw union array JSON** (not the interpreted model) so schema evolution never loses data. DAO: `@Query("SELECT * FROM preferences_cache WHERE ownerDid = :did") suspend fun get(did: String): PreferencesCacheEntity?` + `@Upsert suspend fun put(e: PreferencesCacheEntity)` + `@Query("DELETE FROM preferences_cache WHERE ownerDid = :did") suspend fun clear(did: String)`.
- [ ] Implement the write engine — all mutations funnel through one serialized read-modify-write (spec 1.2 atomicity):
```kotlin
private val writeMutex = Mutex()

private suspend fun mutate(transform: (BskyPreferences) -> BskyPreferences): Result<Unit> =
    writeMutex.withLock {
        runCatching {
            val fresh = fetchRemote().getOrThrow()          // always mutate latest server state
            val updated = transform(fresh)
            val input = AppBskyActorPutPreferencesInput(
                preferences = AppBskyActorDefsPreferences(PreferencesMapper.toUnion(updated))
            )
            val resp = atProtoClient.app.bsky.actor.putPreferences(input)
            check(resp.responseCode in 200..299) { "putPreferences failed: ${resp.responseCode} ${resp.errorBody}" }
            publish(updated)                                 // optimistic local state + Room cache
        }.onFailure { Timber.e(it, "preferences mutation failed"); refreshQuietly() }
    }
```
  (Adjust `AppBskyActorDefsPreferences` construction to the generated type's actual shape — it wraps `List<...Union>`.)
- [ ] `preferences` StateFlow: seeded from Room for the current DID (fall back to `LOGGED_OUT_DEFAULTS`), revalidated on `authState` transitions to `Authenticated` and on `refresh()`. On account switch (INFRA-3) re-seed from the new DID's row.
- [ ] Implement each mutation as a `mutate { ... }` lambda; `setContentLabelPref` writes into `labels` or `labelersPrefs[labelerDid]`; `setThreadViewPrefs(sort, treeViewEnabled)` merges only the non-null arguments into `#threadViewPref` (`sort` → `sort`, `treeViewEnabled` → wire field `lab_treeViewEnabled`) and rejects nothing — unknown sort strings pass through per spec 1.3; `setBirthDate` upserts `#personalDetailsPref.birthDate` (serialize as an ISO-8601 instant at UTC midnight; `#declaredAgePref` is read-only and stays in `passthrough`); `addSavedFeeds` generates TIDs via `blue.catbird.util.Tid.next(clock)` (create it here — 13-char base32-sortable, standard TID layout; it is the single TID generator for the whole program); `addLabeler` fails with `IllegalStateException("Max 20 labelers")` at the cap.
- [ ] On every successful fetch: persist subscribed labeler DIDs per-DID (SharedPreferences `labelers_<did>` keyset) and invoke the accept-labelers header configuration (Task 4 seam; until Task 4 lands, store only).
- [ ] One-shot migration from device-local `SettingsRepository`: on first successful fetch for a DID, if migration flag unset and server has no `contentLabelPref`/`feedViewPref` entries, push local `adultContentEnabled`, `contentLabel_*` (SHOW→IGNORE/WARN/HIDE), `feedHide*`, `threadSort` (OLDEST→"oldest", NEWEST→"newest", MOST_LIKED→"most-likes") via one `mutate`; then mark `prefs_migrated_<did>=true`. If the server already has entries, server wins and local values are abandoned. **This task is the SOLE owner of the legacy thread-sort migration** (the ordinal-encoded `SettingsRepository.threadSort` enum, including `MOST_LIKED -> "most-likes"`): no other plan doc — thread, settings, or otherwise — may read, re-map, or re-migrate the legacy key. Downstream docs read `preferences.map { it.threadViewPrefs }` only.
- [ ] `PreferencesRepositoryTest` (MockK `ATProtoClient` network layer, in-memory DAO fake). Representative test:
```kotlin
@Test
fun `setContentLabelPref round-trips through putPreferences and preserves unknown prefs`() = runTest {
    coEvery { network.getPreferences() } returns serverBundleWith(unknownPref, adultPref(enabled = false))
    coEvery { network.putPreferences(capture(putSlot)) } returns success()
    repo.setContentLabelPref("nudity", LabelPreference.HIDE, labelerDid = null).getOrThrow()
    val written = putSlot.captured.preferences
    assertTrue(written.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected })
    val label = written.filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref>().single()
    assertEquals("nudity", label.value.label); assertEquals("hide", label.value.visibility)
}
```

---

### Task 3: Wire preferences into existing consumers (replace device-local content prefs)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ModerationSettingsViewModel.kt`, `ContentMediaSettingsViewModel.kt`, `ModerationSettingsScreen.kt`, `ContentMediaSettingsScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedViewModel.kt` (filter source), `app/src/main/kotlin/blue/catbird/feature/thread/ThreadViewModel.kt` (sort source)
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (deprecate server-owned keys; keep theme/textSize/notification/MLS keys device-local)
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/MutedWordsScreen.kt`, `MutedWordsViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/MutedWordsViewModelTest.kt`

**Interfaces:**
- Consumes: `PreferencesRepository.preferences`, mutation methods (Task 2).
- Produces: `data class MutedWordsUiState(val words: List<MutedWord>, val isSaving: Boolean, val error: String?)`; `FeedViewModel` reads `FeedFilterState` from `preferences.map { it.feedViewPrefs }` instead of `SettingsRepository.observeFeedHide*`; `ThreadViewModel` maps `threadViewPrefs.sort` ("hotness" falls back to existing default ordering until the thread area implements hotness) and `threadViewPrefs.treeViewEnabled`; both are written back via `setThreadViewPrefs(sort = …)` / `setThreadViewPrefs(treeViewEnabled = …)`.

**Depends on:** Task 2
**Size:** M

- [ ] Swap `FeedViewModel.observeFilterSettings()` to collect `preferencesRepository.preferences` and build `FeedFilterState(hideReplies, hideReposts, hideQuotePosts)`; settings toggles call `setFeedViewPrefs { it.copy(hideReplies = ...) }`. Keep the existing reactive re-filter of `rawPosts`.
- [ ] Moderation settings screen: adult-content switch → `setAdultContentEnabled`; per-label rows now render `IGNORE/WARN/HIDE` (3 states, wire values) sourced from `moderationPrefs.labels`, written via `setContentLabelPref`. Adult-only labels disabled (forced HIDE visual) when adult content off.
- [ ] Muted words management screen (parity: `social-app/src/screens/Moderation/...` muted words dialog): list + add field (targets toggle "text & tags"/"tags only", duration → `expiresAt`, "exclude users you follow" → `actorTarget`), delete per row. All through Task 2 mutations.
- [ ] Mark the superseded `SettingsRepository` members `@Deprecated("server-synced via PreferencesRepository")` and remove their remaining readers; device-only keys (theme, text size, notification toggles, MLS push-failure notice, hideReadReceipts) stay.
- [ ] `MutedWordsViewModelTest`: adding a word calls `upsertMutedWords` with sanitized value and optimistically shows it; failure surfaces error and restores list (MockK relaxed repo, `runTest`).

---

### Task 4: Labeler definitions + accept-labelers headers — INFRA-2 part 1

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/LabelerDefinitionsRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/LabelDefs.kt` (models + bundled global defs)
- Create: `app/src/main/kotlin/blue/catbird/data/local/entities/LabelerDefsCacheEntity.kt`; Modify `AppDatabase.kt` + `DatabaseModule.kt` (DAO)
- Modify: `app/src/main/kotlin/blue/catbird/di/NetworkModule.kt` (header wiring)
- Test: `app/src/test/kotlin/blue/catbird/services/moderation/LabelerDefinitionsRepositoryTest.kt`

**Interfaces:**
- Consumes: `atProtoClient.app.bsky.labeler.getServices(AppBskyLabelerGetServicesParameters(dids, detailed = true))` → views union `LabelerViewDetailed { creator, policies: AppBskyLabelerDefsLabelerPolicies(labelValues, labelValueDefinitions: List<ComAtprotoLabelDefsLabelValueDefinition>) }`; `PreferencesRepository.preferences` for subscribed DIDs.
- Produces:
```kotlin
enum class LabelBlurs { CONTENT, MEDIA, NONE }
enum class LabelSeverity { ALERT, INFORM, NONE }
data class InterpretedLabelDefinition(
    val identifier: String, val blurs: LabelBlurs, val severity: LabelSeverity,
    val defaultSetting: LabelPreference, val adultOnly: Boolean,
    val configurable: Boolean, val localizedName: String?, val localizedDescription: String?,
    val definedBy: String?,   // labeler DID; null = global/bundled
)
object GlobalLabels { val DEFS: Map<String, InterpretedLabelDefinition> /* !hide,!warn,!no-unauthenticated,porn,sexual,nudity,graphic-media per spec 2.1 */ }
@Singleton
class LabelerDefinitionsRepository @Inject constructor(...) {
    /** labelerDid -> (identifier -> definition); refreshed when subscription set changes. */
    val labelDefs: StateFlow<Map<String, Map<String, InterpretedLabelDefinition>>>
    val labelers: StateFlow<List<AppBskyLabelerDefsLabelerViewDetailed>>
    suspend fun refresh(): Result<Unit>
    fun acceptLabelersHeaderValue(): String   // "did:plc:ar7c...;redact, did:plc:xxx, ..."
}
const val BSKY_MODERATION_DID = "did:plc:ar7c4by46qjdydhdevvrndac"
```

**Normative ownership:** `blue.catbird.services.moderation.LabelerDefinitionsRepository` is the **only** labeler-definitions cache in the program. 09-moderation's labeler screens, 05-profiles' labeler profiles, and settings surfaces all read `labelDefs` / `labelers` from this singleton; none of them calls `app.bsky.labeler.getServices` directly or caches definitions itself.

**Depends on:** Task 2
**Size:** M

- [ ] Fetch definitions for `setOf(BSKY_MODERATION_DID) + subscribed` (collect `preferences.map { it.moderationPrefs.labelers }.distinctUntilChanged()`), interpret each `ComAtprotoLabelDefsLabelValueDefinition` (identifier/severity/blurs/defaultSetting→`LabelPreference`, adultOnly, best-locale strings preferring device language then `en`), cache JSON per labeler DID in Room with fetch timestamp; serve cache when offline; skip failed labelers with a Timber warning (spec 2.2 fallback).
- [ ] Header wiring: `NetworkModule` registers a default-header provider on the petrel `NetworkService` sending `atproto-accept-labelers` on `app.bsky.*` endpoints, value = global authority with `;redact` + subscribed DIDs (excluding the global authority per spec 1.1). **If petrel-kotlin's `NetworkService` has no default-header hook, add one in the Petrel repo first (small change: a `defaultHeaders: () -> Map<String,String>` provider merged into `performRequest` headers) — cross-repo, flagged in Risks/Open Questions.** Restore stamped headers at cold start from the `labelers_<did>` cache written in Task 2 before the first prefs fetch completes.
- [ ] Skip geolocation-mandated regional authorities in v1 (documented divergence; open question).
- [ ] Test: subscribing to a labeler triggers a defs fetch and its custom label appears in `labelDefs`; a 500 from `getServices` keeps the previous cache. Representative body:
```kotlin
@Test
fun `custom labeler definitions are interpreted and cached`() = runTest {
    prefsFlow.value = prefsWithLabelers(listOf("did:plc:labeler1"))
    coEvery { network.getServices(match { "did:plc:labeler1" in it.dids }) } returns
        detailedViewWithDef(identifier = "spider", blurs = "media", severity = "alert", defaultSetting = "warn")
    repo.refresh().getOrThrow()
    val def = repo.labelDefs.value["did:plc:labeler1"]!!["spider"]!!
    assertEquals(LabelBlurs.MEDIA, def.blurs)
    assertEquals(LabelPreference.WARN, def.defaultSetting)
}
```

---

### Task 5: ModerationEngine core — INFRA-2 part 2

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/ModerationEngine.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/ModerationDecision.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/MutedWordMatcher.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/ModerationModule.kt` (bind engine; retire dead `ContentFilterService` binding — move file to `_trash/` only if unreferenced after Task 6)
- Test: `app/src/test/kotlin/blue/catbird/services/moderation/ModerationEngineTest.kt`, `MutedWordMatcherTest.kt`

**Interfaces:**
- Consumes: `InterpretedLabelDefinition` + `GlobalLabels` (Task 4), `ModerationPrefs` (Task 1), petrel post/profile views (`AppBskyFeedDefsPostView`, `AppBskyActorDefsProfileView*` — engine takes a thin subject adapter so domain models `FeedPost` can also feed it).
- Produces:
```kotlin
enum class ModerationContext { PROFILE_LIST, PROFILE_VIEW, AVATAR, BANNER, DISPLAY_NAME, CONTENT_LIST, CONTENT_VIEW, CONTENT_MEDIA }
sealed interface ModerationCause {
    val priority: Int
    data class Blocking(val uri: String) : ModerationCause { override val priority = 4 }
    data object BlockedBy : ModerationCause { override val priority = 4 }
    data object Muted : ModerationCause { override val priority = 6 }
    data class MutedWord(val word: String) : ModerationCause { override val priority = 6 }
    data object HiddenPost : ModerationCause { override val priority = 6 }
    data class Label(
        val label: String, val labelerDid: String?, val def: InterpretedLabelDefinition,
        val setting: LabelPreference, val target: LabelTarget, override val priority: Int,
    ) : ModerationCause
}
enum class LabelTarget { ACCOUNT, PROFILE, CONTENT }
data class ModerationUi(
    val filter: Boolean, val blur: Boolean, val alert: Boolean, val inform: Boolean,
    val noOverride: Boolean, val primaryCause: ModerationCause?,
)
class ModerationDecision internal constructor(private val causes: List<ModerationCause>, private val isMe: Boolean) {
    fun ui(context: ModerationContext): ModerationUi
    val allCauses: List<ModerationCause> get() = causes
}
data class ModerationSubjectPost(
    val uri: String, val authorDid: String, val text: String, val tags: List<String>,
    val altTexts: List<String>, val labels: List<ComAtprotoLabelDefsLabel>,
    val authorLabels: List<ComAtprotoLabelDefsLabel>, val authorViewer: ViewerRelation?, val embedAuthorDid: String?,
)
data class ViewerRelation(val muted: Boolean, val mutedByList: Boolean, val blocking: String?, val blockedBy: Boolean, val following: String?)
data class ModerationSubjectProfile(
    val did: String, val handle: String?, val displayName: String?, val description: String?,
    val labels: List<ComAtprotoLabelDefsLabel>, val viewer: ViewerRelation?,
)
/** Notification actor + (optional) subject post, moderated together — sdk `moderateNotification`. */
data class ModerationSubjectNotification(
    val author: ModerationSubjectProfile, val reasonSubject: ModerationSubjectPost?,
    val labels: List<ComAtprotoLabelDefsLabel>,
)
/** app.bsky.feed.defs#generatorView — creator profile + the generator's own labels. */
data class ModerationSubjectFeedGenerator(
    val uri: String, val creator: ModerationSubjectProfile, val labels: List<ComAtprotoLabelDefsLabel>,
)
/** app.bsky.graph.defs#listView — creator profile + the list's own labels. */
data class ModerationSubjectUserList(
    val uri: String, val creator: ModerationSubjectProfile, val labels: List<ComAtprotoLabelDefsLabel>,
)
@Singleton
class ModerationEngine @Inject constructor(
    private val labelerDefs: LabelerDefinitionsRepository,
    private val preferencesRepository: PreferencesRepository,
    private val authRepository: AuthRepository,
) {
    fun moderatePost(subject: ModerationSubjectPost): ModerationDecision
    fun moderateProfile(subject: ModerationSubjectProfile): ModerationDecision
    // Thin wrappers mirroring @atproto/api — same cause pipeline, different subject shapes.
    fun moderateNotification(subject: ModerationSubjectNotification): ModerationDecision
    fun moderateFeedGenerator(subject: ModerationSubjectFeedGenerator): ModerationDecision
    fun moderateUserList(subject: ModerationSubjectUserList): ModerationDecision
}
object MutedWordMatcher {
    fun matches(words: List<MutedWord>, text: String, tags: List<String>, altTexts: List<String>,
                authorFollowed: Boolean, now: Instant): MutedWord?
}
```
**Depends on:** Task 4
**Size:** L

- [ ] Resolve each subject label to a cause: definition lookup order labeler-specific defs → `GlobalLabels.DEFS` (unknown labels are ignored, matching sdk); setting resolution per spec 2.2 (`labelersPrefs[did][label]` → `labels[label]` → `defaultSetting` → WARN); `IGNORE` setting drops the cause unless the definition is non-configurable; `adultOnly && !adultContentEnabled` forces HIDE; `!hide` and `!warn` are non-configurable with `noOverride` (`!hide` only).
- [ ] `ui(context)` collapse rules (spec 2.1): HIDE-setting causes and block/mute/mute-word/hidden set `filter` on `CONTENT_LIST`/`PROFILE_LIST`; blur applies per `blurs` (`CONTENT` → CONTENT_LIST+CONTENT_VIEW+PROFILE surfaces per target; `MEDIA` → CONTENT_MEDIA+AVATAR/BANNER for account targets); severity drives alert/inform; `primaryCause` = lowest priority number; `noOverride` when `!hide` or blocking on content contexts. `isMe` suppresses filter/blur from the viewer's own mute/block state while keeping label chips.
- [ ] `MutedWordMatcher` per spec 2.1: expiry, exclude-following, tag-target vs content-target, case-insensitive, punctuation-tolerant single-word boundary match, phrase substring match; length guard.
- [ ] Implement the three thin wrappers over the same cause pipeline (they exist so notifications/feeds/lists areas never re-derive causes themselves):
```kotlin
fun moderateNotification(subject: ModerationSubjectNotification): ModerationDecision {
    // Account-level causes come from the actor; the notification's own labels are CONTENT-target.
    val causes = accountCauses(subject.author) +
        labelCauses(subject.labels, target = LabelTarget.CONTENT) +
        (subject.reasonSubject?.let { contentCauses(it) } ?: emptyList())
    return ModerationDecision(causes, isMe = subject.author.did == currentDid())
}

fun moderateFeedGenerator(subject: ModerationSubjectFeedGenerator): ModerationDecision =
    ModerationDecision(
        accountCauses(subject.creator) + labelCauses(subject.labels, target = LabelTarget.CONTENT),
        isMe = subject.creator.did == currentDid(),
    )

fun moderateUserList(subject: ModerationSubjectUserList): ModerationDecision =
    ModerationDecision(
        accountCauses(subject.creator) + labelCauses(subject.labels, target = LabelTarget.CONTENT),
        isMe = subject.creator.did == currentDid(),
    )
```
  Consumers read them through the standard `decision.ui(context)` surface: notifications use `CONTENT_LIST` (drop) + `AVATAR` (blur); feed-generator and list cards use `CONTENT_LIST` in discovery grids and `CONTENT_VIEW` on their detail screens.
- [ ] Adapters: `fun AppBskyFeedDefsPostView.toModerationSubject(): ModerationSubjectPost` and one for the app's `domain.model.FeedPost` (which today keeps `labels: List<String>` — extend `FeedPost` to carry full label objects + viewer relation when the feeds area maps them; until then adapter degrades gracefully with `src = null` global defs only, documented inline).
- [ ] `ModerationEngineTest` (pure JVM): table-driven cases — porn+adult-off ⇒ CONTENT_MEDIA blur + CONTENT_LIST filter; `!hide` ⇒ filter+blur+noOverride everywhere; per-labeler HIDE overrides global WARN; muted author ⇒ filter in list, blur-with-override in thread; own post never filtered; a notification whose actor is blocked ⇒ `moderateNotification(...).ui(CONTENT_LIST).filter == true`; a feed generator whose creator carries `!hide` ⇒ `moderateFeedGenerator(...).ui(CONTENT_LIST).filter == true`. Representative body:
```kotlin
@Test
fun `adult label hides when adult content disabled even if user set warn`() {
    val engine = engineWith(prefs = prefs(adultContent = false, labels = mapOf("porn" to LabelPreference.WARN)))
    val decision = engine.moderatePost(post(labels = listOf(label("porn"))))
    val list = decision.ui(ModerationContext.CONTENT_LIST)
    assertTrue(list.filter)
    assertTrue(decision.ui(ModerationContext.CONTENT_MEDIA).blur)
}
```

---

### Task 6: Moderation UI primitives + feed/thread integration — INFRA-2 part 3

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/moderation/ContentHider.kt`, `PostAlerts.kt`, `ScreenHider.kt`, `ModerationDetailsSheet.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt` (apply engine filter in the mapping pipeline), `feature/home/FeedViewModel.kt`, `feature/thread/ThreadViewModel.kt`, `feature/profile/ProfileViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/feed/FeedTuner.kt` (populate `TunerSettings` from prefs; engine handles label/mute causes — tuner keeps slicing/dedupe)
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/moderation/ContentHiderTest.kt`, `app/src/test/kotlin/blue/catbird/data/repository/FeedRepositoryModerationTest.kt`

**Interfaces:**
- Consumes: `ModerationEngine`, `ModerationDecision/ModerationUi` (Task 5).
- Produces:
```kotlin
@Composable
fun ContentHider(
    modui: ModerationUi, modifier: Modifier = Modifier,
    onShowDetails: () -> Unit = {}, content: @Composable () -> Unit,
)  // blur=false renders content directly; blur=true renders interstitial w/ cause name + Show toggle unless noOverride
@Composable fun PostAlerts(causes: List<ModerationCause>, modifier: Modifier = Modifier)
@Composable fun ScreenHider(modui: ModerationUi, onBack: () -> Unit, content: @Composable () -> Unit)
@Composable fun ModerationDetailsSheet(causes: List<ModerationCause>, onDismiss: () -> Unit)
```
These four composables live at `blue.catbird.ui.moderation` and are the **only** moderation presentation primitives in the program — no other plan doc creates its own hider/alert/details surface; they import these.
- FeedRepository gains `private fun applyModeration(posts: List<FeedPost>): List<FeedPost>` dropping `ui(CONTENT_LIST).filter` posts and attaching a `moderation: ModerationUi?` field to `FeedPost` (extend the domain model) for render-time blur.

**Depends on:** Task 5
**Size:** L

- [ ] Extend `domain.model.FeedPost` with `val moderationListUi: ModerationUi?` and `val moderationMediaUi: ModerationUi?` computed at map time in `FeedRepository.mapFeedPage` (single spot; thread/profile repositories reuse the same mapper helpers).
- [ ] Filter in repository (list contexts) so caching and pagination stay consistent; blur/alert render in `PostCard` via `ContentHider(modui = post.moderationMediaUi)` around media and `PostAlerts` above text. Hidden-posts and muted-words causes filter feeds but in thread view render as collapsed "Hidden — show anyway" rows (`ui(CONTENT_VIEW).blur` path).
- [ ] Profile screen: `ScreenHider` for blocking/blocked-by/`!hide` decisions from `moderateProfile`; avatar blur via `ContentHider` on AVATAR context.
- [ ] `ModerationDetailsSheet`: M3 modal bottom sheet listing every cause (localized name/description from `InterpretedLabelDefinition`, labeler attribution, "Appeal"/"Learn more" links deferred to moderation area plan).
- [ ] Compose UI test:
```kotlin
@Test
fun contentHider_blurThenReveal() {
    composeRule.setContent {
        ContentHider(modui = ModerationUi(filter=false, blur=true, alert=false, inform=false, noOverride=false,
            primaryCause = labelCause("nudity"))) { Text("SECRET") }
    }
    composeRule.onNodeWithText("SECRET").assertDoesNotExist()
    composeRule.onNodeWithText("Show").performClick()
    composeRule.onNodeWithText("SECRET").assertIsDisplayed()
}
```
- [ ] `FeedRepositoryModerationTest` (Robolectric): timeline page containing a `porn`-labeled post with adult-off prefs yields a page without it; with adult-on + WARN it survives with `moderationMediaUi.blur == true`.
- [ ] Retire `ContentFilterService`: port its neg-label handling into the engine (done in Task 5), delete bindings, move file to `_trash/` per workspace file-safety rule.

---

### Task 7: PostShadowManager rework — INFRA-4 part 1

**Files:**
- Modify (rewrite): `app/src/main/kotlin/blue/catbird/services/feed/PostShadowManager.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/interactions/PostInteractionService.kt` (commit shadows around record writes)
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/BookmarkRepository.kt` (called only from `PostInteractionService.toggleBookmark`)
- Modify: `feature/home/FeedViewModel.kt`, `feature/thread/ThreadViewModel.kt`, `feature/profile/ProfileViewModel.kt`, `feature/feeds/FeedDetailViewModel.kt`, `feature/bookmarks/BookmarksViewModel.kt` (delete hand-rolled optimistic code, combine with shadows)
- Test: `app/src/test/kotlin/blue/catbird/services/feed/PostShadowManagerTest.kt`, `app/src/test/kotlin/blue/catbird/feature/home/FeedViewModelShadowTest.kt`

**Interfaces:**
- Produces:
```kotlin
sealed interface ShadowUri {                    // tri-state per spec 4.1
    data object Pending : ShadowUri
    data class Set(val uri: String) : ShadowUri
    data object Cleared : ShadowUri
}
data class PostShadow(
    val likeUri: ShadowUri? = null,             // null = "not shadowed", inherit server state
    val repostUri: ShadowUri? = null,
    val bookmarked: Boolean? = null,
    val isDeleted: Boolean = false,
    val pinned: Boolean? = null,
    val optimisticReplyCount: Int? = null,
    /** viewer.threadMuted override. null = inherit server state. */
    val threadMuted: Boolean? = null,
    /**
     * Quoted-post URIs detached from THIS post's embed (postgate `detachedEmbeddingUris`,
     * written on the *quoting* post — social-app `useToggleQuoteDetachmentMutation`).
     * Tri-state: null = not shadowed (inherit server embed); empty set = explicitly re-attached;
     * non-empty = those embedded records render as the "detached quote" placeholder.
     */
    val detachedQuoteUris: Set<String>? = null,
)
@Singleton
class PostShadowManager @Inject constructor() {
    /** Monotonic revision; ViewModels combine(posts, revision) and re-merge. */
    val revision: StateFlow<Long>
    fun shadow(uri: String): PostShadow?
    fun update(uri: String, transform: (PostShadow) -> PostShadow)
    fun clearAll()                               // on account switch
    fun mergeInto(post: FeedPost): FeedPost?     // null = tombstoned; applies count math from spec 4.1
}
```
- `PostInteractionService` gains shadow-aware wrappers:
```kotlin
suspend fun toggleLike(post: FeedPost): Result<Unit>    // shadow Pending -> like()/unlike() -> Set(uri)/Cleared; rollback on failure
suspend fun toggleRepost(post: FeedPost): Result<Unit>
suspend fun toggleBookmark(post: FeedPost): Result<Unit> // -> BookmarkRepository -> `bookmarked` shadow
suspend fun toggleThreadMute(rootUri: String): Result<Unit> // `threadMuted` shadow + app.bsky.graph.{mute,unmute}Thread
suspend fun setQuoteDetached(post: FeedPost, quoteUri: String, detached: Boolean): Result<Unit> // `detachedQuoteUris` shadow + postgate write
suspend fun deletePost(uri: String): Result<Unit>       // isDeleted shadow + com.atproto.repo.deleteRecord
```

**Canonical bookmark path (normative — 04-post-interactions consumes, does not re-implement):**
`PostInteractionService.toggleBookmark(post)` → `BookmarkRepository` (network write) → `postShadowManager.update(uri) { it.copy(bookmarked = …) }`. The `bookmarked` shadow is the single source of truth for bookmark state on every screen; no ViewModel writes bookmark state directly and no other repository sets that shadow.
**Depends on:** — (independent; land first to unblock feed/thread/profile areas)
**Size:** L

- [ ] Merge math port (spec 4.1): like/repost counts adjust by delta between `post.likeUri != null` (server viewer state as mapped into `FeedPost`) and shadow state, clamped ≥ 0; `Pending` counts as "liked" for both count and heart fill; `optimisticReplyCount` absolute; `isDeleted` ⇒ `mergeInto` returns null and list layers drop the row (thread renders tombstone).
- [ ] `threadMuted` merge: when the shadow field is non-null it overrides `FeedPost.threadMuted` (mapped from `viewer.threadMuted`); `FeedTuner` drops muted-thread slices from the Following feed using the merged value, and the post overflow menu renders Mute/Unmute thread from it. `toggleThreadMute` writes `threadMuted = !current` optimistically, calls `app.bsky.graph.muteThread/unmuteThread` on the root URI, and restores the captured previous value on failure.
- [ ] `detachedQuoteUris` merge: when non-null, any embedded record whose URI is in the set is replaced with a `QuoteEmbed.Detached(uri)` domain value that `PostCard` renders as the "Removed by author" placeholder; URIs absent from a non-null set render normally (re-attach path). Only quote embeds are touched — media in a record-with-media embed is preserved, matching social-app's type-matched embed replacement (spec 4.1, `post-shadow.ts:128-143`). `setQuoteDetached` writes the shadow first, then upserts the postgate record on the *quoted* post, and rolls the set back on failure.
- [ ] `toggleLike` flow: read current merged state → `update(uri) { it.copy(likeUri = Pending) }` (or `Cleared` for unlike) → network → on success `Set(realUri)`; on failure restore previous shadow value captured before the write; concurrent double-taps collapse because the shadow, not the VM copy, is the source (fixes the QA "repeated heart taps" bug class noted in `FeedViewModel.kt:213`).
- [ ] ViewModels: replace `rawPosts` sentinel logic with
```kotlin
val posts: StateFlow<List<FeedPost>> =
    combine(rawPostsFlow, postShadowManager.revision) { posts, _ ->
        posts.mapNotNull { postShadowManager.mergeInto(it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
```
  and route `toggleLike/toggleRepost/toggleBookmark/delete` through `PostInteractionService`. Remove all `"optimistic_temp_uri"` occurrences (grep-verified zero at completion).
- [ ] Bookmarks: `PostInteractionService.toggleBookmark` is the only entry point; it calls `BookmarkRepository` add/remove and sets the `bookmarked` shadow (optimistic true/false, rollback on failure). The bookmarks screen honors `isDeleted`. 04-post-interactions routes its ViewModels through `PostInteractionService` and adds no parallel bookmark state.
- [ ] `PostShadowManagerTest` representative body:
```kotlin
@Test
fun `pending like increments count once and resolves to server uri`() {
    val post = feedPost(uri = "at://p/1", likeUri = null, likeCount = 3)
    manager.update("at://p/1") { it.copy(likeUri = ShadowUri.Pending) }
    assertEquals(4, manager.mergeInto(post)!!.likeCount)
    manager.update("at://p/1") { it.copy(likeUri = ShadowUri.Set("at://did/app.bsky.feed.like/xyz")) }
    val merged = manager.mergeInto(post)!!
    assertEquals(4, merged.likeCount)
    assertEquals("at://did/app.bsky.feed.like/xyz", merged.likeUri)
}
```
- [ ] `PostShadowManagerTest` additional cases: `threadMuted = true` shadow flips the merged post's `threadMuted` while leaving counts untouched; `detachedQuoteUris = setOf(quoteUri)` turns that embed into `QuoteEmbed.Detached` and `detachedQuoteUris = emptySet()` restores the server embed; `detachedQuoteUris = null` leaves the embed exactly as the server sent it.
- [ ] `FeedViewModelShadowTest`: like in one manager instance updates a second ViewModel's emitted list (shared singleton), and failure rolls the count back.

---

### Task 8: ProfileShadowManager — INFRA-4 part 2

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/feed/ProfileShadowManager.kt`
- Modify: `feature/profile/ProfileViewModel.kt` (follow/mute/block through shadows), `data/repository/ProfileRepository.kt` (typed-client migration for the follow/block record writes it currently does via `performRequest<JsonElement>` — fold migration per program rule), `feature/home/FeedViewModel.kt` (author filter)
- Test: `app/src/test/kotlin/blue/catbird/services/feed/ProfileShadowManagerTest.kt`

**Interfaces:**
```kotlin
data class ProfileShadow(
    val followingUri: ShadowUri? = null,
    val muted: Boolean? = null,
    val blockingUri: ShadowUri? = null,
)
@Singleton
class ProfileShadowManager @Inject constructor() {
    val revision: StateFlow<Long>
    fun shadow(did: String): ProfileShadow?
    fun update(did: String, transform: (ProfileShadow) -> ProfileShadow)
    /** DIDs whose posts should now be filtered from feeds (spec 4.2 author filter). */
    val filteredAuthorDids: StateFlow<Set<String>>
    fun clearAll()
}
```

**Normative ownership:** `ProfileShadowManager` owns **all** profile-level optimistic state (`followingUri`, `muted`, `blockingUri`, `filteredAuthorDids`). `PostShadowManager` has **no** profile methods — any doc needing follow/mute/block optimism consumes this class.

**Depends on:** Task 7 (shares `ShadowUri`)
**Size:** M

- [ ] Follow/unfollow, mute/unmute (via `ModerationRepository.muteActor` — migrate that file's `performRequest<JsonElement>` calls to typed `app.bsky.graph.muteActor` etc. while touching it), block/unblock write through shadows with Pending→Set/Cleared + rollback, mirroring Task 7.
- [ ] `filteredAuthorDids` = dids whose shadow has `muted == true` or `blockingUri is Set/Pending`; FeedViewModel combines it into the merge pipeline and drops those authors' posts live (spec 4.2).
- [ ] Test: blocking a did emits it in `filteredAuthorDids`; unblock removes it; rollback on network failure restores prior state.

---

### Task 9: AccountManager (multi-session persistence) — INFRA-3 part 1

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/auth/AccountManager.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/auth/SessionManager.kt` (multi-slot storage), `AuthRepository.kt` (switch/remove/add flows), `di/RepositoryModule.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/auth/AccountManagerTest.kt`

**Interfaces:**
```kotlin
data class Account(val did: String, val handle: String?, val avatarUrl: String?, val hasSession: Boolean)
@Singleton
class AccountManager @Inject constructor(
    private val gatewaySessionStore: AndroidGatewaySessionStore,
    private val sessionManager: SessionManager,
) {
    val accounts: StateFlow<List<Account>>
    val currentDid: StateFlow<String?>
    suspend fun upsertAccount(did: String, handle: String?)
    suspend fun setCurrent(did: String)
    suspend fun removeAccount(did: String)      // deletes gateway session for did; keeps others
}
// AuthRepository additions:
suspend fun switchAccount(did: String): Result<Unit>   // resume target session, re-init MLS, no logout of source
suspend fun beginAddAccount(identifier: String): Result<String>  // gateway OAuth URL; existing login flow reused
fun logoutCurrentAccount()                              // clears current session only; account row remains until removed
```

**Normative ownership:** `AccountManager` (`accounts`, `currentDid`, `setCurrent(did)`, `removeAccount(did)`, `upsertAccount`) and `AuthRepository.switchAccount(did)` are the **only** session-switch / account-list APIs in the program. `SessionManager` is **storage only** — no other plan doc calls it to switch accounts or to enumerate accounts.

**Depends on:** — (parallel with Tasks 1-8; Tasks 10-12 depend on it)
**Size:** L

- [ ] `SessionManager` stores a JSON list of account metadata under one encrypted key (`accounts_v2`) replacing the single-slot keys; keep a one-shot migration reading the legacy single `user_did`/`handle` into the list. Auth credentials remain where they already live per-DID: `AndroidGatewaySessionStore` (gateway) and Petrel's OAuth token store.
- [ ] `switchAccount`: `gatewaySessionStore.setCurrentDid(did)` → `atProtoClient` re-runs `gatewayRestoreSession` for the DID (same path `restoreSession` uses today, factored into a shared private `activateSession(did)`), `configureDefaultServiceDIDs()`, `initializeMLSCore(did)`, `scheduleAuthenticatedMLSWork()`, then `_authState.value = Authenticated(did)`. Failure leaves the previous session active (guard mirrors social-app's stale-bundle rule: only publish state if the switch target is still the requested DID).
- [ ] Network-error during restore is transient: retain the account and surface `AuthState.Authenticated` from cached session rather than logging out (spec 3.1 reducer invariant).
- [ ] `logoutCurrentAccount` vs `removeAccount(did)` semantics per spec 3.1: logout keeps the row (re-login required), remove additionally calls existing `clearMLSData(did)` and `gatewaySessionStore.deleteSession(did)`.
- [ ] `AccountManagerTest`: legacy single-slot migration produces one account; add-then-switch keeps both DIDs in `getAllDids()`; remove deletes only the target.

---

### Task 10: Per-DID database + cache scoping — INFRA-3 part 2

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/local/db/MLSDatabase.kt` (fix `create` singleton), `di/DatabaseModule.kt` (per-DID resolution), `data/local/db/AppDatabase.kt` + `data/local/entities/{CachedPostEntity,FeedCursorEntity,OutboxEntity}.kt` + their DAOs (uniform `ownerDid` scoping), `data/outbox/OutboxManagerImpl.kt`, `data/repository/FeedRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/local/db/DatabaseScopingTest.kt`

**Interfaces:**
```kotlin
// MLSDatabase companion — the fix:
fun create(context: Context, userDID: String): MLSDatabase   // returns per-DID instance from a ConcurrentHashMap keyed by userDID; global INSTANCE removed
// DatabaseModule: MLS DAOs are no longer @Provides @Singleton off a start-time DB.
// New current-DB indirection consumed by MLS platform layer:
@Singleton
class CurrentMlsDatabase @Inject constructor(
    private val provider: DatabaseProvider, private val accountManager: AccountManager,
) {
    fun require(): MLSDatabase          // provider.getDatabase(accountManager.currentDid.value!!)
}
```
**Depends on:** Task 9
**Size:** L

- [ ] Fix `MLSDatabase.create`: replace `INSTANCE ?: build(...)` with `instances.computeIfAbsent(userDID) { buildDatabase(context, it) }`; `clearInstance()` becomes `close(userDID)`; audit the ~6 call sites (`DatabaseProvider`, MLS platform layer) — `DatabaseProvider` keeps its map and simply stops calling the now-removed global clear. This closes the documented account-leak bug (`di/DatabaseModule.kt` TODO + CLAUDE.md known issue).
- [ ] Replace singleton MLS DAO `@Provides` with provision through `CurrentMlsDatabase` (each `provideXDao` becomes non-singleton `fun provideMessageDao(db: CurrentMlsDatabase): MessageDao = db.require().messageDao()` — verify MLS consumers tolerate re-resolution on switch; where a consumer caches a DAO across the switch boundary, route it through `CurrentMlsDatabase.require()` at use time).
- [ ] AppDatabase stays a single file; enforce `ownerDid` on **all** cached tables: add `ownerDid` column to `OutboxEntity` (migration with backfill from current DID), add `WHERE ownerDid = :did` to every DAO query that lacks it, and make `OutboxManagerImpl` drain only rows for the active DID under the active session.
- [ ] Account-switch hook (single suspend function called by `AuthRepository.switchAccount` before publishing the new state): `postShadowManager.clearAll(); profileShadowManager.clearAll(); preferencesRepository (re-seed for new DID); labelerDefs.refresh()`; WorkManager MLS jobs cancelled+rescheduled via existing `MLSAuthenticatedWorkScheduler`.
- [ ] `DatabaseScopingTest` (Robolectric): `MLSDatabase.create(ctx, "did:a") !== MLSDatabase.create(ctx, "did:b")`; outbox rows written under did:a are invisible to did:b's drain query.

---

### Task 11: Account switcher UI — INFRA-3 part 3

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSwitcherSheet.kt`, `AccountSwitcherViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsScreen.kt` (entry point), `feature/auth` login screen (accept "add account" mode that doesn't clobber existing sessions), `navigation/` route for the sheet
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/settings/AccountSwitcherSheetTest.kt`, `app/src/test/kotlin/blue/catbird/feature/settings/AccountSwitcherViewModelTest.kt`

**Interfaces:**
```kotlin
/** The single account-switcher entry point for the whole program. */
@Composable fun AccountSwitcherSheet(onDismiss: () -> Unit)

data class AccountSwitcherUiState(
    val accounts: List<Account>, val currentDid: String?, val switchingTo: String?, val error: String?,
)
@HiltViewModel
class AccountSwitcherViewModel @Inject constructor(
    private val accountManager: AccountManager, private val authRepository: AuthRepository,
) : ViewModel() {
    val uiState: StateFlow<AccountSwitcherUiState>
    fun switchTo(did: String)
    fun addAccount()          // navigates to login in add mode
    fun remove(did: String)   // confirm dialog then AccountManager.removeAccount
}
```
**Depends on:** Tasks 9, 10
**Size:** M

- [ ] M3 modal bottom sheet (parity with social-app's account switcher dialog): avatar + handle rows, checkmark on current, "Add another account", long-press/overflow → "Remove account" with confirmation that MLS data for that account will be deleted from this device.
- [ ] During switch show row-level progress (`switchingTo`); on failure show snackbar and stay on the old account (Task 9 guarantee).
- [ ] Login screen "add account" mode: skips `clearSession` of the current account; on success `AccountManager.upsertAccount` + `setCurrent`.
- [ ] Compose test: two fake accounts render; tapping the non-current row invokes `switchTo` with its DID. ViewModel test: `switchTo` failure surfaces `error` and keeps `currentDid` unchanged.

---

### Task 12: Saved feeds v2 write-path + preferences-driven feed management

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt` (saved-feed list from `savedFeedsPrefV2` instead of ad-hoc source; typed-client migration of any `performRequest<JsonElement>` remnants it touches), `feature/home/FeedViewModel.kt` (`loadSavedFeeds` reads `PreferencesRepository`), `feature/feeds/` pin/unpin/reorder surfaces
- Test: `app/src/test/kotlin/blue/catbird/feature/feeds/SavedFeedsTest.kt`

**Interfaces:**
- Consumes: `PreferencesRepository.{preferences, addSavedFeeds, updateSavedFeeds, removeSavedFeeds, overwriteSavedFeeds}` (Task 2).
- Produces: `FeedRepository.observeSavedFeeds(): Flow<List<SavedFeed>>` (pinned-first ordering = server array order, pinned partition first, matching social-app's home tab bar contract) — the feeds area builds its UI on this.

**Normative ownership:** this task + Task 1 + Task 2 own the saved-feeds **write path and types** — `SavedFeed`, `SavedFeedType`, the four plural list-based mutators (`addSavedFeeds`/`updateSavedFeeds`/`removeSavedFeeds`/`overwriteSavedFeeds`), and `blue.catbird.util.Tid` (created in Task 2). 02-feeds owns the saved-feeds **editor screen** and Home pager integration; 12-lists consumes the same plural API. Neither creates singular mutators, its own `SavedFeed` type, or a second TID generator.

**Depends on:** Tasks 2, 3
**Size:** M

- [ ] Home tab set = `savedFeeds.filter { it.pinned }` in array order with the `timeline` entry rendered as "Following"; feed discovery "pin"/"save" actions call `addSavedFeeds(listOf(SavedFeed(id = Tid.next(), type = FEED, value = uri, pinned = true)))`; unpin uses `updateSavedFeeds`; reorder uses `overwriteSavedFeeds` with the full permuted list.
- [ ] First-run default: if an authenticated user has no `savedFeedsPrefV2`, do **not** invent one — render Following only and let the feeds-area onboarding add Discover (matches social-app's `replaceForYouWithDiscoverFeed` being opt-in).
- [ ] `SavedFeedsTest`: pin action produces a `putPreferences` write whose v2 items contain the new TID'd entry with `pinned=true` and preserves existing items.

---

### Dependency order

```
Task 7 (PostShadow)  ──────────────► Task 8 (ProfileShadow)
Task 1 ► Task 2 ► Task 3 ► Task 12
              └──► Task 4 ► Task 5 ► Task 6
Task 9 ► Task 10 ► Task 11
```
- Wave 1 (parallelizable): Task 1, Task 7, Task 9
- Wave 2: Task 2, Task 8, Task 10
- Wave 3: Task 3, Task 4, Task 11
- Wave 4: Task 5, Task 12
- Wave 5: Task 6
- Recommended landing order for downstream areas: 7 → 1 → 2 → 9 → 10 → 4 → 5 → 3 → 8 → 6 → 11 → 12.

### Total size estimate

6 × L (Tasks 2, 5, 6, 7, 9, 10) + 6 × M (Tasks 1, 3, 4, 8, 11, 12) ≈ 8–10 engineer-weeks serially; ~5 weeks with the two-lane parallelization above. Every wave ends green: `./gradlew :app:assembleDebug :app:testDebugUnitTest` plus on-device verification of login → feed → MLS chat before sealing (workspace done-criteria).

### Risks

1. **Petrel header hook (Task 4).** `atproto-accept-labelers` needs a default-header injection point in petrel-kotlin `NetworkService`. If absent, this is a small cross-repo change in the Petrel repo (never hand-edit generated code; `NetworkService` is handwritten runtime, so it's editable) — but it serializes Task 4 behind a Petrel release. Mitigation: land the Petrel change first in Wave 1.
2. **MLS regression surface (Tasks 9-10).** Re-provisioning MLS DAOs per-DID touches the platform layer (`MLSPlatformLayer`, sync engine, workers). Mitigation: keep `DatabaseProvider` semantics identical, change only resolution timing; run the MLS E2E scripts (`scripts/e2e_mls_chat.sh` analog for Android: manual 1:1 chat verification) after Task 10; never touch `force_rejoin` paths.
3. **Preferences write races across devices.** Read-modify-write always refetches before writing (Task 2), but two Catbird devices writing simultaneously can still last-write-win-drop a change — identical to official app behavior; accepted.
4. **`FeedPost` domain model churn (Tasks 5-7).** Adding labels/viewer/moderation fields to `FeedPost` ripples through Room `CachedPostEntity` converters. Mitigation: additive nullable columns + DB version bump with destructive-migration fallback acceptable for a cache table.
5. **Gateway multi-session assumption.** `AndroidGatewaySessionStore` is multi-DID, but nest must actually accept concurrent session IDs per device for different DIDs. Verify against nest before Task 9 UI work (open question).
6. **Ordinal-encoded legacy settings.** `SettingsRepository` stored enums by ordinal; the one-shot migration (Task 2) must map ordinals explicitly, never via renamed enums.

---

## Normative interface appendix (INFRA-1..4 canon)

This section is the **single citable source** for the shared-infrastructure public API. Every other plan doc in this program (`02-feeds` … `13-shell`) must reference these exact names and signatures and must not invent variants, per-field accessors, singular/plural renames, or parallel implementations. Where a doc needs a signature it should say "per 01-infra normative appendix" rather than restating a guess.

Package roots: `blue.catbird.data.prefs`, `blue.catbird.services.moderation`, `blue.catbird.services.feed`, `blue.catbird.data.auth`, `blue.catbird.ui.moderation`, `blue.catbird.util`.

### A1 — PreferencesRepository (Task 2)

```kotlin
@Singleton
class PreferencesRepository {
    /** Non-null. Seeded with PreferencesMapper.LOGGED_OUT_DEFAULTS; SWR-revalidated. */
    val preferences: StateFlow<BskyPreferences>
    suspend fun refresh(): Result<BskyPreferences>

    suspend fun setAdultContentEnabled(enabled: Boolean): Result<Unit>
    suspend fun setContentLabelPref(label: String, pref: LabelPreference, labelerDid: String?): Result<Unit>
    suspend fun setFeedViewPrefs(transform: (FeedViewPrefs) -> FeedViewPrefs): Result<Unit>
    suspend fun setThreadViewPrefs(sort: String? = null, treeViewEnabled: Boolean? = null): Result<Unit>
    suspend fun overwriteSavedFeeds(feeds: List<SavedFeed>): Result<Unit>
    suspend fun addSavedFeeds(feeds: List<SavedFeed>): Result<Unit>
    suspend fun updateSavedFeeds(feeds: List<SavedFeed>): Result<Unit>
    suspend fun removeSavedFeeds(ids: List<String>): Result<Unit>
    suspend fun upsertMutedWords(words: List<MutedWord>): Result<Unit>
    suspend fun updateMutedWord(word: MutedWord): Result<Unit>
    suspend fun removeMutedWords(words: List<MutedWord>): Result<Unit>
    suspend fun hidePost(uri: String): Result<Unit>
    suspend fun unhidePost(uri: String): Result<Unit>
    suspend fun addLabeler(did: String): Result<Unit>          // max 20
    suspend fun removeLabeler(did: String): Result<Unit>       // singular
    suspend fun setVerificationHideBadges(hide: Boolean): Result<Unit>
    suspend fun setInterests(tags: List<String>): Result<Unit>
    suspend fun setBirthDate(date: LocalDate): Result<Unit>
}
```

Rules:
- **No per-field accessor methods exist.** Derive with `preferences.map { it.feedViewPrefs }.distinctUntilChanged()` etc.
- Hidden posts are read from `preferences.value.moderationPrefs.hiddenPosts` and written with `hidePost`/`unhidePost`. There is **no** `HiddenPostsRepository`.
- Legacy device-local thread-sort migration (`MOST_LIKED -> "most-likes"`) happens **only** in Task 2.
- Language/composer preferences are **device-local** in `SettingsRepository` (owned by 10-settings; `postLanguage`/`postLanguageHistory` added by 03-composer) and are **not** part of `BskyPreferences`.

Model types (Task 1): `BskyPreferences`, `ModerationPrefs`, `FeedViewPrefs`, `ThreadViewPrefs(sort: String, treeViewEnabled: Boolean)`, `SavedFeed(id, type, value, pinned)`, `SavedFeedType {FEED, LIST, TIMELINE, UNKNOWN}`, `MutedWord`, `MutedWordTarget {CONTENT, TAG}`, `LabelPreference {IGNORE, WARN, HIDE}`. Thread sort values: `hotness | oldest | newest | most-likes | random` (unknown strings pass through).

### A2 — ModerationEngine (Tasks 4–5)

```kotlin
enum class ModerationContext { PROFILE_LIST, PROFILE_VIEW, AVATAR, BANNER, DISPLAY_NAME, CONTENT_LIST, CONTENT_VIEW, CONTENT_MEDIA }

data class ModerationUi(
    val filter: Boolean, val blur: Boolean, val alert: Boolean, val inform: Boolean,
    val noOverride: Boolean, val primaryCause: ModerationCause?,
)

class ModerationDecision {
    fun ui(context: ModerationContext): ModerationUi
    val allCauses: List<ModerationCause>
}

@Singleton
class ModerationEngine {
    fun moderatePost(subject: ModerationSubjectPost): ModerationDecision
    fun moderateProfile(subject: ModerationSubjectProfile): ModerationDecision
    fun moderateNotification(subject: ModerationSubjectNotification): ModerationDecision
    fun moderateFeedGenerator(subject: ModerationSubjectFeedGenerator): ModerationDecision
    fun moderateUserList(subject: ModerationSubjectUserList): ModerationDecision
}
```

Rules: decision access is always `decision.ui(ModerationContext.X).filter / .blur / .alert / .inform / .noOverride`. Type names are `ModerationUi` (not `ModerationUI`) and `InterpretedLabelDefinition` (not `InterpretedLabelValueDefinition`). Subject types are `ModerationSubjectPost`, `ModerationSubjectProfile`, `ModerationSubjectNotification`, `ModerationSubjectFeedGenerator`, `ModerationSubjectUserList` (Task 5).

### A3 — LabelerDefinitionsRepository (Task 4)

```kotlin
@Singleton
class LabelerDefinitionsRepository {
    val labelDefs: StateFlow<Map<String, Map<String, InterpretedLabelDefinition>>>  // labelerDid -> identifier -> def
    val labelers: StateFlow<List<AppBskyLabelerDefsLabelerViewDetailed>>
    suspend fun refresh(): Result<Unit>
    fun acceptLabelersHeaderValue(): String
}
const val BSKY_MODERATION_DID = "did:plc:ar7c4by46qjdydhdevvrndac"
object GlobalLabels { val DEFS: Map<String, InterpretedLabelDefinition> }
```

Rules: the only labeler-definitions cache; no other doc calls `app.bsky.labeler.getServices` or caches definitions. Subscription cap is 20, enforced by `PreferencesRepository.addLabeler`.

### A4 — Moderation composables (Task 6, package `blue.catbird.ui.moderation`)

```kotlin
@Composable fun ContentHider(
    modui: ModerationUi, modifier: Modifier = Modifier,
    onShowDetails: () -> Unit = {}, content: @Composable () -> Unit,
)
@Composable fun PostAlerts(causes: List<ModerationCause>, modifier: Modifier = Modifier)
@Composable fun ScreenHider(modui: ModerationUi, onBack: () -> Unit, content: @Composable () -> Unit)
@Composable fun ModerationDetailsSheet(causes: List<ModerationCause>, onDismiss: () -> Unit)
```

Rules: these live **only** at `ui/moderation/` and are created **only** by Task 6. No other doc defines a hider, alert chip row, or moderation details surface.

### A5 — PostShadowManager (Task 7)

```kotlin
sealed interface ShadowUri { data object Pending; data class Set(val uri: String); data object Cleared }

data class PostShadow(
    val likeUri: ShadowUri? = null,
    val repostUri: ShadowUri? = null,
    val bookmarked: Boolean? = null,
    val isDeleted: Boolean = false,
    val pinned: Boolean? = null,
    val optimisticReplyCount: Int? = null,
    val threadMuted: Boolean? = null,
    val detachedQuoteUris: Set<String>? = null,
)

@Singleton
class PostShadowManager {
    val revision: StateFlow<Long>
    fun shadow(uri: String): PostShadow?
    fun update(uri: String, transform: (PostShadow) -> PostShadow)
    fun clearAll()
    fun mergeInto(post: FeedPost): FeedPost?     // null = tombstoned
}
```

Rules: `null` field = "not shadowed, inherit server state"; there is **no delta-count model** in any doc — counts are derived inside `mergeInto` from the server-vs-shadow difference. `PostShadowManager` has **no profile methods**. Canonical write entry points are the `PostInteractionService` wrappers:

```kotlin
suspend fun toggleLike(post: FeedPost): Result<Unit>
suspend fun toggleRepost(post: FeedPost): Result<Unit>
suspend fun toggleBookmark(post: FeedPost): Result<Unit>        // -> BookmarkRepository -> `bookmarked` shadow
suspend fun toggleThreadMute(rootUri: String): Result<Unit>
suspend fun setQuoteDetached(post: FeedPost, quoteUri: String, detached: Boolean): Result<Unit>
suspend fun deletePost(uri: String): Result<Unit>
```

### A6 — ProfileShadowManager (Task 8)

```kotlin
data class ProfileShadow(
    val followingUri: ShadowUri? = null,
    val muted: Boolean? = null,
    val blockingUri: ShadowUri? = null,
)

@Singleton
class ProfileShadowManager {
    val revision: StateFlow<Long>
    fun shadow(did: String): ProfileShadow?
    fun update(did: String, transform: (ProfileShadow) -> ProfileShadow)
    val filteredAuthorDids: StateFlow<Set<String>>
    fun clearAll()
}
```

Rules: owns **all** profile-level shadow state (follow / mute / block / author filtering).

### A7 — Accounts & session switching (Tasks 9, 11)

```kotlin
data class Account(val did: String, val handle: String?, val avatarUrl: String?, val hasSession: Boolean)

@Singleton
class AccountManager {
    val accounts: StateFlow<List<Account>>
    val currentDid: StateFlow<String?>
    suspend fun upsertAccount(did: String, handle: String?)
    suspend fun setCurrent(did: String)
    suspend fun removeAccount(did: String)
}

// AuthRepository
suspend fun switchAccount(did: String): Result<Unit>
suspend fun beginAddAccount(identifier: String): Result<String>
fun logoutCurrentAccount()

// The only account-switcher UI in the program:
@Composable fun AccountSwitcherSheet(onDismiss: () -> Unit)
```

Rules: `SessionManager` is storage only — never called directly for switching or account enumeration.

### A8 — Saved feeds (Tasks 2, 12) and TIDs

```kotlin
// Write path — plural, list-based, on PreferencesRepository (see A1):
addSavedFeeds(feeds) / updateSavedFeeds(feeds) / removeSavedFeeds(ids) / overwriteSavedFeeds(feeds)

// Read path:
fun FeedRepository.observeSavedFeeds(): Flow<List<SavedFeed>>

// Single TID generator for the whole program (created in Task 2):
object Tid { fun next(clock: Clock = Clock.System): String }   // blue.catbird.util.Tid
```

Rules: 02-feeds owns the saved-feeds editor screen and Home pager integration; 12-lists consumes the same API. Neither redefines `SavedFeed`/`SavedFeedType`, adds singular mutators, or writes a second TID generator.

### A9 — Keys owned elsewhere (pointers, so 01 is not miscited)

| Concern | Owner doc | Note |
|---|---|---|
| `autoplayDisabled`, `largeAltBadgeEnabled` (device-local `SettingsRepository` keys + their toggle rows) | 10-settings | 11-media consumes the flows, creates no settings rows |
| `contentLanguages`, `primaryLanguage`, `appLanguage`, `requireAltText` | 10-settings | device-local, not in `BskyPreferences` |
| `postLanguage`, `postLanguageHistory`, `savePostLanguageToHistory()` | 03-composer | device-local keys added to `SettingsRepository` |
| `ServiceConfigRepository` (`app.bsky.unspecced.getConfig`: `liveNow`, `checkEmailConfirmed`) | 13-shell | 05-profiles' Live Now feature consumes it |
| Global interaction-settings screen (`/moderation/interaction-settings`) | 03-composer | writes `postInteractionSettings` via A1's preferences bundle |
| Verification settings screen (`/moderation/verification-settings`) | 05-profiles | reads/writes `setVerificationHideBadges` from A1 |
