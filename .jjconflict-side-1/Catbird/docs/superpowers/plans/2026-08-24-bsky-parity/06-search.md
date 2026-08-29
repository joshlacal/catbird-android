# 06 — Search & Explore: Feature Spec, Gap Analysis, Implementation Plan

Area owner: Search & Explore parity between official Bluesky app (`social-app/`) and Catbird Android.
Parity target derived from `social-app/src/screens/Search/*`, `social-app/src/screens/Hashtag.tsx`, `social-app/src/screens/Topic.tsx`, and `social-app/src/state/queries/*`.
Android baseline verified against `app/src/main/kotlin/blue/catbird/feature/search/*` and `data/repository/SearchRepository.kt` as of 2026-08-24.

---

## Part 1 — Feature Spec

### 1.1 Search shell (input, tabs, URL/state model)

**Behavior** (`social-app/src/screens/Search/Shell.tsx`, `searchParams.ts`):

- One shell screen serves both Search and Explore. When `query` is empty and no filters are active, the shell shows the **Explore** content (signed-in) or a static "Find posts, users, and feeds on Bluesky" empty state (signed-out). When a query or any filter is present it shows **SearchResults**.
- Search state is: free-text `q` + a structured `SearchFilters` bag carried as sibling route params. Filter keys: `author, mentions, domain, url, tag, excludeAuthor, excludeMentions, excludeDomain, excludeUrl, excludeTag, lang, since, until, replies ('none'|'only'), media ('true'), video ('true'), following ('true'), from ('me')` (`searchParams.ts:8-57`).
- A `tab` route param preselects the results tab: `latest` → 1, `user`/`profile` → 2, `feed` → 3, default 0 (Top) (`Shell.tsx:84-96`).
- Focusing the input opens an overlay: recent searches/profiles when text is empty, inline profile autocomplete when text is non-empty (native) (`Shell.tsx:661-695`).
- Clearing query resets all filters and keeps focus; a "cancel" back button collapses the overlay and clears query+tab+filters. Soft reset (tab re-tap) does the same.
- **Share this search**: builds `https://bsky.app/search?q=...&<definedFilterParams>` and copies to clipboard with success/failure toast (`Shell.tsx:501-515`).
- `fixedParams` mode: a caller (profile post search) can pin filters (e.g. `author`) that always merge over user filters and cannot be cleared; autocomplete overlay is suppressed (`Shell.tsx:101-111,661`).
- The shell strips a bare `from:me` token from display (`useQueryManager` + `extractFromMe`): it stays in `q` for the backend but the input never shows it; the advanced dialog promotes it to structured `from=me`.

**Acceptance criteria**:
- Empty query + no filters shows Explore; typed query shows tabbed results; back/clear restores Explore.
- Tab deep-link param (`?tab=feed` etc.) selects the corresponding tab.
- Share action produces a canonical bsky.app search URL including active filters.

**Endpoints**: none directly (composition layer).

### 1.2 Results tabs: Top / Latest / People / Feeds / Starter packs

**Behavior** (`SearchResults.tsx:42-162`):

- Tabs, in order: **Top**, **Latest** (both post search with `sort`), **People**, **Feeds**, **Starter packs** (behind `SearchStarterPacksV2Enable` feature flag).
- People/Feeds/Starter-pack tabs are **hidden** whenever a post-only filter is active (any filter except `lang`, or `from:me`) because those filters do not apply to actors/feeds (`SearchResults.tsx:62-131`, `searchParams.ts:143-147`). If the active tab index exceeds the remaining tab count, selection snaps back to Top.
- Only the active tab's query is `enabled`; inactive tabs don't fetch.
- Every tab: pull-to-refresh, infinite scroll via cursor, loading spinner before first fetch, `ListFooter` with next-page spinner.

**Acceptance criteria**:
- Latest is a real tab distinct from Top (`sort=top` vs `latest`→`recent` on v2).
- Applying e.g. a `media` filter hides People/Feeds/Starter-pack tabs and clamps selection; removing it restores them.

### 1.3 Post search (searchPostsV2)

**Behavior** (`state/queries/search-posts-v2.ts`, `search-posts-params.ts`):

- Endpoint: **`app.bsky.feed.searchPostsV2`** with `query`, `limit=25`, `cursor`, `sort` (`'top'` | `'recent'` — UI "latest" maps to `recent`), `allTime=true`, plus structured filter params.
- Query preprocessing:
  - `augmentSearchQuery`: replace smart quotes `“”` with `"` (`lib/strings/helpers.ts:56-58`).
  - `tokenizeQuery`: whitespace tokens preserving quoted phrases and parenthesized `(a OR b)` groups (`search-posts-params.ts:43-82`).
  - `extractSearchPostsParams`: lifts operators out of `q` into structured params — `from:` → author (except `from:me`, left in `q`; backend resolves `me`), `mentions:`/`to:` → mentions, `domain:`, `url:`, `lang:`, `since:`/`until:` (only if `YYYY-MM-DD`), `#tag` → hashtags (accumulating). Leading `@` stripped from handles. Unknown operators, negations, quoted phrases stay in `q` verbatim.
  - `buildSearchPostsV2Filters`: merges (unions) embedded operators with structured dialog filters into v2's plural params: `authors, mentions, domains, urls, hashtags, excludeAuthors, excludeMentions, excludeDomains, excludeUrls, excludeHashtags, languages (single-select today), since, until (date → ISO datetime), hasMedia, hasVideo, following, excludeReplies (replies='none'), repliesOnly (replies='only')`.
  - `from=me` filter reconstructs the `from:me` token onto `q` at the API boundary (`appendFromMe`).
- Post-processing (select): if searching a specific user (`from:` operator, `author` filter, or `from=me`) **skip moderation filtering**; otherwise drop posts whose `moderatePost(...).ui('contentList').filter` is true. Rendering dedupes by post `uri` (`SearchResults.tsx:353-380`).
- Response carries `detectedQueryLanguages` (see 1.7) and optional `hitsTotal`.
- Empty state: "No results found for “{query}”." (+ filter-aware variant "…with advanced search filters applied." and "Try a different search term or remove some filters."), plus link to the advanced-search blog post. Error state: retryable network errors say "…Please try again in a few minutes."; error detail rendered under a divider (`SearchResults.tsx:174-289,434-442`).
- Logged out: post search shows "Search is currently unavailable when logged out" with sign in / create account links (`SearchResults.tsx:408-432`).

**Acceptance criteria**:
- `from:alice.bsky.social cats #dogs since:2024-01-01` sends `authors=[alice.bsky.social]`, `hashtags=[dogs]`, `since=2024-01-01T00:00:00Z`, `query="cats"`.
- Searching `from:me` returns only own posts and applies no moderation filtering.
- Sorting: Top tab sends `sort=top`; Latest sends `sort=recent`; both send `allTime=true`.

### 1.4 Advanced search dialog

**Behavior** (`components/AdvancedSearchDialog/*`, esp. `utils.ts`):

- Opened from a filter button next to the search input; **disabled while People/Feeds/Starter-pack tab is active** (`Shell.tsx:554-559`, `disabled={activeTab > 1}`).
- Dialog state: `query` (all of these words), `exactPhrase` (quoted phrase), `negatedWords` (`-word` tokens), `language`, `replies (all/none/only)`, `media (all/media/video)`, `following (anyone/following/me)`, `since`/`until` dates (clearable), plus repeatable filter rows: field ∈ {authors, mentions, domains, urls, tags} × mode ∈ {include, exclude}, value = space-separated list. Handle fields get profile typeahead.
- `parseAdvancedSearch(q, filters)`: lifts operators from `q` (via `extractSearchPostsParams`) into include rows merged with structured filters; quoted phrase → exact phrase; simple `-word` → negated words; `from:me` (raw or structured) → From="Me"; only round-trippable tokens are decomposed, everything else stays in the query text.
- `serializeAdvancedSearch(state)`: reassembles `q` (query + `"exact phrase"` + `-negated`), strips `@`/`#` markers, dedupes values per param, maps rows to include/exclude param keys, dates only when their toggle is active, and promotes any typed `from:me` to `from=me`.
- Submitting records history with filters and navigates; the active-filter count shows as a "+N filters" pill in history rows (`SearchHistory.tsx:93-112`, `countActiveFilters`).

**Acceptance criteria**: opening the dialog on query `from:@alice "hello world" -spam #cats` shows author row `alice`, exact phrase `hello world`, negated `spam`, tags row `cats`, empty main query; submitting unchanged reproduces an equivalent search.

### 1.5 People search

**Behavior** (`state/queries/actor-search.ts`, `SearchResults.tsx:523-639`):

- Endpoint: `app.bsky.actor.searchActors` (`q`, `limit=25`, `cursor`), infinite; select dedupes actors by DID across pages; 5-minute stale time.
- Rows: profile card with follow button. Pagination only when signed in.

### 1.6 Feeds search

**Behavior** (`state/queries/feed.ts` `usePopularFeedsSearch`, `SearchResults.tsx:641-742`):

- Endpoint: `app.bsky.unspecced.getPopularFeedGenerators` with `query`, paginated by cursor.
- Rows: feed card (avatar, name, creator handle, like count, save/pin affordance).

### 1.7 Detected-languages admonition

**Behavior** (`components/DetectedLanguagesAdmonition.tsx`):

- Shown above results when the v2 response's first page has `detectedQueryLanguages` (CJK/Thai/Arabic scripts, 1–5 codes) and the current `lang` filter is not already one of them. Reads the same query cache as the active tab (enabled only on Top/Latest).
- Renders "Are you searching for posts in {Language}?" with each language name tappable → sets `filters.lang = code` and re-runs the search.

### 1.8 Typeahead autocomplete & recent searches

**Behavior** (`Shell.tsx:145-213,661-695`, `AutocompleteResults.tsx`, `SearchHistory.tsx`):

- While the input is focused with text: inline list with first row "Search for “{text}”" (submits the typed query) followed by up to ~8 profile results from `app.bsky.actor.searchActorsTypeahead` (debounced), each a profile card with moderation-aware avatar/name; loading spinner while fetching with no items.
- While focused with empty text: **Recent searches** — up to 6 term entries (only 5 rendered) and a horizontal strip of up to 10 recent profiles. Term entries persist per-account (or `pwi` key when logged out); entries that carried filters are JSON-serialized `{q, filters}` and display a "+N filters" pill; plain terms stay plain strings (back-compat) (`searchParams.ts:95-135`).
- Selecting a term re-runs it **with its saved filters**; selecting a profile navigates to the profile and records it into recent profiles (deduped, MRU-first). Each row/avatar has an X remove button. Recent profiles are hydrated via `app.bsky.actor.getProfiles` from stored DIDs.
- Submitting any search prepends it to term history (dedupe on serialized form, cap 6).

### 1.9 Explore page

**Behavior** (`Explore.tsx`), signed-in empty-query state, a single LazyList of modules in order:

1. **Interests NUX card** (once, until dismissed/completed — Nux `ExploreInterestsCard`).
2. **Live event feeds banner** (official-app live-events feature).
3. **Trending topics** (module, see 1.10).
4. **Discover feeds**: header with "Search for more feeds" button (focuses input + `tab=feed`). Source `app.bsky.unspecced.getSuggestedFeeds` (limit 15, headers: interests + Accept-Language) filtered to exclude already-saved feeds; deduped; shows first 6 with a "Load more suggested feeds" row that expands the full list (`Explore.tsx:439-650`).
5. **Suggested accounts**: header with search button (`tab=user`) + **interest tab bar** ("For You" + interest tags sorted by popular/personalized interests). Source `app.bsky.unspecced.getSuggestedUsersForExplore` (`category`, `limit=10`, interests + Accept-Language headers); dedupe by DID; drop actors the viewer already follows; "For You" shows only 5; per-interest empty state `No results for "{interest}".` (`Explore.tsx:360-438`).
6. **Starter Packs**: `app.bsky.unspecced.getSuggestedStarterPacks` (interests headers); 3 skeleton cards while loading; whole section removed on error/empty.
7. **Feed previews**: for each suggested feed, one page of its timeline (`app.bsky.feed.getFeed`, limit ~8) rendered inline with a sticky feed header (avatar, name, "By @creator", pin button), "view full thread" links, and load-more-on-scroll advancing to the next feed's preview.
- **Language gating**: if the user's content languages exclude English, the reduced experience shows only suggested accounts (interest tab bar without "For You", first interest preselected) and suggested feeds fall back to paginated `getPopularFeedGenerators` with a load-more button (`Explore.tsx:222-249,543-634`).
- **Pull-to-refresh** resets trends, suggested starter packs, suggested users, actor search, and suggested feeds query caches.
- Module/row errors render inline error cards ("Failed to load suggested follows" / "Failed to load feeds" / "Failed to load feeds preferences" + detail) without killing the rest of the page.

### 1.10 Trending topics

**Behavior** (`modules/ExploreTrendingTopics.tsx`, `state/queries/trending/useGetTrendsQuery.ts`):

- Gated by service config (`trendingBetaEnabled`) AND user setting `trendingDisabled` (persisted); header has an ellipsis → "hide trending" prompt.
- Endpoint `app.bsky.unspecced.getTrends` (`limit` default 5; interests + Accept-Language headers). Client-side: dedupe by `link`; drop trends matching the user's **muted words** (against `topic + displayName + category`).
- Row: rank number, `displayName` (2 lines), optional rich-text `description`, avatar stack of up to 3 `actors` (moderation-filtered: skip blur/filtered avatars), formatted `postCount` + "posts". Tapping navigates to the trend's `link` (a `/hashtag/...`, `/topic/...`, or search URL). Skeleton rows while loading; module hidden entirely on error/empty.
- `status: 'hot'` and `category` exist in the lexicon (category display names localized but currently unused).

### 1.11 Starter-pack search tab

**Behavior** (`state/queries/starter-pack-search.ts`, `SearchResults.tsx:744-862`, `components/StarterPackCard.tsx`):

- Endpoint `app.bsky.graph.searchStarterPacksV2` (`q`, `limit=25`, `cursor`), infinite, dedupe by URI.
- Card: starter-pack icon/gradient, name, "Starter pack by @handle", description, avatar row of sample profiles, joined-count. Tap → starter pack screen.
- Behind `SearchStarterPacksV2Enable` flag in the official app.

### 1.12 Hashtag screen

**Behavior** (`screens/Hashtag.tsx`; route `/hashtag/:tag` + optional `?author=`, `routes.ts:73`):

- Title: the tag with `#` (lowercased; cashtags `$TICKER` uppercased), middle-ellipsized at 24 chars; subtitle "From @author" when the author param is present.
- Two tabs, Top and Latest, each `searchPostsV2` with `query = #tag` (cashtags searched as `#$TICKER`) and `filters.author` when given; posts list with PTR, infinite scroll, footer error retry.
- Share button copies/shares `https://bsky.app/hashtag/{tag}?author=...`.
- Empty: "We couldn't find any results for that tag."; logged-out shows the sign-in gate.
- Entry points: tapping a hashtag facet in any post, and `bsky.app/hashtag/{tag}` deep links.

### 1.13 Topic screen

**Behavior** (`screens/Topic.tsx`; route `/topic/:topic`): same shape as Hashtag (Top/Latest tabs over `searchPostsV2` with the decoded topic as query, share button, empty "We couldn't find any results for that topic."), no author param. Trending topic links resolve here.

### 1.14 Profile post search (fixedParams)

**Behavior** (`view/screens/Profile/ProfileSearch.tsx` uses `SearchScreenShell` with `fixedParams={{author}}`, back nav button, placeholder "Search @handle's posts"): a profile-scoped search where the author filter is pinned and non-clearable; People/Feeds tabs hidden (author is a post-only filter).

---

## Part 2 — Gap Table

| # | Feature (spec §) | Android status | Android reference |
|---|------------------|----------------|-------------------|
| 1.1 | Shell with URL-modeled query/filters/tab, share search | **partial** — plain state in VM; no filters, no tab param, no share | `feature/search/SearchScreen.kt`, `SearchViewModel.kt` |
| 1.2 | Tabs Top/Latest/People/Feeds/StarterPacks + filter-aware hiding | **partial** — TOP/POSTS/PEOPLE/FEEDS; POSTS actually sends `sort=latest` (so Latest exists but is mislabeled); FEEDS tab ignores the query entirely (calls `getSuggestedFeeds`); no starter packs; no tab hiding | `SearchViewModel.kt:17,137-214` |
| 1.3 | searchPostsV2 + operator extraction + moderation + dedupe | **absent** — uses v1 `app.bsky.feed.searchPosts` via raw JsonElement parsing; no operators, no moderation filter, no dedupe, drops embeds/labels | `data/repository/SearchRepository.kt:97-120,220-250` |
| 1.4 | Advanced search dialog | **absent** | — |
| 1.5 | People search (typed, dedupe, follow button) | **partial** — raw JSON parse; no follow button in rows; pagination ok | `SearchRepository.kt:72-93`, `SearchScreen.kt:512-553` |
| 1.6 | Feeds search by query (`getPopularFeedGenerators?query=`) | **absent** — FEEDS tab returns suggested feeds regardless of query; typed `getPopularFeedGenerators` exists but takes no query | `SearchViewModel.kt:195-213`, `data/repository/FeedRepository.kt:639-646` |
| 1.7 | Detected-languages admonition | **absent** (requires v2) | — |
| 1.8 | Typeahead autocomplete + recent searches/profiles | **partial** — `searchActorsTypeahead` exists in repo but is **never called**; overlay shows trending instead; no history persistence | `SearchRepository.kt:48-68`, `SearchScreen.kt:137-174` |
| 1.9 | Explore modules (interest tabs, suggested users/feeds/starter packs, feed previews, saved-feed filtering, headers) | **partial** — flat discovery list: trends, `actor.getSuggestions` strip, 6 suggested feeds; no interest tabs, no interests/lang headers, no starter packs, no feed previews, no PTR, no saved-feed filtering | `SearchScreen.kt:176-249`, `SearchViewModel.kt:57-76` |
| 1.10 | Trending topics (dedupe, muted words, actors stack, hide setting, link nav) | **partial** — `unspecced.getTrends` via raw JSON; renders name+count+category; ignores `link`/`actors`/`description`; taps run a plain search; no muted-word filter, no hide setting | `SearchRepository.kt:166-187`, `SearchScreen.kt:423-465` |
| 1.11 | Starter-pack search | **absent** (typed client has `searchStarterPacksV2` + `getSuggestedStarterPacks` generated) | Petrel: `AppBskyGraphSearchStarterPacksV2.kt` |
| 1.12 | Hashtag screen | **absent** — `bsky.app/hashtag/*` deep link routes to plain Search and **drops the tag**; post hashtag facets not tappable to a tag screen | `navigation/DeepLinkHandler.kt:133`, `navigation/Routes.kt` |
| 1.13 | Topic screen | **absent** | — |
| 1.14 | Profile post search (fixed author) | **absent** | — |
| — | Typed-client migration of SearchRepository | **absent** — every call is raw `performRequest<JsonElement>` + hand-rolled JSON mapping | `SearchRepository.kt` (entire file) |

---

## Part 3 — Implementation Plan

**Goal:** Bring Catbird Android Search & Explore to functional parity with the official Bluesky app: searchPostsV2 with operators and advanced filters, Top/Latest/People/Feeds/Starter-pack tabs, typeahead + persistent recent searches, a modular Explore page, and Hashtag/Topic screens — all on the typed petrel-kotlin client.

**Architecture:** A rewritten `SearchRepository` built on petrel-kotlin generated endpoints feeds a tab-scoped `SearchViewModel` (per-tab paging state machines) and a new `ExploreViewModel`. A pure-Kotlin `SearchQueryParser` (`domain/search/`) mirrors social-app's tokenizer/operator-lifting so `q` + `SearchFilters` round-trip identically across the input, the advanced-filter sheet, and the API boundary. Recent searches/profiles persist in Room scoped by owner DID. Hashtag/Topic are thin screens over the same post-search pager.

**Tech Stack:** Kotlin 2.x, Jetpack Compose Material 3 (+ adaptive), Hilt, Room, petrel-kotlin typed client, Timber, WorkManager not required; JUnit4 + MockK + Robolectric, Compose UI tests.

**Spec:** Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/06-search.md`).

**Global Constraints:** Kotlin 2.x, 4-space indent, `kotlin.code.style=official`; Compose M3 + material3-adaptive; Hilt DI; Room for persistence; prefer petrel-kotlin typed client (`atProtoClient.app.bsky...` extensions); where custom headers are required (interests / Accept-Language), call `atProtoClient.networkService.performRequest<GeneratedOutput>(...)` with `parameters.toQueryItems()` — never hand-rolled `JsonElement` parsing; Timber logging; minSdk 26; Conventional Commits sealed via jj; MLS chat and nest-gateway auth code untouched.

Shared infra referenced (planned in `01-infra.md`, not here): **INFRA-1** PreferencesRepository — `val preferences: StateFlow<BskyPreferences>` (non-null, `LOGGED_OUT_DEFAULTS`) plus explicit mutators; there are **no per-field accessors**, so this area derives what it needs with `preferences.map { ... }`: interest tags (`it.interests`), saved feeds (`it.savedFeeds`, `SavedFeed(id, type: SavedFeedType, value, pinned)`), muted words (`it.moderationPrefs.mutedWords`) — **INFRA-2** ModerationEngine (`moderatePost(subject)` / `moderateProfile(...)`, read via `decision.ui(ModerationContext.CONTENT_LIST).filter`; signatures per 01-infra), **INFRA-3** Multi-account (per-DID scoping), **INFRA-4** PostShadowManager (optimistic like/repost state). Content languages are **not** INFRA-1: they are device-local, read from `SettingsRepository.contentLanguages` owned by 10-settings (as are `appLanguage`, `primaryLanguage`, and `trendingTopicsDisabled`).

Explore **interstitial content and the ProgressGuide (follow-10 guide)** are owned by **13-shell**; this doc plans only the Explore discovery modules it already owns (trending, suggested feeds, suggested accounts, starter packs).

---

### Task 1: SearchQueryParser — operator/filter engine

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/domain/search/SearchFilters.kt`
- Create: `app/src/main/kotlin/blue/catbird/domain/search/SearchQueryParser.kt`
- Test: `app/src/test/kotlin/blue/catbird/domain/search/SearchQueryParserTest.kt`

**Interfaces:**
- Produces:
```kotlin
data class SearchFilters(
    val author: String? = null, val mentions: String? = null,
    val domain: String? = null, val url: String? = null, val tag: String? = null,
    val excludeAuthor: String? = null, val excludeMentions: String? = null,
    val excludeDomain: String? = null, val excludeUrl: String? = null, val excludeTag: String? = null,
    val lang: String? = null, val since: String? = null, val until: String? = null,
    val replies: String? = null,   // "none" | "only"
    val media: Boolean = false, val video: Boolean = false,
    val following: Boolean = false, val fromMe: Boolean = false,
) {
    val activeCount: Int get() = /* count of non-null/true fields */
    val hasPostOnlyFilters: Boolean get() = activeCount > (if (lang != null) 1 else 0).let { activeCount - it } > 0 // any field other than lang
    fun isEmpty(): Boolean = activeCount == 0
}

object SearchQueryParser {
    fun tokenize(raw: String): List<String>
    fun extractFromMe(query: String): Pair<String, Boolean>            // (q without bare from:me, wasPresent)
    fun appendFromMe(query: String, fromMe: Boolean): String
    fun augment(query: String): String                                  // smart-quote normalization
    fun extractParams(query: String): ExtractedParams                   // lifts from:/mentions:/to:/domain:/url:/lang:/since:/until:/#tag
    fun buildV2Parameters(
        query: String, filters: SearchFilters, sort: String, cursor: String?, limit: Int = 25,
    ): AppBskyFeedSearchPostsV2Parameters                               // merged embedded + structured, allTime=true, latest→recent handled by caller passing "recent"
    fun serializeHistoryEntry(q: String, filters: SearchFilters): String   // plain string if no filters, else JSON {q, filters}
    fun parseHistoryEntry(stored: String): Pair<String, SearchFilters>     // tolerant of legacy plain strings / bad JSON
}
data class ExtractedParams(
    val q: String, val author: String? = null, val mentions: String? = null,
    val domain: String? = null, val url: String? = null, val lang: String? = null,
    val since: String? = null, val until: String? = null, val tags: List<String> = emptyList(),
)
```
- Consumes: `AppBskyFeedSearchPostsV2Parameters` from `blue.catbird.petrel.generated`.

**Depends on:** nothing.
**Size:** M

- [ ] Port `tokenizeQuery` faithfully: preserve `"quoted phrases"` and balanced `(a OR b)` groups as single tokens; port social-app's `__tests__/searchParams.test.ts` cases into `SearchQueryParserTest`.
- [ ] Implement `extractParams` per spec §1.3: singular params keep first value (`author ?:=`), tags accumulate, `since`/`until` require `^\d{4}-\d{2}-\d{2}` else stay in `q`, `from:me`/`to:me` stay in `q`, `@` stripped from handles, unknown operators pass through.
- [ ] Implement `buildV2Parameters`: union embedded + structured lists (dedupe, order-preserving); scalars prefer structured filter; date → `"${date}T00:00:00Z"` via `java.time.LocalDate` (invalid dates dropped); map `media→hasMedia`, `video→hasVideo`, `following→following`, `replies="none"→excludeReplies`, `"only"→repliesOnly`, `lang→languages=listOf(lang)`; call `appendFromMe(q, filters.fromMe)` for the final `query`.
- [ ] Implement history-entry serialization with `kotlinx.serialization.json` and lenient parse fallback to plain-term entries.
- [ ] Representative test:
```kotlin
@Test
fun `lifts operators and merges with structured filters`() {
    val params = SearchQueryParser.buildV2Parameters(
        query = "from:@alice.test cats #dogs since:2024-01-01",
        filters = SearchFilters(tag = "cats", media = true),
        sort = "top", cursor = null,
    )
    assertEquals("cats", params.query)
    assertEquals(listOf("alice.test"), params.authors?.map { it.toString() })
    assertEquals(listOf("dogs", "cats"), params.hashtags)
    assertEquals("2024-01-01T00:00:00Z", params.since)
    assertEquals(true, params.hasMedia)
    assertEquals(true, params.allTime)
}
```

### Task 2: SearchRepository migration to typed client + new endpoints

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/SearchRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/SearchModels.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/SearchRepositoryTest.kt`

**Interfaces:**
- Produces (replaces current interface; JSON mapping helpers deleted):
```kotlin
data class StarterPackItem(
    val uri: String, val cid: String, val name: String, val description: String?,
    val creatorHandle: String, val creatorDisplayName: String?,
    val sampleAvatarUrls: List<String>, val joinedCount: Int,
)
data class TrendingTopic(          // moved here from feature/search, upgraded
    val topic: String, val displayName: String, val link: String,
    val description: String?, val postCount: Int, val category: String?,
    val status: String?, val actorAvatarUrls: List<String>,
)

interface SearchRepository {
    suspend fun searchActorsTypeahead(query: String, limit: Int = 8): Result<List<TypeaheadProfile>>
    suspend fun searchActors(query: String, cursor: String? = null): Result<SearchResults<ProfileView>>
    suspend fun searchPosts(query: String, filters: SearchFilters, sort: String, cursor: String? = null): Result<PostSearchPage>
    suspend fun searchFeeds(query: String, cursor: String? = null): Result<SearchResults<FeedGenerator>>
    suspend fun searchStarterPacks(query: String, cursor: String? = null): Result<SearchResults<StarterPackItem>>
    suspend fun getTrends(limit: Int = 5): Result<List<TrendingTopic>>
    suspend fun getSuggestedFeeds(): Result<List<FeedGenerator>>
    suspend fun getSuggestedUsersForExplore(category: String?, limit: Int = 10): Result<List<ProfileView>>
    suspend fun getSuggestedStarterPacks(): Result<List<StarterPackItem>>
    suspend fun getProfiles(dids: List<String>): Result<List<ProfileView>>
}
data class PostSearchPage(
    val posts: List<FeedPost>, val cursor: String?, val hasMore: Boolean,
    val detectedQueryLanguages: List<String>,
)
```
- Consumes: `SearchQueryParser` (Task 1); Petrel generated: `AppBskyActorSearchActorsTypeahead`, `AppBskyActorSearchActors`, `AppBskyFeedSearchPostsV2`, `AppBskyUnspeccedGetPopularFeedGenerators` (with `query` param), `AppBskyGraphSearchStarterPacksV2`, `AppBskyUnspeccedGetTrends`, `AppBskyUnspeccedGetSuggestedFeeds`, `AppBskyUnspeccedGetSuggestedUsersForExplore`, `AppBskyUnspeccedGetSuggestedStarterPacks`, `AppBskyActorGetProfiles`; INFRA-1 `PreferencesRepository.preferences` (derive interest tags via `preferences.map { it.interests }`) for the `X-Bsky-Topics` header; `SettingsRepository.contentLanguages` (device-local, owned by 10-settings) for the `Accept-Language` header; existing `FeedPost` mapper from `FeedRepository` (extract shared `PostViewMapper` if not already shared — reuse the mapping used by `FeedRepository.mapFeedPage` so search posts get embeds/labels/viewer state, fixing the current lossy `toFeedPostDirect`).

**Depends on:** Task 1; INFRA-1 (`PreferencesRepository.preferences`); 10-settings `SettingsRepository.contentLanguages`.
**Size:** L

- [ ] Replace all `performRequest<JsonElement>` calls with typed extensions, e.g.:
```kotlin
override suspend fun searchPosts(query: String, filters: SearchFilters, sort: String, cursor: String?) = runCatching {
    val params = SearchQueryParser.buildV2Parameters(SearchQueryParser.augment(query), filters, sort, cursor)
    val response = atProtoClient.app.bsky.feed.searchPostsV2(params)
    val data = response.data ?: error("searchPostsV2 failed (code ${response.responseCode})")
    PostSearchPage(
        posts = data.posts.map { it.toFeedPost() }.distinctBy { it.uri },
        cursor = data.cursor, hasMore = data.cursor != null,
        detectedQueryLanguages = data.detectedQueryLanguages.orEmpty(),
    )
}
```
- [ ] For the four suggestion endpoints that need `X-Bsky-Topics` (comma-joined interest tags, read from INFRA-1 `preferencesRepository.preferences.value.interests`) and `Accept-Language` (comma-joined `settingsRepository.contentLanguages`, device-local, owned by 10-settings) headers, call through `performRequest` with the generated Output type and `parameters.toQueryItems()` (typed extensions hardcode headers):
```kotlin
private fun discoveryHeaders(): Map<String, String> = buildMap {
    put("Accept", "application/json")
    preferencesRepository.preferences.value.interests
        .takeIf { it.isNotEmpty() }?.let { put("X-Bsky-Topics", it.joinToString(",")) }
    settingsRepository.contentLanguages
        .takeIf { it.isNotEmpty() }?.let { put("Accept-Language", it.joinToString(",")) }
}

val response = atProtoClient.networkService.performRequest<AppBskyUnspeccedGetTrendsOutput>(
    method = "GET", endpoint = "app.bsky.unspecced.getTrends",
    queryItems = AppBskyUnspeccedGetTrendsParameters(limit = limit).toQueryItems(),
    headers = discoveryHeaders(),
)
```
- [ ] `getTrends`: dedupe by `link`; map `actors.take(3)` avatars; keep muted-word filtering in the ViewModel (derived there via `preferencesRepository.preferences.map { it.moderationPrefs.mutedWords }`).
- [ ] `searchFeeds`: `app.bsky.unspecced.getPopularFeedGenerators(query = query, cursor = cursor, limit = 25)` (extend `FeedRepository.getPopularFeedGenerators` call-shape or implement here; keep one implementation and delegate).
- [ ] `getSuggestedFeeds`: unspecced variant, limit 15; saved-feed exclusion done in ExploreViewModel from INFRA-1 `preferences.map { it.savedFeeds }`.
- [ ] Delete `toFeedPostDirect`/`toProfileView`/`toFeedGenerator` JSON helpers; move `TrendingTopic` out of `feature/search/SearchViewModel.kt` into `domain/model/SearchModels.kt` and fix imports.
- [ ] Representative test (MockK on `ATProtoClient` network layer or repository-level fake): assert `searchPosts` maps `detectedQueryLanguages`, dedupes by uri, and propagates non-2xx as failure:
```kotlin
@Test
fun `searchPosts surfaces detected languages and dedupes`() = runTest {
    coEvery { client.app.bsky.feed.searchPostsV2(any()) } returns
        ATProtoResponse(200, output(posts = listOf(post("at://a"), post("at://a"), post("at://b")),
            detectedQueryLanguages = listOf("ja")))
    val page = repo.searchPosts("こんにちは", SearchFilters(), sort = "top").getOrThrow()
    assertEquals(listOf("at://a", "at://b"), page.posts.map { it.uri })
    assertEquals(listOf("ja"), page.detectedQueryLanguages)
}
```

### Task 3: Recent searches & recent profiles persistence

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/local/entities/SearchHistoryEntity.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/local/dao/SearchHistoryDao.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/SearchHistoryRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/local/db/AppDatabase.kt` (register entities, bump version, add migration)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/SearchHistoryRepositoryTest.kt`

**Interfaces:**
```kotlin
@Entity(tableName = "search_history", primaryKeys = ["ownerDid", "serialized"])
data class SearchHistoryEntity(
    val ownerDid: String,
    val serialized: String,       // SearchQueryParser.serializeHistoryEntry output
    val updatedAt: Long,
)
@Entity(tableName = "search_recent_profiles", primaryKeys = ["ownerDid", "did"])
data class RecentProfileEntity(val ownerDid: String, val did: String, val updatedAt: Long)

@Dao interface SearchHistoryDao {
    @Query("SELECT * FROM search_history WHERE ownerDid = :ownerDid ORDER BY updatedAt DESC LIMIT 6")
    fun observeTerms(ownerDid: String): Flow<List<SearchHistoryEntity>>
    @Upsert suspend fun upsertTerm(entity: SearchHistoryEntity)
    @Query("DELETE FROM search_history WHERE ownerDid = :ownerDid AND serialized = :serialized")
    suspend fun deleteTerm(ownerDid: String, serialized: String)
    @Query("DELETE FROM search_history WHERE ownerDid = :ownerDid AND serialized NOT IN (SELECT serialized FROM search_history WHERE ownerDid = :ownerDid ORDER BY updatedAt DESC LIMIT 6)")
    suspend fun trimTerms(ownerDid: String)
    // mirror observe/upsert/delete/trim(10) for RecentProfileEntity
}

@Singleton class SearchHistoryRepository @Inject constructor(
    private val dao: SearchHistoryDao, private val sessionManager: SessionManager,
) {
    fun observeTermHistory(): Flow<List<Pair<String, SearchFilters>>>   // parsed, MRU-first
    suspend fun recordSearch(q: String, filters: SearchFilters)
    suspend fun removeSearch(q: String, filters: SearchFilters)
    fun observeRecentProfileDids(): Flow<List<String>>
    suspend fun recordProfile(did: String)
    suspend fun removeProfile(did: String)
}
```

**Depends on:** Task 1; INFRA-3 (ownerDid comes from active session; single-account fallback: current `SessionManager` DID).
**Size:** S

- [ ] Add entities + DAO, register in `AppDatabase`, write the additive Room migration (new tables only).
- [ ] `recordSearch`: upsert with `updatedAt = System.currentTimeMillis()` then `trimTerms` (cap 6); `recordProfile` cap 10.
- [ ] Representative test (Robolectric in-memory Room):
```kotlin
@Test
fun `history caps at six entries, MRU first, dedupes on serialized form`() = runTest {
    repeat(8) { repo.recordSearch("query$it", SearchFilters()) }
    repo.recordSearch("query3", SearchFilters())   // bump existing
    val terms = repo.observeTermHistory().first().map { it.first }
    assertEquals(6, terms.size)
    assertEquals("query3", terms.first())
}
```

### Task 4: SearchViewModel rework — tabs, paging, filters, history, typeahead

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/search/SearchViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/search/SearchViewModelTest.kt`

**Interfaces:**
```kotlin
enum class SearchTab { TOP, LATEST, PEOPLE, FEEDS, STARTER_PACKS }

data class TabPage<T>(
    val items: List<T> = emptyList(), val cursor: String? = null,
    val hasMore: Boolean = false, val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false, val error: String? = null, val isFetched: Boolean = false,
)
data class SearchUiState(
    val query: String = "",                    // committed query (drives results)
    val inputText: String = "",                // live input text (drives typeahead)
    val filters: SearchFilters = SearchFilters(),
    val selectedTab: SearchTab = SearchTab.TOP,
    val visibleTabs: List<SearchTab>,          // hides PEOPLE/FEEDS/STARTER_PACKS under post-only filters
    val topPosts: TabPage<FeedPost>, val latestPosts: TabPage<FeedPost>,
    val people: TabPage<ProfileView>, val feeds: TabPage<FeedGenerator>,
    val starterPacks: TabPage<StarterPackItem>,
    val typeahead: List<TypeaheadProfile> = emptyList(), val isTypeaheadLoading: Boolean = false,
    val termHistory: List<Pair<String, SearchFilters>> = emptyList(),
    val recentProfiles: List<ProfileView> = emptyList(),
    val detectedLanguages: List<String> = emptyList(),
    val showResults: Boolean,                  // query.isNotEmpty() || !filters.isEmpty()
)

@HiltViewModel class SearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val historyRepository: SearchHistoryRepository,
    private val moderationEngine: ModerationEngine,        // INFRA-2
    private val postShadowManager: PostShadowManager,      // INFRA-4
    savedStateHandle: SavedStateHandle,                    // initialQuery / initialTab / fixedAuthor from route args
) : ViewModel() {
    fun updateInput(text: String)          // typeahead only (250ms debounce, no result fetch)
    fun submitSearch(text: String = inputText, filters: SearchFilters = current) // commits, records history, resets pages
    fun applyFilters(filters: SearchFilters)
    fun setLanguageFilter(code: String)
    fun selectTab(tab: SearchTab)
    fun loadMore()
    fun refresh()
    fun clearSearch()
    fun onHistoryTermClick(entry: Pair<String, SearchFilters>)
    fun onProfileVisited(did: String)      // records recent profile
    fun removeHistoryTerm(entry: Pair<String, SearchFilters>)
    fun removeRecentProfile(did: String)
    fun buildShareUrl(): String            // https://bsky.app/search?q=...&filterParams
}
```
- Consumes: Tasks 1–3, INFRA-2, INFRA-4.

**Depends on:** Tasks 1, 2, 3; INFRA-2, INFRA-4 (may land with pass-through stubs behind interfaces if infra lands later).
**Size:** L

- [ ] Split live input from committed query: results fetch **only on submit** (IME action / history tap / trend tap / hashtag nav), matching official behavior; drop the current 400 ms search-as-you-type of full results; run typeahead (`searchActorsTypeahead`, debounce 250 ms, min 1 char) against `inputText`.
- [ ] Per-tab lazy fetch: switching tabs fetches that tab's first page only if `!isFetched`; keep other tabs' results (official pager keeps pages mounted).
- [ ] TOP → `searchPosts(sort="top")`, LATEST → `sort="recent"`, PEOPLE → `searchActors`, FEEDS → `searchFeeds(query)`, STARTER_PACKS → `searchStarterPacks`.
- [ ] `visibleTabs`: when `filters.hasPostOnlyFilters || filters.fromMe`, only TOP/LATEST; clamp `selectedTab` when it becomes hidden.
- [ ] Moderation: after each post page, drop posts where `moderationEngine.moderatePost(subject).ui(ModerationContext.CONTENT_LIST).filter` is true (signatures per 01-infra) — **unless** query/filters target a specific user (`author != null || fromMe || query contains from: operator`); people pages dedupe by did; post pages dedupe by uri across accumulated list.
- [ ] Pipe accumulated post lists through `postShadowManager` so like/repost state stays consistent across screens.
- [ ] `detectedLanguages` from the first page of the active post tab; cleared on new search; exposed only when `filters.lang` is not already one of them.
- [ ] `submitSearch` records history via `historyRepository.recordSearch`; hydrate `recentProfiles` by `getProfiles(observeRecentProfileDids())`.
- [ ] Support `fixedAuthor` (from Profile search route): merged into every `filters` emission, non-clearable, hides People/Feeds tabs, skips history recording.
- [ ] Representative test:
```kotlin
@Test
fun `post-only filter hides people and feeds tabs and clamps selection`() = runTest {
    vm.submitSearch("cats")
    vm.selectTab(SearchTab.PEOPLE)
    vm.applyFilters(SearchFilters(media = true))
    val state = vm.uiState.value
    assertEquals(listOf(SearchTab.TOP, SearchTab.LATEST), state.visibleTabs)
    assertEquals(SearchTab.TOP, state.selectedTab)
}
```

### Task 5: SearchScreen UI rework — tabs, overlay, history, empty/error states

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/search/SearchScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/search/SearchHistoryList.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/search/SearchResultLists.kt` (post/people/feed/starter-pack tab lists + shared `SearchEmptyState`/`SearchErrorState` composables)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (`SEARCH = "search?q={q}&tab={tab}"`, builder `fun search(q: String? = null, tab: String? = null)`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (route args → `SavedStateHandle`)
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/search/SearchScreenTest.kt`

**Interfaces:**
- Consumes: `SearchViewModel` (Task 4). Produces composables:
```kotlin
@Composable fun SearchScreen(
    onPostClick: (String) -> Unit, onAuthorClick: (String) -> Unit,
    onFeedClick: (String) -> Unit, onStarterPackClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
)
@Composable fun SearchHistoryList(
    terms: List<Pair<String, SearchFilters>>, profiles: List<ProfileView>,
    onTermClick: (Pair<String, SearchFilters>) -> Unit, onTermRemove: (Pair<String, SearchFilters>) -> Unit,
    onProfileClick: (ProfileView) -> Unit, onProfileRemove: (ProfileView) -> Unit,
)
```

**Depends on:** Task 4.
**Size:** L

- [ ] Keep M3 `SearchBar`; overlay content: empty input → `SearchHistoryList` ("Recent searches" header, 5 term rows with "+N filters" badge and X-remove, horizontal recent-profile avatars with remove); non-empty input → "Search for “{text}”" row + typeahead profile cards.
- [ ] Tab row from `visibleTabs` with labels Top / Latest / People / Feeds / Starter packs; per-tab content from `SearchResultLists` with infinite scroll (existing snapshotFlow pattern), PTR via `PullToRefreshBox`, footer spinner.
- [ ] People rows gain a Follow/Following button wired to `ProfileRepository.followUser`/`unfollowUser` with optimistic toggle.
- [ ] Empty state per spec §1.3 text (filter-aware variants); error state distinguishes retryable ("…Please try again in a few minutes.") using a `isRetryable(Throwable)` check on IO/HTTP-5xx, with error detail line and Retry button.
- [ ] Toolbar actions when results are showing: filter icon (opens Task 6 sheet; disabled on PEOPLE/FEEDS/STARTER_PACKS) with active-count badge, and share icon → `viewModel.buildShareUrl()` into the system clipboard + snackbar "Copied link to clipboard".
- [ ] Post text: render hashtag facets tappable → `onHashtagClick(tag)` (route added in Task 8); reuse existing `PostCard` facet handling if present, else add a text-click hook.
- [ ] Representative Compose test:
```kotlin
@Test
fun searchHistory_showsFilterBadge_andRemoves() {
    composeRule.setContent {
        SearchHistoryList(
            terms = listOf("cats" to SearchFilters(media = true, lang = "en")),
            profiles = emptyList(), onTermClick = {}, onTermRemove = { removed = it },
            onProfileClick = {}, onProfileRemove = {},
        )
    }
    composeRule.onNodeWithText("+2 filters").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Remove cats").performClick()
    assertNotNull(removed)
}
```

### Task 6: Advanced search filter sheet

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/search/AdvancedSearchSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/search/AdvancedSearchState.kt` (parse/serialize, pure Kotlin)
- Test: `app/src/test/kotlin/blue/catbird/feature/search/AdvancedSearchStateTest.kt`

**Interfaces:**
```kotlin
data class AdvancedSearchState(
    val query: String, val exactPhrase: String, val negatedWords: String,
    val language: String?, val replies: RepliesFilter, val media: MediaFilter,
    val from: FromFilter, val since: String?, val until: String?,
    val filterRows: List<FilterRow>,
) {
    companion object { fun parse(q: String, filters: SearchFilters): AdvancedSearchState }
    fun serialize(): Pair<String, SearchFilters>
}
enum class RepliesFilter { ALL, NONE, ONLY }
enum class MediaFilter { ALL, MEDIA, VIDEO }
enum class FromFilter { ANYONE, FOLLOWING, ME }
data class FilterRow(val id: Int, val field: FilterField, val mode: FilterMode, val value: String)
enum class FilterField { AUTHORS, MENTIONS, DOMAINS, URLS, TAGS }
enum class FilterMode { INCLUDE, EXCLUDE }

@Composable fun AdvancedSearchSheet(
    q: String, filters: SearchFilters,
    onSubmit: (q: String, filters: SearchFilters) -> Unit, onDismiss: () -> Unit,
    typeahead: suspend (String) -> List<TypeaheadProfile>,   // handle fields
)
```
- Consumes: `SearchQueryParser` (Task 1), `SearchRepository.searchActorsTypeahead` (Task 2).

**Depends on:** Tasks 1, 2; UI hook-in via Task 5.
**Size:** M

- [ ] `parse`: port `parseAdvancedSearch` (spec §1.4) — lift operators into include rows (merge/dedupe values), quoted phrase → exactPhrase only when quote-free, `-word` → negatedWords only for simple words, `from:me` or `filters.fromMe` → `FromFilter.ME`, dates validated `YYYY-MM-DD`.
- [ ] `serialize`: port `serializeAdvancedSearch` — rebuild `q` (query + quoted phrase + `-` words), strip `@`/`#` markers, merge same field+mode rows into one space-joined deduped value, map enums back onto `SearchFilters`, re-extract a typed `from:me` and promote it.
- [ ] UI: `ModalBottomSheet` with text fields (all words / exact phrase / none of these words), language dropdown (over `AppLocales.ALL_LANGUAGES`, provided by 10-settings), segmented buttons for replies/media/from, two `DatePicker`-backed clearable date fields, dynamic filter rows with field dropdown, include/exclude toggle, value field (handle fields show typeahead dropdown on last token), add/remove row buttons; Apply calls `onSubmit(state.serialize())`.
- [ ] Representative test:
```kotlin
@Test
fun `parse and serialize round-trip`() {
    val parsed = AdvancedSearchState.parse("from:@alice \"hello world\" -spam #cats", SearchFilters())
    assertEquals("hello world", parsed.exactPhrase)
    assertEquals("spam", parsed.negatedWords)
    val (q, filters) = parsed.serialize()
    assertEquals("\"hello world\" -spam", q)
    assertEquals("alice", filters.author)
    assertEquals("cats", filters.tag)
}
```

### Task 7: Explore page — modular discovery

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/search/explore/ExploreViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/search/explore/ExploreContent.kt` (module composables: `TrendingTopicsModule`, `SuggestedFeedsModule`, `SuggestedAccountsModule`, `SuggestedStarterPacksModule`)
- Modify: `app/src/main/kotlin/blue/catbird/feature/search/SearchScreen.kt` (empty-query state renders `ExploreContent`)
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (consume `trendingTopicsDisabled: Boolean` + `observeTrendingTopicsDisabled()`; the key and its settings toggle row are owned by 10-settings — add the key here only if 10-settings has not landed yet, using that exact name)
- Test: `app/src/test/kotlin/blue/catbird/feature/search/explore/ExploreViewModelTest.kt`

**Interfaces:**
```kotlin
sealed interface ModuleState<out T> {
    data object Loading : ModuleState<Nothing>
    data class Error(val message: String, val detail: String?) : ModuleState<Nothing>
    data class Loaded<T>(val value: T) : ModuleState<T>
}
data class ExploreUiState(
    val trending: ModuleState<List<TrendingTopic>>, val trendingHidden: Boolean,
    val suggestedFeeds: ModuleState<List<FeedGenerator>>, val feedsExpanded: Boolean,
    val interests: List<String>, val selectedInterest: String?,      // null = "For You"
    val suggestedUsers: ModuleState<List<ProfileView>>,
    val starterPacks: ModuleState<List<StarterPackItem>>,
    val isRefreshing: Boolean,
)
@HiltViewModel class ExploreViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    private val preferencesRepository: PreferencesRepository,   // INFRA-1
    private val settingsRepository: SettingsRepository,          // device-local: contentLanguages, trendingTopicsDisabled (10-settings)
) : ViewModel() {
    // Derived from INFRA-1 (no per-field accessors on PreferencesRepository):
    //   val savedFeedValues = preferencesRepository.preferences.map { p -> p.savedFeeds.map { it.value }.toSet() }
    //   val interestTags    = preferencesRepository.preferences.map { it.interests }
    //   val mutedWords      = preferencesRepository.preferences.map { it.moderationPrefs.mutedWords }
    fun selectInterest(interest: String?)
    fun expandFeeds()
    fun refresh()
    fun hideTrending()
    fun onFollowClick(profile: ProfileView)
}
```
- Consumes: Task 2 repository; INFRA-1 `PreferencesRepository.preferences` only — interests, saved feeds, and muted words are derived with `preferences.map { ... }` over `BskyPreferences` (`interests: List<String>`, `savedFeeds: List<SavedFeed>` with `SavedFeed(id, type: SavedFeedType, value, pinned)`, `moderationPrefs.mutedWords: List<MutedWord>`; signatures per 01-infra); 10-settings `SettingsRepository` for device-local `contentLanguages` / `trendingTopicsDisabled`; INFRA-2 (avatar moderation on trends — optional pass-through).

**Depends on:** Task 2; INFRA-1; 10-settings (`SettingsRepository` language + trending keys); INFRA-2 (soft — trend actor avatars only).
**Size:** L

> Scope note: Explore **interstitial content and the ProgressGuide (follow-10 guide)** are owned by 13-shell — this task builds only the discovery modules listed below and leaves those seams to 13-shell.

- [ ] Module order in one LazyColumn: Trending → Discover feeds → Suggested accounts → Starter Packs (feed previews and live-events banner deliberately deferred — see Risks/Open questions).
- [ ] Trending: hidden when `settingsRepository.observeTrendingTopicsDisabled()` is true; header ellipsis menu → confirm dialog → `hideTrending()` (sets `settingsRepository.trendingTopicsDisabled = true`); rows show rank, displayName, description, avatar stack (Coil, 3 avatars), formatted post count; filter out trends whose `"$topic $displayName $category"` matches any `MutedWord.value` from `preferencesRepository.preferences.map { it.moderationPrefs.mutedWords }`; tap parses `link`: `/hashtag/{tag}` → hashtag route, `/topic/{topic}` → topic route, else submit as search query.
- [ ] Suggested feeds: exclude feeds whose uri is already saved — `preferencesRepository.preferences.map { p -> p.savedFeeds.filter { it.type == SavedFeedType.FEED }.map { it.value }.toSet() }`; show first 6 + "Load more suggested feeds" row toggling `feedsExpanded`; header search button focuses the search input (state hoist to SearchScreen) — condensed into one wiring step with suggested-accounts' equivalent (`tab=user`).
- [ ] Suggested accounts: interest tab bar — `"For You"` (null) + interests ordered by the account's own tags (`preferences.map { it.interests }`) then a popular-interests constant list (port `popularInterests` from `social-app/src/lib/interests.ts`); on selection refetch `getSuggestedUsersForExplore(category)`; drop already-followed actors, dedupe by did; For You shows 5; per-interest empty state text; Follow button per row.
- [ ] Starter packs: 3 skeletons while loading; section removed (not error card) on error/empty; card per Task 10's `StarterPackCard`.
- [ ] `refresh()` re-runs all four modules in parallel (`async` + `awaitAll`), sets `isRefreshing` for PTR.
- [ ] Module errors → inline error card with message + detail, other modules unaffected.
- [ ] Representative test:
```kotlin
@Test
fun `saved feeds are excluded from suggested feeds module`() = runTest {
    coEvery { searchRepository.getSuggestedFeeds() } returns Result.success(listOf(feed("at://f1"), feed("at://f2")))
    every { preferencesRepository.preferences } returns MutableStateFlow(
        PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
            savedFeeds = listOf(SavedFeed(id = "3l6", type = SavedFeedType.FEED, value = "at://f1", pinned = true)),
        ),
    )
    val loaded = vm.uiState.first { it.suggestedFeeds is ModuleState.Loaded }
    assertEquals(listOf("at://f2"), (loaded.suggestedFeeds as ModuleState.Loaded).value.map { it.uri })
}
```

### Task 8: Hashtag & Topic screens, routes, deep links, facet taps

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/search/tag/TagFeedScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/search/tag/TagFeedViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/DeepLinkHandler.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/search/tag/TagFeedViewModelTest.kt`, `app/src/test/kotlin/blue/catbird/navigation/DeepLinkHandlerTest.kt`

**Interfaces:**
```kotlin
// Routes.kt additions
const val HASHTAG = "hashtag/{tag}?author={author}"
const val TOPIC = "topic/{topic}"
fun hashtag(tag: String, author: String? = null): String
fun topic(topic: String): String

enum class TagSort { TOP, LATEST }
data class TagFeedUiState(
    val title: String,                 // "#tag" lowercased / "$CASHTAG" uppercased / topic text
    val subtitle: String?,             // "From @author"
    val sort: TagSort,
    val page: TabPage<FeedPost>,
)
@HiltViewModel class TagFeedViewModel @Inject constructor(
    private val searchRepository: SearchRepository, savedStateHandle: SavedStateHandle,
) : ViewModel() {
    fun selectSort(sort: TagSort); fun loadMore(); fun refresh()
    fun buildShareUrl(): String        // https://bsky.app/hashtag/{tag}?author= | /topic/{topic}
}
```
- Consumes: Task 2 (`searchPosts` with `SearchFilters(author = author)`).

**Depends on:** Tasks 1, 2.
**Size:** M

- [ ] One screen serves both routes (mode from `SavedStateHandle`): hashtag mode builds query `#tag` (cashtag `$X` → query `#$X`, title uppercased, hashtag title lowercased, middle-ellipsize at 24 chars); topic mode uses the decoded topic string as the query.
- [ ] Top/Latest as a `SecondaryTabRow`; posts via `searchPosts(query, filters, sort = if (LATEST) "recent" else "top")`; PTR, infinite scroll, footer retry; empty texts "We couldn't find any results for that tag." / "…for that topic."
- [ ] Share action → system share sheet with `buildShareUrl()`.
- [ ] Deep links: `bsky.app/hashtag/{tag}` → `Routes.hashtag(tag, uri.getQueryParameter("author"))` (replacing the current drop-to-SEARCH at `DeepLinkHandler.kt:133`); add `bsky.app/topic/{topic}`; add `bsky.app/search?q=` → `Routes.search(q)`.
- [ ] Wire `onHashtagClick` from SearchScreen (Task 5) and existing post rendering (PostCard facet taps) to `Routes.hashtag(tag)`.
- [ ] Representative test:
```kotlin
@Test
fun `hashtag deep link preserves tag and author`() {
    val result = handler.handle(Uri.parse("https://bsky.app/hashtag/kotlin?author=alice.test"))
    assertEquals("hashtag/kotlin?author=alice.test", result.route)
}
```

### Task 9: Detected-languages admonition

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/search/DetectedLanguagesBanner.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/search/SearchScreen.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/search/DetectedLanguagesBannerTest.kt` (Robolectric compose)

**Interfaces:**
```kotlin
@Composable fun DetectedLanguagesBanner(
    languageCodes: List<String>,           // from SearchUiState.detectedLanguages
    currentLangFilter: String?,
    onSelectLanguage: (String) -> Unit,    // -> viewModel.setLanguageFilter
)
```

**Depends on:** Tasks 2, 4, 5.
**Size:** S

- [ ] Render nothing when list empty or `currentLangFilter` already among codes; otherwise a tip card "Are you searching for posts in {Lang}?" with each display name (`java.util.Locale(code).getDisplayLanguage(appLocale)`) as a tappable link; 2 names joined with "or", 3+ comma list.
- [ ] Show only on TOP/LATEST tabs, between search bar and tab row.
- [ ] Test: given codes `["ja"]` and no filter, tapping "Japanese" invokes callback with `"ja"`; given filter `"ja"`, banner is absent.

### Task 10: Starter-pack cards & results tab

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/components/StarterPackCard.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/search/SearchResultLists.kt` (STARTER_PACKS tab list)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (`STARTER_PACK = "starter_pack/{uri}"` placeholder route → opens in browser `https://bsky.app/starter-pack/...` until a native screen exists elsewhere)
- Test: `app/src/test/kotlin/blue/catbird/ui/components/StarterPackCardTest.kt`

**Interfaces:**
```kotlin
@Composable fun StarterPackCard(pack: StarterPackItem, onClick: (StarterPackItem) -> Unit)
@Composable fun StarterPackCardSkeleton()
```
- Consumes: `StarterPackItem` (Task 2).

**Depends on:** Tasks 2, 4, 5 (tab plumbing exists from Task 4/5; this task supplies content). Explore (Task 7) reuses the card.
**Size:** S

- [ ] Card: starter-pack icon, name (titleMedium), "Starter pack by @{creatorHandle}", 2-line description, overlapping avatar row from `sampleAvatarUrls` (Coil), "{joinedCount} joined" caption when > 0.
- [ ] STARTER_PACKS tab list mirrors the other tabs (PTR, infinite scroll, empty/error states).
- [ ] Test: card renders name, byline, and joined count; skeleton has no text nodes.

### Task 11: Profile post search entry (fixedParams)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (`PROFILE_SEARCH = "profile/{did}/search"`, builder)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt` (toolbar search action → route)
- Test: extend `app/src/test/kotlin/blue/catbird/feature/search/SearchViewModelTest.kt`

**Interfaces:** `SearchScreen` reused with `SavedStateHandle["fixedAuthor"] = did`; placeholder "Search this account's posts"; back nav button instead of tab-root behavior.

**Depends on:** Tasks 4, 5.
**Size:** S

- [ ] Nav route passes `fixedAuthor`; SearchViewModel (already supporting it from Task 4) pins `filters.author`, hides People/Feeds/Starter-pack tabs, suppresses history and the recent-searches overlay.
- [ ] Test: with `fixedAuthor` set, `applyFilters(SearchFilters())` still yields `filters.author == did` and `visibleTabs == [TOP, LATEST]`.

---

### Dependency order

```
Task 1 (parser) ─┬─> Task 2 (repo, +INFRA-1, +10-settings) ─┬─> Task 4 (VM, +Task 3, INFRA-2/4) ─> Task 5 (UI) ─┬─> Task 6 (advanced sheet)
                 │                                          │                                                   ├─> Task 9 (detected langs)
                 │                                          ├─> Task 7 (Explore, +INFRA-1, +10-settings)         ├─> Task 10 (starter packs)
                 │                                          └─> Task 8 (hashtag/topic)                           └─> Task 11 (profile search)
Task 3 (history, +INFRA-3) ───────────────────────────────────^
```
Parallelizable: {1, 3} first; then 2; then {4, 8} ; then {5, 7}; then {6, 9, 10, 11}.

**Total size:** 4 L + 3 M + 4 S ≈ 4–6 focused engineering weeks single-threaded; roughly halves with two parallel agents (repository/domain track vs UI track after Task 4).

### Risks

1. **`searchPostsV2` availability through the nest gateway.** The typed lexicon exists in Petrel, but the Android client routes XRPC through nest; if the gateway allowlist or the appview doesn't serve v2 yet, Tasks 2/8/9 degrade. Mitigation: repository falls back to `app.bsky.feed.searchPosts` (v1 singular params, no excludes/detected languages) behind one function; verify with a live call before Task 4.
2. **INFRA-1/2/4 and 10-settings sequencing.** Task 2 needs the interests header (INFRA-1 `preferences.map { it.interests }`) and the `Accept-Language` header (10-settings `SettingsRepository.contentLanguages`); Task 4 needs moderation + shadow state. Mitigation: inject via interfaces with safe defaults (`LOGGED_OUT_DEFAULTS` preferences → empty interests, empty content languages → header omitted, pass-through moderation) so search lands independently and tightens when infra and 10-settings merge.
3. **Header injection on typed calls.** Generated extensions hardcode headers; the `performRequest`-with-`toQueryItems()` escape hatch is load-bearing for the four suggestion endpoints — if `toQueryItems()` visibility or the response envelope changes in a Petrel regen, these calls break silently. Cover with repository unit tests that assert query-item shape.
4. **Room migration** (Task 3) bumps `AppDatabase` version; coordinate the version number with any other parity area adding tables in the same release to avoid conflicting migrations.
5. **Feed previews module deferred.** The official Explore's inline feed previews (per-feed `getFeed` pages with sticky headers) are the heaviest module; deferring keeps this area shippable but leaves a visible Explore difference.

### Open questions (need Josh)

- Starter-pack **destination**: no native starter-pack screen exists on Android and none is planned in this area — is opening `https://bsky.app/starter-pack/...` in a browser acceptable until a Lists/StarterPack area owns a native screen?
- Should the deferred **feed-previews** Explore module be added as a follow-up task in this area or owned by the Feeds area? (The live-events banner / interests NUX card are **not** open here: the NUX announcement framework, ProgressGuide, and Explore interstitials are owned by 13-shell.)
- Trending gating: the official app checks a server-driven `trendingBetaEnabled` service config. `ServiceConfigRepository` (`app.bsky.unspecced.getConfig`) is owned by **13-shell**; until it lands, OK to treat trending as always-enabled (user can hide it via `trendingTopicsDisabled`) and add the server gate as a one-line check afterwards?
