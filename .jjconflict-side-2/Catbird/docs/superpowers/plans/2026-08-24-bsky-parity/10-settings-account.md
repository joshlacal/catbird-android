# Settings & Account Management — Bluesky Parity Spec + Implementation Plan

Area: Settings & account management
Parity target: official Bluesky app (`social-app/src/screens/Settings/*`, `src/components/dialogs/EmailDialog/*`, `src/components/dialogs/BirthDateSettings.tsx`)
Android target: `android/Catbird/app/src/main/kotlin/blue/catbird/feature/settings/*`, `data/settings/`, new `data/account/`

---

## Part 1 — Feature Spec

### S1. Settings hub screen

Source: `social-app/src/screens/Settings/Settings.tsx`

Behavior:
- Header "Settings" with back button. Top: profile preview — 80dp avatar (moderation-aware, labeler variant, live badge), display name (moderation-sanitized), badges, `@handle`.
- If more than one signed-in account: a "Switch account" row. Catbird routes this to the shared `AccountSwitcherSheet(onDismiss)` from INFRA-3 (01-infra Task 11) rather than an inline expander — same content (avatar + handle rows, checkmark on current, per-row switch spinner, overflow "Remove account" confirm, "Add another account"), one implementation app-wide. The hub row itself shows an avatar stack (up to 5) of the other accounts as its trailing content. With a single account the row is replaced by a direct "Add another account" row.
- Section links: Account, Privacy and security, Moderation and content filters, Notifications, Content and media, Appearance, Accessibility, Languages, App icon, Automation label, (Beta features, Find-contacts — feature-flag gated), Help (external browser), About.
- Bottom: destructive "Sign out" → confirm prompt "You will be signed out of all your accounts." → logs out every account.
- Dev options section only in internal builds (system log, storybook, clear storage, etc.) — out of scope for parity.

Acceptance criteria:
- Profile preview reflects current account and updates after avatar/display-name edits.
- Switch flow: tapping another account swaps the active session without restart; in-flight switch shows progress and blocks re-entry. Session switching goes through `AccountManager` + `AuthRepository.switchAccount(did)` (INFRA-3) exclusively — this area defines no session APIs of its own.
- Removing an account only removes it from quick access (`AccountManager.removeAccount(did)`), never deletes server state.
- Sign out signs out all accounts and lands on logged-out UI.

Lexicon: `app.bsky.actor.getProfile` / `getProfiles` (for rows), session management is client-side.

### S2. Account — email display, verify, update

Source: `social-app/src/screens/Settings/AccountSettings.tsx`, `src/components/dialogs/EmailDialog/{screens/Verify.tsx,screens/Update.tsx,data/*.ts}`

Behavior:
- Row "Email" shows current email (truncating; "(no email)" fallback) and a blue shield icon when `emailConfirmed`.
- If email not confirmed: a highlighted "Verify your email" row opens the verify dialog. Verify flow: `com.atproto.server.requestEmailConfirmation` (sends code to email) → user enters token → `com.atproto.server.confirmEmail {email, token}` → refresh session state (shield appears). Invalid/expired token surfaces error inline; a resend affordance re-requests the code.
- "Update email" opens update dialog: calls `com.atproto.server.requestEmailUpdate` → `{tokenRequired}`. If `tokenRequired` (current email is confirmed), user must enter the token e-mailed to the *old* address; then `com.atproto.server.updateEmail {email, token?}` with the new address; then session refresh (`getSession` re-fetch). New email starts unverified → verify flow becomes available again.

Acceptance criteria:
- Email/emailConfirmed/emailAuthFactor come from `com.atproto.server.getSession` and re-fetch after every mutation.
- Verify banner disappears after a successful confirm without app restart.
- Update with `tokenRequired=true` and a missing/invalid token shows an actionable error and does not change the email.

Endpoints: `com.atproto.server.getSession`, `requestEmailConfirmation`, `confirmEmail`, `requestEmailUpdate`, `updateEmail`.

### S3. Account — change password

Source: `social-app/src/screens/Settings/components/ChangePasswordDialog.tsx`

Behavior (3 stages):
1. RequestCode: explains a code will be sent; validates account email exists/looks valid; `com.atproto.server.requestPasswordReset {email}`; "Already have a code?" skips sending.
2. ChangePassword: inputs for code (`XXXXX-XXXXX`; normalized on blur — trims and uppercases, inserts hyphen) and new password (min 8 chars). `com.atproto.server.resetPassword {token, password}`. `InvalidToken` error → "This confirmation code is not valid."; network errors get a dedicated message. Back returns to stage 1 and clears the code.
3. Done: success copy, close.

Acceptance criteria: invalid code format and short password are rejected client-side before the call; server `InvalidToken` mapped to friendly text; success stage reachable end-to-end.

Endpoints: `com.atproto.server.requestPasswordReset`, `resetPassword`.

### S4. Account — change handle (provided domain + own domain)

Source: `social-app/src/screens/Settings/components/ChangeHandleDialog.tsx`

Behavior — provided-handle page:
- Loads `com.atproto.server.describeServer` for `availableUserDomains`; loading spinner, error screen with retry.
- Input for the subdomain part with the host shown as suffix; live validation (allowed chars, no leading/trailing hyphen, total length ≤ 253 per `validateServiceHandle`); "Your full handle will be @{sub}{host}" preview.
- If the account is verified (default role), warn that changing the handle loses verification.
- Save → `com.atproto.identity.updateHandle {handle}` → refresh session + invalidate profile → success message → close.
- Error mapping: "Handle already taken", "Reserved handle", "Handle too long", "Input/handle must be a valid handle" → invalid, "Rate Limit Exceeded" → wait-a-minute copy; anything else → generic.

Behavior — own-domain page:
- Domain input; two tab modes: "DNS Panel" (show TXT record: host `_atproto`, type `TXT`, value `did=<did>`, resulting record `_atproto.{domain}`; copy buttons) and "No DNS Panel" (upload file at `https://{domain}/.well-known/atproto-did` containing the bare DID; copy button).
- "Verify DNS Record"/"Verify Text File" resolves the domain to a DID (`com.atproto.identity.resolveHandle`) and requires it to equal the current account DID (explicit DID-mismatch error otherwise). After verification succeeds the button becomes "Update to {domain}" → `updateHandle`.
- If current handle ends in `.bsky.social`, informational note that it stays reserved.
- Typing in the domain field resets verification state.

Acceptance criteria: cannot submit an invalid provided handle; own-domain update is impossible before a successful DID match; every listed server error string maps to its friendly message; session handle refreshes app-wide after the change.

Endpoints: `com.atproto.server.describeServer`, `com.atproto.identity.resolveHandle`, `com.atproto.identity.updateHandle`.

### S5. Account — birthdate

Source: `AccountSettings.tsx` (row + `BadgeButton` "Edit"), `src/components/dialogs/BirthDateSettings.tsx`

Behavior: "Birthday" row with Edit → date-picker dialog seeded with `BskyPreferences.birthDate` (default: 18 years ago); Save enabled only when changed; saves to server preferences (`personalDetailsPref.birthDate` inside `app.bsky.actor.putPreferences`) via INFRA-1 `PreferencesRepository.setBirthDate(date)`; loading/error states from the preferences StateFlow. Birthdate drives adult-content gating in the moderation prefs.

Endpoints: `app.bsky.actor.getPreferences` / `putPreferences` (via INFRA-1).

### S6. Account — export my data (repo CAR + chat)

Source: `social-app/src/screens/Settings/components/ExportCarDialog.tsx`

Behavior: dialog with two downloads —
1. "Download profile data": `com.atproto.sync.getRepo {did}` returns raw CAR bytes (`application/vnd.ipld.car`); saved as `repo.car`; success/error toasts; button disabled while a download runs.
2. "Download chat data": `chat.bsky.actor.exportAccountData` returns JSONL of sent DMs, saved as `chat.jsonl`. (Catbird note: this covers Bluesky DMs only. Catbird's primary chat is MLS; MLS history export is out of scope here and must not be conflated.)
- Beta framing + blog link.

Acceptance criteria: CAR file lands in user-visible storage (Android: Downloads via MediaStore) and matches the byte stream from the PDS; failures surface a toast, never a silent no-op.

### S7. Account — deactivate

Source: `components/DeactivateAccountDialog.tsx`

Behavior: confirm prompt explaining posts/profile become invisible, reactivation by logging in, no time limit, and "change handle/email first" advice. Confirm → `com.atproto.server.deactivateAccount {}` → close + log out current account. Error mapping: `Bad token scope` → "You're signed in with an App Password… sign in with your main password"; otherwise generic retry copy. Pending spinner on the confirm button.

### S8. Account — delete

Source: `components/DeleteAccountDialog.tsx`

Behavior — 3 steps:
1. SEND_CODE: title includes current handle; explains a code goes to the account email (shown); primary action sends `com.atproto.server.requestAccountDelete`; alternate action offers "Deactivate instead" (closes and opens the deactivate dialog).
2. VERIFY_CODE: inputs for the emailed code and the account password (min 8 chars); resend affordance.
3. CONFIRM_DELETION: final confirmation; on confirm the official app first calls `chat.bsky.actor.deleteAccount` (DM service), then `com.atproto.server.deleteAccount {did, password, token}` (token whitespace-stripped); success → toast, navigate home, remove the account locally. Any error returns to VERIFY_CODE with code/password cleared and error shown.

Catbird note: before deletion Catbird must also tear down local MLS state for the DID (`clearMLSData`) — deletion must never leave orphaned encrypted DBs.

### S9. Privacy & security screen

Source: `PrivacyAndSecuritySettings.tsx`, `components/{Email2FAToggle,DisableEmail2FADialog,PwiOptOut,AlgoVisibilityOptOut}.tsx`, `ActivityPrivacySettings.tsx`, `data/useManageEmail2FA.ts`

Behavior:
- Email 2FA row: shield icon (highlighted when `emailAuthFactor` on), toggle. Enable requires a *verified* email (otherwise routes into verify flow); enable = `com.atproto.server.updateEmail {email, emailAuthFactor: true}` + session refresh. Disable requires an emailed token: `requestEmailUpdate` sends it, user enters it, then `updateEmail {email, emailAuthFactor: false, token}`.
- App passwords link with a count badge → S10.
- "Allow others to be notified of your posts" row with current value subtitle ("Anyone who follows me" / "Only followers who I follow" / "No one"; skeleton while loading, error text on failure) → dedicated screen with a 3-way radio writing the `app.bsky.notification.declaration` record (`allowSubscriptions: followers|mutuals|none`) via `com.atproto.repo.putRecord` (rkey `self`), read via `getRecord` (absent record defaults to `followers`).
- Logged-out visibility (PwiOptOut): toggle adds/removes the `!no-unauthenticated` self-label on the profile record (read-modify-write `app.bsky.actor.profile` via `putRecord`, deleting the `labels` attr when empty); disabled while the profile is loading or mutation pending; explanatory copy that other apps may not honor it.
- Informational admonition: settings are requests, content is public; link to docs.
- (Search/algo visibility opt-out is feature-flag-gated upstream; skip until the flag ships.)

### S10. App passwords

Source: `AppPasswords.tsx`, `components/AddAppPasswordDialog.tsx`

Behavior:
- List via `com.atproto.server.listAppPasswords`: cards with name + created date/time; `privileged` passwords show a warning "Allows access to direct messages". Loading spinner; error screen; empty state "No app passwords yet".
- Add dialog: name input pre-seeded with a random two-word suggestion; validation — ≥ 4 chars, unique among existing names, charset `[a-zA-Z0-9-_ ]`; "privileged" (DM access) toggle; `com.atproto.server.createAppPassword {name, privileged}`; result screen shows the generated password exactly once with a copy button and a "you won't see this again" warning.
- Delete: per-card trash button → confirm prompt naming the password → `com.atproto.server.revokeAppPassword {name}` → toast, animated list removal.

### S11. Appearance

Source: `AppearanceSettings.tsx`

Behavior: segmented groups —
- Color mode: System / Light / Dark.
- Dark theme (hidden when color mode is Light): Dim / Dark — "dim" is a softened dark palette, "dark" is true black-ish.
- Font: System / Theme (recommendation copy).
- Font size: Smaller / Default / Larger.
All device-local, applied instantly.

Catbird addition (in brief): accent-color picker sourced from the Pkl brand tokens (`blue.catbird.brand.Brand`) — official app has no equivalent; treat as a Catbird-native extension, dynamic-color (Material You) as one of the options.

### S12. Accessibility

Source: `AccessibilitySettings.tsx`

Behavior: toggles — "Require alt text before posting" (composer blocks posting media without alt text), "Display larger alt text badges", "Disable haptic feedback" (native only). All device-local.

**Ownership note:** this area owns the `SettingsRepository` keys `requireAltText`, `largeAltBadgeEnabled` (default `false`), `hapticsDisabled` **and** the single toggle row for each. The media area (11-media) *consumes* `largeAltBadgeEnabled` (and `autoplayDisabled` from S14) by those exact key names / observer Flows and creates no settings rows of its own; the composer (03-composer) consumes `requireAltText` for its posting gate.

### S13. Languages

Source: `LanguageSettings.tsx`

Behavior:
- App language: single-select from the supported app-locale list; changes the UI locale immediately.
- Primary language: single-select from full deduped ISO-639-1 list (sorted by localized name); used as translation target.
- Content languages: multi-select checkbox panel of recently-used + selected languages with an "Add more languages…" dialog over the full list; empty selection = "All languages will be shown in your feeds" info admonition. Feeds filter on these.
All device-local in the official app (content languages also feed into feed queries).

**Ownership note:** the device-local language keys `appLanguage`, `primaryLanguage`, `contentLanguages` live in `SettingsRepository` and are owned here (storage **and** UI). The composer's own device-local language keys — `postLanguage` and `postLanguageHistory` — are owned by 03-composer, which adds them to the same `SettingsRepository`; this area neither defines nor renders them. Nothing language-related belongs in INFRA-1 `BskyPreferences` beyond what the `app.bsky.actor.defs` lexicon actually syncs.

### S14. Content & media

Source: `ContentAndMediaSettings.tsx`

Behavior: links to Manage saved feeds (the editor screen itself is owned by 02-feeds), Thread preferences, Following feed preferences, External media, Your interests; then toggles — "Use in-app browser to open links" (native only), "Autoplay videos and GIFs" (default on; stored inverted as `autoplayDisabled`, default `false`), and, when the service config enables trending: "Enable trending topics" and "Enable trending videos in your Discover feed".

**Ownership note:** `autoplayDisabled` is a `SettingsRepository` key owned here, together with its single toggle row. 11-media consumes `autoplayDisabled` (and `largeAltBadgeEnabled` from S12) by those exact names and adds no settings rows.

### S15. Following feed preferences

Source: `FollowingFeedPreferences.tsx`

Behavior: admonition "These settings only apply to the Following feed"; toggles Show replies / Show reposts / Show quote posts (stored inverted as `hideReplies`/`hideReposts`/`hideQuotePosts`), plus experimental "Show samples of your saved feeds in your Following feed" (`lab_mergeFeedEnabled`). Server-synced `feedViewPrefs` with optimistic UI (in-flight mutation value wins over query data).

Endpoints: `app.bsky.actor.getPreferences` / `putPreferences` (INFRA-1).

### S16. Thread preferences

Source: `ThreadPreferences.tsx`

Behavior: radio "Sort replies" and a "Tree view" toggle, both writing the server-synced `threadViewPrefs` through INFRA-1.

Value set is INFRA-1 canon (01-infra `ThreadViewPrefs.sort`): `hotness | oldest | newest | most-likes | random`, default `hotness`, with `treeViewEnabled` (from `lab_treeViewEnabled`) defaulting to `false`. The official app's three visible rows map as Top replies first → `hotness`, Oldest replies first → `oldest`, Newest replies first → `newest`; `most-likes` and `random` are valid stored values that must round-trip untouched, so when the stored sort is one of those the radio renders an extra selected row for it ("Most liked replies first" / "Random ('Poster's roulette')") instead of silently rewriting the pref.

Legacy device-local thread-sort migration (`ThreadSort.MOST_LIKED` → `"most-likes"`, `OLDEST` → `"oldest"`, `NEWEST` → `"newest"`) is owned **solely** by 01-infra Task 2's one-shot SharedPreferences migration. This area performs no thread-pref migration of its own and never writes the legacy keys.

### S17. External media (per-source embed consent)

Source: `ExternalMediaPreferences.tsx`, `src/lib/strings/embed-player.ts`

Behavior: info admonition ("No information is sent or requested until you press play"); a checkbox per embed source (YouTube, Vimeo, Twitch, GIPHY, Tenor, Spotify, Apple Music, SoundCloud, Flickr, …, minus exempt sources) toggling `show`/`hide`. Feed/thread embed rendering must consult this map: a hidden source renders a consent placeholder instead of the player, with "show once"/"always show" choices at the embed site.

### S18. About

Source: `AboutSettings.tsx` (+ `src/lib/constants.ts` `webLinks`, `src/routes.ts` `CopyrightPolicy: '/support/copyright'`) — policy links, version + build (tap-to-copy), status page, system log entry in dev builds. Android already has an AboutScreen; link/version parity plus the two missing policy links are needed.

Behavior:
- Link rows (external, opened per the S14 in-app-browser preference): **Terms of Service** (`https://bsky.social/about/support/tos`), **Privacy Policy** (`https://bsky.social/about/support/privacy-policy`), **Community Guidelines** (`https://bsky.social/about/support/community-guidelines`), **Copyright Policy** (`https://bsky.social/support/copyright`), **Status Page**.
- Version row: `versionName (versionCode)` from `BuildConfig`, tap copies a diagnostic string (version, build, Android release + SDK int, device model) to the clipboard with a confirmation toast.

### S19. Automation label (self-applied `bot` label)

Source: `social-app/src/screens/Settings/AutomationLabelSettings.tsx`

Behavior:
- Screen "Automation Label" at route `settings/automation-label`. Header card previews the current account: avatar, display name (with verification check when verified) and a bot badge shown unconditionally, then `@handle`.
- Body: heading "Add automation label to account", explanatory copy ("This label lets the world know that this account is automated. If turned on, this label appears next to the account's name on their profile and posts. It can be turned on or off at any time."), then a single toggle "Show automation label" with a robot icon.
- Current value = the profile carries a self-label `bot` (`profile.labels.any { it.`val` == "bot" && it.src == profile.did }`).
- Toggling performs a read-modify-write of the account's own `app.bsky.actor.profile` record: ensure a `com.atproto.label.defs#selfLabels` value, add or remove `{ val: "bot" }`, and drop the `labels` field entirely when the values list empties. The toggle is disabled while the profile is loading or the mutation is in flight, and the write is committed optimistically then reconciled against the re-read record (upstream's `checkCommitted`).
- After a successful write, cached feed/thread/profile data for the account must be invalidated so the badge appears/disappears without a restart.

Acceptance criteria: toggling on twice in a row never produces duplicate `bot` entries; toggling off removes `labels` when it was the only self-label; a failed write rolls the switch back and surfaces a snackbar.

Endpoints: `com.atproto.repo.getRecord` / `putRecord` on `app.bsky.actor.profile` (rkey `self`), `app.bsky.actor.getProfile` for the preview.

### S20. App icon

Source: `social-app/src/screens/Settings/AppIconSettings/{index.tsx,useAppIconSets.ts,useCurrentAppIcon.ts,types.ts}`

Behavior:
- Screen "App Icon" at route `settings/app-icon`, a grid/list of selectable icon variants with a preview image, the variant name, and a selection indicator on the active one. Upstream groups them ("Default icons", plus an internal-only extra set); Catbird ships one group of brand variants.
- On Android, upstream warns before switching ("Change app icon to \"{name}\"" / "The app will be restarted") and applies the change only after confirmation, because the platform mechanism kills the task.
- Android mechanism (Catbird): one `<activity-alias>` per icon variant in the manifest, each `targetActivity=".MainActivity"` with the launcher intent filter and its own `android:icon`/`android:roundIcon`; exactly one alias is enabled at a time via `PackageManager.setComponentEnabledSetting`. The default alias is `android:enabled="true"`, all others `false`; `MainActivity` itself carries **no** launcher intent filter so the launcher never shows two entries.
- The selected variant id is persisted device-locally so the screen renders the right selection even before the launcher refreshes.

Acceptance criteria: selecting a variant leaves exactly one enabled launcher alias; the confirm dialog precedes the swap; cancelling changes nothing; relaunching the app after a swap still lands on `MainActivity`.

### S21. Beta features

Source: `social-app/src/screens/Settings/BetaFeaturesSettings.tsx`

Behavior:
- Hub row and screen exist only when the beta-features flag is on for the build (upstream gates the row the same way).
- Screen "Beta features" at route `settings/beta-features`: a master toggle "Enable beta features" with the sub-copy "Get early access to experimental features we're testing.", an info admonition "Beta features may be unstable. Some changes may require restarting the app.", a "Share feedback" button (enabled only when the master toggle is on and at least one beta feature is listed), and a list of the currently targeted beta features (name + description). Empty state: a beaker icon with "No beta features at the moment." / "Check back later!".
- Upstream persists the master toggle in the server-side `bskyAppState` preference. Catbird has no interpreted `bskyAppState` field in INFRA-1 `BskyPreferences` (it is passthrough), so the master toggle is device-local in `SettingsRepository` and the feature list comes from the local flag registry — no new preference lexicon field is introduced.

Acceptance criteria: with the gate off, neither the row nor the route is reachable; toggling the master switch flips every gated flag's availability in-session; the feedback button stays disabled while the master toggle is off.

### Catbird-preserved (plan around, never remove)
- `DeviceManagementScreen` (MLS device/key management) stays a hub entry.
- Auth is nest-gateway OAuth (`data/auth/AuthRepository`); there is no in-app password login. All `com.atproto.server.*` account ops must run through the gateway-authenticated `ATProtoClient`. Any endpoint the gateway cannot proxy is an open question (listed at the end), and the affected row must degrade gracefully (hidden or error-with-explanation, never a crash).

---

## Part 2 — Gap Table

| Spec | Feature | Android status | Android reference |
|---|---|---|---|
| S1 | Hub: section links | partial (Appearance, Content, Moderation, Notifications, Account, Devices, About; no Privacy/Accessibility/Languages, no profile preview) | `feature/settings/SettingsHomeScreen.kt` |
| S1 | Hub: profile preview | absent | — |
| S1 | Hub: account switcher / add account / remove | absent (single-session storage) | INFRA-3 `AccountManager` + `AccountSwitcherSheet` (01-infra Tasks 9/11) |
| S1 | Sign out (all) | partial (single-account sign out) | `feature/settings/AccountSettingsScreen.kt` |
| S2 | Email display + verified badge | absent (screen shows handle/DID/host only) | `feature/settings/AccountSettingsViewModel.kt` |
| S2 | Verify email flow | absent | — |
| S2 | Update email flow | absent | — |
| S3 | Change password | absent | — |
| S4 | Change handle (provided + own domain) | absent | — |
| S5 | Birthdate | absent | — (INFRA-1) |
| S6 | Export repo CAR / chat JSONL | absent | — |
| S7 | Deactivate account | absent | — |
| S8 | Delete account | absent | — |
| S9 | Email 2FA toggle | absent | — |
| S9 | Activity privacy (notification declaration) | absent | — |
| S9 | Logged-out visibility (`!no-unauthenticated`) | absent | `data/repository/ProfileRepository.kt` (raw `performRequest` — migrate when touched) |
| S10 | App passwords | absent | — |
| S11 | Color mode | present | `feature/settings/AppearanceSettingsScreen.kt`, `data/settings/SettingsRepository.kt` |
| S11 | Dim/Dark dark-theme variant | absent | `theme/CatbirdTheme.kt` |
| S11 | Font family toggle | absent | `theme/Type.kt` |
| S11 | Font scale | present (4-step `TextSize`) | `data/settings/SettingsRepository.kt` |
| S11+ | Accent color from brand tokens (Catbird extension) | absent (tokens exist, unused for accents) | `brand/Brand.kt`, `theme/Color.kt` |
| S12 | Require alt text / large alt badge / haptics | absent | — |
| S13 | App / primary / content languages | absent | — |
| S14 | In-app browser toggle | absent (Custom Tabs used unconditionally) | `util/` link handling |
| S14 | Autoplay toggle | absent | — |
| S14 | Trending toggles | absent | — |
| S15 | Following-feed prefs UI | partial (local-only hide replies/reposts/quotes flows exist, no screen, not server-synced) | `data/settings/SettingsRepository.kt:216-218` |
| S16 | Thread prefs UI | partial (local `ThreadSort` enum only, wrong value set — `MOST_LIKED` vs `most-likes`, no `hotness`/`random`); legacy→server migration owned by 01-infra Task 2 | `data/settings/SettingsRepository.kt:40` |
| S17 | External-embed consent | absent | — |
| S18 | About: TOS/privacy/version | present | `feature/settings/AboutScreen.kt` |
| S18 | About: community guidelines + copyright links | absent | `feature/settings/AboutScreen.kt` |
| S19 | Automation label (`bot` self-label) | absent | `data/repository/ProfileRepository.kt` (self-label write added in Task 8) |
| S20 | App icon variants | absent (single launcher icon, no aliases) | `app/src/main/AndroidManifest.xml` |
| S21 | Beta features screen | absent (no flag registry surface) | — |
| — | MLS device management (preserve) | present | `feature/settings/DeviceManagementScreen.kt` |

Raw-client note: `ProfileRepository.kt`, `ModerationRepository.kt`, `ListRepository.kt`, `SearchRepository.kt`, `services/interactions/AtprotoRecordClient.kt` still use raw `performRequest`/JsonElement. This plan touches `ProfileRepository` (S9 PwiOptOut) — Task 8 folds its profile-record read/write onto the typed `com.atproto.repo.getRecord/putRecord` extensions.

---

## Part 3 — Implementation Plan

**Goal:** Bring Catbird Android settings & account management to functional parity with the official Bluesky app: full account lifecycle (email verify/update, password, handle, birthdate, export, deactivate/delete), privacy & security (2FA, app passwords, activity privacy, logged-out visibility, automation label), and the complete device-preference surface (appearance incl. dim/accent, app icon, accessibility, languages, content & media, external embeds, following-feed and thread prefs, beta features), while preserving MLS device management and the nest-gateway auth model.

**Architecture:** A new `AccountRepository` wraps every `com.atproto.server.*` / `identity.*` / `sync.*` account operation with the typed petrel-kotlin extensions and exposes a `Flow<AccountInfo>` fed by `getSession`. Device-local prefs stay in the existing `SettingsRepository` (SharedPreferences, reactive Flows), extended with the missing keys — this area owns the `requireAltText`, `largeAltBadgeEnabled`, `hapticsDisabled`, `autoplayDisabled`, `useInAppBrowser`, `appLanguage`, `primaryLanguage`, `contentLanguages`, `selectedAppIcon` and `betaFeaturesEnabled` keys and their single toggle rows. Server-synced prefs (birthdate, feedView, threadView) go through INFRA-1 `PreferencesRepository` and its exact signatures — `preferences: StateFlow<BskyPreferences>` read via `.map { … }`, plus `setBirthDate`, `setFeedViewPrefs(transform)` and `setThreadViewPrefs(sort, treeViewEnabled)`; no per-field accessors are invented here and no preference migration is performed here (01-infra Task 2 owns it). Multi-account session state is consumed, never defined: `AccountManager` + `AuthRepository.switchAccount(did)` + the shared `AccountSwitcherSheet(onDismiss)` from INFRA-3. Screens follow the existing pattern: Hilt `@HiltViewModel` exposing `StateFlow<UiState>` into mostly-stateless Compose M3 screens registered in `CatbirdNavHost`.

**Tech Stack:** Kotlin 2.2, Jetpack Compose M3 + material3-adaptive, Hilt, Room (untouched here), petrel-kotlin typed client, Timber, WorkManager (untouched), AndroidX per-app locales.

**Spec:** Part 1 of this document.

**Global Constraints:** Kotlin 2.x, 4-space indent, `kotlin.code.style=official`; Compose M3 + adaptive; Hilt DI; Room; petrel-kotlin typed generated client (no new raw `performRequest`); Timber logging; minSdk 26; Conventional Commits via jj; never hand-edit `blue.catbird.petrel.generated.*` or `mlsffi`.

Repo root for paths below: `android/Catbird/`.

---

### Task 1: AccountRepository (typed account/server operations)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/account/AccountRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/account/AccountModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/` (existing module providing repositories — add `@Provides @Singleton accountRepository`)
- Test: `app/src/test/kotlin/blue/catbird/data/account/AccountRepositoryTest.kt`

**Interfaces:**
- Consumes: `blue.catbird.petrel.client.ATProtoClient` (gateway-authenticated singleton), generated extensions `atProtoClient.com.atproto.server.*`, `...identity.*`, `...sync.getRepo`.
- Produces:
```kotlin
data class AccountInfo(
    val did: String,
    val handle: String,
    val email: String?,
    val emailConfirmed: Boolean,
    val emailAuthFactor: Boolean,
)

sealed class AccountResult<out T> {
    data class Success<T>(val value: T) : AccountResult<T>()
    data class Failure(val error: AccountError) : AccountResult<Nothing>()
}

enum class AccountError {
    HANDLE_TAKEN, HANDLE_RESERVED, HANDLE_TOO_LONG, HANDLE_INVALID,
    RATE_LIMITED, INVALID_TOKEN, BAD_TOKEN_SCOPE, NETWORK, UNKNOWN,
}

class AccountRepository(private val client: ATProtoClient) {
    val accountInfo: StateFlow<AccountInfo?>
    suspend fun refreshSessionInfo(): AccountResult<AccountInfo>
    suspend fun requestEmailConfirmation(): AccountResult<Unit>
    suspend fun confirmEmail(email: String, token: String): AccountResult<Unit>
    suspend fun requestEmailUpdate(): AccountResult<Boolean> // tokenRequired
    suspend fun updateEmail(email: String, token: String?, emailAuthFactor: Boolean? = null): AccountResult<Unit>
    suspend fun requestPasswordReset(email: String): AccountResult<Unit>
    suspend fun resetPassword(token: String, newPassword: String): AccountResult<Unit>
    suspend fun describeServer(): AccountResult<ComAtprotoServerDescribeServerOutput>
    suspend fun resolveHandleToDid(handle: String): AccountResult<String>
    suspend fun updateHandle(handle: String): AccountResult<Unit>
    suspend fun listAppPasswords(): AccountResult<List<ComAtprotoServerListAppPasswordsAppPassword>>
    suspend fun createAppPassword(name: String, privileged: Boolean): AccountResult<ComAtprotoServerCreateAppPasswordOutput>
    suspend fun revokeAppPassword(name: String): AccountResult<Unit>
    suspend fun requestAccountDelete(): AccountResult<Unit>
    suspend fun deleteAccount(did: String, password: String, token: String): AccountResult<Unit>
    suspend fun deactivateAccount(): AccountResult<Unit>
    suspend fun downloadRepoCar(did: String): AccountResult<ByteArray>
}
```

**Depends on:** none (INFRA-3 later re-scopes the injected client per account; keep constructor injection so that lands transparently).

**Size:** M

Steps:
- [ ] Define `AccountModels.kt` with the types above. Map generated `ComAtprotoServerGetSessionOutput` → `AccountInfo` (`emailConfirmed ?: false`, `emailAuthFactor ?: false`).
- [ ] Implement each wrapper as a thin call to the generated extension, e.g.:
```kotlin
suspend fun updateHandle(handle: String): AccountResult<Unit> = runAccountCall {
    client.com.atproto.identity.updateHandle(
        ComAtprotoIdentityUpdateHandleInput(handle = handle)
    )
}

private inline fun <T> runAccountCall(block: () -> ATProtoResponse<T>): AccountResult<T> =
    try {
        val response = block()
        if (response.isSuccess) AccountResult.Success(response.data!!)
        else AccountResult.Failure(mapError(response))
    } catch (e: IOException) {
        AccountResult.Failure(AccountError.NETWORK)
    } catch (e: Exception) {
        Timber.e(e, "Account call failed")
        AccountResult.Failure(AccountError.UNKNOWN)
    }
```
  (Adjust `isSuccess`/`data` access to the actual `ATProtoResponse` shape in `petrel/network/NetworkService.kt` — success flag + nullable body + error string.)
- [ ] `mapError` inspects the XRPC error message and maps the exact strings from S4/S3/S7: `"Handle already taken"` (prefix match), `"Reserved handle"`, `"Handle too long"`, `"Input/handle must be a valid handle"`, `"Rate Limit Exceeded"`, `"InvalidToken"`, `"Bad token scope"`.
- [ ] `refreshSessionInfo()` calls `client.com.atproto.server.getSession()` and updates the `MutableStateFlow` backing `accountInfo`; call it once on first collection.
- [ ] `downloadRepoCar` calls `client.com.atproto.sync.getRepo(ComAtprotoSyncGetRepoParameters(did = did))` and returns raw bytes (verify the generated output type; if the generated wrapper JSON-decodes, add a repository-level call using `networkService.performRequest` with `Accept: application/vnd.ipld.car` and file an issue against the generator — do NOT hand-edit generated code).
- [ ] Hilt: provide `AccountRepository` as `@Singleton` in the existing repository module.
- [ ] Test (JUnit4 + MockK): mock `ATProtoClient`/`NetworkService` responses. Representative body:
```kotlin
@Test
fun updateHandle_mapsHandleTakenError() = runTest {
    coEvery { networkService.performRequest(any(), eq("com.atproto.identity.updateHandle"), any(), any(), any()) } returns
        ATProtoResponse(success = false, data = null, error = "Handle already taken: alice.bsky.social")
    val result = repo.updateHandle("alice.bsky.social")
    assertEquals(AccountError.HANDLE_TAKEN, (result as AccountResult.Failure).error)
}
```
  Plus: `getSession` maps to `AccountInfo`, `requestEmailUpdate` returns `tokenRequired`, network exception → `NETWORK`.

### Task 2: Account settings screen rework — email verify/update

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/EmailDialogs.kt` (VerifyEmailDialog, UpdateEmailDialog composables)
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/AccountSettingsViewModelTest.kt`

**Interfaces:**
- Consumes: `AccountRepository` (Task 1), existing `AuthRepository.logout()`, `AccountManager.currentDid` (INFRA-3) for the active DID.
- Produces:
```kotlin
data class AccountSettingsUiState(
    val handle: String? = null,
    val did: String? = null,
    val serviceHost: String? = null,
    val email: String? = null,
    val emailConfirmed: Boolean = false,
    val emailAuthFactor: Boolean = false,
    val isLoggingOut: Boolean = false,
    val emailFlow: EmailFlowState = EmailFlowState.Idle,
)
sealed class EmailFlowState {
    data object Idle : EmailFlowState()
    data object Sending : EmailFlowState()
    data object AwaitingVerifyCode : EmailFlowState()
    data class AwaitingUpdate(val tokenRequired: Boolean) : EmailFlowState()
    data class Error(val message: String) : EmailFlowState()
    data object Done : EmailFlowState()
}
```
  VM functions: `startVerifyEmail()`, `submitVerifyCode(token: String)`, `startUpdateEmail()`, `submitUpdateEmail(newEmail: String, token: String?)`, `logout(onSuccess: () -> Unit)`.

**Depends on:** Task 1; INFRA-3 (`AccountManager.currentDid`).

**Size:** M

Steps:
- [ ] Extend the VM: on init collect `accountRepository.accountInfo` (triggering `refreshSessionInfo()`), merge into `uiState`. Keep the existing handle/DID/host + sign-out behavior untouched (Catbird sign-out goes through the gateway).
- [ ] `startVerifyEmail()` → `requestEmailConfirmation()`; success → `AwaitingVerifyCode`. `submitVerifyCode` → `confirmEmail(email!!, token.trim())`; success → `refreshSessionInfo()` + `Done`; `INVALID_TOKEN` → `Error("This confirmation code is not valid.")`.
- [ ] `startUpdateEmail()` → `requestEmailUpdate()`; success → `AwaitingUpdate(tokenRequired)`. `submitUpdateEmail` validates the new address with `android.util.Patterns.EMAIL_ADDRESS`, requires token when `tokenRequired`, calls `updateEmail(newEmail, token)`, refreshes session.
- [ ] Screen: add rows per S2 — Email row (value + `Icons.Filled.VerifiedUser` tint `MaterialTheme.colorScheme.primary` when confirmed), highlighted "Verify your email" row when unconfirmed, "Update email" row. Dialogs are `AlertDialog`-based with `OutlinedTextField`s, progress indicators driven by `EmailFlowState`, all touch targets ≥ 48dp with content descriptions.
- [ ] Add rows (wired in later tasks, hidden until then): Password, Handle, Birthday, Export, Deactivate, Delete — build the list scaffolding now so Tasks 3–7 only insert callbacks.
- [ ] Test:
```kotlin
@Test
fun submitVerifyCode_success_refreshesSessionAndCompletes() = runTest {
    coEvery { accountRepository.confirmEmail("j@x.com", "ABCDE-FGHIJ") } returns AccountResult.Success(Unit)
    coEvery { accountRepository.refreshSessionInfo() } returns
        AccountResult.Success(AccountInfo("did:plc:x", "josh.bsky.social", "j@x.com", true, false))
    vm.submitVerifyCode("ABCDE-FGHIJ")
    advanceUntilIdle()
    assertEquals(EmailFlowState.Done, vm.uiState.value.emailFlow)
}
```

### Task 3: Change password dialog

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/ChangePasswordDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/ChangePasswordViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsScreen.kt` (wire the Password row)
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/account/ChangePasswordViewModelTest.kt`

**Interfaces:**
- Consumes: `AccountRepository.requestPasswordReset/resetPassword`, `accountInfo.email`.
- Produces:
```kotlin
enum class ChangePasswordStage { REQUEST_CODE, CHANGE_PASSWORD, DONE }
data class ChangePasswordUiState(
    val stage: ChangePasswordStage = ChangePasswordStage.REQUEST_CODE,
    val isProcessing: Boolean = false,
    val error: String? = null,
)
fun formatResetCode(raw: String): String? // "abcdefghij"/"ABCDE FGHIJ" -> "ABCDE-FGHIJ", null if not 10 alphanumerics
```

**Depends on:** Tasks 1, 2.

**Size:** S

Steps:
- [ ] Port `checkAndFormatResetCode`: strip non-alphanumerics, uppercase, require exactly 10 chars, insert hyphen after 5.
- [ ] VM: `requestCode()` validates account email present (else error "Your email appears to be invalid."), calls `requestPasswordReset(email)`, advances stage; `skipToCodeEntry()`; `changePassword(code, newPassword)` — client-side checks (formatted code non-null; password length ≥ 8) then `resetPassword(formatted, newPassword)`; `INVALID_TOKEN` → friendly message; `NETWORK` → connectivity message; `back()` clears code and returns to stage 1.
- [ ] Compose dialog mirroring the three stages (titles/copy from S3), password field with `PasswordVisualTransformation`, code field autocapitalized, buttons disabled while processing.
- [ ] Test:
```kotlin
@Test
fun changePassword_rejectsMalformedCodeWithoutNetworkCall() = runTest {
    vm.changePassword("nope", "longenough")
    assertEquals("You have entered an invalid code. It should look like XXXXX-XXXXX.", vm.uiState.value.error)
    coVerify(exactly = 0) { accountRepository.resetPassword(any(), any()) }
}
```

### Task 4: Change handle (provided + own-domain)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/ChangeHandleDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/ChangeHandleViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/util/HandleValidation.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsScreen.kt` (wire Handle row)
- Test: `app/src/test/kotlin/blue/catbird/util/HandleValidationTest.kt`, `app/src/test/kotlin/blue/catbird/feature/settings/account/ChangeHandleViewModelTest.kt`

**Interfaces:**
- Consumes: `AccountRepository.describeServer/resolveHandleToDid/updateHandle/refreshSessionInfo`, `AccountManager.currentDid` (INFRA-3).
- Produces:
```kotlin
data class HandleValidation(
    val handleChars: Boolean,
    val hyphenStartOrEnd: Boolean,
    val totalLength: Boolean,
) { val overall get() = handleChars && hyphenStartOrEnd && totalLength }
fun validateServiceHandle(subdomain: String, host: String): HandleValidation

data class ChangeHandleUiState(
    val page: HandlePage = HandlePage.PROVIDED,
    val host: String? = null,            // from describeServer.availableUserDomains[0]
    val serviceInfoError: Boolean = false,
    val validation: HandleValidation? = null,
    val domainVerified: Boolean = false,
    val didMismatch: String? = null,     // wrong DID returned
    val isPending: Boolean = false,
    val error: AccountError? = null,
    val success: Boolean = false,
)
```
  VM functions: `loadServiceInfo()`, `onSubdomainChanged(String)`, `saveProvidedHandle()`, `onDomainChanged(String)` (resets verification), `verifyDomain(useDnsMethod: Boolean)`, `saveOwnDomainHandle()`.

**Depends on:** Tasks 1, 2; INFRA-3 (`AccountManager.currentDid` / `upsertAccount`).

**Size:** L

Steps:
- [ ] `HandleValidation.kt`: chars regex `^[a-zA-Z0-9-]*$` on the subdomain, non-empty, no leading/trailing `-`, `"$subdomain.$host".length <= 253`.
- [ ] VM provided-page: `loadServiceInfo()` → `describeServer()`; expose `host`; recompute validation on each keystroke; `saveProvidedHandle()` → `updateHandle("$sub.$host")` → on success `refreshSessionInfo()` + `success=true`; map errors to the S4 strings in the UI layer.
- [ ] VM own-domain page: `verifyDomain` → `resolveHandleToDid(domain)`; compare to session DID; mismatch stores the wrong DID for display; verified state gates `saveOwnDomainHandle()` → `updateHandle(domain)`.
- [ ] Dialog UI: two pages with `AnimatedContent` slide transitions; provided page shows suffix host in the text field (`OutlinedTextField` `suffix`), full-handle preview, "I have my own domain" button; own-domain page has DNS/file `TabRow`, instruction cards with copy-to-clipboard rows (`ClipboardManager`): host `_atproto`, TXT value `did=<did>`, well-known URL and bare DID; `.bsky.social` reservation note when applicable; button label switches Verify → "Update to {domain}".
- [ ] Also refresh the stored account metadata after success so the drawer/profile/switcher show the new handle without re-login: `accountManager.upsertAccount(did, newHandle)` (INFRA-3 owns the underlying `SessionManager`/`AndroidGatewaySessionStore` writes — call it, never the store directly), seeded from the refreshed `getSession` result.
- [ ] Tests: validation edge cases (`"alice"` ok; `"-alice"`, `"al ice"`, 260-char handle fail) and:
```kotlin
@Test
fun verifyDomain_didMismatch_blocksSave() = runTest {
    coEvery { accountRepository.resolveHandleToDid("alice.com") } returns AccountResult.Success("did:plc:other")
    vm.onDomainChanged("alice.com"); vm.verifyDomain(useDnsMethod = true)
    advanceUntilIdle()
    assertEquals("did:plc:other", vm.uiState.value.didMismatch)
    vm.saveOwnDomainHandle()
    coVerify(exactly = 0) { accountRepository.updateHandle(any()) }
}
```

### Task 5: Birthdate editor

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/BirthDateDialog.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsScreen.kt`, `AccountSettingsViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/AccountSettingsViewModelTest.kt` (extend)

**Interfaces:**
- Consumes: INFRA-1 `PreferencesRepository` — `suspend fun setBirthDate(date: LocalDate): Result<Unit>` and `val preferences: StateFlow<BskyPreferences>` (non-null, `LOGGED_OUT_DEFAULTS` when logged out; field `birthDate: Instant?`). Derive the row value with `preferences.map { it.birthDate }` — there is no per-field accessor on the repository.
- Produces: VM additions `val birthDate: LocalDate?` in state; `fun saveBirthDate(date: LocalDate)`.

**Depends on:** INFRA-1, Task 2.

**Size:** S

Steps:
- [ ] "Birthday" row with an Edit badge-button; dialog hosts M3 `DatePicker` seeded with the stored birthdate or `LocalDate.now().minusYears(18)`; Save enabled only when changed.
- [ ] Read path: `preferencesRepository.preferences.map { it.birthDate?.atZone(ZoneOffset.UTC)?.toLocalDate() }` (the bundle stores an `Instant`; the picker works in `LocalDate` at UTC so a birthday never shifts a day across time zones).
- [ ] `saveBirthDate` delegates to `preferencesRepository.setBirthDate(date)`; error → snackbar "Failed to save birthday"; success updates the row via the preferences StateFlow.
- [ ] Test: save calls INFRA-1 once with the picked date; unchanged date keeps Save disabled (state assert).
```kotlin
@Test
fun saveBirthDate_delegatesToPreferencesRepository() = runTest {
    coEvery { preferencesRepository.setBirthDate(LocalDate.of(1990, 4, 2)) } returns Result.success(Unit)
    vm.saveBirthDate(LocalDate.of(1990, 4, 2))
    advanceUntilIdle()
    coVerify(exactly = 1) { preferencesRepository.setBirthDate(LocalDate.of(1990, 4, 2)) }
}
```

### Task 6: Export my data (repo CAR)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/ExportDataDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/util/FileSaver.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsScreen.kt`, `AccountSettingsViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/util/FileSaverTest.kt` (Robolectric)

**Interfaces:**
- Consumes: `AccountRepository.downloadRepoCar(did)`.
- Produces:
```kotlin
object FileSaver {
    /** Saves bytes into Downloads (MediaStore on API 29+, DIRECTORY_DOWNLOADS + scan on 26-28). Returns content Uri. */
    fun saveToDownloads(context: Context, fileName: String, mimeType: String, bytes: ByteArray): Uri
}
```
  VM: `fun exportRepo()`, state `val exportInProgress: Boolean`, one-shot `SharedFlow<String>` toast events.

**Depends on:** Tasks 1, 2.

**Size:** S

Steps:
- [ ] `FileSaver`: API 29+ uses `MediaStore.Downloads` insert with `IS_PENDING`; API 26–28 writes `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)` + `MediaScannerConnection.scanFile` (add `WRITE_EXTERNAL_STORAGE` with `maxSdkVersion="28"` to the manifest).
- [ ] Dialog per S6: explanation copy, "Download profile data" button (spinner while running, disabled during any export), beta note with blog link via Custom Tabs. Chat JSONL button: include only behind a `BuildConfig`-independent check that the user has Bluesky-DM history — Catbird's chat is MLS; ship the CAR export first and leave the JSONL entry out (open question Q3).
- [ ] `exportRepo()` → `downloadRepoCar(did)` → `FileSaver.saveToDownloads(context, "repo.car", "application/vnd.ipld.car", bytes)` → toast "File saved successfully!"; failures Timber-logged + error toast.
- [ ] Robolectric test: `saveToDownloads` on SDK 29 inserts a MediaStore row with the right display name and mime, and the written bytes round-trip.

### Task 7: Deactivate & delete account

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/DeactivateAccountDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/DeleteAccountDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/account/DangerZoneViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AccountSettingsScreen.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/account/DangerZoneViewModelTest.kt`

**Interfaces:**
- Consumes: `AccountRepository.deactivateAccount/requestAccountDelete/deleteAccount`, `AuthRepository.logout()`, `AuthRepository` MLS teardown (existing private `clearMLSData` — expose as `suspend fun purgeLocalAccountData(did: String)`).
- Produces:
```kotlin
enum class DeleteStep { SEND_CODE, VERIFY_CODE, CONFIRM }
data class DangerZoneUiState(
    val deactivatePending: Boolean = false,
    val deleteStep: DeleteStep = DeleteStep.SEND_CODE,
    val deletePending: Boolean = false,
    val error: String? = null,
)
```
  VM: `deactivate(onDone)`, `sendDeleteCode()`, `advanceToConfirm(code, password)` (client-side: password ≥ 8), `confirmDelete(code, password, onDone)`.

**Depends on:** Tasks 1, 2.

**Size:** M

Steps:
- [ ] Deactivate dialog: copy per S7 (reactivate-by-login, no time limit, change handle/email first), destructive confirm → `deactivateAccount()`; success closes and runs `authRepository.logout()`; `BAD_TOKEN_SCOPE` → app-password message; pending spinner.
- [ ] Delete dialog: three steps per S8. Step 1 shows handle + masked email and offers "Deactivate instead" (switches dialogs). `confirmDelete` strips whitespace from the code, calls `deleteAccount(did, password, token)`; on success: toast, `purgeLocalAccountData(did)` (MLS DBs, gateway session), `logout()`, navigate to login. On failure: return to VERIFY_CODE, clear code/password, show error.
- [ ] Do NOT call `chat.bsky.actor.deleteAccount` unconditionally — only when a Bluesky-DM session exists (Catbird uses MLS; wrap in a capability check against `UnifiedChatRepository` and swallow 4xx from a never-provisioned DM account with a Timber warning).
- [ ] Test:
```kotlin
@Test
fun confirmDelete_failure_returnsToVerifyStepAndClearsError() = runTest {
    coEvery { accountRepository.deleteAccount(any(), any(), any()) } returns AccountResult.Failure(AccountError.INVALID_TOKEN)
    vm.confirmDelete("ABCDE-FGHIJ", "password123") {}
    advanceUntilIdle()
    assertEquals(DeleteStep.VERIFY_CODE, vm.uiState.value.deleteStep)
    assertNotNull(vm.uiState.value.error)
    coVerify(exactly = 0) { authRepository.logout() }
}
```

### Task 8: Privacy & Security screen (2FA, activity privacy, logged-out visibility)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/privacy/PrivacySecurityScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/privacy/PrivacySecurityViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/privacy/ActivityPrivacyScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/account/NotificationDeclarationRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt` (typed-client migration for profile record read/write; add self-label toggle)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/privacy/PrivacySecurityViewModelTest.kt`

**Interfaces:**
- Consumes: `AccountRepository` (2FA via `updateEmail`, app-password count via `listAppPasswords`), typed `com.atproto.repo.getRecord/putRecord`, `ProfileRepository`.
- Produces:
```kotlin
class NotificationDeclarationRepository(private val client: ATProtoClient) {
    suspend fun get(did: String): AccountResult<String>            // allowSubscriptions, default "followers" when record absent
    suspend fun set(did: String, allowSubscriptions: String): AccountResult<Unit> // putRecord rkey "self"
}
/** Generic self-label read-modify-write on the account's own app.bsky.actor.profile record. Reused by S19 (Task 15). */
suspend fun ProfileRepository.setSelfLabel(did: String, value: String, enabled: Boolean): Result<Unit>
suspend fun ProfileRepository.setLoggedOutVisibility(did: String, hidden: Boolean): Result<Unit> // = setSelfLabel(did, "!no-unauthenticated", hidden)
data class PrivacySecurityUiState(
    val emailAuthFactor: Boolean = false,
    val emailConfirmed: Boolean = false,
    val appPasswordCount: Int? = null,
    val allowSubscriptions: String? = null, // null = loading
    val declarationError: Boolean = false,
    val pwiOptOut: Boolean = false,
    val pwiPending: Boolean = false,
    val twoFaFlow: EmailFlowState = EmailFlowState.Idle,
)
```

**Depends on:** Tasks 1, 2 (reuses `EmailFlowState`); Task 10 for nav-hub entry ordering (soft).

**Size:** L

Steps:
- [ ] `NotificationDeclarationRepository`: `getRecord(repo=did, collection="app.bsky.notification.declaration", rkey="self")` — a `RecordNotFound` error maps to default `"followers"`; `putRecord` writes `{"$type":"app.bsky.notification.declaration","allowSubscriptions":value}` with values restricted to `followers|mutuals|none`.
- [ ] Migrate `ProfileRepository`'s self-profile record read/write from raw `performRequest`/JsonElement to typed `client.com.atproto.repo.getRecord/putRecord` with the generated `AppBskyActorProfile` record type, then implement the generic `setSelfLabel(did, value, enabled)`: read profile record → add/remove `{ val: value }` in `labels.values` (create `com.atproto.label.defs#selfLabels` when absent, drop `labels` when it empties, never duplicate an existing value) → `putRecord` with `swapRecord = cid` to avoid clobbering concurrent edits. `setLoggedOutVisibility(did, hidden)` is a one-line wrapper over it with `value = "!no-unauthenticated"`; Task 15 reuses the same helper with `value = "bot"`.
- [ ] 2FA toggle behavior: enable requires `emailConfirmed` (otherwise open verify flow from Task 2) then `updateEmail(email, token = null, emailAuthFactor = true)` + session refresh; disable opens a token dialog — `requestEmailUpdate()` then `updateEmail(email, token, emailAuthFactor = false)`.
- [ ] Screen layout per S9: 2FA row, App passwords link with count badge, activity-privacy link with value subtitle (skeleton while `allowSubscriptions == null`, error text on failure), logged-out visibility toggle + explanatory copy, closing admonition with docs link. `ActivityPrivacyScreen`: 3-way radio, optimistic update with rollback + snackbar on failure.
- [ ] Routes: `settings/privacy`, `settings/privacy/activity`; hub row added in Task 14.
- [ ] Test:
```kotlin
@Test
fun setLoggedOutVisibility_addsSelfLabelOnce() = runTest {
    // existing profile record without labels
    vm.togglePwiOptOut()
    advanceUntilIdle()
    coVerify { profileRepository.setLoggedOutVisibility(did = "did:plc:x", hidden = true) }
    assertTrue(vm.uiState.value.pwiOptOut)
}
```

### Task 9: App passwords screen

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/privacy/AppPasswordsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/privacy/AppPasswordsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/privacy/AppPasswordsViewModelTest.kt`, `app/src/androidTest/kotlin/blue/catbird/settings/AppPasswordsScreenTest.kt`

**Interfaces:**
- Consumes: `AccountRepository.listAppPasswords/createAppPassword/revokeAppPassword`.
- Produces:
```kotlin
data class AppPasswordItem(val name: String, val createdAt: String, val privileged: Boolean)
data class AppPasswordsUiState(
    val items: List<AppPasswordItem>? = null,   // null = loading
    val loadError: Boolean = false,
    val createdPassword: String? = null,        // shown once
    val createError: String? = null,
)
fun randomAppPasswordName(): String // "adjective-noun" style two-word suggestion
```
  VM: `load()`, `create(name: String, privileged: Boolean)`, `revoke(name: String)`, `dismissCreated()`.

**Depends on:** Tasks 1, 8.

**Size:** M

Steps:
- [ ] Validation in `create`: trimmed name (fallback to `randomAppPasswordName()`), ≥ 4 chars, unique against `items`, regex `^[a-zA-Z0-9-_ ]+$`; failures set `createError` without a network call.
- [ ] Screen per S10: tip admonition, "Add App Password" button, card list (name, formatted created date via `DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)`, privileged warning row), empty state, error state, per-card delete with confirm dialog naming the password.
- [ ] Create dialog second page shows `createdPassword` in a monospace selectable field with copy button and one-time warning; closing calls `dismissCreated()` and refreshes the list.
- [ ] JVM test: duplicate name rejected client-side. Compose UI test: created-password page displays the value returned by a fake repository and the copy button places it on the clipboard.
```kotlin
@Test
fun create_duplicateName_setsErrorWithoutCall() = runTest {
    vm.load(); advanceUntilIdle() // fake returns ["Existing App"]
    vm.create("Existing App", privileged = false)
    assertEquals("App password name must be unique", vm.uiState.value.createError)
    coVerify(exactly = 0) { accountRepository.createAppPassword(any(), any()) }
}
```

### Task 10: Device-preference expansion (SettingsRepository v2) + Accessibility, Languages, Content & Media upgrades

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/AccessibilitySettingsScreen.kt` (+ `AccessibilitySettingsViewModel.kt`)
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/LanguageSettingsScreen.kt` (+ `LanguageSettingsViewModel.kt`)
- Create: `app/src/main/kotlin/blue/catbird/util/AppLocales.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ContentMediaSettingsScreen.kt`, `ContentMediaSettingsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/settings/SettingsRepositoryPrefsTest.kt` (Robolectric)

**Interfaces:**
- Produces (SettingsRepository additions, same reactive `observeKey` pattern already in the file):
```kotlin
var requireAltText: Boolean               // default false
var largeAltBadgeEnabled: Boolean         // default false
var hapticsDisabled: Boolean              // default false
var autoplayDisabled: Boolean             // default false
var useInAppBrowser: Boolean              // default true
var trendingTopicsDisabled: Boolean       // default false
var trendingVideosDisabled: Boolean       // default false
var appLanguage: String                   // BCP-47, default "" = system
var primaryLanguage: String               // ISO 639-1, default from Locale
var contentLanguages: Set<String>         // empty = all
fun observeRequireAltText(): Flow<Boolean>       // ...one observer per key, mirroring observeTheme()
fun observeLargeAltBadgeEnabled(): Flow<Boolean>
fun observeAutoplayDisabled(): Flow<Boolean>
```
**Cross-area key contract (do not rename):** `autoplayDisabled` (default `false`) and `largeAltBadgeEnabled` (default `false`) are defined here, with their single toggle rows here (S12/S14). 11-media consumes exactly these keys and their `observe*` Flows for video/GIF autoplay gating and ALT-badge sizing, and adds no settings rows. `requireAltText` is consumed by 03-composer's posting gate. 03-composer separately *adds* its own device-local `postLanguage` / `postLanguageHistory` keys to this same `SettingsRepository` — do not define, render, or migrate those here.
- `AppLocales.kt`: `val APP_LANGUAGES: List<Pair<String, String>>` (code → native name; the locales Catbird ships strings for), `val ALL_LANGUAGES: List<Pair<String, String>>` (deduped ISO-639-1 list), `fun applyAppLanguage(tag: String)` → `AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))`.

**Depends on:** none (parallel with Tasks 1–9). Composer (alt-text gate), feed queries (content languages), link opening (in-app browser), and media players (autoplay) consume these flags — those enforcement points belong to their feature areas; this task owns storage + the settings UI and exposes the Flows.

**Size:** L

Steps:
- [ ] Add the keys/accessors/Flows to `SettingsRepository` (keep SharedPreferences; `contentLanguages` stored as `StringSet`).
- [ ] AccessibilityScreen per S12: three toggle rows (alt text, large alt badges, disable haptics), M3 `Switch` with 48dp targets and `Role.Switch` semantics.
- [ ] LanguageScreen per S13: app-language dropdown (`ExposedDropdownMenuBox`) applying `applyAppLanguage` immediately; primary-language dropdown over `ALL_LANGUAGES` sorted by localized display name; content-languages checkbox panel (selected ∪ recent) with "Add more languages…" full-list search dialog; info card when the selection is empty.
- [ ] ContentMediaSettings upgrade per S14: keep the existing label rows until INFRA-2's moderation screen replaces them, add: links section (Manage saved feeds → the editor screen owned by 02-feeds, Thread preferences, Following feed preferences, External media — Routes from Tasks 11–13), "Use in-app browser to open links" toggle, "Autoplay videos and GIFs" toggle (value = `!autoplayDisabled`), trending toggles (render only when the trending feed feature exists in the Android build; otherwise omit).
- [ ] Routes: `settings/accessibility`, `settings/languages`.
- [ ] Robolectric test:
```kotlin
@Test
fun contentLanguages_roundTripAndObserve() = runTest {
    val repo = SettingsRepository(ApplicationProvider.getApplicationContext())
    repo.contentLanguages = setOf("en", "ja")
    assertEquals(setOf("en", "ja"), repo.contentLanguages)
    val first = repo.observeContentLanguages().first()
    assertEquals(setOf("en", "ja"), first)
}
```

### Task 11: Appearance extensions — dim dark theme, font family, accent color (brand tokens)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (add `darkThemeStyle: DarkThemeStyle`, `fontFamily: AppFontFamily`, `accentColor: AccentChoice`)
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AppearanceSettingsScreen.kt`, `AppearanceSettingsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/theme/CatbirdTheme.kt`, `theme/Color.kt`, `theme/Type.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/AppearanceSettingsViewModelTest.kt`

**Interfaces:**
- Produces:
```kotlin
enum class DarkThemeStyle { DIM, DARK }          // DARK = near-black surfaces
enum class AppFontFamily { SYSTEM, THEME }        // THEME = Catbird brand type from Brand tokens
sealed class AccentChoice {
    data object Dynamic : AccentChoice()          // Material You (API 31+), fallback brand primary
    data class Brand(val tokenKey: String) : AccentChoice() // key into Brand.color palette
}
```
  `CatbirdTheme(themeMode, darkThemeStyle, accent, fontFamily, textScale, content)`.

**Depends on:** Task 10 (SettingsRepository edit ordering — same file; land 10 first).

**Size:** M

Steps:
- [ ] Extend `AppearanceSettingsUiState`/VM with the three new prefs (persisted like `themeMode`).
- [ ] Theme: build two dark `ColorScheme`s — DIM (elevated dark surfaces) and DARK (near-black) — derived from `theme/Color.kt`; accent applied by overriding `primary`/`secondary`/`tertiary` seeds from `Brand.load(context).color` entries; `AccentChoice.Dynamic` uses `dynamicDarkColorScheme`/`dynamicLightColorScheme` on API 31+, falling back to the brand primary below 31.
- [ ] Screen: segmented rows per S11 — Color mode (existing), Dark theme (visible unless Light), Font (System/Theme), Font size (keep the 4-step `TextSize`, superset of upstream's 3), plus an accent-color row of selectable color swatches (Dynamic + brand palette) with selection ring and content descriptions.
- [ ] Test: selecting `DarkThemeStyle.DARK` persists and is emitted by `uiState`; accent choice survives VM recreation (fake prefs).

### Task 12: Following-feed & thread preference screens (server-synced)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/prefs/FollowingFeedPrefsScreen.kt` (+ `FollowingFeedPrefsViewModel.kt`)
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/prefs/ThreadPrefsScreen.kt` (+ `ThreadPrefsViewModel.kt`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/prefs/FollowingFeedPrefsViewModelTest.kt`

**Interfaces:**
- Consumes: INFRA-1 `PreferencesRepository` (signatures per 01-infra) —
```kotlin
val preferences: StateFlow<BskyPreferences>      // non-null; LOGGED_OUT_DEFAULTS when logged out
suspend fun setFeedViewPrefs(transform: (FeedViewPrefs) -> FeedViewPrefs): Result<Unit>
suspend fun setThreadViewPrefs(sort: String? = null, treeViewEnabled: Boolean? = null): Result<Unit>
```
  with `FeedViewPrefs(hideReplies, hideReposts, hideQuotePosts)` and `ThreadViewPrefs(sort, treeViewEnabled)`. Per-field state is derived with `preferences.map { it.feedViewPrefs }` / `preferences.map { it.threadViewPrefs }` — no invented per-field accessors.
- Produces: `data class FollowingFeedPrefsUiState(val showReplies: Boolean, val showReposts: Boolean, val showQuotePosts: Boolean, val mergeFeedEnabled: Boolean, val saving: Boolean)`; `data class ThreadPrefsUiState(val sort: String, val treeView: Boolean, val saving: Boolean)` where `sort` ∈ `hotness|oldest|newest|most-likes|random`.

**Depends on:** INFRA-1; Task 10 (Content & Media links).

**Size:** M

Steps:
- [ ] VMs mirror the official optimistic pattern: keep a local override that wins until the server round-trip lands (`variables ?? query` semantics → `MutableStateFlow<Overrides>` combined with the INFRA-1 StateFlow); rollback + snackbar on failure.
- [ ] Following-feed screen per S15: tip admonition + 4 toggles. Writes go through `setFeedViewPrefs { it.copy(hideReplies = !show) }` etc.; `lab_mergeFeedEnabled` is not part of `FeedViewPrefs` in INFRA-1, so render its row only once 01-infra exposes it and omit it otherwise (never write it through a side channel).
- [ ] Thread screen per S16: sort radio + tree-view toggle, writing `setThreadViewPrefs(sort = ...)` and `setThreadViewPrefs(treeViewEnabled = ...)` (each call passes only the field it changes; the other stays `null`). Rows: "Top replies first" → `hotness`, "Oldest replies first" → `oldest`, "Newest replies first" → `newest`, plus a read-only extra selected row when the stored value is `most-likes` or `random` so those values round-trip untouched.
- [ ] **No migration here.** The one-shot legacy device-local → server migration (`MOST_LIKED` → `"most-likes"`, feed-hide keys) is owned by 01-infra Task 2. These screens treat INFRA-1 as the sole source of truth and never read or write the legacy `KEY_FEED_HIDE_*` / thread-sort SharedPreferences keys.
- [ ] Test:
```kotlin
@Test
fun toggleShowReplies_optimisticThenRollbackOnFailure() = runTest {
    coEvery { preferencesRepository.setFeedViewPrefs(any()) } returns Result.failure(IOException())
    vm.setShowReplies(false)
    assertFalse(vm.uiState.value.showReplies)      // optimistic
    advanceUntilIdle()
    assertTrue(vm.uiState.value.showReplies)       // rolled back
}

@Test
fun selectSort_writesOnlySortField() = runTest {
    coEvery { preferencesRepository.setThreadViewPrefs(any(), any()) } returns Result.success(Unit)
    vm.setSort("most-likes")
    advanceUntilIdle()
    coVerify(exactly = 1) { preferencesRepository.setThreadViewPrefs(sort = "most-likes", treeViewEnabled = null) }
}
```

### Task 13: External media per-source consent

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/prefs/ExternalMediaPrefsScreen.kt` (+ `ExternalMediaPrefsViewModel.kt`)
- Create: `app/src/main/kotlin/blue/catbird/data/settings/EmbedSources.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (per-source map)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/settings/EmbedSourcesTest.kt`

**Interfaces:**
- Produces:
```kotlin
enum class EmbedSource(val label: String, val hostPatterns: List<String>) {
    YOUTUBE("YouTube", listOf("youtube.com", "youtu.be")),
    VIMEO("Vimeo", listOf("vimeo.com")),
    TWITCH("Twitch", listOf("twitch.tv")),
    GIPHY("GIPHY", listOf("giphy.com")),
    TENOR("Tenor", listOf("tenor.com")),
    SPOTIFY("Spotify", listOf("open.spotify.com")),
    APPLE_MUSIC("Apple Music", listOf("music.apple.com")),
    SOUNDCLOUD("SoundCloud", listOf("soundcloud.com")),
    FLICKR("Flickr", listOf("flickr.com", "flic.kr")),
    BANDCAMP("Bandcamp", listOf("bandcamp.com")),
}
fun embedSourceForUrl(url: String): EmbedSource?
// SettingsRepository:
fun embedSourceAllowed(source: EmbedSource): Boolean          // default false (consent-first, matches upstream)
fun setEmbedSourceAllowed(source: EmbedSource, allowed: Boolean)
fun observeEmbedConsent(): Flow<Map<EmbedSource, Boolean>>
```

**Depends on:** Task 10 (same file + Content & Media link row).

**Size:** M

Steps:
- [ ] Screen per S17: info admonition + one switch per source (exempt GIF-only sources like Tenor/GIPHY may default-allow to match upstream's `exemptExternalEmbedSources` — verify against `src/lib/strings/embed-player.ts` exemption set during implementation and mirror it in `EmbedSource` defaults).
- [ ] `embedSourceForUrl` does registrable-domain suffix matching (guard against `notyoutube.com` false positives by matching on host boundaries).
- [ ] Publish the consent map through `SettingsRepository` so the feed/thread embed renderer (media area) can gate players behind a consent placeholder; document the contract in a KDoc on `observeEmbedConsent`.
- [ ] Test: URL → source mapping (`https://youtu.be/x` → YOUTUBE, `https://notyoutube.com/x` → null); consent round-trip via Robolectric prefs.

### Task 14: Settings hub rework — profile preview, account switcher, sections

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/SettingsHomeScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/SettingsHomeViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/settings/SettingsHomeScreenTest.kt`

**Interfaces:**
- Consumes (INFRA-3, signatures per 01-infra Tasks 9/11 — this area defines **no** session APIs):
```kotlin
// data/auth/AccountManager.kt
data class Account(val did: String, val handle: String?, val avatarUrl: String?, val hasSession: Boolean)
val accounts: StateFlow<List<Account>>
val currentDid: StateFlow<String?>
suspend fun setCurrent(did: String)
suspend fun removeAccount(did: String)
// data/auth/AuthRepository.kt
suspend fun switchAccount(did: String): Result<Unit>
fun logoutCurrentAccount()
// feature/settings/AccountSwitcherSheet.kt (01-infra Task 11)
@Composable fun AccountSwitcherSheet(onDismiss: () -> Unit)
```
  plus `ProfileRepository.getProfile(did)` and INFRA-2 moderation for the avatar: `moderationEngine.moderateProfile(subject: ModerationSubjectProfile)` → `decision.ui(ModerationContext.AVATAR).blur` (signature per 01-infra).
- Produces: `data class SettingsHomeUiState(val profile: ProfileView?, val accountCount: Int, val otherAccountAvatars: List<String?>, val signOutPrompt: Boolean, val switcherVisible: Boolean)`.

**Depends on:** INFRA-2, INFRA-3 (01-infra Tasks 9 and 11); Tasks 8, 10, 15, 16, 17 (rows must have destinations).

**Size:** M

Steps:
- [ ] Add profile preview header (avatar via existing Coil setup, display name, handle) fed by `ProfileRepository`; moderation-aware avatar via INFRA-2 `moderateProfile(ModerationSubjectProfile(...))` → `decision.ui(ModerationContext.AVATAR).blur`.
- [ ] Account switcher entry per S1: when `accountManager.accounts.value.size > 1`, render a "Switch account" row whose trailing content is an avatar stack (up to 5) built from the non-current `Account.avatarUrl`s; tapping it sets `switcherVisible = true`, which shows the shared `AccountSwitcherSheet(onDismiss = { switcherVisible = false })`. All switching, removal, per-row spinners and the "Add another account" affordance live inside that sheet — do **not** reimplement them here. With a single account, render a direct "Add another account" row that opens the sheet's add-account path.
- [ ] Rebuild sections to match S1 order, adding rows for Privacy & security (Task 8), Accessibility, Languages (Task 10), App icon (Task 16), Automation label (Task 15), Beta features (Task 17, gated) and keeping Catbird rows: Devices (MLS) under a "Catbird" section, About last. Sign out row uses a confirm dialog ("You will be signed out of all your accounts.") and signs out every account: for each `Account` in `accountManager.accounts.value`, `accountManager.setCurrent(did)` then `authRepository.logoutCurrentAccount()` (INFRA-3 semantics: logout keeps the account row, `removeAccount` is the destructive one), finishing on the logged-out UI.
- [ ] Compose UI test: with a fake 2-account state, the switch row shows the other account's avatar stack and tapping it opens the switcher sheet:
```kotlin
@Test
fun switchRow_opensAccountSwitcherSheet() {
    var opened = false
    composeRule.setContent {
        SettingsHomeScreen(state = twoAccountState, onOpenSwitcher = { opened = true })
    }
    composeRule.onNodeWithText("Switch account").assertIsDisplayed().performClick()
    assertTrue(opened)
}
```

### Task 15: Automation label screen (`settings/automation-label`)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/AutomationLabelScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/AutomationLabelViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/AutomationLabelViewModelTest.kt`

**Interfaces:**
- Consumes: `ProfileRepository.getProfile(did)` and `ProfileRepository.setSelfLabel(did, value, enabled)` (Task 8), `AccountManager.currentDid` (INFRA-3). Self-labels are **not** a `ProfileShadowManager` concern (that manager owns `followingUri`/`muted`/`blockingUri`/`filteredAuthorDids` only) — the optimistic state lives in this ViewModel and is reconciled by re-reading the profile.
- Produces:
```kotlin
data class AutomationLabelUiState(
    val profile: AppBskyActorDefsProfileViewDetailed? = null,
    val isBotLabeled: Boolean = false,
    val isPending: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class AutomationLabelViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val accountManager: AccountManager,
) : ViewModel() {
    val uiState: StateFlow<AutomationLabelUiState>
    fun toggleBotLabel()
}
```

**Depends on:** Task 8 (`setSelfLabel`), INFRA-3 (`AccountManager.currentDid`).

**Size:** S

Steps:
- [ ] VM: load the current account's profile; `isBotLabeled = profile.labels.orEmpty().any { it.value == "bot" && it.src == did }` (the generated field for the lexicon's `val` is escaped — use whatever the generated `ComAtprotoLabelDefsLabel` names it; do not hand-edit generated code).
- [ ] `toggleBotLabel()` flips optimistically, calls `profileRepository.setSelfLabel(did, "bot", enabled = !isBotLabeled)`, and on failure rolls the switch back with `error = "Couldn't update the automation label. Try again."`. Guard re-entry with `isPending`.
- [ ] After success, re-read the profile record (`ProfileRepository.getProfile(did)` bypassing cache) and invalidate cached profile/feed/thread rows for the account so the badge appears without a restart. The badge itself renders from profile labels in the profiles area — this screen only writes the record and refreshes the read.
- [ ] Screen per S19: preview card (avatar, display name + verification check + always-visible bot badge, `@handle`), heading + explanatory copy, one `Switch` row "Show automation label" with a robot icon, 48dp target and `Role.Switch` semantics, disabled while `profile == null || isPending`.
- [ ] Routes: `settings/automation-label`; hub row added in Task 14.
- [ ] Test:
```kotlin
@Test
fun toggleBotLabel_failure_rollsBackSwitch() = runTest {
    coEvery { profileRepository.setSelfLabel("did:plc:x", "bot", true) } returns Result.failure(IOException())
    vm.toggleBotLabel()
    assertTrue(vm.uiState.value.isBotLabeled)   // optimistic
    advanceUntilIdle()
    assertFalse(vm.uiState.value.isBotLabeled)  // rolled back
    assertNotNull(vm.uiState.value.error)
}
```

### Task 16: App icon screen (`settings/app-icon`, activity-alias)

**Files:**
- Modify: `app/src/main/AndroidManifest.xml` (one `<activity-alias>` per variant; strip the launcher intent filter from `MainActivity`)
- Create: `app/src/main/kotlin/blue/catbird/util/AppIconManager.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/AppIconSettingsScreen.kt` (+ `AppIconSettingsViewModel.kt`)
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (`selectedAppIcon: String`), `navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/util/AppIconManagerTest.kt` (Robolectric)

**Interfaces:**
- Produces:
```kotlin
enum class AppIconVariant(val id: String, val label: String, val aliasSuffix: String, @DrawableRes val preview: Int) {
    DEFAULT("default", "Default", ".MainActivityDefault", R.mipmap.ic_launcher_preview),
    LIGHT("light", "Light", ".MainActivityLight", R.mipmap.ic_launcher_light_preview),
    DARK("dark", "Dark", ".MainActivityDark", R.mipmap.ic_launcher_dark_preview),
}

@Singleton
class AppIconManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    fun current(): AppIconVariant
    /** Enables the target alias and disables every other one, in that order. */
    fun apply(variant: AppIconVariant)
}
```
  `SettingsRepository` gains `var selectedAppIcon: String` (default `AppIconVariant.DEFAULT.id`) + `fun observeSelectedAppIcon(): Flow<String>`.

**Depends on:** Task 10 (same `SettingsRepository` file — land 10 first).

**Size:** S

Steps:
- [ ] Manifest: move the `MAIN`/`LAUNCHER` intent filter off `MainActivity` onto one `<activity-alias android:name=".MainActivityDefault" android:targetActivity=".MainActivity" android:enabled="true" android:exported="true" android:icon="@mipmap/ic_launcher" android:roundIcon="@mipmap/ic_launcher_round">`; add one alias per remaining variant with `android:enabled="false"` and its own icon/roundIcon. Every alias keeps the same `android:label`. Verify the debug build's `applicationIdSuffix` still resolves the aliases (they are relative names under the package).
- [ ] `AppIconManager.apply`: `packageManager.setComponentEnabledSetting(ComponentName(context, "${context.packageName}${variant.aliasSuffix}"), COMPONENT_ENABLED_STATE_ENABLED, DONT_KILL_APP)` for the target, then `COMPONENT_ENABLED_STATE_DISABLED` for every other variant, then persist `settingsRepository.selectedAppIcon = variant.id`. Enable-before-disable is required: having zero enabled launcher aliases even momentarily removes the app from the launcher.
- [ ] `current()` reads the persisted id and falls back to `DEFAULT` when the stored id is unknown (e.g. a variant removed in an update).
- [ ] Screen per S20: a `LazyVerticalGrid` of variant cards (preview image, name, selection ring + `Icons.Filled.Check`), each with a content description and a ≥48dp target. Tapping a non-selected variant opens an `AlertDialog` titled `Change app icon to "{name}"` with body "The app will be restarted" and Cancel/OK; OK calls `AppIconManager.apply`.
- [ ] Routes: `settings/app-icon`; hub row added in Task 14, showing the current variant name as its trailing value.
- [ ] Robolectric test:
```kotlin
@Test
fun apply_enablesTargetAliasAndDisablesOthers() {
    val manager = AppIconManager(context, settingsRepository)
    manager.apply(AppIconVariant.DARK)
    val pm = context.packageManager
    assertEquals(
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        pm.getComponentEnabledSetting(ComponentName(context, "${context.packageName}.MainActivityDark")),
    )
    assertEquals(
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        pm.getComponentEnabledSetting(ComponentName(context, "${context.packageName}.MainActivityDefault")),
    )
    assertEquals("dark", settingsRepository.selectedAppIcon)
}
```

### Task 17: Beta features screen (`settings/beta-features`, flag-gated)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/BetaFeaturesScreen.kt` (+ `BetaFeaturesViewModel.kt`)
- Create: `app/src/main/kotlin/blue/catbird/data/settings/FeatureFlags.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (`betaFeaturesEnabled: Boolean`), `navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/BetaFeaturesViewModelTest.kt`

**Interfaces:**
- Produces:
```kotlin
data class BetaFeature(val key: String, val name: String, val description: String)

@Singleton
class FeatureFlags @Inject constructor(private val settingsRepository: SettingsRepository) {
    /** Build-level gate for the Beta features row/route itself. */
    val betaFeaturesScreenAvailable: Boolean          // BuildConfig.DEBUG || BuildConfig.CATBIRD_BETA_CHANNEL
    fun observeBetaEnabled(): Flow<Boolean>           // SettingsRepository.betaFeaturesEnabled, default false
    suspend fun setBetaEnabled(enabled: Boolean)
    /** Beta-gated features currently targetable in this build; empty is a valid state. */
    fun targetedBetaFeatures(): List<BetaFeature>
    fun isEnabled(key: String): Boolean               // flag on AND betaFeaturesEnabled
}

data class BetaFeaturesUiState(
    val enabled: Boolean = false,
    val isPending: Boolean = false,
    val features: List<BetaFeature> = emptyList(),
    val error: String? = null,
)
```

**Depends on:** Task 10 (same `SettingsRepository` file — land 10 first).

**Size:** S

Steps:
- [ ] `FeatureFlags`: a hardcoded registry `List<BetaFeature>` (empty at first landing) plus the device-local master switch. Note in KDoc why the master switch is device-local rather than the server `bskyAppState` pref: INFRA-1 keeps `bskyAppState` in `BskyPreferences.passthrough` (uninterpreted, re-emitted verbatim), and this area must not start interpreting it.
- [ ] Screen per S21: master `Switch` row "Enable beta features" with the sub-copy "Get early access to experimental features we're testing.", info admonition "Beta features may be unstable. Some changes may require restarting the app.", a "Share feedback" button (disabled unless `enabled && features.isNotEmpty()`; opens the existing feedback/help link via the S14 in-app-browser preference), then either the feature cards (name + description) or the empty state ("No beta features at the moment." / "Check back later!").
- [ ] Gate the route and the hub row on `featureFlags.betaFeaturesScreenAvailable` — when false, `CatbirdNavHost` does not register `settings/beta-features` and Task 14 omits the row.
- [ ] Toggling the master switch flips it optimistically, persists, and on failure rolls back with an error snackbar "Something went wrong, please try again."
- [ ] Test:
```kotlin
@Test
fun isEnabled_requiresBothRegistryFlagAndMasterSwitch() = runTest {
    settingsRepository.betaFeaturesEnabled = false
    assertFalse(featureFlags.isEnabled("thread_hotness_sort"))
    settingsRepository.betaFeaturesEnabled = true
    assertTrue(featureFlags.isEnabled("thread_hotness_sort"))
}
```

### Task 18: About screen link parity

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/AboutScreen.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/settings/AboutScreenTest.kt`

**Interfaces:**
- Consumes: `SettingsRepository.useInAppBrowser` (Task 10) for how links open; `BuildConfig.VERSION_NAME` / `VERSION_CODE`.
- Produces: `object LegalLinks { const val TOS: String; const val PRIVACY: String; const val COMMUNITY_GUIDELINES: String; const val COPYRIGHT: String; const val STATUS: String }`.

**Depends on:** Task 10 (in-app-browser preference).

**Size:** S

Steps:
- [ ] Add the two missing rows per S18: **Community Guidelines** → `https://bsky.social/about/support/community-guidelines` and **Copyright Policy** → `https://bsky.social/support/copyright`, alongside the existing Terms of Service / Privacy Policy rows and a Status Page row.
- [ ] Route every row through the shared link opener so the S14 "Use in-app browser to open links" preference is honored (Custom Tabs when on, external browser intent when off).
- [ ] Version row: display `"${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"`; tap copies `"Version: … ; Build: … ; Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}); Device: ${Build.MANUFACTURER} ${Build.MODEL}"` to the clipboard and shows a confirmation toast.
- [ ] Compose UI test:
```kotlin
@Test
fun about_showsAllFourPolicyLinks() {
    composeRule.setContent { AboutScreen(onOpenUrl = {}) }
    composeRule.onNodeWithText("Terms of Service").assertIsDisplayed()
    composeRule.onNodeWithText("Privacy Policy").assertIsDisplayed()
    composeRule.onNodeWithText("Community Guidelines").assertIsDisplayed()
    composeRule.onNodeWithText("Copyright Policy").assertIsDisplayed()
}
```

---

### Dependency order

1. **Task 1** (AccountRepository) and **Task 10** (SettingsRepository v2 + Accessibility/Languages/Content & Media) — parallel start; neither depends on INFRA.
2. **Task 2** (Account screen + email) → then **Task 3** (password), **Task 6** (export), **Task 7** (deactivate/delete) in any order (all depend on 1+2); **Task 4** (handle) additionally needs INFRA-3.
3. **Task 8** (Privacy & security) after 1–2; **Task 9** (App passwords) after 8; **Task 15** (Automation label) after 8 + INFRA-3.
4. **Task 11** (Appearance), **Task 13** (External media), **Task 16** (App icon), **Task 17** (Beta features) and **Task 18** (About links) after 10 — all five touch `SettingsRepository`/its consumers, so land them in the order 10 → 11 → 13 → 16 → 17 → 18.
5. **Task 5** (birthdate) and **Task 12** (feed/thread prefs) as soon as INFRA-1 lands.
6. **Task 14** (hub rework) last, after INFRA-2/INFRA-3 and Tasks 8, 10, 15, 16, 17 provide its destinations.

### Total size estimate

- **S (7):** 3, 5, 6, 15, 16, 17, 18.
- **M (8):** 1, 2, 7, 9, 11, 12, 13, 14.
- **L (3):** 4, 8, 10.

Total: 18 tasks (7 S + 8 M + 3 L).

Roughly 6–8 engineer-weeks of focused work excluding the INFRA tracks; Tasks 1+2+3+6+7 form a shippable "account management" milestone in ~1.5 weeks, and Tasks 15+16+17+18 form a small "settings polish" milestone that can land any time after Tasks 8 and 10.

### Risks

- **Gateway proxying of account-management XRPC** (biggest): all `com.atproto.server.*` calls run through nest with a gateway session. Endpoints that demand full-auth scopes (`updateEmail`, `deleteAccount`, `deactivateAccount`, app-password creation) may be rejected the way app-password sessions are upstream ("Bad token scope"). Mitigation: Task 1 centralizes error mapping; verify each endpoint against nest early (a 30-minute smoke test with a real session) before building the dependent UI; degrade rows gracefully.
- **`sync.getRepo` binary response through the generated Kotlin client**: if the generator JSON-decodes CAR bytes, exporting breaks; fix belongs in the Petrel generator (lexicons first), not hand-patched output.
- **SettingsRepository contention**: Tasks 10/11/13/16/17 all edit the same file, and 03-composer adds `postLanguage`/`postLanguageHistory` to it from another area — sequence this area's edits (10 → 11 → 13 → 16 → 17) and coordinate the composer's addition rather than racing it.
- **Legacy pref migration** (owned elsewhere): the one-shot thread-sort (`MOST_LIKED` → `"most-likes"`) and feed-hide seeding of INFRA-1 belongs to 01-infra Task 2. If this area ever re-adds a second migration, users' feeds silently change — the rule is that Tasks 12 and 16/17 read INFRA-1 (or the device-local keys they own) and migrate nothing.
- **App-icon aliases**: a botched `setComponentEnabledSetting` order (disable-then-enable) removes the launcher entry entirely and users cannot reopen the app. Task 16 mandates enable-before-disable and a Robolectric assertion on the resulting states; also re-verify after any `applicationIdSuffix` or manifest-merger change.
- **Account deletion vs MLS state**: deletion must purge per-DID encrypted MLS DBs and the gateway session; missing teardown leaks identities (see `MLSDatabase` singleton isolation note in CLAUDE.md).
- **Per-app locales on API 26–32**: `AppCompatDelegate.setApplicationLocales` needs the AndroidX locale-store service enabled in the manifest; verify activity recreation keeps Compose state.

### Open questions

- **Q1 — Gateway scope per endpoint.** Which of `updateEmail`, `confirmEmail`, `requestEmailUpdate`, `requestPasswordReset`/`resetPassword`, `createAppPassword`/`revokeAppPassword`, `deactivateAccount`, `deleteAccount` does nest actually proxy with sufficient scope? Each unanswered endpoint means its row must degrade gracefully (hidden, or shown with an explanatory error) rather than crash. Resolve with a 30-minute smoke test against a real gateway session before Tasks 2–9 build UI on top.
- **Q2 — `com.atproto.sync.getRepo` binary body.** Does the generated Kotlin client return raw CAR bytes, or does it attempt a JSON decode? If the latter, the fix is in the Petrel generator (lexicons first), not a hand-patched output file; until then Task 6's export button stays behind the same graceful-degradation rule as Q1.
- **Q3 — Bluesky DM data in export/delete.** `chat.bsky.actor.exportAccountData` and `chat.bsky.actor.deleteAccount` only make sense for accounts that ever used Bluesky DMs; Catbird's primary chat is MLS. Decide whether to detect a provisioned DM account (and show the JSONL download / issue the DM-service delete only then) or to omit the Bluesky-DM surface entirely. Until decided, Task 6 ships CAR export only and Task 7 wraps the DM delete in a capability check.
- **Q4 — Beta master switch storage.** Upstream persists it in the server `bskyAppState` preference, which INFRA-1 deliberately keeps as uninterpreted passthrough. Task 17 keeps the switch device-local; revisit only if 01-infra ever chooses to interpret `bskyAppState`, and if so migrate the local key exactly once (as a 01-infra-owned migration, not one here).
