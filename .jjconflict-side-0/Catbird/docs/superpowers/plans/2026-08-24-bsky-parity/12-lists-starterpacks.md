# Area 12 — Lists & Starter Packs

Parity spec + implementation plan for user lists (curation lists, moderation lists, reference lists) and starter packs, matching the official Bluesky app (`social-app`).

---

## Part 1 — Feature Spec

### A. Lists

#### A1. My Lists screen (curation lists)
- **Behavior:** "Lists" screen lists the signed-in user's **curatelists only** (purpose `app.bsky.graph.defs#curatelist`), fetched by accumulating all pages of `app.bsky.graph.getLists` for the current DID. Header has a "New" button that opens the create dialog; creation is **gated on verified email**. On successful create, navigates straight to the new list's detail screen.
- **Edge cases:** referencelists (starter-pack backing lists) and modlists are filtered out; empty state shows a "you have no lists" placeholder; the pinned state of each list is not shown here.
- **Endpoints:** `app.bsky.graph.getLists`.
- **Source:** `social-app/src/view/screens/Lists.tsx`, `src/state/queries/my-lists.ts` (filter `curate`), `src/view/com/lists/MyLists.tsx`.
- **Acceptance:** Only curatelists render; New → create dialog → navigate to detail; email-unverified users are blocked with instructions.

#### A2. Moderation Lists screen (modlists incl. subscriptions)
- **Behavior:** Separate screen (reached from Moderation settings) that shows **modlists you created PLUS modlists you subscribed to**: union of `getLists(me)`, `app.bsky.graph.getListMutes`, and `app.bsky.graph.getListBlocks`, deduped by uri, filtered to purpose `#modlist`. Same "New" button (dialog pre-set to modlist purpose).
- **Endpoints:** `app.bsky.graph.getLists`, `app.bsky.graph.getListMutes`, `app.bsky.graph.getListBlocks`.
- **Source:** `src/view/screens/ModerationModlists.tsx`, `src/state/queries/my-lists.ts` (filter `mod`).
- **Acceptance:** A mute-list subscribed from another account's list appears here; a curatelist never does.

#### A3. List detail screen (`/profile/:name/lists/:rkey`)
- **Behavior:** Resolves handle → at-uri (`at://{did}/app.bsky.graph.list/{rkey}`), loads `getList(limit=1)` for the ListView, then branches on purpose:
  - **Curatelist:** pager with two tabs — **Posts** (the list feed via `app.bsky.feed.getListFeed`, with "add people to your list to see posts" empty state offering the add-member dialog to owners) and **People** (paginated members via `getList` items). Compose FAB present.
  - **Modlist:** single "About" layout (description + members), no Posts tab, no compose FAB.
  - Header: list avatar, name, creator handle link, purpose label, description as rich text (facets).
- **Moderation/hiding:** `ModerationEngine.moderateUserList` (INFRA-2, signature per 01-infra) drives a content-view Hider. If the list carries the `!hide` label or the creator is blocked/blocking, a **ListHiddenScreen** replaces content: title "Creator has been blocked" or "List has been hidden", with buttons: *Remove from saved feeds* (if pinned/saved), *Show anyway* (owner only), *Unsubscribe from list* (if muted/blocked viewer state), *Go Back*.
- **Errors:** resolve failure and load failure each render a dedicated error screen with back button.
- **Endpoints:** `app.bsky.graph.getList`, `app.bsky.feed.getListFeed`, `com.atproto.identity.resolveHandle` (via resolve-uri).
- **Source:** `src/screens/ProfileList/index.tsx`, `FeedSection.tsx`, `AboutSection.tsx`, `src/screens/List/ListHiddenScreen.tsx`.
- **Acceptance:** Curate lists show Posts+People; mod lists show About only; `!hide`-labeled list shows hidden screen with owner override.

#### A4. Pin list to feeds (curatelist only)
- **Behavior:** Header button "Pin to home"/"Unpin" toggles the list in **savedFeeds v2 preferences**: if not saved, adds `{type:'list', value: list.uri, pinned:true}`; if saved, flips `pinned`. Overflow menu additionally offers "Remove from my feeds" when a saved-feed config exists. Toasts on success/error. Deleting a list also removes its saved-feed entry.
- **Endpoints:** `app.bsky.actor.getPreferences` / `putPreferences` (savedFeedsPrefV2) — never called directly: go through INFRA-1's plural saved-feeds mutators `addSavedFeeds`/`updateSavedFeeds`/`removeSavedFeeds` and the `SavedFeed`/`SavedFeedType` types owned by 01 Task 12.
- **Source:** `src/screens/ProfileList/components/Header.tsx` (onTogglePinned), `MoreOptionsMenu.tsx` (onRemoveFromSavedFeeds, onUnpinModList).
- **Acceptance:** Pinned list appears in home feed pager; unpin removes it; state survives restart (server-synced).

#### A5. Mod list subscription — mute list / block list
- **Behavior:** On a modlist you don't own and aren't subscribed to, a **Subscribe** button opens a menu: *Mute accounts* or *Block accounts*, each behind a confirmation prompt explaining that muting is private / blocking is public. Mute calls appview `app.bsky.graph.muteActorList`; block creates an `app.bsky.graph.listblock` record on the PDS. After mutating, the app polls `getList` (5 tries × 1 s) until `viewer.muted` / `viewer.blocked` reflects the change, then refetches. When subscribed, header shows *Unmute* / *Unblock*; overflow menu also exposes unsubscribe for curatelists that somehow carry viewer mute/block state.
- **Endpoints:** `app.bsky.graph.muteActorList`, `app.bsky.graph.unmuteActorList`, `app.bsky.graph.listblock` record create/delete (viewer.blocked holds the listblock record uri), `app.bsky.graph.getList` (readiness poll).
- **Source:** `src/screens/ProfileList/components/SubscribeMenu.tsx`, `src/state/queries/list.ts` (useListMuteMutation/useListBlockMutation), `Header.tsx`.
- **Acceptance:** Muting a list hides its members' posts everywhere (via INFRA-2 moderation opts); unblock deletes the listblock record; viewer state round-trips.

#### A6. Create / edit list
- **Behavior:** One dialog for create and edit. Fields: **name** (required, ≤64 chars), **description** (≤300, facets auto-detected), **avatar** image (pick, crop, upload as blob; removable). Purpose is fixed by entry point (curate from Lists, mod from Moderation Lists) and **never editable**. Create writes an `app.bsky.graph.list` record; edit does read-modify-write via `putRecord` preserving `createdAt` and `purpose`. Both then **poll the appview** (`getList`, 5×1 s) until the record is visible/updated before dismissing.
- **Endpoints:** `com.atproto.repo.createRecord`/`putRecord`, `com.atproto.repo.uploadBlob`, `app.bsky.graph.getList`.
- **Source:** `src/components/dialogs/lists/CreateOrEditListDialog.tsx`, `src/state/queries/list.ts` (useListCreateMutation/useListMetadataMutation).
- **Acceptance:** Avatar upload works and can be cleared; edit preserves original createdAt & purpose; UI doesn't show stale data after save.

#### A7. Delete list (with listitem cleanup)
- **Behavior:** Owner-only, behind "Delete this list?" confirmation. Enumerates **all** of the user's `app.bsky.graph.listitem` records (paged `listRecords`, up to 100 pages × 100), filters those whose `list` equals the target uri, then batch-deletes the listitems **and** the list record via `applyWrites` in chunks of 10. Then polls until `getList` 404s. Also removes the list's saved-feed entry if present, toasts, and navigates back.
- **Endpoints:** `com.atproto.repo.listRecords`, `com.atproto.repo.applyWrites`.
- **Source:** `src/state/queries/list.ts` (useListDeleteMutation), `MoreOptionsMenu.tsx` (onPressDelete).
- **Acceptance:** After delete, no orphan listitem records remain in the repo; list gone from feeds prefs.

#### A8. Members add/remove
- **Behavior:** "Add people" dialog with typeahead search; each result row has Add/Remove toggle. Add creates an `app.bsky.graph.listitem` record `{subject: did, list: listUri}`; remove deletes it by rkey. Member list invalidation is delayed ~1 s to let the appview catch up. Changing members of a curatelist invalidates its list feed.
- **Endpoints:** `com.atproto.repo.createRecord`/`deleteRecord` on `app.bsky.graph.listitem`, `app.bsky.actor.searchActorsTypeahead`.
- **Source:** `src/components/dialogs/lists/ListAddRemoveUsersDialog.tsx`, `src/state/queries/list-memberships.ts`.
- **Acceptance:** Added member appears in People tab after refresh; removal only possible for the list owner's own listitem records.

#### A9. Add/remove a profile to my lists (from profile screen)
- **Behavior:** From another user's profile menu, "Add to Lists" opens a dialog listing **my lists with membership state** for that actor via `app.bsky.graph.getListsWithMembership` (paged, 50/page), each row a checkbox that creates/deletes the listitem, with optimistic update of the membership cache.
- **Endpoints:** `app.bsky.graph.getListsWithMembership`, listitem create/delete.
- **Source:** `src/state/queries/lists-with-membership.ts`, `src/components/dialogs/lists/ListAddRemoveUsersDialog.tsx`.
- **Acceptance:** Toggling a row is instant (optimistic) and consistent after refetch.

#### A10. Share & report list
- **Behavior:** Overflow menu: *Share via…* shares `https://bsky.app/profile/{creatorDid}/lists/{rkey}` through the system share sheet; *Report list* (non-owners) files a moderation report with subject = the list record (strong ref uri+cid).
- **Endpoints:** `com.atproto.moderation.createReport`.
- **Source:** `MoreOptionsMenu.tsx` (onPressShare, ReportDialog).
- **Acceptance:** Shared URL opens the list in official clients; report reaches mod service with correct subject.

#### A11. Profile "Lists" tab
- **Behavior:** A profile shows a Lists tab (when the actor has lists) listing that actor's curate+mod lists via `getLists(actor)`; rows navigate to list detail.
- **Source:** `src/state/queries/profile-lists.ts`, `src/view/com/lists/ProfileLists.tsx`, `src/view/screens/Profile.tsx`.

### B. Starter packs

#### B1. Starter pack view screen (`/starter-pack/:name/:rkey`, also `/start/...`)
- **Behavior:** Resolves handle → DID, loads `app.bsky.graph.getStarterPack`. Validates the view (must have `list`, or be your own). Renders pager tabs conditionally: **People** (members of the backing referencelist via `getList`), **Feeds** (only if `feeds` non-empty), **Posts** (list feed via `getListFeed`). Header: pack name, creator link, rich-text description, and — when `joinedAllTimeCount ≥ 25` — a trending row "N people have joined Bluesky via this starter pack!".
  - **Own pack:** primary button **Share** (opens share dialog); overflow menu: Edit, Delete, *Create list from members* (clones members into a new curatelist).
  - **Other's pack:** primary button **Follow all**; overflow: Share via…, Report starter pack.
  - **Invalid own pack** (record exists but backing list missing): dedicated screen offering deletion.
  - Opening with `new=true` route param (right after creation) auto-opens the share dialog.
- **Endpoints:** `app.bsky.graph.getStarterPack`, `app.bsky.graph.getList`, `app.bsky.feed.getListFeed`.
- **Source:** `src/screens/StarterPack/StarterPackScreen.tsx`, `src/components/StarterPack/Main/{ProfilesList,FeedsList,PostsList}.tsx`.
- **Acceptance:** Feeds tab absent when pack has no feeds; not-found and invalid states render; joined count row only at ≥25.

#### B2. Follow all
- **Behavior:** Fetches **all** members of the backing list (paged `getList`, capped at 6 pages × 50 = 300), filters out self, blocked/blocking, muted, and already-followed profiles, then bulk-creates `app.bsky.graph.follow` records via `applyWrites` (chunked), each stamped with `via: {uri, cid}` of the starter pack. Updates per-profile follow state optimistically (profile shadow — INFRA-4 `ProfileShadowManager`), toasts "All accounts have been followed!".
- **Endpoints:** `app.bsky.graph.getList`, `com.atproto.repo.applyWrites` (creates of `app.bsky.graph.follow`).
- **Source:** `StarterPackScreen.tsx` (onFollowAll), `src/screens/Onboarding/util.ts` (bulkWriteFollows), `src/state/queries/list-members.ts` (getAllListMembers).
- **Acceptance:** Following-state of every affected profile flips app-wide without refetch; failures roll back with error toast.

#### B3. Create / edit starter pack (wizard)
- **Behavior:** 3-step wizard: **Details** (name ≤50 chars with live counter, defaults to "{DisplayName}'s Starter Pack"; description optional), **Profiles** (search + toggle, self included by default, max **150** profiles — `STARTER_PACK_MAX_SIZE`, toast when exceeded; must have ≥1), **Feeds** (optional, max **3**, toast when exceeded; last-step button reads "Skip" with 0 feeds else "Finish").
  - **Create:** creates an `app.bsky.graph.list` record with purpose `#referencelist` (no avatar), bulk-adds listitems via `applyWrites`, then creates the `app.bsky.graph.starterpack` record `{name, description, descriptionFacets, list, feeds:[{uri}], createdAt}`; polls `getStarterPack` until indexed; navigates to the pack with `new=true` (auto share dialog).
  - **Edit:** wizard pre-populated from pack + current list items; diffs members (removes deleted via applyWrites deletes chunked ×50, adds new via creates ×50); `putRecord` on the starterpack record preserving `createdAt`, setting `updatedAt`.
  - Entry points: "Create" from profile starter-packs tab; also from the add-to-starter-pack dialog with a target profile pre-selected.
- **Endpoints:** records `app.bsky.graph.list` (referencelist), `app.bsky.graph.listitem`, `app.bsky.graph.starterpack`; `com.atproto.repo.applyWrites`, `putRecord`; `app.bsky.graph.getStarterPack` (poll).
- **Source:** `src/screens/StarterPack/Wizard/{index,State,StepDetails,StepProfiles,StepFeeds}.tsx`, `src/state/queries/starter-packs.ts`, `src/lib/generate-starterpack.ts`, `src/lib/constants.ts` (STARTER_PACK_MAX_SIZE=150).
- **Acceptance:** Limits enforced (50/150/3); edit removes and adds the right listitems; created pack visible on profile tab after poll.

#### B4. Delete starter pack
- **Behavior:** Confirmation prompt; deletes the backing list record **and** the starterpack record (listitems are left to the list-delete semantics — official deletes just the two records here), polls until the appview 404s, invalidates profile/list caches, navigates away. Errors render inline in the prompt.
- **Source:** `starter-packs.ts` (useDeleteStarterPackMutation), `StarterPackScreen.tsx` (OverflowMenu).

#### B5. Share starter pack (link + OG card + QR)
- **Behavior:** Share dialog shows the pack's **OG card image** (`https://ogcard.cdn.bsky.app/start/{did}/{rkey}`), with actions: *Share link* (short link minted via `POST https://go.bsky.app/link` with the `/start/{did}/{rkey}` path; falls back to long URL), *Save image*, *Create QR code*. QR dialog renders a styled QR of the share link with actions share/save/copy. Analytics aside, canonical share URL is `https://bsky.app/starter-pack/{didOrHandle}/{rkey}`.
- **Source:** `src/components/StarterPack/{ShareDialog,QrCodeDialog,QrCode}.tsx`, `src/state/queries/shorten-link.ts`, `src/lib/strings/starter-pack.ts`.
- **Acceptance:** Own pack: Share is the primary header button and auto-opens after creation; link opens the pack in any Bluesky client.

#### B6. Profile "Starter Packs" tab + add-to-pack dialog
- **Behavior:** Profile tab lists an actor's packs via `app.bsky.graph.getActorStarterPacks` (paged, 10/page); own profile shows a create CTA. From another profile's menu, "Add to starter packs" opens a dialog backed by `app.bsky.graph.getStarterPacksWithMembership` showing each of my packs with a toggle that creates/deletes the listitem in the pack's backing list, with optimistic membership + `listItemsSample`/count updates; includes "create new pack" shortcut that opens the wizard with the target pre-added.
- **Endpoints:** `app.bsky.graph.getActorStarterPacks`, `app.bsky.graph.getStarterPacksWithMembership`, listitem create/delete.
- **Source:** `src/components/StarterPack/ProfileStarterPacks.tsx`, `src/components/dialogs/StarterPackDialog.tsx`, `src/state/queries/actor-starter-packs.ts`, `list-memberships.ts`.

#### B7. Deep links, short links, notifications
- **Behavior:** Routes `/starter-pack/:name/:rkey`, `/start/:name/:rkey` (legacy), `/starter-pack-short/:code` (resolves `https://go.bsky.app/{code}`); `at://{did}/app.bsky.graph.starterpack/{rkey}`. Android install referrer (`utm_content=starterpack_{name}_{rkey}`) resurrects the pack post-install. Notification reason `starterpack-joined` ("X joined via your starter pack") deep-links to the pack; logged-out landing screen offers "Join Bluesky" (signup flow seeded with the pack).
- **Source:** `src/routes.ts` (84-87), `src/lib/strings/starter-pack.ts`, `src/state/queries/resolve-short-link.ts`, `src/screens/StarterPack/StarterPackLandingScreen.tsx`, `src/state/queries/notifications/util.ts`.
- **Android scope note:** Catbird Android requires login (nest gateway OAuth), so the logged-out landing/signup seeding is out of scope; deep links must land on the in-app pack screen.

#### B8. Report starter pack
- **Behavior:** Non-owners can report; subject is the starterpack record ref. Same report dialog as lists.

Out of scope for this area (owned elsewhere): starter-pack search in Search screen (`searchStarterPacks`), onboarding suggested starter packs (`app.bsky.unspecced.getOnboardingSuggestedStarterPacks`), suggested-starter-packs module in feeds.

---

## Part 2 — Gap Table

Android references are relative to `app/src/main/kotlin/blue/catbird/`.

| # | Spec feature | Android status | Android reference |
|---|---|---|---|
| A1 | My Lists screen (curate) | **Partial** — single screen groups curate/mod/reference sections; shows referencelists (official hides them); no email-verification gate; single page only (no accumulate) | `feature/lists/ListsScreen.kt`, `ListsViewModel.kt` |
| A2 | Moderation Lists screen incl. subscribed mute/block lists | **Absent** — `getListMutes`/`getListBlocks` never called | — |
| A3 | List detail (purpose-dependent layout, hidden screen, moderation) | **Partial** — Members+Feed tabs exist for all purposes; no purpose branching, no ListHiddenScreen, no label moderation, no rich-text description | `feature/lists/ListDetailScreen.kt`, `ListDetailViewModel.kt` |
| A4 | Pin list to feeds | **Absent** — savedFeeds read exists for the picker but no add/update/remove of list entries | `data/repository/FeedRepository.kt:441` (read only) |
| A5 | Mute-list / block-list subscribe | **Absent** — `muteActorList`, `listblock` unused | — |
| A6 | Create/edit list w/ avatar + facets + appview poll | **Partial** — create/edit exist; sheet has no avatar picker (repo supports bytes); edit clobbers `createdAt` with `indexedAt` and drops facets/avatar; no readiness poll; raw JSON record building + raw `performRequest` uploadBlob | `feature/lists/CreateEditListSheet.kt`, `data/repository/ListRepository.kt:168-199,239-251` |
| A7 | Delete list with listitem cleanup | **Partial** — deletes only the list record; orphan listitems remain; no saved-feed cleanup | `ListRepository.kt:201-209` |
| A8 | Members add/remove w/ typeahead | **Present** — add via typeahead, remove, paged members | `ListDetailViewModel.kt:194-259` |
| A9 | Add profile to my lists from profile | **Absent** — `getListsWithMembership` unused; no profile menu entry | — |
| A10 | Share / report list | **Absent** — no share, no list report subject | `feature/moderation/ReportSheet.kt` (post/profile only) |
| A11 | Profile Lists tab | **Absent** | `feature/profile/ProfileScreen.kt` |
| — | List feed typed parsing | **Partial** — `getListFeed` parses raw JsonElement, loses embeds/labels/reasons (typed mapper exists in FeedRepository) | `ListRepository.kt:253-293` vs `FeedRepository.kt:653` |
| B1 | Starter pack view screen | **Absent** | — |
| B2 | Follow all | **Absent** | — |
| B3 | Create/edit wizard | **Absent** | — |
| B4 | Delete starter pack | **Absent** | — |
| B5 | Share + QR | **Absent** | — |
| B6 | Profile starter packs tab + add-to-pack dialog | **Absent** | — |
| B7 | Deep links `/starter-pack/...` | **Absent** — DeepLinkHandler handles profile/post/notifications/messages/search only | `navigation/DeepLinkHandler.kt:111-137` |
| B7 | `starterpack-joined` notification reason | **Partial** — reason rendered in the notifications list but does not navigate to the pack | `domain/model/NotificationModels.kt:35`, `feature/notifications/NotificationsScreen.kt:385` |
| B8 | Report starter pack | **Absent** | — |

petrel-kotlin has typed clients for everything needed: `AppBskyGraphGetStarterPack`, `GetStarterPacks`, `GetActorStarterPacks`, `GetStarterPacksWithMembership`, `GetListsWithMembership`, `GetListMutes` (via `AppBskyGraphGetLists*` family), `GetListBlocks`, `MuteActorList`/`UnmuteActorList`, `Listblock`, `Starterpack` record type, `ComAtprotoRepoApplyWrites` (typed writes union), `ComAtprotoRepoListRecords`, `ComAtprotoRepoUploadBlob`.

---

## Part 3 — Implementation Plan

**Goal:** Bring Catbird Android to full parity with the official Bluesky app for lists (subscription, pinning, sharing, moderation-aware detail) and starter packs (view, follow-all, wizard create/edit/delete, share/QR, profile integration, deep links), while migrating list networking to the typed petrel-kotlin client.

**Architecture:** Two repository seams — an upgraded `ListRepository` and a new `StarterPackRepository` — expose typed domain models to Hilt-injected ViewModels per feature screen (`feature/lists/`, new `feature/starterpacks/`). Pinning goes through INFRA-1 `PreferencesRepository` (savedFeeds v2 plural mutators + `SavedFeed`/`SavedFeedType` types owned by 01 Task 12); list/label hiding through INFRA-2 `ModerationEngine`; follow-all optimistic state through INFRA-4 `ProfileShadowManager` (01 Task 8 — the only owner of profile-level shadows). Navigation extends `Routes`/`CatbirdNavHost`/`DeepLinkHandler` with list and starter-pack destinations.

**Tech Stack:** Kotlin 2.2 / Compose M3 + adaptive, Hilt, Room (not needed here beyond existing caches), petrel-kotlin typed client, Timber, ZXing core (QR, new dep), Coil (existing, images).

**Spec:** Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/12-lists-starterpacks.md`).

**Global Constraints:** Kotlin 2.x, 4-space indent, Compose Material 3 + material3-adaptive, Hilt DI, Room, petrel-kotlin typed generated client (no raw `performRequest`/JsonElement parsing in new code), Timber logging, minSdk 26, Conventional Commits sealed via jj. Preserve Catbird-specific MLS chat and nest gateway OAuth — no changes to `mls/` or `data/auth/` beyond reading `SessionManager`.

---

### Task 1: ListRepository typed migration + domain model enrichment

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ListRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/ListModels.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ListRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` (petrel-kotlin), `SessionManager`, `mapFeedPage(feed: List<AppBskyFeedDefsFeedViewPost>): List<FeedPost>` (existing, `FeedRepository.kt`, same package).
- Produces (new/changed signatures on `ListRepository`):
```kotlin
data class AppList(
    // existing fields, plus:
    val descriptionFacets: JsonElement? = null,   // pass-through for rich text rendering
    val createdAt: String? = null,                // from record, for lossless putRecord
    val isMuted: Boolean = false,                 // viewer.muted
    val blockedUri: String? = null,               // viewer.blocked (listblock record uri)
    val labels: List<String> = emptyList(),       // label vals, e.g. "!hide"
    val creatorBlockedByViewer: Boolean = false,  // creator.viewer.blocking != null
    val creatorBlockingViewer: Boolean = false,   // creator.viewer.blockedBy == true
)
interface ListRepository {
    suspend fun getUserLists(actor: String, cursor: String? = null): Result<ListsPage>
    suspend fun getAllUserLists(actor: String): Result<List<AppList>>       // accumulate pages
    suspend fun getList(listUri: String, cursor: String? = null): Result<ListWithMembers>
    suspend fun getListFeed(listUri: String, cursor: String? = null): Result<FeedPage>
    suspend fun createList(name: String, purpose: ListPurpose, description: String?, avatar: ByteArray?): Result<String>
    suspend fun updateList(listUri: String, name: String, description: String?, newAvatar: ByteArray?, clearAvatar: Boolean): Result<Unit>
    suspend fun deleteList(listUri: String): Result<Unit>                   // now cascades listitems
    suspend fun addMember(listUri: String, did: String): Result<String>
    suspend fun removeMember(itemUri: String): Result<Unit>
    suspend fun awaitListVisible(listUri: String, predicate: (AppList) -> Boolean): Boolean
}
```
**Depends on:** nothing (foundation task).
**Size:** M

- [ ] Extend `AppList`/`ListWithMembers` per signatures above; map from `AppBskyGraphDefsListView` including `viewer`, `labels`, `descriptionFacets` (keep facets as the generated type serialized to `JsonElement` only at the UI boundary), and read `createdAt` from the record via typed `com.atproto.repo.getRecord` when editing.
- [ ] Fix `ListPurpose.fromApiValue` to exact-match the three canonical values (`"app.bsky.graph.defs#curatelist"` etc.) instead of `contains(ignoreCase)`.
- [ ] Replace `extractFeedPost` raw JSON parsing: `getListFeed` output is typed `List<AppBskyFeedDefsFeedViewPost>` — call the existing `mapFeedPage(output.feed)` so list feeds get embeds, labels, reply/repost reasons for free. Delete `extractFeedPost`.
- [ ] Replace `uploadAvatar`'s raw `performRequest` with the typed `com.atproto.repo.uploadBlob` client call (`ComAtprotoRepoUploadBlobOutput.blob`), keeping `image/jpeg` content type.
- [ ] Fix `updateList`: fetch the current record via typed `getRecord` (`ComAtprotoRepoGetRecordParameters(repo, collection, rkey)`), then `putRecord` preserving `purpose`, `createdAt`, `descriptionFacets`, and the existing `avatar` blob unless `newAvatar != null` (replace) or `clearAvatar` (drop). Never write `indexedAt` as `createdAt`.
- [ ] Rewrite `deleteList` to cascade: page `com.atproto.repo.listRecords(collection = "app.bsky.graph.listitem", repo = currentDid, limit = 100)` up to 100 pages, collect records whose `value.list == listUri`, then issue `ComAtprotoRepoApplyWritesInput` with `ComAtprotoRepoApplyWritesInputWritesUnion.Delete(ComAtprotoRepoApplyWritesDelete(collection, rkey))` entries chunked at 10 (last chunk includes the list record delete itself).
- [ ] Implement `awaitListVisible` as 5 tries × 1 s polling `getList(limit=1)` — used by create/edit/subscribe flows.
- [ ] Add `getAllUserLists` accumulating cursors until exhausted (matches official `accumulate`).
- [ ] Test (JUnit4 + MockK): mock `ATProtoClient` layers; representative body:
```kotlin
@Test
fun `deleteList removes orphan listitems in chunks of 10`() = runTest {
    val itemRkeys = (1..23).map { "item$it" }
    coEvery { client.com.atproto.repo.listRecords(any()) } returns
        typedResponse(listRecordsOutput(itemRkeys, listUri = LIST_URI))
    val writesSlots = mutableListOf<ComAtprotoRepoApplyWritesInput>()
    coEvery { client.com.atproto.repo.applyWrites(capture(writesSlots)) } returns typedResponse(applyWritesOutput())

    repo.deleteList(LIST_URI).getOrThrow()

    // 23 items + 1 list record = 24 deletes -> 3 chunks (10/10/4)
    assertEquals(3, writesSlots.size)
    assertTrue(writesSlots.last().writes.any {
        (it as ComAtprotoRepoApplyWritesInputWritesUnion.Delete).value.collection.toString() == "app.bsky.graph.list"
    })
}
```

### Task 2: List mute/block subscription + Moderation Lists data

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/ListSubscriptionRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/` (existing repository Hilt module — bind the new interface)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ListSubscriptionRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient`, `SessionManager`, `ListRepository.awaitListVisible`.
- Produces:
```kotlin
interface ListSubscriptionRepository {
    suspend fun muteList(listUri: String): Result<Unit>       // app.bsky.graph.muteActorList
    suspend fun unmuteList(listUri: String): Result<Unit>     // app.bsky.graph.unmuteActorList
    suspend fun blockList(listUri: String): Result<String>    // create app.bsky.graph.listblock, returns record uri
    suspend fun unblockList(blockedUri: String): Result<Unit> // deleteRecord by listblock rkey
    suspend fun getSubscribedModLists(): Result<List<AppList>> // getListMutes + getListBlocks, deduped, purpose==MOD_LIST
}
```
**Depends on:** Task 1.
**Size:** M

- [ ] `muteList`/`unmuteList`: typed `AppBskyGraphMuteActorListInput(list = ATProtocolURI(listUri))` → `client.app.bsky.graph.muteActorList(...)`; then `awaitListVisible { it.isMuted == expected }`.
- [ ] `blockList`: typed `createRecord` of collection `app.bsky.graph.listblock` with record `{"$type":"app.bsky.graph.listblock","subject":listUri,"createdAt":now}` built through the generated `AppBskyGraphListblock` record type (serialize via kotlinx, not hand-built JSON); poll until `blockedUri != null`. `unblockList` deletes by the `blockedUri` rkey and polls until cleared.
- [ ] `getSubscribedModLists`: accumulate `app.bsky.graph.getListMutes` and `app.bsky.graph.getListBlocks` (both cursor-paged, limit 50), map with the Task 1 mapper, dedupe by uri, filter `purpose == ListPurpose.MOD_LIST`.
- [ ] Test body:
```kotlin
@Test
fun `blockList creates listblock record and returns its uri`() = runTest {
    coEvery { client.com.atproto.repo.createRecord(any()) } returns
        typedResponse(createRecordOutput(uri = "at://did:plc:me/app.bsky.graph.listblock/3kabc"))
    coEvery { listRepository.awaitListVisible(LIST_URI, any()) } returns true

    val uri = repo.blockList(LIST_URI).getOrThrow()

    assertEquals("at://did:plc:me/app.bsky.graph.listblock/3kabc", uri)
    coVerify { client.com.atproto.repo.createRecord(match {
        it.collection.toString() == "app.bsky.graph.listblock"
    }) }
}
```

### Task 3: Lists browse parity — curate-only Lists screen + Moderation Lists screen

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/lists/ListsScreen.kt`, `ListsViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/lists/ModerationListsScreen.kt`, `ModerationListsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/lists/ModerationListsViewModelTest.kt`

**Interfaces:**
- Consumes: `ListRepository.getAllUserLists`, `ListSubscriptionRepository.getSubscribedModLists`.
- Produces:
```kotlin
sealed interface ModerationListsUiState {
    data object Loading : ModerationListsUiState
    data class Success(val ownModLists: List<AppList>, val subscribedModLists: List<AppList>) : ModerationListsUiState
    data class Error(val message: String) : ModerationListsUiState
}
```
**Depends on:** Task 1, Task 2.
**Size:** M

- [ ] `ListsViewModel`: switch to `getAllUserLists`, filter to `CURATE_LIST` only (drop the mod/reference sections and the referencelist leak); keep pull-to-refresh.
- [ ] `ModerationListsViewModel`: merge own lists (`purpose == MOD_LIST`) with `getSubscribedModLists()`, deduped by uri, split own/subscribed for section headers.
- [ ] `ModerationListsScreen`: M3 list rows (avatar, name, "by @handle", member count), New button opening `CreateEditListSheet` locked to `MOD_LIST` purpose; navigate to detail on tap. Add route `Routes.MODERATION_LISTS = "moderation/lists"` + NavHost entry; link it from the existing moderation/settings surface where mute/block account screens are reachable.
- [ ] `CreateEditListSheet`: accept a `fixedPurpose: ListPurpose?` parameter — when non-null hide the purpose selector (official never lets users pick reference, and purpose is immutable on edit).
- [ ] Test: `ModerationListsViewModel` emits both sections and dedupes a list that is both owned and muted (representative body mirroring Task 2's mock style, asserting `Success.ownModLists`/`subscribedModLists` contents).

### Task 4: List detail parity — purpose branching, subscribe UI, pin, share, report, hidden screen

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/lists/ListDetailScreen.kt`, `ListDetailViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/lists/ListHiddenContent.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/moderation/ReportSheet.kt` (add list + starter pack subjects)
- Test: `app/src/test/kotlin/blue/catbird/feature/lists/ListDetailViewModelTest.kt`

**Interfaces:**
- Consumes: `ListRepository`, `ListSubscriptionRepository`, INFRA-1 `PreferencesRepository` — the saved-feeds write path is **01 Task 12's plural, list-based API only**: `val preferences: StateFlow<BskyPreferences>` (read `preferences.map { it.savedFeeds }` for the current entries; no per-field accessor exists), `suspend fun addSavedFeeds(feeds: List<SavedFeed>): Result<Unit>`, `suspend fun updateSavedFeeds(feeds: List<SavedFeed>): Result<Unit>`, `suspend fun removeSavedFeeds(ids: List<String>): Result<Unit>`, with the 01 types `data class SavedFeed(val id: String, val type: SavedFeedType, val value: String, val pinned: Boolean)` / `enum class SavedFeedType { FEED, LIST, TIMELINE, UNKNOWN }` and `util/Tid.kt`'s `Tid.next()` for new ids. Also INFRA-2 `ModerationEngine.moderateUserList(...)` (signature per 01-infra) and `ModerationRepository.createReport`.
- Produces (state additions):
```kotlin
data class Success(
    // existing fields, plus:
    val isMuted: Boolean, val blockedUri: String?,
    val isPinned: Boolean, val savedFeedId: String?,   // SavedFeed.id of the entry whose value == list.uri
    val hidden: HiddenReason?,          // null = visible
    val overrideHidden: Boolean = false,
    val actionInFlight: Boolean = false,
)
enum class HiddenReason { LABEL_HIDE, CREATOR_BLOCK }
```
**Depends on:** Task 1, Task 2, INFRA-1 (01 Task 2 `PreferencesRepository` + 01 Task 12 saved-feeds API/types/`Tid`), INFRA-2 (01 Task 5 `ModerationEngine`).
**Size:** L

- [ ] Purpose branching: `CURATE_LIST` → tabs **Posts** (default) + **People** with compose FAB; `MOD_LIST`/`REFERENCE_LIST` → About layout (description + members, no Posts tab). Rename existing `MEMBERS/FEED` tabs accordingly, defaulting curate lists to Posts.
- [ ] Header actions per spec: curatelist → Pin/Unpin button. Resolve the current entry from `preferencesRepository.preferences.value.savedFeeds.firstOrNull { it.type == SavedFeedType.LIST && it.value == list.uri }`; when absent call `addSavedFeeds(listOf(SavedFeed(id = Tid.next(), type = SavedFeedType.LIST, value = list.uri, pinned = true)))`, when present call `updateSavedFeeds(listOf(existing.copy(pinned = !existing.pinned)))`. Modlist not owned & unsubscribed → **Subscribe** dropdown (Mute accounts / Block accounts) each behind an `AlertDialog` with the official privacy copy; subscribed → Unmute/Unblock button.
- [ ] Overflow menu: Share (system share sheet with `https://bsky.app/profile/${list.creator.did}/lists/${rkey}`), Remove from my feeds (when `savedFeedId != null` → `removeSavedFeeds(listOf(savedFeedId))`), Edit/Delete (owner), Report list (non-owner), Unmute/Unblock escape hatches. Delete confirmation copy: "If you delete this list, you won't be able to recover it." Delete also calls `removeSavedFeeds(listOf(savedFeedId))` when saved, then pops back.
- [ ] Hidden handling: compute `hidden` from the INFRA-2 decision — `moderationEngine.moderateUserList(...)` (signature per 01-infra) → `decision.ui(ModerationContext.CONTENT_VIEW)`; `filter || blur` with a `!hide` primary cause ⇒ `HiddenReason.LABEL_HIDE`, `creatorBlockedByViewer/creatorBlockingViewer` ⇒ `HiddenReason.CREATOR_BLOCK`. Render `ListHiddenContent` with title/body variants per spec (blocked-creator vs hidden, owner vs non-owner), and buttons: Remove from saved feeds (if saved → `removeSavedFeeds(listOf(savedFeedId))`), Show anyway (owner and `!ui.noOverride` → `overrideHidden = true`), Unsubscribe from list (if `isMuted || blockedUri != null`; modlist unsubscribes mute+block, curatelist calls `removeSavedFeeds`), Go Back.
- [ ] ViewModel mutation sketch:
```kotlin
fun toggleMute() = viewModelScope.launch {
    val s = _uiState.value as? ListDetailUiState.Success ?: return@launch
    _uiState.value = s.copy(actionInFlight = true)
    val op = if (s.isMuted) subscriptionRepository.unmuteList(s.list.uri)
             else subscriptionRepository.muteList(s.list.uri)
    op.fold(
        onSuccess = { loadList() },
        onFailure = { e ->
            Timber.e(e, "Failed to toggle list mute")
            _uiState.value = (_uiState.value as? ListDetailUiState.Success)
                ?.copy(actionInFlight = false) ?: _uiState.value
        },
    )
}
```
- [ ] `ReportSheet`: extend its subject model with `ReportSubject.Record(uri: String, cid: String)` used for both lists and starter packs (`com.atproto.moderation.createReport` with `com.atproto.repo.strongRef` subject); wire from the list overflow.
- [ ] Description renders facets (link/mention/hashtag) using the app's existing rich-text rendering used by post bodies (reuse whatever `FeedPost` text rendering composable resolves facets; if none exists yet, render links only via `LinkAnnotation` on facet byte ranges).
- [ ] Test body:
```kotlin
@Test
fun `modlist with hide label surfaces LABEL_HIDE and owner override reveals content`() = runTest {
    coEvery { listRepository.getList(LIST_URI, null) } returns Result.success(
        listWithMembers(labels = listOf("!hide"), creatorDid = MY_DID))
    val vm = makeViewModel(listUri = LIST_URI, sessionDid = MY_DID)
    advanceUntilIdle()
    val s = vm.uiState.value as ListDetailUiState.Success
    assertEquals(HiddenReason.LABEL_HIDE, s.hidden)
    vm.showAnyway()
    assertTrue((vm.uiState.value as ListDetailUiState.Success).overrideHidden)
}
```

### Task 5: Add-to-list from profile + profile Lists tab

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/lists/AddToListsSheet.kt`, `AddToListsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ListRepository.kt` (one new function), `feature/profile/ProfileScreen.kt`, `feature/profile/ProfileViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/lists/AddToListsViewModelTest.kt`

**Interfaces:**
- Consumes: typed `app.bsky.graph.getListsWithMembership`; `ListRepository.addMember/removeMember`; profile screen's existing overflow menu.
- Produces:
```kotlin
data class ListWithMembership(val list: AppList, val membershipItemUri: String?)
// on ListRepository:
suspend fun getListsWithMembership(actorDid: String, cursor: String? = null): Result<Pair<List<ListWithMembership>, String?>>
```
**Depends on:** Task 1.
**Size:** M

- [ ] Repository call maps `AppBskyGraphGetListsWithMembershipOutput.listsWithMembership` (`list: AppBskyGraphDefsListView`, `listItem: AppBskyGraphDefsListItemView?`) → `ListWithMembership(list.toAppList(), listItem?.uri?.value)`; limit 50; filter out `REFERENCE_LIST` rows (official dialog shows curate + mod lists).
- [ ] `AddToListsSheet` (ModalBottomSheet): rows with list avatar/name/purpose + checkbox; toggling calls `addMember(list.uri, targetDid)` or `removeMember(membershipItemUri)` and updates row state **optimistically**, reverting on failure with a snackbar; paged with `LazyColumn` load-more.
- [ ] Profile overflow: add "Add to lists" item (only when viewing another account); ProfileScreen also gains a **Lists** tab (visible when `getAllUserLists(actor)` for the viewed profile is non-empty; excludes referencelists) navigating rows to `Routes.listDetail`.
- [ ] Test body:
```kotlin
@Test
fun `toggle adds membership optimistically and reverts on failure`() = runTest {
    coEvery { listRepository.getListsWithMembership(TARGET, null) } returns
        Result.success(listOf(ListWithMembership(curateList(), membershipItemUri = null)) to null)
    coEvery { listRepository.addMember(any(), TARGET) } returns Result.failure(IOException("offline"))
    val vm = makeViewModel(TARGET); advanceUntilIdle()
    vm.toggle(curateList().uri)
    assertTrue(vm.uiState.value.rows[0].isMember)   // optimistic
    advanceUntilIdle()
    assertFalse(vm.uiState.value.rows[0].isMember)  // reverted
    assertNotNull(vm.uiState.value.error)
}
```

### Task 6: StarterPackRepository + domain models

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/StarterPackRepository.kt`, `app/src/main/kotlin/blue/catbird/domain/model/StarterPackModels.kt`
- Modify: Hilt repository module (bind interface)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/StarterPackRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` typed graph/repo namespaces, `SessionManager`, `ListRepository` (member paging), `mapFeedPage`.
- Produces:
```kotlin
data class StarterPack(
    val uri: String, val cid: String, val name: String,
    val description: String?, val descriptionFacets: JsonElement?,
    val creator: ListCreator, val listUri: String?, val listItemCount: Int,
    val feeds: List<StarterPackFeed>, val joinedAllTimeCount: Int,
    val sampleMembers: List<ListMember>, val createdAt: String?, val indexedAt: String,
)
data class StarterPackFeed(val uri: String, val displayName: String, val avatarUrl: String?, val creatorHandle: String, val likeCount: Int)
data class StarterPackWithMembership(val pack: StarterPack, val membershipItemUri: String?)

interface StarterPackRepository {
    suspend fun getStarterPack(uri: String): Result<StarterPack>                     // accepts at:// or did+rkey composed by caller
    suspend fun getActorStarterPacks(did: String, cursor: String? = null): Result<Pair<List<StarterPack>, String?>>
    suspend fun getStarterPacksWithMembership(targetDid: String, cursor: String? = null): Result<Pair<List<StarterPackWithMembership>, String?>>
    suspend fun getAllListMembers(listUri: String): Result<List<ListMember>>          // <=6 pages x 50
    suspend fun createStarterPack(name: String, description: String?, profileDids: List<String>, feedUris: List<String>): Result<String>
    suspend fun editStarterPack(pack: StarterPack, name: String, description: String?, profileDids: List<String>, feedUris: List<String>): Result<Unit>
    suspend fun deleteStarterPack(rkey: String, listUri: String?): Result<Unit>
    suspend fun followAll(dids: List<String>, viaUri: String, viaCid: String): Result<Map<String, String>> // did -> follow record uri
}
```
**Depends on:** Task 1.
**Size:** L

- [ ] Map `AppBskyGraphDefsStarterPackView` → `StarterPack` (record fields `name/description/descriptionFacets/createdAt` come from the `record: JsonElement` — decode it once with `Json.decodeFromJsonElement<AppBskyGraphStarterpack>(...)` using the generated record type; do not string-poke the JsonElement).
- [ ] `createStarterPack`: (1) typed `createRecord` of `app.bsky.graph.list` with purpose `app.bsky.graph.defs#referencelist`; (2) `applyWrites` creates of `app.bsky.graph.listitem` for every did, chunked at 50; (3) typed `createRecord` of `app.bsky.graph.starterpack` `{name, description, descriptionFacets:null, list, feeds:[{uri}], createdAt:now}`; (4) poll `getStarterPack` 5×1 s until visible. Return pack uri.
- [ ] `editStarterPack`: diff members like official — deletes for current-members-not-in-new-set (never removing the creator), creates for new dids, both `applyWrites` chunked at 50; then `putRecord` on the starterpack rkey preserving `createdAt` and setting `updatedAt = now`; poll until `cid` changes.
- [ ] `deleteStarterPack`: `deleteRecord` on list (if `listUri != null`) then on starterpack; poll until getStarterPack fails.
- [ ] `followAll`: chunk dids ×50 into `applyWrites` creates of `app.bsky.graph.follow` records `{subject: did, createdAt: now, via: {uri: viaUri, cid: viaCid}}`; harvest `ComAtprotoRepoApplyWritesOutputResultsUnion.CreateResult` uris positionally into the returned map.
- [ ] Test body:
```kotlin
@Test
fun `createStarterPack writes referencelist then listitems then pack record`() = runTest {
    val created = mutableListOf<ComAtprotoRepoCreateRecordInput>()
    coEvery { client.com.atproto.repo.createRecord(capture(created)) } returnsMany listOf(
        typedResponse(createRecordOutput(uri = REF_LIST_URI)),
        typedResponse(createRecordOutput(uri = PACK_URI)),
    )
    coEvery { client.com.atproto.repo.applyWrites(any()) } returns typedResponse(applyWritesOutput())
    coEvery { client.app.bsky.graph.getStarterPack(any()) } returns typedResponse(starterPackOutput(PACK_URI))

    val uri = repo.createStarterPack("My Pack", null, profileDids = List(60) { "did:plc:p$it" }, feedUris = emptyList()).getOrThrow()

    assertEquals(PACK_URI, uri)
    assertEquals("app.bsky.graph.list", created[0].collection.toString())
    assertEquals("app.bsky.graph.starterpack", created[1].collection.toString())
    coVerify(exactly = 2) { client.com.atproto.repo.applyWrites(any()) } // 60 items -> 50 + 10
}
```

### Task 7: Starter pack view screen + navigation & deep links

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/starterpacks/StarterPackScreen.kt`, `StarterPackViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `CatbirdNavHost.kt`, `DeepLinkHandler.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/starterpacks/StarterPackViewModelTest.kt`, `app/src/test/kotlin/blue/catbird/navigation/DeepLinkHandlerTest.kt`

**Interfaces:**
- Consumes: `StarterPackRepository`, `ListRepository.getList/getListFeed`, `ProfileRepository` (handle→DID resolution — reuse its existing resolve; if absent, `com.atproto.identity.resolveHandle` typed call), Task 4's `ReportSheet` record subject.
- Produces:
```kotlin
object Routes {
    const val STARTER_PACK = "starterpack/{did}/{rkey}?new={new}"
    const val STARTER_PACK_WIZARD = "starterpack/wizard?editRkey={editRkey}&targetDid={targetDid}"
    fun starterPack(did: String, rkey: String, isNew: Boolean = false): String
}
sealed interface StarterPackUiState {
    data object Loading : StarterPackUiState
    data class Success(
        val pack: StarterPack, val isOwner: Boolean,
        val selectedTab: StarterPackTab, val tabs: List<StarterPackTab>,
        val members: List<ListMember>, val membersCursor: String?,
        val posts: List<FeedPost>, val postsCursor: String?,
        val isFollowingAll: Boolean = false,
    ) : StarterPackUiState
    data object InvalidOwnPack : StarterPackUiState
    data class Error(val message: String) : StarterPackUiState
}
enum class StarterPackTab { PEOPLE, FEEDS, POSTS }
```
**Depends on:** Task 6 (and Task 4 for ReportSheet subject).
**Size:** L

- [ ] ViewModel: resolve handle → DID if the route carried a handle, compose `at://{did}/app.bsky.graph.starterpack/{rkey}`, load pack; `tabs` = PEOPLE (+FEEDS when `feeds.isNotEmpty()`) (+POSTS when `listUri != null`); `InvalidOwnPack` when own pack has `listUri == null`; lazy-load members/posts per tab with cursors (reuse ListDetail's paging pattern).
- [ ] Screen: M3 pager header — pack name, creator row, rich-text description, trending row when `joinedAllTimeCount >= 25` ("N people have joined Bluesky via this starter pack!"); primary button Share (owner) / Follow all (other, spinner while in flight); overflow menu Edit/Delete/"Create list from members" (owner) or Share/Report (other). Delete confirmation with inline error text on failure. "Create list from members" fetches all members, calls `ListRepository.createList(name = pack.name, purpose = CURATE_LIST, ...)` + `addMember` batch via `applyWrites`, then navigates to the new list.
- [ ] `InvalidOwnPack` composable: "Starter pack is invalid" copy + Delete / Go Back buttons per spec B1.
- [ ] Deep links in `DeepLinkHandler.parseBskyUrl`: `"starter-pack", "start" -> ` when 3 path segments, route to `Routes.starterPack(handleOrDid, rkey)`; extend `parseAtUri` to route `app.bsky.graph.starterpack` at-uris; also route `https://bsky.app/profile/{name}/lists/{rkey}` to list detail (currently falls through to profile).
- [ ] Notifications: make `STARTERPACK_JOINED` rows navigate to the starter pack (the notification's `reasonSubject` is the pack uri — pass through `NotificationModels` if not already).
- [ ] Tests: ViewModel tab derivation (`feeds empty -> no FEEDS tab`); DeepLinkHandler:
```kotlin
@Test
fun `bsky starter-pack url routes to starter pack screen`() {
    val result = DeepLinkHandler.parseUri(Uri.parse("https://bsky.app/starter-pack/alice.bsky.social/3kxyz"))
    assertEquals(Routes.starterPack("alice.bsky.social", "3kxyz"), result.route)
}
```

### Task 8: Follow all with shadowed optimistic state

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/starterpacks/StarterPackViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/starterpacks/StarterPackFollowAllTest.kt`

**Interfaces:**
- Consumes: `StarterPackRepository.getAllListMembers/followAll`, INFRA-4 `ProfileShadowManager` (01 Task 8 — it owns every profile-level shadow; `PostShadowManager` has no profile methods): `fun update(did: String, transform: (ProfileShadow) -> ProfileShadow)` over `data class ProfileShadow(val followingUri: ShadowUri?, val muted: Boolean?, val blockingUri: ShadowUri?)` with the tri-state `ShadowUri { Pending | Set(uri) | Cleared }`. `ListMember` gains `isFollowing: Boolean`, `isBlocked: Boolean`, `isMuted: Boolean` flags mapped from `AppBskyGraphDefsListItemView.subject.viewer` (extend the Task 1 mapper).
**Depends on:** Task 6, Task 7, INFRA-4 (01 Task 8 `ProfileShadowManager`).
**Size:** S

- [ ] `followAll()`:
```kotlin
fun followAll() = viewModelScope.launch {
    val s = _uiState.value as? StarterPackUiState.Success ?: return@launch
    val listUri = s.pack.listUri ?: return@launch
    _uiState.value = s.copy(isFollowingAll = true)
    starterPackRepository.getAllListMembers(listUri)
        .map { members ->
            members.filter { m ->
                m.did != sessionManager.getSession()?.did &&
                    !m.isFollowing && !m.isBlocked && !m.isMuted
            }.map { it.did }
        }
        .mapCatching { dids ->
            dids.forEach { did -> profileShadowManager.update(did) { it.copy(followingUri = ShadowUri.Pending) } }
            dids to starterPackRepository.followAll(dids, s.pack.uri, s.pack.cid)
                .onFailure { dids.forEach { did -> profileShadowManager.update(did) { it.copy(followingUri = null) } } }
                .getOrThrow()
        }
        .fold(
            onSuccess = { (dids, uris) ->
                dids.forEach { did ->
                    val uri = uris[did]
                    profileShadowManager.update(did) {
                        it.copy(followingUri = if (uri != null) ShadowUri.Set(uri) else null)
                    }
                }
                _events.emit(StarterPackEvent.Toast("All accounts have been followed!"))
                reloadMembers()
            },
            onFailure = { e ->
                Timber.e(e, "Follow all failed")
                _events.emit(StarterPackEvent.Toast("An error occurred while trying to follow all"))
            },
        )
    (_uiState.value as? StarterPackUiState.Success)?.let { _uiState.value = it.copy(isFollowingAll = false) }
}
```
- [ ] Test: members containing self, a blocked profile, and one already-followed profile → `followAll` invoked with only the remaining dids; `profileShadowManager.shadow(did)?.followingUri` is `ShadowUri.Set(<follow uri>)` for each remaining did afterwards, and reverts to `null` for all of them when `followAll` fails.

### Task 9: Starter pack wizard (create/edit)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/starterpacks/WizardScreen.kt`, `WizardViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/starterpacks/WizardViewModelTest.kt`

**Interfaces:**
- Consumes: `StarterPackRepository`, `SearchRepository.searchActorsTypeahead`, `FeedRepository` feed search/suggestions (reuse whatever the feeds-discovery area exposes; minimum: typed `app.bsky.unspecced.getPopularFeedGenerators` with query), `ProfileRepository.getProfile` (default name), `SessionManager`.
- Produces:
```kotlin
data class WizardState(
    val step: WizardStep = WizardStep.DETAILS,       // DETAILS, PROFILES, FEEDS
    val editingPack: StarterPack? = null,
    val name: String = "", val description: String = "",
    val profiles: List<ListMember> = emptyList(),    // includes self on create
    val feeds: List<StarterPackFeed> = emptyList(),
    val processing: Boolean = false, val error: String? = null,
    val limitToast: String? = null,
) { companion object { const val MAX_NAME = 50; const val MAX_PROFILES = 150; const val MAX_FEEDS = 3 } }
```
**Depends on:** Task 6, Task 7.
**Size:** L

- [ ] Reducer-style ViewModel: `setName` truncates at 50; `addProfile` rejects past 150 with `limitToast = "You may only add up to 150 profiles"`; `addFeed` rejects past 3; `next()/back()` step navigation; last-step CTA label "Skip" when `feeds.isEmpty()` else "Finish"; Details step requires non-blank name (default "{displayName}'s Starter Pack" fetched from own profile, display-name sanitized and length-clamped to 25 before interpolation); Profiles step requires ≥1 profile.
- [ ] Create path calls `createStarterPack(name, description.ifBlank { null }, profiles.map { it.did }, feeds.map { it.uri })`; on success navigate `Routes.starterPack(myDid, rkey, isNew = true)` (share dialog auto-opens per Task 10). Edit path (route arg `editRkey`) preloads pack + all members, calls `editStarterPack`.
- [ ] Entry with `targetDid` route arg (from add-to-pack dialog, Task 11) seeds `profiles = [self, target]`.
- [ ] Compose UI: three-step `AnimatedContent` with M3 top bar back handling, profile search rows with checkbox (same row composable as `AddToListsSheet`), feed search rows.
- [ ] Test body:
```kotlin
@Test
fun `addProfile enforces 150 cap with toast`() = runTest {
    val vm = makeWizard()
    repeat(150) { vm.addProfile(member("did:plc:p$it")) }
    vm.addProfile(member("did:plc:overflow"))
    assertEquals(150, vm.state.value.profiles.size)
    assertEquals("You may only add up to 150 profiles", vm.state.value.limitToast)
}
```

### Task 10: Share dialog + QR code

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/starterpacks/ShareStarterPackSheet.kt`, `app/src/main/kotlin/blue/catbird/util/QrCodeGenerator.kt`
- Modify: `app/gradle` deps via `gradle/libs.versions.toml` (add `com.google.zxing:core:3.5.3`)
- Test: `app/src/test/kotlin/blue/catbird/util/QrCodeGeneratorTest.kt`

**Interfaces:**
- Produces:
```kotlin
object QrCodeGenerator {
    fun generate(content: String, sizePx: Int, foreground: Int, background: Int): Bitmap
}
fun starterPackShareUrl(didOrHandle: String, rkey: String): String =
    "https://bsky.app/starter-pack/$didOrHandle/$rkey"
```
**Depends on:** Task 7.
**Size:** M

- [ ] `ShareStarterPackSheet` (ModalBottomSheet): OG card preview loaded with Coil from `https://ogcard.cdn.bsky.app/start/{did}/{rkey}` (placeholder shimmer while loading, graceful hide on error); actions **Share link** (ACTION_SEND chooser with `starterPackShareUrl`), **Copy link** (ClipboardManager), **Create QR code**.
- [ ] QR bottom sheet: render `QrCodeGenerator.generate(shareUrl, 720, onSurface, surface)` in an `Image`, actions Share image (write PNG to `cacheDir/shares/` + FileProvider ACTION_SEND) and Save image (MediaStore insert, no permission needed on API 29+; on 26-28 use legacy external-storage insert via `MediaStore.Images.Media.insertImage`).
- [ ] Auto-open the sheet when the screen's `new=true` route flag is set (Task 7 passes it through).
- [ ] Skip the `go.bsky.app/link` shortener for v1 — share canonical long URLs (see open questions).
- [ ] Test: generated bitmap decodes back to the input string using zxing's `QRCodeReader` (pure-JVM, Robolectric for `Bitmap`).

### Task 11: Profile starter packs tab + add-to-pack dialog

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/starterpacks/AddToStarterPacksSheet.kt`, `AddToStarterPacksViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt`, `ProfileViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/starterpacks/AddToStarterPacksViewModelTest.kt`

**Interfaces:**
- Consumes: `StarterPackRepository.getActorStarterPacks/getStarterPacksWithMembership`, `ListRepository.addMember/removeMember` (pack membership = listitem in the pack's backing referencelist).
**Depends on:** Task 6, Task 7, Task 9 (wizard entry), Task 5 (profile menu pattern).
**Size:** M

- [ ] Profile gains a **Starter Packs** tab (visible when the actor has ≥1 pack, or always on own profile with a "Create" empty-state CTA that opens the wizard); rows show pack name, member sample avatars, "N joined this week" when available; tap → pack screen.
- [ ] `AddToStarterPacksSheet` mirrors `AddToListsSheet`: rows from `getStarterPacksWithMembership(targetDid)`, checkbox toggles listitem in `pack.listUri` with optimistic flip + revert-on-error; "New starter pack" row opens the wizard with `targetDid` seeded, reopening the sheet on return.
- [ ] Profile overflow menu: "Add to starter packs" (other accounts only).
- [ ] Test: toggling a row with `membershipItemUri == null` calls `addMember(pack.listUri, targetDid)`; with a uri calls `removeMember(uri)` (mirror Task 5's representative test shape).

---

### Dependency order

```
Task 1 ──► Task 2 ──► Task 3
   │           └────► Task 4 (also needs INFRA-1, INFRA-2)
   ├────────────────► Task 5
   └────► Task 6 ──► Task 7 ──► Task 8 (also needs INFRA-4)
                        │  └──► Task 10
                        └─────► Task 9 ──► Task 11
```
Recommended execution: 1, 2, 6 (parallel with 2), 3, 4, 5, 7, 9, 10, 8, 11.

### Total size estimate

11 tasks: 4×L (Tasks 4, 6, 7, 9) + 6×M (Tasks 1, 2, 3, 5, 8, 10) + 1×S (Task 11) ≈ **6-8 engineer-weeks** including tests; Tasks 1-2-6 are the critical path enablers and are safely parallelizable across two agents (lists lane vs starter-packs lane after Task 1 lands).

### Risks

- **INFRA-1/2/4 API drift:** Tasks 4 and 8 consume `PreferencesRepository` (saved-feeds plural mutators + `SavedFeed`/`SavedFeedType`, 01 Task 12), `ModerationEngine`, and `ProfileShadowManager` (01 Task 8) signatures defined in `01-infra.md`; if those land with different shapes, the consuming steps need mechanical rework. Mitigate by landing Task 1-3 and 6-7 (infra-independent) first.
- **Appview eventual consistency:** create/edit/delete flows depend on 5×1 s polling; flaky networks can leave UI stale. All polls are best-effort — never block navigation on poll failure, only on the record write.
- **`record: JsonElement` decoding:** `StarterPackView.record` and listRecords values are untyped in the generated client; decoding through the generated record data classes (`AppBskyGraphStarterpack`, `AppBskyGraphListitem`) must tolerate unknown fields (`ignoreUnknownKeys = true`) or packs created by other clients will fail to render.
- **Follow-all volume:** 300 members → 6 applyWrites calls; partial failure mid-sequence leaves some follows applied. Official has the same behavior; surface the error toast and let re-tap converge (already-following members are filtered out on retry).
- **OG card / shortener are Bluesky-hosted services:** ogcard.cdn.bsky.app and go.bsky.app are not ATProto endpoints; treat both as optional enhancements with graceful fallback (long URL, no preview image).
- **Cascade delete scan cost:** users with >10k listitems pay up to 100 listRecords pages on list delete; run it in the ViewModel scope with a progress spinner and keep the applyWrites chunking at 10 to match official rate behavior.
