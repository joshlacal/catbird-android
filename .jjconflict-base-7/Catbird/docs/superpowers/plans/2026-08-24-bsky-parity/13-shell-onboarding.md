# 13 — App Shell, Onboarding, Auth & Platform Integration

Program: Bluesky official-app parity for Catbird Android.
Parity target: `social-app/` (TypeScript/React Native) at `/Users/joshlacalamito/Developer/Catbird+Petrel/social-app`.
Android app: `/Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird/app/src/main/kotlin/blue/catbird`.
All social-app paths below are relative to `social-app/src/`; all Android paths are relative to `android/Catbird/`.

---

## Part 1 — Feature Spec

### 1.1 Logged-out landing ("splash" screen)

**Source:** `view/com/auth/SplashScreen.tsx`, `view/com/auth/LoggedOut.tsx`, `state/shell/logged-out.tsx`, `state/shell/landing.tsx`

**Behavior:**
- When no session exists (or the user explicitly requests the logged-out view), the shell shows a full-screen landing with logo, "Create account" (primary) and "Sign in" (secondary) buttons, plus an app-language dropdown.
- `LoggedOut.tsx` is a screen-state machine: `S_LoginOrCreateAccount | S_Login | S_CreateAccount | S_StarterPack | S_GroupChatJoinRequest`. Initial state derives from `requestedAccountSwitchTo` ("new" → CreateAccount, "starterpack" → StarterPack landing, "groupchat" → group-chat join landing, a DID → Login pre-filled with that account). A dismissable variant exists when a session is present but the user opened the logged-out view (back chevron dismisses back to the app).
- An "active starter pack" (`state/shell/landing.tsx`) captured from a `/start/:name/:rkey` or `/starter-pack/...` link before login surfaces a starter-pack card during signup and drives post-onboarding follows.

**Acceptance criteria:**
- Unauthenticated cold start lands on Create-account/Sign-in landing (never directly in a login form).
- "Sign in" with previously-known accounts goes to the account chooser first; with none, directly to the login form.
- Landing is reachable from the account switcher ("Add another account") without destroying the current session (multi-account, INFRA-3).

**Endpoints:** none (pure shell).

**Edge cases:** starter-pack fetch failing silently hides the card; back gesture from Login with known accounts returns to ChooseAccount, not to landing.

### 1.2 Login flow (5 forms)

**Source:** `screens/Login/index.tsx`, `LoginForm.tsx`, `ChooseAccountForm.tsx`, `ForgotPasswordForm.tsx`, `SetNewPasswordForm.tsx`, `PasswordUpdatedForm.tsx`

**Behavior:**
- Form state machine with directional slide transitions: `ChooseAccount → Login → ForgotPassword → SetNewPassword → PasswordUpdated`.
- **ChooseAccount:** lists stored accounts (avatar, handle); selecting one pre-fills service URL + handle and jumps to Login; "Other account" opens a blank Login.
- **Login:** hosting-provider selector (default `https://bsky.social`, editable via a server-input dialog), identifier (handle/email/DID), password, 2FA field. `useServiceQuery` calls `com.atproto.server.describeServer` for the chosen host; failure shows "Unable to contact your service. Please check your Internet connection." with retry. On `AuthFactorTokenRequired` error, an email-2FA code field appears (`authFactorToken`, uppercased display, controlled input). Failed-attempt count and time-to-success are tracked.
- **ForgotPassword:** email + service host → `com.atproto.server.requestPasswordReset`.
- **SetNewPassword:** reset code + new password → `com.atproto.server.resetPassword`.
- **PasswordUpdated:** confirmation; "Okay" returns to Login.

**Acceptance criteria:** all five forms reachable in order; back always returns one step (Login backs to ChooseAccount only when accounts exist); errors render inline, never as toasts; service description failure blocks submit with retry affordance.

**Endpoints:** `com.atproto.server.describeServer`, `com.atproto.server.createSession` (password path), `com.atproto.server.requestPasswordReset`, `com.atproto.server.resetPassword`.

**Catbird note:** Android production auth is the **nest gateway OAuth flow** (must be preserved). Official-parity password login and reset flows are additive; the gateway remains the default path. See open question OQ-1.

### 1.3 Signup flow

**Source:** `screens/Signup/index.tsx`, `state.ts`, `StepInfo/`, `StepHandle/`, `StepCaptcha/`, `screens/SignupQueued.tsx`

**Behavior:**
- Three steps — INFO → HANDLE → CAPTCHA — with "Step N of {2|3}" header (captcha step hidden when `describeServer.phoneVerificationRequired` is false). Reducer-driven state: serviceUrl, serviceDescription, userDomain (first of `availableUserDomains`), dateOfBirth (defaults to 20 years ago), email, password, inviteCode, handle, error + errorField, plus telemetry (field-error counts, backgrounding count, signup duration).
- **StepInfo:** hosting provider selector (re-fetches `describeServer` on change; loading + error/retry states), invite code field only when `inviteCodeRequired`, email (validated), password, birthdate picker. Under-13 is refused; under-18 restricts adult content downstream. `Policies.tsx` renders the server's terms/privacy links from `describeServer.links`. Server-fetch error shows retry.
- **StepHandle:** handle text field validated locally (`validateServiceHandle`: charset, length, no leading/trailing hyphen) against `userDomain`; debounced availability via `com.atproto.temp.checkHandleAvailability`, with suggestion chips from the same response when taken. Full handle preview `@handle.bsky.social`.
- **StepCaptcha:** WebView to `{serviceUrl}/gate/signup?handle=…&state={nanoid}&colorScheme=…` restricted to an allow-list of hosts (bsky.social, bsky.app, staging hosts, hcaptcha hosts). On Android the app first fetches a **Play Integrity** token (`getIntegrityToken('signup')`, warmed up when the Signup screen mounts) and appends `platform=android&token=…&payload=…`. Success redirect back to `redirectHost` with matching `state` + `code` triggers submit with `verificationCode=code`; mismatched state or missing code is an error.
- **Submit** (`useSubmitSignup`): validates email/password/handle presence, then `com.atproto.server.createAccount` with `{email, handle: full, password, birthDate, inviteCode?, verificationCode?}`. Typed error handling: `InvalidInviteCode` → back to INFO with invite-code field error; `InvalidHandle | HandleNotAvailable | UnsupportedDomain` and any "handle" message → back to HANDLE; `Email already taken`, network errors → INFO. On success dispatches onboarding start.
- **SignupQueued** (`screens/SignupQueued.tsx`): when the server enqueues activation, a blocking screen polls `com.atproto.temp.checkSignupQueue` every 60s, showing `placeInQueue` and `estimatedTimeMs`; "Check my status" button; logout button; auto-enters the app once `activated`.
- Contact-support footer link (`FEEDBACK_FORM_URL` pre-filled with the email typed so far) and app-language dropdown on every step.

**Acceptance criteria:** 2-step flow when no phone verification required; every typed XRPC error routes to the correct step + field; captcha WebView never navigates off the allow-list; queued accounts land in SignupQueued not the app; abandoning signup returns to landing with state discarded.

**Endpoints:** `com.atproto.server.describeServer`, `com.atproto.temp.checkHandleAvailability`, `com.atproto.server.createAccount`, `com.atproto.temp.checkSignupQueue`.

### 1.4 Onboarding

**Source:** `screens/Onboarding/index.tsx`, `state.ts`, `Layout.tsx`, `StepProfile/`, `StepInterests/`, `StepSuggestedAccounts/`, `StepSuggestedStarterpacks/`, `StepFindContactsIntro/`, `StepFindContacts/`, `StepFinished/`

**Behavior:**
- Full-screen portal shown over the shell while onboarding is active (persisted flag in `state/shell/onboarding.tsx`, survives process death — a killed app resumes onboarding).
- Step order: `profile → interests → suggested-accounts → suggested-starterpacks → find-contacts-intro → find-contacts → finished`, with `suggested-starterpacks` gated on English content language and `find-contacts` gated on geolocation allow-list + native + feature flag. Progress dots derive from enabled steps; back allowed except on first step.
- **StepProfile:** pick/crop an avatar image or "create" one (emoji + background color picker); result kept locally until finish.
- **StepInterests:** hardcoded interest tag list (`lib/interests`) with localized display names; multi-select chips; selection may be empty (skip allowed).
- **StepSuggestedAccounts:** suggested users biased by the selected interests via **`app.bsky.unspecced.getSuggestedOnboardingUsers`** (`category` = the selected interest tag, `limit`), with a **non-English fallback**: `screens/Search/util/useSuggestedOnboardingUsers.ts` swaps the curated endpoint for `app.bsky.actor.searchActors` (`q` = the *app-language* localized display name of the category, `limit = 10`) when the user's app language is not English, because the curated set is English-only. Follow/unfollow toggles inline.
- **StepSuggestedStarterpacks:** `app.bsky.unspecced.getOnboardingSuggestedStarterPacks`; "Follow all" per pack.
- **StepFinished:** value-proposition pager, then a bulk commit executed with best-effort error swallowing ("don't alert the user, just let them into their account"):
  1. `bulkWriteFollows` — `com.atproto.repo.applyWrites` creating `app.bsky.graph.follow` records for the Bluesky official account plus any active starter-pack list members.
  2. Interests → `interestsPref` in `app.bsky.actor.putPreferences` (must complete **before** feeds write).
  3. Default saved feeds overwritten: Discover + Following(timeline) + Video, pinned, TID ids; starter-pack feeds appended pinned after defaults (`savedFeedsPrefV2`).
  4. Profile upsert: avatar blob via `com.atproto.repo.uploadBlob`, `joinedViaStarterPack` ref if applicable, `createdAt` if missing.
  5. Notification permission request.
  Then invalidates preferences + own-profile caches, clears the active starter pack, starts the "follow 10" progress guide, and dispatches onboarding finish.

**Acceptance criteria:** onboarding shows exactly once per created account and resumes if interrupted; commit failures never block entry into the app; interests land in server preferences (visible via INFRA-1); default feed set matches official (Discover/Following/Video pinned).

**Endpoints:** `app.bsky.unspecced.getSuggestedOnboardingUsers`, `app.bsky.actor.searchActors` (non-English app-language fallback), `app.bsky.unspecced.getOnboardingSuggestedStarterPacks`, `com.atproto.repo.applyWrites`, `com.atproto.repo.uploadBlob`, `app.bsky.actor.getPreferences`/`putPreferences`, `app.bsky.actor.profile` (putRecord via upsert), `app.bsky.graph.follow`.

**Edge cases:** empty suggestion responses render the step with a skip; starter-pack list fetch failure is silent; find-contacts is fully skippable and geo-gated (see OQ-3).

### 1.5 Navigation shell — tabs, stacks, routes

**Source:** `Navigation.tsx`, `routes.ts`, `view/shell/index.tsx`, `view/shell/bottom-bar/BottomBar.tsx`, `view/shell/createNativeStackNavigatorWithAuth.tsx`

**Behavior:**
- **Five tabs** on native: `HomeTab, SearchTab, MessagesTab, NotificationsTab, MyProfileTab` — each a native stack with its own root plus the full `commonScreens` set (≈70 routes: profile, thread, likes/reposts/quotes, feeds, lists, starter packs, all settings screens, moderation screens, hashtag/topic, bookmarks, support, debug). Every tab therefore carries an independent back stack of detail screens.
- `backBehavior="initialRoute"`: system back at a non-Home tab root returns to Home tab; back at Home root exits.
- Bottom bar stays visible throughout each tab's stack; it hides only for full-screen surfaces (composer modal, logged-out, onboarding portal).
- Bottom bar: Home, Search, Messages (unread badge, count from convo list; long-press opens messages inbox action), Notifications (unread badge, count string like "10+"), Profile avatar (long-press opens **account switcher dialog**). Re-tap on the current tab pops that tab to its root / scrolls to top (`emitSoftReset`).
- `requireAuth` screen option (Notifications, Messages, etc.): navigating there without a session shows the logged-out view instead.
- Web route table in `routes.ts` is the canonical path map used for deep links; notable paths Android must map: `/search`, `/feeds`, `/notifications(/activity|/settings)`, `/lists`, `/moderation/*`, `/profile/:name(/follows|/followers|/known-followers|/search|/lists/:rkey|/feed/:rkey|/post/:rkey(/liked-by|/reposted-by|/quotes))`, `/settings/*` (≈20 subpages), `/support(/privacy|/tos|/community-guidelines|/copyright)`, `/hashtag/:tag`, `/topic/:topic`, `/messages/:conversation(/settings)`, `/start/:name/:rkey`, `/starter-pack/:name/:rkey`, `/starter-pack-short/:code`, `/video-feed`, `/saved`, `/intent/*`.
- `RoutesContainer.onReady`: handles push-notification cold-start payload routing, records navigation metrics, and fires the **email verification reminder** (1.9).

**Acceptance criteria:** switching tabs never loses a tab's detail stack; back at Search/Chats/Notifications/Profile roots goes to Home; badges live-update; profile long-press opens account switcher; re-tap scrolls to top on all tabs.

### 1.6 Left drawer

**Source:** `view/shell/Drawer.tsx`, `view/shell/index.tsx` (`DrawerLayout`)

**Behavior:**
- Edge-swipe (full-width edge, gesture-arbitration rules) + avatar-tap opens a drawer of width `min(400dp, 80%)`. Swipe disabled when a detail screen is on the stack (`!isStateAtTabRoot`), when logged out, or when a screen requests it.
- **Signed-in content:** profile header (avatar → profile, display name, handle, "N followers · M following"), then menu: Search, Home, Chat, Notifications (with unread count), Feeds, Lists, Saved (bookmarks), Profile, Settings. Active item bolded/filled icon.
- **Signed-out content:** Home, Feeds, Search + Terms of Service / Privacy Policy links.
- **Footer:** "Feedback" (opens `FEEDBACK_FORM_URL` — Zendesk new-request pre-filled with email + handle) and "Help" (`HELP_DESK_URL`, language-aware) buttons.
- Selecting any item closes the drawer, then navigates (tab-aware: navigates within the matching tab).

**Acceptance criteria:** drawer reachable from every tab root; menu set matches signed-in/out variants; feedback/help open in in-app browser (1.8); counts match bottom-bar badges.

### 1.7 Deep links, universal links, intents

**Source:** `Navigation.tsx` (`LINKING`), `lib/routes/router.ts`, `lib/hooks/useIntentHandler.ts`, `lib/parseLinkingUrl.ts`

**Behavior:**
- Prefixes: `bsky://`, `bluesky://`, `https://bsky.app`. Every path in `routes.ts` resolves via the router into the **HomeTab** stack (deep links push onto Home's stack; notifications route to NotificationsTab when the path is exactly `/notifications`).
- **Intents** (`bluesky://intent/…` or `https://bsky.app/intent/…`):
  - `intent/compose?text=…&imageUris=uri|w|h,…&videoUri=uri|w|h` — opens composer pre-filled; http(s) image URIs rejected (security), malformed entries filtered; no-op when logged out.
  - `intent/verify-email?code=…` — opens the email-verification dialog with the code.
  - `intent/age-assurance`, `intent/apply-ota` (internal).
  - Chat-invite links (`CHAT_INVITE_CODE_REGEX`) open a join dialog (or a logged-out landing that remembers the invite).
- Launch-URL replay is deduped (`previousIntentUrl`, `clearInitialURL`) so account switches don't re-fire the intent; opening any link closes an open in-app browser first (iOS); referrer info is recorded.

**Acceptance criteria:** any `https://bsky.app/<routes.ts path>` opens the right screen with the bottom bar visible and working back stack; intent links behave as above; a deep link arriving while unauthenticated defers gracefully (logged-out view, replay after login for starter-pack/chat-invite landings).

### 1.8 In-app browser

**Source:** `lib/hooks/useOpenLink.ts`, `components/dialogs/InAppBrowserConsent.tsx`, `state/preferences/in-app-browser.tsx`

**Behavior:**
- First external-link tap with no stored preference opens a **consent dialog** ("open links in in-app browser?" — use in-app / use default browser / remember). Preference is device-local and editable in Content & Media settings.
- With in-app enabled: full-screen browser (Custom Tab on Android) themed to app colors. `mailto:` and internal bsky.app links always bypass. External link clicks are metric-logged with domain; optionally proxied (`shouldProxy` → go.bsky.app redirect).
- Browser failure falls back to the system browser.

**Acceptance criteria:** consent asked exactly once; setting respected everywhere links open (posts, profiles, drawer footer, settings); internal links never leave the app.

### 1.9 Session resume, account-status gates, app-wide reminders

**Source:** `view/shell/index.tsx`, `screens/Deactivated.tsx`, `screens/Takendown.tsx`, `state/shell/reminders.ts`, `components/dialogs/EmailDialog/*`, `Navigation.tsx:996-1005`

**Behavior:**
- Splash holds until persisted session hydration completes; the shell then renders authed or logged-out content (Android Catbird already implements the splash-hold).
- Account status gates replace the whole shell: `status === 'takendown'` → Takendown screen (appeal flow); `status === 'deactivated'` → Deactivated screen (reactivate via `com.atproto.server.activateAccount` or log out); signup-queued accounts → SignupQueued (1.3).
- **Email verification reminder:** on first navigation-ready per day, if the **server-side gate `checkEmailConfirmed` is on** (`app.bsky.unspecced.getConfig`, §1.12 — defaults to `true` while the config is loading or the call fails, matching `state/service-config.tsx`'s `config?.checkEmailConfirmed ?? true`), and `!emailConfirmed`, and onboarding is not active, and not already snoozed today, open the EmailDialog at its VerificationReminder screen and snooze (persisted date). Dialog can send `com.atproto.server.requestEmailConfirmation` and accepts the code (`com.atproto.server.confirmEmail`); also entered via `intent/verify-email`. When `checkEmailConfirmed` is `false` the reminder is suppressed entirely (the service has turned the nag off globally).
- Actions requiring verified email (`useRequireEmailVerification`) wrap handlers and interpose the dialog.

**Acceptance criteria:** reminder at most once per calendar day, never during onboarding, never when the service config reports `checkEmailConfirmed = false`; snooze survives restart; deactivated/takendown accounts can never reach feed UI.

### 1.10 Offline / no-connection UX

**Source:** `lib/react-query.tsx` (NetInfo → `onlineManager`)

**Behavior:** connectivity feeds react-query's `onlineManager`: queries pause offline and auto-refetch on reconnect; failed screens show inline error + retry (per-surface). There is **no global banner** in the official app; parity means: (a) queries/actions gate on connectivity instead of surfacing raw socket errors, (b) automatic refresh on reconnect. Catbird additionally has an outbox/SWR cache (recent commits) that must stay wired.

**Acceptance criteria:** toggling airplane mode: feed shows cached content + inline retry affordances, no crash; reconnect triggers refetch without user action.

### 1.11 Android platform integration (Catbird-specific parity polish)

Official-app Android manifest behaviors to match, plus items from the program brief:
- **Share target:** `ACTION_SEND`/`ACTION_SEND_MULTIPLE` (text + images) → composer pre-filled. Android currently only forwards `EXTRA_TEXT` and drops images and never delivers the text into the composer route.
- **App shortcuts:** static (New post, Search, Notifications) + dynamic (recent MLS/Bluesky conversations via `ShortcutManagerCompat`, also enabling Android share-sheet direct-share targets).
- **Notification tap-through:** push intents must route through the same DeepLinkHandler table (coordinate with area 07 — this area owns the route contract: intent extras `route` string built by `Routes`).

### 1.12 Service runtime config (`app.bsky.unspecced.getConfig`)

**Source:** `state/queries/service-config.ts`, `state/service-config.tsx`

**Behavior:**
- One unauthenticated-safe GET at app start (long-cached, refetched on session change) returning `{checkEmailConfirmed?: Boolean, liveNow?: [{did, domains[]}], …}`.
- `checkEmailConfirmed` gates the email-verification reminder (§1.9). While loading or on failure the app treats it as **`true`** (`config?.checkEmailConfirmed ?? true`) — fail-open toward nagging, because the fallback the official app picked is "probably true".
- `liveNow` is a server-driven **allow-list** of DIDs permitted to go live, each with the external domains their live link may point at. Consumers: the profile live badge / live-state UI and the "watch live" link-out (owned by **05-profiles**), which check `liveNow.any { it.did == profileDid }` and validate the status embed's external URI host against that entry's `domains`.
- The official app also caches `topicsEnabled` for trending gating; **06-search** consumes the same repository for that gate once this lands.

**Acceptance criteria:** exactly one config fetch per cold start (cached across screens); config failure never blocks the shell; the email reminder still fires when the config call fails; 05-profiles and 06-search read the same single cached instance rather than issuing their own calls.

**Endpoints:** `app.bsky.unspecced.getConfig`.

### 1.13 Invite friends (share-profile sheet + QR scanner)

**Source:** `features/inviteFriends/` (`InviteFriendsDialog.tsx`, `InviteFriendsDialogInner.tsx`, `InviteScannerScreen.tsx`, `urls.ts`, `themes.ts`, `components/ThemedQrCard.tsx`, `components/ActionButtons.tsx`, `components/ThemePicker.tsx`), `components/dialogs/nuxs/InviteFriendsAnnouncement.tsx`, `routes.ts:44`

**Behavior:**
- Entry point: a round share icon button next to "Edit Profile" on the **self** profile header (native-only). The button belongs to **05-profiles**; everything it opens belongs here.
- The sheet shows a themed QR card encoding the canonical URL `https://bsky.app/profile/{handle}` (`urls.ts` — the exact same string is used for QR payload, share, and clipboard; the *displayed* label is that URL with `https://` stripped, so what the user reads is what they copy). Empty/invalid handle ⇒ empty URL and the actions are disabled.
- A six-entry theme picker (`dawn, sunlight, day, dusk, twilight, night`) restyles the card; the chosen key is persisted device-local.
- Actions: **Share** (system share sheet with the canonical URL), **Save** (render the QR card to an image into the photo library — write-only permission), **Scan** (opens the scanner route), **Copy** (clipboard + confirmation toast).
- **Scanner** (`/invite/scan`): full-screen camera preview with a 333dp rounded scan frame; requests camera permission with an explanatory pre-permission screen ("Camera access needed" + "Grant access"). On a decoded QR it matches `^(?:https?://)?bsky\.app/profile/([^/?#]+)` — a match navigates (replace) to that profile; anything else disables the scanner and shows an inline "invalid QR" error with **Retry**.
- **Announcement:** a one-time NUX dialog (§1.16) introducing the feature, whose "Try it" hands off to the invite sheet. The handoff must survive the announcement unmounting (the official code keeps the invite dialog's control mounted in the parent and defers the open by one frame).

**Acceptance criteria:** QR payload, share text, clipboard text and displayed label all derive from one URL builder (a single unit-testable function); scanning a bsky.app profile QR lands on that profile; scanning anything else shows retry, never navigates; camera permission denial shows the rationale screen, never a crash; the announcement appears at most once.

**Endpoints:** none (pure client).

### 1.14 Link warning (anti-spoof) on external links

**Source:** `components/dialogs/LinkWarning.tsx`, `lib/strings/url-helpers.ts` (`linkRequiresWarning`, `labelToDomain`, `isPossiblyAUrl`, `isTrustedUrl`), `lib/hooks/useOpenLink.ts`

**Behavior:**
- Every user-authored link carries both a **target URI** and a **display label** (facet text, embed title, profile-bio link text). Before opening, the app compares them:
  - relative URL or `#` ⇒ never warn (internal content);
  - unparseable URI ⇒ **warn**;
  - target on a **trusted** host (`bsky.app`, `bsky.social`, `blueskyweb.xyz`, `blueskyweb.zendesk.com`, and any subdomain of those) ⇒ warn only if the label *itself* looks like a URL for a **different** host (a bsky.app link labelled "evil.com");
  - otherwise (external target) ⇒ warn unless the label's domain **equals** the target host; a label with no domain at all also warns.
- The warning dialog names the real destination, offers "Visit Site" / "Cancel", and honours the in-app-browser preference (§1.8) when the user proceeds. It fires on every external open path — post facets, embed cards, profile bio links, list/feed descriptions, and links opened into the in-app browser.

**Acceptance criteria:** a post whose link text reads `bsky.app` but points at `evil.example` warns; a link whose label matches its host opens with no dialog; a bare-text link (no domain-looking label) targeting an external host warns; internal bsky.app routes never warn and never leave the app.

**Endpoints:** none (pure client).

### 1.15 Discover interstitial content + ProgressGuide

**Source:** `view/com/posts/PostFeed.tsx:530-620`, `components/FeedInterstitials.tsx`, `components/interstitials/{FeedTrendingTopics,Trending,TrendingVideos}.tsx`, `components/ProgressGuide/{List,Task,FollowDialog,Toast}.tsx`, `state/shell/progress-guide.tsx`

**Behavior:**
- The Discover feed splices interstitials at fixed slice indices: **slice 0** progress guide (or, when no guide is active, the age-assurance banner) plus the composer prompt; **slice 5** trending topics; **slice 15** suggested follows; **slice 30** trending videos. Following gets only the composer prompt at slice 0; profile feeds get suggested follows at slice 5.
- **ProgressGuide `follow-10`:** started by the onboarding finish commit (§1.4), it renders a card — "Follow 10 people to get started" — with 10 avatar placeholders that fill in as the user follows people, a task row, a dismiss (×) button, and a "Find people to follow" dialog. Each follow captures a `follow` action that increments the count; reaching 10 (or already following ≥10 people) ends the guide. Completion pops a celebratory toast.
- Suggested-follows interstitial content comes from `app.bsky.unspecced.getSuggestedUsersForDiscover`; the trending-topics interstitial reuses the same trends data as Explore.
- The guide's active state is server-synced in the official app via `#bskyAppStatePref.activeProgressGuide`.

**Acceptance criteria:** on a fresh account Discover shows the guide at the top and it counts real follows; dismissing it is permanent for that account; interstitials appear at the specified slice indices and never duplicate on pagination or refresh; a failed trending/suggestion fetch renders nothing rather than an error row.

**Endpoints:** `app.bsky.unspecced.getSuggestedUsersForDiscover`, `app.bsky.unspecced.getTrends` (via 06-search's repository), `app.bsky.actor.getPreferences`/`putPreferences` (guide state, official).

### 1.16 NUX announcement framework

**Source:** `components/dialogs/nuxs/{index.tsx,snoozing.ts,utils.ts}` + the individual announcements (`InviteFriendsAnnouncement`, `GroupChatsAnnouncement`, `BookmarksAnnouncement`, …)

**Behavior:**
- A single host component walks an ordered **queue** of announcements. For each entry it checks, in order: (a) has this NUX already been **completed** for this account, (b) is its `enabled(props)` gate satisfied (platform, feature flag, account age via `isDaysOld` / `isExistingUserAsOf(createdAt)`, geolocation). The first eligible entry becomes the single `activeNux` — **at most one dialog per app run**.
- A device-wide **snooze** suppresses *all* NUX dialogs for 3 hours after any one is shown (`snoozing.ts`), so a user who dismisses one is not immediately shown the next.
- The host is inert until onboarding is finished and the account's profile has a real `createdAt` (`'0001-01-01T00:00:00.000Z'` counts as not ready — fail closed).
- Showing a NUX marks it completed (server-synced as `#bskyAppStatePref.nuxs` in the official app); a dev-only hook clears completion + snooze for testing.

**Acceptance criteria:** at most one announcement per launch; a shown announcement never reappears for that account; after any announcement, no other announcement appears for 3 hours on that device; no announcement is ever shown during onboarding.

**Endpoints:** `app.bsky.actor.getPreferences`/`putPreferences` (completion state, official).

---

## Part 2 — Gap Table

| # | Spec feature | Android status | Android reference |
|---|---|---|---|
| 1.1 | Logged-out landing (Create account / Sign in) | **Absent** — single LoginScreen with handle field only | `app/src/main/kotlin/blue/catbird/feature/auth/LoginScreen.kt` |
| 1.2 | Account chooser form | **Absent** (blocked on INFRA-3) | — |
| 1.2 | Login w/ service selector, describeServer, 2FA | **Absent** — gateway OAuth only; `AuthRepository.login()` redirects to gateway; password path deliberately disabled | `data/auth/AuthRepository.kt:317-322` |
| 1.2 | Forgot/Set/Updated password forms | **Absent** | — |
| 1.2 | Gateway OAuth login (Catbird-specific, preserve) | **Present** — `beginGatewayLogin`/`completeGatewayLogin`, exchange-code hardening | `data/auth/AuthRepository.kt`, `navigation/DeepLinkHandler.kt:93-109` |
| 1.2 | OAuth opens in Custom Tab | **Partial** — plain `ACTION_VIEW` intent, no androidx.browser dep | `navigation/CatbirdNavHost.kt:139-145` |
| 1.3 | Signup flow (3 steps, captcha, typed errors) | **Absent** | — |
| 1.3 | SignupQueued screen | **Absent** | — |
| 1.4 | Onboarding (all steps + finish commit) | **Absent** | — |
| 1.5 | 5 tabs incl. MyProfile tab | **Partial** — 4 tabs (Home/Search/Notifications/Chats), no Profile tab | `navigation/TopLevelDestination.kt` |
| 1.5 | Per-tab back stacks | **Partial** — single graph with `saveState/restoreState` approximates it; back-to-Home behavior present | `ui/CatbirdScaffold.kt:92-101` |
| 1.5 | Bottom bar visible on detail screens | **Absent** — nav suite hidden off tab roots | `ui/CatbirdScaffold.kt:48-53` |
| 1.5 | Tab badges (chat/notification unread) | **Partial** — UI accepts counts, MainActivity never passes them (dead) | `ui/CatbirdScaffold.kt:31-32`, `MainActivity.kt:110-113` |
| 1.5 | Profile long-press → account switcher | **Absent** (INFRA-3) | — |
| 1.5 | Re-tap scroll-to-top | **Partial** — Home only | `ui/CatbirdScaffold.kt:82-90` |
| 1.6 | Left drawer (profile header, menu, feedback/help) | **Absent** | — |
| 1.7 | bsky.app URL coverage | **Partial** — profile/post/notifications/messages/search only; hashtag mapped to bare Search; no feeds/lists/starter-pack/settings/intent paths | `navigation/DeepLinkHandler.kt:111-136`, `AndroidManifest.xml` |
| 1.7 | `intent/compose`, `intent/verify-email`, chat invites | **Absent** | — |
| 1.7 | Launch-URL dedupe / replay-after-login | **Partial** — pendingDeepLink covers nav readiness but not auth gating | `MainActivity.kt:115-121,133-158` |
| 1.8 | In-app browser + consent | **Absent** — external links use system browser | `ui/components/PostCard.kt` |
| 1.9 | Splash-hold on session hydration | **Present** | `MainActivity.kt:56-71` |
| 1.9 | Deactivated / Takendown / queue gates | **Absent** | — |
| 1.9 | Email verification reminder + verify dialog | **Absent** | — |
| 1.10 | Offline gating + auto-refetch | **Partial** — `NetworkMonitor` exists, wired to outbox only, no UI/repository wiring | `network/NetworkMonitor.kt`, `network/NetworkMonitorImpl.kt` |
| 1.11 | Share target incl. images, into composer | **Partial** — manifest filters exist; text captured but discarded; images dropped | `AndroidManifest.xml:130-150`, `navigation/DeepLinkHandler.kt:45-51`, `services/deeplink/ShareIntentHandler.kt` |
| 1.11 | App shortcuts (static + dynamic) | **Absent** — no `res/xml/shortcuts.xml`, no ShortcutManager code | — |
| 1.11 | Notification tap-through route contract | **Partial** — `conversationId`/`is_bsky` extras only | `navigation/DeepLinkHandler.kt:30-42` |
| 1.12 | Service runtime config (`getConfig`: `checkEmailConfirmed`, `liveNow`) | **Absent** — no call site; email reminder ungated, no live allow-list | — |
| 1.13 | Invite friends sheet (QR card, themes, share/save/copy) | **Absent** | — |
| 1.13 | QR scanner route `/invite/scan` | **Absent** — no camera dependency in `gradle/libs.versions.toml` | — |
| 1.14 | LinkWarning anti-spoof dialog on external links | **Absent** — facet links open directly, label/target mismatch never checked | `ui/components/PostCard.kt` |
| 1.15 | Discover interstitials (progress guide, trending topics/videos, suggested follows, composer prompt) | **Absent** — 02-feeds emits `FeedRow.InterstitialSlot`, nothing renders it | `02-feeds.md` Task 4 (`InterstitialKind`) |
| 1.15 | ProgressGuide `follow-10` (state, persistence, card, completion) | **Absent** | — |
| 1.16 | NUX announcement framework (queue, gates, 3h snooze, completion) | **Absent** | — |

---

## Part 3 — Implementation Plan

**Goal:** Bring Catbird Android's app shell to official-Bluesky parity: full signup + onboarding, complete login variants alongside the preserved nest-gateway OAuth flow, a 5-tab shell with drawer, complete deep-link/intent coverage, in-app browser with anti-spoof link warnings, offline gating, account-status gates and the (service-config-gated) email-verification reminder, the shared service-config repository, invite friends + QR scanner, Discover interstitial content with the follow-10 ProgressGuide, the NUX announcement framework, plus Android share-target/shortcut polish.

**Architecture:** New `feature/signup`, `feature/onboarding`, `feature/invite`, and `feature/shell` packages (the last holding `shell/progress`, `shell/interstitial`, and `shell/nux`) follow the existing pattern (Hilt ViewModel + stateless composables, `data/repository` classes over the petrel-kotlin typed client). Navigation stays a single `NavHost` but gains a fifth Profile tab, a persistent `NavigationSuiteScaffold` across tab stacks, and a `DeepLinkRouter` that owns the full bsky.app route table shared by intents, push notifications, and shortcuts. Auth remains gateway-first; signup and password login are additive paths behind a session-adoption seam.

**Tech Stack:** Kotlin 2.x, Jetpack Compose + Material 3 (`material3-adaptive-navigation-suite`), Hilt, Room, WorkManager, petrel-kotlin typed client, Timber, `androidx.browser` (Custom Tabs), `androidx.core:core-google-shortcuts`/`ShortcutManagerCompat`, Play Integrity API (optional, OQ-2), CameraX + ML Kit barcode scanning (QR scanner, Task 17), ZXing core (QR *encoding* only, Task 17).

**Spec:** Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/13-shell-onboarding.md`).

**Global Constraints:** Kotlin 2.x with 4-space indent (`kotlin.code.style=official`); Compose M3 + adaptive; Hilt DI; Room for persistence; always the petrel-kotlin typed client (no raw `performRequest`/`JsonElement` parsing — fold migrations in when touching offending files); Timber logging; minSdk 26; Conventional Commits sealed via jj (`jj describe` + `jj new`); never remove MLS chat or nest-gateway OAuth code paths.

---

### Task 1: Server description + signup repository (typed)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/auth/SignupRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/auth/model/ServerDescription.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/` (existing repository Hilt module — add `@Provides` bindings)
- Test: `app/src/test/kotlin/blue/catbird/data/auth/SignupRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` (petrel-kotlin), extension funs `describeServer`, `checkHandleAvailability`, `createAccount`, `checkSignupQueue` from `blue.catbird.petrel.generated.lexicons.com.atproto.*`.
- Produces:
```kotlin
data class ServerDescription(
    val availableUserDomains: List<String>,
    val inviteCodeRequired: Boolean,
    val phoneVerificationRequired: Boolean,
    val privacyPolicyUrl: String?,
    val termsOfServiceUrl: String?,
)

sealed class HandleCheck {
    data object Available : HandleCheck()
    data class Taken(val suggestions: List<String>) : HandleCheck()
    data class Invalid(val reason: String) : HandleCheck()
}

data class SignupRequest(
    val serviceUrl: String, val email: String, val password: String,
    val fullHandle: String, val birthDate: LocalDate,
    val inviteCode: String?, val verificationCode: String?,
)

sealed class SignupError {
    data object InvalidInviteCode : SignupError()
    data object HandleTaken : SignupError()
    data object InvalidHandle : SignupError()
    data object UnsupportedDomain : SignupError()
    data object EmailTaken : SignupError()
    data object Network : SignupError()
    data class Other(val message: String) : SignupError()
}

interface SignupRepository {
    suspend fun describeServer(serviceUrl: String): Result<ServerDescription>
    suspend fun checkHandle(fullHandle: String): HandleCheck
    suspend fun createAccount(request: SignupRequest): Result<CreatedAccount> // CreatedAccount(did, handle, accessJwt, refreshJwt)
    suspend fun checkSignupQueue(): Result<SignupQueueState> // (activated, placeInQueue?, estimatedTimeMs?)
}
```

**Depends on:** none.
**Size:** M

- [ ] Implement `SignupRepositoryImpl @Inject constructor(private val atProtoClient: ATProtoClient)` calling `atProtoClient.com.atproto.server.describeServer()` etc.; the `serviceUrl` parameter requires constructing a **second, unauthenticated** `ATProtoClient(serviceUrl)` per non-default host (cache per URL in a `ConcurrentHashMap<String, ATProtoClient>`) so gateway headers never leak to third-party PDSes.
- [ ] Map `ComAtprotoServerDescribeServerOutput` → `ServerDescription` (links from `links?.privacyPolicy` / `links?.termsOfService`).
- [ ] `createAccount` error mapping: parse the XRPC error `error` field from the response envelope into `SignupError` exactly per spec 1.3 (string-match `"Email already taken"` for `EmailTaken`; `IOException` → `Network`).
- [ ] Local handle validation helper mirroring `validateServiceHandle`: `fun validateHandlePart(input: String): HandleCheck.Invalid?` — charset `[a-z0-9-]`, 3..18 chars, no leading/trailing `-`.
- [ ] Test (`SignupRepositoryTest`, JUnit4 + MockK):
```kotlin
@Test
fun `createAccount maps InvalidInviteCode error`() = runTest {
    coEvery { client.com.atproto.server.createAccount(any()) } returns
        APIResponse(responseCode = 400, data = null, error = "InvalidInviteCode")
    val result = repo.createAccount(validRequest)
    assertTrue(result.exceptionOrNull() is SignupException)
    assertEquals(SignupError.InvalidInviteCode, (result.exceptionOrNull() as SignupException).error)
}
```
  (adjust `APIResponse` construction to petrel-kotlin's actual response envelope type in `blue.catbird.petrel.network`).

### Task 2: Logged-out landing + auth flow scaffold

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/auth/LandingScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/auth/AuthFlowScreen.kt` (hosts landing/login/signup sub-state)
- Create: `app/src/main/kotlin/blue/catbird/feature/auth/AuthFlowViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (add `AUTH = "auth?screen={screen}&prefillDid={prefillDid}"`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (replace `Routes.LOGIN` composable with `Routes.AUTH`)
- Test: `app/src/test/kotlin/blue/catbird/feature/auth/AuthFlowViewModelTest.kt`

**Interfaces:**
- Consumes: `AuthRepository`, `SignupRepository`.
- Produces:
```kotlin
sealed class AuthScreen {
    data object Landing : AuthScreen()
    data object ChooseAccount : AuthScreen()
    data class Login(val prefillIdentifier: String? = null) : AuthScreen()
    data object ForgotPassword : AuthScreen()
    data object SetNewPassword : AuthScreen()
    data object PasswordUpdated : AuthScreen()
    data object Signup : AuthScreen()
}

data class AuthFlowUiState(
    val screen: AuthScreen = AuthScreen.Landing,
    val transitionForward: Boolean = true,
    val serviceUrl: String = "https://bsky.social",
    val serviceDescription: ServerDescription? = null,
    val serviceError: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null,
)
```

**Depends on:** Task 1.
**Size:** M

- [ ] `LandingScreen`: logo, "Create account" filled button, "Sign in" outlined button, in the existing `CatbirdTheme`; callbacks `onCreateAccount`, `onSignIn`.
- [ ] `AuthFlowScreen` renders `AnimatedContent(targetState = uiState.screen)` with horizontal slide keyed on `transitionForward` (parity with `ScreenTransition` direction semantics); back handling via `BackHandler { viewModel.back() }` mirroring official ordering (Login backs to ChooseAccount only when stored accounts exist — until INFRA-3 lands, back goes to Landing).
- [ ] ViewModel loads `describeServer(serviceUrl)` on entry and on service change; error sets `serviceError = true` with retry (`retryServer()`).
- [ ] Keep the existing gateway path as Login's primary submit (see Task 3); `Routes.AUTH` replaces `Routes.LOGIN` everywhere (`CatbirdScaffold` logout redirect, `AccountSettingsScreen.onSignedOut`).
- [ ] Test:
```kotlin
@Test
fun `service describe failure sets serviceError and retry clears it`() = runTest {
    coEvery { signupRepo.describeServer(any()) } returns Result.failure(IOException())
    val vm = AuthFlowViewModel(authRepo, signupRepo)
    advanceUntilIdle()
    assertTrue(vm.uiState.value.serviceError)
    coEvery { signupRepo.describeServer(any()) } returns Result.success(desc)
    vm.retryServer(); advanceUntilIdle()
    assertFalse(vm.uiState.value.serviceError)
}
```

### Task 3: Login parity — Custom Tabs gateway flow, password login variants, forgot/reset password

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/auth/LoginFormScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/auth/PasswordResetScreens.kt` (Forgot/SetNew/Updated composables)
- Create: `app/src/main/kotlin/blue/catbird/util/CustomTabLauncher.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/auth/AuthRepository.kt` (add `requestPasswordReset`, `resetPassword`; keep `login()` gateway behavior)
- Modify: `gradle/libs.versions.toml` + `app/build.gradle.kts` (add `androidx.browser:browser:1.8.0`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (auth URL opens via `CustomTabLauncher`)
- Test: `app/src/test/kotlin/blue/catbird/data/auth/AuthRepositoryPasswordResetTest.kt`

**Interfaces:**
- Consumes: `AuthRepository.beginGatewayLogin/completeGatewayLogin` (unchanged, preserved), `ComAtprotoServerRequestPasswordReset`, `ComAtprotoServerResetPassword` typed extensions.
- Produces:
```kotlin
object CustomTabLauncher {
    fun launch(context: Context, url: String, toolbarColor: Int)
}
// AuthRepository additions:
suspend fun requestPasswordReset(serviceUrl: String, email: String): Result<Unit>
suspend fun resetPassword(serviceUrl: String, token: String, newPassword: String): Result<Unit>
```

**Depends on:** Task 2.
**Size:** M

- [ ] `LoginFormScreen`: hosting-provider row (tap → `ServerInputDialog` — plain text field dialog validating https URL), identifier field, and a "Continue with Bluesky" primary button that runs `beginGatewayLogin(identifier)` and opens the returned URL in a Custom Tab (`CustomTabsIntent.Builder().setDefaultColorSchemeParams(...)`); fallback to `ACTION_VIEW` when no Custom-Tabs provider exists. **The gateway OAuth flow remains the default and only production path until OQ-1 resolves.**
- [ ] Behind `BuildConfig.DEBUG || serviceUrl != "https://bsky.social"`, expose the password + 2FA fields (password login against a custom PDS is the official escape hatch that the gateway cannot serve). Submit calls a new `AuthRepository.loginWithPassword(serviceUrl, identifier, password, authFactorToken)` that uses `com.atproto.server.createSession` on a per-host client; on `AuthFactorTokenRequired` error surface the 2FA field. **Session adoption for non-gateway logins is gated on OQ-1 — until then this path shows "custom-PDS login is not yet supported" after a successful createSession, and discards tokens.**
- [ ] Forgot/SetNew/Updated screens: email → `requestPasswordReset`; code+password → `resetPassword` (reset works without session adoption — it only needs the unauthenticated endpoints, so it ships fully functional).
- [ ] Error strings mirror official: service unreachable copy, inline field errors.
- [ ] Test:
```kotlin
@Test
fun `requestPasswordReset calls typed endpoint with email`() = runTest {
    coEvery { perHostClient.com.atproto.server.requestPasswordReset(any()) } returns okUnit
    authRepo.requestPasswordReset("https://bsky.social", "a@b.c")
    coVerify { perHostClient.com.atproto.server.requestPasswordReset(
        ComAtprotoServerRequestPasswordResetInput(email = "a@b.c")) }
}
```

### Task 4: Signup UI — StepInfo + StepHandle

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/signup/SignupScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/signup/SignupViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/signup/StepInfo.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/signup/StepHandle.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/signup/SignupViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/signup/SignupStepInfoScreenTest.kt`

**Interfaces:**
- Consumes: `SignupRepository` (Task 1).
- Produces:
```kotlin
enum class SignupStep { INFO, HANDLE, CAPTCHA }

data class SignupUiState(
    val step: SignupStep = SignupStep.INFO,
    val totalSteps: Int = 3,               // 2 when !phoneVerificationRequired
    val serviceUrl: String = "https://bsky.social",
    val serviceDescription: ServerDescription? = null,
    val userDomain: String = "",
    val email: String = "", val password: String = "",
    val dateOfBirth: LocalDate = LocalDate.now().minusYears(20),
    val inviteCode: String = "", val handle: String = "",
    val handleCheck: HandleCheck? = null,
    val error: String? = null, val errorField: SignupField? = null,
    val isLoading: Boolean = false,
)
enum class SignupField { INVITE_CODE, EMAIL, PASSWORD, DATE_OF_BIRTH, HANDLE }
```
ViewModel API: `next()`, `prev()`, `setEmail/setPassword/setDateOfBirth/setInviteCode/setHandle/setServiceUrl`, `submit(verificationCode: String?)`.

**Depends on:** Task 1, Task 2.
**Size:** L

- [ ] Step header "Step N of {total}" + title per step; `AnimatedContent` slide transitions; `BackHandler` → `prev()` (INFO backs out to landing).
- [ ] StepInfo: service selector reusing `ServerInputDialog` from Task 3; invite-code field only when `serviceDescription?.inviteCodeRequired == true`; email validated with `android.util.Patterns.EMAIL_ADDRESS`; birthdate via `DatePickerDialog` (M3 `DatePicker` in a dialog); `next()` blocked with field error if under 13 (`Period.between(dob, today).years < 13` → error "you must be 13 or older"); policy links from `ServerDescription` rendered as text buttons opening via in-app browser (Task 11; until then `CustomTabLauncher`).
- [ ] StepHandle: local validation on each keystroke; 500ms-debounced `checkHandle(full)` in the ViewModel (`viewModelScope` + `Job` cancellation); `HandleCheck.Taken` renders suggestion chips (tap = adopt); full-handle preview text `"@${handle}.${userDomain.trimStart('.')}"`.
- [ ] `submit()` validation order + error-to-step routing exactly per spec 1.3 (missing email/password → INFO, missing handle → HANDLE, captcha required but no code → CAPTCHA).
- [ ] JVM test:
```kotlin
@Test
fun `under-13 birthdate blocks next with DATE_OF_BIRTH field error`() = runTest {
    vm.setDateOfBirth(LocalDate.now().minusYears(12))
    vm.next()
    assertEquals(SignupStep.INFO, vm.uiState.value.step)
    assertEquals(SignupField.DATE_OF_BIRTH, vm.uiState.value.errorField)
}
```
- [ ] Compose test: invite-code field appears only when `inviteCodeRequired` (Robolectric-hosted `createComposeRule`, assert `onNodeWithText("Invite code").assertExists()` under a faked description).

### Task 5: Signup captcha, createAccount submit, session adoption seam, SignupQueued

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/signup/StepCaptcha.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/signup/CaptchaWebView.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/auth/SignupSessionAdopter.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/signup/SignupQueuedScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/auth/AuthRepository.kt` (add `adoptCreatedAccount(created: CreatedAccount)`)
- Test: `app/src/test/kotlin/blue/catbird/feature/signup/CaptchaRedirectParserTest.kt`

**Interfaces:**
- Consumes: `SignupRepository.createAccount/checkSignupQueue`, `AuthState` (existing sealed class — add `data class SignupQueued(val did: String) : AuthState()`).
- Produces:
```kotlin
// Pure function, unit-testable:
object CaptchaRedirectParser {
    val ALLOWED_HOSTS = listOf("bsky.social", "bsky.app", "staging.bsky.app",
        "js.hcaptcha.com", "newassets.hcaptcha.com", "api2.hcaptcha.com")
    fun buildUrl(serviceUrl: String, fullHandle: String, state: String, darkTheme: Boolean): String
    sealed class RedirectResult {
        data class Success(val code: String) : RedirectResult()
        data object StateMismatch : RedirectResult()
        data object NotARedirect : RedirectResult()
    }
    fun parse(url: String, expectedState: String, redirectHost: String): RedirectResult
}

interface SignupSessionAdopter {   // OQ-1 seam
    suspend fun adopt(created: CreatedAccount): Result<Unit>  // must end with AuthState.Authenticated(did)
}
```

**Depends on:** Task 4.
**Size:** L

- [ ] `CaptchaWebView`: Compose `AndroidView { WebView }` with JS enabled, `shouldOverrideUrlLoading` denying non-allow-list hosts and intercepting the success redirect (`{serviceUrl host}/gate/signup-complete?...` per `CaptchaRedirectParser.parse`); a 3.5s minimum-display delay before accepting success (parity `MIN_DELAY`, bot mitigation); state param = 15-char random from `SecureRandom`.
- [ ] Play Integrity token (`com.google.android.play:integrity`) fetched before loading the URL and appended as `platform=android&token=…&payload=…`; failure to obtain a token proceeds without it (server will fall back to hCaptcha) — see OQ-2 for the GCP project number.
- [ ] On `RedirectResult.Success(code)` call `vm.submit(verificationCode = code)` → `SignupRepository.createAccount`; on success call `SignupSessionAdopter.adopt(created)`, then trigger onboarding start (Task 6 `OnboardingStateStore.start(did)`).
- [ ] `SignupSessionAdopter` default impl (`GatewayHandoffAdopter`) is the OQ-1 placeholder: it holds `CreatedAccount` and immediately runs `authRepository.beginGatewayLogin(created.handle)` so the new user authenticates through nest with the account they just created (works today; replace when nest grows a signup-adoption endpoint). Wire as `@Binds` in a Hilt module so the decision swaps one binding.
- [ ] `SignupQueuedScreen`: shown when `createAccount` (or later session restore) reports queue state; 60s polling loop with `while(isActive) { delay(60_000) }`, place-in-queue + estimated time strings, "Check my status" button, logout button.
- [ ] Test:
```kotlin
@Test
fun `parse rejects mismatched state`() {
    val r = CaptchaRedirectParser.parse(
        "https://bsky.app/gate/signup-complete?code=abc&state=WRONG",
        expectedState = "RIGHT", redirectHost = "bsky.app")
    assertEquals(CaptchaRedirectParser.RedirectResult.StateMismatch, r)
}
```

### Task 6: Onboarding state machine + persistence + layout

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/OnboardingStateStore.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/OnboardingViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/OnboardingScreen.kt` (host + progress layout)
- Modify: `app/src/main/kotlin/blue/catbird/MainActivity.kt` (render onboarding overlay when active)
- Test: `app/src/test/kotlin/blue/catbird/feature/onboarding/OnboardingViewModelTest.kt`

**Interfaces:**
- Produces:
```kotlin
enum class OnboardingStep { PROFILE, INTERESTS, SUGGESTED_ACCOUNTS, SUGGESTED_STARTERPACKS, FINISHED }

class OnboardingStateStore @Inject constructor(@ApplicationContext context: Context) {
    // SharedPreferences "onboarding" keyed by DID; survives process death
    fun isActive(did: String): Boolean
    fun start(did: String)
    fun finish(did: String)
    val activeFlow: StateFlow<String?>   // DID currently onboarding, or null
}

data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.PROFILE,
    val stepIndex: Int = 0, val totalSteps: Int = 4,
    val selectedInterests: List<String> = emptyList(),
    val avatar: OnboardingAvatar? = null,      // Picked(uri, mime) | Created(emoji, colorArgb)
    val followedDids: Set<String> = emptySet(),
)
```

**Depends on:** Task 5 (started from signup success); independent of Tasks 7-8 for scaffolding.
**Size:** M

- [ ] Step order fixed to `PROFILE → INTERESTS → SUGGESTED_ACCOUNTS → SUGGESTED_STARTERPACKS → FINISHED`; find-contacts steps intentionally omitted (geo-gated native feature, OQ-3); starter-packs step skipped when device language resolves non-English (`LocaleListCompat.getAdjustedDefault()` contains no `en`), mirroring the official gate.
- [ ] `MainActivity` `setContent`: after `CatbirdScaffold`, overlay `if (onboardingActiveForCurrentUser) OnboardingScreen(...)` as a full-screen surface (parity: Portal over shell), where `onboardingActiveForCurrentUser` combines `authState` DID with `OnboardingStateStore.activeFlow`.
- [ ] Layout: top row with back chevron (hidden on PROFILE), progress dots (`totalSteps` computed from enabled steps), skip affordance where the official has one (interests/accounts/starterpacks all have explicit primary "Continue" and implicit skip via empty selection).
- [ ] Test:
```kotlin
@Test
fun `starterpacks step skipped for non-english locale`() {
    val vm = OnboardingViewModel(store, onboardingRepo, englishContent = false)
    vm.next(); vm.next(); vm.next()   // PROFILE→INTERESTS→SUGGESTED_ACCOUNTS→
    assertEquals(OnboardingStep.FINISHED, vm.uiState.value.step)
}
```

### Task 7: Onboarding steps — Profile, Interests, Suggested accounts, Starter packs

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/StepProfile.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/StepInterests.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/StepSuggestedAccounts.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/StepSuggestedStarterPacks.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/OnboardingRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/OnboardingRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` typed extensions — `atProtoClient.app.bsky.unspecced.getSuggestedOnboardingUsers(AppBskyUnspeccedGetSuggestedOnboardingUsersParameters(category, limit))` → `AppBskyUnspeccedGetSuggestedOnboardingUsersOutput(actors: List<AppBskyActorDefsProfileView>, recId, recIdStr)`, `atProtoClient.app.bsky.actor.searchActors(AppBskyActorSearchActorsParameters(q = …, limit = 10))` → `AppBskyActorSearchActorsOutput(cursor, actors)`, `AppBskyUnspeccedGetOnboardingSuggestedStarterPacks`; `SettingsRepository.appLanguage` (device-local, owned by 10-settings) for the fallback decision; existing follow/unfollow from `ProfileRepository` (reuse — do not duplicate record writes).
- **SDK availability verified** (2026-08-24): both endpoints are generated in petrel-kotlin — `Petrel/kotlin/src/main/kotlin/blue/catbird/petrel/generated/lexicons/app/bsky/AppBskyUnspeccedGetSuggestedOnboardingUsers.kt` and `.../AppBskyActorSearchActors.kt`. No PETREL-TODO is required for this task; if a future regeneration drops either, re-run `cd Petrel && python3 run.py --manifest generator/manifests/petrel-core.json --language both` rather than hand-writing the call.
- Produces:
```kotlin
interface OnboardingRepository {
    /**
     * Curated onboarding suggestions. Mirrors social-app
     * `screens/Search/util/useSuggestedOnboardingUsers.ts`: when [searchFallback] is true the
     * curated (English-only) endpoint is replaced by an actor search over the app-language
     * localized display name of the category.
     */
    suspend fun suggestedUsers(
        category: String?,
        localizedCategoryLabel: String?,
        searchFallback: Boolean,
        limit: Int = 20,
    ): Result<List<SuggestedActor>>
    suspend fun suggestedStarterPacks(limit: Int = 10): Result<List<SuggestedStarterPack>>
}
data class SuggestedActor(val did: String, val handle: String, val displayName: String?,
    val avatarUrl: String?, val description: String?)
data class SuggestedStarterPack(val uri: String, val cid: String, val name: String,
    val description: String?, val listUri: String?, val feedUris: List<String>, val sampleAvatars: List<String>)
```
- Interest tag constants: `object OnboardingInterests { val TAGS = listOf("animals","art","books","comedy","comics","culture","dev","education","food","gaming","journalism","movies","music","nature","news","pets","photography","politics","science","sports","tech","tv","writers"); @Composable fun displayName(tag: String): String }` — `TAGS` mirrors `lib/interests` exactly at implementation time; `displayName` resolves the localized chip label from `strings.xml` (`R.string.interest_<tag>`) and doubles as the search query for the non-English fallback.

**Depends on:** Task 6.
**Size:** L

- [ ] StepProfile: photo-picker (`ActivityResultContracts.PickVisualMedia`) or "create avatar" grid (emoji × color swatches, rendered to a 1000×1000 bitmap via `Canvas` when committing); preview circle.
- [ ] StepInterests: `FlowRow` of `FilterChip`s over `OnboardingInterests.TAGS`; continue always enabled.
- [ ] `OnboardingRepositoryImpl.suggestedUsers`: when `searchFallback == false` call `atProtoClient.app.bsky.unspecced.getSuggestedOnboardingUsers(AppBskyUnspeccedGetSuggestedOnboardingUsersParameters(category = category, limit = limit))` and map `output.actors` (`AppBskyActorDefsProfileView`) → `SuggestedActor`; when `true` call `atProtoClient.app.bsky.actor.searchActors(AppBskyActorSearchActorsParameters(q = localizedCategoryLabel.orEmpty(), limit = 10))` and map `output.actors` through the **same** mapper. Both branches return `Result.success(emptyList())` on parse failure so the step degrades to "skip" (risk 5).
- [ ] Fallback decision lives in the ViewModel, not the repository: `searchFallback = !settingsRepository.appLanguage.startsWith("en")` (device-local app language, key owned by 10-settings), and `localizedCategoryLabel = OnboardingInterests.displayName(category)` resolved with the app-language locale — this is the exact split in `useSuggestedOnboardingUsers.ts` (`search` flag + `interestsDisplayNames[category]`).
- [ ] StepSuggestedAccounts: `LazyColumn` of actor cards with follow toggle (optimistic, records into `followedDids`; actual follow records written at finish via Task 8 bulk write — matching official's bulk approach for the official account + starter pack, while per-card follows use `ProfileRepository.follow` immediately like official's inline toggles). Empty/error → message + Continue.
- [ ] StepSuggestedStarterPacks: pack cards with "Follow all" (adds pack's list members to the pending bulk-follow set).
- [ ] Test:
```kotlin
@Test
fun `suggestedUsers uses curated onboarding endpoint with the interest category`() = runTest {
    coEvery { client.app.bsky.unspecced.getSuggestedOnboardingUsers(any()) } returns successWithActors
    val out = repo.suggestedUsers(
        category = "tech", localizedCategoryLabel = "Tech", searchFallback = false).getOrThrow()
    assertEquals("alice.bsky.social", out.first().handle)
    coVerify { client.app.bsky.unspecced.getSuggestedOnboardingUsers(
        AppBskyUnspeccedGetSuggestedOnboardingUsersParameters(category = "tech", limit = 20)) }
    coVerify(exactly = 0) { client.app.bsky.actor.searchActors(any()) }
}

@Test
fun `non-english app language falls back to searchActors with the localized label`() = runTest {
    coEvery { client.app.bsky.actor.searchActors(any()) } returns successWithActors
    repo.suggestedUsers(
        category = "tech", localizedCategoryLabel = "Technologie", searchFallback = true).getOrThrow()
    coVerify { client.app.bsky.actor.searchActors(
        AppBskyActorSearchActorsParameters(q = "Technologie", limit = 10)) }
    coVerify(exactly = 0) { client.app.bsky.unspecced.getSuggestedOnboardingUsers(any()) }
}
```

### Task 8: Onboarding finish commit

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/onboarding/StepFinished.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/OnboardingCommitter.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/OnboardingCommitterTest.kt`

**Interfaces:**
- Consumes: INFRA-1 `PreferencesRepository` (`setInterests(tags)`, `overwriteSavedFeeds(feeds)`), typed `ComAtprotoRepoApplyWrites`, `ComAtprotoRepoUploadBlob`, `ComAtprotoRepoGetRecord`/`PutRecord` for profile upsert, existing avatar-upload path in `ProfileRepository` (**migrate its `JsonElement` blob handling to the typed `ComAtprotoRepoUploadBlobOutput` while touching it — see ListRepository.uploadAvatar note in Part 2 program rules**).
- Produces:
```kotlin
class OnboardingCommitter @Inject constructor(
    private val client: ATProtoClient,
    private val preferencesRepository: PreferencesRepository,
    private val profileRepository: ProfileRepository,
) {
    data class Input(
        val did: String, val interests: List<String>,
        val avatar: OnboardingAvatar?, val extraFollowDids: List<String>,
        val starterPack: StarterPackRef?,   // (uri, cid, feedUris)
    )
    suspend fun commit(input: Input)   // never throws; logs per-branch failures
}
```

**Depends on:** Task 7, INFRA-1.
**Size:** M

- [ ] Bulk follows: chunk `[BSKY_APP_DID] + extraFollowDids` into ≤50-write `applyWrites` batches creating `app.bsky.graph.follow` records (`subject`, `createdAt`, `via = starterPack` when present); `BSKY_APP_DID = "did:plc:z72i7hdynmk6r22z27h6tvur"`.
- [ ] Interests first, then default saved feeds — Discover (`at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/whats-hot`), Following (`type=timeline, value="following"`), Video (`at://…/app.bsky.feed.generator/thevids`), all pinned, plus starter-pack feeds pinned after — via INFRA-1 `overwriteSavedFeeds` (verify exact feed URIs against `lib/constants.ts` at implementation).
- [ ] Profile upsert: read existing `app.bsky.actor.profile/self`, upload avatar blob when present (`uploadBlob` with mime), set `joinedViaStarterPack`, ensure `createdAt`, `putRecord` back with the read `cid` as `swapRecord` guard.
- [ ] All three branches run concurrently (`coroutineScope { launch { … } }`), each in `runCatching` with `Timber.e`; afterwards refresh preferences + own profile caches, call `OnboardingStateStore.finish(did)`, start the follow-10 guide (`ProgressGuideStore.start(did, ProgressGuideName.FOLLOW_10)` — Task 18; no-op if Task 18 has not landed), then request `POST_NOTIFICATIONS` permission (API 33+).
- [ ] Test:
```kotlin
@Test
fun `commit continues when follow batch fails`() = runTest {
    coEvery { client.com.atproto.repo.applyWrites(any()) } throws IOException()
    coEvery { preferencesRepository.setInterests(any()) } returns Result.success(Unit)
    committer.commit(input)   // must not throw
    coVerify { preferencesRepository.setInterests(listOf("tech")) }
    coVerify { preferencesRepository.overwriteSavedFeeds(any()) }
}
```

### Task 9: Shell restructure — 5 tabs, persistent bottom bar, badges, account-switcher hook

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/navigation/TopLevelDestination.kt` (add `Profile` entry)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (add `MY_PROFILE = "my_profile"`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (add MY_PROFILE tab root → `ProfileScreen(selfMode)`)
- Modify: `app/src/main/kotlin/blue/catbird/ui/CatbirdScaffold.kt` (persistent nav suite, badges, long-press, re-tap scroll-to-top for all tabs)
- Create: `app/src/main/kotlin/blue/catbird/ui/ShellViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/ui/ShellViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/CatbirdScaffoldTabTest.kt`

**Interfaces:**
- Consumes: `NotificationRepository` unread count, `UnifiedChatRepository` unread count (coordinate exact flow names with area 07 — this task consumes `Flow<Int>` from each), INFRA-3 account switcher dialog (`AccountSwitcherSheet(onDismiss)` composable), INFRA-4 untouched.
- Produces:
```kotlin
@HiltViewModel
class ShellViewModel @Inject constructor(
    notificationRepository: NotificationRepository,
    chatRepository: UnifiedChatRepository,
) : ViewModel() {
    val unreadNotifications: StateFlow<Int>
    val unreadChats: StateFlow<Int>
}
```

**Depends on:** INFRA-3 (long-press switcher; the rest of the task is independent — gate the long-press behind availability), area 07 unread flows (stub with `flowOf(0)` until wired).
**Size:** L

- [ ] Add `TopLevelDestination.Profile(route = Routes.MY_PROFILE, icons = person filled/outlined, label = "Profile")` as the fifth tab; MY_PROFILE composable renders `ProfileScreen` for the session DID with back button hidden.
- [ ] **Persistent bottom bar:** replace the `showNavigationSuite` root-only check with a deny-list — hide only for `Routes.AUTH`, `Routes.POST_COMPOSER`, and conversation-detail routes (keyboard-heavy, matches Catbird chat ergonomics); all other stack screens keep the suite, matching official native behavior.
- [ ] `MainActivity` passes `shellViewModel.unreadChats/unreadNotifications` into `CatbirdScaffold` (currently dead parameters — this makes badges live). Notification badge text caps at "10+" per official.
- [ ] Re-tap scroll-to-top generalized: promote `SCROLL_TO_TOP_KEY` bumping to every tab root's `SavedStateHandle` (Search, Notifications, Chats, MyProfile consume the same pattern FeedScreen already implements); second re-tap when the tab has a detail stack pops to the tab root first (`popBackStack(tabRoute, inclusive = false)`), matching official soft-reset ordering.
- [ ] Profile tab item wraps in `combinedClickable`-equivalent: `NavigationSuiteScaffold` items don't expose long-press, so build the bottom bar as a custom `NavigationBar` inside the scaffold's `navigationSuiteItems` fallback OR (simpler, chosen) attach `Modifier.pointerInput` `detectTapGestures(onLongPress = { showAccountSwitcher = true })` on the Profile item's icon Box; render INFRA-3's `AccountSwitcherSheet` when set.
- [ ] Keep `backBehavior initialRoute` parity (already provided by `popUpTo(startDestination){saveState}` + `restoreState`); add regression Compose test:
```kotlin
@Test
fun switchingTabsPreservesDetailStack() {
    composeRule.setContent { CatbirdScaffold(navController, isAuthenticated = true) }
    // navigate Search → profile detail, switch Home, switch back
    composeRule.runOnUiThread { navController.navigate(Routes.SEARCH); navController.navigate(Routes.profile("did:plc:x")) }
    composeRule.runOnUiThread { navController.navigate(Routes.HOME) { popUpTo(navController.graph.startDestinationId){saveState=true}; restoreState=true; launchSingleTop=true } }
    composeRule.runOnUiThread { navController.navigate(Routes.SEARCH) { popUpTo(navController.graph.startDestinationId){saveState=true}; restoreState=true; launchSingleTop=true } }
    assertEquals("profile/{did}", navController.currentDestination?.route)
}
```

### Task 10: Left drawer

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/DrawerContent.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/DrawerViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/CatbirdScaffold.kt` (wrap content in `ModalNavigationDrawer`)
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedScreen.kt` (top-bar avatar button opens drawer — verify current top-bar shape first, add avatar leading icon)
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/DrawerContentTest.kt`

**Interfaces:**
- Consumes: `ProfileRepository` self-profile (name/handle/avatar/followers/following), `ShellViewModel` unread counts, in-app browser opener (Task 11).
- Produces: `@Composable fun DrawerContent(onNavigate: (String) -> Unit, onOpenUrl: (String) -> Unit, onClose: () -> Unit)`; constants `object SupportLinks { const val HELP_DESK = "https://blueskyweb.zendesk.com/hc/en-us"; fun feedbackUrl(email: String?, handle: String?): String }`.

**Depends on:** Task 9.
**Size:** M

- [ ] `ModalNavigationDrawer(drawerState, gesturesEnabled = isAtTabRoot && isAuthenticated)` with `drawerContent = { ModalDrawerSheet(Modifier.widthIn(max = 400.dp)) { DrawerContent(...) } }`; `isAtTabRoot` computed from `currentRoute in TopLevelDestination routes + Routes.MY_PROFILE`.
- [ ] Header: avatar (tap → MY_PROFILE tab), display name, handle, "N followers · M following" (tap-through to follower/following lists).
- [ ] Menu items (signed-in): Search, Home, Chats, Notifications (+count), Feeds (`Routes.FEED_DISCOVERY`), Lists (`Routes.LISTS`), Saved (`Routes.BOOKMARKS`), Profile, Settings — `NavigationDrawerItem` with selected state from current tab; every tap closes drawer then navigates.
- [ ] Footer: Feedback → `SupportLinks.feedbackUrl(...)`, Help → `SupportLinks.HELP_DESK`, both through `onOpenUrl` (in-app browser).
- [ ] Compose test asserting all nine signed-in items exist and Settings navigates:
```kotlin
composeRule.onNodeWithText("Settings").performClick()
assertEquals(Routes.SETTINGS, navController.currentDestination?.route)
```

### Task 11: In-app browser + consent

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/util/LinkOpener.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/components/InAppBrowserConsentDialog.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (add `inAppBrowser: Boolean?` tri-state pref + flow)
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ContentMediaSettingsScreen.kt` (toggle row)
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (route external-link taps through `LinkOpener`)
- Test: `app/src/test/kotlin/blue/catbird/util/LinkOpenerTest.kt`

**Interfaces:**
- Produces:
```kotlin
class LinkOpener @Inject constructor(private val settings: SettingsRepository) {
    sealed class Action {
        data class OpenCustomTab(val url: String) : Action()
        data class OpenExternal(val url: String) : Action()
        data class AskConsent(val url: String) : Action()
        data class Internal(val route: String) : Action()   // bsky.app links stay in-app
    }
    fun resolve(url: String): Action
}
```

**Depends on:** Task 3 (`CustomTabLauncher`), Task 14 (`DeepLinkRouter.matchWebUrl` for the `Internal` branch — stub as null-check until then).
**Size:** M

- [ ] `resolve` rules: `mailto:` → external; bsky.app URL matched by the deep-link table → `Internal(route)`; else consult pref: `null` → `AskConsent`, `true` → `OpenCustomTab`, `false` → `OpenExternal`. Custom Tab failure falls back to external.
- [ ] Consent dialog (M3 `AlertDialog`): "Use in-app browser" / "Use my default browser", persists choice then opens; hosted once at scaffold level via a `MutableStateFlow<String?>` pending-URL in `ShellViewModel`.
- [ ] Sweep call sites opening `Intent.ACTION_VIEW` on http(s) (PostCard facets/embeds, AboutScreen links, drawer footer) to `LinkOpener`. Every swept call site must pass the **display label** it rendered alongside the URL — Task 16 adds the `label` parameter and the anti-spoof check in front of these same branches, so plumb the label now rather than re-touching each site twice.
- [ ] Test:
```kotlin
@Test
fun `unset preference asks consent`() {
    every { settings.inAppBrowser } returns null
    assertEquals(LinkOpener.Action.AskConsent("https://x.com/a"), opener.resolve("https://x.com/a"))
}
```

### Task 12: Offline wiring

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/network/ConnectivityGate.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/CatbirdScaffold.kt` (transient "No internet connection" `Snackbar`-style banner on loss, auto-dismiss on regain)
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedViewModel.kt` (refetch on reconnect — verify current refresh entry point and call it from a `NetworkMonitor.isOnline` collector)
- Test: `app/src/test/kotlin/blue/catbird/network/ConnectivityGateTest.kt`

**Interfaces:**
- Consumes: existing `NetworkMonitor` (`network/NetworkMonitor.kt`).
- Produces:
```kotlin
@Singleton
class ConnectivityGate @Inject constructor(monitor: NetworkMonitor, scope: CoroutineScope) {
    val isOnline: StateFlow<Boolean>
    val reconnects: SharedFlow<Unit>       // emits on false→true edges only
}
```

**Depends on:** none (parallel-safe).
**Size:** S

- [ ] `reconnects` = `isOnline.distinctUntilChanged().filter { it }.drop(1).map {}` shared in the app scope.
- [ ] Scaffold collects `isOnline`; on false shows a slim banner above the nav suite; official parity note: official has no banner, so keep it subtle and auto-hiding (3s after reconnect) — the load-bearing parity is refetch-on-reconnect, which Home/Notifications/Chats ViewModels get by collecting `reconnects` and invoking their existing refresh functions.
- [ ] Test:
```kotlin
@Test
fun `reconnects emits only on offline-to-online edge`() = runTest {
    val monitor = FakeNetworkMonitor(initial = true)
    val gate = ConnectivityGate(monitor, backgroundScope)
    val hits = mutableListOf<Unit>()
    backgroundScope.launch { gate.reconnects.toList(hits) }
    monitor.set(false); monitor.set(true); runCurrent()
    assertEquals(1, hits.size)
}
```

### Task 12A: ServiceConfigRepository (`app.bsky.unspecced.getConfig`)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/ServiceConfigRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/RepositoryModule.kt` (`@Provides @Singleton`)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ServiceConfigRepositoryTest.kt`

**Interfaces:**
- Consumes: `atProtoClient.app.bsky.unspecced.getConfig()` → `AppBskyUnspeccedGetConfigOutput(checkEmailConfirmed: Boolean?, liveNow: List<AppBskyUnspeccedGetConfigLiveNowConfig>?)`, where `AppBskyUnspeccedGetConfigLiveNowConfig(did: DID, domains: List<String>)` (verified generated at `Petrel/kotlin/src/main/kotlin/blue/catbird/petrel/generated/lexicons/app/bsky/AppBskyUnspeccedGetConfig.kt`); `AuthRepository.authState` (refetch on DID change).
- Produces:
```kotlin
data class ServiceConfig(
    /** Server gate for the email-verification nag. Defaults to true while loading and on failure. */
    val checkEmailConfirmed: Boolean = true,
    /** did -> allowed external domains for that account's live link. Empty when unknown. */
    val liveNow: Map<String, List<String>> = emptyMap(),
)

@Singleton
class ServiceConfigRepository @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val authRepository: AuthRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** Single cached config for the whole app. Never null; starts at ServiceConfig(). */
    val config: StateFlow<ServiceConfig>
    suspend fun refresh(): Result<ServiceConfig>
    /** True when [did] is on the liveNow allow-list. */
    fun canGoLive(did: String): Boolean
    /** True when [url]'s host matches (or is a subdomain of) one of [did]'s allowed domains. */
    fun isAllowedLiveDomain(did: String, url: String): Boolean
}
```

**Depends on:** none (parallel-safe).
**Size:** S

- [ ] Fetch once per authenticated DID (and once unauthenticated at cold start) with a 6-hour freshness window; `refresh()` forces. Failures log at `Timber.w` and leave the previous value in place — the shell must never block on this call.
- [ ] `checkEmailConfirmed` mapping is `output.checkEmailConfirmed ?: true` (parity with `state/service-config.tsx`: "probably true, so default to true when loading"), so a config outage keeps the reminder working rather than silently disabling it.
- [ ] `liveNow` maps to `output.liveNow.orEmpty().associate { it.did.toString() to it.domains }`. `isAllowedLiveDomain` compares `Uri.parse(url).host?.lowercase()` against each allowed domain with exact-or-suffix matching (`host == d || host.endsWith(".$d")`); an unparseable URL or unknown DID returns false.
- [ ] Consumers (documented here so nobody adds a second call site): Task 13 email reminder gate; **05-profiles** live badge / live state / watch-live link-out; **06-search** trending gate. All inject this repository and read `config`.
- [ ] Test:
```kotlin
@Test
fun `checkEmailConfirmed defaults to true on failure and liveNow domain matching is suffix-aware`() = runTest {
    coEvery { client.app.bsky.unspecced.getConfig() } throws IOException()
    assertTrue(repo.config.value.checkEmailConfirmed)

    coEvery { client.app.bsky.unspecced.getConfig() } returns response(
        AppBskyUnspeccedGetConfigOutput(
            checkEmailConfirmed = false,
            liveNow = listOf(AppBskyUnspeccedGetConfigLiveNowConfig(
                did = DID("did:plc:live"), domains = listOf("twitch.tv"))),
        ))
    repo.refresh()
    assertFalse(repo.config.value.checkEmailConfirmed)
    assertTrue(repo.canGoLive("did:plc:live"))
    assertTrue(repo.isAllowedLiveDomain("did:plc:live", "https://www.twitch.tv/foo"))
    assertFalse(repo.isAllowedLiveDomain("did:plc:live", "https://eviltwitch.tv/foo"))
    assertFalse(repo.canGoLive("did:plc:other"))
}
```

### Task 13: Account-status gates + email verification reminder

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/auth/AccountStatusGate.kt` (Takendown + Deactivated screens)
- Create: `app/src/main/kotlin/blue/catbird/ui/components/EmailVerificationDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/auth/ReminderStore.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/auth/AuthRepository.kt` (surface `emailConfirmed` + account status from session hydration; add `requestEmailConfirmation()`, `confirmEmail(code)`)
- Modify: `app/src/main/kotlin/blue/catbird/MainActivity.kt` (gate rendering + reminder trigger)
- Test: `app/src/test/kotlin/blue/catbird/data/auth/ReminderStoreTest.kt`

**Interfaces:**
- Consumes: typed `ComAtprotoServerRequestEmailConfirmation`, `ComAtprotoServerConfirmEmail`, `ComAtprotoServerActivateAccount`, `ComAtprotoServerGetSession` (for `emailConfirmed`/`status`); `OnboardingStateStore.isActive`; `ServiceConfigRepository.config` (Task 12A) for `checkEmailConfirmed`.
- Produces:
```kotlin
class ReminderStore @Inject constructor(@ApplicationContext context: Context) {
    fun shouldShowEmailReminder(
        did: String,
        emailConfirmed: Boolean,
        onboardingActive: Boolean,
        checkEmailConfirmed: Boolean,   // ServiceConfig gate; false => never remind
    ): Boolean
    fun snoozeEmailReminder(did: String)   // stores LocalDate.now() per DID
}
sealed class AccountStatus { data object Active; data object Takendown; data object Deactivated; data object SignupQueued }
```

**Depends on:** Task 5 (SignupQueued screen reuse), Task 6 (onboarding-active check), Task 12A (`checkEmailConfirmed` gate).
**Size:** M

- [ ] Extend session hydration: after gateway restore, call `com.atproto.server.getSession` to populate `emailConfirmed` and `status` into a new `AuthState.Authenticated(did, emailConfirmed, status)` (keep binary-compatible by adding defaulted fields).
- [ ] `MainActivity`: `when (status)` renders Takendown (copy + support link + logout), Deactivated (Reactivate → `activateAccount` then re-hydrate; or logout), SignupQueued, else the scaffold.
- [ ] Reminder: `LaunchedEffect(authState)` once per resume — `shouldShowEmailReminder(did, emailConfirmed, onboardingActive, serviceConfig.checkEmailConfirmed)` true ⇒ show `EmailVerificationDialog` (send-email button → `requestEmailConfirmation`; code field → `confirmEmail(code, email)`; "Maybe later") and immediately snooze. Also open the dialog with a prefilled code from `intent/verify-email` deep links (Task 14).
- [ ] Gate ordering inside `shouldShowEmailReminder`: `checkEmailConfirmed == false` ⇒ return false **before** touching the snooze store, so turning the gate back on does not consume the user's daily slot. `ServiceConfigRepository` defaults `checkEmailConfirmed` to `true`, so a config outage keeps parity behavior.
- [ ] Test:
```kotlin
@Test
fun `reminder shows once per day, never during onboarding, never when the service gate is off`() {
    assertTrue(store.shouldShowEmailReminder(
        "did:a", emailConfirmed = false, onboardingActive = false, checkEmailConfirmed = true))
    store.snoozeEmailReminder("did:a")
    assertFalse(store.shouldShowEmailReminder("did:a", false, false, true))
    assertFalse(store.shouldShowEmailReminder("did:b", false, /*onboarding*/ true, true))
    assertFalse(store.shouldShowEmailReminder("did:c", false, false, /*gate off*/ false))
    // gate-off must not burn the daily slot
    assertTrue(store.shouldShowEmailReminder("did:c", false, false, true))
}
```

### Task 14: Deep-link table expansion + intent links

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/navigation/DeepLinkRouter.kt` (new full-coverage parser; `DeepLinkHandler` delegates to it and keeps OAuth/share handling)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/DeepLinkHandler.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (add `SEARCH_QUERY = "search?q={q}"`, `HASHTAG = "hashtag/{tag}"`, `STARTER_PACK = "starter_pack/{name}/{rkey}"` route + builders; hashtag/starter-pack screens are owned by their feature areas — router targets the routes, landing on Search-with-query until those areas ship)
- Modify: `app/src/main/AndroidManifest.xml` (broaden bsky.app filter to `android:pathPattern` covering `/feeds`, `/lists`, `/start/..`, `/starter-pack/..`, `/intent/..`, `/support/..`; add `bluesky://` + `bsky://` schemes)
- Modify: `app/src/main/kotlin/blue/catbird/MainActivity.kt` (auth-deferred replay: hold non-OAuth deep links while `AuthState.Loading`/`Unauthenticated`, replay on `Authenticated`)
- Test: `app/src/test/kotlin/blue/catbird/navigation/DeepLinkRouterTest.kt`

**Interfaces:**
- Produces:
```kotlin
object DeepLinkRouter {
    sealed class Match {
        data class Navigate(val route: String) : Match()
        data class Compose(val text: String?, val imageUris: List<String>) : Match()
        data class VerifyEmail(val code: String) : Match()
        data object None : Match()
    }
    /** Handles https://bsky.app/**, bluesky://**, bsky://**, at:// */
    fun match(uri: Uri): Match
    fun matchWebUrl(url: String): String?   // route or null; used by LinkOpener
}
```

**Depends on:** Task 9 (route set), Task 13 (verify-email dialog).
**Size:** L

- [ ] Port the `routes.ts` path table as an ordered list of `(Regex, (MatchResult) -> Match)` entries; cover at minimum: profile (+followers/follows/known-followers/lists/feed/post/liked-by/reposted-by/quotes → nearest existing Android screen, falling back to the parent screen when a sub-screen doesn't exist yet, with a `Timber.i` marker for the owning area), `/search?q=`, `/hashtag/:tag`, `/feeds`, `/lists`, `/notifications`, `/messages(/:conversation)`, `/settings(/…)` mapped onto the existing `SETTINGS_*` routes, `/saved`, `/support/*` → in-app browser URL.
- [ ] `intent/compose`: parse `text`, split/validate `imageUris` with the official regex (`^[\w.:\-_/]+\|\d+(\.\d+)?\|\d+(\.\d+)?$`, reject http(s)) and produce `Match.Compose`; MainActivity forwards into `Routes.composer()` + hands text/images to the composer via `SavedStateHandle` on the composer entry (coordinate key names with area covering the composer: `"sharedText"`, `"sharedImageUris"`).
- [ ] `intent/verify-email?code=` → `Match.VerifyEmail`, MainActivity opens `EmailVerificationDialog` prefilled.
- [ ] Launch-intent dedupe: remember the last handled `intent.dataString + intent.action` in the Activity and skip identical replays from `onNewIntent` config-change redelivery.
- [ ] Auth-deferred replay: extend the existing `pendingDeepLink` to also wait for `AuthState.Authenticated` (not just nav-controller readiness), preserving OAuth callbacks as immediate.
- [ ] Test:
```kotlin
@Test
fun `bsky post url routes to thread with at-uri`() {
    val m = DeepLinkRouter.match(Uri.parse("https://bsky.app/profile/alice.bsky.social/post/3kabc"))
    assertEquals(DeepLinkRouter.Match.Navigate(
        Routes.thread("at://alice.bsky.social/app.bsky.feed.post/3kabc")), m)
}
@Test
fun `compose intent rejects remote image uris`() {
    val m = DeepLinkRouter.match(Uri.parse(
        "bluesky://intent/compose?text=hi&imageUris=https://evil.com/x.jpg|100|100"))
    assertEquals(emptyList<String>(), (m as DeepLinkRouter.Match.Compose).imageUris)
}
```

### Task 15: Share target polish + app shortcuts + notification route contract

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/services/deeplink/ShareIntentHandler.kt` (images + multiple + text into a `PendingShare` holder)
- Create: `app/src/main/kotlin/blue/catbird/services/deeplink/PendingShareStore.kt`
- Create: `app/src/main/res/xml/shortcuts.xml` (static: compose/search/notifications)
- Create: `app/src/main/kotlin/blue/catbird/services/deeplink/ConversationShortcutPublisher.kt`
- Modify: `app/src/main/AndroidManifest.xml` (`<meta-data android:name="android.app.shortcuts" …>`; `ACTION_SEND_MULTIPLE` filter)
- Modify: `app/src/main/kotlin/blue/catbird/MainActivity.kt` (share intents → composer with prefill; shortcut intents route through DeepLinkRouter)
- Test: `app/src/test/kotlin/blue/catbird/services/deeplink/ShareIntentHandlerTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Singleton
class PendingShareStore @Inject constructor() {
    data class PendingShare(val text: String?, val imageUris: List<Uri>)
    fun set(share: PendingShare)
    fun consume(): PendingShare?     // one-shot
}
class ConversationShortcutPublisher @Inject constructor(@ApplicationContext val context: Context) {
    fun publish(conversations: List<ShortcutConvo>)  // ShortcutConvo(id, title, isBsky, iconBitmap?)
}
```
- Notification contract (for area 07): notification `PendingIntent`s must carry `putExtra("catbird_route", Routes.xxx(...))`; `DeepLinkHandler.parse` gains a `catbird_route` branch that trusts only routes reproducible by `DeepLinkRouter` route builders.

**Depends on:** Task 14; composer prefill keys shared with the composer area (same `SavedStateHandle` keys as Task 14).
**Size:** M

- [ ] `ShareIntentHandler`: handle `ACTION_SEND` (`EXTRA_TEXT` and/or `EXTRA_STREAM` image) and `ACTION_SEND_MULTIPLE` (up to 4 images, mirroring composer limits); persist read permission via `contentResolver.takePersistableUriPermission` where grantable, else copy to cache; stash in `PendingShareStore`; MainActivity navigates to `Routes.composer()` and the composer consumes the store.
- [ ] Static shortcuts (`shortcuts.xml`): `new_post` → `blue.catbird://intent/compose`, `search` → route intent, `notifications` → route intent; all `android:targetClass=".MainActivity"`.
- [ ] Dynamic shortcuts: `ConversationShortcutPublisher` builds `ShortcutInfoCompat` with `setLongLived(true)`, `setCategories(setOf("blue.catbird.category.SHARE_TARGET"))`, intent `blue.catbird://conversation/{id}` (or `bsky_conversation`); call site: chat list refresh (area 07/chat owns invocation; this task ships the publisher + a call from `UnifiedChatRepository`'s existing refresh completion, top 4 conversations).
- [ ] Test:
```kotlin
@Test
fun `send_multiple stores capped image list and text`() {
    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(u1, u2, u3, u4, u5))
        putExtra(Intent.EXTRA_TEXT, "look")
    }
    handler.handle(intent)
    val share = store.consume()!!
    assertEquals(4, share.imageUris.size)
    assertEquals("look", share.text)
}
```

### Task 16: LinkWarning — anti-spoof check on every external link

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/util/UrlWarning.kt`
- Create: `app/src/main/res/raw/tlds.txt` (IANA TLD list, lowercase, one per line — vendored, refreshed manually)
- Create: `app/src/main/kotlin/blue/catbird/ui/components/LinkWarningDialog.kt`
- Modify: `app/src/main/kotlin/blue/catbird/util/LinkOpener.kt` (Task 11 — add the `label` parameter and the `Warn` action)
- Modify: `app/src/main/kotlin/blue/catbird/ui/ShellViewModel.kt` (pending-warning state next to the Task 11 pending-consent state)
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (facet + external-embed taps pass their rendered label)
- Test: `app/src/test/kotlin/blue/catbird/util/UrlWarningTest.kt`

**Interfaces:**
- Consumes: `LinkOpener` (Task 11), `SettingsRepository.inAppBrowser` (Task 11).
- Produces:
```kotlin
/** Port of social-app `lib/strings/url-helpers.ts` (linkRequiresWarning + helpers). */
object UrlWarning {
    val TRUSTED_HOSTS = listOf("bsky.app", "bsky.social", "blueskyweb.xyz", "blueskyweb.zendesk.com")
    fun linkRequiresWarning(uri: String, label: String): Boolean
    fun labelToDomain(label: String): String?
    fun isPossiblyAUrl(str: String): Boolean
    fun isValidDomain(str: String): Boolean
    fun isTrustedHost(host: String): Boolean
}
// LinkOpener gains:
sealed class Action { /* … Task 11 … */ data class Warn(val url: String, val label: String) : Action() }
fun resolve(url: String, label: String = url): Action
```

**Depends on:** Task 11 (LinkOpener + consent host).
**Size:** M

- [ ] Port the heuristic verbatim — this is the whole task, so it ships as one pure, fully unit-tested object:
```kotlin
object UrlWarning {
    val TRUSTED_HOSTS = listOf("bsky.app", "bsky.social", "blueskyweb.xyz", "blueskyweb.zendesk.com")

    fun isTrustedHost(host: String): Boolean {
        val h = host.lowercase()
        return TRUSTED_HOSTS.any { h == it || h.endsWith(".$it") }
    }

    private fun hostOf(value: String): String? = try {
        java.net.URI(value).host?.lowercase()?.takeIf { it.isNotEmpty() }
    } catch (e: java.net.URISyntaxException) {
        null
    }

    /** Lowercase hostname if [label] parses as a URL (with or without a scheme), else null. */
    fun labelToDomain(label: String): String? {
        if (label.any { it.isWhitespace() }) return null      // spaces => definitely not a URL
        return hostOf(label) ?: hostOf("https://$label")
    }

    fun isPossiblyAUrl(str: String): Boolean {
        val s = str.trim()
        if (s.startsWith("http://") || s.startsWith("https://")) return true
        val firstWord = s.split(' ', '/', '\t', '\n').firstOrNull().orEmpty()
        return isValidDomain(firstWord)
    }

    /** True when [str] ends in a known TLD preceded by a dot (mirrors the `tlds` package check). */
    fun isValidDomain(str: String): Boolean {
        val lower = str.lowercase()
        return Tlds.all.any { tld ->
            val i = lower.lastIndexOf(tld)
            i > 0 && lower[i - 1] == '.' && i == lower.length - tld.length
        }
    }

    fun linkRequiresWarning(uri: String, label: String): Boolean {
        // Relative paths and fragments are internal content — never warn.
        if (uri.startsWith("/") || uri == "#") return false
        val host = hostOf(uri) ?: return true                 // unparseable target => warn
        val labelDomain = labelToDomain(label)
        return if (isTrustedHost(host)) {
            // Internal target: warn only if the label impersonates some *other* app/site.
            labelDomain != null && labelDomain != host && isPossiblyAUrl(labelDomain)
        } else {
            // External target: warn unless the label's domain is exactly the target host.
            labelDomain == null || labelDomain != host
        }
    }
}
```
- [ ] `Tlds.all: Set<String>` loads `res/raw/tlds.txt` once (lazy, `@Singleton`-injected loader or a `context.resources.openRawResource` read behind `by lazy`); the pure `UrlWarning` functions take it via an injectable `Tlds` object so JVM tests can supply a small fixture set.
- [ ] `LinkOpener.resolve(url, label)` runs the check **before** the existing branches: `mailto:` and `at://` bypass (handled as today, matching `useOpenLink`'s special cases); `Internal(route)` bypasses (a bsky.app route that stays in-app cannot spoof); otherwise `linkRequiresWarning(url, label)` true ⇒ `Action.Warn(url, label)`, and only after the user confirms does the original consent/custom-tab/external resolution run. Default `label = url` keeps existing call sites compiling with no behavior change.
- [ ] `LinkWarningDialog`: M3 `AlertDialog` naming the real destination host in bold with the full URL below, "Visit Site" (primary) / "Cancel"; hosted once at scaffold level from `ShellViewModel.pendingLinkWarning: StateFlow<Action.Warn?>`, alongside Task 11's consent dialog — confirming a warning then falls through to consent if the browser preference is still unset.
- [ ] Call-site sweep: `PostCard` facet links (label = the rendered facet text), external embed cards (label = the card's displayed domain/title), profile-description facets, list/feed description facets, and the Task 10 drawer footer (label = the URL, so it never warns). Anything that opens a link without a label must pass the URL explicitly, not silently default.
- [ ] Test:
```kotlin
@Test
fun `warns when the label impersonates a different domain`() {
    assertTrue(UrlWarning.linkRequiresWarning("https://evil.example/x", "bsky.app"))
    assertTrue(UrlWarning.linkRequiresWarning("https://bsky.app/profile/a", "evil.example"))
}

@Test
fun `does not warn when label matches host or is not url-like`() {
    assertFalse(UrlWarning.linkRequiresWarning("https://example.com/x", "example.com"))
    assertFalse(UrlWarning.linkRequiresWarning("https://bsky.app/profile/a", "my profile"))
    assertFalse(UrlWarning.linkRequiresWarning("/profile/alice", "anything"))
    assertFalse(UrlWarning.linkRequiresWarning("https://sub.bsky.app/x", "sub.bsky.app"))
}

@Test
fun `warns for external targets with no domain-like label and for unparseable uris`() {
    assertTrue(UrlWarning.linkRequiresWarning("https://example.com/x", "click here"))
    assertTrue(UrlWarning.linkRequiresWarning("h ttp://nope", "example.com"))
}
```

### Task 17: Invite friends — share sheet, QR card, `/invite/scan` scanner

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/invite/InviteUrls.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/invite/InviteThemes.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/invite/InviteThemeStore.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/invite/InviteFriendsSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/invite/ThemedQrCard.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/invite/InviteScannerScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/invite/QrScanning.kt` (analyzer + payload matcher)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (add `INVITE_SCAN = "invite/scan"`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (register the route)
- Modify: `app/src/main/AndroidManifest.xml` (`<uses-permission android:name="android.permission.CAMERA"/>`, `<uses-feature android:name="android.hardware.camera.any" android:required="false"/>`)
- Modify: `gradle/libs.versions.toml` + `app/build.gradle.kts` (camera + scanning deps below)
- Test: `app/src/test/kotlin/blue/catbird/feature/invite/InviteUrlsTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/invite/QrScanningTest.kt`

**Interfaces:**
- Consumes: `ProfileRepository` self-profile handle; `Routes.profile(...)`; system share (`Intent.ACTION_SEND`) and `ClipboardManager`.
- Produces:
```kotlin
object InviteUrls {
    /** Canonical URL — QR payload, share text and clipboard all use exactly this. "" for a blank handle. */
    fun shareUrl(handle: String): String
    /** The same URL with the scheme stripped, for the on-screen "Invite link" label. */
    fun displayUrl(handle: String): String
}

enum class InviteThemeKey { DAWN, SUNLIGHT, DAY, DUSK, TWILIGHT, NIGHT }
data class InviteTheme(val key: InviteThemeKey, val background: List<Color>, val foreground: Color, val accent: Color)
object InviteThemes { val ALL: List<InviteTheme>; fun get(key: InviteThemeKey): InviteTheme }

class InviteThemeStore @Inject constructor(@ApplicationContext context: Context) {
    var themeKey: InviteThemeKey            // SharedPreferences "invite", device-local
    fun observe(): Flow<InviteThemeKey>
}

object QrScanning {
    /** Returns the handle from a bsky.app profile QR payload, or null. */
    fun profileHandleFrom(payload: String): String?
}

@Composable fun InviteFriendsSheet(handle: String, onOpenScanner: () -> Unit, onDismiss: () -> Unit)
@Composable fun InviteScannerScreen(onBack: () -> Unit, onProfileScanned: (handle: String) -> Unit)
```

**Depends on:** Task 9 (routes + scaffold). The sheet and scanner ship standalone; the announcement that also opens the sheet is added later by Task 19, so nothing here waits on it.
**Size:** L

- [ ] **Dependency choice (justified, one scanner + one encoder):**
  - Decode: **CameraX + ML Kit barcode-scanning (bundled model)** — `androidx.camera:camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`, plus `com.google.mlkit:barcode-scanning`. Chosen because the official screen is a *custom* viewfinder (333dp rounded frame, inline invalid-QR error with Retry, pre-permission rationale), which needs frame-level access; the bundled ML Kit model works with no Play-services module download and offline. Rejected: `com.google.android.gms:play-services-code-scanner` (no custom UI, downloads an optional module on first use, fails without Play services) and `com.journeyapps:zxing-android-embedded` (launches its own Activity, no Compose story, ZXing Android layer effectively unmaintained). APK cost of the bundled model is ~2.5 MB, contained by `:app`'s existing `arm64-v8a`-only `abiFilters`.
  - Encode: **`com.google.zxing:core`** (pure-JVM, ~0.5 MB) for `QRCodeWriter` → `BitMatrix` → Compose `Canvas`; ML Kit ships no encoder. Add to `libs.versions.toml` as `camerax = "1.4.2"`, `mlkitBarcode = "17.3.0"`, `zxingCore = "3.5.3"` — re-pin to current stable at implementation time and record the versions in the commit.
- [ ] `InviteUrls`: strip a leading `@`, return `""` for a blank handle, otherwise `"https://bsky.app/profile/$bare"`; `displayUrl` = `shareUrl(handle).removePrefix("https://")`. **Every** action reads `shareUrl(handle)` — no second string builder anywhere (this is the invariant the official module is built around).
- [ ] `InviteFriendsSheet` (M3 `ModalBottomSheet`): themed QR card (`ThemedQrCard` renders the `BitMatrix` over the theme gradient with the handle beneath), a horizontally scrolling `ThemePicker` row of six swatches persisting to `InviteThemeStore`, the "Invite link" label showing `displayUrl`, and four actions — **Share** (`Intent.ACTION_SEND` chooser with `shareUrl`), **Save** (draw the card composable into a `Bitmap` via `GraphicsLayer.toImageBitmap()` and write it through `MediaStore.Images` — write-only, no read permission needed on API 29+; on API 26–28 request `WRITE_EXTERNAL_STORAGE` first), **Scan** (`onOpenScanner()`), **Copy** (clipboard + confirmation snackbar). All four disabled when `shareUrl` is empty.
- [ ] `InviteScannerScreen`: permission state machine mirroring the official screen — unknown ⇒ blank screen; denied ⇒ rationale screen ("Camera access needed" + explanatory copy + "Grant access" launching `ActivityResultContracts.RequestPermission`); granted ⇒ `AndroidView { PreviewView }` bound to `Preview` + `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`) running `BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(FORMAT_QR_CODE).build())`, with a 333dp rounded scan frame drawn over a scrim.
- [ ] Decode handling: a `scannerEnabled` flag guards re-entry; on the first non-blank payload run `QrScanning.profileHandleFrom(payload)` — non-null ⇒ disable the scanner and `onProfileScanned(handle)` which navigates with `popUpTo(Routes.INVITE_SCAN) { inclusive = true }` (the official screen uses `navigation.replace`); null ⇒ disable the scanner and show the inline "That doesn't look like a Bluesky profile QR code" error with **Retry** re-enabling it.
```kotlin
object QrScanning {
    private val PROFILE = Regex("""^(?:https?://)?bsky\.app/profile/([^/?#]+)""", RegexOption.IGNORE_CASE)
    fun profileHandleFrom(payload: String): String? =
        PROFILE.find(payload.trim())?.groupValues?.get(1)
}
```
- [ ] Entry points: **05-profiles** owns the round share button on the self profile header and calls `InviteFriendsSheet(handle = selfHandle, …)`; this task exports the composable plus `Routes.INVITE_SCAN` and registers the nav destination. The announcement (`Nux.INVITE_FRIENDS`) is registered in Task 19's queue and its "Try it" opens the same sheet — keep the sheet's visibility state in the **host** (scaffold level), not inside the announcement dialog, so dismissing the announcement cannot unmount the sheet mid-handoff (the exact bug the official code comments call out).
- [ ] Test:
```kotlin
@Test
fun `share, display and QR payload all derive from one canonical url`() {
    assertEquals("https://bsky.app/profile/alice.bsky.social", InviteUrls.shareUrl("@alice.bsky.social"))
    assertEquals("bsky.app/profile/alice.bsky.social", InviteUrls.displayUrl("alice.bsky.social"))
    assertEquals("", InviteUrls.shareUrl(""))
    assertEquals("", InviteUrls.displayUrl("@"))
}

@Test
fun `scanner accepts bsky profile qr payloads and rejects everything else`() {
    assertEquals("alice.bsky.social",
        QrScanning.profileHandleFrom("https://bsky.app/profile/alice.bsky.social"))
    assertEquals("alice.bsky.social", QrScanning.profileHandleFrom(" bsky.app/profile/alice.bsky.social "))
    assertNull(QrScanning.profileHandleFrom("https://evil.example/profile/alice"))
    assertNull(QrScanning.profileHandleFrom("https://bsky.app/post/3kabc"))
}
```

### Task 18: Discover interstitial content + follow-10 ProgressGuide

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/progress/ProgressGuideStore.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/progress/ProgressGuideCard.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/progress/FindPeopleToFollowSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/interstitial/FeedInterstitials.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/DiscoverSuggestionsRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedScreen.kt` (render `FeedRow.InterstitialSlot` rows through `FeedInterstitial`)
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt` (one line: `progressGuideStore.captureFollow()` after a successful follow write — the single follow call site)
- Test: `app/src/test/kotlin/blue/catbird/feature/shell/progress/ProgressGuideStoreTest.kt`

**Interfaces:**
- Consumes: 02-feeds `FeedRow.InterstitialSlot(sliceIndex, kind, key)` + `enum class InterstitialKind { PROGRESS_GUIDE, COMPOSER_PROMPT, TRENDING_TOPICS, SUGGESTED_FOLLOWS, TRENDING_VIDEOS, AGE_ASSURANCE }` (02-feeds Task 4 — seam only, this task owns every renderer); 06-search `SearchRepository.getTrends(limit)` → `List<TrendingTopic>` for the trending-topics interstitial; `atProtoClient.app.bsky.unspecced.getSuggestedUsersForDiscover(AppBskyUnspeccedGetSuggestedUsersForDiscoverParameters(limit))` → `AppBskyUnspeccedGetSuggestedUsersForDiscoverOutput(actors, recIdStr)`; `ProfileRepository.follow/unfollow`.
- Produces:
```kotlin
enum class ProgressGuideName { FOLLOW_10 }

data class ProgressGuideState(val guide: ProgressGuideName, val numFollows: Int) {
    val isComplete: Boolean get() = numFollows >= 10
}

@Singleton
class ProgressGuideStore @Inject constructor(
    @ApplicationContext context: Context,
    private val authRepository: AuthRepository,
) {
    /** Active guide for the current DID, or null. SharedPreferences "progress_guide", keyed by DID. */
    val state: StateFlow<ProgressGuideState?>
    fun start(did: String, guide: ProgressGuideName)
    fun captureFollow()          // increments numFollows for the active DID; ends the guide at 10
    fun end(did: String)         // user dismissal — permanent for that DID
    fun seedFollowCount(count: Int)  // from the self follows query; ends a stale guide at >= 10
}

interface DiscoverSuggestionsRepository {
    suspend fun suggestedFollows(limit: Int = 10): Result<List<SuggestedActor>>  // SuggestedActor from Task 7
}

/** Single entry point 02-feeds' list calls for an InterstitialSlot row. */
@Composable
fun FeedInterstitial(
    kind: InterstitialKind,
    feedIsDiscover: Boolean,
    onNavigate: (String) -> Unit,
)
```

**Depends on:** Task 8 (guide is started by the onboarding finish commit), Task 9 (shell routes), 02-feeds Task 4 (`InterstitialSlot` + `InterstitialKind`), 06-search Task 3 (`SearchRepository.getTrends`).
**Size:** L

- [ ] **Persistence divergence (documented):** the official app stores the active guide server-side in `#bskyAppStatePref.activeProgressGuide`. INFRA-1's `BskyPreferences` does not model `bskyAppStatePref` — it round-trips untouched through `passthrough` — and the decisions freeze `PreferencesRepository` to its listed mutators, so this task persists guide state **device-local per DID** in SharedPreferences. Consequence: a guide dismissed on Android does not follow the user to another device. If cross-device parity is wanted, the fix is to add `bskyAppState` to INFRA-1's model plus a `setActiveProgressGuide` mutator in 01-infra and swap this store's backing — do not add a second preferences writer here.
- [ ] `ProgressGuideStore`: `start` is idempotent (never restarts a guide the user ended); `captureFollow` increments and, at 10, marks complete and shows a one-shot completion snackbar, then ends the guide; `end` writes a permanent `ended:<did>` flag so the card never returns; `seedFollowCount` is called once per app start from the self `getFollows(limit = 10)` page — `count >= 10` ends a stale guide immediately (parity with `ProgressGuideList`'s `shouldEndGuide`).
- [ ] `ProgressGuideCard`: "Follow 10 people to get started", a row of 10 avatar slots filled from the user's most recent follows (Coil) with empty circles for the remainder, an "×" dismiss button calling `end(did)`, and a "Find people to follow" button opening `FindPeopleToFollowSheet` (a `ModalBottomSheet` over `DiscoverSuggestionsRepository.suggestedFollows()` with inline follow buttons).
- [ ] `FeedInterstitial` renders per kind: `PROGRESS_GUIDE` ⇒ `ProgressGuideCard` when a guide is active, else nothing; `COMPOSER_PROMPT` ⇒ the tappable "What's up?" row routing to `Routes.composer()`; `TRENDING_TOPICS` ⇒ a horizontal chip row from `SearchRepository.getTrends(limit = 5)` reusing 06-search's tap-routing (hashtag / topic / search); `SUGGESTED_FOLLOWS` ⇒ a horizontally scrolling actor-card row from `DiscoverSuggestionsRepository.suggestedFollows()`; `TRENDING_VIDEOS` and `AGE_ASSURANCE` ⇒ `Unit` for now with a `Timber.i` marker naming the owning area (video feeds are 02-feeds; age assurance is unowned).
- [ ] Failure and emptiness render **nothing** (zero-height), never an error row — a dead interstitial must not push posts down or occupy a slot. Each fetch is cached in the ViewModel for the feed session so refresh/pagination does not refetch or duplicate.
- [ ] Slice-index policy stays in 02-feeds (Discover: 0 guide/composer prompt, 5 topics, 15 suggested follows, 30 videos; Following: 0 composer prompt; profile feeds: 5 suggested follows). This task must not re-derive indices — it renders whatever kind arrives in the slot.
- [ ] Test:
```kotlin
@Test
fun `guide counts follows, completes at ten, and stays dismissed`() {
    store.start("did:a", ProgressGuideName.FOLLOW_10)
    repeat(9) { store.captureFollow() }
    assertEquals(9, store.state.value!!.numFollows)
    store.captureFollow()
    assertNull(store.state.value)                      // completed => cleared
    store.start("did:a", ProgressGuideName.FOLLOW_10)  // must not restart after completion
    assertNull(store.state.value)
}

@Test
fun `seedFollowCount ends a stale guide`() {
    store.start("did:b", ProgressGuideName.FOLLOW_10)
    store.seedFollowCount(12)
    assertNull(store.state.value)
}
```

### Task 19: NUX announcement framework

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/nux/Nux.kt` (ids + queue registry)
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/nux/NuxStore.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/nux/NuxHost.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/shell/nux/InviteFriendsAnnouncement.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/CatbirdScaffold.kt` (host `NuxHost()` once, above the nav suite)
- Test: `app/src/test/kotlin/blue/catbird/feature/shell/nux/NuxStoreTest.kt`

**Interfaces:**
- Consumes: `OnboardingStateStore.isActive` (Task 6), `ProfileRepository` self-profile (`createdAt` readiness gate), `AuthRepository.authState` (current DID), Task 17's `InviteFriendsSheet` for the invite announcement's handoff.
- Produces:
```kotlin
enum class Nux(val id: String) { INVITE_FRIENDS("invite-friends-announcement") }

data class NuxGateProps(
    val did: String,
    val profileCreatedAt: Instant?,
    val onboardingActive: Boolean,
)

@Singleton
class NuxStore @Inject constructor(@ApplicationContext context: Context) {
    /** Device-wide snooze shared by ALL announcements. */
    fun isSnoozed(now: Instant = Instant.now()): Boolean
    fun snooze(now: Instant = Instant.now())
    fun isCompleted(did: String, nux: Nux): Boolean
    fun complete(did: String, nux: Nux)
    fun reset(did: String, nux: Nux)     // debug builds only
    /** First eligible entry in [queue], or null. */
    fun nextNux(props: NuxGateProps, queue: List<NuxEntry>): Nux?
}

data class NuxEntry(val nux: Nux, val enabled: (NuxGateProps) -> Boolean)

object NuxQueue {
    const val SNOOZE_HOURS = 3L
    val ENTRIES: List<NuxEntry>          // ordered; first eligible wins
    fun isDaysOld(days: Long, createdAt: Instant?): Boolean
    fun isExistingUserAsOf(threshold: Instant, createdAt: Instant?): Boolean
}

@Composable fun NuxHost()
```

**Depends on:** Task 6 (onboarding-active gate), Task 9 (scaffold host), Task 17 (the first announcement in the queue).
**Size:** M

- [ ] `NuxStore` backing: SharedPreferences `"nux"` — `lastNuxDialog` (ISO instant, device-wide) plus `completed:<did>:<nuxId>` booleans. `isSnoozed` = `now - lastNuxDialog < 3h` (`SNOOZE_HOURS`; the official value is 3 hours in prod).
- [ ] **Persistence divergence (documented):** the official app syncs completion via `#bskyAppStatePref.nuxs`. As with Task 18, INFRA-1 does not model `bskyAppStatePref` (it round-trips through `passthrough`) and its mutator list is frozen, so completion is stored **device-local per DID**. Consequence: an announcement already seen on another device can appear once on Android. Upstream fix if needed: add `nuxs` to INFRA-1's model + a mutator in 01-infra, then swap this store's backing.
- [ ] `nextNux` selection order per entry, matching `nuxs/index.tsx`: skip when `isCompleted(did, nux)`, then evaluate `enabled(props)`; the **first** entry passing both wins and the walk stops — at most one dialog per app run.
- [ ] Readiness gate in `NuxHost` (fail closed, mirroring the official host): render nothing while `onboardingActive`, while there is no current DID or self profile, or while `profileCreatedAt` is null or equal to the AppView sentinel `0001-01-01T00:00:00Z`. Then, if `!isSnoozed()`, resolve `nextNux(...)`; showing it calls `complete(did, nux)` **and** `snooze()` in the same action, so a dismissal suppresses every other announcement for 3 hours.
- [ ] `InviteFriendsAnnouncement`: the first queue entry — `enabled = { !BuildConfig.IS_E2E }` (the official gate is "native-only, skipped in E2E"; Android is always native). Sparkle icon, headline + body copy introducing invite friends, "Try it" and "Not now". "Try it" dismisses the announcement and then opens Task 17's `InviteFriendsSheet` **from the host's own state** (never from inside the dismissed dialog) so the sheet survives the handoff.
- [ ] Debug affordance: in `BuildConfig.DEBUG`, a long-press on the drawer footer version row calls `reset(did, nux)` for every entry and clears the snooze, replacing the official `window.clearNuxDialog` hook.
- [ ] Test:
```kotlin
@Test
fun `one nux per run, never repeated, and snooze suppresses the rest`() {
    val props = NuxGateProps("did:a", profileCreatedAt = Instant.now().minusSeconds(86_400), onboardingActive = false)
    val queue = listOf(NuxEntry(Nux.INVITE_FRIENDS) { true })
    assertEquals(Nux.INVITE_FRIENDS, store.nextNux(props, queue))

    store.complete("did:a", Nux.INVITE_FRIENDS)
    store.snooze()
    assertNull(store.nextNux(props, queue))
    assertTrue(store.isSnoozed())
    assertFalse(store.isSnoozed(now = Instant.now().plus(4, ChronoUnit.HOURS)))
}

@Test
fun `gate rejects unready profiles`() {
    val queue = listOf(NuxEntry(Nux.INVITE_FRIENDS) { it.profileCreatedAt != null && !it.onboardingActive })
    assertNull(store.nextNux(NuxGateProps("did:a", null, false), queue))
    assertNull(store.nextNux(NuxGateProps("did:a", Instant.now(), true), queue))
}
```

---

### Documented deferral: geolocation dialog + geolocation service

**Deferred for parity v1. Do not implement without an explicit decision from Josh (OQ-6).**

The official app runs a geolocation service (`#/geolocation`) that resolves the user's country from an IP-geolocation config fetched at start, persists it device-local, and drives four behaviors:

1. **Regionally mandated moderation authorities** — a static country → labeler-DID table (`lib/../additional-moderation-authorities.ts`) merged into the app-labelers header set; these labelers are non-configurable and the user cannot lower their settings.
2. **Age-assurance flows** — region-specific age-verification requirements and the Discover age-assurance banner.
3. **Onboarding find-contacts steps** — gated on a geolocation allow-list (already deferred here as OQ-3).
4. **NUX gates** — `EnabledCheckProps.geolocation` lets an announcement target a region (§1.16; the Task 19 `NuxGateProps` deliberately has no geolocation field).

**Why deferred:** the behavior with real consequences is (1), and **01-infra already defers exactly that** — its Task on labeler definitions carries "Skip geolocation-mandated regional authorities in v1 (documented divergence; open question)" (`01-infra.md:461`). Building a geolocation service in 13-shell whose only real consumer is deferred in 01 would ship an unused permission-adjacent subsystem, and shipping it *partially* (region detected but authorities not applied) is worse than not having it: it implies a compliance guarantee the app does not honour.

**What this means concretely for this area:**
- No geolocation dialog, no location permission, no IP-geolocation config fetch is added by any task in this document.
- Task 19's NUX gates are region-blind: `NuxGateProps` has no geolocation field, and no announcement may be written to require one.
- Onboarding's find-contacts steps stay omitted (OQ-3), and the `AGE_ASSURANCE` interstitial kind (Task 18) renders nothing.
- **Un-deferral is sequenced behind 01-infra**, not this doc: when 01 adopts regional authorities, the geolocation source it introduces becomes the single provider, and 13-shell consumes it (NUX gates, age-assurance banner) rather than defining its own. Two independent geolocation sources must never exist.

---

### Task dependency order

```
Task 1 ──► Task 2 ──► Task 3
   │          └─────► Task 4 ──► Task 5 ──► Task 6 ──► Task 7 ──► Task 8 (needs INFRA-1) ──► Task 18
   │                                          └────────► Task 13 ◄─┬── Task 12A
Task 12 (independent)      Task 12A (independent)                  │
Task 9 (INFRA-3 for long-press; area-07 flows stubbed) ──► Task 10 │
Task 3 ──► Task 11 ──► Task 16 ◄── Task 14 (matchWebUrl)           │
Task 9 ──► Task 14 ──► Task 15                Task 5 ──────────────┘
Task 9 ──► Task 17 ──► Task 19 (also needs Task 6)
Task 9 + Task 8 + 02-feeds Task 4 + 06-search Task 3 ──► Task 18
```
Parallel lanes: (A) 1→2→3→4→5→6→7→8 auth/signup/onboarding, then 13 (which also needs 12A); (B) 9→10 shell; (C) 12 offline and 12A service config, both independent and startable immediately; (D) 11→16 links, 14→15 platform (after 3 and 9); (E) growth surfaces 17→19 (after 9; 19 also needs 6) and 18 (after 8, 9, and the 02-feeds/06-search seams).

Cross-area consumers to notify when 12A lands: **05-profiles** (Live Now badge/state/link-out) and **06-search** (trending gate) both block on `ServiceConfigRepository` — it is deliberately first in lane C so neither waits on the rest of this area.

**Total size estimate:** 20 tasks — **7 L** (4, 5, 7, 9, 14, 17, 18) + **11 M** (1, 2, 3, 6, 8, 10, 11, 13, 15, 16, 19) + **2 S** (12, 12A) ≈ **XL overall** (~8-10 focused engineering weeks single-threaded; lanes A/B/C/D/E parallelize to ~4-5).

### Risks

1. **OQ-1 (session adoption) is the critical path for signup**: `createAccount` returns legacy JWTs the Android client deliberately refuses to persist; the `GatewayHandoffAdopter` workaround adds a browser round-trip right after account creation (poor UX). Nest-side signup support would remove it. Tasks 1-4 are unaffected; only Task 5's adopter binding changes.
2. **Play Integrity / hCaptcha gate**: the `/gate/signup` page may hard-require an integrity token for third-party clients; needs a live test against bsky.social early in Task 5 (OQ-2).
3. **NavigationSuiteScaffold long-press limitation** (Task 9): may force a hand-rolled bottom bar on compact width; adaptive rail path keeps the stock component.
4. **Persistent bottom bar** changes every detail screen's insets — regressions likely in screens assuming full-height (verify FeedScreen/Thread scroll + FAB placement after Task 9).
5. **unspecced endpoints** (`getSuggestedOnboardingUsers`, `getOnboardingSuggestedStarterPacks`, `getSuggestedUsersForDiscover`, `getConfig`) can change shape without notice; onboarding steps and interstitials must degrade to skip/render-nothing on parse failure (already specced in Tasks 7, 12A and 18).
6. **Manifest pathPattern breadth** (Task 14) risks over-claiming bsky.app URLs the app can't render; every router fallback must land somewhere sensible (parent screen), never a dead screen.
7. **LinkWarning false positives** (Task 16): the heuristic warns whenever an external link's label is not exactly its host, so ordinary prose labels ("read the paper") produce a dialog. That is official behavior and must not be "improved" locally — a laxer rule silently reopens the spoofing hole the dialog exists to close. The real risk is the *TLD list* going stale (`res/raw/tlds.txt`), which turns `isPossiblyAUrl` false-negative; note the refresh in the release checklist.
8. **Camera dependency weight and device variance** (Task 17): CameraX + bundled ML Kit adds ~3 MB and pulls in a hardware surface the app has never used. Emulators without a virtual camera, and devices where `bindToLifecycle` fails, must land on the rationale/error screen rather than crashing — test on at least one physical device before merge.
9. **Device-local NUX / ProgressGuide state** (Tasks 18, 19): both diverge from the official server-synced `#bskyAppStatePref`, so announcements and the follow-10 guide can reappear on a second device. Accepted for v1 and documented in each task; the un-divergence is an INFRA-1 change, not a local patch.

### Open questions for Josh

- **OQ-1 — Native signup vs nest gateway:** Official parity requires `com.atproto.server.createAccount` (+ captcha) executed client-side, which yields legacy access/refresh JWTs. Catbird Android's session model is gateway-only and actively clears legacy token sessions. Options: (a) add a nest endpoint that adopts a freshly created account's JWTs into a gateway session (recommended; plan assumes the `SignupSessionAdopter` seam), (b) let Android hold a legacy JWT session for newly created accounts until first OAuth login, (c) interim `GatewayHandoffAdopter` (signup then immediate OAuth round-trip — works today, worse UX). Decision needed before Task 5 lands.
- **OQ-2 — Play Integrity:** official Android signup sends a Play Integrity token (GCP project pinned in their env) to the signup gate. Do we register a GCP project + Play Console for Catbird, or ship signup with hCaptcha-only and accept possible friction/blocks from bsky.social's gate?
- **OQ-3 — Find-contacts onboarding steps:** geo-gated, contacts-permission, feature-flagged in official. Proposed: out of scope for parity v1 (plan omits them). Confirm.
- **OQ-4 — Tab layout:** adopting official's 5-tab shell means Home/Search/Chats/Notifications/Profile, with Catbird's unified (MLS + Bluesky) Chats standing in for official Messages. Confirm this replaces the current 4-tab layout.
- **OQ-5 — Offline banner:** official shows no global offline banner (silent query pausing + inline retries). Plan adds a subtle auto-hiding banner as an Android affordance — keep or drop for strict parity?
- **OQ-6 — Geolocation (deferral confirmation):** this document defers the geolocation dialog and service outright (see "Documented deferral: geolocation dialog + geolocation service"), aligned with 01-infra's own deferral of regionally mandated moderation authorities (`01-infra.md:461`). Confirm that v1 ships with no region detection at all, and that un-deferral is sequenced behind 01-infra adopting regional authorities — so exactly one geolocation source ever exists.
- **OQ-7 — ProgressGuide / NUX state sync:** Tasks 18 and 19 persist guide and announcement state device-local because INFRA-1's `BskyPreferences` does not model `#bskyAppStatePref` (it round-trips as `passthrough`) and its mutator list is frozen. Accept the divergence (an announcement seen on iOS can appear once on Android), or fund an INFRA-1 change adding `bskyAppState` + `setActiveProgressGuide` / NUX mutators so both clients share one source of truth?
