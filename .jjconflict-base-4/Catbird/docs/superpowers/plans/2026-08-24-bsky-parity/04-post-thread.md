# 04 — Post Interactions, Thread View & Post Detail

Area owner doc for the Bluesky-parity program. Parity target extracted from
`social-app` source (TypeScript/React Native); implementation planned for
Catbird Android (Kotlin/Compose).

---

## Part 1 — Feature Spec

### 1.1 Post interaction bar (reply / repost / like / bookmark / share / menu)

**Source:** `social-app/src/components/PostControls/index.tsx`,
`PostControlButton.tsx`, `RepostButton.tsx`, `util.ts`

Behavior:
- Six controls, left cluster (reply, repost, like — flex-spread, max width 320)
  and right cluster (bookmark, share menu, overflow menu). A `big` variant is
  used on the thread anchor post; feed rows use the compact variant.
- **Reply**: shows `replyCount` when > 0. Disabled (opacity 0.6, no press) when
  `post.viewer.replyDisabled` (threadgate excludes the viewer). Press requires
  auth and opens the composer pre-targeted at this post.
- **Repost button** opens a small menu with *Repost/Undo repost* and *Quote
  post*. Displayed count is `repostCount + quoteCount`. Quote item is disabled
  when `post.viewer.embeddingDisabled` (postgate forbids embedding). Active
  (already-reposted) state tints the icon green.
- **Like**: toggles; active state pink, animated icon + count "wheel"
  animation. Count from shadow-merged `likeCount`.
- All interactions on a post authored by a **blocked** user (viewer blocking,
  blockedBy, or blockingByList) short-circuit with a warning toast
  "Cannot interact with a blocked user".
- Like/repost writes go through a **mutation queue** (serialize toggles,
  coalesce rapid taps — final state wins) and update the central **post
  shadow** so every feed/thread/profile instance of the post reflects the
  change immediately.
- Counts are compact-formatted (1.2K etc.).
- A skeleton variant of the whole bar exists for placeholder loading.

Lexicon: `app.bsky.feed.like` / `app.bsky.feed.repost` record create+delete via
`com.atproto.repo.createRecord` / `deleteRecord`; both records support an
optional `via: com.atproto.repo.strongRef` field carrying the repost the viewer
saw the post through (`viaRepost` in social-app).

Acceptance criteria:
- Tapping like/repost updates icon, tint, and count in ≤1 frame (optimistic),
  reconciles with the created record URI on success, and rolls back with an
  error surface on failure.
- Rapid double-toggle never leaves a stale record (queue semantics).
- Quote option disabled iff `viewer.embeddingDisabled`; reply disabled iff
  `viewer.replyDisabled`; blocked-author guard on all three.
- The same tap on the same post in a feed, a thread, and a profile stays in
  sync (shadow).

### 1.2 Bookmarks (server-side saved posts)

**Source:** `social-app/src/components/PostControls/BookmarkButton.tsx`,
`src/state/queries/bookmarks/useBookmarkMutation.ts`, `useBookmarksQuery.ts`

- Bookmark state comes from `post.viewer.bookmarked` (server) merged with
  shadow.
- Create: `app.bsky.bookmark.createBookmark` `{uri, cid}` (private record,
  posts only; error `UnsupportedCollection`). Delete:
  `app.bsky.bookmark.deleteBookmark` `{uri}`.
- Removing shows a toast with an **Undo** action that re-creates the bookmark.
- Saved-posts list: `app.bsky.bookmark.getBookmarks` (cursor-paginated;
  items may be `blocked`/`notFound` views, which render as tombstones).
- Errors surface a cleaned error toast; optimistic flip rolls back.

Acceptance: bookmark toggled anywhere is visible in the saved-posts screen
after refresh; works across devices (server-side), not device-local.

### 1.3 Share menu

**Source:** `social-app/src/components/PostControls/ShareMenu/ShareMenuItems.tsx`,
`RecentChats.tsx`

- **Send via chat** section (session + full age-assurance only): a horizontal
  row of recent DM conversations (tap → navigate to conversation with
  `embed=postUri`), plus "Send via chat" opening a chat-picker dialog.
- **Share via…**: native share sheet with the public URL
  `https://bsky.app/profile/{handleOrDid}/post/{rkey}`.
- **Copy link to post**: clipboard + success toast.
- If the author has the `!no-unauthenticated` label, an inline warning is
  shown: "This post is only visible to logged-in users."
- Dev mode adds "Share post at:// URI" and "Share author DID".
- Opening/using share sends `app.bsky.feed.defs#interactionShare` feed
  feedback when the post came from a feed with feedback enabled.

### 1.4 Post overflow menu

**Source:** `social-app/src/components/PostControls/PostMenu/PostMenuItems.tsx`

Items and gating (in menu order):

| Item | Shown when | Behavior / endpoint |
|---|---|---|
| Pin to profile / Unpin | `isAuthor` | Upsert `pinnedPost {uri,cid}` on the `app.bsky.actor.profile` record; optimistically un-pins previous pinned post via shadow; invalidates author feeds; toasts. (`src/state/queries/pinned-post.ts`) |
| Translate | always (unless PWI-hidden & logged out) | On-device translation (loading → success shows inline translated text, "Hide translation" toggles back). Fallback / forced mode: open Google Translate URL. (`src/lib/translation/`) |
| Copy post text | ditto | RichText → plain string incl. resolved links; clipboard + toast |
| Sign in to view post | PWI-hidden & no session | prompts auth |
| Show more/less like this | session + feed-feedback-enabled feed | `app.bsky.feed.defs#requestMore` / `#requestLess` interaction; toast "Feedback sent to feed operator" |
| Mute/Unmute thread | session | `app.bsky.graph.muteThread` / `unmuteThread` `{root}` where root = `record.reply.root.uri ?: postUri`; optimistic `viewer.threadMuted` shadow; toasts about notifications |
| Mute words & tags | session | opens muted-words dialog (INFRA-1 muted words) |
| Hide post/reply for me | session, `!isAuthor`, not already hidden | confirm prompt → `PreferencesRepository.hidePost(uri)` (INFRA-1); post filtered from feeds/threads |
| Hide/Show reply for everyone | session, `!isAuthor`, viewer is **root post author**, `isReply`, not hidden-for-me | confirm prompt → threadgate `hiddenReplies` add/remove (see 1.7); max 300 (`MAX_HIDDEN_REPLIES`), errors for max & invalid settings |
| Detach/Re-attach quote | quote embed exists and quoted post is owned by viewer | postgate `detachedEmbeddingUris` toggle (see 1.8); confirm prompt on detach; pending state |
| Mute/Unmute account | session, `!isAuthor` | `app.bsky.graph.muteActor`/`unmuteActor` (profile shadow) |
| Block account | session, `!isAuthor`, not already blocking | Block dialog → `app.bsky.graph.block` record |
| Report post | session, `!isAuthor` | report dialog (`com.atproto.moderation.createReport`) |
| Edit interaction settings | `isAuthor` | dialog editing threadgate allow-rules + postgate quote settings for this post (prefetched on press-in) |
| Delete post | `isAuthor` | confirm prompt → `com.atproto.repo.deleteRecord` on `app.bsky.feed.post`; toast; if currently viewing this post's own thread, navigate back; shadow marks deleted so feeds drop it |

Edge cases the code reveals: delete failure toast + log; thread-mute abort
errors ignored; hide-for-me is irreversible ("This cannot be undone");
hide-reply-for-everyone description warns it also mutes notifications and
sorts the reply into a hidden section.

### 1.5 Thread view (PostThread)

**Source:** `social-app/src/screens/PostThread/index.tsx`,
`src/state/queries/usePostThread/*` (const/traversal/views/types/queryCache)

Data:
- Single query to `app.bsky.unspecced.getPostThreadV2` with
  `{anchor, branchingFactor, below, sort}`:
  - linear view: `below=10`, `branchingFactor=1`
  - tree view: `below=4` (phone) / `6` (desktop), `branchingFactor` unset
  - `sort` ∈ `newest | oldest | top`
- Response items carry signed `depth` (negative = parents, 0 = anchor,
  positive = replies). `hasOtherReplies` flags server-hidden extra replies,
  fetched on demand via `app.bsky.unspecced.getPostThreadOtherV2 {anchor}`.
- Threadgate view is returned with the thread; its record's `hiddenReplies`
  are merged with locally-hidden URIs to bucket replies.
- Placeholder: the tapped post is served from the feed cache immediately
  (anchor renders instantly, reply skeletons render deferred).

Traversal/annotation (`traversal.ts`, `views.ts`):
- Items bucketed into main `threadItems` and `otherThreadItems` (muted-account
  replies, threadgate-hidden replies, moderation-filtered) — the latter render
  only after tapping **"Show other replies"**, which also triggers the
  `getPostThreadOtherV2` fetch when `hasOtherReplies`.
- `readMore` items ("Read N more replies") where branches were truncated
  (linear view collapses sub-branches); `readMoreUp` above truncated parent
  chains; both navigate to that post as new anchor.
- Blocked / not-found items render tombstones; `!no-unauthenticated` posts
  render special logged-out placeholders for anchor and non-anchor positions.
- A `replyComposer` item is placed right below the anchor (desktop inline
  prompt row); on mobile a compose prompt bar is pinned above the tab bar.
  Hidden when `viewer.replyDisabled` or logged out.

Screen behavior:
- Anchor pinned to top on cold load; parents are deferred until the anchor
  lays out, then prepended in chunks of 5 (native) as the user scrolls **up**
  (`onStartReached`); replies paginate down in chunks of 50.
- Header dropdown (see 1.6) changes view/sort; on change the list resets so
  the anchor is again pinned to top.
- Anchor post (`ThreadItemAnchor.tsx`): big layout, full timestamp,
  "backdated" indicator when `createdAt` is >24h before `indexedAt`, stats row
  with tappable **N reposts** → RepostedBy screen and **N quotes** → Quotes
  screen (LikesStat → LikedBy), big interaction bar, follow button for
  unknown authors.
- Replying from the thread optimistically **inserts the new reply** into the
  thread cache (`actions.insertReplies`).
- Error state: full-screen `ThreadError` with retry; tombstone-only threads
  drop the footer border.

Acceptance:
- Opening a post from a feed paints the anchor instantly from cache.
- Parents load above without scroll jump; replies below paginate.
- Sort/view changes re-query with correct params and persist (1.6).
- Hidden/muted replies never render in the main list; they appear only after
  "Show other replies" together with server "other" items.
- Reply → post → new reply visible in thread without refetch.

### 1.6 Thread preferences (sort, view)

**Source:** `src/screens/PostThread/components/HeaderDropdown.tsx`,
`src/state/queries/preferences/useThreadPreferences.ts`

- Header menu: "Show replies as" Linear|Threaded (radio), "Reply sorting"
  Top|Oldest|Newest (radio).
- Backed by server preferences (`threadViewPrefs`: `sort`,
  `lab_treeViewEnabled`) via `app.bsky.actor.getPreferences`/`putPreferences`
  (INFRA-1); changes apply immediately and are saved debounced (2s), flushed
  on leaving the screen. The stored preference keeps its lexicon value
  (`hotness | oldest | newest | most-likes | random`); everything that is not
  `oldest`/`newest` normalizes to the v2 query value `top`.
  `prioritizeFollowedUsers` is no longer surfaced (server handles it in v2
  `top` sort).

### 1.7 Threadgate: hide reply for everyone & interaction settings

**Source:** `src/state/queries/threadgate/index.ts`, `util.ts`,
`src/components/dialogs/PostInteractionSettingsDialog.tsx`

- Threadgate record lives at the **root post author's** repo,
  collection `app.bsky.feed.threadgate`, rkey = root post's rkey.
- Read: `com.atproto.repo.getRecord` (resolving handle→DID first if needed;
  RecordNotFound ⇒ null). Write: `com.atproto.repo.putRecord` (upsert
  read-modify-write preserving `allow` when only touching `hiddenReplies` and
  vice versa; retried twice on network failure).
- Hide/show reply toggles `hiddenReplies` (cap 300 → `MaxHiddenRepliesError`);
  hidden URIs also tracked in a local session store so the UI updates without
  waiting for the appview.
- Interaction settings dialog edits `allow` rules (nobody / mentioned /
  followers / following / specific lists; empty allow = everybody) and
  postgate quote-embedding permission together; after save the thread query
  cache's threadgate view is patched.

### 1.8 Postgate: detach quote / disable quotes

**Source:** `src/state/queries/postgate/index.ts`, `util.ts`

- Postgate record at the **quoted-post author's** repo, collection
  `app.bsky.feed.postgate`, rkey = quoted post's rkey. Fields:
  `detachedEmbeddingUris` (max 50), `embeddingRules`
  (`#disableRule` disables quoting).
- Detach: upsert record adding the quoting post's URI to
  `detachedEmbeddingUris`; the quoting post's embed is optimistically swapped
  to a "detached" placeholder via shadow. Re-attach removes the URI.
- `viewer.embeddingDisabled` on a post reflects `embeddingRules` and disables
  the Quote menu item.

### 1.9 Likes / Reposted-by / Quotes list screens

**Source:** `src/screens/Post/PostLikedBy.tsx`, `PostRepostedBy.tsx`,
`PostQuotes.tsx`; `src/state/queries/post-liked-by.ts`, `post-reposted-by.ts`,
`post-quotes.ts`; `src/view/com/post-thread/PostLikedBy.tsx` etc.

- Routes `profile/{name}/post/{rkey}/liked-by`, `/reposted-by`, `/quotes`,
  reachable from the anchor post's stats row (and likes stat).
- Header shows title + count subtitle ("N likes/reposts/quotes").
- Infinite lists: `app.bsky.feed.getLikes` (profile rows with follow buttons),
  `app.bsky.feed.getRepostedBy` (same), `app.bsky.feed.getQuotes` (post
  cards; detached/blocked quotes are filtered by moderation). Cursor
  pagination, pull-to-refresh, empty state text, error+retry footer.

### 1.10 Hidden & muted reply handling (thread)

**Source:** `usePostThread/traversal.ts`, `views.ts`,
`src/state/threadgate-hidden-replies.tsx`

- A reply is routed to the "other items" bucket when: author muted (viewer or
  muted-word moderation `filter` verdict in thread context), URI in merged
  threadgate `hiddenReplies` (server record + local optimistic set), or URI in
  the viewer's hidden-posts preference. The anchor and the viewer's own posts
  are exempt.
- "Show other replies" reveals the bucket; inside it, blur/moderation UI still
  applies per item.

---

## Part 2 — Gap Table

Android paths relative to `app/src/main/kotlin/blue/catbird/`.

| # | Spec feature | Android status | Android reference |
|---|---|---|---|
| 1.1 | Like/repost/quote/reply bar, optimistic | **partial** — per-screen optimistic state (no shadow), no mutation queue, no blocked-author guard, no `replyDisabled`/`embeddingDisabled` gating, no `via` on like/repost, repost count excludes quoteCount | `ui/components/PostCard.kt`, `services/interactions/PostInteractionService.kt`, `feature/thread/ThreadViewModel.kt` (toggleLike/toggleRepost), `feature/home/HomeViewModel.kt` |
| 1.1 | Raw-client bypass | **present (debt)** — like/repost writes hand-build JSON via raw `performRequest` (documented ATIdentifier serializer bug) | `services/interactions/AtprotoRecordClient.kt` |
| 1.2 | Server bookmarks | **absent** — device-local SharedPreferences JSON; `viewer.bookmarked` only flipped locally | `data/repository/BookmarkRepository.kt`, `feature/bookmarks/BookmarksViewModel.kt` |
| 1.3 | Share via / copy link | **absent** — no share entry on posts; profile Share menu item has empty onClick | `feature/profile/ProfileScreen.kt` |
| 1.3 | Send via chat (share to DM) | **absent** (Catbird has both Bluesky DMs and MLS chat — must target both) | `feature/chat/`, `data/repository/UnifiedChatRepository.kt` |
| 1.4 | Copy post text | **absent** | — |
| 1.4 | Translate | **absent** | — |
| 1.4 | Mute thread | **absent** (endpoint exists in petrel-kotlin: `AppBskyGraphMuteThread`) | — |
| 1.4 | Mute words entry | **absent** (depends INFRA-1) | — |
| 1.4 | Hide post/reply for me | **absent** | — |
| 1.4 | Hide reply for everyone (threadgate) | **absent** | — |
| 1.4 | Detach/re-attach quote (postgate) | **absent** | — |
| 1.4 | Pin/unpin to profile | **absent** | — |
| 1.4 | Edit interaction settings | **absent** (composer has threadgate options at post time only — verify `feature/composer/ComposerOptionsSheets.kt`) | `feature/composer/ComposerOptionsSheets.kt` |
| 1.4 | Delete own post | **partial** — `FeedRepository.deletePost()` + `PostingService.deletePost()` exist, no UI, no isAuthor gating in menu | `data/repository/FeedRepository.kt:593`, `services/posting/PostingService.kt:188` |
| 1.4 | Mute/block author, report | **present** | `ui/components/PostCard.kt` (dropdown), `feature/moderation/ReportSheet.kt`, `data/repository/ModerationRepository.kt` |
| 1.4 | Show more/less like this | **absent** (no feed-feedback plumbing; owned by feeds area, menu hooks planned here) | — |
| 1.5 | getPostThreadV2 + slices + other replies | **partial** — V2 fetch, anchor/parents/replies split, "Show more replies", continue-thread links; missing: sort param wiring, tree view, parent chunk pagination, tombstones for blocked/notFound/noUnauthenticated (mapped in repo but not rendered distinctly), reply insertion after posting, anchor pinning | `feature/thread/ThreadViewModel.kt`, `feature/thread/ThreadScreen.kt`, `data/repository/ThreadRepository.kt` |
| 1.5 | Inline reply compose prompt | **absent** — reply navigates to full composer only | `feature/thread/ThreadScreen.kt`, `navigation/CatbirdNavHost.kt` |
| 1.5 | Anchor stats → list screens | **partial** — stats displayed, not tappable | `feature/thread/ThreadScreen.kt:531-549` |
| 1.6 | Thread sort/view prefs | **partial** — device-local `ThreadSort` setting exists but is never read; repo `sort` param never passed; no view (linear/tree) pref; not server-synced | `data/settings/SettingsRepository.kt:40,104`, `data/repository/ThreadRepository.kt:21` |
| 1.7 | Threadgate read/write | **absent** | — |
| 1.8 | Postgate read/write | **absent** | — |
| 1.9 | Liked-by / Reposted-by / Quotes screens | **partial** — repository functions fully implemented, **no ViewModels/screens/routes** | `data/repository/ThreadRepository.kt:105-169`, `navigation/Routes.kt` |
| 1.10 | Hidden/muted reply bucketing | **absent** — only server `hasOtherReplies` handled | `feature/thread/ThreadViewModel.kt` |

---

## Part 3 — Implementation Plan

**Goal:** Bring post interactions, the post overflow/share menus, thread view,
and the likes/reposts/quotes detail screens to parity with the official
Bluesky app, replacing local-only state (bookmarks, thread sort) with
server-backed records/preferences, while preserving Catbird-specific MLS chat
and nest-gateway auth.

**Architecture:** All interaction writes converge on repositories that use the
petrel-kotlin typed client and publish optimistic state through INFRA-4
`PostShadowManager`, so feeds, threads, and profiles render one merged truth.
Thread state moves to a single `ThreadViewModel` pipeline (fetch → bucket →
annotate → slice) mirroring social-app's traversal, parameterized by
server-synced thread preferences from INFRA-1. New UI is Compose M3 bottom
sheets/menus reusing the existing `PostCard`/`ThreadScreen` composition.

**Tech Stack:** Kotlin 2.x, Jetpack Compose + Material 3 (+ adaptive), Hilt,
Room (existing feed cache), petrel-kotlin typed client, kotlinx.serialization,
Timber, WorkManager (unaffected), ML Kit Translate (new, on-device), JUnit4 +
MockK + Robolectric, Compose UI tests.

**Spec:** Part 1 of this document.

**Global Constraints:** Kotlin 2.x with 4-space indent; Compose M3 + adaptive;
Hilt DI; Room; prefer petrel-kotlin typed generated client (raw
`AtprotoRecordClient` allowed ONLY for the documented ATIdentifier `repo`
serializer bug — every use must carry a `// PETREL-REPO-BUG` comment and be
folded back once Petrel fixes `ATProtoTypes.kt`); Timber logging; minSdk 26;
Conventional Commits, sealed via jj (`jj describe` + `jj new`). Do not touch
`mlsffi/` or MLS wiring. Never remove nest-gateway auth or MLS chat paths.

Consumed INFRA interfaces — signatures are `01-infra.md`'s, copied verbatim
(this doc consumes, never redefines; if 01 changes, 01 wins):

```kotlin
// INFRA-1 (01 Task 2). No per-field accessor methods exist — consumers derive
// per-field flows via preferences.map { ... }.
class PreferencesRepository {
    val preferences: StateFlow<BskyPreferences>   // non-null; LOGGED_OUT_DEFAULTS when logged out
    suspend fun setThreadViewPrefs(sort: String? = null, treeViewEnabled: Boolean? = null): Result<Unit>
    suspend fun hidePost(uri: String): Result<Unit>
    suspend fun unhidePost(uri: String): Result<Unit>
}
// ThreadViewPrefs(sort: String, treeViewEnabled: Boolean)
//   sort ∈ "hotness"|"oldest"|"newest"|"most-likes"|"random" (+passthrough)
// Hidden posts set: preferences.map { it.moderationPrefs.hiddenPosts }

// INFRA-4 (01 Task 7). Tri-state ShadowUri idiom; count math lives entirely
// inside mergeInto (01 spec 4.1) — there is NO delta-count model.
sealed interface ShadowUri {
    data object Pending : ShadowUri
    data class Set(val uri: String) : ShadowUri
    data object Cleared : ShadowUri
}
data class PostShadow(
    val likeUri: ShadowUri? = null,               // null = "not shadowed", inherit server state
    val repostUri: ShadowUri? = null,
    val bookmarked: Boolean? = null,
    val threadMuted: Boolean? = null,             // amended into 01 this round (Task 4 here)
    val isDeleted: Boolean = false,
    val pinned: Boolean? = null,
    val optimisticReplyCount: Int? = null,
    val detachedQuoteUris: Set<String>? = null,   // amended into 01 this round (Task 8 here); null = not shadowed
)
@Singleton
class PostShadowManager @Inject constructor() {
    /** Monotonic revision; ViewModels combine(posts, revision) and re-merge. */
    val revision: StateFlow<Long>
    fun shadow(uri: String): PostShadow?
    fun update(uri: String, transform: (PostShadow) -> PostShadow)
    fun clearAll()                                // on account switch
    fun mergeInto(post: FeedPost): FeedPost?      // null = tombstoned (isDeleted)
}
// PostInteractionService (01 Task 7) shadow-aware wrappers — the canonical
// toggle entry points for ViewModels:
//   suspend fun toggleLike(post: FeedPost): Result<Unit>
//   suspend fun toggleRepost(post: FeedPost): Result<Unit>
//   suspend fun toggleBookmark(post: FeedPost): Result<Unit>   // delegates to BookmarkRepository (Task 2 here)
//   suspend fun deletePost(uri: String): Result<Unit>
```

---

### Task 1: PostInteractionRepository on the shadow (like/repost/quote plumbing)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/PostInteractionRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/interactions/PostInteractionService.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/HomeViewModel.kt` (swap direct service calls for repository)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/PostInteractionRepositoryTest.kt`

**Interfaces:**
- Consumes: INFRA-4 `PostShadowManager` (`revision` / `shadow` / `update` / `mergeInto`, signatures per 01-infra) and `PostInteractionService.toggleLike/toggleRepost` (01 Task 7 — these own the `Pending → Set(uri)/Cleared` shadow transitions and their rollback); `SessionManager`.
- Produces:
```kotlin
@Singleton
class PostInteractionRepository @Inject constructor(
    private val service: PostInteractionService,   // 01 Task 7 shadow-aware wrappers
    private val shadow: PostShadowManager,
) {
    suspend fun toggleLike(post: FeedPost, via: StrongRef? = null): Result<Unit>
    suspend fun toggleRepost(post: FeedPost, via: StrongRef? = null): Result<Unit>
    fun canInteract(post: AppBskyFeedDefsPostView): InteractionGate
}
data class StrongRef(val uri: String, val cid: String)
sealed interface InteractionGate {
    data object Allowed : InteractionGate
    data object BlockedAuthor : InteractionGate
    data object ReplyDisabled : InteractionGate
    data object EmbeddingDisabled : InteractionGate
}
```

**Depends on:** INFRA-4.
**Size:** M

- [ ] **No count arithmetic in this layer.** All like/repost count math is
      inside `PostShadowManager.mergeInto` (01 spec 4.1, tri-state `ShadowUri`);
      this repository only serializes toggles, applies the interaction gates,
      and supplies `via`. There is no delta field to increment or roll back.
- [ ] Add per-URI `Mutex` map in `PostInteractionRepository` so a second
      toggle awaits the first (queue semantics; final state wins):
```kotlin
private val locks = ConcurrentHashMap<String, Mutex>()

suspend fun toggleLike(post: FeedPost, via: StrongRef? = null): Result<Unit> =
    locks.getOrPut(post.uri) { Mutex() }.withLock {
        // Re-read through the shadow inside the lock: a queued earlier toggle
        // may already have flipped this post. mergeInto returns null for a
        // tombstoned (isDeleted) post — nothing to toggle.
        val merged = shadow.mergeInto(post) ?: return@withLock Result.success(Unit)
        // 01 Task 7 owns the transition: Pending -> Set(uri) / Cleared, with
        // rollback to the previously captured shadow value on failure.
        service.toggleLike(merged, via)
    }

suspend fun toggleRepost(post: FeedPost, via: StrongRef? = null): Result<Unit> =
    locks.getOrPut(post.uri) { Mutex() }.withLock {
        val merged = shadow.mergeInto(post) ?: return@withLock Result.success(Unit)
        service.toggleRepost(merged, via)
    }
```
- [ ] `canInteract`: return `BlockedAuthor` when
      `post.author.viewer?.blocking != null || post.author.viewer?.blockedBy == true || post.author.viewer?.blockingByList != null`;
      `ReplyDisabled` / `EmbeddingDisabled` from `post.viewer`.
- [ ] Extend `PostInteractionService.toggleLike/toggleRepost` (and the
      underlying `like`/`repost` record writes) with an optional
      `via: StrongRef?` → set the `via` field on `AppBskyFeedLike` /
      `AppBskyFeedRepost` (already in generated types). Keep the
      `AtprotoRecordClient` path with the `// PETREL-REPO-BUG` marker; add a
      TODO referencing `Petrel/kotlin/.../core/types/ATProtoTypes.kt` fix.
- [ ] Gate plumbing: add `viewerReplyDisabled`, `viewerEmbeddingDisabled`,
      `authorBlockedForViewer` (all `Boolean = false`) to
      `domain/model/FeedModels.kt`'s `FeedPost` and populate them in the
      existing post mappers, so `canInteract`'s verdict survives the mapping
      from `AppBskyFeedDefsPostView` into the domain model that
      `PostShadowManager.mergeInto` operates on.
- [ ] Replace `ThreadViewModel.toggleLike/toggleRepost` bodies and
      `HomeViewModel` equivalents with `postInteractionRepository.toggleLike(...)`;
      delete their hand-rolled optimistic/rollback code and render from
      `combine(rawPosts, shadow.revision) { posts, _ -> posts.mapNotNull { shadow.mergeInto(it) } }`
      (01 Task 7 pattern). Grep-verify zero `"optimistic_temp_uri"` occurrences
      in these two files at completion.
- [ ] Test (MockK): optimistic flip then rollback on failure; queue coalescing
      (launch two toggles concurrently, assert exactly one create + one delete):
```kotlin
@Test
fun `toggleLike rolls back to unshadowed state on service failure`() = runTest {
    val shadow = PostShadowManager()
    val service = PostInteractionService(recordClient, shadow, sessionManager)
    coEvery { recordClient.createRecord(any(), "app.bsky.feed.like", any()) } returns
        Result.failure(IOException("boom"))
    val repo = PostInteractionRepository(service, shadow)
    val post = feedPost(uri = "at://post/1", likeUri = null, likeCount = 3)

    repo.toggleLike(post)

    assertNull(shadow.shadow("at://post/1")?.likeUri)   // back to "not shadowed"
    assertEquals(3, shadow.mergeInto(post)!!.likeCount) // count restored by mergeInto
    assertFalse(shadow.mergeInto(post)!!.isLiked)
}
```

---

### Task 2: Server-side bookmarks migration

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/BookmarkRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/bookmarks/BookmarksViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/interactions/PostInteractionService.kt` (`toggleBookmark` delegates here)
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadViewModel.kt` (toggleBookmark → `PostInteractionService`)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/BookmarkRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` typed extensions `app.bsky.bookmark.createBookmark`
  (`AppBskyBookmarkCreateBookmarkInput(uri, cid)`), `deleteBookmark`,
  `getBookmarks`; INFRA-4 `PostShadowManager` (`update`, `mergeInto`).
- Toggle path is fixed by 01 Task 7 canon:
  `PostInteractionService.toggleBookmark(post: FeedPost)` → `BookmarkRepository.toggle(...)`
  → `bookmarked` shadow. ViewModels call `PostInteractionService`, never
  `BookmarkRepository`, for the toggle; `BookmarkRepository` remains the
  record/paging layer (create/delete/getBookmarks/migration) that this doc owns.
- Produces:
```kotlin
interface BookmarkRepository {
    /** Takes the INFRA-4 merge type so PostInteractionService.toggleBookmark is a straight delegate. */
    suspend fun toggle(post: FeedPost): Result<BookmarkAction>                  // CREATED or DELETED
    suspend fun getBookmarks(cursor: String? = null, limit: Int = 50): Result<BookmarksPage>
    suspend fun migrateLocalBookmarksIfNeeded(): Result<Int>                    // returns migrated count
}
data class BookmarksPage(val items: List<AppBskyBookmarkDefsBookmarkView>, val cursor: String?)
enum class BookmarkAction { CREATED, DELETED }
```

**Depends on:** INFRA-4.
**Size:** M

- [ ] Rewrite `BookmarkRepositoryImpl`: `toggle` reads the merged state via
      `shadow.mergeInto(post)?.isBookmarked` (server `viewer.bookmarked` with
      the `bookmarked` shadow applied), flips the shadow optimistically
      (`shadow.update(post.uri) { it.copy(bookmarked = !current) }`), then calls:
```kotlin
val resp = atProtoClient.app.bsky.bookmark.createBookmark(
    AppBskyBookmarkCreateBookmarkInput(uri = ATProtocolURI(uri), cid = CID(cid))
)
if (resp.responseCode !in 200..299) error("createBookmark: HTTP ${resp.responseCode} ${resp.errorBody}")
```
      and mirror for `deleteBookmark(AppBskyBookmarkDeleteBookmarkInput(uri = ATProtocolURI(uri)))`.
      On failure restore the `bookmarked` value captured before the write
      (usually `null` = not shadowed, so the server value shows through
      `mergeInto` again). Surface `UnsupportedCollection` as a distinct message.
- [ ] `getBookmarks`: typed `app.bsky.bookmark.getBookmarks(AppBskyBookmarkGetBookmarksParameters(limit, cursor))`;
      map `blocked`/`notFound` item unions to tombstone models for the screen.
- [ ] One-shot migration: read legacy `catbird_bookmarks` SharedPreferences
      JSON; for each entry call `createBookmark`; on full success clear the
      prefs key and set `bookmarks_migrated=true`. Call from
      `BookmarksViewModel.init` (fire-and-forget with Timber logging; retry on
      next launch if partial).
- [ ] Update `BookmarksViewModel` to page through `getBookmarks` (drop the
      `getPosts` hydration — bookmark views embed the post) and expose
      pull-to-refresh + cursor load-more. Removal delegates to `toggle` and
      shows an **Undo** snackbar that re-creates on action.
- [ ] Add `suspend fun toggleBookmark(post: FeedPost): Result<Unit>` to
      `PostInteractionService` (01 Task 7 wrapper set) as a thin delegate to
      `BookmarkRepository.toggle(...)`; point `ThreadViewModel.toggleBookmark`
      and `BookmarksViewModel`'s row action at it and delete the
      SharedPreferences dual-source check.
- [ ] Test: toggle create/rollback; migration happy path:
```kotlin
@Test
fun `migrateLocalBookmarksIfNeeded creates one record per legacy entry and clears prefs`() = runTest {
    prefs.edit().putString("bookmarks_list", """[{"postUri":"at://a","postCid":"c1","addedAt":"2026-01-01T00:00:00Z"}]""").commit()
    coEvery { client.createBookmark(any()) } returns success(Unit)
    val migrated = repo.migrateLocalBookmarksIfNeeded().getOrThrow()
    assertEquals(1, migrated)
    assertNull(prefs.getString("bookmarks_list", null))
}
```

---

### Task 3: Share service — share via, copy link, copy text, send via chat

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/interactions/PostShareService.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/components/PostShareMenu.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt` (fill the empty Share onClick with `PostShareService.shareProfileUrl`)
- Test: `app/src/test/kotlin/blue/catbird/services/interactions/PostShareServiceTest.kt`

**Interfaces:**
- Consumes: `android.content.ClipboardManager`, `Intent.ACTION_SEND`;
  `UnifiedChatRepository` (recent conversations — Bluesky DMs and MLS chats).
- Produces:
```kotlin
@Singleton
class PostShareService @Inject constructor(@ApplicationContext private val context: Context) {
    fun postShareUrl(authorHandleOrDid: String, postUri: String): String   // https://bsky.app/profile/{h}/post/{rkey}
    fun profileShareUrl(handleOrDid: String): String
    fun shareViaSheet(url: String)
    fun copyToClipboard(label: String, text: String)
    fun copyPostText(record: AppBskyFeedPost): String   // text with facet link URLs expanded, returned for toast/testing
}
```

**Depends on:** — (standalone; menu wiring in Task 10).
**Size:** S

- [ ] URL builder: rkey = `postUri.substringAfterLast('/')`; prefer handle,
      fall back to DID when handle is `handle.invalid`.
- [ ] `copyPostText`: walk `record.facets`; for each link facet splice the
      facet's `uri` after the truncated display text (parity with social-app
      `richTextToString(richText, true)`); plain text otherwise.
- [ ] `PostShareMenu` composable: M3 `ModalBottomSheet` with rows *Send via
      chat* (horizontal `LazyRow` of up to 5 recent conversations from
      `UnifiedChatRepository`, tap → existing chat route with a pending-embed
      argument; MLS conversations receive the URL as message text since MLS
      has no post-embed lexicon), *Share via…*, *Copy link to post*; warning
      row when author has `!no-unauthenticated` label ("This post is only
      visible to logged-in users.").
- [ ] Feed-feedback `interactionShare` hook point: expose
      `onShared: (() -> Unit)?` parameter (feeds area wires it; no-op here).
- [ ] Robolectric test:
```kotlin
@Test
fun `postShareUrl builds bsky app link from handle and rkey`() {
    val url = service.postShareUrl("alice.bsky.social", "at://did:plc:x/app.bsky.feed.post/3kabc")
    assertEquals("https://bsky.app/profile/alice.bsky.social/post/3kabc", url)
}
```

---

### Task 4: Mute thread

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/ThreadMuteRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ThreadMuteRepositoryTest.kt`

**Interfaces:**
- Consumes: typed `app.bsky.graph.muteThread(AppBskyGraphMuteThreadInput(root))` / `unmuteThread`; INFRA-4 shadow (`threadMuted`).
- Produces:
```kotlin
@Singleton
class ThreadMuteRepository @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val shadow: PostShadowManager,
) {
    suspend fun toggleThreadMute(post: AppBskyFeedDefsPostView, record: AppBskyFeedPost?): Result<Boolean> // returns new muted state
}
```

**Depends on:** INFRA-4.
**Size:** S

- [ ] Root resolution: `record?.reply?.root?.uri?.value ?: post.uri.value`
      (matches PostMenuItems.tsx:162).
- [ ] Optimistic write against the tri-state shadow's nullable `threadMuted`
      field (INFRA-4, amended into 01 for this task):
```kotlin
val before = shadow.shadow(post.uri.value)?.threadMuted     // null = not shadowed
shadow.update(post.uri.value) { it.copy(threadMuted = next) }
// on failure: shadow.update(post.uri.value) { it.copy(threadMuted = before) } and Result.failure(e)
```
      Success returns `next` so the caller toasts "You will (no longer) receive
      notifications for this thread".
- [ ] Muted state read: `PostShadowManager.mergeInto(post)`'s merged value —
      shadow `threadMuted` when non-null, otherwise server
      `post.viewer?.threadMuted == true`. Never read the shadow directly in UI.
- [ ] Test: root falls back to post URI for non-replies; endpoint receives the
      reply-root URI for replies:
```kotlin
@Test
fun `toggleThreadMute mutes on reply root, not the reply itself`() = runTest {
    val slot = slot<AppBskyGraphMuteThreadInput>()
    coEvery { client.muteThread(capture(slot)) } returns success(Unit)
    repo.toggleThreadMute(replyPost, replyRecordWithRoot("at://root/app.bsky.feed.post/1")).getOrThrow()
    assertEquals("at://root/app.bsky.feed.post/1", slot.captured.root.value)
}
```

---

### Task 5: Delete own post

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/services/interactions/PostInteractionService.kt` (`deletePost` — 01 Task 7 wrapper — routed at `FeedRepository.deletePost`)
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt` (`deletePost` stays the record-delete layer; the tombstone shadow is set by the service)
- Create: `app/src/main/kotlin/blue/catbird/ui/components/ConfirmDialogs.kt` (reusable `DeletePostConfirmDialog`, `HidePostConfirmDialog`, `HideReplyConfirmDialog`, `DetachQuoteConfirmDialog`)
- Test: `app/src/test/kotlin/blue/catbird/services/interactions/PostInteractionServiceDeleteTest.kt`

**Interfaces:**
- Consumes: `PostInteractionService.deletePost(uri: String): Result<Unit>` (01 Task 7 — `isDeleted` shadow + `com.atproto.repo.deleteRecord`); existing `FeedRepository.deletePost(uri)` as its record-delete implementation; `SessionManager.getSession()?.did` for `isAuthor` gating.
- Produces: no new delete API — this task wires the confirm dialogs, toasts, `isAuthor` gating, and anchor-navigation behavior on top of the 01 wrapper.

**Depends on:** INFRA-4.
**Size:** S

- [ ] `DeletePostConfirmDialog(onConfirm)`: M3 `AlertDialog`, title "Delete
      this post?", body "If you remove this post, you won't be able to
      recover it.", destructive confirm "Delete".
- [ ] On success from thread anchor: caller navigates back (wired Task 10/13);
      toast "Post deleted"; failure toast "Failed to delete post, please try
      again".
- [ ] Feed/thread renderers already consuming shadow drop posts with
      `isDeleted` (feeds area consumes; thread handled in Task 13 by mapping
      the anchor to a tombstone and removing replies' subtrees is NOT required
      — parity keeps children with a "deleted" anchor tombstone).
- [ ] Test: delete calls the record layer and tombstones through the shadow
      (`mergeInto` then returns `null` for that post):
```kotlin
@Test
fun `deletePost marks shadow deleted and mergeInto tombstones the post`() = runTest {
    coEvery { recordClient.deleteRecord(any(), "app.bsky.feed.post", any()) } returns okResponse()
    val uri = "at://did:plc:me/app.bsky.feed.post/3k"
    service.deletePost(uri).getOrThrow()
    assertTrue(shadow.shadow(uri)!!.isDeleted)
    assertNull(shadow.mergeInto(feedPost(uri = uri)))
}
```

---

### Task 6: Pin / unpin post to profile

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ProfilePinTest.kt`

**Interfaces:**
- Consumes: `AtprotoRecordClient` (extend with `putRecord`/`getRecord` — same
  `// PETREL-REPO-BUG` rationale); typed `app.bsky.actor.getProfile`; INFRA-4 shadow (`pinned`).
- Produces:
```kotlin
suspend fun ProfileRepository.setPinnedPost(postUri: String, postCid: String, pin: Boolean): Result<Unit>
```
plus on `AtprotoRecordClient`:
```kotlin
suspend fun putRecord(repo: String, collection: String, rkey: String, record: JsonElement, swapRecord: String? = null): ATProtoResponse<ComAtprotoRepoPutRecordOutput>
suspend fun getRecord(repo: String, collection: String, rkey: String): ATProtoResponse<ComAtprotoRepoGetRecordOutput>
```

**Depends on:** INFRA-4, Task 5 (shares confirm-dialog file only — soft).
**Size:** S

- [ ] Read own `app.bsky.actor.profile` record (`rkey = "self"`, RecordNotFound
      ⇒ build fresh record), set/clear `pinnedPost = {uri, cid}` preserving all
      other fields (displayName, description, avatar, banner, labels, ...),
      `putRecord` back with `swapRecord` = read CID for CAS safety.
- [ ] Shadow: set `pinned=true` on the new post and `pinned=false` on the
      previously pinned URI (from `getProfile(currentDid).pinnedPost?.uri`)
      before the write; roll back both on failure.
- [ ] Menu label state from shadow-merged `post.viewer?.pinned`.
- [ ] Test: preserves unrelated profile fields on upsert (feed the fake
      getRecord a profile with displayName+avatar; assert putRecord body keeps
      them and adds pinnedPost).

---

### Task 7: Threadgate repository — hide reply for everyone + interaction settings

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/ThreadgateRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/PostInteractionSettingsSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/PostInteractionSettingsViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ThreadgateRepositoryTest.kt`

**Interfaces:**
- Consumes: `AtprotoRecordClient.getRecord/putRecord` (Task 6);
  typed `com.atproto.identity.resolveHandle`; generated `AppBskyFeedThreadgate`
  types; INFRA-1 (session-local hidden-replies overlay lives here instead).
- Produces:
```kotlin
@Singleton
class ThreadgateRepository @Inject constructor(
    private val recordClient: AtprotoRecordClient,
    private val atProtoClient: ATProtoClient,
    private val sessionManager: SessionManager,
    private val json: Json,
) {
    companion object { const val MAX_HIDDEN_REPLIES = 300 }
    val locallyHiddenReplies: StateFlow<Map<String, Set<String>>>   // rootUri -> hidden reply uris (optimistic overlay)
    suspend fun getRecord(rootPostUri: String): Result<AppBskyFeedThreadgate?>
    suspend fun setReplyVisibility(rootPostUri: String, replyUri: String, hide: Boolean): Result<Unit>
    suspend fun setAllowRules(rootPostUri: String, allow: List<ThreadgateAllowSetting>): Result<Unit>
}
sealed interface ThreadgateAllowSetting {
    data object Everybody : ThreadgateAllowSetting
    data object Nobody : ThreadgateAllowSetting
    data object Mentioned : ThreadgateAllowSetting
    data object Following : ThreadgateAllowSetting
    data object Followers : ThreadgateAllowSetting
    data class List(val listUri: String) : ThreadgateAllowSetting
}
class MaxHiddenRepliesException : Exception("You can hide a maximum of 300 replies")
```

**Depends on:** Task 6 (AtprotoRecordClient.putRecord/getRecord).
**Size:** L

- [ ] `getRecord`: parse root URI host; if it's a handle, resolve via typed
      `com.atproto.identity.resolveHandle`; `getRecord(repo=did,
      collection="app.bsky.feed.threadgate", rkey=rootRkey)`; RecordNotFound →
      `null` (match on `errorBody` containing `RecordNotFound` or 400 code —
      mirror social-app's `isRecordNotFoundError`).
- [ ] `setReplyVisibility` (upsert, read-modify-write):
```kotlin
suspend fun setReplyVisibility(rootPostUri: String, replyUri: String, hide: Boolean): Result<Unit> = runCatching {
    val did = sessionManager.getSession()?.did ?: error("Not authenticated")
    require(AtUriParts.of(rootPostUri).authority == did) { "Only the root author can hide replies" }
    val prev = getRecord(rootPostUri).getOrThrow()
    val hidden = (prev?.hiddenReplies.orEmpty()).map { it.value }.toMutableSet()
    if (hide) {
        if (hidden.size >= MAX_HIDDEN_REPLIES) throw MaxHiddenRepliesException()
        hidden += replyUri
    } else hidden -= replyUri
    val next = AppBskyFeedThreadgate(
        post = ATProtocolURI(rootPostUri),
        allow = prev?.allow,                       // preserve, may be null = everybody
        hiddenReplies = hidden.map { ATProtocolURI(it) },
        createdAt = prev?.createdAt ?: ATProtocolDate(nowISO8601()),
    )
    writeRecord(did, rootPostUri, next)            // putRecord with $type stamped, nulls stripped
    updateLocalOverlay(rootPostUri, replyUri, hide)
}
```
- [ ] `setAllowRules`: same upsert preserving `hiddenReplies`; map settings to
      record unions (`AppBskyFeedThreadgateMentionRule` / `FollowingRule` /
      `FollowerRule` / `ListRule`); `Everybody` ⇒ `allow = null`; `Nobody` ⇒
      `allow = emptyList()`. Retry the put twice on IOException (parity with
      `networkRetry(2, ...)`).
- [ ] `PostInteractionSettingsSheet`: M3 bottom sheet, sections "Who can
      reply" (Everybody / Nobody / combinable checkboxes: Mentioned users,
      Followed users, Your followers, + user lists fetched via existing
      `ListRepository`) and "Quote settings" (Allow quote posts toggle →
      Task 8 postgate). Save button calls both repos; loading + error states.
      ViewModel:
```kotlin
@HiltViewModel
class PostInteractionSettingsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val threadgateRepo: ThreadgateRepository,
    private val postgateRepo: PostgateRepository,
    private val listRepository: ListRepository,
) : ViewModel() {
    val uiState: StateFlow<InteractionSettingsUiState>
    fun setAllow(setting: ThreadgateAllowSetting, enabled: Boolean)
    fun setQuotesEnabled(enabled: Boolean)
    fun save(onDone: () -> Unit)
}
```
- [ ] Test: cap enforcement + preservation of `allow` when toggling
      visibility:
```kotlin
@Test
fun `setReplyVisibility preserves existing allow rules`() = runTest {
    stubGetRecord(threadgateWith(allow = listOf(mentionRule), hiddenReplies = emptyList()))
    val body = captureputRecordBody()
    repo.setReplyVisibility(rootUri, replyUri, hide = true).getOrThrow()
    val written = json.decodeFromJsonElement<AppBskyFeedThreadgate>(body.captured["record"]!!)
    assertEquals(1, written.allow?.size)
    assertEquals(listOf(replyUri), written.hiddenReplies?.map { it.value })
}
```

---

### Task 8: Postgate repository — detach quote / quote gating

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/PostgateRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/PostgateRepositoryTest.kt`

**Interfaces:**
- Consumes: `AtprotoRecordClient.getRecord/putRecord`; generated `AppBskyFeedPostgate`; INFRA-4 shadow (`detachedQuoteUris`).
- Produces:
```kotlin
@Singleton
class PostgateRepository @Inject constructor(...) {
    suspend fun toggleQuoteDetachment(quotingPostUri: String, quotedPostUri: String, detach: Boolean): Result<Unit>
    suspend fun setEmbeddingEnabled(ownPostUri: String, enabled: Boolean): Result<Unit>
    fun quoteEmbedOf(post: AppBskyFeedDefsPostView, viewerDid: String?): QuoteEmbedInfo?
}
data class QuoteEmbedInfo(val quotedUri: String, val isOwnedByViewer: Boolean, val isDetached: Boolean)
```

**Depends on:** Task 6, INFRA-4.
**Size:** M

- [ ] `quoteEmbedOf`: inspect `post.embed` unions
      (`AppBskyEmbedRecordView` / `RecordWithMediaView`); detached state when
      the inner record is `ViewDetached`; `isOwnedByViewer` when quoted URI
      host == viewerDid — mirrors `getMaybeDetachedQuoteEmbed`.
- [ ] `toggleQuoteDetachment`: upsert postgate at the **quoted** post's
      repo/rkey (viewer must own it): add/remove `quotingPostUri` in
      `detachedEmbeddingUris` (cap 50), preserve `embeddingRules`; shadow the
      quoting post so its embed renders the detached placeholder immediately:
```kotlin
val before = shadow.shadow(quotingPostUri)?.detachedQuoteUris      // null = not shadowed
shadow.update(quotingPostUri) {
    val next = it.detachedQuoteUris.orEmpty().let { set ->
        if (detach) set + quotedPostUri else set - quotedPostUri
    }
    it.copy(detachedQuoteUris = next)
}
// on failure: shadow.update(quotingPostUri) { it.copy(detachedQuoteUris = before) }
```
      `mergeInto` swaps the embed for the detached placeholder when the quoted
      URI is in the set (01 spec 4.1); this task keeps no counters of its own.
- [ ] `setEmbeddingEnabled(false)` writes `embeddingRules = [DisableRule]`
      (used by Task 7's sheet).
- [ ] Test: detach writes quoting URI into quoted post's postgate record and
      preserves embeddingRules.

---

### Task 9: On-device translation

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/translation/TranslationService.kt`
- Modify: `app/gradle/libs.versions.toml` + `app/build.gradle.kts` (add `com.google.mlkit:translate:17.0.3`)
- Test: `app/src/test/kotlin/blue/catbird/services/translation/TranslationServiceTest.kt`

**Interfaces:**
- Consumes: ML Kit `TranslateRemoteModel`/`Translator`; post `langs` tags; system locale.
- Produces:
```kotlin
@Singleton
class TranslationService @Inject constructor(@ApplicationContext private val context: Context) {
    sealed interface TranslationState {
        data object Idle : TranslationState
        data object Loading : TranslationState
        data class Success(val translatedText: String, val sourceLang: String) : TranslationState
        data class Error(val message: String) : TranslationState
    }
    fun stateFor(key: String): StateFlow<TranslationState>
    suspend fun translate(key: String, text: String, targetLang: String, sourceLangHints: List<String>)
    fun clear(key: String)
    fun googleTranslateUrl(text: String, targetLang: String): String  // fallback: open in browser/custom tab
}
```

**Depends on:** —.
**Size:** M

- [ ] Source language: first entry of the post's `langs` two-letter-normalized;
      if absent use ML Kit language ID (`com.google.mlkit:language-id`) on the
      text; if unsupported → `Error` state so UI offers the Google Translate
      URL `https://translate.google.com/?sl=auto&tl={target}&text={urlencoded}&op=translate`.
- [ ] Model download with `DownloadConditions.Builder().build()` (allow
      metered — parity: mobile app downloads on demand); state machine per
      post-URI key in a `ConcurrentHashMap<String, MutableStateFlow<...>>`.
- [ ] UI contract (consumed in Task 10 + thread/feed post rendering): when
      `Success`, the post body shows translated text with a "Hide translation"
      affordance; menu label cycles Translate → Translating… → Hide
      translation.
- [ ] Test (JVM, translator faked behind an interface seam
      `MlKitTranslatorFactory`): translate happy path emits Loading→Success;
      `googleTranslateUrl` encodes text.

---

### Task 10: Unified post overflow menu (PostMenuSheet)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/components/PostMenuSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/components/PostMenuState.kt` (visibility calculator, pure)
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (replace inline `DropdownMenu` blocks with `PostShareMenu` + `PostMenuSheet` triggers; add share icon button; repost menu gains `embeddingDisabled` gating; reply button gains `replyDisabled` gating)
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadScreen.kt`, `feature/thread/ThreadViewModel.kt` (menu actions delegate to new repos)
- Test: `app/src/test/kotlin/blue/catbird/ui/components/PostMenuStateTest.kt`, `app/src/androidTest/kotlin/blue/catbird/ui/components/PostMenuSheetTest.kt`

**Interfaces:**
- Consumes: Tasks 1–9 repositories/services; `SessionManager`; INFRA-1
  `PreferencesRepository` — hidden posts come straight from
  `preferences.map { it.moderationPrefs.hiddenPosts }` and "Hide post/reply for
  me" calls `preferencesRepository.hidePost(uri)` (there is no wrapper
  repository; the official app exposes no un-hide affordance on a post, so
  `unhidePost` is not wired here — the moderation-settings screen owns it) —
  plus INFRA-1's muted-words dialog entry, INFRA-2 (report flow stays `ReportSheet`).
- Produces:
```kotlin
data class PostMenuVisibility(
    val isAuthor: Boolean, val isReply: Boolean, val isRootPostAuthor: Boolean,
    val canPin: Boolean, val canDelete: Boolean, val canEditInteractionSettings: Boolean,
    val canHideForMe: Boolean, val canHideReplyForEveryone: Boolean,
    val isReplyHiddenByThreadgate: Boolean, val canDetachQuote: Boolean,
    val quoteDetached: Boolean, val isThreadMuted: Boolean,
    val isAuthorMuted: Boolean, val isAuthorBlocked: Boolean, val isPinned: Boolean,
)
fun computePostMenuVisibility(
    post: AppBskyFeedDefsPostView, record: AppBskyFeedPost?, viewerDid: String?,
    hiddenPosts: Set<String>, threadgateHiddenReplies: Set<String>, quoteEmbed: QuoteEmbedInfo?,
): PostMenuVisibility

@Composable
fun PostMenuSheet(post: AppBskyFeedDefsPostView, record: AppBskyFeedPost?, visibility: PostMenuVisibility,
    actions: PostMenuActions, onDismiss: () -> Unit)
class PostMenuActions( // one lambda per menu action; VMs construct it
    val onTranslate: () -> Unit, val onCopyText: () -> Unit, val onMuteThread: () -> Unit,
    val onMuteWords: () -> Unit, val onHideForMe: () -> Unit, val onToggleReplyVisibility: () -> Unit,
    val onToggleQuoteDetach: () -> Unit, val onMuteAuthor: () -> Unit, val onBlockAuthor: () -> Unit,
    val onReport: () -> Unit, val onPin: () -> Unit, val onEditInteractionSettings: () -> Unit,
    val onDelete: () -> Unit,
)
```

**Depends on:** Tasks 1, 3, 4, 5, 6, 7, 8, 9; INFRA-1, INFRA-2.
**Size:** M

- [ ] `computePostMenuVisibility` is a pure function encoding every gate from
      spec 1.4 (`isRootPostAuthor` = host DID of
      `record?.reply?.root?.uri ?: post.uri` == viewerDid;
      `canHideReplyForEveryone = !isAuthor && isRootPostAuthor && !hiddenForMe && isReply`;
      `canDetachQuote = quoteEmbed?.isOwnedByViewer == true`; etc.).
- [ ] `PostMenuSheet`: M3 `ModalBottomSheet`, grouped with dividers in the
      spec's order; destructive items (`Delete`) in error color; confirmation
      dialogs from Task 5's `ConfirmDialogs.kt` for delete / hide-for-me /
      hide-reply / detach.
- [ ] Hide-for-me action, wired directly to INFRA-1 (no intermediate
      repository):
```kotlin
// in the host ViewModel that builds PostMenuActions
val hiddenPosts: StateFlow<Set<String>> =
    preferencesRepository.preferences
        .map { it.moderationPrefs.hiddenPosts }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

fun onHideForMe(uri: String) = viewModelScope.launch {
    preferencesRepository.hidePost(uri)
        .onSuccess { toast("Post hidden") }
        .onFailure { Timber.e(it, "hidePost failed"); toast("Failed to hide post") }
}
```
      `computePostMenuVisibility` receives that same set as `hiddenPosts`, so
      `canHideForMe = !isAuthor && uri !in hiddenPosts`; feeds and Task 13's
      thread bucketing subscribe to the identical flow.
- [ ] `PostCard`: overflow icon opens `PostMenuSheet`; new share icon opens
      `PostShareMenu`; existing `onReportClick/onMuteAuthorClick/onBlockAuthorClick`
      params fold into `PostMenuActions` (keep the existing param surface as
      deprecated pass-throughs to limit churn in feed call sites this task —
      callers migrate as they adopt INFRA-4).
- [ ] JVM test (pure gate matrix):
```kotlin
@Test
fun `hide reply for everyone only offered to root author on others' replies`() {
    val v = computePostMenuVisibility(
        post = replyBy("did:plc:other"), record = replyRecord(root = "at://did:plc:me/app.bsky.feed.post/1"),
        viewerDid = "did:plc:me", hiddenPosts = emptySet(), threadgateHiddenReplies = emptySet(), quoteEmbed = null,
    )
    assertTrue(v.canHideReplyForEveryone)
    assertFalse(computePostMenuVisibility(post = ownPost("did:plc:me"), record = null, viewerDid = "did:plc:me",
        hiddenPosts = emptySet(), threadgateHiddenReplies = emptySet(), quoteEmbed = null).canHideReplyForEveryone)
}
```
- [ ] Compose UI test: author sees Pin/Delete/Edit-settings and no
      Mute/Block/Report; non-author sees the inverse.

---

### Task 11: Liked-by / Reposted-by / Quotes screens

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/PostEngagementViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/PostLikedByScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/PostRepostedByScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/PostQuotesScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadScreen.kt` (EngagementStat rows become clickable)
- Test: `app/src/test/kotlin/blue/catbird/feature/thread/PostEngagementViewModelTest.kt`

**Interfaces:**
- Consumes: existing `ThreadRepository.getPostLikes/getPostReposts/getPostQuotes` (already typed-client based); existing follow button component from `feature/profile`.
- Produces:
```kotlin
object Routes {
    const val POST_LIKED_BY = "thread/{postUri}/liked_by"
    const val POST_REPOSTED_BY = "thread/{postUri}/reposted_by"
    const val POST_QUOTES = "thread/{postUri}/quotes"
    fun postLikedBy(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}/liked_by"
    // ... repostedBy / quotes builders
}
@HiltViewModel
class PostEngagementViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle, private val threadRepository: ThreadRepository,
) : ViewModel() {
    data class UiState<T>(val items: List<T> = emptyList(), val cursor: String? = null,
        val isLoading: Boolean = true, val isLoadingMore: Boolean = false, val error: String? = null)
    val likedBy: StateFlow<UiState<LikeUser>>
    val repostedBy: StateFlow<UiState<RepostUser>>
    val quotes: StateFlow<UiState<AppBskyFeedDefsPostView>>
    fun loadMore(kind: EngagementKind)
    fun refresh(kind: EngagementKind)
}
enum class EngagementKind { LIKES, REPOSTS, QUOTES }
```

**Depends on:** — (repo layer exists).
**Size:** M

- [ ] One ViewModel parameterized by route kind (or three thin subclasses of a
      shared pager helper) with cursor pagination; guard duplicate loads with
      an `isLoadingMore` latch; append pages, dedupe by did/uri.
- [ ] LikedBy/RepostedBy: `LazyColumn` of profile rows (avatar, name, handle,
      follow button); empty states "No likes yet" / "No reposts yet"; error
      footer with retry.
- [ ] Quotes: `LazyColumn` of `PostCard`s (full interaction bar via Task 1
      repository); title subtitle "N quotes" from anchor `quoteCount`.
- [ ] ThreadScreen: `EngagementStat` becomes clickable — reposts →
      `Routes.postRepostedBy(uri)`, likes → `postLikedBy`, add a quotes stat
      (`post.quoteCount`) → `postQuotes`; wire nav lambdas through
      `CatbirdNavHost`.
- [ ] Test: pagination appends and preserves cursor:
```kotlin
@Test
fun `loadMore appends next likes page`() = runTest {
    coEvery { threadRepo.getPostLikes(uri, null, any()) } returns Result.success(LikesList(page1, "cur1"))
    coEvery { threadRepo.getPostLikes(uri, "cur1", any()) } returns Result.success(LikesList(page2, null))
    val vm = makeVm(uri)
    advanceUntilIdle(); vm.loadMore(EngagementKind.LIKES); advanceUntilIdle()
    assertEquals(page1.size + page2.size, vm.likedBy.value.items.size)
    assertNull(vm.likedBy.value.cursor)
}
```

---

### Task 12: Server-synced thread preferences + header dropdown

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadOptionsMenu.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadScreen.kt` (top-bar action slot)
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (delete the now-dead `threadSort` key and any UI that exposes it — the *value* migration is owned by 01 Task 2, not this doc)
- Test: `app/src/test/kotlin/blue/catbird/feature/thread/ThreadPreferencesTest.kt`

**Interfaces:**
- Consumes: INFRA-1 `PreferencesRepository` — read via
  `preferences.map { it.threadViewPrefs }` (no per-field accessor exists),
  write via `suspend fun setThreadViewPrefs(sort: String? = null, treeViewEnabled: Boolean? = null): Result<Unit>`
  (signature per 01-infra; a `null` argument leaves that field untouched).
  `ThreadViewPrefs(sort: String, treeViewEnabled: Boolean)` with
  `sort ∈ "hotness"|"oldest"|"newest"|"most-likes"|"random"` (+passthrough).
- Produces:
```kotlin
/**
 * The five lexicon sort values (INFRA-1 `ThreadViewPrefs.sort`) paired with the
 * `getPostThreadV2` query value each maps to. social-app's normalizeSort folds
 * everything that is not oldest/newest onto "top"; the stored preference keeps
 * its original lexicon value so other clients see it unchanged.
 */
enum class ThreadSortOption(val wire: String, val queryValue: String) {
    HOTNESS("hotness", "top"),
    OLDEST("oldest", "oldest"),
    NEWEST("newest", "newest"),
    MOST_LIKES("most-likes", "top"),
    RANDOM("random", "top");

    companion object {
        fun fromWire(v: String?): ThreadSortOption = entries.firstOrNull { it.wire == v } ?: HOTNESS
    }
}
enum class ThreadViewOption { LINEAR, TREE }
// on ThreadViewModel:
val sort: StateFlow<ThreadSortOption>
val view: StateFlow<ThreadViewOption>
fun setSort(sort: ThreadSortOption)
fun setView(view: ThreadViewOption)
```

**Depends on:** INFRA-1.
**Size:** M

- [ ] Seed both flows from INFRA-1:
```kotlin
private val threadPrefs = preferencesRepository.preferences.map { it.threadViewPrefs }
val sort: StateFlow<ThreadSortOption> = threadPrefs.map { ThreadSortOption.fromWire(it.sort) }
    .stateIn(viewModelScope, SharingStarted.Eagerly, ThreadSortOption.HOTNESS)
val view: StateFlow<ThreadViewOption> = threadPrefs.map {
    if (it.treeViewEnabled) ThreadViewOption.TREE else ThreadViewOption.LINEAR
}.stateIn(viewModelScope, SharingStarted.Eagerly, ThreadViewOption.LINEAR)
```
      An unrecognized passthrough `sort` string falls back to `HOTNESS`
      (query value `top`) rather than throwing.
- [ ] `setSort`/`setView` update local state immediately, re-trigger
      `loadThread()` with new params, and persist debounced 2s
      (`Job`-cancelling launch) via
      `preferencesRepository.setThreadViewPrefs(sort = option.wire)` /
      `setThreadViewPrefs(treeViewEnabled = enabled)` — pass only the field
      being changed; flush the pending job on `onCleared()`.
- [ ] Fetch params per spec 1.5: linear → `below=10, branchingFactor=1`; tree
      → `below=4, branchingFactor=null`; pass `sort = sort.value.queryValue`
      (extend `ThreadRepository.getThreadV2` signature with
      `branchingFactor: Int?` and forward it to
      `AppBskyUnspeccedGetPostThreadV2Parameters`).
- [ ] `ThreadOptionsMenu`: `DropdownMenu` from a top-bar tune icon — radio
      groups "Show replies as" (Linear/Threaded) and "Reply sorting"
      (Top/Oldest/Newest), mirroring HeaderDropdown.tsx. "Top" selects
      `HOTNESS`; a stored `MOST_LIKES`/`RANDOM` also renders the Top radio as
      checked and is rewritten to `hotness` only if the user re-picks Top.
- [ ] Legacy `SettingsRepository.threadSort` values are migrated to INFRA-1 by
      **01 Task 2's one-shot preferences migration** (`MOST_LIKED → "most-likes"`).
      This task only deletes the dead key/UI after that migration exists — do
      not add a second migration path here.
- [ ] Test: sort change refetches with the query value and debounced-persists
      the lexicon value exactly once:
```kotlin
@Test
fun `setSort refetches thread with query value and persists lexicon value once`() = runTest {
    vm.setSort(ThreadSortOption.NEWEST); advanceTimeBy(2500)
    coVerify { threadRepo.getThreadV2(any(), any(), below = 10, branchingFactor = 1, sort = "newest") }
    coVerify(exactly = 1) { prefsRepo.setThreadViewPrefs(sort = "newest", treeViewEnabled = null) }
}

@Test
fun `most-likes preference queries top and stays most-likes until re-picked`() = runTest {
    prefsFlow.value = prefs(threadViewPrefs = ThreadViewPrefs(sort = "most-likes", treeViewEnabled = false))
    advanceUntilIdle()
    assertEquals("top", vm.sort.value.queryValue)
    coVerify(exactly = 0) { prefsRepo.setThreadViewPrefs(any(), any()) }
}
```

---

### Task 13: Thread parity — bucketing, tree view, tombstones, pagination, inline reply

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadTraversal.kt` (pure functions)
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/` (extend `ThreadItemV2` with `isAnchor`, `mutedByViewer`, `hiddenByThreadgate`, and a `ThreadDisplayItem` sealed render model)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (composer result → reply insertion callback)
- Test: `app/src/test/kotlin/blue/catbird/feature/thread/ThreadTraversalTest.kt`

**Interfaces:**
- Consumes: `ThreadRepository.getThreadV2/getThreadOtherV2`; Task 7
  `ThreadgateRepository.locallyHiddenReplies` + threadgate view from the
  response; INFRA-1 `PreferencesRepository.preferences.map { it.moderationPrefs.hiddenPosts }`
  for the hidden-for-me set (consumed directly — there is no hidden-posts
  wrapper repository); INFRA-2
  `ModerationEngine.moderatePost(subject: ModerationSubjectPost): ModerationDecision`
  with `decision.ui(ModerationContext.CONTENT_LIST).filter` as the filter
  verdict (signature per 01-infra); INFRA-4 shadow (`mergeInto` for merged posts, a
  `null` return for deleted tombstones); Task 12 sort/view.
- Produces:
```kotlin
sealed interface ThreadDisplayItem {
    val key: String
    data class Post(override val key: String, val item: ThreadItemV2, val isAnchor: Boolean,
        val depth: Int, val showChildLine: Boolean) : ThreadDisplayItem
    data class Tombstone(override val key: String, val kind: TombstoneKind) : ThreadDisplayItem
    data class ReadMore(override val key: String, val targetUri: String, val moreCount: Int) : ThreadDisplayItem
    data class ReadMoreUp(override val key: String, val targetUri: String) : ThreadDisplayItem
    data class ShowOtherReplies(override val key: String) : ThreadDisplayItem
    data class ReplyComposerPrompt(override val key: String) : ThreadDisplayItem
}
enum class TombstoneKind { BLOCKED, NOT_FOUND, DELETED, NO_UNAUTHENTICATED }
fun buildThreadDisplay(
    items: List<ThreadItemV2>, view: ThreadViewOption, viewerDid: String?,
    hiddenPostUris: Set<String>, threadgateHiddenReplies: Set<String>,
    moderationVerdicts: Map<String, Boolean>, // uri -> filtered
    otherItemsVisible: Boolean, hasServerOtherReplies: Boolean, serverOtherItems: List<ThreadItemV2>,
): List<ThreadDisplayItem>
```

**Depends on:** Tasks 7, 12; INFRA-1, INFRA-2, INFRA-4; Task 10 (menu on thread rows).
**Size:** L

- [ ] `buildThreadDisplay` (pure, exhaustive tests): walk positive-depth
      subtrees; a top-level reply whose URI is threadgate-hidden /
      hidden-for-me / whose author is muted (and ≠ viewer, ≠ anchor author)
      moves **with its subtree** to the other-items bucket. Main list then
      gets `ShowOtherReplies` appended when the bucket or
      `hasServerOtherReplies` is non-empty and not yet visible; when visible,
      bucket + `serverOtherItems` render after a divider.
- [ ] `hiddenPostUris` is supplied by the ViewModel straight from INFRA-1 —
      `preferencesRepository.preferences.map { it.moderationPrefs.hiddenPosts }` —
      combined into the display pipeline alongside the threadgate overlay and
      the shadow revision:
```kotlin
val display: StateFlow<List<ThreadDisplayItem>> = combine(
    rawThreadItems,
    preferencesRepository.preferences.map { it.moderationPrefs.hiddenPosts },
    threadgateRepository.locallyHiddenReplies,
    postShadowManager.revision,
    otherItemsVisible,
) { items, hiddenPosts, localHidden, _, showOther ->
    buildThreadDisplay(
        items = items.mapNotNull { it.withMergedPost(postShadowManager) },
        view = view.value, viewerDid = sessionManager.getSession()?.did,
        hiddenPostUris = hiddenPosts,
        threadgateHiddenReplies = serverThreadgateHidden + localHidden[rootUri].orEmpty(),
        moderationVerdicts = moderationVerdicts(items),
        otherItemsVisible = showOther,
        hasServerOtherReplies = hasServerOtherReplies.value,
        serverOtherItems = serverOtherItems.value,
    )
}.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
```
- [ ] Tombstones: map `isBlocked → BLOCKED`, `isNotFound → NOT_FOUND`,
      `isNoUnauthenticated → NO_UNAUTHENTICATED`, shadow `isDeleted → DELETED`
      (anchor keeps children below the tombstone). Render minimal M3 cards
      ("Post blocked" / "Post not found" / "Post deleted" / "Sign in to view").
- [ ] `ReadMore` rows: in linear view, when a slice was truncated (existing
      `ReplySlice.hasMoreReplies`), emit `ReadMore(targetUri =
      continueThreadUri, moreCount)`; tapping navigates to
      `Routes.thread(targetUri)` (new anchor — existing behavior, now
      formalized). `ReadMoreUp` when the fetched parent chain is truncated
      (`items.first().depth > MIN_PARENT_DEPTH_FETCHED`): navigates to the
      topmost fetched parent.
- [ ] Tree view rendering: indent by `min(depth, 6) * 12.dp` with vertical
      connector lines; linear keeps current slice layout. Switch on Task 12
      `view`.
- [ ] Parent pagination: keep all fetched parents in the VM but expose only
      the last `maxParents` (start 5); scrolling to list top (`firstVisible
      == 0` + drag up via `snapshotFlow`) raises `maxParents += 5`. Anchor
      pinning: initial scroll index = current parent count so the anchor lands
      at top (LazyColumn `rememberLazyListState(initialFirstVisibleItemIndex)`),
      recomputed when view/sort change.
- [ ] Inline reply prompt: `ReplyComposerPrompt` row under the anchor
      (avatar + "Write your reply" pill) plus a bottom-pinned compose bar on
      compact width; both hidden when `viewer.replyDisabled` or unauthenticated;
      tap navigates to `Routes.composer(replyToUri = anchorUri)`.
- [ ] Optimistic reply insertion: `CatbirdNavHost` passes the composer's
      created-post result back via
      `navController.previousBackStackEntry?.savedStateHandle?.set("created_reply_uri", uri)`;
      `ThreadViewModel.onReplyPosted(replyToUri, postView)` inserts a
      `ThreadItemV2(uri, depth = parentDepth + 1, post = postView)` directly
      after the parent (composer VM already knows the created record — extend
      `PostingService.createPost` result to carry `uri`+`cid`+echoed record so
      a local `AppBskyFeedDefsPostView` can be constructed with zero counts and
      the session profile as author).
- [ ] Delete-anchor navigation: when menu delete succeeds on the anchor, pop
      back stack (Task 5 wiring).
- [ ] Tests — bucketing and insertion:
```kotlin
@Test
fun `threadgate-hidden reply moves to other bucket with its subtree`() {
    val items = listOf(anchor(), reply("at://r1", depth = 1), reply("at://r1a", depth = 2), reply("at://r2", depth = 1))
    val display = buildThreadDisplay(items, ThreadViewOption.LINEAR, viewerDid = "did:plc:me",
        hiddenPostUris = emptySet(), threadgateHiddenReplies = setOf("at://r1"),
        moderationVerdicts = emptyMap(), otherItemsVisible = false,
        hasServerOtherReplies = false, serverOtherItems = emptyList())
    assertEquals(listOf("anchor", "at://r2"), display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri })
    assertTrue(display.any { it is ThreadDisplayItem.ShowOtherReplies })
}
```
      plus: muted-author bucketing exempts viewer's own reply; deleted anchor
      renders `Tombstone(DELETED)`; `onReplyPosted` inserts after parent at
      depth+1.

---

### Dependency order

```
INFRA-4 ──► Task 1 ──┐
            Task 2   │
            Task 3   ├─► Task 10 (menu) ──► Task 13 (thread parity)
            Task 4   │            ▲
            Task 5   │            │
            Task 6 ──► Task 7 ────┤
                       Task 8 ────┤
                       Task 9 ────┘
INFRA-1 ──► Task 10 (hide-for-me, muted words)
INFRA-1 ──► Task 12 ─────────────────────► Task 13
INFRA-1 ─────────────────────────────────► Task 13 (hiddenPosts set)
Task 11 (independent — anytime after INFRA-4 for quote cards)
INFRA-2 ─────────────────────────────────► Task 13
```

Suggested execution: 1, 2, 3, 4, 5, 6 (parallelizable after INFRA-4) → 7, 8, 9
→ 10 → 11, 12 (parallel) → 13.

**Total size estimate:** 2 × L + 7 × M + 4 × S ≈ 5–7 engineer-weeks including
tests, assuming INFRA-1/2/4 land as specced.

### Risks

1. **Petrel ATIdentifier serializer bug** — threadgate/postgate/profile-pin
   need `putRecord`/`getRecord`; until the Petrel core-types fix lands they run
   through the raw `AtprotoRecordClient`, widening the debt surface. Mitigate:
   fix `ATProtoTypes.kt` (`final override fun toString()`) in the Petrel repo
   first, then Tasks 6/7/8 use the typed endpoints and the raw client shrinks
   instead of growing.
2. **`getPostThreadV2` is unspecced** — the lexicon warns it will change.
   Isolate all response handling in `ThreadRepository` + `ThreadTraversal.kt`
   so a schema change is a two-file fix; keep the V1 `getPostThread` path as
   fallback.
3. **INFRA-4 contract drift** — six tasks assume the tri-state `PostShadow`
   shape above, including the `threadMuted` (Task 4) and `detachedQuoteUris`
   (Task 8) fields amended into 01 for this area. All count math lives in
   `PostShadowManager.mergeInto`; no task in this doc keeps its own counters.
   If 01-infra.md diverges, re-sync the shadow data class and
   `PostInteractionService`'s wrapper signatures before starting — this doc
   consumes them and never redefines them.
4. **ML Kit adds ~4MB + per-language models** — acceptable for arm64-only
   debug, but review APK impact before multi-ABI release; the Google Translate
   URL fallback covers unsupported languages either way.
5. **Bookmark migration** partial-failure can double-write on retry; the
   server dedupes by URI (create is idempotent per subject) — verify against
   the live appview before enabling for existing installs.
6. **Anchor pinning UX** (parents prepending without scroll jump) is the
   fiddliest Compose piece; `initialFirstVisibleItemIndex` + keyed items is
   the plan, but budget extra QA on fold/rotate and params changes.
