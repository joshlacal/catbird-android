# 07 — Notifications & Push: Spec, Gap Analysis, Implementation Plan

Area: Bluesky notifications (in-app feed, unread/badging, per-type settings via
putPreferencesV2, activity subscriptions, push registration + native rendering +
deep-link tap-through) for Catbird Android, at parity with the official app.

Parity target: `social-app` @ `/Users/joshlacalamito/Developer/Catbird+Petrel/social-app`
Android app: `/Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird`
Typed SDK: petrel-kotlin (`blue.catbird.petrel.generated.*`) — covers every endpoint in this area
(`AppBskyNotification{ListNotifications,GetUnreadCount,UpdateSeen,GetPreferences,PutPreferencesV2,
RegisterPush,UnregisterPush,ListActivitySubscriptions,PutActivitySubscription,Declaration,Defs}`).

**Catbird-specific constraint (PRESERVE):** MLS chat push (`mls_message`,
`key_package_replenish_request`) flows through `MLSNotificationHandler` +
`MLSPushTokenSyncWorker` and registers its token with the Catbird MLS delivery
service. Nothing in this plan removes or reroutes that path; the Bluesky social
push path is added *alongside* it in the same `FirebaseMessagingService`.

---

## Part 1 — Feature Spec (behavior extracted from social-app source)

### 1.1 Notifications screen: All / Mentions tabs

Source: `src/view/screens/Notifications.tsx`

- Screen has a two-tab pager: **All** and **Mentions**. The active tab index is
  remembered for the session (module-level `lastActiveTab`), not persisted across
  process restarts.
- Header: title "Notifications", a settings-gear button navigating to
  NotificationSettings (shows a spinner in place of the gear while the active tab
  is refreshing), and a compose FAB.
- Re-tapping the selected tab in the tab bar emits "soft reset" → scroll to top +
  load-latest behavior.
- Each tab hosts an independent notification feed. Feed queries are only
  `enabled` while the tab is focused AND active (prevents background tab fetch).
- On screen focus, the active tab calls `checkUnread`; it only *invalidates*
  (i.e. replaces list content) when the user is not scrolled down (>200px on
  web; tracked scroll state on native) so content doesn't shift under them.
- A "Load new notifications" pill appears when scrolled down OR when unread
  count > 0 (All tab only — Mentions shows the pill only when scrolled down,
  because unread state for mentions is unknown: `hasNew={false}` hardcoded).
  Pressing it: scroll to top, then truncate+refetch if new data is known to
  exist, else force a server check.
- **Mentions tab warning** (`DisabledNotificationsWarning`): if server
  preferences have `reply.list == false && quote.list == false && mention.list
  == false`, an inline warning admonition renders at the top of the Mentions
  tab: "You have completely disabled reply, quote, and mention notifications,
  so this tab will no longer update" with a link to notification settings.

Acceptance criteria:
- [ ] Two tabs, session-sticky selection, per-tab independent paging state.
- [ ] Mentions tab requests `reasons=["mention","reply","quote"]` on
      `app.bsky.notification.listNotifications`; All passes no reasons.
- [ ] Settings entry point in the header; compose FAB present.
- [ ] Load-latest pill with unread indicator on All tab.
- [ ] Mentions-disabled warning driven by server prefs.

Endpoints: `app.bsky.notification.listNotifications` (params: `limit=30`,
`cursor`, `reasons`), `app.bsky.notification.getPreferences`.

### 1.2 Feed page assembly: filtering, grouping, subject hydration

Source: `src/state/queries/notifications/util.ts`, `feed.ts`, `types.ts`

**Page fetch** (`fetchPage`, PAGE_SIZE=30 for the list, 40 for unread checks):
1. Call `listNotifications`.
2. **Moderation filter** (`shouldFilterNotif`), per notification:
   - Drop if any author label is a hideable offense (`!hide` / imperative labels
     — `labelIsHideableOffense`).
   - For `subscribed-post` reasons: drop if the post record text/facets/tags/langs
     match the user's **muted words** (INFRA-1 muted words read off
     `PreferencesRepository.preferences`, matched with INFRA-2
     `MutedWordMatcher`).
   - If the author is followed (`author.viewer.following`), never filter further.
   - Otherwise drop when the INFRA-2 `ModerationEngine.moderateNotification(...)`
     decision has `.ui(ModerationContext.CONTENT_LIST).filter` set.
3. **Grouping** (`groupNotifications`): groupable reasons are
   `like`, `repost`, `follow`, `like-via-repost`, `repost-via-repost`,
   `subscribed-post`. A notification joins an existing group when ALL hold:
   - `|indexedAt delta| < 48h`
   - same `reason` and same `reasonSubject`
   - for `follow`: same `starterPack.uri` (or both absent)
   - distinct author DIDs — EXCEPT `subscribed-post`, which groups multiple posts
     by the *same* author
   - **follow-back exception**: a `follow` notification where either candidate's
     author is already followed by the viewer (`author.viewer.following`) is
     never grouped (so "X followed you back" renders individually).
   Grouped extras land in `additional: List<Notification>`.
4. **Type mapping** (`toKnownType`): reason `like` splits into `post-like` vs
   `feedgen-like` (when `reasonSubject` contains `feed.generator`); all other
   known reasons pass through (`repost`, `mention`, `reply`, `quote`, `follow`,
   `starterpack-joined`, `verified`, `unverified`, `like-via-repost`,
   `repost-via-repost`, `subscribed-post`, `contact-match`); anything else is
   `unknown`.
5. **Subject URI** (`getSubjectUri`): reply/quote/mention/subscribed-post → the
   notification's own `uri`; post-like/repost/like-via-repost/repost-via-repost
   → the liked/reposted record's `subject.uri` (parsed from the notification
   `record`); feedgen-like → `reasonSubject`; starterpack-joined → own `uri`
   (subject resolved from `reasonSubject`).
6. **Subject hydration** (`fetchSubjects`): batch-load post subjects with
   `app.bsky.feed.getPosts` in chunks of 25 URIs, starter packs with
   `app.bsky.graph.getStarterPacks` (chunks of 25). Attach `PostView` /
   `StarterPackViewBasic` to each grouped item. Done eagerly (not lazily in UI)
   to avoid relayout.
7. `seenAt` from the response (fallback: now; NaN-guarded).

**Post-select filtering** (feed.ts `select`):
- Recompute `isRead` = `seenAt > indexedAt` for every item using the FIRST
  page's `seenAt` (because markAllRead would otherwise prematurely mark later
  pages read).
- Drop `reply` items whose `subjectUri` is in the user's threadgate-hidden
  replies set.
- For reply/mention/quote whose hydrated subject is a post: drop when the
  INFRA-2 `ModerationEngine.moderatePost(...)` decision has
  `.ui(ModerationContext.CONTENT_LIST).filter` set.

**Auto-pagination**: because server pages can come back short/empty after
filtering, the query keeps fetching next pages until it has a full page's worth
of items (PAGE_SIZE), with a 50-attempt failsafe.

**Deleted subject**: an item whose `subjectUri` is set but whose subject failed
to hydrate (deleted post) renders as nothing (skipped) — except `feedgen-like`.

Acceptance criteria:
- [ ] Grouping matches the six groupable reasons, 48h window, follow-back and
      starter-pack rules, subscribed-post same-author grouping.
- [ ] Subjects hydrated in ≤25-URI batches via typed `getPosts`/`getStarterPacks`.
- [ ] Moderation + muted-word + hidden-reply filtering applied.
- [ ] Auto-pagination fills short pages with a hard failsafe.
- [ ] isRead computed from first-page `seenAt`.

Endpoints: `app.bsky.notification.listNotifications`, `app.bsky.feed.getPosts`,
`app.bsky.graph.getStarterPacks`.

### 1.3 Unread count, polling, mark-as-read, badges

Source: `src/state/queries/notifications/unread.tsx`

- A single unread manager polls `checkUnread` every **30s** while a session
  exists and the app is foregrounded (`AppState.currentState === 'active'`).
- Poll optimization: when the unread count is already non-zero, polling is
  reduced 50% (random skip); at `>= 30` unread it stops polling entirely.
- `checkUnread` fetches the first page (limit 40, no reasons), counts unread
  items *including grouped `additional` entries*, and publishes the badge
  string: `""` (0), `"1".."29"`, or `"30+"`.
- The fetched page is cached; the feed query consumes it as its first page when
  fresh (`usableInFeed`), avoiding a duplicate fetch on tab open.
- `markAllRead`: called when the All tab renders its first page — POSTs
  `app.bsky.notification.updateSeen` with `seenAt` = the *sync timestamp of the
  cached page* (max of now / last indexedAt), then zeroes the badge and resets
  the OS app-icon badge count.
- Any incoming non-chat push invalidates the cached unread page.
- Tab bar badge shows the unread string; app icon badge is decremented/reset
  via OS APIs.

Acceptance criteria:
- [ ] 30s foreground polling with the described backoff; count includes grouped
      additional notifications; "30+" cap.
- [ ] Opening the All tab marks all read via `updateSeen` and clears badges.
- [ ] Bottom-bar Notifications badge live-updates (currently hardcoded 0 in
      Catbird).

Endpoints: `app.bsky.notification.listNotifications`,
`app.bsky.notification.updateSeen` (`getUnreadCount` exists but social-app
derives the count client-side so moderation filtering is applied; keep that
approach).

### 1.4 Notification row rendering

Source: `src/view/com/notifications/NotificationFeedItem.tsx`, `NotificationFeed.tsx`

- **reply / mention / quote** render as a full post card (the hydrated subject
  post) — same component as feed posts, with unread highlight background when
  `highlightUnread && !isRead`. Interactions (like/reply/repost) work in place
  (INFRA-4 post shadow).
- All other types render an icon + avatar row + aggregated text + optional
  subject preview (post text/embed for likes/reposts; feed name for
  feedgen-like; starter pack card for starterpack-joined):
  - post-like: heart (pink) "{A} liked your post" / "{A} and N others liked your post"
  - repost: repost icon (green) "... reposted your post"
  - follow: person-plus (blue) "... followed you"; single non-grouped
    follow with `viewer.following` where the follow record's `createdAt` is
    *newer* than the viewer's own follow rkey TID timestamp renders
    "followed you back"; starter-pack attributed follows append "via starter
    pack {name}" when all grouped members share the same starter pack.
  - feedgen-like: "... liked your custom feed"
  - starterpack-joined: starter-pack glyph, "... signed up with your starter pack"
  - verified / unverified: check glyph, "... verified you" / "... removed their
    verification from your account"
  - like-via-repost / repost-via-repost: "... liked your repost" / "... reposted
    your repost"
  - subscribed-post: "New post(s) from {A}" (groups multiple posts by one author)
  - contact-match: "Your contact {A} is on Bluesky" (behind contacts feature —
    not planned for Catbird now)
  - unknown: skipped
- **Author strip**: up to `MAX_AUTHORS = 5` avatars; if more, a "+N" chip; the
  strip is tappable to expand an inline vertical list of all grouped authors
  (name/handle rows, each navigating to the profile). Expansion is tracked per
  row.
- Row tap navigates to: post thread (likes/reposts → subject post;
  reply/mention/quote → the post itself), profile (follow, starterpack-joined
  when no pack), feed page (feedgen-like), starter pack page, or for
  subscribed-post a dedicated **activity list** screen showing the grouped
  posts (`/notifications/activity?posts=<up to 25 comma-joined URIs>` rendered
  as a `posts|uri,uri` feed) — `src/screens/Notifications/ActivityList.tsx`.
- Timestamp: relative time, full date on hover/long-press a11y label.
- Empty state: "No notifications yet!". First-load error: error banner with
  retry. Load-more error: footer row with retry.

Acceptance criteria:
- [ ] Every type above renders with correct icon/copy/aggregation and unread
      highlight; unknown types are skipped, deleted subjects are skipped.
- [ ] Expandable author strip at >1 author, capped at 5 avatars + "+N".
- [ ] Tap-through targets per type, including the subscribed-post activity list.

### 1.5 Notification settings (server-synced, per type)

Source: `src/screens/Settings/NotificationSettings/index.tsx`,
`components/PreferenceControls.tsx`, `state/queries/notifications/settings.ts`

- Preferences live on the appview: `app.bsky.notification.getPreferences` →
  `Preferences` object with:
  - **FilterablePreference** (`like`, `follow`, `reply`, `mention`, `quote`,
    `repost`, `likeViaRepost`, `repostViaRepost`): `{ list: Boolean, push:
    Boolean, include: "all" | "follows" }`
  - **Preference** (`starterpackJoined`, `subscribedPost`, `verified`,
    `unverified`): `{ list: Boolean, push: Boolean }`
  - `chat` preference exists in the lexicon but the official app sources chat
    prefs from the separate chat service; **Catbird ignores the Bluesky chat
    pref entirely — MLS chat notification prefs remain the existing local
    `SettingsRepository.notifyDirectMessages` toggle.**
- Settings screen lists one row per category with a live preview subtitle
  (e.g. "Push, In-app · Everyone"), skeleton while loading, error admonition on
  fetch failure. Each row opens a dialog with:
  - checkbox toggles: **Push notifications**, **In-app notifications** (the
    in-app/list toggle is hidden when `allowDisableInApp=false` or the pref has
    no `list` field)
  - for filterable prefs, a radio **From: Everyone / People I follow** bound to
    `include`; disabled when both channels are off.
- "Everything else" row edits `starterpackJoined` and **syncs the same value to
  `verified` and `unverified`** in one mutation; its in-app toggle is not
  disableable (`allowDisableInApp=false`).
- Updates go through `app.bsky.notification.putPreferencesV2` with a **partial
  body** (only changed keys). Optimistic cache update; on error: invalidate +
  toast "Could not update notification settings".
- If OS notification permission is not granted, the top of the screen shows an
  "Enable push notifications" row: requests permission if `canAskAgain`, else
  deep-links to the system app-notification-settings screen
  (`android.settings.APP_NOTIFICATION_SETTINGS` with the package extra).

Acceptance criteria:
- [ ] Prefs fetched typed; per-type dialogs with push/list/include controls.
- [ ] Partial putPreferencesV2 with optimistic update + rollback-by-refetch.
- [ ] verified/unverified sync with starterpackJoined.
- [ ] Permission row with request-or-open-system-settings behavior.
- [ ] `subscribedPost.list/push` also editable from the Activity screen (1.6).

Endpoints: `app.bsky.notification.getPreferences`,
`app.bsky.notification.putPreferencesV2`.

### 1.6 Activity subscriptions ("bell" on profiles)

Source: `src/components/activity-notifications/SubscribeProfileButton.tsx`,
`SubscribeProfileDialog.tsx`, `state/queries/activity-subscriptions.ts`,
`src/screens/Settings/NotificationSettings/ActivityNotificationSettings.tsx`

- **Profile bell button** next to follow/message on profile headers: outline
  bell-plus when unsubscribed, filled bell when
  `viewer.activitySubscription.post || .reply`. First-ever encounter shows a
  one-time tooltip nudge "Get notified about new posts" (device-persisted
  flag). Pressing requires verified email in the official app (gate optional
  for Catbird — nest gateway accounts are already email-verified; skip).
- **Subscribe dialog**: toggles for Posts and Replies with invariants: enabling
  Replies force-enables Posts; disabling Posts force-disables Replies. Save
  button appears only when dirty; turns destructive-red when the change removes
  both. Saves via `app.bsky.notification.putActivitySubscription {subject: did,
  activitySubscription: {post, reply}}`, then updates the profile shadow and
  the subscriptions list cache; success toasts differ for subscribe /
  unsubscribe / edit.
- **ActivityNotificationSettings screen** (`/settings/notifications/activity`):
  header block explaining the feature + inline `subscribedPost` preference
  controls (same push/list widget as 1.5), then a paged list of subscribed
  profiles via `app.bsky.notification.listActivitySubscriptions` (cursor
  paging). Each row: avatar, name/handle, preview ("Posts", "Posts, Replies",
  "None"), Edit button opening the subscribe dialog. Empty state: tip
  admonition explaining the profile bell, plus a link to activity privacy
  settings.
- **Notification declaration** (`ActivityPrivacySettings`): a PDS record
  `app.bsky.notification.declaration` rkey `self` with `allowSubscriptions:
  "followers" | "mutuals" | "none"` controlling who may subscribe to *your*
  activity. Missing record ⇒ default `"followers"`. Read via
  `com.atproto.repo.getRecord`, written via `putRecord`; optimistic cache
  update, toast on failure.
- `subscribed-post` notifications then arrive in the feed & push per 1.2/1.4/1.8.

Acceptance criteria:
- [ ] Bell button + dialog with the post/reply invariants and shadow update.
- [ ] Subscriptions management screen with paging, edit, empty state.
- [ ] Declaration record read/write with `"followers"` default.

Endpoints: `app.bsky.notification.putActivitySubscription`,
`app.bsky.notification.listActivitySubscriptions`,
`com.atproto.repo.getRecord`/`putRecord` on `app.bsky.notification.declaration`.

### 1.7 Push registration lifecycle

Source: `src/lib/notifications/notifications.ts`

- After login (and once permission is granted), the app obtains the device
  push token and calls `app.bsky.notification.registerPush` **proxied to the
  notification service** (`atproto-proxy: did:web:api.bsky.app#bsky_notif`)
  with `{serviceDid: <appview DID>, platform: "android", token, appId,
  ageRestricted}`. Registration is debounced (100ms) and re-fired whenever the
  OS rotates the token (token listener) and on every login/session-resume.
  Errors are logged, never surfaced (network errors silently ignored).
- Permission prompting: a single OS prompt per app session, requested from
  Login/StartOnboarding/Home contexts, skipped when already granted or
  permanently denied.
- On **logout / account removal**, `unregisterPush` is called for each removed
  account using a temporary resumed client per account (same payload minus
  ageRestricted).
- App icon badge: set from push `shouldSetBadge`, decremented when
  notifications are consumed, reset on markAllRead.

Acceptance criteria:
- [ ] registerPush fires on: auth success (all auth paths), token rotation,
      permission grant. Debounced/idempotent.
- [ ] unregisterPush on logout for the signed-out DID.
- [ ] One permission prompt per session max (Android 13+ `POST_NOTIFICATIONS`).

Endpoints: `app.bsky.notification.registerPush`,
`app.bsky.notification.unregisterPush`.

### 1.8 Push receipt, channels, rendering, tap-through

Source: `src/lib/hooks/useNotificationHandler.ts`

- Payload shape (data message): `{reason, uri, subject, recipientDid}` for
  social types; chat types carry `{convoId, messageId}` (Catbird: MLS payloads
  differ and are already handled — preserve).
- **Android channels**: one channel per social reason — `like`, `repost`,
  `reply`, `mention`, `quote`, `follow`, `like-via-repost`,
  `repost-via-repost`, `subscribed-post` — importance HIGH, named ("Likes",
  "Reposts", "Replies", "Mentions", "Quotes", "New followers", "Likes of your
  reposts", "Reposts of your reposts", "Activity from others"). Chat channels
  live in a "chat" channel group (Catbird already has `catbird_messages`).
- Foreground behavior: social pushes do NOT banner/alert while the app is
  foregrounded (badge only) and invalidate the cached unread page.
- **Tap-through** (`notificationToURL`): like/repost/like-via-repost/
  repost-via-repost → thread of `subject` AT-URI (fallback: notifications tab
  if not a post); reply/quote/mention/subscribed-post → thread of `uri`;
  follow/starterpack-joined → author profile (`uri` host); verified/unverified
  → notifications tab; unknown → ignore. On tap the app also invalidates the
  notification feed caches and dismisses delivered notifications.
- **Account routing**: if `recipientDid` differs from
  `AccountManager.currentDid.value`, the payload is stored, the app switches
  account via `AuthRepository.switchAccount(recipientDid)` (INFRA-3), then
  handles the payload. Dedupe guard prevents double-handling of one response.

Acceptance criteria:
- [ ] Social pushes render native notifications on per-reason channels, honor
      per-type push prefs (server) and OS channel toggles, suppress banner in
      foreground, and increment/clear badges.
- [ ] Tap opens the exact screen per the URL mapping, including cold start.
- [ ] recipientDid mismatch triggers `AuthRepository.switchAccount(did)`
      (INFRA-3) before routing.
- [ ] MLS payload types continue to work unchanged.

### 1.9 Edge cases the source encodes

- `listNotifications.seenAt` may be missing/invalid → treat as "now".
- Server pages may be empty/short after filtering → auto-paginate (≤50).
- `record` may not be a post (e.g. feedgen like) → subjectUri extraction
  guards on record `$type`.
- Grouped follow with mixed starter packs → not grouped.
- Author appears twice in a group (like + like-via-repost merge) → authors are
  de-duped by DID for display, but the count string uses author count.
- Notifications from followed users bypass moderation filtering.
- Push payload with no/unknown `reason` → ignored, logged.
- Unread page cache is per-account; an `AccountManager.currentDid` change
  resets it (INFRA-3).

---

## Part 2 — Gap Table

Android references are under
`android/Catbird/app/src/main/kotlin/blue/catbird/` unless noted.

| # | Spec feature | Android status | Android reference |
|---|---|---|---|
| 1.1 | All/Mentions tabs, session-sticky | **Absent** (single list) | `feature/notifications/NotificationsScreen.kt` |
| 1.1 | Settings gear from notifications header | **Absent** | — |
| 1.1 | Load-latest pill / soft reset | **Absent** | — |
| 1.1 | Mentions-disabled warning | **Absent** | — |
| 1.2 | listNotifications paging | **Present** (typed client) | `data/repository/NotificationRepository.kt` |
| 1.2 | `reasons` filter param | **Absent** (param exists in SDK, unused) | same |
| 1.2 | Grouping | **Partial** — naive `groupBy(reason:subject)`, no 48h window, no follow-back/starter-pack rules, groups same-author likes wrongly, loses per-notification identity | `feature/notifications/NotificationsViewModel.kt:90` |
| 1.2 | Subject hydration (getPosts/getStarterPacks) | **Absent** — only raw `record.text` extraction via JsonElement (bypasses typed models; fold migration here) | `NotificationRepository.kt:96` `extractRecordText` |
| 1.2 | Moderation/muted-word/hidden-reply filtering | **Absent** | — (needs INFRA-1/2) |
| 1.2 | Auto-pagination on short pages | **Absent** | — |
| 1.2 | isRead from seenAt | **Partial** — uses server `isRead` only | `NotificationRepository.kt:60` |
| 1.2 | Reason coverage | **Partial** — enum lacks `like-via-repost`, `repost-via-repost`, `subscribed-post`, `verified`, `unverified`, `feedgen-like`, `unknown`; unknown reasons collapse to LIKE (bug) | `domain/model/NotificationModels.kt:28` |
| 1.3 | Unread polling + badge string | **Absent** — `getUnreadCount()` exists but has zero callers | `NotificationRepository.kt:72` |
| 1.3 | markAllRead on open | **Present** (updateSeen with now-timestamp; should use synced timestamp) | `NotificationRepository.kt:80`, `NotificationsViewModel.kt:77` |
| 1.3 | Tab badge | **Absent** — plumbed but always 0 | `ui/CatbirdScaffold.kt:31`, `MainActivity.kt:110` |
| 1.4 | reply/mention/quote as full post card | **Absent** (text preview only) | `NotificationsScreen.kt` |
| 1.4 | Author strip expansion (5 + "+N") | **Partial** — avatars shown, no expansion | `NotificationsScreen.kt` |
| 1.4 | Per-type tap-through incl. activity list | **Partial** — thread/profile only | `NotificationsScreen.kt`, `navigation/Routes.kt` |
| 1.4 | Activity list screen (posts-by-uris) | **Absent** | — |
| 1.5 | Server prefs get/putPreferencesV2 | **Absent** — local-only SharedPreferences toggles | `feature/settings/NotificationSettingsViewModel.kt`, `data/settings/SettingsRepository.kt:121-155` |
| 1.5 | Per-type dialogs (push/list/include) | **Absent** | `feature/settings/NotificationSettingsScreen.kt` |
| 1.5 | Permission row / system-settings deep link | **Absent** | — |
| 1.6 | Profile bell + subscribe dialog | **Absent** | `feature/profile/ProfileScreen.kt` |
| 1.6 | listActivitySubscriptions screen | **Absent** | — |
| 1.6 | Declaration record (allowSubscriptions) | **Absent** | — |
| 1.7 | registerPush / unregisterPush | **Absent** — never called anywhere | (verified: no references in app) |
| 1.7 | Permission prompt flow | **Absent** — only a passive `canPostNotifications` check | `services/notifications/NotificationHelper.kt:224` |
| 1.8 | Social push rendering | **Absent** — types matched then logged-and-dropped | `services/notifications/MLSNotificationHandler.kt:71-117` |
| 1.8 | Per-reason channels | **Absent** — only `catbird_messages`/`catbird_system` | `services/notifications/NotificationHelper.kt:36` |
| 1.8 | Tap deep-link for social pushes | **Partial** — DeepLinkHandler handles convo extras & bsky URLs; no notification-payload path | `navigation/DeepLinkHandler.kt:30` |
| 1.8 | recipientDid account routing | **Absent** | (needs INFRA-3) |
| — | MLS push path (Catbird-only) | **Present — PRESERVE** | `MLSNotificationHandler.kt`, `workers/MLSPushTokenSyncWorker.kt` |

---

## Part 3 — Implementation Plan

**Goal:** Bring Catbird Android notifications to parity with the official
Bluesky app: correctly grouped/filtered/hydrated notification feed with
All/Mentions tabs, live unread badges, server-synced per-type preferences,
activity subscriptions, and end-to-end Bluesky push (register → render →
tap-through) — while preserving the MLS chat push pipeline untouched.

**Architecture:** A rewritten `NotificationRepository` (typed petrel-kotlin
client) produces grouped, hydrated, moderation-filtered `NotificationItem`s; a
new app-scoped `UnreadNotificationsManager` owns polling, the cached first
page, markAllRead, and the badge StateFlow consumed by `CatbirdScaffold`.
Server preferences flow through a new `NotificationPrefsRepository`
(getPreferences/putPreferencesV2) that also gates push rendering in the
existing `MLSNotificationHandler`, which gains a social branch delegating to a
new `SocialNotificationRenderer` + per-reason channels + PendingIntents routed
through `DeepLinkHandler`.

**Tech Stack:** Kotlin 2.x, Jetpack Compose Material 3 (+ adaptive), Hilt,
Room (unused here beyond existing DBs), petrel-kotlin typed client, WorkManager,
FCM, Timber, JUnit4 + MockK + Robolectric, Compose UI tests.

**Spec:** Part 1 of this document.

**Global Constraints:** Kotlin 2.x with 4-space indent; Compose M3 + adaptive
navigation; Hilt DI; petrel-kotlin typed generated client (no raw
`performRequest`, no hand-rolled JsonElement parsing except where the lexicon
type is genuinely `unknown` — the notification `record` field); Timber logging;
minSdk 26 (guard `POST_NOTIFICATIONS` behind SDK 33); Conventional Commits
sealed via jj; never remove MLS chat push or nest gateway OAuth behavior.

Shared infra referenced, not re-planned: **INFRA-1** (PreferencesRepository —
`preferences: StateFlow<BskyPreferences>`; muted words / hidden posts derived
via `preferences.map { ... }`), **INFRA-2** (ModerationEngine —
`moderateNotification`/`moderatePost` filter decisions, signatures per
01-infra; hideable-offense labels), **INFRA-3** (`AccountManager` —
`accounts`/`currentDid`/`setCurrent`/`removeAccount` — plus
`AuthRepository.switchAccount(did)`), **INFRA-4** (PostShadowManager).

---

### Task 1: Notification domain models + feed-page engine (grouping, hydration, filtering)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/NotificationModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/NotificationRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/NotificationGrouping.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/NotificationGroupingTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/NotificationRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient.app.bsky.notification.listNotifications(AppBskyNotificationListNotificationsParameters)`,
  `ATProtoClient.app.bsky.feed.getPosts`, `ATProtoClient.app.bsky.graph.getStarterPacks`,
  INFRA-2 `ModerationEngine.moderateNotification(...)` (signature per 01-infra;
  drop when the decision's `.ui(ModerationContext.CONTENT_LIST).filter` is set)
  and `ModerationEngine.moderatePost(subject: ModerationSubjectPost): ModerationDecision`,
  INFRA-2 `MutedWordMatcher.matches(...)`,
  INFRA-1 `PreferencesRepository.preferences: StateFlow<BskyPreferences>` —
  muted words derived via `preferences.map { it.moderationPrefs.mutedWords }`
  (no per-field accessor).
- Produces:
  ```kotlin
  enum class NotificationFilter { ALL, MENTIONS }

  enum class NotificationType {
      POST_LIKE, FEEDGEN_LIKE, REPOST, FOLLOW, MENTION, REPLY, QUOTE,
      STARTERPACK_JOINED, VERIFIED, UNVERIFIED,
      LIKE_VIA_REPOST, REPOST_VIA_REPOST, SUBSCRIBED_POST, UNKNOWN
  }

  data class NotificationItem(
      val key: String,                       // "notif-{uri}-{reason}"
      val type: NotificationType,
      val primary: AppNotification,          // head of the group
      val additional: List<AppNotification>, // grouped extras
      val subjectUri: String?,
      val subjectPost: FeedPost?,            // hydrated, existing domain model
      val subjectStarterPackName: String?,
      val isFollowBack: Boolean,
  ) {
      val authors: List<NotificationAuthor>
          get() = (listOf(primary.author) + additional.map { it.author })
              .distinctBy { it.did }
  }

  data class NotificationFeedPage(
      val items: List<NotificationItem>,
      val cursor: String?,
      val seenAt: Instant,
      val unreadCountOnPage: Int,
  )

  interface NotificationRepository {
      suspend fun getFeedPage(
          filter: NotificationFilter,
          cursor: String? = null,
          limit: Int = 30,
          hydrateSubjects: Boolean = true,
      ): Result<NotificationFeedPage>
      suspend fun markAllSeen(seenAt: Instant): Result<Unit>
  }
  ```

**Depends on:** INFRA-1, INFRA-2.
**Size:** L

- [ ] Extend `NotificationReason` with `LIKE_VIA_REPOST("like-via-repost")`,
      `REPOST_VIA_REPOST("repost-via-repost")`, `SUBSCRIBED_POST("subscribed-post")`,
      `VERIFIED("verified")`, `UNVERIFIED("unverified")`, `UNKNOWN("")`; fix
      `fromString` to return `UNKNOWN` (not `LIKE`) for unrecognized reasons.
      Add `NotificationAuthor.isFollowedByViewer: Boolean` and
      `followingUri: String?` (mapped from `AppBskyActorDefsProfileView.viewer`)
      and `AppNotification.starterPackUri/starterPackName: String?` (mapped
      from the typed `starterPack: AppBskyGraphDefsStarterPackViewBasic?`),
      `AppNotification.recordSubjectUri: String?` and
      `AppNotification.recordCreatedAt: String?`.
- [ ] Replace `extractRecordText`'s ad-hoc JsonElement digging with one small
      internal parser that reads `$type`, `text`, `subject.uri`, `createdAt`
      from the lexicon-`unknown` `record` field (this is the ONE legitimate
      JsonElement seam; document why). All other data comes from typed fields.
- [ ] Implement `NotificationGrouping.group(notifs: List<AppNotification>): List<NotificationItem>`
      as a pure function, port of `groupNotifications` + `toKnownType` +
      `getSubjectUri`:
  ```kotlin
  private val GROUPABLE = setOf(
      NotificationReason.LIKE, NotificationReason.REPOST, NotificationReason.FOLLOW,
      NotificationReason.LIKE_VIA_REPOST, NotificationReason.REPOST_VIA_REPOST,
      NotificationReason.SUBSCRIBED_POST,
  )
  private val GROUP_WINDOW = Duration.ofHours(48)

  fun canGroup(head: AppNotification, cand: AppNotification): Boolean {
      if (cand.reason !in GROUPABLE) return false
      if (cand.reason != head.reason || cand.reasonSubject != head.reasonSubject) return false
      if (Duration.between(head.indexedAtInstant, cand.indexedAtInstant).abs() >= GROUP_WINDOW) return false
      if (cand.reason == NotificationReason.FOLLOW && cand.starterPackUri != head.starterPackUri) return false
      val sameAuthor = cand.author.did == head.author.did
      if (sameAuthor && cand.reason != NotificationReason.SUBSCRIBED_POST) return false
      // follow-backs never group
      if (cand.reason == NotificationReason.FOLLOW &&
          (cand.author.isFollowedByViewer || head.author.isFollowedByViewer)) return false
      return true
  }
  ```
      `toType` maps `LIKE` → `FEEDGEN_LIKE` when
      `reasonSubject?.contains("app.bsky.feed.generator") == true`, else
      `POST_LIKE`. `subjectUriFor(type, notif)`: REPLY/QUOTE/MENTION/
      SUBSCRIBED_POST → `notif.uri`; POST_LIKE/REPOST/LIKE_VIA_REPOST/
      REPOST_VIA_REPOST → `notif.recordSubjectUri`; FEEDGEN_LIKE →
      `notif.reasonSubject`; STARTERPACK_JOINED → `notif.uri`.
- [ ] Compute `isFollowBack` in the grouping pass, port of the TID comparison:
      `author.followingUri`'s rkey decoded as a TID timestamp (micros since
      epoch, base32-sortable alphabet `234567abcdefghijklmnopqrstuvwxyz`)
      compared against `recordCreatedAt` millis × 1000; malformed rkey ⇒ false.
      Implement `Tid.timestampMicros(rkey: String): Long?` alongside.
- [ ] Rewrite `getFeedPage`: pass `reasons = listOf("mention","reply","quote")`
      when `filter == MENTIONS`; then run the local port of `shouldFilterNotif`
      — a private `fun shouldDrop(notif: AppNotification): Boolean` living in
      this repository (NOT in INFRA-2) that (a) drops hideable-offense author
      labels, (b) for SUBSCRIBED_POST drops when
      `MutedWordMatcher.matches(mutedWords, text, tags, altTexts,
      authorFollowed, Instant.now()) != null` with `mutedWords` read from
      `preferencesRepository.preferences.value.moderationPrefs.mutedWords`
      (INFRA-1; no per-field accessor), (c) keeps followed authors
      unconditionally, (d) otherwise drops when
      `moderationEngine.moderateNotification(...)` (signature per 01-infra)
      yields `.ui(ModerationContext.CONTENT_LIST).filter`; then group; then
      hydrate: collect post `subjectUri`s, `chunked(25)`, `app.bsky.feed.getPosts` per chunk mapped
      into the existing `FeedPost` domain model (extract the PostView→FeedPost
      mapper from `FeedRepositoryImpl` into a shared
      `data/repository/PostViewMapper.kt` if not already shared); starter-pack
      `reasonSubject`s via `app.bsky.graph.getStarterPacks` (name only).
      Items with a `subjectUri` but no hydrated subject (deleted) are dropped
      here (except FEEDGEN_LIKE). Compute per-item `isRead = seenAt > indexedAt`.
- [ ] `markAllSeen(seenAt)` takes the caller-provided sync timestamp instead of
      `Instant.now()` (spec 1.3); keep the typed `updateSeen` call.
- [ ] Tests — `NotificationGroupingTest` (pure JVM, no mocks) covering: two
      likes same subject within 48h group; 49h apart do not; same author two
      likes do not group; same author two subscribed-posts DO; follows with
      different starterPack do not group; follow-back never groups; unknown
      reason maps to UNKNOWN; feedgen-like split. Representative body:
  ```kotlin
  @Test
  fun `follow back is never grouped`() {
      val followed = notif(reason = FOLLOW, did = "did:plc:a",
          viewerFollowingUri = "at://did:me/app.bsky.graph.follow/3jt5qlzcl2s2a")
      val stranger = notif(reason = FOLLOW, did = "did:plc:b")
      val items = NotificationGrouping.group(listOf(stranger, followed))
      assertEquals(2, items.size)
      assertTrue(items.all { it.additional.isEmpty() })
  }
  ```
      `NotificationRepositoryTest` (MockK on `ATProtoClient` extension
      functions via interface seam or wrapper): mentions filter sends
      `reasons`, 26 post URIs produce two `getPosts` calls, deleted subject
      dropped, seenAt fallback to now on absent field.

### Task 2: UnreadNotificationsManager + real tab badges

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/notifications/UnreadNotificationsManager.kt`
- Modify: `app/src/main/kotlin/blue/catbird/MainActivity.kt` (pass badge flow into scaffold)
- Modify: `app/src/main/kotlin/blue/catbird/ui/CatbirdScaffold.kt` (accept `String` badge label)
- Modify: `app/src/main/kotlin/blue/catbird/di/RepositoryModule.kt` (bind singleton)
- Test: `app/src/test/kotlin/blue/catbird/data/notifications/UnreadNotificationsManagerTest.kt`

**Interfaces:**
- Consumes: Task 1 `NotificationRepository`, INFRA-3
  `AccountManager.currentDid: StateFlow<String?>`, `ProcessLifecycleOwner`.
- Produces:
  ```kotlin
  @Singleton
  class UnreadNotificationsManager @Inject constructor(
      private val repository: NotificationRepository,
      private val accountManager: AccountManager,
      @ApplicationScope private val scope: CoroutineScope,
  ) {
      val badgeLabel: StateFlow<String>          // "", "1".."29", "30+"
      val hasUnread: StateFlow<Boolean>
      suspend fun checkUnread(invalidate: Boolean = false, isPoll: Boolean = false)
      suspend fun markAllRead()
      fun consumeCachedFirstPage(): NotificationFeedPage?  // one-shot for the feed VM
      fun invalidateCache()                       // called on push receipt
      val feedInvalidations: SharedFlow<Unit>     // feed VMs refresh on emission
  }
  ```

**Depends on:** Task 1, INFRA-3.
**Size:** M

- [ ] Implement 30s polling loop bound to `ProcessLifecycleOwner` STARTED state
      and an active session; backoff per spec 1.3: skip poll when
      `unreadCount >= 30`, else 50% random skip when `unreadCount != 0`.
      Fetch with `limit = 40`, `hydrateSubjects = invalidate` (skip hydration
      for pure polls). Count unread including `additional` entries via
      `page.unreadCountOnPage`. Guard concurrent fetches with a `Mutex`.
- [ ] `markAllRead()` posts `repository.markAllSeen(cachedSyncedAt)` where
      `cachedSyncedAt = maxOf(now, lastIndexedAt)`; zero the badge; cancel any
      delivered social notifications
      (`NotificationManagerCompat.cancel` per the SOCIAL tag from Task 7).
- [ ] Reset all state (badge, cached page, poll loop) whenever
      `accountManager.currentDid` emits a different DID — per-account cache,
      INFRA-3. `AccountManager` is the only source of the current DID here;
      `SessionManager` is storage and is never read directly.
- [ ] `CatbirdScaffold`: change `unreadNotificationCount: Int` to
      `notificationBadgeLabel: String` (empty = hidden) and render
      `Badge { Text(notificationBadgeLabel) }`; `MainActivity` collects
      `unreadNotificationsManager.badgeLabel` via
      `collectAsStateWithLifecycle` and passes it down (replacing the
      hardcoded 0). Keep `unreadChatCount` wiring untouched.
- [ ] Test with `runTest` + injected `TestScope`/clock seam: poll skip at 30+,
      badge label formatting ("", "7", "30+"), account-switch reset, cached
      page consumed exactly once:
  ```kotlin
  @Test
  fun `badge caps at 30 plus`() = runTest {
      coEvery { repository.getFeedPage(any(), any(), any(), any()) } returns
          Result.success(pageWithUnread(34))
      manager.checkUnread()
      assertEquals("30+", manager.badgeLabel.value)
  }
  ```

### Task 3: Notifications screen v2 — tabs, rich rows, tap-through

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/notifications/NotificationsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/notifications/NotificationsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/notifications/NotificationRow.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (add `NOTIFICATIONS_ACTIVITY`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/notifications/NotificationsViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/notifications/NotificationRowTest.kt`

**Interfaces:**
- Consumes: Task 1 `NotificationRepository`, Task 2 `UnreadNotificationsManager`,
  Task 4 route, Task 5 `NotificationPrefsRepository` (mentions warning),
  INFRA-4 `PostShadowManager` (interactions on rendered post rows),
  existing `PostCard` composable (`ui/components/PostCard.kt`).
- Produces:
  ```kotlin
  data class NotificationsUiState(
      val filter: NotificationFilter = NotificationFilter.ALL,
      val items: List<NotificationItem> = emptyList(),
      val isLoading: Boolean = true,
      val isLoadingMore: Boolean = false,
      val cursor: String? = null,
      val hasMore: Boolean = false,
      val error: String? = null,
      val showLoadLatestPill: Boolean = false,
      val mentionsListDisabled: Boolean = false,
  )
  // per-tab state: the VM holds a Map<NotificationFilter, TabState> internally
  fun selectTab(filter: NotificationFilter)
  fun refresh()
  fun loadMore()          // auto-paginates until 30 renderable items, ≤50 attempts
  fun onLoadLatest()
  ```

**Depends on:** Tasks 1, 2, 4 (route only), 5 (warning only), INFRA-4.
**Size:** L

- [ ] ViewModel: two independent tab states; ALL tab seeds from
      `unreadManager.consumeCachedFirstPage()` when available, then
      `markAllRead()` after first page render; MENTIONS never marks read.
      Session-sticky tab index kept in a `companion object var` (parity with
      social-app's module-level `lastActiveTab`). Collect
      `unreadManager.feedInvalidations` → refresh ALL. Auto-pagination: after
      each page, if renderable item count < 30 and `hasMore`, immediately
      `loadMore()` with an attempt counter capped at 50.
- [ ] Screen: `PrimaryTabRow` with "All" / "Mentions" above a shared
      `LazyColumn` per tab (keep `PullToRefreshBox`, infinite scroll, snackbar
      patterns already in the file). Header gains a settings `IconButton`
      navigating to `Routes.SETTINGS_NOTIFICATIONS`. Re-selecting the current
      bottom-bar tab scrolls to top + `onLoadLatest()` (wire through the
      existing `SCROLL_TO_TOP_KEY` savedStateHandle mechanism used for Home in
      `CatbirdScaffold`). Load-latest pill: `AnimatedVisibility` floating chip
      shown when `showLoadLatestPill || (filter == ALL && hasUnread)`.
- [ ] `NotificationRow.kt`: 
      - REPLY/MENTION/QUOTE → render `PostCard(post = item.subjectPost!!)`
        with unread `MaterialTheme.colorScheme.primaryContainer.copy(alpha=.25f)`
        background; interactions via INFRA-4.
      - All other types → icon column (Lucide/M3 icons per type & tint per
        spec 1.4), avatar strip (`authors.take(5)`, "+N" chip when more),
        aggregated headline built with `buildAnnotatedString` (bold first
        author; "and N others"; follow-back / starter-pack variants;
        verified/unverified copy; subscribed-post "New posts from ..."),
        subject preview (post text 2-line ellipsis for like/repost families),
        relative timestamp.
      - Author-strip tap toggles an expanded inline list of author rows (each
        navigable); state hoisted per item key with
        `rememberSaveable(item.key)`.
      - Tap-through lambda: POST_LIKE/REPOST/LIKE_VIA_REPOST/REPOST_VIA_REPOST
        → `Routes.thread(item.subjectUri!!)`; REPLY/MENTION/QUOTE →
        `Routes.thread(item.primary.uri)`; FOLLOW/STARTERPACK_JOINED/VERIFIED/
        UNVERIFIED → `Routes.profile(item.primary.author.did)`; FEEDGEN_LIKE →
        `Routes.feedDetail(item.subjectUri!!)`; SUBSCRIBED_POST →
        `Routes.notificationsActivity((listOf(item.primary.uri) + item.additional.map { it.uri }).take(25))`.
        UNKNOWN rows are not emitted at all.
- [ ] Empty state "No notifications yet!" per tab; first-load error banner with
      retry; load-more error footer row with retry (mirror `NotificationFeed`'s
      three synthetic items).
- [ ] Mentions warning: collect `prefsRepository.preferences`; when
      `!reply.list && !quote.list && !mention.list` show the warning card
      (spec 1.1) as the Mentions list header, linking to notification settings.
- [ ] `NotificationsViewModelTest`: cached-page seeding, markAllRead only on
      ALL, auto-pagination stops at cap, tab isolation. Representative:
  ```kotlin
  @Test
  fun `mentions tab never marks notifications read`() = runTest {
      vm.selectTab(NotificationFilter.MENTIONS)
      advanceUntilIdle()
      coVerify(exactly = 0) { unreadManager.markAllRead() }
  }
  ```
- [ ] `NotificationRowTest` (Compose UI): grouped like row shows "and 3 others",
      strip expansion reveals 4 author rows, tapping row invokes thread
      navigation with subject URI.

### Task 4: Subscribed-post activity list screen (posts-by-URIs)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/notifications/ActivityPostsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/notifications/ActivityPostsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/notifications/ActivityPostsViewModelTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient.app.bsky.feed.getPosts`, shared `PostViewMapper`
  (Task 1), `PostCard`, INFRA-4.
- Produces:
  ```kotlin
  object Routes {
      const val NOTIFICATIONS_ACTIVITY = "notifications/activity?posts={posts}"
      fun notificationsActivity(uris: List<String>): String =
          "notifications/activity?posts=" +
              URLEncoder.encode(uris.joinToString(","), "UTF-8")
  }
  data class ActivityPostsUiState(
      val posts: List<FeedPost> = emptyList(),
      val isLoading: Boolean = true,
      val error: String? = null,
  )
  ```

**Depends on:** Task 1 (PostViewMapper), INFRA-4.
**Size:** S

- [ ] ViewModel decodes the comma-joined URI list from `SavedStateHandle`,
      chunks by 25, calls `getPosts`, maps to `FeedPost`, preserves the input
      order, no paging (fixed set — matches social-app's `posts|` feed with
      poll disabled).
- [ ] Screen: top bar "Notifications" + back; `LazyColumn` of `PostCard`s;
      empty state "No posts here" (all deleted); error retry.
- [ ] Test: order preserved, 30 URIs → two `getPosts` calls, deleted URIs
      silently absent.

### Task 5: Server-synced notification preferences (getPreferences / putPreferencesV2)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/NotificationPrefsRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/NotificationSettingsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/NotificationSettingsScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/RepositoryModule.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/NotificationPrefsRepositoryTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/NotificationSettingsViewModelTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient.app.bsky.notification.getPreferences()`,
  `putPreferencesV2(AppBskyNotificationPutPreferencesV2Input)`; generated types
  `AppBskyNotificationDefsPreferences`, `...FilterablePreference` (`list`,
  `push`, `include: "all"|"follows"`), `...Preference` (`list`, `push`).
- Produces:
  ```kotlin
  enum class PrefCategory(val hasInclude: Boolean, val allowDisableInApp: Boolean) {
      LIKE(true, true), FOLLOW(true, true), REPLY(true, true), MENTION(true, true),
      QUOTE(true, true), REPOST(true, true),
      LIKE_VIA_REPOST(true, true), REPOST_VIA_REPOST(true, true),
      SUBSCRIBED_POST(false, true),
      EVERYTHING_ELSE(false, false),   // starterpackJoined + verified + unverified
  }
  data class NotificationPref(
      val push: Boolean, val list: Boolean, val include: PrefInclude?,
  )
  enum class PrefInclude(val wire: String) { ALL("all"), FOLLOWS("follows") }

  interface NotificationPrefsRepository {
      val preferences: StateFlow<Map<PrefCategory, NotificationPref>?>  // null until loaded
      suspend fun refresh(): Result<Unit>
      suspend fun update(category: PrefCategory, pref: NotificationPref): Result<Unit>
      suspend fun isPushEnabled(reason: NotificationReason): Boolean  // for the FCM handler
  }
  ```

**Depends on:** INFRA-3 (`AccountManager.currentDid` drives the per-account
cache reset).
**Size:** M

- [ ] Implement mapping both ways between `PrefCategory` and the generated
      Preferences fields. `EVERYTHING_ELSE.update` writes the SAME
      `AppBskyNotificationDefsPreference` to `starterpackJoined`, `verified`,
      and `unverified` in ONE `putPreferencesV2` call (spec 1.5); every other
      update sends a partial input with only its own field non-null.
      Optimistic: mutate `preferences` StateFlow before the call; on failure
      call `refresh()` and surface `Result.failure` for a snackbar.
      `isPushEnabled` maps reason→category (LIKE→LIKE, STARTERPACK_JOINED/
      VERIFIED/UNVERIFIED→EVERYTHING_ELSE, etc.), defaulting to `true` when
      prefs haven't loaded (never silently drop pushes on cold start). Cache
      the last-known map in per-DID `SharedPreferences`
      (`notification_prefs_{did}` JSON via kotlinx-serialization) so the FCM
      handler can gate without a network call.
- [ ] Rework `NotificationSettingsViewModel` around the repository: expose
      `StateFlow<Map<PrefCategory, NotificationPref>?>` + `isError`; keep
      `notifyDirectMessages` (MLS DM toggle) exactly as-is, still backed by
      `SettingsRepository` — it is Catbird's chat-service pref (spec 1.5,
      preserve). Delete the six per-type local toggles from the UI once server
      prefs render (leave the `SettingsRepository` keys in place for the FCM
      fallback described in Task 7, now written-through from server prefs).
- [ ] Screen: one row per `PrefCategory` with icon + title + preview subtitle
      ("Push, In-app · Everyone" / "Off" / skeleton while `preferences == null`),
      opening a `ModalBottomSheet` with: two `Switch` rows (Push / In-app —
      In-app hidden when `!allowDisableInApp`), divider, "From" radio group
      (Everyone / People I follow) when `hasInclude`, radios disabled when
      both switches are off. Keep the existing "Direct messages" MLS row and
      add the "Activity from others" row linking to Task 6's screen. Add the
      permission banner row: shown when `!NotificationManagerCompat.from(ctx)
      .areNotificationsEnabled()`; tap requests `POST_NOTIFICATIONS` (SDK ≥33,
      via Task 8's helper) or fires
      `Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
      .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)`.
- [ ] Repository test: partial body assertion + everything-else fan-out:
  ```kotlin
  @Test
  fun `everything else updates three fields in one call`() = runTest {
      repo.update(PrefCategory.EVERYTHING_ELSE, NotificationPref(push = false, list = true, include = null))
      val input = slot<AppBskyNotificationPutPreferencesV2Input>()
      coVerify { client.putPreferencesV2Seam(capture(input)) }
      assertNotNull(input.captured.starterpackJoined)
      assertNotNull(input.captured.verified)
      assertNotNull(input.captured.unverified)
      assertNull(input.captured.like)
  }
  ```
      ViewModel test: optimistic flip then rollback on failure.

### Task 6: Activity subscriptions — profile bell, dialog, management screen, declaration

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/ActivitySubscriptionRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/SubscribeActivitySheet.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt` (bell button)
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt` (viewer state + save)
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ActivityNotificationSettingsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ActivityNotificationSettingsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ActivitySubscriptionRepositoryTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/ActivityNotificationSettingsViewModelTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient.app.bsky.notification.putActivitySubscription`,
  `listActivitySubscriptions`, `com.atproto.repo.getRecord`/`putRecord`
  (collection `app.bsky.notification.declaration`, rkey `self`), generated
  `AppBskyNotificationDefsActivitySubscription(post, reply)`,
  `AppBskyActorDefsProfileView.viewer.activitySubscription`; Task 5 repo for
  the inline `subscribedPost` controls; INFRA-3
  `AccountManager.currentDid: StateFlow<String?>` for the repo owner DID.
- Produces:
  ```kotlin
  data class ActivitySubscription(val post: Boolean, val reply: Boolean) {
      val isActive: Boolean get() = post || reply
  }
  enum class AllowSubscriptions(val wire: String) { FOLLOWERS("followers"), MUTUALS("mutuals"), NONE("none") }

  interface ActivitySubscriptionRepository {
      suspend fun setSubscription(subjectDid: String, sub: ActivitySubscription): Result<ActivitySubscription>
      suspend fun listSubscriptions(cursor: String?): Result<Pair<List<ProfileSummary>, String?>>
      suspend fun getDeclaration(): Result<AllowSubscriptions>   // missing record ⇒ FOLLOWERS
      suspend fun setDeclaration(value: AllowSubscriptions): Result<Unit>
  }
  ```
  (`ProfileSummary` = existing profile domain model in `domain/model/ProfileModels.kt`,
  extended with `activitySubscription: ActivitySubscription?`.)

**Depends on:** Task 5, INFRA-3; profile-area plan owns `ProfileScreen`
layout — coordinate the button slot, this task owns the bell + sheet.
**Size:** M

- [ ] Repository: typed calls; `getDeclaration` maps a RecordNotFound error to
      `Result.success(FOLLOWERS)` (spec 1.6); `setDeclaration` calls
      `putRecord(repo = accountManager.currentDid.value!!,
      collection = "app.bsky.notification.declaration",
      rkey = "self", record = AppBskyNotificationDeclaration.Main(allowSubscriptions = value.wire))`.
- [ ] Profile bell: `IconButton` beside follow — `Icons.Outlined.NotificationAdd`
      unsubscribed, `Icons.Filled.NotificationsActive` subscribed (from
      `viewer.activitySubscription` on the loaded profile; map it into the
      profile domain model in `ProfileViewModel`). Shown only for other users'
      profiles that aren't blocked/blocking. One-time tooltip nudge backed by
      a `SettingsRepository` boolean `activitySubscriptionNudged`.
- [ ] `SubscribeActivitySheet`: M3 `ModalBottomSheet`, "Keep me posted" title,
      Posts/Replies switches with the invariants (`reply on ⇒ post on`,
      `post off ⇒ reply off`), Save button only when dirty (error color when
      turning both off), inline error text on failure, toasts per spec 1.6.
      On success update the profile state in `ProfileViewModel` (and INFRA-4
      profile shadow if profiles are shadowed by then).
- [ ] Management screen at `Routes.SETTINGS_NOTIFICATIONS_ACTIVITY =
      "settings/notifications/activity"`: header explainer + inline
      `PrefCategory.SUBSCRIBED_POST` controls (reuse Task 5's sheet content as
      an embedded composable), cursor-paged subscription list with per-row
      Edit → `SubscribeActivitySheet`, unsubscribed rows removed from the list
      on save, empty-state tip card describing the profile bell. Declaration
      picker (Followers / Mutuals / No one) at the bottom — Catbird places
      ActivityPrivacySettings here rather than a separate privacy screen.
- [ ] Tests: declaration default on missing record; reply-implies-post
      invariant at the ViewModel level; list pagination appends and Edit→
      unsubscribe removes the row.

### Task 7: Bluesky push registration (registerPush / unregisterPush)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/notifications/BskyPushRegistrar.kt`
- Create: `app/src/main/kotlin/blue/catbird/workers/BskyPushTokenSyncWorker.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/auth/MLSAuthenticatedWorkScheduler.kt` (also enqueue Bsky sync)
- Modify: `app/src/main/kotlin/blue/catbird/data/auth/AuthRepository.kt` (logout → unregister)
- Modify: `app/src/main/kotlin/blue/catbird/services/notifications/MLSNotificationHandler.kt` (`onNewToken` also enqueues Bsky sync)
- Test: `app/src/test/kotlin/blue/catbird/services/notifications/BskyPushRegistrarTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient.app.bsky.notification.registerPush(AppBskyNotificationRegisterPushInput)`,
  `unregisterPush(...)`, `FirebaseMessagingSupport.currentTokenOrNull(context)`,
  `NetworkService.setServiceDID(did, namespace)` (petrel-kotlin proxy support —
  verified present: adds `atproto-proxy` for endpoints matching a namespace),
  INFRA-3 `AccountManager.currentDid: StateFlow<String?>`.
- Produces:
  ```kotlin
  @Singleton
  class BskyPushRegistrar @Inject constructor(
      private val atProtoClient: ATProtoClient,
      private val accountManager: AccountManager,
  ) {
      suspend fun register(token: String): Result<Unit>
      suspend fun unregister(token: String, did: String): Result<Unit>
      companion object {
          const val APPVIEW_DID = "did:web:api.bsky.app"
          const val NOTIF_PROXY = "did:web:api.bsky.app#bsky_notif"
          const val APP_ID = "blue.catbird"
      }
  }
  ```

**Depends on:** INFRA-3. Independent of Tasks 1–6.
**Size:** M

- [ ] `register`: skip when `accountManager.currentDid.value == null`; build
      `AppBskyNotificationRegisterPushInput(serviceDid = DID(APPVIEW_DID),
      token = token, platform = "android", appId = APP_ID, ageRestricted = false)`
      and call the typed extension with the `bsky_notif` proxy configured via
      `setServiceDID(NOTIF_PROXY, "app.bsky.notification")` once at client
      setup (scoped: only registerPush/unregisterPush need the courier proxy —
      if namespace-level proxying would also divert listNotifications, instead
      set/clear the service DID around the call inside a mutex; note this in
      the code). Idempotence: remember the last `(did, token)` registered in
      per-DID SharedPreferences and no-op on repeats (replaces social-app's
      debounce).
- [ ] `BskyPushTokenSyncWorker`: `@HiltWorker` `CoroutineWorker` mirroring
      `MLSPushTokenSyncWorker`'s shape (unique work
      `"bsky-push-token-sync"`, `ExistingWorkPolicy.REPLACE`, network-connected
      constraint, exponential backoff); resolves the token from input data or
      `FirebaseMessagingSupport`, calls `registrar.register`. Enqueue from:
      `MLSAuthenticatedWorkScheduler` (covers all four auth paths — verified
      that `scheduleAuthenticatedMLSWork()` runs on restore/OAuth/gateway/
      callback), and `MLSNotificationHandler.onNewToken` alongside the
      existing MLS enqueue. **Do not modify the MLS worker itself.**
- [ ] Logout / account removal: in `AuthRepository`'s sign-out path and in the
      INFRA-3 `AccountManager.removeAccount(did)` path, best-effort
      `registrar.unregister(currentToken, did)` before the session is torn
      down (fire in `NonCancellable` scope; log-and-continue on failure).
      After `AuthRepository.switchAccount(did)` completes, re-enqueue
      `BskyPushTokenSyncWorker` so the new DID registers its token.
- [ ] Test: register no-ops without session; repeat token skips network call;
      input carries `platform=android`, `appId=blue.catbird`:
  ```kotlin
  @Test
  fun `register is idempotent per token`() = runTest {
      registrar.register("tok-1"); registrar.register("tok-1")
      coVerify(exactly = 1) { client.registerPushSeam(any()) }
  }
  ```

### Task 8: Social push rendering, channels, permission flow, tap deep-links

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/services/notifications/MLSNotificationHandler.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/notifications/SocialNotificationRenderer.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/notifications/NotificationHelper.kt` (per-reason channels)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/DeepLinkHandler.kt`
- Modify: `app/src/main/kotlin/blue/catbird/MainActivity.kt` (permission request once per session)
- Modify: `app/src/main/AndroidManifest.xml` (`POST_NOTIFICATIONS` permission)
- Test: `app/src/test/kotlin/blue/catbird/services/notifications/SocialNotificationRendererTest.kt` (Robolectric)
- Test: `app/src/test/kotlin/blue/catbird/navigation/DeepLinkHandlerNotificationTest.kt`

**Interfaces:**
- Consumes: Task 5 `NotificationPrefsRepository.isPushEnabled(reason)`, Task 2
  `UnreadNotificationsManager.invalidateCache()`, INFRA-3
  `AccountManager.currentDid: StateFlow<String?>` (recipientDid check) and
  `AuthRepository.switchAccount(did): Result<Unit>` (the switch), existing
  `NotificationHelper.canPostNotifications`.
- Produces:
  ```kotlin
  data class SocialPushPayload(
      val reason: NotificationReason,
      val uri: String,          // notification record at-uri
      val subject: String?,     // subject at-uri (like/repost families)
      val recipientDid: String?,
      val title: String?,       // courier-provided display strings, if present
      val body: String?,
  ) {
      companion object {
          fun fromData(data: Map<String, String>): SocialPushPayload?
      }
  }
  object SocialNotificationRenderer {
      fun show(context: Context, payload: SocialPushPayload)
      fun channelIdFor(reason: NotificationReason): String   // == reason.apiValue
      /** Port of notificationToURL: internal nav route or null. */
      fun routeFor(payload: SocialPushPayload): String?
  }
  ```

**Depends on:** Tasks 2, 5, 7; INFRA-3.
**Size:** L

- [ ] `NotificationHelper.createNotificationChannels`: additionally create the
      nine per-reason channels (`like`, `repost`, `reply`, `mention`, `quote`,
      `follow`, `like-via-repost`, `repost-via-repost`, `subscribed-post`),
      `IMPORTANCE_HIGH`, human names per spec 1.8. Keep `catbird_messages` /
      `catbird_system` untouched. Group the social channels under a
      `"bluesky"` `NotificationChannelGroup` ("Bluesky activity").
- [ ] `MLSNotificationHandler.onMessageReceived`: replace the six
      log-and-drop branches with one:
  ```kotlin
  else -> {
      val payload = SocialPushPayload.fromData(data)
      when {
          payload == null -> Log.w(TAG, "Unknown push type: $type")
          else -> handleSocialPush(payload)
      }
  }
  ```
      `handleSocialPush`: (1) `unreadManager.invalidateCache()`; (2) drop when
      `!prefsRepository.isPushEnabled(payload.reason)` (cached read — no
      network in the service); keep honoring the legacy
      `settingsRepository.notify*` booleans as a secondary gate so existing
      user choices survive the migration; (3) suppress the banner when the
      app is foregrounded (`ProcessLifecycleOwner.get().lifecycle.currentState
      .isAtLeast(RESUMED)` → badge-only, still invalidate); (4) else
      `SocialNotificationRenderer.show(...)`. MLS branches (`mls_message`,
      `key_package_replenish_request`, legacy aliases) remain byte-identical.
- [ ] `SocialNotificationRenderer.show`: build content title/body from the
      courier `title`/`body` when present, else a reason-generic fallback
      ("New like", "New follower", ...). `setSmallIcon(R.drawable.ic_notification)`
      (add a proper monochrome asset — stop using
      `android.R.drawable.ic_dialog_email` for social), channel
      `channelIdFor(reason)`, `setAutoCancel(true)`, tag `"bsky-social"`, id
      `payload.uri.hashCode()`, `setGroup("bsky-social")` + a summary
      notification for grouped display. Content `PendingIntent` → MainActivity
      with extras `notification_route` (= `routeFor(payload)` or the
      notifications tab) and `notification_recipient_did`.
- [ ] `routeFor` (port of `notificationToURL`, spec 1.8): parse at-uris with
      the existing at-uri helpers; like/repost families → `Routes.thread(subject)`
      when the collection is `app.bsky.feed.post`, else `Routes.NOTIFICATIONS`;
      reply/quote/mention/subscribed-post → `Routes.thread(uri)`;
      follow/starterpack-joined → `Routes.profile(host(uri))`;
      verified/unverified → `Routes.NOTIFICATIONS`; unknown → null (no intent
      posted... still render, route to `Routes.NOTIFICATIONS`).
- [ ] `DeepLinkHandler.parse`: before the conversation-extra branch, handle
      `intent.getStringExtra("notification_route")` → return
      `DeepLinkResult(route = it)`; when `notification_recipient_did` is
      present and differs from `accountManager.currentDid.value`, return a new
      `DeepLinkResult(requiredDid = recipientDid, route = route)` field and
      let `MainActivity` call `authRepository.switchAccount(requiredDid)`
      (INFRA-3) before navigating (store as pending exactly like
      `pendingDeepLink` today). `SessionManager` is never called directly for
      switching or for reading the active DID.
- [ ] Permission flow: add `<uses-permission android:name=
      "android.permission.POST_NOTIFICATIONS"/>`; in `MainActivity`, after
      authentication, if SDK ≥ 33 and permission not granted and not yet asked
      this process (companion `var askedThisSession`), launch
      `ActivityResultContracts.RequestPermission()`; on grant, enqueue
      `BskyPushTokenSyncWorker` (Task 7) so registration follows permission.
- [ ] Robolectric test: given a `like` payload with a post subject, `show`
      posts exactly one notification on channel `"like"` whose contentIntent
      extras carry `notification_route == Routes.thread(subjectUri)`; prefs
      gate drops the post when `isPushEnabled == false`. DeepLinkHandler test:
      notification_route intent wins over conversation extras; recipient-DID
      mismatch surfaces `requiredDid`.
  ```kotlin
  @Test
  fun `like push routes to subject thread`() {
      val payload = SocialPushPayload(
          reason = NotificationReason.LIKE,
          uri = "at://did:plc:liker/app.bsky.feed.like/3k",
          subject = "at://did:plc:me/app.bsky.feed.post/3j",
          recipientDid = "did:plc:me", title = null, body = null,
      )
      assertEquals(Routes.thread("at://did:plc:me/app.bsky.feed.post/3j"),
          SocialNotificationRenderer.routeFor(payload))
  }
  ```

### Task 9: End-to-end wiring pass + verification

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/di/RepositoryModule.kt` (all new bindings)
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/notifications/NotificationsScreenTest.kt`

**Interfaces:** none new — integration only.
**Depends on:** Tasks 1–8.
**Size:** S

- [ ] Hilt bindings for `NotificationPrefsRepository`,
      `ActivitySubscriptionRepository`, `UnreadNotificationsManager`,
      `BskyPushRegistrar`; `@ApplicationScope CoroutineScope` provider if not
      already present.
- [ ] Compose UI test: seeded fake repository → tabs render, switching to
      Mentions shows only mention/reply/quote items, badge label appears on
      the bottom bar item.
- [ ] Manual verification per workspace done-criteria: build, install, log in,
      confirm (a) notifications list groups correctly against a real account,
      (b) badge appears and clears on opening All, (c) a real push (send a
      like from a second account) renders on the `like` channel and taps
      through to the thread, (d) MLS DM push still renders. Capture
      screenshots + `./scripts/catbird-logs.sh` output; report exactly what
      was and wasn't observable.

---

### Task dependency order

```
INFRA-1..4 (external)
Task 1 (models + engine)          ── depends on INFRA-1, INFRA-2
Task 5 (server prefs)             ── independent of 1; INFRA-3
Task 7 (push registration)        ── independent; INFRA-3
Task 2 (unread manager + badges)  ── after 1; INFRA-3
Task 4 (activity posts screen)    ── after 1
Task 6 (activity subscriptions)   ── after 5
Task 3 (screen v2)                ── after 1, 2, 4, 5; INFRA-4
Task 8 (push rendering + deep links) ── after 2, 5, 7; INFRA-3
Task 9 (wiring + E2E verify)      ── last
```
Parallel lanes: {1→2→3}, {5→6}, {7} can proceed concurrently; 4 rides the
first lane; 8 joins the lanes; 9 closes.

### Total size estimate

L(1) + M(2) + L(3) + S(4) + M(5) + M(6) + M(7) + L(8) + S(9) ≈ **3 L + 4 M + 2 S**
— roughly 3–4 focused engineer-weeks including tests, dominated by Tasks 1/3/8.

### Risks

1. **Push delivery path is unproven for third-party clients.** `registerPush`
   against Bluesky's courier (`did:web:api.bsky.app#bsky_notif`) with
   `appId = "blue.catbird"` assumes the courier will deliver FCM messages to a
   non-Bluesky Firebase project. If it only pushes to `xyz.blueskyweb.app`'s
   sender, Catbird needs its own relay — the workspace already contains
   `bluesky-push-notifier` / `catbird-firehose` (consumer-push) for exactly
   this. Task 7's `BskyPushRegistrar` isolates the registration target so
   swapping the endpoint (Catbird relay via nest) is a one-file change; Task 8
   is delivery-source-agnostic (it keys off the data payload shape). Spike
   this FIRST during Task 7.
2. **Petrel-kotlin proxy scoping**: `setServiceDID` matches by endpoint
   namespace prefix; naive `app.bsky.notification` scoping would proxy
   `listNotifications` to the courier too. Task 7 explicitly handles this
   (per-call set/clear under a mutex); verify against the nest gateway which
   may strip or rewrite `atproto-proxy`.
3. **Moderation fidelity** depends on INFRA-2's `ModerationEngine.moderateNotification(...)`
   (defined in 01-infra alongside `moderatePost`/`moderateProfile`) landing
   first; until it does, Task 1's private `shouldDrop` seam ships with the
   hideable-offense + `MutedWordMatcher` subset only, so swapping in the full
   decision is additive and touches one function.
4. **`record` remains lexicon-`unknown`** — the one JsonElement parse is
   quarantined in Task 1; a future Petrel codegen improvement (typed unions
   for known record shapes) would delete it.
5. **FCM absence**: Firebase config is optional in Catbird builds; every push
   task must remain no-op-clean without it (existing
   `FirebaseMessagingSupport` pattern already guarantees this — keep using it).
6. **Account switching (INFRA-3 `AccountManager` + `AuthRepository.switchAccount`)**
   gates recipient-DID routing and per-account
   unread caches; if INFRA-3 slips, Task 8 ships with a
   "wrong-account → open notifications tab of current account" fallback and a
   TODO-free guard (`requiredDid` handling behind a feature flag defaulting
   off).
