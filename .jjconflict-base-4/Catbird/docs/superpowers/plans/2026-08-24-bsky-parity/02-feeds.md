# 02 — Feeds, Timeline & Feed Management

Program: Bluesky parity for Catbird Android (2026-08-24)
Area owner: feeds, timeline, feed management, feed discovery, feed feedback, video feeds.
Parity target: `social-app` @ reference checkout (paths below are relative to `social-app/src`).
Android paths are relative to `android/Catbird/app/src/main/kotlin/blue/catbird` unless absolute.

---

## Part 1 — Feature Spec (what the official app does)

### F1. Home: pinned-feed pager

Source: `view/screens/Home.tsx`, `view/com/feeds/FeedPage.tsx`, `state/queries/feed.ts` (`usePinnedFeedsInfos`), `state/shell/selected-feed`, `screens/Home/NoFeedsPinned.tsx`.

Behavior:
- The Home screen renders one horizontally swipeable page per **pinned** saved feed, in the exact pinned order from server preferences (`app.bsky.actor.defs#savedFeedsPrefV2` via `app.bsky.actor.getPreferences`). A tab bar (`HomeHeader`) shows all pinned feeds; tapping a tab pages to it; tapping the already-selected tab emits "soft reset" (scroll-to-top + truncate + refetch + clear new-posts pill).
- Pinned feed infos are hydrated in one batch: feeds via `app.bsky.feed.getFeedGenerators` (single call, all pinned feedgen URIs), lists via per-URI `app.bsky.graph.getList` (`limit=1`, individual failures ignored via `allSettled`; feed batch failure fails the whole query). A pinned item of `type == "timeline"` becomes a synthetic "Following" info (no network).
- The selected feed persists across sessions (`useSelectedFeed`); on relaunch the app restores the last selected pinned feed, falling back to index 0 if it's no longer pinned.
- Adjacent pages prefetch (`isPageAdjacent` → query `enabled`); non-adjacent pages don't fetch until focused.
- Screen title is the selected feed's display name.
- Compose FAB on every feed page opens the composer (session only).

Edge cases:
- **No pinned feeds at all** → `NoFeedsPinned` full-screen state with CTA to add recommended feeds (Discover + Following) or open feeds settings.
- Logged out → single Discover page (`PROD_DEFAULT_FEED('whats-hot')`). Android note: Catbird requires login (nest gateway OAuth), so logged-out feed browsing is N/A; preserve login-first flow.
- Following feed passes `FeedParams { mergeFeedEnabled, mergeFeedSources }` from `feedViewPrefs.lab_mergeFeedEnabled` (labs feature; merge feed interleaves saved feedgens into Following, `lib/api/feed/merge.ts`).

Acceptance criteria:
- Pinned feeds render as pager pages in preference order; reorder in the editor reorders Home immediately (query keyed on pinned URI list).
- Tab re-tap scrolls to top and refreshes; swipe changes persist selection; process restart restores selection.
- Empty-pinned state renders with a working "add recommended feeds" action.

### F2. Feed types and their APIs

Source: `state/queries/post-feed.ts` (`FeedDescriptor`, `createApi`), `lib/api/feed/{following,custom,list,author,likes,posts,home,merge}.ts`.

`FeedDescriptor` variants and lexicon calls:
| Descriptor | Endpoint | Notes |
|---|---|---|
| `following` | `app.bsky.feed.getTimeline` | |
| `feedgen\|<uri>` | `app.bsky.feed.getFeed` | Sends `Accept-Language: <contentLanguages>` header; for Bluesky-owned feeds (creator DID in `BSKY_FEED_OWNER_DIDS`) also `X-Bsky-Topics: <interests tags CSV>` from preferences interests. Custom feeds may over-return: page is truncated client-side to `limit`. Cursor is dropped when a page returns empty. |
| `list\|<uri>` | `app.bsky.feed.getListFeed` | |
| `author\|<did>\|<filter>` | `app.bsky.feed.getAuthorFeed` | `filter` ∈ `posts_with_replies`, `posts_no_replies`, `posts_and_author_threads`, `posts_with_media`, `posts_with_video` |
| `likes\|<did>` | `app.bsky.feed.getActorLikes` | |
| `posts\|<uri,uri,…>` | `app.bsky.feed.getPosts` | used for pinned-post style "post list" feeds |
| `following` w/ mergeFeed | client-side merge of timeline + saved feedgens | labs flag |
| home fallback | Following, then Discover when Following exhausts | see F3 |

- Page size request is `MIN_POSTS = 30`.
- Every API exposes `peekLatest()` (fetch `limit=1`) used by new-posts polling (F6).

### F3. Following→Discover fallback ("HomeFeedAPI")

Source: `lib/api/feed/home.ts`, `view/com/posts/DiscoverFallbackHeader.tsx`, `PostFeed.tsx` (`fallbackMarker` row).

- Enabled only when Following is the **first** pinned feed. When `getTimeline` returns no cursor (feed exhausted — e.g. new user following few accounts), the API appends a synthetic `FALLBACK_MARKER_POST` (`uri == "fallback-marker-post"`) and switches to serving Discover (`whats-hot`) pages.
- The marker renders as a `DiscoverFallbackHeader` row: "We ran out of posts from your follows. Here's the latest from Discover." with a link to feeds discovery.
- `peekLatest` follows whichever sub-API is active.

Acceptance: exhausting Following shows the header row then Discover posts, pagination continues through Discover; pull-to-refresh resets to Following.

### F4. FeedTuner: slice building, dedupe, filtering

Source: `lib/api/feed-manip.ts`, `state/preferences/feed-tuners.tsx`, `state/queries/post-feed.ts` (select).

Slice construction (`FeedViewPostsSlice`):
- Each `FeedViewPost` becomes a slice of up to 3 items: `[root?, parent?, post]`. Parent is prepended when reply.parent is a hydrated `postView` with a valid `app.bsky.feed.post` record; root prepended when distinct from parent. `isIncompleteThread = parent.record.reply.parent.uri != root.uri` (renders as root + "View full thread" row + last two items).
- Orphan detection: `isOrphan` when the record claims a reply but parent/root are missing, blocked, or notFound; grandparent-blocked also marks orphan. Orphans keep `isParentNotFound/isParentBlocked` flags on the first item for "reply to a blocked/deleted post" labels.
- Slices carry `feedContext`, `reqId` (feed-generator opaque tokens echoed back in interactions), `reason` (repost/pin/feed-source), `isThreadMuted` (`post.viewer.threadMuted`).
- Repost of a reply is elevated to a standalone slice (no parent/root stacking; `reason` set).

Stateful dedupe (per FeedTuner instance, spanning pages):
- `seenKeys` drop exact repeat slices; `seenUris` per-post dedupe — contiguous seen **leading** items are spliced off, and a slice whose **last** item was seen is dropped entirely; dedupe disabled for reposted replies. `dedupThreads` drops any non-repost slice whose `rootUri` was already seen (Following/lists only).
- `dryRun` mode (used by new-posts polling) evaluates without recording state.

Tuner pipelines by feed type (`useFeedTuners`):
- `author|…|posts_with_replies` → `removeReposts`.
- `feedgen|…` → `preferredLangOnly(contentLanguages)` (skipped entirely if it would empty the page), `removeMutedThreads`. `contentLanguages` is **device-local** on Android — `SettingsRepository.observeContentLanguages()`, owned by 10-settings — matching social-app, which keeps language prefs on-device rather than in `app.bsky.actor` preferences.
- `following` and `list|…` → `removeOrphans`; `removeReposts` if `feedViewPrefs.hideReposts`; `removeReplies` if `hideReplies` **else** `followedRepliesOnly(userDid)` (show reply only if author is self/followed AND (self-thread OR parent/grandparent/root author is self/followed)); `removeQuotePosts` if `hideQuotePosts`; then `dedupThreads`, `removeMutedThreads`. Prefs are the **server-synced** `feedViewPrefs` (INFRA-1), not device-local toggles.
- Everything else → no tuners.

Moderation (select phase): every slice item runs `ModerationEngine.moderatePost` (INFRA-2, signature per 01-infra); if any item's `decision.ui(ModerationContext.CONTENT_LIST).filter` is true, the whole slice is dropped (except `ignoreFilterFor` author, whose mute causes are stripped instead — used on own profile).

Auto-pagination: after filtering, if fewer than 30 items accumulated and `hasNextPage`, keep calling `fetchNextPage` (failsafe cap of 50 attempts).

Acceptance:
- Reply slices render stacked root→parent→reply with connector lines; incomplete threads show "View full thread"; per-thread dedupe on Following keeps only the newest slice per root.
- Toggling hide replies/reposts/quotes in settings changes Following/list output without refetch and syncs to the server (INFRA-1).
- A heavily filtered feedgen page still auto-fills to ~30 visible items.

### F5. Feed list UI: rows, empty/error/end states

Source: `view/com/posts/PostFeed.tsx`, `PostFeedErrorMessage.tsx`, `FeedShutdownMsg.tsx`, `FollowingEmptyState.tsx`, `CustomFeedEmptyState.tsx`, `FollowingEndOfFeed.tsx`, `ViewFullThread.tsx`, `ShowLessFollowup.tsx`.

- Row model is a typed list (`FeedRow`): loading placeholder, empty, error, loadMoreError (tap-to-retry), feedShutdownMsg, fallbackMarker, description (trending feed), sliceItem, sliceViewFullThread, showLessFollowup, video grid rows, plus Discover interstitials (progress guide, trending topics at slice 5, trending videos at 30, suggested follows at 15, age-assurance banner, composer prompt at top of Discover/Following). Interstitial *content* and the ProgressGuide are owned by 13-shell; this area only exposes the `InterstitialSlot` insertion seam.
- Blocked/muted-author slices are skipped at render time (not just fetch time) so a block/mute applies to already-fetched pages instantly. On Android this reads `ProfileShadowManager.filteredAuthorDids: StateFlow<Set<String>>` (INFRA-4, 01 Task 8 — profile-level shadows live there, **not** on `PostShadowManager`). Author feeds are exempt (own handling).
- Error taxonomy (`KnownError` from error name/status): FeedgenDoesNotExist / FeedgenMisconfigured / FeedgenBadResponse / FeedgenOffline / FeedgenUnknown / FeedTooManyRequests (429) / FeedSignedInOnly / Block ("Posts hidden" empty state) / Unknown. Feedgen errors show explanatory copy, "View profile" of the feed owner, and — when the feed is in saved prefs — a "Remove feed" action (confirm prompt → `removeFeed` mutation).
- `KNOWN_SHUTDOWN_FEEDS` render a permanent shutdown notice row at top.
- Empty states: Following → follow-people CTA; custom feed → "This feed is empty".
- End of feed: Following renders `FollowingEndOfFeed` (find-more CTA) when `!hasNextPage`.
- Load-more failure appends a retry row below existing content (content is kept).
- Post-created event: when the composer posts and the list is scrolled to top, the Following feed and own `posts_and_author_threads` feed are invalidated so the new post appears.

### F6. New-posts polling & "Load new posts" pill

Source: `view/com/feeds/FeedPage.tsx`, `PostFeed.tsx` (`checkForNew`), `state/queries/post-feed.ts` (`pollLatest`), `view/com/util/load-latest/LoadLatestBtn`, `state/home-badge`.

- Poll every 60s while the page is focused and the pill isn't already showing; also poll on page focus if >30s since last fetch, and on app foreground. `pollLatest` fetches 1 newest item and dry-run-tunes it — only counts as "new" if it would survive tuning.
- Discover is special-cased: always considered to have fresh content (`onHasNew(true)` immediately).
- If the feed is currently empty, new content triggers a silent `refetch` instead of the pill.
- Pill ("Load new posts", with indicator dot when `hasNew`) shows when scrolled down OR hasNew; pressing scrolls to top, truncates cached pages to 1 and invalidates, clears hasNew. Pull-to-refresh does the same truncate+invalidate and clears hasNew.
- Home tab bar badge reflects `hasNew` of the focused page.
- Network errors during polling are swallowed (logged only when non-network).

### F7. Feed feedback (`app.bsky.feed.sendInteractions`) + show more/less

Source: `state/feed-feedback.tsx`, `view/com/posts/PostFeed.tsx` (`getItemsForFeedback`, `onItemSeen`), `ShowLessFollowup.tsx`, PostControls menu (post-controls area).

- Enabled when: session exists AND the feed is a feedgen with resolved `view.did` (proxy target) AND (`acceptsInteractions == true` OR the feed is a Bluesky-owned feedback feed — Discover `whats-hot`, `thevids`).
- Events (`app.bsky.feed.defs#interaction` `event` tokens): `interactionSeen` (item scrolled into view, deduped per fetched item identity), `clickthroughItem|clickthroughAuthor|clickthroughReposter|clickthroughEmbed`, `interactionLike|interactionRepost|interactionReply|interactionQuote|interactionShare`, `requestMore` ("Show more like this"), `requestLess` ("Show less like this").
- Third-party feeds (acceptsInteractions but not Bluesky-owned) receive only the allowed subset: `requestLess`, `requestMore`, `interactionLike/Quote/Reply/Repost`, `interactionSeen`. Clickthroughs/share go to Bluesky feeds only.
- Each interaction carries `item` (post URI), `event`, `feedContext`, `reqId`. Queue is a string-keyed set (dedupe `item|event|feedContext|reqId`), flushed on a 10s trailing throttle and immediately on app-background. Send: POST `app.bsky.feed.sendInteractions` `{interactions, feed}` **proxied to the feed generator** via `atproto-proxy: <generatorDid>#bsky_fg` header; upstream errors ignored.
- "Show less" replaces the post row with a `ShowLessFollowup` confirmation row (animated), tracked per-URI in view state.

### F8. Saved-feeds management (pin/save/reorder editor)

Source: `screens/SavedFeeds.tsx`, `state/queries/preferences/index.ts` (`useOverwriteSavedFeedsMutation`, `useAddSavedFeedsMutation`, `useRemoveFeedMutation`, `useUpdateSavedFeedsMutation`), `lib/constants.ts` (`RECOMMENDED_SAVED_FEEDS`, `TIMELINE_SAVED_FEED`).

- Editor screen with two sections: **Pinned Feeds** (drag-to-reorder; screen-reader mode swaps drag for move up/down buttons) and **Saved Feeds** (unpinned). Rows show feed/list card (avatar, name) or a hardcoded "Following" row for `type == "timeline"`.
- Actions: unpin (moves to saved), pin (moves to pinned), remove (trash, unpinned only in UI), reorder within pinned. All edits are **local state** until "Save changes" commits the full list via `putPreferences` overwrite of `savedFeedsPrefV2` (items carry stable `id` TIDs; new items get fresh TIDs). Button disabled when no changes/pending; success toast "Feeds updated!" then navigate back; failure toast + state kept.
- Empty states: no saved feeds of any type → prompt to add recommended defaults (Discover pinned + Following pinned); saved feeds exist but no `timeline` item → "add Following feed" prompt.
- Footer: explanation + link to feed-generator guide.

Lexicon: `app.bsky.actor.getPreferences` / `app.bsky.actor.putPreferences` with `app.bsky.actor.defs#savedFeedsPrefV2`.

**Android ownership split:** the saved-feeds **write path** — the `SavedFeed` / `SavedFeedType` domain types, the plural mutators (`addSavedFeeds` / `updateSavedFeeds` / `removeSavedFeeds` / `overwriteSavedFeeds`), the pinned-first read flow `FeedRepository.observeSavedFeeds(): Flow<List<SavedFeed>>`, and `util/Tid.kt` (`Tid.next()`) — is owned by **01-infra Task 12** (built on INFRA-1 Task 2). This area owns only the **editor screen**, the **browse screen**, and **Home pager integration**, consuming those exact APIs; it defines no saved-feed repository, no saved-feed pref type, and no TID generator of its own.

### F9. Feeds screen (browse: My Feeds + Discover + search)

Source: `view/screens/Feeds.tsx`, `state/queries/feed.ts` (`useSavedFeeds`, `useGetPopularFeedsQuery`, `usePopularFeedsSearch`).

- "My Feeds" section lists all saved feeds (pinned first per preference order) with hydrated cards; edit button opens the SavedFeeds editor; placeholder rows sized by saved count while hydrating.
- "Discover new feeds" section: `app.bsky.unspecced.getPopularFeedGenerators` infinite scroll (limit 10), filtering out already-saved feeds and moderation-filtered generators (`ModerationEngine.moderateFeedGenerator(...)` — INFRA-2, signature per 01-infra), auto-fetching more pages (≤6) until a full page of visible results.
- Search box (debounced ~500ms, active at query length > 1) hits the same endpoint with `query=`, limit 15, paginated; results moderation-blur-filtered; "No results found for {query}" empty state.
- Feed cards show avatar, name, creator handle, like count, description; tapping opens the feed screen; a +/pin affordance saves directly from the card.

### F10. Feed info screen (feed profile)

Source: `screens/CustomFeed/index.tsx`, `screens/CustomFeed/components/CustomFeedHeader.tsx`, `CustomFeedLikedBy.tsx`, `state/queries/feed.ts` (`useFeedSourceInfoQuery`), `state/queries/like.ts`.

- Route `/profile/{name}/feed/{rkey}`; handle resolved to DID (`useResolveUriQuery`); unresolved/errored → error screen with retry; skeleton header + placeholder while loading.
- Header: avatar, display name, "By @creator" link, like count (links to liked-by list), actions:
  - **Like/unlike the feed generator** — `com.atproto.repo.createRecord` of `app.bsky.feed.like` with subject = generator `{uri, cid}` / `deleteRecord`; optimistic count.
  - **Pin/unpin** (adds to saved+pinned if not saved), **Save/remove**, with pending-state disabling and toasts (see F8 mutations).
  - **Share** feed URL (`https://bsky.app/profile/…/feed/…`), **Report feed** (report dialog, INFRA-2 labeler plumbing), **info dialog** (full description + acceptsInteractions notice).
- Body: the feed's `PostFeed` with polling + pill + FAB (same as F5/F6). Trending feed (creator `did:plc:qrz3lhbyuxbeilrc6nekdqf3` / `@trending.bsky.app`) special-case: description rendered as a top row, distinct header.
- Video-mode feeds (`contentMode == app.bsky.feed.defs#contentModeVideo` or in `VIDEO_FEED_URIS`) render as video grid (F11).

### F11. Video feeds

Source: `screens/VideoFeed/index.tsx` (+`components/`), `components/feeds/PostFeedVideoGridRow.tsx`, `PostFeed.tsx` (`isVideoFeed` branch).

- **Grid mode** (native): a feedgen with video contentMode renders its posts as a 2-column (3 on wide) thumbnail grid of video posts (only slices whose feed post has an `app.bsky.embed.video#view`), skipping blocked/muted authors. Tapping opens the immersive feed at that item.
- **Immersive VideoFeed screen** (`VideoFeed` route): full-screen vertical pager over the same `postFeed` query (source context: feedgen uri or author+filter `posts_with_video`), 3 recycled video players (current/prev/next), autoplay+loop, scrubber, like/follow controls, moderation `Hider` overlay for blur labels, reply prompt, feed-feedback provider active, keep-awake, black theme + light status bar.
- Non-video posts and blocked/muted authors are filtered; pagination continues the underlying feed query.

### F12. Feed caching & startup

Android-specific baseline (no direct social-app analogue; social-app uses persisted react-query cache): Room `cached_posts` + `feed_cursors` provide cold-start SWR display. Parity requirement derived from social-app behavior: pull-to-refresh **replaces** page 1 (truncate+invalidate semantics), pagination appends, and cache must cover every feed kind the UI can render (timeline, feedgen, list, author, likes) scoped per account DID (INFRA-3).

---

## Part 2 — Gap Table

Android references are current files verified in code.

| # | Feature | Android status | Android reference / notes |
|---|---|---|---|
| F1 | Pinned-feed pager on Home | **Absent** — drawer-based single-feed switcher; no pager, no order-preserving pinned hydration, no selected-feed persistence, no NoFeedsPinned state | `feature/home/FeedScreen.kt` (ModalNavigationDrawer), `feature/home/FeedPickerSheet.kt` (read-only), `feature/home/FeedViewModel.kt` |
| F1 | Batch pinned hydration (getFeedGenerators + getList) | **Partial** — done inside `getSavedFeeds()` but strips `timeline` item, ignores pinned order semantics, re-fetched ad hoc | `data/repository/FeedRepository.kt:441-507` |
| F2 | following / feedgen / list / author feeds | **Present** — typed client, Room-cached | `FeedRepository.kt` (`getTimeline`, `getCustomFeed` w/ list detection, `getAuthorFeed`) |
| F2 | Author feed `filter` param (incl. `posts_with_video`) | **Absent** — `getAuthorFeed` takes no filter | `FeedRepository.kt:319` |
| F2 | Likes feed via `getActorLikes` | **Partial** — exists in `ProfileRepository`, uncached, raw parse | `data/repository/ProfileRepository.kt` |
| F2 | `posts|uris` feed (`getPosts`) | **Absent** | — |
| F2 | Accept-Language on getFeed, X-Bsky-Topics for bsky feeds | **Absent** | sources: `SettingsRepository.contentLanguages` (device-local, 10-settings) and `preferences.map { it.interests }` (INFRA-1) |
| F2 | Merge feed (labs) | **Absent** | deferred (see risks) |
| F3 | Following→Discover fallback + header row | **Absent** | — |
| F4 | Slice building (root/parent/reply, incomplete thread) | **Partial** — `sliceKind`/`ThreadContextPost` mapping exists; no orphan flags, no "View full thread" row, context posts are text-only lightweight copies | `FeedRepository.kt:653-741`, `domain/model/FeedModels.kt` |
| F4 | Stateful cross-page dedupe (seenUris/rootUris/dryRun) | **Absent** — only single-page `dedupeThreadSlices` | `FeedRepository.kt:754`, `FeedViewModel.kt:97` |
| F4 | Tuner pipelines (followedRepliesOnly, removeMutedThreads, preferredLangOnly, per-feed-type selection) | **Partial** — client-side hideReplies/Reposts/Quotes only, device-local `SettingsRepository` (not server `feedViewPrefs`), applied to every feed type incl. feedgens | `FeedViewModel.kt:342` (`applyFilter`), `data/settings/SettingsRepository` |
| F4 | Moderation filter of slices | **Absent** (INFRA-2 dependency) | labels mapped to raw strings only: `FeedModels.kt` `labels: List<String>` |
| F4 | Auto-pagination to fill 30 post-filter items | **Absent** | `FeedViewModel.loadMore` is scroll-driven only |
| F5 | Typed row model w/ interstitial slots | **Absent** — plain `List<FeedPost>` into LazyColumn | `feature/home/FeedScreen.kt:270`. Slot seam only; interstitial content is 13-shell's |
| F5 | Feed error taxonomy + remove-feed CTA | **Absent** — single error string | `FeedUiState.error`, `FeedState.Error` |
| F5 | Shutdown-feed notice, FollowingEndOfFeed, per-feed empty states | **Absent** | — |
| F5 | Load-more retry row | **Absent** — load-more failures silently swallowed | `FeedViewModel.loadMore` error branch |
| F5 | Post-created feed invalidation | **Absent** | — |
| F5 | Block/mute instantly hides fetched rows | **Absent** (INFRA-4 — `ProfileShadowManager.filteredAuthorDids`, 01 Task 8) | mute/block calls exist but don't touch the list: `FeedViewModel.muteAuthor` |
| F6 | New-posts polling + pill + tab badge | **Absent** | — |
| F6 | Pull-to-refresh | **Present** | `FeedScreen.kt` `PullToRefreshBox`, `FeedViewModel.refresh` |
| F7 | sendInteractions + seen tracking + show more/less | **Absent** — endpoint exists in petrel-kotlin (`AppBskyFeedSendInteractions.kt`), unused; no proxy-header path used anywhere | — |
| F8 | Saved-feeds editor screen (pin/unpin/save/remove/reorder UI) | **Absent** — picker is read-only | `FeedPickerSheet.kt`. Write path + types + `Tid` come from 01 Task 12; only the screen is planned here |
| F9 | Feeds screen: My Feeds + popular + search | **Partial** — popular list with pagination exists; no My Feeds section, no search, no already-saved/moderation filtering | `feature/feeds/FeedDiscoveryScreen.kt`, `FeedDiscoveryViewModel.kt` |
| F10 | Feed info screen (like/pin/save/share/report/info) | **Partial** — `FeedDetailScreen` shows generator metadata + posts; no like, pin/save, share, report, liked-by | `feature/feeds/FeedDetailScreen.kt`, `FeedDetailViewModel.kt` |
| F11 | Video grid + immersive video feed | **Absent** — video embeds render inline only | `FeedRepository.kt` maps `FeedEmbed.Video`; no grid/immersive UI |
| F12 | Room cache for list/likes/search feeds | **Partial** — timeline/custom/author cached; likes & list-via-profile & search results uncached | `AppDatabase.kt` v1 with `fallbackToDestructiveMigration()` |
| F12 | Real Room migrations | **Absent** — destructive fallback at version 1 | `data/local/db/AppDatabase.kt:46` |
| — | MLS chat, nest gateway OAuth (Catbird-specific) | **Preserve** — no task below may touch `mls/`, `data/auth` gateway flow, or `MLSDatabase` | constraint |

---

## Part 3 — Implementation Plan

**Goal:** Bring Catbird Android's feed system to functional parity with the official Bluesky app: pinned-feed Home pager, full feed-type coverage, a real FeedTuner, new-posts detection, feed feedback, saved-feeds management, feed info actions, and video feeds — while preserving Room SWR caching, MLS chat, and nest-gateway auth.

**Architecture:** A `FeedSource` abstraction (Kotlin port of social-app's `FeedAPI` classes) feeds a shared `FeedPager` engine that owns cursoring, Room SWR caching, `FeedTuner` slice-building/dedupe, moderation filtering (INFRA-2), and auto-fill; feature ViewModels (`HomeViewModel` + per-page `FeedPageViewModel`, `FeedDetailViewModel`) consume it as `StateFlow<FeedPageState>`. Saved-feeds state lives entirely in INFRA-1's `PreferencesRepository`: **01-infra Task 12** owns the `SavedFeed`/`SavedFeedType` types, the plural mutators, `FeedRepository.observeSavedFeeds()`, and `util/Tid.kt`; this area adds only a read-only `SavedFeedsHydrator` that turns those entries into displayable `FeedSourceInfo` cards (batch `getFeedGenerators` + per-URI `getList`). Feed feedback is a standalone Hilt singleton flushing to `sendInteractions`.

**Tech Stack:** Kotlin 2.x, Jetpack Compose M3 (+ `material3-adaptive`, `HorizontalPager`), Hilt, Room (+ migration testing), petrel-kotlin typed client, kotlinx.serialization, Timber, WorkManager not required (in-process polling), Media3 ExoPlayer (video feed), JUnit4 + MockK + Robolectric + Compose UI Test.

**Spec:** Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/02-feeds.md`).

**Global Constraints:** Kotlin 2.x 4-space indent (`kotlin.code.style=official`); Compose M3 + adaptive; Hilt DI; Room for persistence; petrel-kotlin typed client (no new raw `performRequest` JSON parsing except the documented `atproto-proxy` case in Task 7); Timber logging; minSdk 26; Conventional Commits sealed via jj (`feat(feed): …`); never remove MLS chat or nest-gateway OAuth code paths; don't hand-edit `:petrel-kotlin` generated sources.

Shared infra referenced, not planned here (all defined in `01-infra.md` — use its exact names/signatures, never invent accessors):

- **INFRA-1** `PreferencesRepository` — `val preferences: StateFlow<BskyPreferences>` (non-null, seeded with `PreferencesMapper.LOGGED_OUT_DEFAULTS`) plus explicit mutators. Per-field reads are **derived**: `preferences.map { it.feedViewPrefs }`, `preferences.map { it.savedFeeds }`, `preferences.map { it.interests }`. There are no `feedViewPrefs()` / `interests()` / `savedFeeds()` accessor methods.
- **INFRA-1 / 01 Task 12** — saved-feeds write path: `SavedFeed(id, type: SavedFeedType, value, pinned)`, `SavedFeedType { FEED, LIST, TIMELINE, UNKNOWN }`, `PreferencesRepository.{addSavedFeeds, updateSavedFeeds, removeSavedFeeds, overwriteSavedFeeds}(…): Result<Unit>` (all list-based), `FeedRepository.observeSavedFeeds(): Flow<List<SavedFeed>>`, and `util/Tid.kt` (`Tid.next()`).
- **INFRA-2** `ModerationEngine` — `moderatePost(subject: ModerationSubjectPost): ModerationDecision`, plus the thin wrappers `moderateFeedGenerator(...)` / `moderateUserList(...)` (signatures per 01-infra). Decisions are read as `decision.ui(ModerationContext.CONTENT_LIST).filter/.blur/.alert/.inform`; the UI type is `ModerationUi`. Moderation composables (`ContentHider`, `ScreenHider`, `ModerationDetailsSheet`) live at `ui/moderation/` and are created by 01 Task 6.
- **INFRA-3** — multi-account per-DID DB scoping (`AccountManager`, per-DID cache scoping).
- **INFRA-4** — `PostShadowManager` (post-level shadows, `mergeInto(post: FeedPost): FeedPost?` + `revision: StateFlow<Long>`) and `ProfileShadowManager` (**all** profile-level shadows, incl. `filteredAuthorDids: StateFlow<Set<String>>`).

Device-local (not server-synced) settings this area consumes but does not own: `SettingsRepository.contentLanguages: Set<String>` / `observeContentLanguages(): Flow<Set<String>>` and `autoplayDisabled` — storage and settings UI are owned by **10-settings**.

Discover **interstitial content** (progress guide, trending topics/videos, suggested follows, age-assurance banner, composer prompt) and the ProgressGuide persistence are owned by **13-shell**. This area owns only the `FeedRow.InterstitialSlot` insertion seam and its index policy.

---

### Task 1: FeedDescriptor + FeedTuner core

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/domain/feed/FeedDescriptor.kt`
- Create: `app/src/main/kotlin/blue/catbird/domain/feed/FeedSlice.kt`
- Create: `app/src/main/kotlin/blue/catbird/domain/feed/FeedTuner.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/FeedModels.kt` (extend `FeedPost` with `feedContext: String?`, `reqId: String?`, `threadMuted: Boolean`, `isOrphan: Boolean`, `isParentBlocked: Boolean`, `isParentNotFound: Boolean`; keep existing fields)
- Test: `app/src/test/kotlin/blue/catbird/domain/feed/FeedTunerTest.kt`

**Interfaces:**
- Consumes: `FeedPost`, `ThreadContextPost`, `FeedReason`, `FeedReplyRef` (existing domain models).
- Produces:
```kotlin
sealed interface FeedDescriptor {
    data object Following : FeedDescriptor
    data class Feedgen(val uri: String) : FeedDescriptor
    data class ListFeed(val uri: String) : FeedDescriptor
    data class Author(val did: String, val filter: AuthorFilter) : FeedDescriptor
    data class Likes(val did: String) : FeedDescriptor
    data class PostList(val uris: List<String>) : FeedDescriptor
    /** Room cache key + poll identity. Stable across process restarts. */
    val key: String
}
enum class AuthorFilter(val wire: String) {
    POSTS_WITH_REPLIES("posts_with_replies"),
    POSTS_NO_REPLIES("posts_no_replies"),
    POSTS_AND_AUTHOR_THREADS("posts_and_author_threads"),
    POSTS_WITH_MEDIA("posts_with_media"),
    POSTS_WITH_VIDEO("posts_with_video"),
}
data class FeedSlice(
    val key: String,                 // "slice-<uri>-<indexedAt>"
    val items: List<FeedPost>,       // 1..3: [root?, parent?, post]
    val rootUri: String,
    val isIncompleteThread: Boolean,
    val isFallbackMarker: Boolean,
    val reason: FeedReason?,
    val feedContext: String?,
    val reqId: String?,
)
typealias FeedTunerFn = (FeedTuner, List<FeedSlice>, Boolean) -> List<FeedSlice>
class FeedTuner(private val tunerFns: List<FeedTunerFn>) {
    fun tune(page: List<FeedPost>, dryRun: Boolean = false): List<FeedSlice>
    companion object {
        val removeReposts: FeedTunerFn
        val removeReplies: FeedTunerFn
        val removeQuotePosts: FeedTunerFn
        val removeOrphans: FeedTunerFn
        val removeMutedThreads: FeedTunerFn
        val dedupThreads: FeedTunerFn
        fun followedRepliesOnly(userDid: String): FeedTunerFn
        fun preferredLangOnly(langs: List<String>): FeedTunerFn
    }
}
```

**Depends on:** nothing (pure Kotlin).
**Size:** M

Steps:
- [ ] Add `FeedDescriptor` with `key` values matching existing Room keys where possible (`Following.key == "timeline"`, `Feedgen.key == "custom_<uri>"`, `Author.key == "author_<did>_<filter.wire>"`, `ListFeed.key == "list_<uri>"`, `Likes.key == "likes_<did>"`) so existing caches survive.
- [ ] Port slice construction from `feed-manip.ts` `FeedViewPostsSlice`: build from the existing `FeedPost.sliceKind`/`parentPost`/`rootPost` fields, extended per Part 1 F4 (orphan flags, incomplete-thread from `parentReplyParentUri`, repost-of-reply elevation). Fallback marker: `uri == "fallback-marker-post"`.
- [ ] Implement stateful dedupe exactly as spec F4: instance fields `seenKeys: MutableSet<String>`, `seenUris: MutableSet<String>`, `seenRootUris: MutableSet<String>`; leading-seen splice; last-seen drop; `dryRun` records nothing; dedupe disabled for reposted replies.
- [ ] Implement the 8 tuner functions. `followedRepliesOnly` port:
```kotlin
fun followedRepliesOnly(userDid: String): FeedTunerFn = { _, slices, _ ->
    slices.filterNot { s ->
        s.isReply && !s.isRepost && !shouldShowReplyInFollowing(s.authors(), userDid)
    }
}
// shouldShowReplyInFollowing: author must be self-or-followed; self-thread always shows;
// otherwise at least one of parent/grandparent/root author (≠ author) is self-or-followed.
```
  Requires `FeedAuthor.isFollowed: Boolean` — add `following: Boolean` to `FeedAuthor` mapped from `viewer.following != null` in `FeedRepository.toDomainModel()`.
- [ ] `preferredLangOnly`: uses `FeedPost.langs: List<String>` (add to `FeedPost`, mapped from record `langs` array); returns original slices when filter would empty the page.
- [ ] Tests (representative body):
```kotlin
@Test
fun `dedupThreads keeps only first slice per root`() {
    val tuner = FeedTuner(listOf(FeedTuner.dedupThreads))
    val a = replySlice(rootUri = "at://r/1", postUri = "at://p/1")
    val b = replySlice(rootUri = "at://r/1", postUri = "at://p/2")
    val out1 = tuner.tune(listOf(a.feedPost))
    val out2 = tuner.tune(listOf(b.feedPost))   // second page, same tuner
    assertEquals(1, out1.size)
    assertTrue(out2.isEmpty())
}
@Test
fun `dryRun does not record seen state`() {
    val tuner = FeedTuner(emptyList())
    val post = singlePost("at://p/1")
    assertEquals(1, tuner.tune(listOf(post), dryRun = true).size)
    assertEquals(1, tuner.tune(listOf(post)).size) // still shows for real run
}
```
  Also cover: leading-seen splice, last-seen drop, followedRepliesOnly matrix (self-thread, followed parent, stranger), preferredLangOnly empty-page fallback, orphan removal, muted-thread removal.

### Task 2: FeedSource layer + repository migration

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/feed/FeedSource.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/feed/FeedSources.kt` (Following/Custom/List/Author/Likes/PostList/HomeFallback implementations)
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt` (route likes feed through `FeedRepository.getFeed(Likes(did))`; delete its raw likes parsing when moved)
- Test: `app/src/test/kotlin/blue/catbird/data/feed/FeedSourcesTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` typed calls: `app.bsky.feed.getTimeline`, `getFeed`, `getListFeed`, `getAuthorFeed`, `getActorLikes`, `getPosts`; Task 1 types; INFRA-1 `PreferencesRepository.preferences: StateFlow<BskyPreferences>` — interests derived as `preferences.map { it.interests }` (no `interests()` accessor exists); device-local `SettingsRepository.observeContentLanguages(): Flow<Set<String>>` for the `Accept-Language` header (content languages are device-local, owned by 10-settings — they are **not** in `BskyPreferences`).
- Produces:
```kotlin
data class FeedFetchResult(val posts: List<FeedPost>, val cursor: String?)
interface FeedSource {
    val descriptor: FeedDescriptor
    suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult
    suspend fun peekLatest(): FeedPost?
}
class FeedSourceFactory @Inject constructor(
    private val client: ATProtoClient,
    private val preferencesRepository: PreferencesRepository,   // interests: preferences.map { it.interests }
    private val settingsRepository: SettingsRepository,         // observeContentLanguages() (device-local, 10-settings)
) { fun create(descriptor: FeedDescriptor, followingFallbackToDiscover: Boolean): FeedSource }
// FeedRepository additions:
fun getFeed(descriptor: FeedDescriptor, cursor: String? = null, limit: Int = 30): Flow<FeedState>
suspend fun peekLatest(descriptor: FeedDescriptor): FeedPost?
```

**Depends on:** Task 1; INFRA-1 (`preferences` StateFlow for interests) and 10-settings (`observeContentLanguages`) — both reads may stub with `emptyList()` / `emptySet()` until those land.
**Size:** L

Steps:
- [ ] Implement one `FeedSource` per descriptor using **typed** petrel-kotlin calls (`AppBskyFeedGetTimelineParameters`, `AppBskyFeedGetFeedParameters`, `AppBskyFeedGetListFeedParameters`, `AppBskyFeedGetAuthorFeedParameters(filter = descriptor.filter.wire)`, `AppBskyFeedGetActorLikesParameters`, `AppBskyFeedGetPostsParameters`). `CustomFeedSource` truncates over-long pages to `limit` and drops the cursor on empty pages (spec F2).
- [ ] `CustomFeedSource` header injection: the generated `getFeed` wrapper takes no headers, so add a small typed extension in `data/feed/FeedXrpc.kt` that serializes `AppBskyFeedGetFeedParameters` and calls `client.networkService.performRequest` with `Accept-Language` (CSV of `settingsRepository.observeContentLanguages().first()`) and, when creator DID ∈ `BSKY_FEED_OWNER_DIDS` (constants object ported from `lib/constants.ts`), `X-Bsky-Topics` (CSV of `preferencesRepository.preferences.value.interests`). Deserialize into the generated `AppBskyFeedGetFeedOutput` — typed models, custom transport only. Document why (generated fn lacks a headers param).
- [ ] `HomeFallbackFeedSource` (spec F3): wraps Following + Discover (`at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/whats-hot`); when timeline returns null cursor, append synthetic fallback-marker `FeedPost(uri = "fallback-marker-post", …)` and switch. Reset internal mode when `cursor == null`.
- [ ] Replace `FeedRepositoryImpl.getTimeline/getCustomFeed/getAuthorFeed` bodies with a single generic `getFeed(descriptor)` that keeps the current SWR flow shape (cached emit → network → Room upsert → fresh emit → error fallback), delegating fetches to `FeedSourceFactory`. Keep the old three functions as thin delegating overloads so existing callers (`SearchRepository`, `ListDetailViewModel`, `ProfileViewModel`) compile unchanged; migrate them in follow-ups within this task.
- [ ] Move `ProfileRepository`'s likes-feed raw parsing onto `getFeed(FeedDescriptor.Likes(did))` — this removes one raw-JsonElement call site (per program rule on typed-client migration).
- [ ] Tests with MockK-stubbed `ATProtoClient` (representative body):
```kotlin
@Test
fun `home fallback appends marker and switches to discover`() = runTest {
    coEvery { client.app.bsky.feed.getTimeline(any()) } returns
        successResponse(feed = listOf(fvp("at://p/1")), cursor = null)
    coEvery { client.app.bsky.feed.getFeed(any()) } returns
        successResponse(feed = listOf(fvp("at://d/1")), cursor = "c2")
    val src = HomeFallbackFeedSource(client, interests = emptyList())
    val page = src.fetch(cursor = null, limit = 30)
    assertEquals(listOf("at://p/1", "fallback-marker-post", "at://d/1"), page.posts.map { it.uri })
    assertEquals("c2", page.cursor)
}
```
  Also cover: author filter wire values reach the request, custom-feed page truncation + empty-page cursor drop, likes source mapping.

### Task 3: Room v2 — real migrations + full feed-kind caching

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/local/db/AppDatabase.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/local/entities/CachedPostEntity.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/local/db/migration/AppDatabaseMigrations.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/local/dao/CachedPostDao.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/data/local/db/AppDatabaseMigrationTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/local/dao/CachedPostDaoV2Test.kt` (Robolectric in-memory)

**Interfaces:**
- Produces: `AppDatabase` version 2; `MIGRATION_1_2: Migration`; `CachedPostEntity` gains `feedContext: String?`, `reqId: String?`, `threadMuted: Boolean = false`, `langsJson: String?`, `followingAuthor: Boolean = false` (columns nullable/defaulted so migration is pure `ALTER TABLE ADD COLUMN`).
- Consumes: nothing new.

**Depends on:** Task 1 (field list).
**Size:** S

Steps:
- [ ] Bump `@Database(version = 2)`, set `exportSchema = true` (add `room.schemaLocation` KSP arg in `app/build.gradle.kts`), write `MIGRATION_1_2` with the five `ALTER TABLE cached_posts ADD COLUMN …` statements, register via `.addMigrations(MIGRATION_1_2)` and **delete** `fallbackToDestructiveMigration()`.
- [ ] Extend `toEntity()`/`toDomainModel()` mappers in `data/local/entities/CachedPostEntity.kt` for the new fields.
- [ ] Ensure `getFeed` (Task 2) caches **all** descriptor kinds using `descriptor.key`; add `deleteFeedsExcept(ownerDid: String, keepKeys: List<String>)` pruning helper called on app start to cap cache growth (keep pinned feeds + last 5 visited keys).
- [ ] Migration test with `MigrationTestHelper`:
```kotlin
@Test
fun migrate1To2_preservesRows() {
    helper.createDatabase(DB, 1).apply {
        execSQL("INSERT INTO cached_posts (postUri, ownerDid, feedKey, position, …) VALUES ('at://p/1','did:x','timeline',0,…)")
        close()
    }
    val db = helper.runMigrationsAndValidate(DB, 2, true, AppDatabaseMigrations.MIGRATION_1_2)
    db.query("SELECT feedContext FROM cached_posts WHERE postUri='at://p/1'").use {
        assertTrue(it.moveToFirst()); assertTrue(it.isNull(0))
    }
}
```
- [ ] INFRA-3 note: `ownerDid` scoping already exists on both tables; verify `deleteAllForOwner` is invoked from the (INFRA-3) account-removal path — add a TODO-linked call site comment only, no auth changes here.

### Task 4: FeedPager engine (tune + moderation + auto-fill + row model)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/feed/FeedPager.kt`
- Create: `app/src/main/kotlin/blue/catbird/domain/feed/FeedRow.kt`
- Create: `app/src/main/kotlin/blue/catbird/domain/feed/FeedTuners.kt` (per-descriptor pipeline selection)
- Test: `app/src/test/kotlin/blue/catbird/data/feed/FeedPagerTest.kt`

**Interfaces:**
- Consumes: `FeedRepository.getFeed/peekLatest` (Task 2), `FeedTuner` (Task 1);
  - INFRA-1 `PreferencesRepository.preferences: StateFlow<BskyPreferences>` — feed-view prefs derived as `preferences.map { it.feedViewPrefs }.distinctUntilChanged()` (there is no `feedViewPrefs()` accessor);
  - device-local `SettingsRepository.observeContentLanguages(): Flow<Set<String>>` (10-settings) for `preferredLangOnly`;
  - INFRA-2 `ModerationEngine.moderatePost(subject: ModerationSubjectPost): ModerationDecision` (signature per 01-infra), read as `decision.ui(ModerationContext.CONTENT_LIST).filter`;
  - INFRA-4 `PostShadowManager.mergeInto(post: FeedPost): FeedPost?` + `revision: StateFlow<Long>` (post-level: like/repost/bookmark/delete), and `ProfileShadowManager.filteredAuthorDids: StateFlow<Set<String>>` (01 Task 8 — profile-level author filtering; `PostShadowManager` has no profile methods).
- Produces:
```kotlin
sealed interface FeedRow {
    val key: String
    data class Slice(val slice: FeedSlice, val indexInSlice: Int, val showReplyTo: Boolean, override val key: String) : FeedRow
    data class ViewFullThread(val uri: String, override val key: String) : FeedRow
    data class FallbackMarker(override val key: String) : FeedRow
    data class ShowLessFollowup(override val key: String) : FeedRow
    data class LoadMoreError(override val key: String) : FeedRow
    data class ShutdownNotice(val feedUri: String, override val key: String) : FeedRow
    /** Seam only. This area emits the empty slot at the F5 slice indices; 13-shell renders the content. */
    data class InterstitialSlot(val sliceIndex: Int, val kind: InterstitialKind, override val key: String) : FeedRow
}
/** Slot identities this area reserves; 13-shell owns every renderer + the ProgressGuide state behind them. */
enum class InterstitialKind { PROGRESS_GUIDE, COMPOSER_PROMPT, TRENDING_TOPICS, SUGGESTED_FOLLOWS, TRENDING_VIDEOS, AGE_ASSURANCE }
data class FeedPageState(
    val rows: List<FeedRow>,
    val isLoading: Boolean, val isRefreshing: Boolean, val isLoadingMore: Boolean,
    val error: FeedError?, val loadMoreError: Boolean,
    val hasMore: Boolean, val isEmpty: Boolean, val endOfFeed: Boolean,
)
class FeedPager(
    scope: CoroutineScope, descriptor: FeedDescriptor, deps: FeedPagerDeps,
) {
    val state: StateFlow<FeedPageState>
    fun refresh(truncate: Boolean = true)
    fun loadMore()
    fun retryLoadMore()
    fun showLess(postUri: String)
    suspend fun hasNewPosts(): Boolean          // peekLatest + dryRun tune
}
```

**Depends on:** Tasks 1, 2; INFRA-1, INFRA-2, INFRA-4 (each behind an interface; provide no-op fakes so this task merges before infra completes).
**Size:** L

Steps:
- [ ] Pipeline per refresh generation: fetch page → append raw posts → run one `FeedTuner` instance per generation (recreated on refresh, mirroring react-query select) over the concatenated raw pages → moderation-filter slices (drop slice when any item's `moderationEngine.moderatePost(item.toModerationSubject()).ui(ModerationContext.CONTENT_LIST).filter` is true) → drop slices whose author DID is in `profileShadowManager.filteredAuthorDids.value` (author feeds exempt) → apply `postShadowManager.mergeInto(...)` per item (dropping tombstoned posts) → build `FeedRow` list (incomplete-thread expansion per spec F4/F5, `showReplyTo` on first item when parent author differs).
- [ ] Auto-fill: after each tune, if visible item count < 30 and `hasMore`, call `loadMore()` (attempt counter capped at 50, reset on success past threshold) — port of `post-feed.ts` effect.
- [ ] `refresh(truncate = true)` = drop pages to zero, refetch page 1 (Room `replaceFeed` already handles persistence via Task 2 flow); surface `isRefreshing` for PTR.
- [ ] `showLess(uri)` swaps that row for `FeedRow.ShowLessFollowup` (state set of URIs) — the sendInteractions side happens in Task 7.
- [ ] `hasNewPosts()`: `peekLatest` → non-null && `tuner.tune(listOf(it), dryRun = true).isNotEmpty()`.
- [ ] `FeedTuners.forDescriptor(descriptor: FeedDescriptor, feedViewPrefs: FeedViewPrefs, userDid: String, contentLanguages: Set<String>): List<FeedTunerFn>` implements the F4 pipeline table. The row flow recombines on every input without refetching:
```kotlin
private val rowInputs = combine(
    rawPages,                                                        // Task 2 fetch results
    preferencesRepository.preferences.map { it.feedViewPrefs }.distinctUntilChanged(),
    settingsRepository.observeContentLanguages().distinctUntilChanged(),
    postShadowManager.revision,
    profileShadowManager.filteredAuthorDids,
) { pages, feedViewPrefs, langs, _, hiddenDids -> RowInputs(pages, feedViewPrefs, langs, hiddenDids) }
```
  This **replaces** `FeedViewModel.applyFilter` and the device-local `SettingsRepository.feedHide*` read path. Note: the one-shot migration of legacy `feedHide*` values into server prefs is owned by **01 Task 2** — do not migrate values here, only stop reading them.
- [ ] `InterstitialSlot` emission: on `Following` and the Discover feedgen only, emit empty slots at the F5 indices (composer prompt at 0, `PROGRESS_GUIDE` above it on Discover, `TRENDING_TOPICS` after slice 5, `SUGGESTED_FOLLOWS` after 15, `TRENDING_VIDEOS` after 30, `AGE_ASSURANCE` when signalled). The pager never builds interstitial content — `FeedPageList` (Task 6) renders each slot through a `@Composable (InterstitialKind) -> Unit` hook that defaults to a no-op and is supplied by 13-shell.
- [ ] `ShutdownNotice` prepended when `descriptor` is a Feedgen in ported `KNOWN_SHUTDOWN_FEEDS`.
- [ ] Tests (representative body):
```kotlin
@Test
fun `auto-fill keeps fetching until 30 visible items`() = runTest {
    // repo returns pages of 10 posts, every second post filtered by moderation fake
    val pager = FeedPager(backgroundScope, FeedDescriptor.Following, deps(pageSize = 10, filterEveryOther = true))
    pager.refresh()
    advanceUntilIdle()
    val visible = pager.state.value.rows.count { it is FeedRow.Slice }
    assertTrue("expected >= 30, got $visible", visible >= 30)
}
```
  Also cover: hide-replies pref re-tunes without a repo call (verify with MockK `coVerify(exactly = 1)`), showLess row swap, load-more error appends `LoadMoreError` row while keeping content, shadow-hidden author removal.

### Task 5: Saved-feeds hydration + editor screen + Feeds browse upgrade

> **Ownership:** the saved-feeds **write path and types are not defined here.** `SavedFeed`, `SavedFeedType`, the plural mutators on `PreferencesRepository`, `FeedRepository.observeSavedFeeds()`, and `util/Tid.kt` all come from **01-infra Task 12** (built on INFRA-1 Task 2). This task adds a read-only hydrator plus the two screens, and calls the 01 APIs verbatim. There is no `SavedFeedsRepository`, no `SavedFeedPref`, and no TID implementation in this area.

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/feed/SavedFeedsHydrator.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/feeds/SavedFeedsEditorScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/feeds/SavedFeedsEditorViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/feeds/FeedDiscoveryScreen.kt` (add My Feeds section + search field + edit entry point; rename route label to "Feeds")
- Modify: `app/src/main/kotlin/blue/catbird/feature/feeds/FeedDiscoveryViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt` (delete `getSavedFeeds()` — superseded by `observeSavedFeeds()` from 01 Task 12; do **not** re-add a local saved-feeds fetcher)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` + `navigation/CatbirdNavHost.kt` (add `SAVED_FEEDS_EDITOR = "feeds/edit"`)
- Test: `app/src/test/kotlin/blue/catbird/data/feed/SavedFeedsHydratorTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/feeds/SavedFeedsEditorViewModelTest.kt`

**Interfaces:**
- Consumes (all names exactly as defined in 01-infra):
  - `FeedRepository.observeSavedFeeds(): Flow<List<SavedFeed>>` (01 Task 12 — server array order, pinned partition first)
  - `SavedFeed(val id: String, val type: SavedFeedType, val value: String, val pinned: Boolean)` and `enum class SavedFeedType { FEED, LIST, TIMELINE, UNKNOWN }` (01 Task 1)
  - `PreferencesRepository.addSavedFeeds(feeds: List<SavedFeed>): Result<Unit>`, `updateSavedFeeds(feeds: List<SavedFeed>): Result<Unit>`, `removeSavedFeeds(ids: List<String>): Result<Unit>`, `overwriteSavedFeeds(feeds: List<SavedFeed>): Result<Unit>` (01 Task 2 — all list-based; there are no singular variants)
  - `Tid.next()` from `util/Tid.kt` (01 Task 2) for new `SavedFeed.id` values
  - `ModerationEngine.moderateFeedGenerator(...)` (INFRA-2, signature per 01-infra)
  - typed calls `app.bsky.feed.getFeedGenerators`, `app.bsky.graph.getList`, `app.bsky.unspecced.getPopularFeedGenerators`
- Produces:
```kotlin
/** Display hydration of a SavedFeed (or an unsaved popular generator) into a renderable card. */
data class FeedSourceInfo(
    val savedFeed: SavedFeed?,       // null for a not-yet-saved generator shown in Discover
    val descriptor: FeedDescriptor,
    val uri: String,                 // generator/list AT-URI; "" for the synthetic Following entry
    val displayName: String,
    val avatarUrl: String?,
    val creatorDid: String?,
    val creatorHandle: String?,
    val likeCount: Int?,
    val acceptsInteractions: Boolean,
    val generatorDid: String?,       // feedgen service DID for the sendInteractions proxy header
    val contentMode: String?,        // "app.bsky.feed.defs#contentModeVideo" passthrough
)
/** Read-only. Owns NO writes — every mutation goes straight to PreferencesRepository's plural mutators. */
@Singleton
class SavedFeedsHydrator @Inject constructor(
    private val client: ATProtoClient,
    private val feedRepository: FeedRepository,          // observeSavedFeeds() — 01 Task 12
) {
    fun pinnedFeedInfos(): Flow<Result<List<FeedSourceInfo>>>   // pinned order preserved
    fun savedFeedInfos(): Flow<Result<List<FeedSourceInfo>>>    // unpinned, preference order
    suspend fun hydrate(feeds: List<SavedFeed>): Result<List<FeedSourceInfo>>
    suspend fun hydrateGenerators(uris: List<String>): Result<List<FeedSourceInfo>>  // Discover cards
}
```

**Depends on:** 01 Task 12 (+ INFRA-1 Task 2 for the mutators and `Tid`); Task 1 (`FeedDescriptor`).
**Size:** L

Steps:
- [ ] `SavedFeedsHydrator` mirrors `usePinnedFeedsInfos`/`useSavedFeeds` (F1/F9): map `observeSavedFeeds()` → one `getFeedGenerators` batch for `SavedFeedType.FEED` items, per-URI `getList(limit = 1)` for `SavedFeedType.LIST` items with individual failures dropped (feed-batch failure fails the whole emission), a synthetic Following `FeedSourceInfo(descriptor = FeedDescriptor.Following, uri = "")` for the `SavedFeedType.TIMELINE` item, and `SavedFeedType.UNKNOWN` skipped. Result ordered by the incoming preference order; last result cached in-memory keyed by the URI list so tab reorders don't refetch.
- [ ] Editor screen per F8: pinned section reorderable (`sh.calvin.reorderable` if already a dependency, else long-press drag via `LazyColumn` + `detectDragGesturesAfterLongPress` with item-height bookkeeping — plus always-available a11y move up/down icon buttons, which double as the TalkBack path); unpin/pin/remove actions mutate **local** editor state only. Save commits the whole list in one call:
```kotlin
suspend fun save() {
    val committed: List<SavedFeed> = uiState.value.pinned.map { it.copy(pinned = true) } +
        uiState.value.saved.map { it.copy(pinned = false) }
    preferencesRepository.overwriteSavedFeeds(committed)
        .onSuccess { snackbar("Feeds updated!"); navigateBack() }
        .onFailure { snackbar(it.message ?: "Failed to update feeds") }   // local state preserved
}
```
  `hasUnsavedChanges = localList != remoteList`; Save disabled while unchanged or a commit is in flight.
- [ ] Editor empty states: no feeds at all → "Add recommended feeds" → `preferencesRepository.addSavedFeeds(RECOMMENDED_SAVED_FEEDS)` where the constant is built with fresh ids, e.g. `SavedFeed(id = Tid.next(), type = SavedFeedType.TIMELINE, value = "following", pinned = true)` and the Discover generator as `SavedFeedType.FEED`; saved feeds exist but no `TIMELINE` item → "Add Following feed" row calling the same mutator with just that entry.
- [ ] Feeds browse screen: prepend "My Feeds" section from `savedFeedInfos()` (pinned first) + edit gear → `Routes.SAVED_FEEDS_EDITOR`; add debounced (500ms, active at query length > 1) search `TextField` driving `getPopularFeedGenerators(query = …, limit = 15)`; discovery list filters out URIs already present in `observeSavedFeeds()` and generators whose `ModerationEngine.moderateFeedGenerator(...)` decision reports `ui(ModerationContext.CONTENT_LIST).filter` (signature per 01-infra); keep existing pagination (auto-fetch ≤ 6 pages until a full visible page); add "No results found for \"{query}\"" empty state; the card's save/pin affordance calls `preferencesRepository.addSavedFeeds(listOf(SavedFeed(id = Tid.next(), type = SavedFeedType.FEED, value = uri, pinned = pinned)))`.
- [ ] ViewModel test (representative body):
```kotlin
@Test
fun `save commits reordered pinned list via overwriteSavedFeeds`() = runTest {
    val prefs = mockk<PreferencesRepository>(relaxed = true)
    coEvery { prefs.overwriteSavedFeeds(any()) } returns Result.success(Unit)
    val fA = SavedFeed("3ka", SavedFeedType.FEED, "at://a", pinned = true)
    val fB = SavedFeed("3kb", SavedFeedType.FEED, "at://b", pinned = true)
    val fC = SavedFeed("3kc", SavedFeedType.FEED, "at://c", pinned = false)
    val vm = SavedFeedsEditorViewModel(prefs, hydratorWith(pinned = listOf(fA, fB), saved = listOf(fC)))
    vm.movePinned(fromIndex = 0, toIndex = 1)
    vm.save()
    advanceUntilIdle()
    coVerify { prefs.overwriteSavedFeeds(match { it.map(SavedFeed::id) == listOf("3kb", "3ka", "3kc") }) }
    assertFalse(vm.uiState.value.hasUnsavedChanges)
}
```
- [ ] Hydrator test: a pref list of `[TIMELINE, FEED, FEED, LIST]` produces four infos in order with exactly one `getFeedGenerators` call and one `getList` call; a failing `getList` drops only that row; a failing `getFeedGenerators` yields `Result.failure`.

### Task 6: Home pager + new-posts pill + shared feed page UI

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/home/HomeViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/home/FeedPageViewModel.kt` (holds one `FeedPager` per descriptor; `@HiltViewModel` with `@AssistedInject` descriptor key)
- Create: `app/src/main/kotlin/blue/catbird/ui/feed/FeedPageList.kt` (shared LazyColumn renderer for `FeedRow`s: slices w/ thread connectors, ViewFullThread, fallback header, shutdown notice, showLess followup, retry row, empty/error/end-of-feed states per F5)
- Create: `app/src/main/kotlin/blue/catbird/ui/feed/LoadLatestPill.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedScreen.kt` (host `HorizontalPager` + `PrimaryScrollableTabRow` of pinned feeds; keep the existing drawer as secondary access to unpinned feeds and MLS/nav entries — do not remove drawer content)
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedViewModel.kt` (reduce to account chrome: avatar, drawer list — feed data moves to `FeedPageViewModel`)
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (add only `selectedFeedKey: String?` + `observeSelectedFeedKey()` — device-local by design; stop reading `feedHide*` here. The legacy `feedHide*` keys stay in place untouched: their one-shot migration into server prefs is owned by 01 Task 2, and language/autoplay keys are owned by 10-settings)
- Create: `app/src/main/kotlin/blue/catbird/feature/home/NoFeedsPinnedState.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/home/FeedPageViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/home/HomePagerTest.kt` (Compose UI)

**Interfaces:**
- Consumes: `SavedFeedsHydrator.pinnedFeedInfos()` (Task 5), `PreferencesRepository.addSavedFeeds(...)` (01 Task 2) for the empty-state CTA, `FeedPager` (Task 4), `FeedFeedbackManager` (Task 7, optional at wiring time), composer "post created" event (add `MutableSharedFlow<Unit> postCreated` on existing composer ViewModel's repository — expose as `PostEvents` Hilt singleton).
- Produces:
```kotlin
data class HomeUiState(
    val pinnedFeeds: List<FeedSourceInfo>,
    val selectedIndex: Int,
    val isLoading: Boolean,
    val noFeedsPinned: Boolean,
    val userAvatarUrl: String?,
)
class FeedPageViewModel @AssistedInject constructor(
    @Assisted val descriptor: FeedDescriptor, pagerFactory: FeedPager.Factory,
    private val feedback: FeedFeedbackManager,
) : ViewModel() {
    val state: StateFlow<FeedPageState>
    val hasNew: StateFlow<Boolean>
    fun refresh(); fun loadMore(); fun onLoadLatest(); fun onItemVisible(row: FeedRow)
}
```

**Depends on:** Tasks 4, 5 (Task 7 for feedback wiring; stub no-op until merged).
**Size:** L

Steps:
- [ ] `HomeViewModel`: collect `pinnedFeedInfos()`; map to pager pages; restore `selectedFeedKey` (fallback index 0); persist on page change; `noFeedsPinned` when hydration succeeds with empty list.
- [ ] `FeedScreen`: `PrimaryScrollableTabRow` synced to `HorizontalPager` (`beyondViewportPageCount = 1` for adjacent prefetch parity); tab re-tap on selected index = soft reset (`listState.animateScrollToItem(0)` + `pager.refresh()` + clear hasNew). Following page uses `HomeFallbackFeedSource` when Following is pinned index 0 (Task 2 flag).
- [ ] New-posts engine in `FeedPageViewModel`: `while(isActive) { delay(60_000); check() }` gated on page-focused + !hasNew; also check on `Lifecycle.Event.ON_START` and on focus if >30s since last fetch; Discover URI short-circuits to `hasNew = true`; empty feed refetches silently. Pill overlay shows when `hasNew || firstVisibleItemIndex > 6`; `onLoadLatest()` = scroll top + `refresh(truncate = true)` + clear.
- [ ] Post-created invalidation: collect `PostEvents.postCreated`; if `descriptor == Following || descriptor == Author(myDid, POSTS_AND_AUTHOR_THREADS)` and list at top, `refresh()`.
- [ ] Home tab badge: expose `hasNew` of selected page via `HomeUiState`; bottom-bar renders badge dot.
- [ ] `FeedPageList` renders every `FeedRow` variant; wire `onItemVisible` from `LazyListState` via `snapshotFlow { layoutInfo.visibleItemsInfo.map { it.key } }.distinctUntilChanged()`. `FeedRow.InterstitialSlot` is rendered through a parameter, not inline content:
```kotlin
@Composable
fun FeedPageList(
    state: FeedPageState,
    /* … */
    interstitial: @Composable (InterstitialKind) -> Unit = {},   // 13-shell supplies the real renderer
)
```
  Ship the default no-op from this area; 13-shell passes its progress-guide / trending / suggested-follows / composer-prompt content in when those land. Do not build any interstitial content here.
- [ ] `NoFeedsPinnedState` composable with "Add recommended feeds" → `preferencesRepository.addSavedFeeds(RECOMMENDED_SAVED_FEEDS)` (Discover + Following, each `SavedFeed(id = Tid.next(), …, pinned = true)`; same constant the Task 5 editor uses) and a secondary "Edit my feeds" action → `Routes.SAVED_FEEDS_EDITOR`.
- [ ] JVM test (representative body):
```kotlin
@Test
fun `poll sets hasNew only when peeked post survives dry-run tuning`() = runTest {
    val pager = mockk<FeedPager>(relaxed = true)
    coEvery { pager.hasNewPosts() } returns true
    val vm = feedPageViewModel(pager, descriptor = FeedDescriptor.Following)
    vm.setPageFocused(true)
    advanceTimeBy(61_000)
    assertTrue(vm.hasNew.value)
    coEvery { pager.hasNewPosts() } returns false
    vm.onLoadLatest()
    assertFalse(vm.hasNew.value)
    coVerify { pager.refresh(truncate = true) }
}
```
- [ ] Compose UI test: three fake pinned feeds → three tabs; swiping pager updates selected tab; "Load new posts" pill appears when `hasNew` forced true and tapping clears it.

### Task 7: Feed feedback engine (sendInteractions) + show more/less

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/feed/FeedFeedbackManager.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/feed/FeedInteractionEvent.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/feed/FeedPageList.kt` (seen wiring, post overflow menu gains "Show more like this" / "Show less like this" when feedback enabled)
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedPageViewModel.kt` (route like/repost/reply/quote/share/clickthrough events)
- Test: `app/src/test/kotlin/blue/catbird/data/feed/FeedFeedbackManagerTest.kt`

**Interfaces:**
- Consumes: `FeedSourceInfo` (Task 5: `acceptsInteractions`, `generatorDid`, feedgen URI), typed `AppBskyFeedDefsInteraction`, `AppBskyFeedSendInteractionsInput`; `ProcessLifecycleOwner` for background flush.
- Produces:
```kotlin
enum class FeedInteractionEvent(val token: String) {
    SEEN("app.bsky.feed.defs#interactionSeen"),
    LIKE("app.bsky.feed.defs#interactionLike"),
    REPOST("app.bsky.feed.defs#interactionRepost"),
    REPLY("app.bsky.feed.defs#interactionReply"),
    QUOTE("app.bsky.feed.defs#interactionQuote"),
    SHARE("app.bsky.feed.defs#interactionShare"),
    CLICK_ITEM("app.bsky.feed.defs#clickthroughItem"),
    CLICK_AUTHOR("app.bsky.feed.defs#clickthroughAuthor"),
    CLICK_REPOSTER("app.bsky.feed.defs#clickthroughReposter"),
    CLICK_EMBED("app.bsky.feed.defs#clickthroughEmbed"),
    REQUEST_MORE("app.bsky.feed.defs#requestMore"),
    REQUEST_LESS("app.bsky.feed.defs#requestLess"),
}
@Singleton class FeedFeedbackManager @Inject constructor(
    private val client: ATProtoClient, @ApplicationScope private val scope: CoroutineScope,
) {
    fun sessionFor(info: FeedSourceInfo?): FeedFeedbackSession   // no-op session when disabled
}
interface FeedFeedbackSession {
    val enabled: Boolean
    fun onItemSeen(postUri: String, feedContext: String?, reqId: String?)
    fun send(event: FeedInteractionEvent, postUri: String, feedContext: String?, reqId: String?)
    fun flush()
}
```

**Depends on:** Tasks 4, 5.
**Size:** M

Steps:
- [ ] Enablement per F7: feedgen + `generatorDid != null` + (`acceptsInteractions` || descriptor URI ∈ ported `FEEDBACK_FEEDS` = Discover `whats-hot`, `thevids`). Third-party feeds filter events to the allowed set (`REQUEST_LESS, REQUEST_MORE, LIKE, QUOTE, REPLY, REPOST, SEEN`).
- [ ] Queue = `LinkedHashSet<String>` of `"$uri|$token|${feedContext.orEmpty()}|${reqId.orEmpty()}"`; per-session seen-history set so an item registers SEEN once per fetch generation (clear on refresh); trailing 10s debounce flush (`Job` + `delay`), immediate flush on `ProcessLifecycleOwner` ON_STOP.
- [ ] Transport: the generated wrapper can't set headers, so serialize `AppBskyFeedSendInteractionsInput` (typed) and post via `client.networkService.performRequest(method = "POST", endpoint = "app.bsky.feed.sendInteractions", headers = mapOf("Content-Type" to "application/json", "atproto-proxy" to "${generatorDid}#bsky_fg"), body = json)`. Ignore response errors (log at DEBUG). Comment the rationale (documented exception to the typed-wrapper rule).
- [ ] Wire producers: `FeedPageList` visible-row flow → `onItemSeen` per slice item; ViewModel interaction handlers emit LIKE/REPOST/etc. alongside optimistic mutations; navigation to thread emits CLICK_ITEM, avatar tap CLICK_AUTHOR, reposter tap CLICK_REPOSTER, embed open CLICK_EMBED; overflow menu "Show more/less" emits REQUEST_MORE / (REQUEST_LESS + `pager.showLess(uri)` for the followup row).
- [ ] Test (representative body):
```kotlin
@Test
fun `seen events dedupe and flush once after debounce`() = runTest {
    val net = FakeNetworkService()  // records performRequest calls
    val session = manager(net).sessionFor(discoverInfo)
    repeat(3) { session.onItemSeen("at://p/1", "ctx", "req") }
    session.onItemSeen("at://p/2", "ctx", "req")
    advanceTimeBy(10_001)
    assertEquals(1, net.calls.size)
    val body = Json.decodeFromString<AppBskyFeedSendInteractionsInput>(net.calls[0].body!!)
    assertEquals(setOf("at://p/1", "at://p/2"), body.interactions.map { it.item }.toSet())
    assertEquals("did:web:discover.bsky.app#bsky_fg", net.calls[0].headers["atproto-proxy"])
}
@Test
fun `third-party feed drops clickthrough events`() = runTest { /* send CLICK_ITEM + LIKE; assert only LIKE serialized */ }
```

### Task 8: Feed error taxonomy + empty/end states

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/domain/feed/FeedError.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/feed/FeedPager.kt` (classify errors)
- Modify: `app/src/main/kotlin/blue/catbird/ui/feed/FeedPageList.kt` (error/empty/end renderers)
- Test: `app/src/test/kotlin/blue/catbird/domain/feed/FeedErrorTest.kt`

**Interfaces:**
- Produces:
```kotlin
sealed interface FeedError {
    val message: String
    data class FeedgenDown(val kind: Kind, val feedUri: String, val ownerDid: String, override val message: String) : FeedError {
        enum class Kind { DOES_NOT_EXIST, MISCONFIGURED, BAD_RESPONSE, OFFLINE, RATE_LIMITED, UNKNOWN }
    }
    data class Blocked(override val message: String) : FeedError
    data class Network(override val message: String) : FeedError
    data class Unknown(override val message: String) : FeedError
}
fun classifyFeedError(descriptor: FeedDescriptor, code: Int?, errorName: String?, message: String?): FeedError
```
- Consumes: `ATProtoResponse.responseCode` and XRPC error body `error`/`message` fields (extend Task 2 sources to surface `errorName` by decoding the error body `{error, message}` on non-2xx instead of returning bare null data — fold into a small `XrpcError` type in `data/feed/FeedXrpc.kt`).

**Depends on:** Tasks 2, 4.
**Size:** M

Steps:
- [ ] Port `detectKnownError` mapping: `UnknownFeed`→DOES_NOT_EXIST; `InvalidFeedConfig`/DID-resolution errors→MISCONFIGURED; upstream 5xx/`could not resolve`/invalid response→OFFLINE or BAD_RESPONSE; 429→RATE_LIMITED; `BlockedActor`/`BlockedByActor`→`Blocked`; IOException→`Network`.
- [ ] UI per F5: feedgen errors show copy (exact strings from spec F5 list), "View feed owner's profile" button (navigate `Routes.profile(ownerDid)`), and "Remove feed" (confirm dialog → `preferencesRepository.removeSavedFeeds(listOf(savedFeed.id))` — the plural mutator from 01 Task 2) when the feed is in saved prefs; `Blocked` renders "Posts hidden" empty state; load-more error renders tappable retry row; Following empty state (follow CTA → search), custom feed "This feed is empty", `FollowingEndOfFeed` (discover CTA) when `endOfFeed`.
- [ ] Test: table-driven `classifyFeedError` cases incl. 429 → RATE_LIMITED and non-feedgen descriptor falling back to `Network`/`Unknown`.

### Task 9: Feed info screen parity (like/pin/save/share/report)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/feeds/FeedDetailScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/feeds/FeedDetailViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/feeds/FeedLikedByScreen.kt` (reuse existing likes-list component from profile feature if present; else simple list over `app.bsky.feed.getLikes`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (+`FEED_LIKED_BY = "feed/{feedUri}/liked_by"`), `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/feeds/FeedDetailViewModelTest.kt`

**Interfaces:**
- Consumes: `SavedFeedsHydrator` (Task 5) for the header card + `FeedRepository.observeSavedFeeds()` / `PreferencesRepository.{addSavedFeeds, updateSavedFeeds, removeSavedFeeds}` (01 Tasks 2, 12) for the pin/save actions, `FeedPager` via `FeedPageViewModel` pattern (Task 6), typed `com.atproto.repo.createRecord`/`deleteRecord` (like records on the generator), `app.bsky.feed.getLikes`; INFRA-2 report dialog entry point (`ModerationRepository.reportFeedGenerator(uri, cid, reason)` — add if absent as part of this task using `com.atproto.moderation.createReport`).
- Produces (ViewModel additions):
```kotlin
data class FeedDetailUiState(
    /* existing */ val posts: List<FeedPost>, val generator: AppBskyFeedDefsGeneratorView?,
    val isLoading: Boolean, val isLoadingMore: Boolean, val error: String?, val cursor: String?,
    /* new */ val likeUri: String?, val likeCount: Int,
    val isSaved: Boolean, val isPinned: Boolean, val isMutationPending: Boolean,
)
fun toggleLike(); fun togglePinned(); fun toggleSaved(); fun shareUrl(): String
```

**Depends on:** Tasks 4, 5, 6 (list renderer), 7 (feedback provider on this screen).
**Size:** M

Steps:
- [ ] Header per F10: avatar/name/creator link/like button with optimistic count (`createRecord` collection `app.bsky.feed.like`, subject = generator uri+cid; unlike = `deleteRecord` of the like rkey), pin/save buttons with pending-disable + snackbar results (exact toast copy from F10), overflow menu: Share (Android share sheet with `https://bsky.app/profile/{handleOrDid}/feed/{rkey}`), Report feed, feed info dialog (description + "this feed accepts interactions" note when `acceptsInteractions`).
- [ ] Replace the screen's bespoke posts list with `FeedPageList` + `FeedPageViewModel(Feedgen(uri))` so pill/polling/feedback/error taxonomy apply here too; delete the ViewModel's duplicated toggleLike/toggleRepost for posts (INFRA-4 path via shared page VM).
- [ ] Like-count links to `FeedLikedByScreen` (paginated `getLikes` over the generator record).
- [ ] Pin/save action mapping onto the 01 plural mutators (no singular helpers exist): not-yet-saved → `addSavedFeeds(listOf(SavedFeed(id = Tid.next(), type = SavedFeedType.FEED, value = uri, pinned = pinned)))`; already-saved pin toggle → `updateSavedFeeds(listOf(existing.copy(pinned = !existing.pinned)))`; remove → `removeSavedFeeds(listOf(existing.id))`. `isSaved`/`isPinned` derive from `FeedRepository.observeSavedFeeds()`.
- [ ] Test: `toggleLike` optimistic increment + rollback on failure; `togglePinned` on an unsaved feed calls `addSavedFeeds` with a single `pinned = true` entry, and on a saved feed calls `updateSavedFeeds` with the flipped copy.

### Task 10: Video feeds — grid rows + immersive screen

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/feed/VideoGridRow.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/video/VideoFeedScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/video/VideoFeedViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/feed/FeedPageList.kt` (isVideoFeed branch → grid rows)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (`VIDEO_FEED = "video_feed?feedUri={feedUri}&authorDid={authorDid}&filter={filter}&startPostUri={startPostUri}"`), `navigation/CatbirdNavHost.kt`
- Modify: `app/build.gradle.kts` + `gradle/libs.versions.toml` (add `androidx.media3:media3-exoplayer` + `media3-exoplayer-hls` + `media3-ui-compose` if not present — HLS required: video embeds are `playlist` m3u8 URLs)
- Test: `app/src/test/kotlin/blue/catbird/feature/video/VideoFeedViewModelTest.kt`

**Interfaces:**
- Consumes: `FeedPager` (Task 4) with `FeedDescriptor.Feedgen(uri)` or `Author(did, POSTS_WITH_VIDEO)`; `FeedSourceInfo.contentMode`; `FeedEmbed.Video(playlist, thumbnail, alt)`; `FeedFeedbackSession` (Task 7).
- Produces:
```kotlin
data class VideoFeedItem(val post: FeedPost, val playlistUrl: String, val feedContext: String?, val reqId: String?)
data class VideoFeedUiState(val items: List<VideoFeedItem>, val currentIndex: Int, val isLoading: Boolean, val error: String?)
```

**Depends on:** Tasks 4, 6, 7.
**Size:** L

Steps:
- [ ] Grid mode: when the page's `FeedSourceInfo.contentMode == "app.bsky.feed.defs#contentModeVideo"` (or URI ∈ ported `VIDEO_FEED_URIS`), `FeedPageList` chunks video-embed slices into 2-column (3 on `WindowWidthSizeClass.Expanded`) thumbnail rows; tap navigates to `VIDEO_FEED` with `startPostUri`.
- [ ] Immersive screen: `VerticalPager` over `VideoFeedUiState.items`; 3 `ExoPlayer` instances recycled by `page % 3`, current page plays (loop on), neighbors preloaded paused; overlay = author row (avatar → profile, follow button), rich text caption, like/reply/share controls (post-controls components), moderation blur overlay when INFRA-2 decision says blur (tap to reveal); `WindowInsetsController` dark status bar + `KEEP_SCREEN_ON` flag; scrubber with drag-to-seek; `loadMore()` when within 3 pages of end; SEEN feedback per page settle.
- [ ] Filter non-video posts and shadow-hidden authors from `items` (mirror F11).
- [ ] Test (representative body):
```kotlin
@Test
fun `items contain only video posts and start index matches startPostUri`() = runTest {
    val pager = fakePagerWith(posts = listOf(videoPost("at://v/1"), textPost("at://t/1"), videoPost("at://v/2")))
    val vm = VideoFeedViewModel(SavedStateHandle(mapOf("feedUri" to FEED, "startPostUri" to "at://v/2")), pager)
    advanceUntilIdle()
    assertEquals(listOf("at://v/1", "at://v/2"), vm.uiState.value.items.map { it.post.uri })
    assertEquals(1, vm.uiState.value.currentIndex)
}
```

### Task 11: Cleanup & migration of legacy call sites

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedViewModel.kt` (delete dead feed logic once Task 6 lands; keep drawer/avatar duties or fold into HomeViewModel and delete file)
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedPickerSheet.kt` (drawer items navigate to editor; show pinned+saved from `SavedFeedsHydrator`; remove `FeedRepository.getSavedFeeds` usage in favor of `observeSavedFeeds()` from 01 Task 12)
- Modify: `app/src/main/kotlin/blue/catbird/feature/search/SearchViewModel.kt`, `feature/lists/ListDetailViewModel.kt`, `feature/profile/ProfileViewModel.kt` (consume `FeedRepository.getFeed(descriptor)` overloads; profile tabs pass `AuthorFilter`; profile "Videos" tab uses `POSTS_WITH_VIDEO` + grid)
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/SearchRepository.kt` (route post-search results through the Room cache with `feedKey = "search_<query-hash>"` using Task 2's generic persistence helper — closes the "search uncached" gap)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/FeedRepositoryDelegationTest.kt` (old overloads delegate to `getFeed` with equivalent descriptor)

**Depends on:** Tasks 2, 4, 5, 6.
**Size:** M

Steps:
- [ ] Sweep `grep -rn "getCustomFeed\|getTimeline\|getAuthorFeed" app/src` and migrate every caller to descriptor form; then delete the legacy overloads.
- [ ] Verify zero remaining reads of `SettingsRepository.feedHide*` in this area — the feed pipeline reads only `preferences.map { it.feedViewPrefs }`. The keys themselves and their one-shot migration stay with 01 Task 2; do not delete them here.
- [ ] Grep-verify the deleted seams are actually gone: `grep -rn "SavedFeedsRepository\|SavedFeedPref\|NewSavedFeed" app/src` must return nothing, and `util/Tid.kt` must exist exactly once (created by 01 Task 2, not duplicated here).
- [ ] Confirm MLS/chat/auth untouched: `git diff --stat` (read-only) must show no changes under `mls/`, `data/auth/`, `services/` push paths.
- [ ] Delegation test asserting `getCustomFeed(uri)` == `getFeed(Feedgen(uri))` behavior via MockK call capture.

---

### Dependency order

```
Task 1 (FeedTuner)      → Task 2 (FeedSources) → Task 3 (Room v2)
                                   ↓
INFRA-1/2/4 (interfaces) → Task 4 (FeedPager) → Task 8 (errors)
01 Task 12 (+INFRA-1 Task 2) → Task 5 (hydrator + editor + browse) ─┬→ Task 6 (Home pager + pill) → Task 9 (feed info)
                                                                    └→ Task 7 (feedback) ─────────┘
Tasks 4,6,7 → Task 10 (video)          Tasks 2,4,5,6 → Task 11 (cleanup)
```
Parallelizable lanes after Task 2: {Task 3}, {Task 4→8}, {Task 5}. Task 6 is the integration choke point.

Cross-area prerequisites, in landing order: **01 Task 2** (`PreferencesRepository` + `util/Tid.kt`) → **01 Task 12** (`observeSavedFeeds()` + saved-feed write path) gates Task 5; **01 Tasks 5/6** (ModerationEngine + `ui/moderation/` composables) gate the moderation filter in Task 4; **01 Tasks 7/8** (`PostShadowManager` / `ProfileShadowManager`) gate live shadow + author filtering in Task 4; **10-settings Task 10** (`SettingsRepository.contentLanguages`) gates `preferredLangOnly` and the `Accept-Language` header; **13-shell** supplies interstitial content into the Task 6 `interstitial` hook after the fact (never blocking).

### Total size estimate

1 M + 1 L + 1 S + 1 L + 1 L + 1 L + 1 M + 1 M + 1 M + 1 L + 1 M ≈ **5 L + 5 M + 1 S** — roughly 4–6 focused engineer-weeks, dominated by Tasks 4, 6, and 10.

### Risks

- **INFRA sequencing:** Tasks 4–6 consume INFRA-1/2/4 interfaces. Mitigation: each is injected behind a small interface with no-op fakes so feed work merges first; a later "activation" PR swaps fakes for real impls.
- **Room migration on live installs:** first real migration after `fallbackToDestructiveMigration`. Additive-only columns keep risk low; migration test is mandatory before merge.
- **Proxy-header transport:** `atproto-proxy` behavior through the nest gateway is unverified — the gateway may strip or reject the header. Validate with a single manual `sendInteractions` against Discover early in Task 7; if the gateway blocks it, feedback needs a gateway pass-through change (cross-repo, nest).
- **Tuner fidelity:** the seen-state splice/drop rules are subtle; porting bugs manifest as missing or duplicated posts. The Task 1 test matrix mirrors `feed-manip` semantics case-by-case; add a replay fixture from a captured real timeline page if regressions appear.
- **Pager + Room interaction:** truncate-and-refresh must not race the SWR cached emit (stale page-2 rows reappearing). FeedPager owns a refresh generation counter; emissions tagged with an older generation are dropped.
- **Merge feed (labs)** is intentionally deferred (see open questions). Discover **interstitial content** and the ProgressGuide are not deferred but **not owned here** — 13-shell builds them; this area ships the `FeedRow.InterstitialSlot` row, the `InterstitialKind` identities, and the `FeedPageList(interstitial = …)` hook whose default is a no-op, so Home renders correctly with or without 13-shell.
- **Saved-feeds API drift:** Task 5, Task 6's empty state, and Task 9's pin/save all call 01 Task 12's plural mutators directly. If those signatures move, this area breaks in three places at once. Mitigation: no local wrapper is permitted (a wrapper is what caused the previous duplicate write path); re-read 01 Task 12 before starting Task 5 and fix all three call sites in one change.
- **Video feed scope:** immersive player polish (scrubber, recycling correctness on fast fling) is the least-bounded work; grid mode ships independently if the immersive screen slips.
