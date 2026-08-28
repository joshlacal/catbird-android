# 05 — Profiles: Spec, Gap Analysis, Implementation Plan

Area: Profile screen (header, tabs, menu), followers/following screens, edit profile, profile search, verification, suggested follows, pinned posts.

Parity target: `social-app` (official Bluesky app), verified against source at commit in the reference checkout. Android state verified against `app/src/main/kotlin/blue/catbird/` on 2026-08-24.

---

## Part 1 — Feature Spec

### 1.1 Profile resolution & load lifecycle

**Behavior** (`social-app/src/view/screens/Profile.tsx`):
- Route param `name` may be a handle, a DID, or the literal `me` (resolved to `currentAccount.did`).
- Handle is resolved to a DID first (`useResolveDidQuery` → `com.atproto.identity.resolveHandle`), then the profile is fetched (`app.bsky.actor.getProfile`).
- While resolving/fetching: a loading placeholder header is shown (banner + avatar skeleton).
- Resolve error or profile error → full-screen error state with title "Not Found" (profile error) or "Oops!" (resolve error), message, and a "Try again" button that retries the failed query.
- If the viewer is `blockedBy` the profile owner, the profile's post feed queries are reset on open so stale posts don't show.
- The screen title is set to the combined display name.
- Placeholder profile data (from a cached lighter ProfileView) renders the header immediately; metrics/description are withheld until full data + resolved rich-text facets arrive (`isPlaceholderProfile`).

**Acceptance criteria:**
- Navigating to `profile/{handleOrDid}` works with both handles and DIDs; invalid actor → error screen with retry.
- Loading skeleton for header; no flash of empty content.
- Error retry refetches the correct failed stage (resolve vs. profile).

**Endpoints:** `com.atproto.identity.resolveHandle`, `app.bsky.actor.getProfile`.
**Source:** `src/view/screens/Profile.tsx` (lines 69–162), `src/state/queries/resolve-uri.ts`, `src/state/queries/profile.ts`.

### 1.2 Header shell: banner, avatar, lightbox, back button

**Behavior** (`src/screens/Profile/Header/Shell.tsx`):
- Banner: 3:1 aspect, full-bleed, 150pt tall; tap opens a full-screen lightbox (unless moderation blurs it with `noOverride`). Labeler accounts get a "labeler" banner fallback style.
- Avatar: 90pt circle overlapping banner bottom-left; square-rounded (`rounded_md`) for labeler accounts. Tap opens lightbox with the full-size avatar (unless blurred with `noOverride`). When the actor has an active live status, the avatar gets a red 3pt ring + "LIVE" indicator and tapping opens the live-status dialog instead.
- Back button floats over the banner (semi-transparent black circle); hidden when `hideBackButton` route param is set; falls back to navigating Home when there is no back stack.
- Below the header content: for self, `LabelsOnMe` (labels applied to my own account with appeal entry point); for others, `ProfileHeaderAlerts` (moderation cause alerts/informs from the moderation decision).

**Acceptance criteria:**
- Avatar and banner both open a lightbox viewer with the original image.
- Moderation-blurred avatar/banner render blurred and do not open the lightbox when `noOverride`.
- Labeler profiles show squared avatar.

**Endpoints:** none beyond getProfile; moderation via labeler defs (INFRA-2).
**Source:** `src/screens/Profile/Header/Shell.tsx`, `src/components/moderation/LabelsOnMe.tsx`, `src/components/moderation/ProfileHeaderAlerts.tsx`.

### 1.3 Display name, badges, handle row

**Behavior** (`Header/DisplayName.tsx`, `Header/Handle.tsx`, `src/components/ProfileBadges`):
- Display name is moderation-sanitized (social-app: `moderation.ui('displayName')`; Android: `decision.ui(ModerationContext.DISPLAY_NAME)` per 01-infra INFRA-2); falls back to sanitized handle.
- Verification badge (blue check / scalloped verifier check) renders inline after the name; tapping opens the verifications dialog (see §1.12).
- Handle row contains, in order: "Newskie" dialog trigger (baby icon shown for accounts < 7 days old, opening a "joined N days ago" dialog), a **"Follows you" chip** (shown when `viewer.followedBy` is set and neither side blocks), and the `@handle` (or a bordered "⚠ Invalid Handle" chip when the handle is `handle.invalid`).

**Acceptance criteria:**
- "Follows you" chip appears iff `viewer.followedBy != null` and no block in either direction.
- Invalid handles render the warning chip, and invalid handles are never used for composer @mention prefill.

**Source:** `src/screens/Profile/Header/DisplayName.tsx`, `Handle.tsx`, `src/components/NewskieDialog.tsx`.

### 1.4 Metrics & description

**Behavior** (`Header/Metrics.tsx`):
- Row of `{followers} followers · {following} following · {posts} posts` with compact number formatting; followers and following are links to the follower/following list screens; posts count is plain text.
- Description: rich text with resolved facets (mentions, links, tags detected client-side via `RichText.detectFacets` against the appview). Hidden while the profile is placeholder data, when a block exists in either direction, or when the profile-view moderation decision requires blur. Max 15 lines.

**Acceptance criteria:**
- Counts format like the rest of the app (1.2K etc.).
- Mentions/links/hashtags in bio are tappable.
- Bio hidden for blocked/blocking/blurred profiles.

**Source:** `src/screens/Profile/Header/Metrics.tsx`, `src/view/screens/Profile.tsx` (`useRichText`), `ProfileHeaderStandard.tsx` (lines 143–175).

### 1.5 Known followers

**Behavior** (`src/components/KnownFollowers.tsx`):
- Uses `viewer.knownFollowers` from `getProfile` (preview: `count` + up to N follower ProfileViews) — **not** a separate request for the header row.
- Shown only on others' profiles, when no block exists, and when the returned `followers` array is non-empty (count alone is not sufficient — count includes blocked users).
- Renders up to 3 overlapping avatars (moderation-aware) + text: "Followed by A, B, and N others" / "Followed by A and B" / "Followed by A and N others" / "Followed by A". `N = count - shown`.
- Tapping navigates to the known-followers list screen (`app.bsky.graph.getKnownFollowers`).
- Results are cached per-DID for the screen's lifetime to avoid reorder flicker on revalidation.

**Acceptance criteria:** exact text variants above; avatars overlap with border; tap → known followers screen.
**Source:** `src/components/KnownFollowers.tsx`, `src/screens/Profile/KnownFollowers.tsx`.

### 1.6 Header action buttons

**Behavior** (`ProfileHeaderStandard.tsx` `HeaderStandardButtons`):
- **Self:** "Edit Profile" button + a round "invite friends" icon button (`ProfileHeaderStandard.tsx` lines 320–357: `ArrowShareRight` icon, native-only, opens `InviteFriendsDialog`); edit opens the edit-profile dialog (§1.14). **Ownership:** the invite-friends dialog, the QR scanner route (`/invite/scan`), the invite URL/theme helpers, and the NUX announcement are owned by **13-shell** (its invite-friends task); this document owns only the self-profile entry-point button that opens it (Task 3).
- **Blocking (by me, not via list):** single "Unblock" button opening a confirm prompt ("Unblock Account? The account will be able to interact with you after unblocking.").
- **Blocking via mod list:** no button (unblock happens through the list).
- **Blocked by them:** no follow/message buttons at all.
- **Otherwise:**
  - Activity-subscription bell (`SubscribeProfileButton`) when allowed: `allowSubscriptions == 'followers'` (default) requires `viewer.following`; `'mutuals'` requires following + followedBy; `'none'` → never.
  - Message button (`MessageProfileButton`) when chat gating allows (based on `associated.chat.allowIncoming` + relationship).
  - Follow button: primary "+ Follow" (or "Follow back" when `viewer.followedBy`); when following, secondary "Following" which unfollows. Both show toast ("Following {name}" / "No longer following {name}"), haptic, and use an optimistic mutation queue (Android: INFRA-4 `ProfileShadowManager`, 01-infra Task 8 — `followingUri` as `ShadowUri.Pending` → `Set(uri)`/`Cleared` with rollback).
- After a successful follow, the suggested-follows accordion expands (§1.13).

**Acceptance criteria:**
- All five states above render the correct buttons.
- "Follow back" label when the account follows you.
- Optimistic flip with rollback + error toast on failure.

**Endpoints:** `app.bsky.graph.follow` record create/delete (via `com.atproto.repo.createRecord`/`deleteRecord`, or `applyWrites`), `app.bsky.graph.block` record for block/unblock.
**Source:** `src/screens/Profile/Header/ProfileHeaderStandard.tsx`, `src/state/queries/profile.ts` (follow/block mutation queues).

### 1.7 Profile overflow menu

**Behavior** (`src/view/com/profile/ProfileMenu.tsx`) — items in order:
1. **Share via… / Copy link to profile** — shares `https://bsky.app/profile/{handleOrDid}`. If the profile has the `!no-unauthenticated` label, first shows a prompt: "Note about sharing — This profile is only visible to logged-in users…" with "Share anyway".
2. **Search posts** — navigates to a profile-scoped post search screen (§1.15).
3. *(session required below)*
4. **Follow/Unfollow account** — only shown for labeler profiles (which have no header follow button) or when following a blocked account.
5. **Add to starter packs** — dialog to add/remove the user from my starter packs.
6. **Add to lists** — dialog listing my curate/mod lists with checkboxes (`app.bsky.graph.listitem` create/delete per toggle).
7. **Go live / Edit live status** — self only, gated by server live-now config (feature-flagged).
8. **Verify account / Remove verification** — only when the *viewer* is a trusted verifier and the profile isn't self (§1.12).
9. **Hide/Show reposts in feeds** — repost-only mute: `app.bsky.graph.muteActor` with `onlyReposts: true`; un-mute via `unmuteActor`. Hidden when the account is fully muted, blocked, or muted via list.
10. **Mute/Unmute account** — `app.bsky.graph.muteActor`/`unmuteActor`. Toast "Account muted"/"Account unmuted". Hidden when blocking or muted-by-list.
11. **Block/Unblock account** — opens block confirm dialog; hidden when blocked via list. Toast on completion.
12. **Report account** — report dialog (`com.atproto.moderation.createReport`).
13. Dev mode only: **Copy at:// URI**, **Copy DID**.

Items 4–12 hidden for self except starter packs/lists/go-live. All mutations optimistic with rollback.

**Acceptance criteria:** every item present with the gating above; share URL uses handle when valid, DID otherwise.
**Source:** `src/view/com/profile/ProfileMenu.tsx`, `src/state/queries/profile.ts` (531–560: `muteActor {actor, onlyReposts: true}`).

### 1.8 Tabs: composition & gating

**Behavior** (`src/view/screens/Profile.tsx` lines 216–243):

| Tab | Shown when | Feed / data source |
|---|---|---|
| Labels | `associated.labeler` | labeler service policies (§1.11) |
| Lists (labeler position) | labeler && lists gate | `app.bsky.graph.getLists` |
| Posts | always | `getAuthorFeed` filter `posts_and_author_threads`, `includePins=true` |
| Replies | has session | `getAuthorFeed` filter `posts_with_replies` |
| Media | `!labeler` | `getAuthorFeed` filter `posts_with_media` |
| Videos | `!labeler` | `getAuthorFeed` filter `posts_with_video` |
| Likes | self only | `app.bsky.feed.getActorLikes` |
| Feeds | self or `associated.feedgens > 0` | `app.bsky.feed.getActorFeeds` |
| Starter Packs | self or `associated.starterPacks > 0` | `app.bsky.graph.getActorStarterPacks` |
| Lists | session && (self or `associated.lists - associated.starterPacks > 0`) | `app.bsky.graph.getLists` |

- Tabs are a horizontally swipeable pager under a collapsing header; re-tapping the current tab scrolls its list to top; soft-reset (tab bar re-tap) scrolls current section to top.
- Pull-to-refresh refreshes the profile + current feed.
- Empty states: Posts "No posts yet" (+ "Write a post" button on self), Replies "No replies yet", Media "No media yet" (+ "Post a photo" self), Videos "No video posts yet" (+ "Post a video" self), Likes "No likes yet", Starter Packs "Starter Packs let you share your favorite feeds and people with your friends." + "Create a Starter Pack" (self, gated on verified email) / "No Starter Packs yet" (others).
- A compose FAB overlays the pager (mention prefilled with the profile's handle unless self/invalid).
- The whole screen is wrapped in `ScreenHider` driven by the profile-view moderation decision (social-app: `moderation.ui('profileView')`; Android: `decision.ui(ModerationContext.PROFILE_VIEW)` fed to the shared `blue.catbird.ui.moderation.ScreenHider` created by 01-infra Task 6) — blur/filter causes a "hidden account" interstitial with view-anyway.

**Acceptance criteria:** tab set matches gating table for: own profile, plain user, labeler, user with feedgens/starterpacks/lists; swipe + tap nav; per-tab lazy loading (a tab fetches on first focus).
**Source:** `src/view/screens/Profile.tsx`, `src/screens/Profile/Sections/Feed.tsx`.

### 1.9 Posts tab: pinned post

**Behavior:**
- `getAuthorFeed(filter=posts_and_author_threads, includePins=true)` returns the pinned post first with `reason: app.bsky.feed.defs#reasonPin`; UI shows a "Pinned" marker on the post row.
- Pin/unpin (own posts, from the post menu): optimistic post-shadow `pinned` flag, then read the current profile, and `putRecord` `app.bsky.actor.profile` with `pinnedPost = {uri, cid}` (or removed), polling `getProfile` until the change is committed; previous pinned post's shadow is un-pinned optimistically. Toast "Post pinned"/"Post unpinned"; author-feed queries invalidated.

**Acceptance criteria:** pinned post appears at top of Posts (and only there) with marker; pin survives refresh; failure rolls back both shadows.
**Endpoints:** `app.bsky.feed.getAuthorFeed`, `app.bsky.actor.getProfile`, `com.atproto.repo.putRecord` (collection `app.bsky.actor.profile`, rkey `self`).
**Source:** `src/state/queries/pinned-post.ts`, `src/lib/api/feed/author.ts` (`includePins = filter === 'posts_and_author_threads'`).

### 1.10 Feeds / Lists / Starter Packs tabs

- **Feeds** (`src/view/com/feeds/ProfileFeedgens.tsx`): paged list of the actor's feed generators (`getActorFeeds`) as cards (avatar, name, creator, like count) navigating to feed detail; empty state "You have no feeds." / "This user has no feeds."
- **Lists** (`src/view/com/lists/ProfileLists.tsx`): paged `getLists` filtered client-side to curate/mod lists (starter-pack reference lists excluded); rows navigate to list detail; empty state text + creation entry point on self.
- **Starter Packs** (`src/components/StarterPack/ProfileStarterPacks.tsx`): paged `getActorStarterPacks`; cards navigate to starter-pack detail; self empty state has "Create a Starter Pack" gated on email verification.

**Endpoints:** `app.bsky.feed.getActorFeeds`, `app.bsky.graph.getLists`, `app.bsky.graph.getActorStarterPacks`.

### 1.11 Labeler profiles: Labels tab & header variant

**Behavior** (`src/screens/Profile/Sections/Labels.tsx`, `Header/ProfileHeaderLabeler.tsx`):
- Labeler info fetched via `app.bsky.labeler.getServices` (`detailed=true`) for the profile DID when `associated.labeler`.
- Labels tab: header text "Labels are annotations on users and content. They can be used to hide, warn, and categorize the network." plus, if unsubscribed, "Subscribe to @{handle} to use these labels"; then one preference row per label value defined in `policies.labelValues` (deduped, interpreted through label-value definitions), each with Off/Warn/Hide selectors (disabled unless subscribed). Loading and error states ("There was a problem…").
- Labeler header replaces follow with "Subscribe to labeler" (writes labeler subscription into moderation prefs, INFRA-1/2) and shows a like button + like count for the labeler service record.

**Acceptance criteria:** labeler profile shows Labels first tab, squared avatar, subscribe CTA; label preference changes persist to server prefs.
**Endpoints:** `app.bsky.labeler.getServices`, `app.bsky.actor.putPreferences` (via INFRA-1), `app.bsky.feed.like` on the labeler service record.

### 1.12 Verification

**Behavior** (`src/components/verification/*`):
- `profile.verification` carries `verifications[]` (issuer, uri, isValid, createdAt), `verifiedStatus`, `trustedVerifierStatus` (`valid|invalid|none`).
- State machine (`index.ts`): role = `verifier` if `trustedVerifierStatus ∈ {valid, invalid}`; `isVerified` if either status is `valid`; `showBadge = isVerified && !prefs.hideBadges` (verification prefs from server preferences, INFRA-1).
- Badge: blue check (verified) / scalloped check (trusted verifier) / gray when invalid-but-was-verified on own profile. Tap → VerificationsDialog ("Verified by" list with issuer rows linking to verifier profiles) or VerifierDialog for verifiers.
- Viewer-as-verifier actions in profile menu: **Verify account** creates an `app.bsky.graph.verification` record `{subject: did, handle, displayName, createdAt}` on the *verifier's* PDS, then polls `getProfile` until the verification appears; **Remove verification** deletes the verifier's own verification record(s) for that subject and polls until gone.
- Edit-profile shows a warning that changing display name loses verification (§1.14).

**Acceptance criteria:** badge appears per state machine; verifier create/remove round-trips and updates the badge; `hideBadges` pref suppresses badges everywhere.
**Endpoints:** record CRUD on `app.bsky.graph.verification`; `app.bsky.actor.getProfile` polling.
**Source:** `src/components/verification/index.ts`, `VerificationCheckButton.tsx`, `src/state/queries/verification/*`.

### 1.13 Suggested follows after follow

**Behavior** (`Header/SuggestedFollows.tsx`, `src/state/queries/suggested-follows.ts`):
- On follow from the header, an accordion expands beneath the header with a grid/carousel of suggested profiles from `app.bsky.graph.getSuggestedFollowsByActor` (dismissible, collapses on unfollow or dismiss; once fully seen it doesn't re-expand).
- Note: the official app **disables this on Android** due to an RN gesture conflict — Compose has no such constraint, so Android Catbird can ship it.

**Endpoints:** `app.bsky.graph.getSuggestedFollowsByActor`.

### 1.14 Edit profile

**Behavior** (`Header/EditProfileDialog.tsx`, `src/state/queries/profile.ts` update mutation):
- Fields: banner picker, avatar picker (both removable), display name (max 64 graphemes), description (max 256 graphemes). Over-limit shows inline error and disables Save.
- Dirty tracking: Save disabled until dirty; cancel/dismiss while dirty prompts "Discard changes?".
- Verified non-verifier accounts changing display name see an error admonition: "You are verified. You will lose your verification status if you change your display name."
- Save: upload new avatar/banner blobs, `putRecord` `app.bsky.actor.profile`/`self` preserving unknown fields (uses existing record + swap CID), then poll `getProfile` until committed; toast "Profile updated".

**Acceptance criteria:** grapheme (not UTF-16) counting; discard prompt; unknown record fields (e.g. `pinnedPost`) preserved on save.
**Endpoints:** `com.atproto.repo.uploadBlob`, `com.atproto.repo.getRecord`, `com.atproto.repo.putRecord` (with `swapRecord`).

### 1.15 Profile-scoped post search

**Behavior** (`src/screens/Profile/ProfileSearch.tsx`):
- Own screen (route `ProfileSearch {name, q?}`) reusing the search shell with a fixed `author` param; placeholder "Search @{handle}'s posts" (or "Search my posts").
- Search runs `app.bsky.feed.searchPosts` with `author={handle}` plus the free-text query; paginated results as post rows.

**Endpoints:** `app.bsky.feed.searchPosts` (params include `author`, `sort`, `cursor`).

### 1.16 Followers / Following / Known Followers screens

**Behavior** (`src/screens/Profile/ProfileFollowers.tsx`, `ProfileFollows.tsx`, `KnownFollowers.tsx`):
- Paginated profile lists via `getFollowers` / `getFollows` / `getKnownFollowers`; each row: avatar, name, handle, follow/unfollow button (optimistic), bio snippet, "Follows you" chip; rows moderation-filtered.
- Empty states ("This user doesn't have any followers." etc.); logged-out gating for known-followers.

### 1.17 Live status ("Live now")

**Behavior** (`src/features/liveNow/index.tsx`, `utils.ts`, `components/LiveIndicator.tsx`, `components/LiveStatusDialog.tsx`, consumed from `Header/Shell.tsx` line 114 and `view/com/util/UserAvatar.tsx` lines 227–347):

- `app.bsky.actor.defs#profileViewDetailed.status` (a `#statusView`) carries `status` (`app.bsky.actor.status#live`), `uri`, `cid`, `isActive`, `isDisabled`, `expiresAt`, and an `app.bsky.embed.external#view` embed pointing at the stream.
- A status counts as **live for viewers** only when all of the following hold (`isStatusValidForViewers` + `useActorStatus`):
  1. `status == "app.bsky.actor.status#live"` and `uri` is present;
  2. the embed is an `app.bsky.embed.external#view`, and its apex domain (public-suffix–reduced host, `sanitizeLiveNowHost`/`getLiveNowHost`) is in the allow-list — either the per-DID exception set for the *status record's repo DID*, or the default set;
  3. `isDisabled != true`;
  4. `expiresAt` is in the future (`isStatusStillActive`), re-evaluated on a one-minute tick, and only for actors that actually have a status (the tick is not subscribed otherwise, to avoid re-rendering every feed row every minute);
  5. the actor's moderation decision does not filter the status in a list context (`moderateStatus(...).ui('contentList').filter` ⇒ treated as not-live).
- Default allowed domains (`DEFAULT_ALLOWED_DOMAINS`): `twitch.tv`, `stream.place`, `bluecast.app`, `youtube.com`, `substack.com`, `beehiiv.com`. Server config adds a global `allow` list plus per-DID `exceptions`; a DID with an exception uses *only* `DEFAULT_ALLOWED_DOMAINS + exception.allow` (it does not inherit the global `allow`). Domain names get friendly labels via `serviceUrlToNameMap` (`twitch.tv` → "Twitch", `stream.place` → "Streamplace", …).
- **Avatar treatment:** live avatars get a `negative_500` (red) border (2dp for avatars > 16pt, 1dp below) and a red "LIVE" pill centered on the avatar's bottom edge; the pill is suppressed for avatars ≤ 16pt.
- **Profile header:** when live, tapping the avatar opens the live-status dialog instead of the avatar lightbox (`Shell.tsx` `onPressAvi`); the name/handle block gets extra top padding.
- **Live status dialog:** external thumbnail (moderation-hidden via the shared hider when the media decision blurs it) with a large LIVE badge, the embed title (falling back to the URI), the nice domain, a primary **"Watch now"** button opening the external link, a profile card row with an "Open profile" button, a "Live feature is in beta" footnote, and a "Report" link that reports the `statusView` subject.
- Going live / editing live status is self-serve (self-only menu items writing `app.bsky.actor.status` rkey `self` with `putRecord` + `swapRecord` retry on `InvalidSwap`) and gated on server config. **Out of scope for this document** — Android ships the *viewer* side (badge, state, dialog, watch link-out); the go-live composer is deferred (see Risks).

**Acceptance criteria:** an allow-listed, unexpired, non-disabled live status renders the ring + LIVE pill and opens the dialog on avatar tap; a status whose host is not allow-listed, is expired, or is disabled renders as not-live everywhere; "Watch now" opens the external URL through the app's external-link path.

**Endpoints:** `app.bsky.actor.getProfile` (`status` field), `app.bsky.unspecced.getConfig` (`liveNow` allow-list — fetched by 13-shell's `ServiceConfigRepository`).
**Source:** `src/features/liveNow/index.tsx`, `src/features/liveNow/utils.ts`, `src/features/liveNow/components/LiveIndicator.tsx`, `LiveStatusDialog.tsx`.

### 1.18 Verification settings screen

**Behavior** (`src/screens/Moderation/VerificationSettings.tsx`):
- Route `/moderation/verification-settings`, title "Verification Settings", plain back button.
- A tip admonition: "Verifications on Bluesky work differently than on other platforms." with an inline "Learn more here." link to the initial-verification announcement blog post.
- While preferences are loading, a centered spinner replaces the toggle.
- A single checkbox row, icon `CircleCheck`, label **"Hide verification badges"**, bound to `preferences.verificationPrefs.hideBadges`; toggling writes `verificationPrefs` back to server preferences and the row is disabled while the write is in flight.
- Turning it on suppresses verification badges everywhere in the app (§1.12 state machine).

**Acceptance criteria:** toggle reflects the server preference on open; flipping it persists and immediately removes/restores badges on profiles and post rows; the row is non-interactive during the write.

**Endpoints:** `app.bsky.actor.getPreferences` / `putPreferences` via INFRA-1 (`PreferencesRepository.setVerificationHideBadges`).
**Ownership:** this document owns the screen; **09-moderation** only adds the navigation row that links to it.

---

## Part 2 — Gap Table

Android references are under `app/src/main/kotlin/blue/catbird/`.

| # | Feature | Android status | Android reference |
|---|---|---|---|
| 1.1 | Handle→DID resolution, `me`, retryable error states | **partial** — DID-only route works; handles hit getProfile directly (works, since getProfile accepts handles) but no retry UI, no placeholder header skeleton | `feature/profile/ProfileScreen.kt` (93–113), `navigation/Routes.kt` |
| 1.2 | Banner/avatar lightbox, labeler avatar shape, moderation blur on avatar/banner | **absent** — banner+avatar render (Coil), no lightbox, no blur, no labeler variant | `feature/profile/ProfileScreen.kt` (155–226) |
| 1.2 | LabelsOnMe / ProfileHeaderAlerts moderation strips | **absent** | — |
| 1.3 | "Follows you" chip | **absent** (`isFollowedBy` is mapped but unused in UI) | `domain/model/ProfileModels.kt`, `ProfileScreen.kt` |
| 1.3 | Verification badges + dialogs | **absent** | — |
| 1.3 | Newskie (new account) indicator | **absent** (`createdAt` not mapped) | — |
| 1.4 | Metrics links + compact formatting | **present** (StatItem row, followers/following clickable) | `ProfileScreen.kt` (300–320) |
| 1.4 | Bio rich text facets (tappable mentions/links) | **partial** — plain `Text` | `ProfileScreen.kt` (292–298) |
| 1.5 | Known followers row w/ "Followed by X, Y and N others" text | **partial** — avatar row exists via a *separate* `getKnownFollowers` call; no count text variants, no per-DID caching, fires an extra request instead of using `viewer.knownFollowers` | `ProfileViewModel.kt` (157–165), `ProfileScreen.kt` KnownFollowersRow |
| 1.6 | Follow / Following / Follow back buttons | **partial** — Follow/Following present, no "Follow back", no haptic/toast, optimistic but not shadow-centralized | `ProfileScreen.kt` (263–280), `ProfileViewModel.kt` toggleFollow |
| 1.6 | Blocked / blocked-by header states, Unblock confirm | **partial** — block toggle in menu only; no blocked header state, no confirm prompt, `blockedBy` not mapped | `ProfileViewModel.kt` toggleBlock |
| 1.6 | Message button + chat gating | **absent** on profile (chat exists elsewhere; `associated.chat` not mapped) | `feature/chat/` |
| 1.6 | Activity-subscription bell | **absent** | — |
| 1.7 | Share profile | **absent** — menu item is a no-op | `ProfileScreen.kt` (467–470) |
| 1.7 | Search posts menu item + screen | **absent** | — |
| 1.7 | Add to lists dialog | **absent** (ListRepository has add/removeMember but no profile-menu dialog) | `data/repository/ListRepository.kt` |
| 1.7 | Add to starter packs | **absent** | — |
| 1.7 | Hide reposts (repost-only mute) | **absent** | — |
| 1.7 | Mute/unmute, block/unblock, report | **present** (menu + ReportSheet) | `ProfileScreen.kt` OverflowMenu, `feature/moderation/ReportSheet` |
| 1.7 | `!no-unauthenticated` share warning; copy DID/at-uri | **absent** | — |
| 1.8 | Tabs Posts/Replies/Media/Likes | **present** (LazyColumn + sticky SecondaryTabRow; Likes self-gated) | `ProfileViewModel.kt` ProfileTab |
| 1.8 | Posts filter parity (`posts_and_author_threads` + pins) | **absent** — uses `posts_no_replies`, no `includePins` | `ProfileViewModel.kt` (47–52) |
| 1.8 | Videos tab | **absent** | — |
| 1.8 | Feeds / Starter Packs / Lists tabs + `associated`-count gating | **absent** (`associated` not mapped; ListRepository/feeds screens exist to reuse) | `feature/feeds/`, `feature/lists/` |
| 1.8 | Labels tab + labeler header | **absent** | — |
| 1.8 | Empty states with CTAs, compose FAB w/ mention, ScreenHider | **absent/partial** — plain empty list; no FAB on profile | `ProfileScreen.kt` |
| 1.9 | Pinned post display + pin/unpin | **absent** | — |
| 1.12 | Verification create/remove (verifier) | **absent** | — |
| 1.13 | Suggested follows after follow | **absent** | — |
| 1.14 | Edit profile (name/bio/avatar/banner, swapRecord) | **present** — includes swapRecord + unknown-field preservation | `feature/profile/EditProfileScreen.kt`, `EditProfileViewModel.kt` |
| 1.14 | Grapheme limits, dirty/discard prompt, verification-loss warning | **partial** — verify against `EditProfileViewModel` (limits exist but char-based); no verification warning | `EditProfileViewModel.kt` |
| 1.15 | Profile post search | **absent** — `SearchRepository.searchPosts` has no `author` param | `data/repository/SearchRepository.kt` (97–121) |
| 1.16 | Followers/Following/Known followers screens | **partial** — lists render, no follow buttons/chips in rows, raw JSON parsing | `feature/profile/FollowListScreen.kt` |
| 1.6 | Invite-friends round button on self profile | **absent** — no entry point (dialog/scanner owned by 13-shell) | `ProfileScreen.kt` header button row |
| 1.17 | Live status: `status` mapping, allow-list validation, avatar ring + LIVE pill, live dialog, "Watch now" | **absent** — `status` is not mapped from `getProfile`; no live UI anywhere | `domain/model/ProfileModels.kt`, `feature/profile/ProfileScreen.kt` |
| 1.18 | Verification settings screen (`/moderation/verification-settings`, hide-badges toggle) | **absent** — no route, no `verificationPrefs` consumer | `feature/moderation/`, `navigation/Routes.kt` |
| — | Typed-client usage in ProfileRepository | **partial** — getAuthorFeed/getActorLikes/getRecord/putRecord/uploadBlob typed; getProfile, getFollowers/getFollows/getKnownFollowers, follow/block/mute, searchActorsTypeahead, getProfiles are raw `performRequest<JsonElement>` | `data/repository/ProfileRepository.kt` |

---

## Part 3 — Implementation Plan

**Goal:** Bring the Android profile experience to feature parity with the official Bluesky app: full header (badges, chips, lightbox, moderation), the complete gated tab set (Posts w/ pins, Replies, Media, Videos, Likes, Feeds, Starter Packs, Lists, Labels), the complete overflow menu (share, profile search, add-to-lists, repost mute, verification actions), suggested follows, profile-scoped search, the verification-settings screen, and viewer-side Live Now — while migrating `ProfileRepository` fully onto the typed petrel-kotlin client.

**Architecture:** `ProfileRepository` (typed petrel-kotlin `ATProtoClient`) maps generated lexicon types into expanded domain models in `domain/model/ProfileModels.kt`; `ProfileViewModel` derives a gated tab list from `ProfileDetailed.associated` and holds per-tab paged state, consuming INFRA-4 `PostShadowManager` (post-level optimistic state, via `mergeInto` + `revision`) and `ProfileShadowManager` (follow/mute/block state, 01-infra Task 8) plus INFRA-2 `ModerationEngine` for profile/media blurring. UI stays a single `ProfileScreen` with a collapsing header + `HorizontalPager` of tab sections; auxiliary flows (edit, search, dialogs) are separate destinations/sheets. Catbird-specific chat (MLS/nest OAuth) is untouched; the message button routes into the existing chat feature.

**Tech Stack:** Kotlin 2.x, Jetpack Compose Material 3 (+ adaptive), Hilt, Room (not needed for new profile data — network-first), petrel-kotlin typed client, Coil, Timber, WorkManager untouched. Tests: JUnit4 + MockK + Robolectric (JVM), Compose UI tests where UI-critical.

**Spec:** Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/05-profiles.md`).

**Global Constraints:** Kotlin 2.x, 4-space indent, `kotlin.code.style=official`; Compose M3 + material3-adaptive; Hilt DI; Room for persistence where applicable; always prefer the typed petrel-kotlin client over `performRequest<JsonElement>`; Timber logging; minSdk 26; Conventional Commits, sealed via jj (`jj describe` + `jj new`).

---

### Task 1: ProfileRepository typed-client migration + expanded domain models

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/ProfileModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/mapper/ProfileMappers.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/mapper/ProfileMappersTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ProfileRepositoryTest.kt`

**Interfaces:**
- Consumes: petrel-kotlin generated `AppBskyActorGetProfile`, `AppBskyGraphGetFollowers/GetFollows/GetKnownFollowers`, `AppBskyGraphMuteActor/UnmuteActor`, `ComAtprotoRepoCreateRecord/DeleteRecord`, `ComAtprotoIdentityResolveHandle`.
- Produces:
```kotlin
data class ProfileDetailed(
    val did: String,
    val handle: String,
    val displayName: String?,
    val description: String?,
    val avatarUrl: String?,
    val bannerUrl: String?,
    val followersCount: Int,
    val followsCount: Int,
    val postsCount: Int,
    val createdAt: String?,          // for Newskie
    val viewer: ProfileViewerState,
    val associated: ProfileAssociated,
    val knownFollowersPreview: KnownFollowersPreview?, // from viewer.knownFollowers
    val pinnedPostUri: String?,
    val pinnedPostCid: String?,
    val verification: VerificationState?,
    val labels: List<String>,
    val indexedAt: String?,
)

data class ProfileViewerState(
    val following: String?,      // follow record uri
    val followedBy: String?,
    val muted: Boolean,
    val mutedByList: Boolean,
    val mutedOnlyReposts: Boolean,
    val blocking: String?,       // block record uri
    val blockedBy: Boolean,
    val blockingByList: Boolean,
)

data class ProfileAssociated(
    val listsCount: Int,
    val feedgensCount: Int,
    val starterPacksCount: Int,
    val isLabeler: Boolean,
    val chatAllowIncoming: String?, // "all" | "following" | "none"
    val allowSubscriptions: String?, // "followers" | "mutuals" | "none"
)

data class KnownFollowersPreview(val count: Int, val followers: List<ProfileView>)

data class VerificationState(
    val verifications: List<VerificationView>,
    val verifiedStatus: String,        // valid | invalid | none
    val trustedVerifierStatus: String,
)
data class VerificationView(
    val issuerDid: String, val issuerHandle: String?, val uri: String,
    val isValid: Boolean, val createdAt: String,
)

// ProfileView gains: val followedBy: String?  (chip in list rows) and val labels: List<String>

interface ProfileRepository { // signatures added/changed
    suspend fun resolveHandle(handle: String): Result<String>            // -> DID
    suspend fun getProfile(actor: String): Result<ProfileDetailed>       // now typed
    suspend fun muteUser(did: String, onlyReposts: Boolean = false): Result<Unit>
    // getFollowers/getFollowing/getKnownFollowers unchanged shape, typed impl
}
```

**Depends on:** none (unblocks everything else).
**Size:** M

**Steps:**
- [ ] Extend `ProfileModels.kt` with the types above (keep existing field names where already consumed to limit churn; delete the dead `isFollowing/isBlocked/...` scalars only after ViewModel migration in Task 2 — for this task keep them as computed properties: `val isFollowing get() = viewer.following != null`).
- [ ] Create `ProfileMappers.kt`: `fun AppBskyActorDefsProfileViewDetailed.toDomain(): ProfileDetailed` mapping viewer (`following?.value`, `followedBy?.value`, `muted == true`, `mutedByList != null`, `mutedOnlyReposts == true`, `blocking?.value`, `blockedBy == true`, `blockingByList != null`), `associated` (`lists ?: 0`, `feedgens ?: 0`, `starterPacks ?: 0`, `labeler == true`, `chat?.allowIncoming`, `activitySubscription?.allowSubscriptions`), `viewer.knownFollowers` → preview with `followers.map { it.toProfileView() }`, `pinnedPost?.uri?.value`/`cid?.value`, `verification` → `VerificationState`, `createdAt?.value`. Also `AppBskyActorDefsProfileView.toProfileView()`.
- [ ] Replace raw `performRequest` implementations with typed calls:
```kotlin
override suspend fun getProfile(actor: String): Result<ProfileDetailed> = runCatching {
    val response = atProtoClient.app.bsky.actor.getProfile(
        AppBskyActorGetProfileParameters(actor = ATIdentifier.parse(actor))
    )
    requireSuccess(response.responseCode, "getProfile")
    response.data?.toDomain() ?: error("getProfile returned null body")
}
```
  Same pattern for `getFollowers` (`AppBskyGraphGetFollowersParameters(actor, limit = 50, cursor)` → `data.followers.map { it.toProfileView() }`), `getFollowing` (`data.follows`), `getKnownFollowers` (`data.followers`).
- [ ] `followUser`/`blockUser` via typed `com.atproto.repo.createRecord` with `ComAtprotoRepoCreateRecordInput(repo = ATIdentifier.parse(myDid), collection = NSID.parse("app.bsky.graph.follow"), record = json { ... })` (record body stays a `JsonElement` built with `buildJsonObject`; the collection/params become typed). `unfollow`/`unblock` via typed `deleteRecord`.
- [ ] `muteUser(did, onlyReposts)` → `atProtoClient.app.bsky.graph.muteActor(AppBskyGraphMuteActorInput(actor = ATIdentifier.parse(did), onlyReposts = onlyReposts.takeIf { it }))`; `unmuteUser` → typed `unmuteActor`. Note per lexicon: a full mute replaces a repost-only scope, and `unmuteActor` clears both.
- [ ] Add `resolveHandle` via `com.atproto.identity.resolveHandle` (used by deep links `bsky.app/profile/{handle}` so ProfileScreen can accept handles; keep accepting DIDs without a resolve round-trip).
- [ ] Migrate `searchProfiles` and `fetchProfilesForOwner` to typed `searchActorsTypeahead`/`getProfiles` while in the file (spec rule: fold raw-JSON migration into touched files).
- [ ] `ProfileMappersTest`: build an `AppBskyActorDefsProfileViewDetailed` fixture with viewer + associated + knownFollowers + verification populated, assert every domain field, plus a minimal fixture (all optionals null) asserting defaults. `ProfileRepositoryTest` (MockK the `ATProtoClient` chain): 
```kotlin
@Test
fun `muteUser with onlyReposts sends scoped input`() = runTest {
    val slot = slot<AppBskyGraphMuteActorInput>()
    coEvery { graphApi.muteActor(capture(slot)) } returns emptyOkResponse()
    repo.muteUser("did:plc:abc", onlyReposts = true).getOrThrow()
    assertEquals(true, slot.captured.onlyReposts)
}
```

### Task 2: ProfileViewModel rework — viewer state, tab gating, feed filter parity, pinned post

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt` (getAuthorFeed `includePins`, `pinPost`)
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/FeedModels.kt` (`FeedPost.isPinned: Boolean = false` derived from `reasonPin`)
- Test: `app/src/test/kotlin/blue/catbird/feature/profile/ProfileViewModelTest.kt`

**Interfaces:**
- Consumes: Task 1 models; INFRA-4 `PostShadowManager` (`revision: StateFlow<Long>`, `fun mergeInto(post: FeedPost): FeedPost?`, `fun update(uri, transform)`) and `ProfileShadowManager` (`revision: StateFlow<Long>`, `fun shadow(did: String): ProfileShadow?`, `fun update(did, transform)`, `filteredAuthorDids: StateFlow<Set<String>>`) — signatures per 01-infra Tasks 7 and 8; `PostInteractionService.toggleLike/toggleRepost/toggleBookmark`; INFRA-2 `ModerationEngine.moderateProfile(subject: ModerationSubjectProfile): ModerationDecision` (signature per 01-infra Task 5).
- Produces:
```kotlin
enum class ProfileTab(val label: String) {
    LABELS("Labels"), POSTS("Posts"), REPLIES("Replies"), MEDIA("Media"),
    VIDEOS("Videos"), LIKES("Likes"), FEEDS("Feeds"),
    STARTER_PACKS("Starter Packs"), LISTS("Lists");
}

fun profileTabs(profile: ProfileDetailed, isMe: Boolean, hasSession: Boolean): List<ProfileTab>

suspend fun ProfileRepository.getAuthorFeed(
    actor: String, filter: String?, cursor: String?, includePins: Boolean = false,
): Result<FeedPage>
suspend fun ProfileRepository.setPinnedPost(uri: String?, cid: String?): Result<Unit>
```

**Depends on:** Task 1, INFRA-2, INFRA-4.
**Size:** M

**Steps:**
- [ ] Tab gating exactly per spec §1.8:
```kotlin
fun profileTabs(p: ProfileDetailed, isMe: Boolean, hasSession: Boolean): List<ProfileTab> = buildList {
    val labeler = p.associated.isLabeler
    if (labeler) add(ProfileTab.LABELS)
    if (labeler && hasSession && (isMe || listOnlyCount(p) > 0)) add(ProfileTab.LISTS)
    add(ProfileTab.POSTS)
    if (hasSession) add(ProfileTab.REPLIES)
    if (!labeler) { add(ProfileTab.MEDIA); add(ProfileTab.VIDEOS) }
    if (isMe) add(ProfileTab.LIKES)
    if (isMe || p.associated.feedgensCount > 0) add(ProfileTab.FEEDS)
    if (isMe || p.associated.starterPacksCount > 0) add(ProfileTab.STARTER_PACKS)
    if (!labeler && hasSession && (isMe || listOnlyCount(p) > 0)) add(ProfileTab.LISTS)
}
private fun listOnlyCount(p: ProfileDetailed) =
    (p.associated.listsCount - p.associated.starterPacksCount).coerceAtLeast(0)
```
- [ ] Posts tab: `getAuthorFeed(did, "posts_and_author_threads", cursor, includePins = cursor == null)`; map `AppBskyFeedDefsFeedViewPostReasonUnion.ReasonPin` → `FeedPost(isPinned = true)`. Replies `posts_with_replies`, Media `posts_with_media`, Videos `posts_with_video`.
- [ ] `setPinnedPost`: read `getSelfProfileRecord()`, copy record JsonObject with `pinnedPost` set/removed, `updateProfileRecord(record, swapRecord = cid)`; then re-fetch profile. Expose `fun togglePin(post: FeedPost)` on the ViewModel that flips the INFRA-4 post shadow's `pinned` field optimistically and un-pins the previous pinned post's shadow in the same gesture:
```kotlin
fun togglePin(post: FeedPost) = viewModelScope.launch {
    val previous = postShadowManager.shadow(post.uri)?.pinned
    val previousPinnedUri = uiState.value.profile?.pinnedPostUri
    postShadowManager.update(post.uri) { it.copy(pinned = !post.isPinned) }
    if (!post.isPinned && previousPinnedUri != null && previousPinnedUri != post.uri) {
        postShadowManager.update(previousPinnedUri) { it.copy(pinned = false) }
    }
    profileRepository.setPinnedPost(
        uri = post.uri.takeIf { !post.isPinned },
        cid = post.cid.takeIf { !post.isPinned },
    ).onFailure {
        postShadowManager.update(post.uri) { s -> s.copy(pinned = previous) }
        if (previousPinnedUri != null) postShadowManager.update(previousPinnedUri) { s -> s.copy(pinned = true) }
        _events.emit(ProfileEvent.Error("Couldn't update pinned post"))
    }.onSuccess { refreshTabs(ProfileTab.POSTS, ProfileTab.REPLIES) }
}
```
- [ ] Replace the hand-rolled `toggleLike`/`toggleRepost` blocks with INFRA-4's merge idiom (01-infra Task 7): keep the raw pages in a `MutableStateFlow<List<FeedPost>>` per tab and derive the rendered list by combining with the shadow revision — never by mutating the list in place:
```kotlin
private val rawPostsByTab = MutableStateFlow<Map<ProfileTab, List<FeedPost>>>(emptyMap())

val posts: StateFlow<List<FeedPost>> =
    combine(rawPostsByTab, selectedTab, postShadowManager.revision) { raw, tab, _ ->
        raw[tab].orEmpty().mapNotNull { postShadowManager.mergeInto(it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
```
  Route like/repost/bookmark/delete through `PostInteractionService`; delete the local rollback code and every `"optimistic_temp_uri"` sentinel in this file.
- [ ] Follow/unfollow, mute, block all write through `ProfileShadowManager` (01-infra Task 8) instead of ad-hoc ViewModel copies; derive the rendered viewer state by combining the loaded profile with the profile-shadow revision:
```kotlin
val profile: StateFlow<ProfileDetailed?> =
    combine(rawProfile, profileShadowManager.revision) { p, _ ->
        p?.let { base ->
            val shadow = profileShadowManager.shadow(base.did) ?: return@let base
            base.copy(viewer = base.viewer.copy(
                following = when (val f = shadow.followingUri) {
                    null -> base.viewer.following
                    is ShadowUri.Pending -> base.viewer.following ?: PENDING_FOLLOW_URI
                    is ShadowUri.Set -> f.uri
                    ShadowUri.Cleared -> null
                },
                muted = shadow.muted ?: base.viewer.muted,
                blocking = when (val b = shadow.blockingUri) {
                    null -> base.viewer.blocking
                    is ShadowUri.Pending -> base.viewer.blocking ?: PENDING_BLOCK_URI
                    is ShadowUri.Set -> b.uri
                    ShadowUri.Cleared -> null
                },
            ))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
```
  (`PENDING_FOLLOW_URI`/`PENDING_BLOCK_URI` are local non-null placeholders so button labels flip instantly; they are never written to the network — the same tri-state rule 01-infra Task 7 uses for `likeUri`.) Also add "Follow back" derivation (`viewer.followedBy != null && viewer.following == null`), and emit one-shot UI events (`MutableSharedFlow<ProfileEvent>`) for toasts (`Following {name}` / `No longer following {name}` / error) and for `followSucceeded` (Task 8 suggested follows). Block flow: add confirm-required event; unblock keeps confirm prompt (Task 3 UI).
- [ ] Add `muteReposts()`/`unmuteReposts()` calling `muteUser(did, onlyReposts = true)` / `unmuteUser(did)`. Repost-only mute is **not** part of `ProfileShadow` (01-infra Task 8 carries only `followingUri`/`muted`/`blockingUri`), so hold it as a local `MutableStateFlow<Boolean?>` overlay merged in the same `combine` above, and re-fetch the profile on success to converge on server truth.
- [ ] Compute `val moderation: ModerationDecision` on profile load via `moderationEngine.moderateProfile(profile.toModerationSubject())`; expose it in state for Task 3/6. Consumers read it as `moderation.ui(ModerationContext.PROFILE_VIEW)` / `ModerationContext.AVATAR` / `ModerationContext.BANNER` — never as TS-style `moderation.profileView`.
- [ ] Lazy per-tab loading stays; keyed by `ProfileTab`; Feeds/StarterPacks/Lists/Labels tabs delegate to Task 4/5 repositories.
- [ ] `ProfileViewModelTest` (Robolectric not needed; pure JVM with MockK + `StandardTestDispatcher`):
```kotlin
@Test
fun `labeler profile puts Labels first and hides Media and Videos`() {
    val p = profileFixture(associated = ProfileAssociated(
        listsCount = 3, feedgensCount = 0, starterPacksCount = 1,
        isLabeler = true, chatAllowIncoming = null, allowSubscriptions = null))
    val tabs = profileTabs(p, isMe = false, hasSession = true)
    assertEquals(ProfileTab.LABELS, tabs.first())
    assertFalse(ProfileTab.MEDIA in tabs)
    assertFalse(ProfileTab.VIDEOS in tabs)
    assertTrue(ProfileTab.LISTS in tabs) // 3 lists - 1 starterpack > 0
}
```
  Plus tests: posts tab requests `posts_and_author_threads` with pins on first page only; `togglePin` failure restores both shadows (the target's `pinned` and the previously-pinned post's); non-self profile has no LIKES; a `ProfileShadowManager.update(did) { it.copy(followingUri = ShadowUri.Pending) }` from outside the ViewModel flips the emitted `profile.viewer.following` to non-null without a refetch (proves the `revision` combine is wired, not a local copy).

### Task 3: Header parity — chips, blocked states, lightbox, known followers, moderation strips

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileHeader.kt` (extract header composables)
- Create: `app/src/main/kotlin/blue/catbird/ui/components/ImageLightbox.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/components/KnownFollowersRow.kt` (move + upgrade)
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/profile/ProfileHeaderTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/ui/components/KnownFollowersTextTest.kt`

**Interfaces:**
- Consumes: `ProfileUiState` from Task 2 (`profile`, `moderation`), `KnownFollowersPreview`; INFRA-2 `ModerationDecision.ui(ModerationContext)` → `ModerationUi(filter, blur, alert, inform, noOverride, primaryCause)` and the shared composables `ScreenHider`, `ContentHider`, `PostAlerts`, `ModerationDetailsSheet` from `blue.catbird.ui.moderation` (01-infra Task 6 — this task creates none of them); 13-shell's invite-friends entry lambda.
- Produces:
```kotlin
@Composable fun ProfileHeader(
    profile: ProfileDetailed,
    isMe: Boolean,
    moderation: ModerationDecision,
    onFollow: () -> Unit, onUnfollow: () -> Unit, onUnblock: () -> Unit,
    onEditProfile: () -> Unit, onInviteFriends: () -> Unit, onMessage: () -> Unit,
    onFollowersClick: () -> Unit, onFollowingClick: () -> Unit,
    onKnownFollowersClick: () -> Unit,
    onAvatarClick: () -> Unit, onBannerClick: () -> Unit,
    onShowModerationDetails: () -> Unit, onBack: () -> Unit,
    menu: @Composable () -> Unit,
)
fun knownFollowersText(names: List<String>, serverCount: Int): String
@Composable fun ImageLightbox(imageUrl: String, onDismiss: () -> Unit) // full-screen dialog, pinch-zoom via graphicsLayer transformable
```

**Depends on:** Task 1, Task 2, INFRA-2.
**Size:** L

**Steps:**
- [ ] Extract the header from `ProfileScreen.kt` into `ProfileHeader.kt`; keep the existing banner/avatar layout but add: labeler squared avatar (`RoundedCornerShape(12.dp)` when `associated.isLabeler`), tap targets opening `ImageLightbox`. Gate the lightbox on the INFRA-2 decision:
```kotlin
val avatarUi = moderation.ui(ModerationContext.AVATAR)
val bannerUi = moderation.ui(ModerationContext.BANNER)
// tap opens the lightbox only when not hard-blurred
val avatarClickable = !(avatarUi.blur && avatarUi.noOverride)
// blurred rendering
Modifier.then(if (avatarUi.blur) Modifier.blur(24.dp) else Modifier)
```
- [ ] Button row states per spec §1.6: self → Edit Profile **+ the round "invite friends" icon button** (`Icons.ArrowShareRight`-equivalent, `IconButton` with a 48dp touch target) calling the `onInviteFriends: () -> Unit` lambda — the invite dialog/scanner behind it is **13-shell's invite-friends task**, so this task only wires the lambda through `ProfileScreen` (no-op with a Timber warning until 13-shell lands, tracked in Risks); `viewer.blocking != null && !blockingByList` → "Unblock" with `AlertDialog` ("Unblock Account?" / "The account will be able to interact with you after unblocking."); `blockedBy` → menu only; else Message (visible when `associated.chatAllowIncoming` policy plus relationship allows — route to existing Catbird chat conversation-open flow, preserving MLS/nest paths) + Follow button with three labels (Follow / Follow back / Following).
- [ ] "Follows you" chip in the handle row: `if (profile.viewer.followedBy != null && profile.viewer.blocking == null && !profile.viewer.blockedBy)` render a `Surface(shape = RoundedCornerShape(4.dp), color = surfaceContainerHigh)` chip. Invalid handle (`handle == "handle.invalid"`) renders "⚠ Invalid Handle" bordered chip.
- [ ] Hide metrics + bio when placeholder/blocked either direction or when `moderation.ui(ModerationContext.PROFILE_VIEW).blur`; wrap the whole content in the shared `blue.catbird.ui.moderation.ScreenHider` created by 01-infra Task 6 (do **not** create a local copy — that file is the single owner):
```kotlin
val profileUi = moderation.ui(ModerationContext.PROFILE_VIEW)
ScreenHider(modui = profileUi, onBack = onBack) {
    val hideDetails = isPlaceholder || profileUi.blur ||
        profile.viewer.blocking != null || profile.viewer.blockedBy
    ProfileHeaderContent(profile = profile, showMetricsAndBio = !hideDetails, ...)
}
```
  (`ScreenHider` itself renders the "hidden account" interstitial with cause + "Show anyway" when `modui.filter || modui.blur`, respecting `noOverride`; there is no `filterOrBlur` property on `ModerationUi` — read `filter` and `blur` separately.)
- [ ] Bio: render with the app's existing rich-text/facet composable used by post rows (`ui/components` post text renderer) so mentions/links/tags are tappable; cap 15 lines with `maxLines`.
- [ ] Known followers: switch data source to `profile.knownFollowersPreview` (delete the extra `getKnownFollowers` header call in the ViewModel); implement text variants:
```kotlin
fun knownFollowersText(names: List<String>, serverCount: Int): String = when {
    names.size >= 2 && serverCount > 2 ->
        "Followed by ${names[0]}, ${names[1]}, and ${serverCount - 2} ${if (serverCount - 2 == 1) "other" else "others"}"
    names.size >= 2 -> "Followed by ${names[0]} and ${names[1]}"
    names.size == 1 && serverCount > 1 ->
        "Followed by ${names[0]} and ${serverCount - 1} ${if (serverCount - 1 == 1) "other" else "others"}"
    names.size == 1 -> "Followed by ${names[0]}"
    else -> ""
}
```
  Show only when `followers.isNotEmpty()`, not self, no block.
- [ ] Moderation strips under header: self → labels-on-me list with "Appeal" entry (opens ReportSheet in appeal mode); others → `PostAlerts(causes = moderation.allCauses)` from `blue.catbird.ui.moderation` (01-infra Task 6), whose rows open the shared `ModerationDetailsSheet` via `onShowModerationDetails`. Render the strip when `moderation.ui(ModerationContext.PROFILE_VIEW).alert || .inform`.
- [ ] Compose FAB on the profile scaffold opening the composer with `mention = profile.handle` unless self/invalid handle.
- [ ] `KnownFollowersTextTest` (JVM): the four variants + singular "1 other". `ProfileHeaderTest` (Compose UI test): render header with `followedBy` set → `onNodeWithText("Follows you").assertIsDisplayed()`; with `viewer.blocking` set → `onNodeWithText("Unblock").assertIsDisplayed()` and follow button absent.

### Task 4: Tab pager restructure + Feeds / Starter Packs / Lists sections

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/sections/ProfileFeedsSection.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/sections/ProfileListsSection.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/sections/ProfileStarterPacksSection.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/sections/ProfileEmptyState.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt` (or new `data/repository/StarterPackRepository.kt`)
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/ListModels.kt` (`StarterPackView`)
- Test: `app/src/test/kotlin/blue/catbird/feature/profile/ProfileSectionsRepositoryTest.kt`

**Interfaces:**
- Consumes: `app.bsky.feed.getActorFeeds`, `app.bsky.graph.getLists`, `app.bsky.graph.getActorStarterPacks` (all typed in petrel-kotlin); existing `ListRepository`, `FeedGenerator` model, `feature/feeds/FeedDetailScreen`, `feature/lists/ListDetailScreen` navigation.
- Produces:
```kotlin
suspend fun ProfileRepository.getActorFeeds(actor: String, cursor: String?): Result<SearchResults<FeedGenerator>>
suspend fun ProfileRepository.getActorStarterPacks(actor: String, cursor: String?): Result<StarterPackPage>
data class StarterPackView(
    val uri: String, val cid: String, val name: String, val creatorDid: String,
    val creatorHandle: String, val listItemCount: Int, val joinedWeekCount: Int, val avatarUrls: List<String?>,
)
data class StarterPackPage(val packs: List<StarterPackView>, val cursor: String?, val hasMore: Boolean)
```

**Depends on:** Task 2.
**Size:** L

**Steps:**
- [ ] Replace the single `LazyColumn` + sticky tabs with a collapsing-header layout: `Column { CollapsingHeader(ProfileHeader); PrimaryScrollableTabRow(tabs); HorizontalPager(state) { tab -> section(tab) } }` using `NestedScrollConnection` so the header collapses while any section scrolls (pattern already used nowhere else in the app — keep it self-contained in `ProfileScreen.kt`). Scrollable tab row because up to 9 tabs. Re-selecting the current tab animates its LazyList to top.
- [ ] Each section owns a `LazyColumn` keyed per tab so scroll positions are independent; sections request their first page on first composition (lazy), matching current ViewModel behavior.
- [ ] `getActorFeeds` typed impl (`AppBskyFeedGetActorFeedsParameters(actor, limit = 50, cursor)`), mapping `AppBskyFeedDefsGeneratorView` → existing `FeedGenerator` domain model (reuse the mapper in `SearchRepository`/`FeedRepository` — extract it to `data/mapper/FeedGeneratorMapper.kt` if currently private). Cards navigate to `FeedDetailScreen` route.
- [ ] Lists section reuses `ListRepository.getUserLists(actor)` filtered to `purpose != referencelist`; rows navigate to `ListDetailScreen`; self empty state links to `feature/lists` create sheet.
- [ ] `getActorStarterPacks` typed impl; `StarterPackView` mapped from `AppBskyGraphDefsStarterPackViewBasic` (record name parsed from `record` JsonElement `name` field). Card UI: name, "Starter pack by @handle", item count. Navigation: open in-app starter-pack detail if/when the starter-pack area exists; until then open `https://bsky.app/starter-pack/...` via CustomTab — record decision in code comment referencing this plan.
- [ ] `ProfileEmptyState(message: String, actionLabel: String?, onAction: (() -> Unit)?)` used by all sections with the exact strings from spec §1.8 (Posts/Media/Videos CTAs open composer; Starter Packs CTA gated: disabled with explanatory dialog when unverified email — read from session/account state if available, else always enabled and note in openQuestions).
- [ ] Repository test: MockK typed client; assert `getActorStarterPacks` maps count fields and that Lists gating math (`lists - starterPacks`) is applied in `profileTabs` (already covered in Task 2 test — here assert mapper only):
```kotlin
@Test
fun `getActorFeeds maps generator views`() = runTest {
    coEvery { feedApi.getActorFeeds(any()) } returns okResponse(
        AppBskyFeedGetActorFeedsOutput(cursor = null, feeds = listOf(generatorFixture(likeCount = 42))))
    val page = repo.getActorFeeds("did:plc:abc", null).getOrThrow()
    assertEquals(42, page.items.single().likeCount)
}
```

### Task 5: Labeler profiles — Labels section + header variant

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/sections/ProfileLabelsSection.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/LabelerRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/domain/model/LabelerModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/LabelerRepositoryTest.kt`

**Interfaces:**
- Consumes: `app.bsky.labeler.getServices` (typed: `AppBskyLabelerGetServicesParameters(dids, detailed = true)` → `LabelerViewDetailed` union arm); INFRA-1 `PreferencesRepository` — read via `preferences.map { it.moderationPrefs }` (there are no per-field accessor methods), write via `addLabeler(did)` / `removeLabeler(did)` / `setContentLabelPref(label, pref, labelerDid)`; INFRA-2 `LabelerDefinitionsRepository` (01-infra Task 4, `services/moderation/`) for label-value interpretation — the only labeler-definitions cache in the app.
- Produces:
```kotlin
data class LabelerDetails(
    val did: String,
    val likeCount: Int,
    val likedByViewer: String?,       // like record uri on the labeler service record
    val labelValues: List<InterpretedLabelDefinition>, // from LabelerDefinitionsRepository (01-infra Task 4)
)
interface LabelerRepository {
    suspend fun getLabelerDetails(did: String): Result<LabelerDetails>
}
```

**Depends on:** Task 2, Task 4 (section slot), INFRA-1, INFRA-2.
**Size:** M

**Steps:**
- [ ] `LabelerRepository.getLabelerDetails`: typed `getServices(dids = listOf(did), detailed = true)`, unwrap the `LabelerViewDetailed` union arm (error on `LabelerView`/`Unexpected`), dedupe `policies.labelValues`, resolve each through `LabelerDefinitionsRepository` (01-infra Task 4) into `InterpretedLabelDefinition` (skipping unknown/`!`-prefixed system labels per official behavior).
- [ ] ViewModel: when `profile.associated.isLabeler`, fetch labeler details alongside profile; expose `labelerState: LabelerSectionState` (Loading/Error/Loaded(subscribed, values, prefs)).
- [ ] Section UI: intro copy ("Labels are annotations on users and content…"), "Subscribe to @{handle} to use these labels" when unsubscribed, then a `LabelPreferenceRow` (Off/Warn/Hide segmented buttons, disabled unless subscribed) per value calling `preferencesRepository.setContentLabelPref(identifier, pref, labelerDid = did)`. Error state: "There was a problem communicating with the labeling service." + retry.
- [ ] Header variant: for labeler profiles replace the Follow button with "Subscribe to Labeler" (`preferencesRepository.addLabeler(did)` / `removeLabeler(did)`; the max-20 guard throws `IllegalStateException("Max 20 labelers")` per 01-infra Task 2 — catch and surface as a snackbar) and add a heart chip with the labeler like count (`app.bsky.feed.like` on the service record via the existing `PostInteractionService.like` with the labeler record uri/cid from `LabelerViewDetailed`).
- [ ] Repository test with a `getServices` fixture asserting union unwrap + dedupe:
```kotlin
@Test
fun `getLabelerDetails dedupes label values and unwraps detailed view`() = runTest {
    coEvery { labelerApi.getServices(any()) } returns okResponse(detailedServicesFixture(values = listOf("spam", "spam", "nudity")))
    val details = repo.getLabelerDetails("did:plc:labeler").getOrThrow()
    assertEquals(listOf("spam", "nudity"), details.labelValues.map { it.identifier })
}
```

### Task 6: Profile overflow menu completion

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt` (OverflowMenu → `ProfileMenu.kt`)
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileMenu.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/AddToListsSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/util/ShareUtils.kt`
- Test: `app/src/test/kotlin/blue/catbird/util/ShareUtilsTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/profile/ProfileMenuTest.kt`

**Interfaces:**
- Consumes: Task 2 ViewModel actions (`muteReposts`, `toggleMute`, `toggleBlock` w/ confirm, follow actions — all of which write through `ProfileShadowManager` per 01-infra Task 8, so the menu itself performs no optimistic bookkeeping and simply re-renders from the shadow-merged `profile` flow), `ListRepository` (`getUserLists`, `addMember`, `removeMember`), navigation lambdas.
- Produces:
```kotlin
object ShareUtils {
    fun profileShareUrl(handle: String, did: String): String =
        if (handle != "handle.invalid") "https://bsky.app/profile/$handle" else "https://bsky.app/profile/$did"
    fun shareText(context: Context, text: String) // Intent.ACTION_SEND chooser
}
@Composable fun ProfileMenu(
    profile: ProfileDetailed, isMe: Boolean, hasSession: Boolean,
    onShare: () -> Unit, onSearchPosts: () -> Unit, onAddToLists: () -> Unit,
    onToggleFollow: () -> Unit, onMuteReposts: () -> Unit, onToggleMute: () -> Unit,
    onBlock: () -> Unit, onReport: () -> Unit, onCopyDid: () -> Unit, onCopyAtUri: () -> Unit,
)
@Composable fun AddToListsSheet(profileDid: String, onDismiss: () -> Unit, viewModel: AddToListsViewModel = hiltViewModel())
```

**Depends on:** Task 2 (Task 7 for the search destination; menu item can land with it).
**Size:** M

**Steps:**
- [ ] Menu items + gating exactly per spec §1.7: Share; Search posts; (session) Follow/Unfollow only when `associated.isLabeler && !blocked` or `following && blocked`; Add to lists; Hide/Show reposts (hidden when muted/blocking/mutedByList); Mute/Unmute (hidden when blocking/mutedByList); Block/Unblock (hidden when `blockingByList`; opens confirm dialog); Report; Copy DID / Copy at:// URI (behind BuildConfig.DEBUG). "Add to starter packs" deferred (see Risks/openQuestions).
- [ ] Share: if profile labels contain `!no-unauthenticated`, show `AlertDialog` ("Note about sharing… Share anyway") first; then `ShareUtils.shareText(context, profileShareUrl(...))`.
- [ ] `AddToListsSheet` + `AddToListsViewModel`: load my curate+mod lists (`ListRepository.getUserLists(myDid)`), plus membership check via `app.bsky.graph.getListsWithMembership` if present in petrel-kotlin (it is: `AppBskyGraphGetListsWithMembership`) — one call returns lists with membership item uris; checkbox toggles call `addMember`/`removeMember` optimistically with rollback; refresh profile on dismiss.
- [ ] Wire block confirm: dialog title "Block Account?" listing consequences, destructive confirm; unblock path per header task.
- [ ] `ShareUtilsTest`: valid handle → handle URL; `handle.invalid` → DID URL. `ProfileMenuTest` (Compose): menu for a muted-by-list profile hides Mute item; menu for labeler shows "Follow account".

### Task 7: Profile-scoped post search

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/SearchRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileSearchScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileSearchViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/profile/ProfileSearchViewModelTest.kt`

**Interfaces:**
- Consumes: typed `app.bsky.feed.searchPosts` (`AppBskyFeedSearchPostsParameters(q, author, sort, cursor, limit)`).
- Produces:
```kotlin
// SearchRepository
suspend fun searchPosts(
    query: String, cursor: String? = null, sort: String? = null, author: String? = null,
): Result<SearchResults<FeedPost>>
// Routes
const val PROFILE_SEARCH = "profile/{did}/search"
fun profileSearch(did: String) = "profile/$did/search"
```

**Depends on:** Task 1 (ProfileView), Task 6 (menu entry).
**Size:** M

**Steps:**
- [ ] Migrate `SearchRepository.searchPosts` from `performRequest<JsonElement>` to the typed client while adding `author` (fold-in rule); map `AppBskyFeedDefsPostView` via the existing typed mapper used by `ProfileRepository.toDomainFeedPost` (extract shared mapper into `data/mapper/PostViewMapper.kt` to kill the duplicated raw JSON path `toFeedPostDirect`).
- [ ] `ProfileSearchViewModel(savedStateHandle["did"])`: resolve profile handle via `ProfileRepository.getProfile` (cheap, cached ok), debounced (300ms) query `StateFlow`, paged results, empty ("No results") / initial ("Search {handle}'s posts") / error states.
- [ ] Screen: top-bar `TextField` with back button, placeholder "Search @{handle}'s posts" / "Search my posts"; results reuse the post card composable with like/repost via INFRA-4.
- [ ] Test:
```kotlin
@Test
fun `search passes author handle and paginates`() = runTest {
    coEvery { searchRepository.searchPosts("cats", null, null, author = "alice.bsky.social") } returns
        Result.success(SearchResults(items = listOf(postFixture()), cursor = "c1", hasMore = true))
    vm.onQueryChanged("cats"); advanceTimeBy(301)
    assertEquals(1, vm.uiState.value.results.size)
    coVerify { searchRepository.searchPosts("cats", null, null, "alice.bsky.social") }
}
```

### Task 8: Suggested follows after follow

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/SuggestedFollowsRow.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/profile/SuggestedFollowsTest.kt`

**Interfaces:**
- Consumes: `app.bsky.graph.getSuggestedFollowsByActor` (typed).
- Produces:
```kotlin
suspend fun ProfileRepository.getSuggestedFollows(actor: String): Result<List<ProfileView>>
// ProfileUiState additions
val suggestedFollows: List<ProfileView> = emptyList()
val showSuggestedFollows: Boolean = false
```

**Depends on:** Task 2, Task 3.
**Size:** S

**Steps:**
- [ ] Repository: typed call, map `suggestions` to `ProfileView`, filter out actors already followed or blocked.
- [ ] ViewModel: on `followSucceeded`, fetch once and set `showSuggestedFollows = true`; unfollow or dismiss sets it false; a session-scoped `hasSeenAllSuggestedFollows` flag prevents re-expansion after dismiss.
- [ ] UI: `AnimatedVisibility(expandVertically)` beneath the header buttons; horizontal `LazyRow` of profile cards (avatar, name, follow button with optimistic follow via ViewModel, dismiss X). Note: safe on Compose; the official Android app disables this only due to an RN gesture bug.
- [ ] Test: follow success populates suggestions excluding already-followed fixture; dismiss clears and does not re-show on next follow.

### Task 9: Verification badges, dialogs, and verifier actions

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/verification/VerificationBadge.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/verification/VerificationsDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/VerificationRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileMenu.kt`, `ProfileHeader.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/profile/verification/VerificationStateTest.kt`

**Interfaces:**
- Consumes: `VerificationState` (Task 1); INFRA-1 `PreferencesRepository` — the hide-badges flag is derived, never read through an invented accessor: `val hideBadges: StateFlow<Boolean> = preferencesRepository.preferences.map { it.verificationPrefs.hideBadges }.stateIn(...)`; typed `com.atproto.repo.createRecord`/`deleteRecord` for `app.bsky.graph.verification`; INFRA-3 `AccountManager.currentDid` + current-account profile (for viewer verifier role).
- Produces:
```kotlin
enum class VerificationRole { DEFAULT, VERIFIER }
data class BadgeState(val role: VerificationRole, val isVerified: Boolean, val showBadge: Boolean)
fun badgeState(v: VerificationState?, hideBadges: Boolean): BadgeState
interface VerificationRepository {
    suspend fun verify(subjectDid: String, handle: String, displayName: String): Result<String> // record uri
    suspend fun removeVerifications(uris: List<String>): Result<Unit>
}
@Composable fun VerificationBadge(state: BadgeState, wasVerifiedSelf: Boolean, onClick: () -> Unit)
```

**Depends on:** Task 1, Task 3, INFRA-1, INFRA-3 (current-account profile for viewer role).
**Size:** M

**Steps:**
- [ ] Port the state machine from spec §1.12: `role = VERIFIER if trustedVerifierStatus in {valid, invalid}`; `isVerified = verifiedStatus == "valid" || trustedVerifierStatus == "valid"`; `showBadge = isVerified && !hideBadges`. Badge visibility for the header additionally follows `shouldShowVerificationCheckButton`: show for verified defaults, self-was-verified (gray), verifier-issued views, and verifier profiles.
- [ ] `VerificationBadge`: blue filled check (default) vs scalloped/star check (verifier) vs `surfaceVariant` fill for invalid/was-verified; 16–20dp inline after display name.
- [ ] `VerificationsDialog`: "Verified by" list — issuer handle rows (tap → issuer profile), createdAt date, invalid entries marked; footer link text "Verified accounts have been verified…". Verifier variant explains trusted-verifier status.
- [ ] `VerificationRepository.verify`: typed `createRecord(collection = app.bsky.graph.verification, record = {subject, handle, displayName, createdAt})` on own repo, then poll `getProfile(subjectDid)` (5 tries, 1s apart) until the verification uri appears; `removeVerifications` deletes each uri via typed `deleteRecord` and polls until gone. Refresh subject profile state after.
- [ ] Menu items in `ProfileMenu`: "Verify account"/"Remove verification" shown only when the *viewer* has verifier role and profile isn't self; each behind a confirm prompt naming the profile.
- [ ] `VerificationStateTest`: table-driven over `(verifiedStatus, trustedVerifierStatus, hideBadges)` → expected `BadgeState`, including `("invalid","none",false) → role DEFAULT, isVerified false`.

### Task 10: Follow-list screens parity (rows with follow buttons + chips)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/FollowListScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/components/ProfileRow.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/components/ProfileRowTest.kt`

**Interfaces:**
- Consumes: Task 1 typed follow-list repo methods, `ProfileView` (now with `followedBy`), ViewModel follow action, INFRA-4 `ProfileShadowManager` (`revision`, `shadow(did)`, `update(did, transform)` — 01-infra Task 8).
- Produces:
```kotlin
@Composable fun ProfileRow(
    profile: ProfileView, showFollowButton: Boolean,
    onClick: () -> Unit, onToggleFollow: () -> Unit,
)
```

**Depends on:** Task 1, INFRA-4 (01-infra Task 8).
**Size:** S

**Steps:**
- [ ] `ProfileRow`: avatar, display name, `@handle`, "Follows you" chip when `followedBy != null`, 2-line bio snippet, trailing Follow/Following button (hidden for self). `FollowListViewModel.toggleFollow(profile)` writes through `ProfileShadowManager` exactly as Task 2 does, and the list derives its rendered rows by combining raw pages with `profileShadowManager.revision` — so following someone from a follower list flips instantly on the profile screen too, and rolls back there on failure. No per-screen optimistic copies.
- [ ] Empty states: "This user doesn't have any followers." / "This user isn't following anyone." / known-followers variant; error + retry row on page failure.
- [ ] Reuse `ProfileRow` in the known-followers screen and in Task 8's suggestion cards where practical.
- [ ] Compose test: row with `followedBy` shows chip; tapping follow invokes callback once.

### Task 11: Edit profile polish — grapheme limits, discard prompt, verification warning

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/EditProfileScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/EditProfileViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/util/Graphemes.kt`
- Test: `app/src/test/kotlin/blue/catbird/util/GraphemesTest.kt`

**Interfaces:**
- Consumes: existing `getSelfProfileRecord`/`updateProfileRecord(swapRecord)` path (already preserves unknown fields incl. `pinnedPost`); Task 9 `badgeState` for the warning.
- Produces:
```kotlin
object Graphemes {
    fun count(s: String): Int {
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(s); var n = 0
        while (it.next() != java.text.BreakIterator.DONE) n++
        return n
    }
}
```

**Depends on:** Task 9 (warning only; can land with the warning behind a null-check earlier).
**Size:** S

**Steps:**
- [ ] Enforce display name ≤ 64 and description ≤ 256 **graphemes** (BreakIterator, minSdk 26 OK); inline error text + disabled Save when over.
- [ ] Dirty tracking across all four fields; system back / cancel while dirty → "Discard changes?" `AlertDialog` with destructive Discard.
- [ ] When the account is verified with role DEFAULT and displayName differs from initial, show an error-tinted admonition: "You are verified. You will lose your verification status if you change your display name."
- [ ] After successful save, poll `getProfile(self)` until `displayName`/`description` match (bounded 5×1s) before popping, then toast "Profile updated"; keep the existing swapRecord conflict handling (on `InvalidSwap`-style failure, re-fetch record and surface "Profile was changed elsewhere — try again").
- [ ] `GraphemesTest`: `count("👩‍👩‍👧‍👧") == 1`, `count("héllo") == 5`, boundary 64/65 behavior in a small validator function test.

### Task 12: Deep-link handle resolution + profile route unification

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/navigation/DeepLinkHandler.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/navigation/DeepLinkHandlerTest.kt`

**Interfaces:**
- Consumes: Task 1 `resolveHandle`.
- Produces: `Routes.profile(actor)` accepts handle or DID; ProfileViewModel resolves handles to DIDs before loading (so per-DID caches/keys stay canonical) and surfaces resolve failure as the retryable error state of spec §1.1.

**Depends on:** Task 1.
**Size:** S

**Steps:**
- [ ] ProfileViewModel: `val actor = savedStateHandle["did"]`; if not `did:`-prefixed, call `resolveHandle` first; distinguish `ResolveError` vs `ProfileError` in `ProfileUiState.error` so retry re-runs the right stage; add "Try again" button to the error state UI in `ProfileScreen`.
- [ ] Loading state renders a header skeleton (banner + avatar + two text placeholders) instead of a centered spinner.
- [ ] DeepLinkHandler already routes `bsky.app/profile/{handle}` → `Routes.profile(handleOrDid)`; add unit test that a handle deep link produces a route the ViewModel can resolve, and a `did:plc:` link skips resolution.

### Task 13: Verification settings screen (`/moderation/verification-settings`)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/VerificationSettingsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/VerificationSettingsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/moderation/VerificationSettingsViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/moderation/VerificationSettingsScreenTest.kt`

**Interfaces:**
- Consumes: INFRA-1 `PreferencesRepository` — read `val preferences: StateFlow<BskyPreferences>` and derive with `.map { it.verificationPrefs.hideBadges }`; write `suspend fun setVerificationHideBadges(hide: Boolean): Result<Unit>` (signatures per 01-infra Task 2). 13-shell's `LinkWarning`-aware external-link opener for the "Learn more here." link (until it lands, `CustomTabLauncher`).
- Produces:
```kotlin
// Routes.kt
const val MODERATION_VERIFICATION_SETTINGS = "moderation/verification-settings"

data class VerificationSettingsUiState(
    val loading: Boolean = true,
    val hideBadges: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class VerificationSettingsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {
    val uiState: StateFlow<VerificationSettingsUiState>
    fun setHideBadges(hide: Boolean)
}

@Composable fun VerificationSettingsScreen(onBack: () -> Unit, viewModel: VerificationSettingsViewModel = hiltViewModel())
```

**Depends on:** INFRA-1 (01-infra Task 2). Task 9 consumes the same preference for badge rendering but does not gate this screen.
**Ownership (normative):** this task is the SOLE declarer of the
`MODERATION_VERIFICATION_SETTINGS` constant in `Routes.kt` and the SOLE registrant of its
`composable(...)` destination in `CatbirdNavHost.kt`. **09-moderation** only adds the
"Verification settings" navigation row that calls
`navController.navigate(Routes.MODERATION_VERIFICATION_SETTINGS)` and touches neither file for
this route — declaring it twice is a Kotlin redeclaration error.
**Size:** S

**Steps:**
- [ ] `VerificationSettingsViewModel`: derive the toggle from server preferences (never a device-local copy) and keep an in-flight flag so the row disables during the write:
```kotlin
private val saving = MutableStateFlow(false)
private val error = MutableStateFlow<String?>(null)
private val loaded = MutableStateFlow(false)

val uiState: StateFlow<VerificationSettingsUiState> =
    combine(preferencesRepository.preferences, saving, error, loaded) { prefs, isSaving, err, isLoaded ->
        VerificationSettingsUiState(
            loading = !isLoaded, hideBadges = prefs.verificationPrefs.hideBadges,
            saving = isSaving, error = err,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VerificationSettingsUiState())

init {
    viewModelScope.launch { preferencesRepository.refresh(); loaded.value = true }
}

fun setHideBadges(hide: Boolean) = viewModelScope.launch {
    saving.value = true
    preferencesRepository.setVerificationHideBadges(hide)
        .onFailure { error.value = "Couldn't save verification settings" }
    saving.value = false
}
```
- [ ] Screen: `TopAppBar` titled "Verification Settings" with a back arrow; body is a settings list containing (a) a tip-styled `Card` reading "Verifications on Bluesky work differently than on other platforms." with an inline "Learn more here." link opening the initial-verification announcement blog post, and (b) a single settings row — `CircleCheck` leading icon, text "Hide verification badges", trailing `Switch(checked = state.hideBadges, enabled = !state.saving, onCheckedChange = viewModel::setHideBadges)`. While `state.loading`, replace the row with a centered `CircularProgressIndicator`. Row is a 48dp-minimum touch target with a `toggleable` semantics wrapper for TalkBack.
- [ ] `error` surfaces as a `Snackbar` and is cleared after it is shown; failure leaves the switch reflecting server state (the derived flow is the source of truth, so a failed write visually snaps back on its own).
- [ ] Register the route in `Routes.kt` + `CatbirdNavHost.kt` (no arguments); the profile/menu areas do not link to it — 09-moderation's moderation-settings list does.
- [ ] `VerificationSettingsViewModelTest` (JVM, MockK + `StandardTestDispatcher`):
```kotlin
@Test
fun `toggling hide badges writes preference and reflects server state`() = runTest {
    val prefs = MutableStateFlow(bskyPreferences(hideBadges = false))
    every { preferencesRepository.preferences } returns prefs
    coEvery { preferencesRepository.setVerificationHideBadges(true) } coAnswers {
        prefs.value = bskyPreferences(hideBadges = true); Result.success(Unit)
    }
    val vm = VerificationSettingsViewModel(preferencesRepository)
    vm.setHideBadges(true); advanceUntilIdle()
    assertTrue(vm.uiState.value.hideBadges)
    assertFalse(vm.uiState.value.saving)
    coVerify(exactly = 1) { preferencesRepository.setVerificationHideBadges(true) }
}
```
  Plus a failure case asserting `hideBadges` stays `false` and `error != null`. `VerificationSettingsScreenTest` (Compose): with `saving = true` the switch reports `assertIsNotEnabled()`; with `loading = true` the switch does not exist.

### Task 14: Live Now — live status resolution, avatar badge, live dialog

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/domain/model/LiveStatusModels.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/live/LiveStatusResolver.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/components/LiveAvatar.kt` (avatar ring + "LIVE" pill)
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/live/LiveStatusDialog.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/mapper/ProfileMappers.kt` (map `status`), `app/src/main/kotlin/blue/catbird/domain/model/ProfileModels.kt` (`ProfileDetailed.status`, `ProfileView.status`)
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileHeader.kt`, `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/services/live/LiveStatusResolverTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/components/LiveAvatarTest.kt`

**Interfaces:**
- Consumes: `app.bsky.actor.defs#statusView` off `getProfile`/`getProfiles`/profile views (typed petrel-kotlin `AppBskyActorDefsStatusView` with `AppBskyEmbedExternalView` embed); **13-shell's `ServiceConfigRepository`** for the `app.bsky.unspecced.getConfig` `liveNow` allow-list (signature per 13-shell's ServiceConfigRepository task — this document creates no config repository and issues no `getConfig` call); INFRA-2 `ModerationEngine.moderatePost(...)`-style decision on the actor for the `CONTENT_LIST` filter check (`decision.ui(ModerationContext.CONTENT_LIST).filter`); INFRA-2 `ContentHider` from `blue.catbird.ui.moderation` for the dialog thumbnail.
- Produces:
```kotlin
// domain/model/LiveStatusModels.kt
data class LiveStatus(
    val uri: String?,
    val cid: String?,
    val expiresAt: Instant?,
    val isDisabled: Boolean,
    val external: LiveExternal?,   // app.bsky.embed.external#view
)
data class LiveExternal(val uri: String, val title: String, val description: String, val thumbUrl: String?)

/** Fully-resolved, viewer-facing verdict. */
data class ResolvedLiveStatus(val isActive: Boolean, val status: LiveStatus?) {
    companion object { val NOT_LIVE = ResolvedLiveStatus(isActive = false, status = null) }
}

// services/live/LiveStatusResolver.kt
@Singleton
class LiveStatusResolver @Inject constructor(
    private val serviceConfigRepository: ServiceConfigRepository, // 13-shell
    private val moderationEngine: ModerationEngine,
    private val clock: Clock,
) {
    /** Recomputed on the one-minute tick and on config/moderation changes. */
    fun resolve(actorDid: String, status: LiveStatus?, moderation: ModerationDecision?): ResolvedLiveStatus
    fun allowedHostsFor(statusRepoDid: String): Set<String>
    companion object {
        val DEFAULT_ALLOWED_DOMAINS = setOf(
            "twitch.tv", "stream.place", "bluecast.app", "youtube.com", "substack.com", "beehiiv.com",
        )
        fun apexDomain(host: String): String          // public-suffix reduction, `nba.smart.link` special-cased
        fun liveServiceName(domain: String): String   // "twitch.tv" -> "Twitch", falls back to the domain
    }
}

// ui/components/LiveAvatar.kt
@Composable fun LiveAvatar(
    avatarUrl: String?, sizeDp: Dp, isLive: Boolean, isLabeler: Boolean = false,
    showLiveBadge: Boolean = true, onClick: (() -> Unit)? = null,
)

// feature/profile/live/LiveStatusDialog.kt
@Composable fun LiveStatusDialog(
    profile: ProfileDetailed, status: LiveStatus, moderation: ModerationDecision,
    onWatch: (String) -> Unit, onOpenProfile: () -> Unit, onReport: () -> Unit, onDismiss: () -> Unit,
)
```

**Depends on:** Task 1 (mapper + models), Task 3 (header/avatar host), INFRA-2, and 13-shell's `ServiceConfigRepository` task.
**Size:** M

**Steps:**
- [ ] Map `status` in `ProfileMappers.kt`: `AppBskyActorDefsProfileViewDetailed.status` → `LiveStatus` only when `status.status == "app.bsky.actor.status#live"`, taking `uri?.value`, `cid?.value`, `expiresAt` parsed to `Instant`, `isDisabled ?: false`, and the embed union's `AppBskyEmbedExternalView` arm → `LiveExternal(uri, title, description, thumb?.value)`; any other embed arm maps to `external = null` (which makes the status invalid downstream). Add the same field to `ProfileView` so list rows can show the badge.
- [ ] `LiveStatusResolver.resolve` implements the five validity gates of spec §1.17 in order — the "not live" fallback must be total, never a crash:
```kotlin
fun resolve(actorDid: String, status: LiveStatus?, moderation: ModerationDecision?): ResolvedLiveStatus {
    if (status == null) return ResolvedLiveStatus.NOT_LIVE
    if (moderation?.ui(ModerationContext.CONTENT_LIST)?.filter == true) return ResolvedLiveStatus.NOT_LIVE
    val uri = status.uri ?: return ResolvedLiveStatus.NOT_LIVE
    val external = status.external ?: return ResolvedLiveStatus.NOT_LIVE
    val host = runCatching { apexDomain(URI(external.uri).host.orEmpty()) }.getOrNull()
        ?: return ResolvedLiveStatus.NOT_LIVE
    // allow-list is keyed on the STATUS RECORD's repo DID, not the viewed profile's DID
    val repoDid = runCatching { AtUri.parse(uri).authority }.getOrNull() ?: actorDid
    if (host !in allowedHostsFor(repoDid)) return ResolvedLiveStatus.NOT_LIVE
    if (status.isDisabled) return ResolvedLiveStatus(isActive = false, status = status)
    val expiresAt = status.expiresAt ?: return ResolvedLiveStatus(isActive = false, status = status)
    if (!expiresAt.isAfter(clock.instant())) return ResolvedLiveStatus(isActive = false, status = status)
    return ResolvedLiveStatus(isActive = true, status = status)
}

fun allowedHostsFor(statusRepoDid: String): Set<String> {
    val config = serviceConfigRepository.serviceConfig.value
    val exception = config.liveNow.firstOrNull { it.did == statusRepoDid }
    // a DID with an exception uses DEFAULTS + its own domains only — it does NOT inherit the global allow list
    return if (exception != null) DEFAULT_ALLOWED_DOMAINS + exception.domains.map { apexDomain(it) }
    else DEFAULT_ALLOWED_DOMAINS + config.globalLiveNowDomains.map { apexDomain(it) }
}
```
  (`ServiceConfig` field names come from 13-shell's task; if it exposes only the raw `liveNow: List<LiveNowConfigEntry>` from the lexicon, `globalLiveNowDomains` is the empty set and this reduces to defaults + per-DID exceptions.)
- [ ] `apexDomain`: strip a leading `www.`, then reduce to the registrable domain using a small bundled public-suffix check (`android.net.Uri` + a `PUBLIC_SUFFIXES` set covering the multi-part TLDs the allow-list actually uses, e.g. `co.uk`); special-case `nba.smart.link` to return itself unchanged, matching `sanitizeLiveNowHost`. `liveServiceName` maps `twitch.tv`→"Twitch", `youtube.com`→"YouTube", `stream.place`→"Streamplace", `skylight.social`→"Skylight", `bluecast.app`→"Bluecast", `substack.com`→"Substack", `beehiiv.com`→"Beehiiv", `nba.com`→"NBA", `espn.com`→"ESPN", falling back to the domain string.
- [ ] Expiry tick: expose `val liveTick: Flow<Unit>` (one emission per minute) in `LiveStatusResolver` and subscribe **only** when the rendered actor actually has a non-null `status` — mirroring the official app's guard so feeds with no live actors do not recompose every minute. In `ProfileViewModel`, fold it into the profile flow:
```kotlin
val live: StateFlow<ResolvedLiveStatus> =
    combine(profile, serviceConfigRepository.serviceConfig, tickWhenHasStatus) { p, _, _ ->
        liveStatusResolver.resolve(p?.did.orEmpty(), p?.status, uiState.value.moderation)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ResolvedLiveStatus.NOT_LIVE)
```
- [ ] `LiveAvatar`: wraps the existing Coil avatar. When `isLive`, draw a `2.dp` (`1.dp` for `sizeDp <= 16.dp`) border in the theme's error/negative color following the avatar shape (circle, or `RoundedCornerShape(12.dp)` for labelers), and overlay a red "LIVE" pill centered on the bottom edge (`offset(y = sizeDp / 2)`, `RoundedCornerShape(4.dp)`, white `labelSmall` semi-bold text, 3dp/1dp padding; the pill is suppressed when `sizeDp <= 16.dp` or `showLiveBadge = false`). Replace the raw avatar in `ProfileHeader.kt` with `LiveAvatar` and reuse it wherever an avatar can be live (`ProfileRow` from Task 10, suggestion cards from Task 8).
- [ ] Header tap behavior in `ProfileHeader.kt`: when `live.isActive`, an avatar tap opens `LiveStatusDialog` **instead of** `ImageLightbox` (Task 3's lightbox path stays for the non-live case), and the name/handle block gets extra top padding so the LIVE pill does not collide with it. Banner tap is unaffected.
- [ ] `LiveStatusDialog` (M3 `ModalBottomSheet`): external thumbnail at 16:9 wrapped in `ContentHider(modui = moderation.ui(ModerationContext.CONTENT_MEDIA))` with a large LIVE badge over its top-left; title (falling back to the external URI) and the nice domain (`apexDomain` + globe icon); a filled **"Watch now"** button calling `onWatch(external.uri)` — which routes through 13-shell's external-link opener so the anti-spoof `LinkWarning` applies; a divider; a profile row (avatar, name/handle, "Open profile" secondary button); and a footer with "Live feature is in beta" plus a "Report" text link that opens the existing `ReportSheet` for the status subject.
- [ ] Go-live / edit-live-status is explicitly **out of scope** for this task (viewer side only); add a code comment on `LiveStatus` pointing at this plan and spec §1.17, and record the deferral in Risks.
- [ ] `LiveStatusResolverTest` (pure JVM, fixed `Clock`, faked `ServiceConfigRepository`):
```kotlin
@Test
fun `disallowed host is never live even when unexpired`() {
    val resolver = resolverWith(liveNow = emptyList(), now = "2026-08-24T00:00:00Z")
    val status = liveStatus(
        uri = "at://did:plc:streamer/app.bsky.actor.status/self",
        externalUri = "https://evil.example/watch",
        expiresAt = "2026-08-24T02:00:00Z",
    )
    assertFalse(resolver.resolve("did:plc:streamer", status, moderation = null).isActive)
}

@Test
fun `per-did exception does not inherit the global allow list`() {
    val resolver = resolverWith(
        globalDomains = listOf("nba.com"),
        liveNow = listOf(LiveNowConfigEntry(did = "did:plc:streamer", domains = listOf("example.tv"))),
        now = "2026-08-24T00:00:00Z",
    )
    val hosts = resolver.allowedHostsFor("did:plc:streamer")
    assertTrue("example.tv" in hosts)
    assertTrue("twitch.tv" in hosts)      // defaults always apply
    assertFalse("nba.com" in hosts)       // global allow list is NOT inherited by an exception DID
}
```
  Plus: expired `expiresAt` ⇒ `isActive == false` but `status` retained; `isDisabled` ⇒ not active; a `CONTENT_LIST`-filtered moderation decision ⇒ `NOT_LIVE` (status dropped entirely); `www.twitch.tv/foo` and `m.twitch.tv/foo` both reduce to `twitch.tv`. `LiveAvatarTest` (Compose): `isLive = true, sizeDp = 90.dp` shows the node with text "LIVE"; `sizeDp = 16.dp` does not.

---

### Task dependency order

```
INFRA-1..4 (external)          13-shell (external): ServiceConfigRepository, invite-friends, LinkWarning
Task 1 ──► Task 2 ──► Task 3 ──► Task 8
   │          ├─────► Task 4 ──► Task 5
   │          ├─────► Task 6 ──► Task 7
   │          └─────► Task 3 ──► Task 14  (+ 13-shell ServiceConfigRepository)
   ├────────► Task 10
   ├────────► Task 12
   └─(with INFRA-1/3)► Task 9 ──► Task 11

INFRA-1 ──► Task 13            (standalone screen; 09-moderation links to its route)
```
Suggested execution: 1, 2, 12, 3, 10, 4, 6, 7, 5, 9, 13, 8, 11, 14.

Task 13 has no dependency inside this document beyond INFRA-1 and can be pulled forward at any point; Task 14 is last because it needs both Task 3's header and 13-shell's `ServiceConfigRepository`.

### Total size estimate

2×L (Tasks 3, 4) + 7×M (1, 2, 5, 6, 7, 9, 14) + 5×S (8, 10, 11, 12, 13) ≈ 6–8 focused engineering days, assuming INFRA-1/2/4 land first (Tasks 2/3/5/9/13 consume them directly) and 13-shell's `ServiceConfigRepository` lands before Task 14.

### Risks

- **INFRA coupling:** Tab moderation (ScreenHider, avatar/banner blur, label preferences) is only as good as INFRA-2's port; Task 3/5 should degrade gracefully (no blur, prefs disabled) if INFRA-2 slips — gate with a feature-level nullability rather than blocking. Note that `ScreenHider`/`ContentHider`/`PostAlerts`/`ModerationDetailsSheet` live only at `ui/moderation/` (01-infra Task 6); this document must never fork a local copy.
- **13-shell cross-dependency:** three seams in this document are owned elsewhere — the invite-friends dialog + `/invite/scan` scanner (Task 3's button is only the entry point), `ServiceConfigRepository` (Task 14's allow-list source), and the `LinkWarning` external-link opener (Task 14's "Watch now"). Each is wired behind a lambda so this area can land and compile with a logged no-op if 13-shell slips.
- **Live Now is viewer-side only:** Task 14 ships the badge, resolution, dialog, and watch link-out. Going live / editing live status (writing `app.bsky.actor.status` rkey `self` with `putRecord` + `swapRecord` `InvalidSwap` retry, plus the duration picker and link-preview flow) is deliberately deferred; the self-only "Go live / Edit live status" menu items of spec §1.7 item 7 stay unimplemented until that deferral is revisited.
- **Public-suffix reduction without a full PSL:** Task 14 ships a small bundled suffix set rather than the `psl` package the official app uses. A domain added to the server allow-list under an unlisted multi-part TLD would be reduced incorrectly and read as not-live; the resolver's fallback is "not live", which is the safe direction, and the suffix set is a one-line addition when it happens.
- **Collapsing header + pager nested scroll** is the highest-UI-risk piece on Compose (fling hand-off between header and per-tab lists); prototype early in Task 4 and fall back to the current sticky-header LazyColumn per tab if unstable.
- **`getActorLikes` for other users** currently does a PDS `listRecords` fan-out; official gates Likes to self only — Task 2 adopts the official gating, deleting a fragile path (behavior change for any UI currently exposing others' likes).
- **Starter packs** have no in-app detail screen yet; Task 4 links out to bsky.app as an interim, which is a visible seam.
- **Verification polling** (create/remove/edit-save) races appview indexing; all polls are bounded with user-visible fallback ("may take a moment to appear").
- **Preserving Catbird chat:** the Message button must route through Catbird's own conversation-open flow (MLS/bsky unified chat), not the official DM model; keep gating logic (`chatAllowIncoming`) but delegate action to `feature/chat`.
