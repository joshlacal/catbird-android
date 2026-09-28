# 09 — Moderation & Labeling

Area: label enforcement (blur / warn / filter / inform), moderation settings surface, muted
words, labeler subscription & per-labeler configuration, hidden posts, thread muting,
mute/block lists, and the report + appeal flows.

Parity target: official Bluesky app at `social-app/` (paths below are relative to
`/Users/joshlacalamito/Developer/Catbird+Petrel/social-app/src`).
Android paths are relative to `/Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird`.

---

## Part 1 — Feature Spec

### M1. Moderation decision model & contexts

**Behavior.** Every post and profile is run through the moderation engine
(`moderatePost` / `moderateProfile` in `@bsky/sdk/moderation`), producing a
`ModerationDecision` from which the UI derives a `ModerationUI` per rendering context:
`contentList` (feed rows), `contentView` (thread anchor), `contentMedia` (images/video/external
embeds), `profileList` (search results, follower lists), `profileView` (profile screen),
`avatar`, `banner`, `displayName`. Each `ModerationUI` carries `filters`, `blurs`, `alerts`,
`informs` (lists of `ModerationCause`) and `noOverride`. Causes include: `label` (with source
labeler/user), `blocking`, `blocked-by`, `block-other`, `muted` (account or list),
`mute-word`, `hidden`, `reply-hidden`.

**Inputs** (`ModerationOpts`): the viewer's DID, moderation prefs (adult content flag, global
label visibilities, per-labeler label visibilities, muted words, hidden post URIs, labeler
DIDs) and interpreted label-value definitions per labeler. When the user has no labelers
configured, the Bluesky app labeler (`moderation.bsky.app`) is used with default prefs
(`state/preferences/moderation-opts.tsx:41-59`).

- Engine port itself is **INFRA-2**; this plan consumes it and owns everything downstream
  (wiring, UI, settings, data). Naming bridge for the Kotlin port (canon in `01-infra.md`):
  `ModerationUI` → `ModerationUi` (flat booleans `filter`/`blur`/`alert`/`inform`/`noOverride`
  plus `primaryCause`, not cause lists); there is **no `ModerationOpts` object** — the engine
  resolves prefs and label definitions itself; `moderatePost(subject: ModerationSubjectPost)`
  / `moderateProfile(...)` take the subject only.
- Acceptance: a post labeled `porn` with global pref `hide` never renders in a feed; with
  `warn` it renders blurred; with `ignore`/`show` it renders normally; negated labels
  (`neg=true`) never count.
- Endpoints/records: labels arrive inline on `app.bsky.feed.defs#postView.labels`,
  `#postView.author.labels`, `app.bsky.actor.defs#profileView*.labels`; prefs from
  `app.bsky.actor.getPreferences`.
- Source: `state/preferences/moderation-opts.tsx`, `lib/moderation.ts`.

### M2. Filter from feeds (`modui.filter`)

**Behavior.** In list contexts (feeds, search, likes/reposts lists, notifications) a post whose
`contentList` UI has non-empty `filters` is removed entirely — no tombstone. Downgraded causes
(originating from embedded/quoted content) drive filtering only, not blurs
(`components/moderation/PostHider.tsx:153-158`). Profiles with `profileList` filters are removed
from people lists/search suggestions.

- Edge cases: filtering never applies to the viewer's own posts; a "muted" filter is ignored
  where the surface deliberately shows muted content (e.g. own profile, thread "show muted
  reply" affordances); `!hide`/`!takedown` labels are hideable offenses that filter with
  `noOverride` (`lib/moderation.ts:47-59`).
- Acceptance: muting an account immediately removes its posts from Following feed without
  refetch (shadow/optimistic via INFRA-4); a post filtered by muted word disappears from feeds
  but is still reachable via direct thread link (thread shows it blurred with "Post Hidden by
  Muted Word").

### M3. Post blur in lists & threads (PostHider)

**Behavior.** When `contentList` (or thread reply context) UI has `blurs`, the post row is
replaced by a one-line hider: circular cause icon (tappable → Moderation Details dialog),
cause name (e.g. "Account Muted", "Adult Content"), and a "Show" affordance which expands the
post inline ("Hide" collapses again). If `noOverride`, the Show affordance is absent. In
threads, non-downgraded *filters* are reinterpreted as blurs (`interpretFilterAsBlur`) so a
feed-filtered post is still reachable but collapsed.

- Source: `components/moderation/PostHider.tsx`.
- Acceptance: tapping the icon opens details; tapping the row toggles reveal with animation;
  reveal state is per-post-instance, not persisted.

### M4. Media/content blur (ContentHider)

**Behavior.** Wraps embeds (images, video, external link cards, quote posts) when
`contentMedia` (or `contentView` for whole-post warnings) has `blurs`. Renders a rounded
banner: cause icon + label name + Show/Hide toggle. Naming rules
(`components/moderation/ContentHider.tsx:89-147`): self-labels from the author are listed by
label name, with `porn`/`sexual` collapsed to "Adult Content", max 2 names, deduped; labeler
labels use the cause description name; account-level causes get "(Account)" suffix. Below the
banner, for labeler-sourced labels, a "Labeled by {source}. Learn more." line opens the
details dialog; "Labeled by the author." for self-labels. `ignoreMute` skips the hider when
the only cause is a mute (`isJustAMute`) so quoted embeds in a muted user's own thread aren't
double-hidden. `noOverride` (e.g. `!hide` label, adult content while disabled) shows the
banner without a Show toggle; tapping opens details instead.

- Acceptance: adult media behind blur reveals on tap only when the label pref permits
  override; the reveal expands with animation and can be re-hidden.

### M5. Alert & inform pills (PostAlerts)

**Behavior.** Labels configured as `warn`-severity but not blurring in the given context
surface as pills under the post header: `alerts` (warning icon, e.g. `!warn`) and `informs`
(informational, smaller). Pills are deduped by cause key `label:{val}:{source}`
(`lib/moderation.ts:28-41`). On the thread anchor of the viewer's **own** post (expanded
view), an extra "+n"/"n labels applied" pill lists all user-facing labels on the post not
already surfaced, opening the Labels-on-me dialog (appeal entry point) — this pill renders
even when nothing else does (`components/moderation/PostAlerts.tsx:44-89`). System labels
(`!`-prefixed) and the viewer's own "bot" self-label are never user-facing
(`lib/moderation.ts:65-74`).

- Acceptance: a `warn` label with `severity=inform` renders an inform pill, not a blur; the
  same label never appears both as pill and blur banner.

### M6. Profile-level moderation

**Behavior.**
- **ScreenHider** (`components/moderation/ScreenHider.tsx`): a profile whose `profileView` UI
  has blurs replaces the whole screen with "Content Warning — this account has been flagged:
  {cause}. Learn More", plus "Go back" and (unless `noOverride`) "Show anyway". Special-case
  `!no-unauthenticated`: title "Sign-in Required" for logged-out viewers.
- **ProfileHeaderAlerts**: alert/inform pills on the profile header from `profileView` causes.
- **LabelsOnMe** on own profile: "n labels have been placed on this account" button → appeal
  dialog (`components/moderation/LabelsOnMe.tsx`).
- Avatar/banner blur via the `avatar`/`banner` context UIs; displayName sanitization.
- Blocked/blocking states: profile still shows header w/ unblock affordances; posts hidden.
- Acceptance: opening a profile the viewer blocked shows the screen normally with "Blocked"
  state on the follow button and their feed replaced by "posts hidden" messaging; a labeler-
  hidden profile shows ScreenHider.

### M7. Moderation details dialog

**Behavior.** Bottom sheet explaining a single `ModerationCause`
(`components/moderation/ModerationDetailsDialog.tsx`,
`lib/moderation/useModerationCauseDescription.ts`): name + description per cause type
("User Blocked", "User Blocking You", "Content Not Available" (block-other), "Account Muted",
"Muted by \"{list}\"", "Post Hidden by Muted Word", "Post Hidden by You", "Reply Hidden by
You/Thread Author", label name + description). For label causes it shows the source labeler
(handle, avatar, link to labeler profile; fallback "an unknown labeler", special-case Bluesky
Moderation Service) and, when the label targets the viewer's own content, an "Appeal" button.
`porn`/`sexual` display as "Adult Content".

### M8. Moderation home screen

**Behavior** (`screens/Moderation/index.tsx`, route `/moderation`). Header "Moderation";
sections:
1. **Moderation tools** nav list: Interaction settings (row → `/moderation/interaction-settings`;
   the screen itself is owned by 03-composer), **Muted words & tags** (opens dialog),
   **Moderation lists**, **Muted accounts**, **Blocked accounts**, Verification settings
   (row → `/moderation/verification-settings`; the screen itself is owned by 05-profiles).
   This plan builds only the nav rows for the two externally-owned screens.
2. **Content filters** card: "Enable adult content" toggle (optimistic, persisted via
   preferences); when enabled, global label preference rows for `porn`, `sexual`,
   `graphic-media`, `nudity`. iOS forces the toggle off (App Store rule) with copy pointing
   at bsky.app — **Android has no such restriction** (`IS_IOS` gate, lines 203-209, 409-428).
   Age-assurance state can force-disable the toggle (M21).
3. **Advanced** card: list of the user's labelers (Bluesky Moderation Service first,
   non-removable; regional authorities marked "required in your region" and non-configurable),
   each row → labeler profile. If subscribed labeler DIDs are absent from `getServices`'
   response (deactivated/takendown), an admonition offers "Remove" to clean them up
   (lines 175-195, 460-483).
- Loading: placeholder list; preferences error: error panel with raw message.
- Endpoints: `app.bsky.actor.getPreferences`/`putPreferences` (INFRA-1),
  `app.bsky.labeler.getServices` (detailed).

### M9. Global label preferences & adult content

**Behavior** (`components/moderation/LabelPreference.tsx`). Each global label row: name +
description (`lib/moderation/useGlobalLabelStrings.ts`: Adult Content/Explicit sexual images;
Sexually Suggestive; Non-sexual Nudity; Graphic Media, with `gore` aliased to Graphic Media)
and a three-way segmented control **Show / Warn / Hide** (`ignore`/`warn`/`hide`), optimistic,
persisted via `putPreferences` content-label prefs with `labelerDid=undefined`. Default is
`warn` when unset. Adult toggle off ⇒ adult label rows are hidden entirely and the engine
forces `hide` for adult labels.

### M10. Labeler subscription management

**Behavior.** Subscribing = adding the labeler DID to the `labelersPref` items in preferences
(SDK `addLabeler`/`removeLabeler`); max **20** labelers (`lib/constants.ts:192`), exceeding
shows "Unable to subscribe … only subscribe to twenty labelers" prompt. Subscription mutation
first prunes invalid labelers: fetch `app.bsky.actor.getProfiles` for current labeler DIDs,
remove any whose profile is missing or lacks `associated.labeler`
(`state/queries/labeler.ts:101-171`). The Bluesky app labeler is always implicitly subscribed
(`isAppLabeler`); regional authorities can't be unsubscribed (M20).
- Acceptance: subscribe/unsubscribe reflects immediately on the labeler page button and the
  Moderation home list; label prefs configured for a labeler persist across unsubscribe.

### M11. Labeler profile page & per-labeler label config

**Behavior** (`screens/Profile/Header/ProfileHeaderLabeler.tsx`,
`screens/Profile/Sections/Labels.tsx`). A profile with `associated.labeler=true` renders the
labeler header variant: avatar/name/handle, description, **Subscribe/Unsubscribe** button,
like button plus a "Liked by N users" **link** that opens the Liked By list screen
(`ProfileLabelerLikedBy`, route `/profile/:name/labeler/liked-by`,
`screens/Profile/ProfileLabelerLikedBy.tsx` → `components/LikedByList.tsx`: an infinite
`app.bsky.feed.getLikes` list over the record uri
`at://{did}/app.bsky.labeler.service/self`, rendered as profile cards with follow buttons),
report labeler option; and a **Labels** tab:
info copy, then one `LabelerLabelPreference` row per configurable label value from
`policies.labelValues` (deduped, resolved via `labelValueDefinitions` overrides then global
definitions, non-`configurable` dropped). Row logic (`LabelPreference.tsx:174-307`):
  - default value: per-labeler saved pref → label's `defaultSetting` → `warn`;
  - `warn` option hidden when `blurs=none && severity=none`;
  - `adult`-flagged labels are locked to Hide while adult content is disabled ("Adult content
    is disabled.");
  - globally-defined values (no `definedBy`) show "Configured in moderation settings." and are
    read-only here;
  - all rows disabled unless subscribed ("Subscribe to @handle to use these labels:").
- Empty state: "This labeler hasn't declared what labels it publishes, and may not be active."
- Blocking note: "Blocking does not prevent this labeler from placing labels on your account."
- Endpoint: `app.bsky.labeler.getServices` `detailed=true`; per-labeler prefs via
  `putPreferences` content-label pref with `labelerDid` set.

### M12. Label definitions ingestion

**Behavior.** On session start / preferences change, fetch detailed labeler views for all
subscribed labeler DIDs, interpret their `labelValueDefinitions`
(blurs: content/media/none; severity: alert/inform/none; defaultSetting; adultOnly flag;
localized name+description with locale fallback) into the defs map consumed by the engine and
by all label-name rendering (`state/preferences/label-defs.tsx`, SDK
`interpretLabelValueDefinitions`). Cache: persisted query, ~1 min stale
(`state/queries/labeler.ts:66-81`).

### M13. Muted words & tags

**Behavior** (`components/dialogs/MutedWords.tsx`). Dialog with:
- **Add form**: text field (sanitized: trim, strip leading `#`; SDK
  `sanitizeMutedWordValue`), Duration radio (Forever / 24 hours / 7 days / 30 days →
  `expiresAt` datetime or absent), "Mute in" radio (Text & tags → targets `[tag, content]` /
  Tags only → `[tag]`), Options checkbox "Exclude users you follow" (`actorTarget:
  exclude-following` vs `all`). Validation error "Please enter a valid word, tag, or phrase to
  mute" on empty sanitized value.
- **List**: reverse-chronological rows "{value} in text & tags|tags", sub-line with
  "Expires {relative}" / "Expired · Renew ▾ (24h/7d/30d/Forever)" / "Excludes users you
  follow", remove button with confirm prompt. Empty: "You haven't muted any words or tags
  yet"; load error panel.
- **Record**: `app.bsky.actor.defs#mutedWordsPref` items
  `{id?, value, targets, actorTarget, expiresAt}` via `putPreferences` (INFRA-1 owns the
  mutation plumbing).
- **Enforcement** (engine, INFRA-2 seam): a non-expired muted word filters+blurs posts whose
  text tokens, rich-text tag facets, outline tags, or embedded alt text match
  (case-insensitive; word-boundary tokenization with punctuation/apostrophe handling; single
  `#` prefix ignored); `actorTarget=exclude-following` skips authors the viewer follows;
  applies to the post and to quoted embeds; cause type `mute-word` ("Post Hidden by Muted
  Word"). Never applies to the viewer's own posts.

### M14. Hidden posts

**Behavior.** Post overflow menu "Hide post for me" adds the post URI to hidden posts;
`hidden` cause filters it from feeds and collapses it in threads ("Post Hidden by You",
override allowed); "Show anyway"/unhide reverses. social-app stores this device-locally
(`state/preferences/hidden-posts.tsx` with a TODO to move server-side); the lexicon now has
`app.bsky.actor.defs#hiddenPostsPref`, and INFRA-1 syncs it server-side — Android should use
the synced pref. Reply-hiding by thread authors (`reply-hidden` cause, threadgate) renders
"Reply Hidden by Thread Author" — thread area owns the write path; enforcement is here.

### M15. Muted accounts & thread muting

**Behavior.** Muted accounts screen (`view/screens/ModerationMutedAccounts.tsx`,
`state/queries/my-muted-accounts.ts`): infinite list from `app.bsky.graph.getMutes`, profile
rows with unmute affordance, explanatory header ("Muted accounts have their posts removed from
your feed and from your notifications. Mutes are completely private."). Mute/unmute via
`app.bsky.graph.muteActor`/`unmuteActor` (profile + post overflow menus). Thread muting: post
menu "Mute thread" → `app.bsky.graph.muteThread` (root URI), suppresses notifications for the
thread; "Unmute thread" reverses. Mutes are private (not records).

### M16. Blocked accounts

**Behavior.** Blocked accounts screen from `app.bsky.graph.getBlocks`; block = create
`app.bsky.graph.block` record, unblock = delete it (URI from `viewer.blocking`). Header copy
notes blocked accounts can't reply in your threads, mention you, or otherwise interact, and
that blocks are public. Block dialog (`components/moderation/BlockDialog.tsx`) offers
Block + optional Report. Blocking forces filter/blur of their content everywhere (`blocking`,
`blocked-by`, `block-other` causes) with `noOverride` in feeds.

### M17. Moderation lists

**Behavior.** `/moderation/modlists` lists the user's lists with `purpose =
app.bsky.graph.defs#modlist` (`view/screens/ModerationModlists.tsx`); list pages allow
Mute list (`app.bsky.graph.muteActorList` / `unmuteActorList`) and Block list (create/delete
`app.bsky.graph.listblock` record). Engine treats list mutes/blocks as `muted`/`blocking`
causes with the list as source ("Muted by \"{name}\"", "User Blocked by \"{name}\"").
(List CRUD itself belongs to the lists area — this plan covers the moderation screen entry,
subscribe actions, and cause rendering.)

### M18. Report flow (Ozone taxonomy)

**Behavior** (`components/moderation/ReportDialog/`). A 4-step wizard:
1. **Category**: Misleading / Adult content / Harassment or hate / Violence / Child safety /
   Self-harm or dangerous behaviors / Breaking site rules / Other (with descriptions,
   `utils/useReportOptions.ts`). Choosing "Other" skips step 2.
2. **Option**: granular `tools.ozone.report.defs#reason*` values per category (full lists in
   `useReportOptions.ts`).
   - **NCII special flow**: selecting "Non-consensual intimate imagery" asks "Are you the
     person depicted (or their authorized representative)?" — Yes → redirect to external form
     `https://forms.bsky.app/f/ncii` (no in-app submit); No → continue in-app
     (`state.ts:38-45,125-158`).
3. **Labeler selection**: labelers eligible = subscribed labelers whose `reasonTypes` (if
   declared) include the chosen reason (new or legacy-mapped), whose `subjectTypes` include
   the subject kind, and whose `subjectCollections` (if declared) include the record NSID.
   Child-safety CSAM/groom/other + extremist content reasons, and convo/message/status
   subjects, go **only** to Bluesky (`const.ts:163-189`). Auto-selected when only one.
4. **Submit**: optional free-text details (auto-open for "…Other" reasons, ≤300 chars);
   posts with video offer opt-in "include how far you watched" (`modTool.meta
   .videoTimestampSeconds`, Bluesky labeler only) with `modTool.name =
   bsky-app/android/{applicationId}`. If the labeler declares `reasonTypes` without the new
   reason but with the mapped legacy reason, send the legacy
   `com.atproto.moderation.defs#reason*` instead (`NEW_TO_OLD_REASONS_MAP`, `action.ts:44-59`).
   Call `com.atproto.moderation.createReport` with subject `com.atproto.repo.strongRef`
   (post/list/feed/starterPack/status) or `com.atproto.admin.defs#repoRef` (account) or chat
   refs (`chat.bsky.convo.defs#messageRef` / `#convoRef`), **proxied to the selected labeler**
   via header `atproto-proxy: {labelerDid}#atproto_labeler` (`action.ts:143-150`).
- Subjects supported: account, post, list, feed generator, starter pack, status, Bluesky DM
  convo/message (`types.ts`). Catbird's MLS chat has no ATProto report path — unchanged.
- Errors: submission failure surfaces inline error; success shows toast + optional
  post-report follow-up (e.g. block prompt from BlockDialog).

### M19. Labels on me & appeals

**Behavior** (`components/moderation/LabelsOnMeDialog.tsx`, `AppealForm.tsx`). From the "+n
labels" pill (M5) or profile "Labels on your account": a dialog listing each label (name,
description, source labeler link, "Expires in …" when `exp` set); self-labels marked "This
label was applied by you" (not appealable); account-level labels shown on post contexts get a
callout. **Appeal** opens a text form; submit = `com.atproto.moderation.createReport` with
`reasonType = tools.ozone.report.defs#reasonAppeal`, `reason` = text, subject = the labeled
record (strongRef) or account (repoRef), proxied to `{label.src}#atproto_labeler`. Server
`AlreadyAppealed` error is surfaced as "You have already appealed this label."

### M20. Regional moderation authorities

**Behavior** (`state/session/additional-moderation-authorities.ts`). A hardcoded
country→labeler-DID map (BR, DE, RU, GB, AU, TR, JP, ES, PK, IN, EU members). Based on device
region, these labelers are force-appended to the label-consumer set (sent in
`atproto-accept-labelers` header / merged into moderation opts), marked non-configurable in
the UI ("required in your region" notice on Moderation home), and excluded from the
"unavailable labelers" cleanup.

### M21. Age assurance (deferred)

**Behavior** (`src/ageAssurance/`). Region-dependent access states (`Access.Full` vs
restricted) computed from declared birthdate + server age-assurance status
(`app.bsky.ageassurance.*` endpoints); when restricted: adult content force-disabled, the
Content filters card hidden, an admonition explains why, and under-18 declared users see a
birthdate-edit tip. **Recommendation: defer to a follow-up task** — it requires the
age-assurance lexicon flows and regional gating; the moderation surface only needs a
pluggable `AgeAssuranceGate` interface so the card can be disabled later without rework.

### M22. Out-of-scope notes

Composer self-labeling (adult-content self labels on new posts) → composer area.
Post-interaction settings (threadgate defaults) → thread/composer area. Verification
settings → profile area. This plan builds the Moderation home entries that link to them.

---

## Part 2 — Gap Table

| # | Feature | Android status | Android reference |
|---|---------|----------------|-------------------|
| M1 | Moderation decision engine w/ contexts, causes, labeler prefs | **Absent** (INFRA-2 will provide; today only a naive label→visibility map exists, unused) | `app/src/main/kotlin/blue/catbird/services/moderation/ContentFilterService.kt` (dead code), `domain/model/ModerationModels.kt` |
| M2 | Filter labeled/muted/blocked posts from feeds | **Absent** — labels parsed to `List<String>` and never enforced; `FeedTuner.TunerSettings` has muted/blocked/hidden sets but nothing populates them | `data/repository/FeedRepository.kt:693`, `services/feed/FeedTuner.kt:29`, `feature/home/FeedViewModel.kt` |
| M3 | PostHider blur row in feeds/threads | **Absent** | `ui/components/PostCard.kt` (no label handling at all) |
| M4 | ContentHider media blur | **Absent** | `ui/components/PostCard.kt`, `ui/components/EmbeddedPostCard.kt` |
| M5 | Alert/inform label pills, "+n labels on your post" | **Absent** | — |
| M6 | Profile ScreenHider / header alerts / avatar blur | **Absent** — ProfileViewModel tracks `isBlocked` only for the block button | `feature/profile/ProfileViewModel.kt:229`, `feature/profile/ProfileScreen.kt` |
| M7 | Moderation details dialog | **Absent** | — |
| M8 | Moderation home screen | **Partial** — only a Muted/Blocked two-tab screen at `settings/moderation`; no muted words, mod lists, labelers, content-filter section | `feature/settings/ModerationSettingsScreen.kt`, `navigation/Routes.kt:38` |
| M9 | Global label prefs + adult toggle (server-synced) | **Partial** — Hide/Warn/Show UI exists but device-local SharedPreferences, wrong label set (nsfl, dmca-violation, spoiler…), never enforced, not synced | `feature/settings/ContentMediaSettingsScreen.kt`, `ContentMediaSettingsViewModel.kt`, `data/settings/SettingsRepository.kt:98-116` |
| M10 | Labeler subscribe/unsubscribe, max 20, invalid cleanup | **Absent** | — |
| M11 | Labeler profile page + per-labeler label config + labeler "Liked by" list | **Absent** — ProfileScreen has no labeler variant; `getLikes` is wired but only for posts | `feature/profile/ProfileScreen.kt`, `data/repository/ThreadRepository.kt:107` |
| M12 | Label definitions ingestion (`getServices` detailed) | **Absent** (lexicon client exists, unused) | `Petrel/kotlin/.../AppBskyLabelerGetServices.kt` |
| M13 | Muted words CRUD + enforcement | **Absent** — only an unused `MutedWord` data class | `domain/model/ModerationModels.kt:76-84` |
| M14 | Hidden posts | **Absent** — `TunerSettings.hiddenPosts` exists, never populated | `services/feed/FeedTuner.kt` |
| M15 | Muted accounts list; mute/unmute; thread mute | **Partial** — muted list w/ pagination + unmute works (raw JSON parsing); no mute entry points on posts, no thread muting | `feature/settings/ModerationSettingsScreen.kt`, `data/repository/ModerationRepository.kt:75-133` (bypasses typed client) |
| M16 | Blocked accounts; block/unblock | **Partial** — blocked list + block/unblock via raw `createRecord` JSON; no block dialog w/ report, no block-cause enforcement | `data/repository/ModerationRepository.kt:91`, `data/repository/ProfileRepository.kt:297` |
| M17 | Moderation lists screen + list mute/block causes | **Absent** — ListRepository exists but no modlist purpose filter, no mute/block-list actions | `data/repository/ListRepository.kt`, `feature/lists/` |
| M18 | Report flow: Ozone taxonomy, labeler routing, NCII | **Partial** — flat 6-reason legacy sheet, always to default service (no proxy routing, no categories, no labeler choice) | `feature/moderation/ReportSheet.kt`, `ReportViewModel.kt`, `ModerationRepository.kt:41-73` (raw JSON) |
| M19 | Labels-on-me + appeal | **Absent** | — |
| M20 | Regional moderation authorities | **Absent** | — |
| M21 | Age assurance gating | **Absent** (deferred; gate interface only) | — |

---

## Part 3 — Implementation Plan

**Goal.** Full parity moderation: labels actually enforced (filter/blur/alert/inform) across
feed, thread, profile, search, and notifications; server-synced label & muted-word
preferences; labeler subscription and per-labeler configuration; hidden posts and thread
muting; the granular Ozone report wizard with report-to-labeler routing; and the appeal flow —
while preserving Catbird-specific MLS chat and nest-gateway auth untouched.

**Architecture.** All moderation decisions flow through INFRA-2's `ModerationEngine`
(`services/moderation/ModerationEngine.kt`, 01 Task 5), which resolves its own inputs from
INFRA-1's `PreferencesRepository` and from `LabelerDefinitionsRepository`
(`services/moderation/LabelerDefinitionsRepository.kt`, 01 Task 4 — the **only** labeler-
definitions cache; this plan adds no second one and no second Room table for it). This plan
adds a `ModerationStateProvider` that exposes a *recompute signal* (preferences + label defs +
current account revision) and a `PostModerationMapper` that adapts domain models into
`ModerationSubjectPost` / `ModerationSubjectProfile` and precomputes the per-context
`ModerationUi`s. Rendering reuses the shared composables at `ui/moderation/` — `ContentHider`,
`PostAlerts`, `ScreenHider`, `ModerationDetailsSheet`, created by 01 Task 6 — and adds only
what 01 does not ship: `PostHider`, the "+n labels applied" pill, and `ModerationCauseStrings`.
Labeler subscription management and the labeler view-model layer (`LabelerSubscriptionService`,
`LabelerViewMapper`), plus reports and graph actions in a typed-client `ModerationRepository`,
are owned here.

**Tech Stack.** Kotlin 2.x, Jetpack Compose + Material 3 (adaptive), Hilt, petrel-kotlin typed
client, Timber, WorkManager (none new), JUnit4 + MockK + Robolectric, Compose UI tests. **No
new Room entities** — the labeler-definitions cache is 01 Task 4's
`LabelerDefsCacheEntity`.

**Spec.** Part 1 of this document (M1–M22).

**Global Constraints.** Kotlin 2.x, 4-space indent, `kotlin.code.style=official`; Compose M3 +
adaptive; Hilt DI; persistence only through stores 01 already owns (no new Room entities in
this area); petrel-kotlin typed client (no raw `performRequest<JsonElement>` except where a
per-call proxy header requires the escape hatch documented in Task 1); Timber logging;
minSdk 26; Conventional Commits sealed via jj (`feat(moderation): …`); never remove MLS chat
or nest gateway code paths. **`01-infra.md` is normative**: consume its types by their exact
names and never re-declare a shared moderation/preferences type in this area.

**INFRA interfaces consumed.** `01-infra.md` is the single normative source for every signature
below; they are reproduced verbatim for reading convenience only. Do **not** re-declare these
types in this area's code, and if 01 changes a name, follow 01.

```kotlin
// ── INFRA-1 — data/prefs/ (01 Tasks 1-2) ────────────────────────────────────────────────
@Singleton
class PreferencesRepository {
    val preferences: StateFlow<BskyPreferences>          // NON-NULL; LOGGED_OUT_DEFAULTS until loaded
    suspend fun refresh(): Result<BskyPreferences>
    suspend fun setAdultContentEnabled(enabled: Boolean): Result<Unit>
    suspend fun setContentLabelPref(label: String, pref: LabelPreference, labelerDid: String?): Result<Unit>
    suspend fun upsertMutedWords(words: List<MutedWord>): Result<Unit>
    suspend fun updateMutedWord(word: MutedWord): Result<Unit>
    suspend fun removeMutedWords(words: List<MutedWord>): Result<Unit>   // plural
    suspend fun hidePost(uri: String): Result<Unit>
    suspend fun unhidePost(uri: String): Result<Unit>
    suspend fun addLabeler(did: String): Result<Unit>    // IllegalStateException("Max 20 labelers") at cap
    suspend fun removeLabeler(did: String): Result<Unit> // singular
    suspend fun setVerificationHideBadges(hide: Boolean): Result<Unit>
    // + saved-feed / feed-view / thread-view / interests / birthDate mutators owned by other areas
}
enum class LabelPreference { IGNORE, WARN, HIDE }        // wire "ignore"/"warn"/"hide"
data class MutedWord(
    val id: String?, val value: String, val targets: Set<MutedWordTarget>,
    val actorTarget: String?, val expiresAt: Instant?,
)
enum class MutedWordTarget { CONTENT, TAG }
data class ModerationPrefs(
    val adultContentEnabled: Boolean,
    val labels: Map<String, LabelPreference>,                     // global
    val labelersPrefs: Map<String, Map<String, LabelPreference>>, // labelerDid -> label -> pref
    val labelers: List<String>,                                   // subscribed labeler DIDs
    val mutedWords: List<MutedWord>,
    val hiddenPosts: Set<String>,
)
data class BskyPreferences(
    val moderationPrefs: ModerationPrefs, /* + savedFeeds, feedViewPrefs, threadViewPrefs,
    interests, birthDate, verificationHideBadges, postInteractionSettings, passthrough */
)
```

There are **no per-field accessor methods** on `PreferencesRepository`: consumers derive what
they need with `preferences.map { it.moderationPrefs.… }.distinctUntilChanged()`.

```kotlin
// ── INFRA-2 — services/moderation/ (01 Tasks 4-6) ───────────────────────────────────────
enum class LabelBlurs { CONTENT, MEDIA, NONE }
enum class LabelSeverity { ALERT, INFORM, NONE }
data class InterpretedLabelDefinition(
    val identifier: String, val blurs: LabelBlurs, val severity: LabelSeverity,
    val defaultSetting: LabelPreference, val adultOnly: Boolean,
    val configurable: Boolean, val localizedName: String?, val localizedDescription: String?,
    val definedBy: String?,                              // labeler DID; null = global/bundled
)
object GlobalLabels { val DEFS: Map<String, InterpretedLabelDefinition> }
const val BSKY_MODERATION_DID = "did:plc:ar7c4by46qjdydhdevvrndac"

@Singleton
class LabelerDefinitionsRepository {                     // the ONLY labeler-definitions cache
    val labelDefs: StateFlow<Map<String, Map<String, InterpretedLabelDefinition>>>
    val labelers: StateFlow<List<AppBskyLabelerDefsLabelerViewDetailed>>
    suspend fun refresh(): Result<Unit>
    fun acceptLabelersHeaderValue(): String
}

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
data class ModerationUi(                                  // flat booleans, NOT cause lists
    val filter: Boolean, val blur: Boolean, val alert: Boolean, val inform: Boolean,
    val noOverride: Boolean, val primaryCause: ModerationCause?,
)
class ModerationDecision {
    fun ui(context: ModerationContext): ModerationUi
    val allCauses: List<ModerationCause>
}
data class ModerationSubjectPost(
    val uri: String, val authorDid: String, val text: String, val tags: List<String>,
    val altTexts: List<String>, val labels: List<ComAtprotoLabelDefsLabel>,
    val authorLabels: List<ComAtprotoLabelDefsLabel>, val authorViewer: ViewerRelation?,
    val embedAuthorDid: String?,
)
data class ViewerRelation(val muted: Boolean, val mutedByList: Boolean, val blocking: String?, val blockedBy: Boolean, val following: String?)
@Singleton
class ModerationEngine {                                  // resolves prefs + defs internally
    fun moderatePost(subject: ModerationSubjectPost): ModerationDecision
    fun moderateProfile(subject: ModerationSubjectProfile): ModerationDecision
    fun moderateNotification(subject: ModerationSubjectNotification): ModerationDecision   // signature per 01-infra
    fun moderateFeedGenerator(subject: ModerationSubjectFeedGenerator): ModerationDecision // signature per 01-infra
    fun moderateUserList(subject: ModerationSubjectUserList): ModerationDecision           // signature per 01-infra
}
object MutedWordMatcher {                                 // 01 Task 5 owns the implementation
    fun matches(words: List<MutedWord>, text: String, tags: List<String>, altTexts: List<String>,
                authorFollowed: Boolean, now: Instant): MutedWord?
}
// Shared composables — ui/moderation/ (01 Task 6). This plan CONSUMES them; it does not create them.
@Composable fun ContentHider(modui: ModerationUi, modifier: Modifier = Modifier, onShowDetails: () -> Unit = {}, content: @Composable () -> Unit)
@Composable fun PostAlerts(causes: List<ModerationCause>, modifier: Modifier = Modifier)
@Composable fun ScreenHider(modui: ModerationUi, onBack: () -> Unit, content: @Composable () -> Unit)
@Composable fun ModerationDetailsSheet(/* per 01 Task 6 */)
```

Note the engine takes **no `ModerationOpts` parameter** — it reads `PreferencesRepository`,
`LabelerDefinitionsRepository` and `AuthRepository` itself. There is therefore no
`ModerationOpts` type in this plan; what this area needs is a *recompute signal* (Task 3).

```kotlin
// ── INFRA-3 / INFRA-4 (01 Tasks 8-9) ────────────────────────────────────────────────────
@Singleton class ProfileShadowManager {                   // ALL profile-level shadows live here
    val revision: StateFlow<Long>
    fun shadow(did: String): ProfileShadow?
    fun update(did: String, transform: (ProfileShadow) -> ProfileShadow)
    val filteredAuthorDids: StateFlow<Set<String>>
    fun clearAll()
}
data class ProfileShadow(val followingUri: ShadowUri? = null, val muted: Boolean? = null, val blockingUri: ShadowUri? = null)
sealed interface ShadowUri { data object Pending : ShadowUri; data class Set(val uri: String) : ShadowUri; data object Cleared : ShadowUri }
@Singleton class PostShadowManager {                      // post-level only; NO profile methods
    val revision: StateFlow<Long>
    fun update(uri: String, transform: (PostShadow) -> PostShadow)
    fun mergeInto(post: FeedPost): FeedPost?
    fun clearAll()
}
@Singleton class AccountManager { val currentDid: StateFlow<String?> /* + accounts, setCurrent, removeAccount */ }
```

---

### Task 1: Moderation data layer v2 — typed client migration + rich label model

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ModerationRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/ModerationModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/FeedModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ProfileRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/SearchRepository.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ListRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/ModerationRepositoryTest.kt`

**Interfaces:**
- Consumes: `ATProtoClient` typed extensions (`atProtoClient.app.bsky.graph.getMutes`,
  `.getBlocks`, `.muteActor`, `.unmuteActor`, `.muteThread`, `.unmuteThread`,
  `atProtoClient.com.atproto.repo.createRecord/deleteRecord`,
  `atProtoClient.com.atproto.moderation.createReport`), `NetworkService.performRequest`
  (proxy-header escape hatch only).
- Produces:

```kotlin
interface ModerationRepository {
    suspend fun createReport(
        reasonType: ComAtprotoModerationDefsReasonType,
        subject: ReportSubject,
        reason: String?,
        labelerDid: String?,                 // null = session default service
        modToolMeta: ReportModToolMeta?,     // video timestamp opt-in
    ): Result<Unit>
    suspend fun getMutedAccounts(cursor: String?): Result<ProfilePage>
    suspend fun getBlockedAccounts(cursor: String?): Result<ProfilePage>
    suspend fun muteActor(did: String): Result<Unit>
    suspend fun unmuteActor(did: String): Result<Unit>
    suspend fun blockActor(did: String): Result<String>          // returns block record URI
    suspend fun unblockActor(blockUri: String): Result<Unit>
    suspend fun muteThread(rootUri: String): Result<Unit>
    suspend fun unmuteThread(rootUri: String): Result<Unit>
    suspend fun muteActorList(listUri: String): Result<Unit>
    suspend fun unmuteActorList(listUri: String): Result<Unit>
    suspend fun blockList(listUri: String): Result<String>       // listblock record URI
    suspend fun unblockList(listblockUri: String): Result<Unit>
}
sealed class ReportSubject {
    data class Post(val uri: String, val cid: String) : ReportSubject()
    data class Account(val did: String) : ReportSubject()
    data class Record(val uri: String, val cid: String) : ReportSubject()   // list/feedgen/starterpack
    data class ConvoMessage(val convoId: String, val messageId: String, val senderDid: String) : ReportSubject()
}
data class ReportModToolMeta(val videoTimestampSeconds: Int)
```

- Domain label model replacing `labels: List<String>` (this is what 01 Task 5 anticipates when
  it says "extend `FeedPost` to carry full label objects + viewer relation"; `LabelValue`
  converts 1:1 to `ComAtprotoLabelDefsLabel` and `AuthorModerationState` converts to INFRA-2's
  `ViewerRelation` in Task 3's mapper):

```kotlin
data class LabelValue(
    val value: String, val src: String, val uri: String, val cid: String? = null,
    val cts: String, val exp: String? = null, val neg: Boolean = false,
)   // `cid` present => the label targets a record; absent => it targets the account (uri is a did)
data class AuthorModerationState(
    val muted: Boolean, val mutedByListUri: String?, val mutedByListName: String?,
    val blockedBy: Boolean, val blockingUri: String?,
    val blockingByListUri: String?, val followingUri: String?,
    val labels: List<LabelValue>,
)
```

**Depends on:** none (foundation; INFRA-1/2 not required to compile).
**Size:** M

- [ ] Replace `Label` in `ModerationModels.kt` with `LabelValue` (add `exp`, default
      `neg=false`) and add `AuthorModerationState`; delete `LabelPreferences.defaults` map's
      obsolete entries only after Task 6 flips the settings screen (keep class until then,
      annotated `@Deprecated("Replaced by INFRA-1 BskyPreferences", level = DeprecationLevel.WARNING)`).
- [ ] Change `FeedPost.labels` to `List<LabelValue>` and add `val authorModeration:
      AuthorModerationState`; update `FeedAuthor` mapping in `FeedRepository.kt:693` to map
      the full `ComAtprotoLabelDefsLabel` (`val, src, uri, cid, cts, exp, neg`) and the
      `viewer` state (`muted, mutedByList, blockedBy, blocking, blockingByList, following`) from the
      typed `AppBskyActorDefsProfileViewBasic`. Apply the same mapping in
      `SearchRepository.kt:246`, `ListRepository.kt:285` (stop emitting `emptyList()`), and
      `ProfileRepository.kt:618-681` (replace `jsonArray` hand-parsing with the typed profile
      response fields — this is the raw-JSON migration fold-in for ProfileRepository's label
      path).
- [ ] Rewrite `ModerationRepositoryImpl` on the typed client:

```kotlin
override suspend fun getMutedAccounts(cursor: String?): Result<ProfilePage> = runCatching {
    val res = atProtoClient.app.bsky.graph.getMutes(
        AppBskyGraphGetMutesParameters(limit = 50, cursor = cursor)
    ).data ?: error("Empty mutes response")
    ProfilePage(
        profiles = res.mutes.map { it.toModerationProfile() },
        cursor = res.cursor,
    )
}
```

      and analogous `getBlocks`, `muteActor`, `unmuteActor`, `muteThread`, `unmuteThread`,
      `muteActorList`, `unmuteActorList`. `blockActor` creates an `app.bsky.graph.block`
      record via `atProtoClient.com.atproto.repo.createRecord` (collection
      `"app.bsky.graph.block"`, record `{subject: did, createdAt}`) returning the record URI;
      `blockList` same with `app.bsky.graph.listblock`. Move `ProfileRepository`'s hand-built
      block JSON (`ProfileRepository.kt:297`) to delegate to these.
- [ ] `createReport`: build the typed `ComAtprotoModerationCreateReportInput` (subject union:
      `com.atproto.repo.strongRef` for Post/Record, `com.atproto.admin.defs#repoRef` for
      Account, chat `messageRef` for ConvoMessage). When `labelerDid != null`, the generated
      extension cannot add a per-call header, so serialize the typed input with
      `Json.encodeToString(input)` and call
      `networkService.performRequest<ComAtprotoModerationCreateReportOutput>(method = "POST",
      endpoint = "com.atproto.moderation.createReport", body = body, headers = mapOf(
      "Content-Type" to "application/json", "atproto-proxy" to "$labelerDid#atproto_labeler"))`
      — typed models both directions; only transport is manual. Add a `// PETREL-TODO` comment
      referencing the open question about per-call headers in codegen.
- [ ] Write `ModerationRepositoryTest.kt` (JUnit4 + MockK) covering: typed mute pagination
      mapping, block record round-trip, and proxy header emission:

```kotlin
@Test
fun `createReport to labeler sets atproto-proxy header`() = runTest {
    val headerSlot = slot<Map<String, String>>()
    coEvery {
        networkService.performRequest<ComAtprotoModerationCreateReportOutput>(
            method = "POST", endpoint = "com.atproto.moderation.createReport",
            body = any(), headers = capture(headerSlot)
        )
    } returns ATProtoResponse(200, mockk(relaxed = true))

    repo.createReport(
        reasonType = ComAtprotoModerationDefsReasonType.TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL,
        subject = ReportSubject.Post("at://did:plc:a/app.bsky.feed.post/1", "bafy..."),
        reason = null,
        labelerDid = "did:plc:labeler",
        modToolMeta = null,
    ).getOrThrow()

    assertEquals("did:plc:labeler#atproto_labeler", headerSlot.captured["atproto-proxy"])
}
```

- [ ] `./gradlew :app:testDebugUnitTest` green; `:app:assembleDebug` green (all `labels`
      consumers updated in the same change).

---

### Task 2: Labeler subscription service + labeler view layer

The labeler-definitions cache (Room entity, `getServices` fetch, interpretation, per-DID
`InterpretedLabelDefinition` map, accept-labelers header) is **01 Task 4's
`LabelerDefinitionsRepository`** and is not rebuilt here. This task adds only what 01 does not
ship: subscription management with social-app's pruning rules, the regional-authority table,
and a UI/reporting-shaped view model over 01's raw `AppBskyLabelerDefsLabelerViewDetailed`
list.

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/LabelerSubscriptionService.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/LabelerViewMapper.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/RegionalModerationAuthorities.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/moderation/LabelerDefinitionsRepository.kt` (additive only: include regional DIDs in the fetch set; add `suspend fun fetchLabeler(did: String)` for arbitrary/unsubscribed DIDs)
- Modify: `app/src/main/kotlin/blue/catbird/di/ModerationModule.kt`
- Test: `app/src/test/kotlin/blue/catbird/services/moderation/LabelerSubscriptionServiceTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/services/moderation/RegionalModerationAuthoritiesTest.kt`

**Interfaces:**
- Consumes: 01 Task 4 `LabelerDefinitionsRepository` (`labelers`, `labelDefs`, `refresh()`,
  `BSKY_MODERATION_DID`), 01 Task 2 `PreferencesRepository`
  (`preferences.map { it.moderationPrefs.labelers }`, `addLabeler(did)`, `removeLabeler(did)`),
  `atProtoClient.app.bsky.actor.getProfiles`.
- Produces:

```kotlin
data class LabelerView(
    val uri: String, val did: String, val handle: String, val displayName: String?,
    val description: String?, val avatarUrl: String?, val likeCount: Int, val likeUri: String?,
    val labelValues: List<String>, val definitions: List<InterpretedLabelDefinition>,
    val reasonTypes: List<ComAtprotoModerationDefsReasonType>?,
    val subjectTypes: List<ComAtprotoModerationDefsSubjectType>?,
    val subjectCollections: List<String>?,
    val isAppLabeler: Boolean, val isRegionallyMandated: Boolean,
)
object LabelerViewMapper {
    /** Detailed view + 01's interpreted defs for that DID -> UI/report model. */
    fun map(
        view: AppBskyLabelerDefsLabelerViewDetailed,
        defs: Map<String, InterpretedLabelDefinition>,
        regionalDids: Set<String>,
    ): LabelerView
}
@Singleton
class LabelerSubscriptionService @Inject constructor(
    private val definitionsRepository: LabelerDefinitionsRepository,
    private val preferencesRepository: PreferencesRepository,
    private val atProtoClient: ATProtoClient,
) {
    /** All effective labelers (subscribed ∪ Bluesky ∪ regional), mapped, cache-first. */
    val myLabelers: StateFlow<List<LabelerView>>
    suspend fun getLabeler(did: String): Result<LabelerView>   // works for unsubscribed DIDs
    suspend fun subscribe(did: String): Result<Unit>           // MaxLabelersException at the cap
    suspend fun unsubscribe(did: String): Result<Unit>
    suspend fun removeUnavailable(dids: List<String>): Result<Unit>
}
class MaxLabelersException : Exception("MAX_LABELERS")
object RegionalModerationAuthorities {
    fun forCountry(iso2: String): List<String>   // table from additional-moderation-authorities.ts
    fun current(context: Context): List<String>  // device region (Locale/telephony); no geolocation service
    fun isNonConfigurable(did: String): Boolean  // true for regional DIDs and BSKY_MODERATION_DID
}
```

**Depends on:** Task 1, 01 Task 2 (PreferencesRepository), 01 Task 4 (LabelerDefinitionsRepository).
**Size:** M

- [ ] `RegionalModerationAuthorities.forCountry` — port the full table (BR, DE, RU, GB, AU,
      TR, JP, ES, PK, IN, plus EU members → EU labeler; DE and ES also get their national
      labeler) from `state/session/additional-moderation-authorities.ts`. `current(context)`
      resolves the region from `TelephonyManager.networkCountryIso` falling back to
      `Locale.getDefault().country` — 01 Task 4 explicitly defers geolocation, and the
      geolocation dialog/service itself is deferred in 13-shell; this static device-region
      table is the v1 behavior and is documented as such in the Risks section.
- [ ] Additive change in `LabelerDefinitionsRepository` (01 Task 4): its fetch set becomes
      `setOf(BSKY_MODERATION_DID) + subscribed + RegionalModerationAuthorities.current(context)`,
      and it gains `suspend fun fetchLabeler(did: String): Result<AppBskyLabelerDefsLabelerViewDetailed>`
      (single-DID `getServices(dids = listOf(did), detailed = true)`, not cached into
      `labelDefs` unless the DID is in the effective set) so the labeler profile page (Task 9)
      can render a labeler the viewer has not subscribed to. No new Room table, no second
      interpretation path.
- [ ] `LabelerViewMapper.map`: unwrap `creator` (did/handle/displayName/avatar/description),
      `likeCount`, `viewer?.like` → `likeUri`, `policies.labelValues` (deduped),
      `policies.labelValueDefinitions` resolved through the `defs` map 01 already interpreted
      (never re-interpret here), `reasonTypes`/`subjectTypes`/`subjectCollections` passed
      through for the report wizard, `isAppLabeler = did == BSKY_MODERATION_DID`,
      `isRegionallyMandated = did in regionalDids`.
- [ ] `myLabelers` = `combine(definitionsRepository.labelers, definitionsRepository.labelDefs)`
      mapped through `LabelerViewMapper`, Bluesky first then subscription order,
      `stateIn(appScope, SharingStarted.Eagerly, emptyList())`.
- [ ] `subscribe(did)`: replicate social-app pruning (`state/queries/labeler.ts:101-171`) —
      `getProfiles(actors = currentLabelerDids)`; DIDs missing from the response or with
      `associated?.labeler != true` are dropped via `preferencesRepository.removeLabeler(did)`
      one at a time (01's mutator is singular); then if `remaining >= 20` throw
      `MaxLabelersException`, else `preferencesRepository.addLabeler(did)` (whose own cap check
      throws `IllegalStateException("Max 20 labelers")` — map that to `MaxLabelersException`
      too so callers handle one type), then `definitionsRepository.refresh()`.
      `unsubscribe(did)` = `removeLabeler(did)` + `refresh()`, rejected with
      `IllegalArgumentException` for `BSKY_MODERATION_DID` and regional DIDs.
      `removeUnavailable(dids)` loops `removeLabeler` then refreshes once.
- [ ] Register `@Provides @Singleton` for `LabelerSubscriptionService` in `ModerationModule`.
- [ ] Test:

```kotlin
@Test
fun `subscribe past twenty labelers throws MaxLabelersException`() = runTest {
    every { preferencesRepository.preferences } returns
        MutableStateFlow(prefsWithLabelers((1..20).map { "did:plc:l$it" }))
    coEvery { atProtoClient.app.bsky.actor.getProfiles(any()) } returns validLabelerProfiles(20)

    assertFailsWith<MaxLabelersException> { service.subscribe("did:plc:new").getOrThrow() }
    coVerify(exactly = 0) { preferencesRepository.addLabeler(any()) }
}
```

      Plus: a labeler whose profile lacks `associated.labeler` is pruned via
      `removeLabeler` before the cap check; `unsubscribe(BSKY_MODERATION_DID)` fails;
      `RegionalModerationAuthoritiesTest` spot checks (DE → EU + DE labelers, US → empty).

---

### Task 3: ModerationStateProvider (recompute signal) + per-post decision plumbing

INFRA-2's engine resolves preferences and label definitions internally, so there is no
`ModerationOpts` object to assemble. What consumers need instead is (a) a signal telling them
when a decision must be recomputed, and (b) an adapter from domain models to
`ModerationSubjectPost` / `ModerationSubjectProfile`.

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/ModerationStateProvider.kt`
- Create: `app/src/main/kotlin/blue/catbird/services/moderation/PostModerationMapper.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/FeedModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/di/ModerationModule.kt`
- Test: `app/src/test/kotlin/blue/catbird/services/moderation/PostModerationMapperTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/services/moderation/ModerationStateProviderTest.kt`

**Interfaces:**
- Consumes: 01 `PreferencesRepository.preferences`, 01 `LabelerDefinitionsRepository.labelDefs`
  + `BSKY_MODERATION_DID`, 01 `ModerationEngine.moderatePost/moderateProfile`, 01
  `AccountManager.currentDid`. (Shadow-driven re-filtering is Task 5's wiring, not this
  provider's — `ProfileShadowManager.filteredAuthorDids` is consumed there.)
- Produces:

```kotlin
@Singleton
class ModerationStateProvider @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val definitionsRepository: LabelerDefinitionsRepository,
    private val accountManager: AccountManager,
) {
    /** Bumps whenever any engine input changes: moderation prefs, label defs, current account. */
    val revision: StateFlow<Long>
    /** True once the Bluesky labeler's definitions are resolvable (Room-seeded on cold start). */
    val ready: StateFlow<Boolean>
}

/** Decisions attached to each post/profile for the UI layer. */
data class PostModeration(
    val decision: ModerationDecision,
    val list: ModerationUi, val view: ModerationUi, val media: ModerationUi,
)
data class ProfileModeration(
    val decision: ModerationDecision,
    val screen: ModerationUi, val listRow: ModerationUi,
    val avatar: ModerationUi, val banner: ModerationUi,
)
@Singleton
class PostModerationMapper @Inject constructor(private val engine: ModerationEngine) {
    fun forPost(post: FeedPost): PostModeration
    fun forProfile(profile: ProfileSummary): ProfileModeration
    /** Adapters, public for reuse by thread/search/notification mappers. */
    fun subjectOf(post: FeedPost): ModerationSubjectPost
    /** M5: user-facing labels on the viewer's own post not already surfaced as chips. */
    fun extraOwnLabels(post: FeedPost, decision: ModerationDecision): List<LabelValue>
}
```

**Depends on:** Task 1, Task 2, 01 Tasks 2/4/5/8/9.
**Size:** M

- [ ] `ModerationStateProvider.revision` = `combine(
      preferencesRepository.preferences.map { it.moderationPrefs }.distinctUntilChanged(),
      definitionsRepository.labelDefs, accountManager.currentDid) { _, _, _ -> Unit }`
      scanned into a monotonic `Long`, `stateIn(appScope, SharingStarted.Eagerly, 0L)`.
      `ready` = `definitionsRepository.labelDefs.map { BSKY_MODERATION_DID in it }
      .stateIn(appScope, SharingStarted.Eagerly, false)`. Nothing else is exposed — the engine
      owns preference resolution.
- [ ] `PostModerationMapper.subjectOf(post)` builds `ModerationSubjectPost(uri, authorDid,
      text, tags = facet tags + outline tags, altTexts = embed alt texts, labels =
      post.labels.map(LabelValue::toAtprotoLabel), authorLabels =
      post.author.labels.map(...), authorViewer = post.authorModeration.toViewerRelation(),
      embedAuthorDid = quoted/record embed author DID)`; `LabelValue → ComAtprotoLabelDefsLabel`
      and `AuthorModerationState → ViewerRelation(muted, mutedByList, blocking, blockedBy,
      following)` conversions live here (Task 1 shapes both to line up 1:1).
- [ ] `forPost` calls `engine.moderatePost(subject)` **once** and precomputes
      `ui(CONTENT_LIST)`, `ui(CONTENT_VIEW)`, `ui(CONTENT_MEDIA)`; `forProfile` calls
      `engine.moderateProfile(...)` and precomputes `PROFILE_VIEW`, `PROFILE_LIST`, `AVATAR`,
      `BANNER`. Own-post handling is the engine's `isMe` rule (01 Task 5) — do not re-implement
      it, but assert defensively in tests that an own post never yields `list.filter`.
- [ ] `extraOwnLabels`: from `decision.allCauses.filterIsInstance<ModerationCause.Label>()`
      plus the raw `post.labels`, drop system (`!`-prefixed) values and the viewer's own `bot`
      self-label, drop anything already surfaced (`ui(CONTENT_VIEW).alert/inform` primary +
      chips rendered by `PostAlerts`), and return the remainder — this is the count behind
      the "+n labels applied" pill (port of `PostAlerts.tsx:50-80`).
- [ ] Add `val moderation: PostModeration?` to the feed row UI model (the type FeedViewModel
      emits — extend the `FeedPost` holder or the slice wrapper). `null` means "not computed
      yet"; rows render unmoderated only while `ModerationStateProvider.ready` is false,
      matching social-app's behavior of not rendering feeds until moderation state exists.
- [ ] Tests (pure JVM, real `ModerationEngine` with faked `PreferencesRepository` /
      `LabelerDefinitionsRepository`):

```kotlin
@Test
fun `porn label with hide pref filters from list context and blurs media`() = runTest {
    prefsFlow.value = prefs(adultContentEnabled = true, labels = mapOf("porn" to LabelPreference.HIDE))
    val post = feedPost(labels = listOf(LabelValue("porn", src = BSKY_MODERATION_DID, uri = "at://p/1", cts = NOW)))

    val mod = mapper.forPost(post)

    assertTrue(mod.list.filter)
    assertTrue(mod.media.blur)     // hide also blurs when reached via direct link
}
```

      Also: a `neg = true` label is inert; a muted author yields
      `ModerationCause.Muted` with `list.filter == true` and `view.blur == true` with
      `noOverride == false`; `revision` bumps exactly once per distinct prefs change.

---

### Task 4: PostHider, cause strings, and the labels-applied pill (additive to 01's UI kit)

`ContentHider`, `PostAlerts`, `ScreenHider` and `ModerationDetailsSheet` are created by
**01 Task 6 at `ui/moderation/`** and are not created again here. This task adds the two
composables 01 does not ship (`PostHider`, the "+n labels applied" pill), the pure
cause-description layer they and the details sheet need, and the parity behaviors that reach
01's composables as **default-valued, additive parameters** (no existing 01 call site changes).

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/moderation/PostHider.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/moderation/ModerationCauseStrings.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/moderation/PostAlerts.kt` (add `LabelsAppliedPill`)
- Modify: `app/src/main/kotlin/blue/catbird/ui/moderation/ContentHider.kt` (add `ignoreMute` + label-naming rules)
- Modify: `app/src/main/kotlin/blue/catbird/ui/moderation/ScreenHider.kt` (add `screenDescription`, "Show anyway", `!no-unauthenticated` variant)
- Modify: `app/src/main/kotlin/blue/catbird/ui/moderation/ModerationDetailsSheet.kt` (source-labeler row + Appeal hook)
- Modify: `app/src/main/res/values/strings.xml` (`moderation_cause_*`)
- Test: `app/src/test/kotlin/blue/catbird/ui/moderation/ModerationCauseStringsTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/moderation/PostHiderTest.kt`

**Interfaces:**
- Consumes: `ModerationUi`, `ModerationCause`, `ModerationDecision.allCauses`,
  `InterpretedLabelDefinition`, `GlobalLabels` (01 Tasks 4-5); Task 2
  `LabelerSubscriptionService.myLabelers` (source-labeler lookup for the details sheet).
- Produces:

```kotlin
@Composable fun PostHider(
    modui: ModerationUi,
    onShowDetails: (ModerationCause) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
)
/** "+n" / "n labels applied" pill — the Labels-on-me entry point (M5). */
@Composable fun LabelsAppliedPill(count: Int, standalone: Boolean, onClick: () -> Unit)
/** Pure: cause -> (name, description, source, isSubjectAccount). Unit-testable, no Compose. */
object ModerationCauseStrings {
    data class Description(
        val name: String, val description: String,
        val source: String?, val isSubjectAccount: Boolean,
    )
    fun describe(
        cause: ModerationCause?, labelers: List<LabelerView>, currentDid: String?,
        res: Resources,
    ): Description
}
// Additive, default-valued parameters contributed to 01 Task 6's composables:
@Composable fun ContentHider(
    modui: ModerationUi, modifier: Modifier = Modifier,
    ignoreMute: Boolean = false,                       // NEW — skip when the only cause is a mute
    onShowDetails: () -> Unit = {}, content: @Composable () -> Unit,
)
@Composable fun ScreenHider(
    modui: ModerationUi, onBack: () -> Unit,
    screenDescription: String = "",                    // NEW — "this account", "this list", …
    onShowDetails: () -> Unit = {}, content: @Composable () -> Unit,
)
```

**Depends on:** Task 2 (LabelerView), Task 3 (types), 01 Tasks 5-6.
**Size:** M

- [ ] `ModerationCauseStrings.describe` — port `useModerationCauseDescription.ts` semantics
      over 01's cause variants, exhaustively: `Blocking` → "User Blocked" / "Content Not
      Available" when the block is list- or third-party-sourced; `BlockedBy` → "User Blocking
      You"; `Muted` → "Account Muted" (or "Muted by \"{list}\"" when the subject's viewer state
      names a list); `MutedWord` → "Post Hidden by Muted Word"; `HiddenPost` → "Post Hidden by
      You"; `Label` → localized name/description from `def.localizedName/localizedDescription`
      falling back to `GlobalLabels.DEFS`, with `porn`/`sexual` collapsed to "Adult Content",
      account-subject detection (the label's subject uri starts with `did:`), the Bluesky
      Moderation Service special case for `BSKY_MODERATION_DID`, and "an unknown labeler"
      fallback when `labelerDid` resolves to nothing. Strings live in `strings.xml`
      (`moderation_cause_*`) and the function takes `Resources` so it stays unit-testable.
      social-app's `block-other` and `reply-hidden` causes have no separate variant in 01's
      `ModerationCause`; they arrive as `Blocking` / `HiddenPost` today — if INFRA-2 later adds
      variants, extend this `when` (it must stay exhaustive, no `else` branch).
- [ ] `PostHider`: `modui.blur == false` ⇒ render `content()` directly. Blurred ⇒ a one-line
      row with the `modui.primaryCause` icon in a circle (click → `onShowDetails(primaryCause)`),
      the cause name from `ModerationCauseStrings`, and a trailing "Show"/"Hide" text button
      unless `modui.noOverride`; reveal toggles `content()` with `animateContentSize()`.
      Reveal state is `rememberSaveable { mutableStateOf(false) }`, per-instance and never
      persisted (parity). Thread surfaces pass a `ui(CONTENT_VIEW)` whose filter INFRA-2
      already re-expresses as a blur, so this composable needs no `interpretFilterAsBlur` flag.
- [ ] `ContentHider` additions (01's file): `ignoreMute = true` renders `content()` directly
      when `modui.primaryCause is ModerationCause.Muted` (so quoted embeds inside a muted
      user's own thread are not double-hidden); banner naming per M4 — self-labels listed by
      label name with `porn`/`sexual` collapsed to "Adult Content", max 2 names, deduped;
      account-level causes get an "(Account)" suffix; secondary line "Labeled by {source}.
      Learn more." for labeler sources, "Labeled by the author." for self-labels;
      `noOverride` ⇒ no Show toggle and the banner click opens details.
- [ ] `ScreenHider` additions (01's file): full-screen card per M6 — "Content Warning — this
      account has been flagged: {cause}. Learn More", "Go back" plus "Show anyway" unless
      `noOverride`, and the `!no-unauthenticated` variant retitled "Sign-in Required" for
      logged-out viewers.
- [ ] `LabelsAppliedPill` in 01's `PostAlerts.kt`: `standalone = false` renders "+n" appended
      after `PostAlerts`' chips; `standalone = true` renders "n labels applied" on its own.
      Click opens the Labels-on-me sheet (Task 10). Chip dedupe by `label:{value}:{labelerDid}`
      stays inside `PostAlerts` (01 Task 6).
- [ ] `ModerationDetailsSheet` additions (01's file): render `ModerationCauseStrings.describe`
      output, a source-labeler row (avatar + handle, navigates to the labeler profile) resolved
      from `LabelerSubscriptionService.myLabelers`, and an "Appeal" action exposed via a new
      default-null `onAppeal: ((LabelValue) -> Unit)? = null` parameter, shown only for a
      non-self label on the viewer's own content (Task 10 supplies the handler).
- [ ] All touch targets ≥ 48dp; TalkBack: hider rows expose
      `Role.Button` + state description "Shows the content"/"Hides the content".
- [ ] JVM test for strings:

```kotlin
@Test
fun `sexual label describes as Adult Content with labeler source`() {
    val cause = ModerationCause.Label(
        label = "sexual", labelerDid = "did:plc:lab",
        def = GlobalLabels.DEFS.getValue("sexual"),
        setting = LabelPreference.WARN, target = LabelTarget.CONTENT, priority = 7,
    )
    val d = ModerationCauseStrings.describe(
        cause, listOf(labelerView(did = "did:plc:lab", handle = "mod.example")), "did:me", res,
    )
    assertEquals("Adult Content", d.name)
    assertEquals("@mod.example", d.source)
    assertFalse(d.isSubjectAccount)
}
```

- [ ] Compose UI test (`PostHiderTest`, androidTest): a blurred row hides its content by
      default, reveals it after clicking "Show", hides again on "Hide"; `noOverride = true`
      renders no toggle and the row click emits `onShowDetails`. (01 Task 6 already owns
      `ContentHiderTest` — do not add a second one; extend 01's file if the `ignoreMute`
      behavior needs coverage.)

---

### Task 5: Enforcement wiring — feed, thread, profile, search, notifications

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/home/FeedScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/EmbeddedPostCard.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/search/SearchViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/notifications/NotificationsViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/home/FeedViewModelModerationTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/home/FeedModerationUiTest.kt`

**Interfaces:**
- Consumes: `ModerationStateProvider.revision`/`.ready`, `PostModerationMapper`, Task 4
  composables plus 01's `ui/moderation/` kit, 01 `ProfileShadowManager.filteredAuthorDids`
  (so a fresh mute/block re-filters without refetch).
- Produces: no new public API; feed row model gains `moderation: PostModeration?`,
  profile UI state gains `moderation: ProfileModeration?`.

**Depends on:** Task 3, Task 4, 01 Tasks 6/8.
**Size:** L

- [ ] Baseline: 01 Task 6 already filters `ui(CONTENT_LIST).filter` posts inside
      `FeedRepository.mapFeedPage` and stamps `FeedPost.moderationListUi/moderationMediaUi`.
      This task **extends** that spine rather than duplicating it — replace those two loose
      fields with the richer `moderation: PostModeration?` from Task 3 (one engine call per
      post, three contexts) and keep the filtering point in the repository so pagination and
      the Room cache stay consistent.
- [ ] `FeedViewModel`: `combine(feedPages, moderationStateProvider.revision,
      profileShadowManager.filteredAuthorDids, postShadowManager.revision)`; re-map each post
      through `PostModerationMapper.forPost` when `revision` changes, then **drop** posts where
      `moderation.list.filter` or whose author DID is in `filteredAuthorDids`. Keep slice
      integrity: if a thread-slice parent is filtered, degrade the slice to `SINGLE` (mirror
      social-app tuner behavior of dropping the context, not the whole slice). Remove the dead
      `SettingsRepository`-based label plumbing from lines 79-81's combine only where it
      duplicates prefs now owned by INFRA-1 (feed hide-replies/reposts stay — different
      feature).
- [ ] `PostCard`: accept `moderation: PostModeration?`; wrap the whole card in
      `PostHider(modui = moderation.list, onShowDetails = …)` on feed surfaces; render
      `PostAlerts(causes = moderation.decision.allCauses)` under the header; wrap media/embeds
      (`EmbeddedPostCard`, image grid, video, external card) in
      `ContentHider(modui = moderation.media, ignoreMute = true)`. Details clicks open 01's
      `ModerationDetailsSheet`.
- [ ] `ThreadScreen`: the anchor post uses `moderation.view` (INFRA-2 already expresses a
      thread-context filter as an overridable blur, so replies collapse instead of vanishing);
      the anchor renders `PostAlerts` plus
      `LabelsAppliedPill(count = mapper.extraOwnLabels(post, decision).size, standalone = …)`
      on the viewer's own post; the pill opens the Labels-on-me sheet (Task 10).
- [ ] `ProfileViewModel/Screen`: compute `ProfileModeration`; wrap content in
      `ScreenHider(modui = moderation.screen, onBack = …, screenDescription = getString(R.string.moderation_screen_account))`;
      `PostAlerts` in the header; blur avatar/banner when `moderation.avatar.blur` /
      `moderation.banner.blur` (Coil `blur` transformation or placeholder swap); posts tab of
      blocked/blocking profiles replaced by the existing blocked messaging (keep current
      `isBlocked` logic, now sourced from `ModerationCause.Blocking`/`BlockedBy`).
- [ ] `SearchViewModel` (actor results) and `NotificationsViewModel`: drop rows whose
      `ui(PROFILE_LIST).filter` / `ui(CONTENT_LIST).filter` is true; notifications route
      through `engine.moderateNotification(...)` (signature per 01-infra).
- [ ] `ContentFilterService` is retired by 01 Task 6 (neg-label handling ported into the
      engine, bindings deleted, file moved to `_trash/`). Here: grep-verify zero references
      remain from feed/thread/profile/search after the rewiring; if 01 has not landed the move
      yet, leave the file untouched and just remove this area's references.
- [ ] JVM test:

```kotlin
@Test
fun `muted author post is filtered from feed but slice survives as single`() = runTest {
    stubFeedPage(posts = listOf(parent(mutedAuthor = true), reply()))
    prefsFlow.value = defaultPrefs()

    val rows = viewModel.uiState.first { it.posts.isNotEmpty() }.posts

    assertEquals(1, rows.size)
    assertEquals(ThreadSliceKind.SINGLE, rows[0].sliceKind)
}

@Test
fun `blocking an author live-filters their posts without refetch`() = runTest {
    val rows0 = viewModel.uiState.first { it.posts.isNotEmpty() }.posts
    assertTrue(rows0.any { it.post.author.did == "did:plc:spam" })

    profileShadowManager.update("did:plc:spam") { it.copy(blockingUri = ShadowUri.Pending) }

    val rows1 = viewModel.uiState.first { rows -> rows.posts.none { it.post.author.did == "did:plc:spam" } }
    assertTrue(rows1.posts.isNotEmpty())
}
```

- [ ] Compose UI test: feed with one `warn`-labeled post shows blur banner; tapping Show
      reveals text.
- [ ] Manual verification per workspace done-criteria: build, install, log in, set `porn`
      pref to Warn, open a known adult-labeled feed, screenshot blurred + revealed states.

---

### Task 6: Moderation home + server-synced content filters

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ModerationHomeScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ModerationHomeViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ContentMediaSettingsScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ContentMediaSettingsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/SettingsHomeScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/ModerationHomeViewModelTest.kt`

**Interfaces:**
- Consumes: 01 `PreferencesRepository` (`preferences`, `setAdultContentEnabled`,
  `setContentLabelPref`), Task 2 `LabelerSubscriptionService`.
- Produces:

```kotlin
data class ModerationHomeUiState(
    val isLoading: Boolean = true, val error: String? = null,
    val adultContentEnabled: Boolean = false,
    val globalLabelPrefs: List<GlobalLabelPrefItem> = emptyList(),   // porn, sexual, graphic-media, nudity
    val labelers: List<LabelerView> = emptyList(),
    val unavailableLabelerDids: List<String> = emptyList(),
    val isRemovingUnavailable: Boolean = false,
)
data class GlobalLabelPrefItem(val identifier: String, val name: String, val description: String, val pref: LabelPreference)
```

**Depends on:** Task 2, 01 Task 2.
**Size:** M

- [ ] New route `Routes.MODERATION = "moderation"`; `SETTINGS_MODERATION` now routes to
      `ModerationHomeScreen`; the old two-tab screen becomes the muted/blocked destinations
      (Task 8). Nav entries in the **Moderation tools** list, in social-app's order
      (`screens/Moderation/index.tsx`):
      1. **Interaction settings** → `Routes.MODERATION_INTERACTION_SETTINGS`.
         **The screen, the route constant, and the `composable(...)` destination are all owned
         by 03-composer Task 12** (global threadgate/postgate defaults saved to INFRA-1's
         `postInteractionSettings` pref). This task adds ONLY the `NavigationRow` calling
         `navController.navigate(Routes.MODERATION_INTERACTION_SETTINGS)` — it must not
         declare the constant or register the destination (duplicate `const val` is a Kotlin
         redeclaration error; duplicate `composable(route)` is a NavHost crash). If 03 Task 12
         has not landed when this task runs, gate the row behind
         `if (BuildConfig.DEBUG || routeExists)` — or simply land 03 Task 12 first; it is
         listed as a cross-area dependency below.
      2. **Muted words & tags** (sheet, Task 7).
      3. **Moderation lists** (Task 8).
      4. **Muted accounts** / **Blocked accounts** (Task 8).
      5. **Verification settings** → `Routes.MODERATION_VERIFICATION_SETTINGS`.
         **The screen, the route constant, and the `composable(...)` destination are all owned
         by 05-profiles Task 13** (verifier/verified state + INFRA-1
         `setVerificationHideBadges`); same rule as row 1 — this task adds ONLY the
         `NavigationRow`, never the constant or the destination.
- [ ] `ModerationHomeScreen` sections per M8: tools list; Content filters card — adult toggle
      (`preferencesRepository.setAdultContentEnabled`, optimistic via local override until
      flow re-emits; **no iOS-style lockout on Android**) and, when enabled, four
      `GlobalLabelPreference` rows (Show/Warn/Hide `SegmentedButton` over `LabelPreference
      .IGNORE/WARN/HIDE`; description strings from M9's table incl. `gore`→Graphic Media
      aliasing) calling `setContentLabelPref(identifier, pref, labelerDid = null)`; Advanced
      card — labeler rows (avatar, title = displayName ?: "@handle", description, "required in
      your region" note when `isRegionallyMandated`) navigating to the labeler profile, plus
      the unavailable-labelers admonition with Remove →
      `labelerSubscriptionService.removeUnavailable(dids)`.
- [ ] State sources: `preferences.map { it.moderationPrefs }` for the adult flag and the
      global `labels` map (no per-field repository accessors exist), and
      `labelerSubscriptionService.myLabelers` for the Advanced card.
- [ ] `unavailableLabelerDids` = subscribed DIDs (`moderationPrefs.labelers`) missing from
      `myLabelers`, excluding `BSKY_MODERATION_DID` and any DID for which
      `RegionalModerationAuthorities.isNonConfigurable(did)` (`Moderation/index.tsx:175-182`
      parity).
- [ ] `ContentMediaSettingsScreen/ViewModel`: rewire off `SettingsRepository` label APIs onto
      INFRA-1 (same rows now shared with ModerationHome via `GlobalLabelPreference`
      composable); drop the fabricated labels (`nsfl`, `dmca-violation`, `doxxing`,
      `spoiler`) — non-lexicon values; keep the screen as a "Content & media" alias or fold
      into ModerationHome (single composable reused, two routes kept for nav compatibility).
      The one-shot migration of the device-local `adultContentEnabled` / `contentLabel_*`
      SharedPreferences into server prefs is **01 Task 2's** (it runs on first successful
      preferences fetch per DID) — do not re-implement it here; this task only stops reading
      those keys and confirms the `@Deprecated` markers 01 added have no readers left.
- [ ] Test:

```kotlin
@Test
fun `unavailable labelers computed from prefs minus fetched minus mandated`() = runTest {
    prefsFlow.value = prefsWithLabelers(listOf("did:plc:ok", "did:plc:gone", BSKY_MODERATION_DID))
    labelersFlow.value = listOf(labelerView("did:plc:ok"))

    val state = viewModel.uiState.first { !it.isLoading }

    assertEquals(listOf("did:plc:gone"), state.unavailableLabelerDids)
}
```

---

### Task 7: Muted words — full-parity sheet over INFRA-1 mutations

The matcher (`services/moderation/MutedWordMatcher.kt`) belongs to **01 Task 5** and the basic
muted-words screen/ViewModel to **01 Task 3**; neither is created here. This task upgrades that
screen to the M13 parity surface (durations, targets, exclude-following, renew, confirm) and
contributes the SDK-derived conformance suite for 01's matcher.

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/MutedWordsScreen.kt` (01 Task 3 — becomes the M13 `ModalBottomSheet` surface)
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/MutedWordsViewModel.kt` (01 Task 3)
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ModerationHomeScreen.kt` (entry row)
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/ModerationModels.kt` (retire the unused legacy `MutedWord` class at lines 76-84 so only INFRA-1's `data.prefs.model.MutedWord` remains)
- Test: `app/src/test/kotlin/blue/catbird/services/moderation/MutedWordMatcherParityTest.kt` (additive suite against 01's matcher)
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/MutedWordsViewModelTest.kt` (01 Task 3 — extended)

**Interfaces:**
- Consumes: 01 `PreferencesRepository.upsertMutedWords(words)`, `.updateMutedWord(word)`,
  `.removeMutedWords(words)` (plural) and `preferences.map { it.moderationPrefs.mutedWords }`;
  01 `MutedWord(id, value, targets: Set<MutedWordTarget>, actorTarget: String?, expiresAt: Instant?)`;
  01 `MutedWordMatcher`.
- Produces:

```kotlin
enum class MuteDuration(val duration: Duration?) {
    FOREVER(null), HOURS_24(Duration.ofHours(24)), DAYS_7(Duration.ofDays(7)), DAYS_30(Duration.ofDays(30))
}
data class MutedWordsUiState(
    val field: String = "", val duration: MuteDuration = MuteDuration.FOREVER,
    val tagsOnly: Boolean = false, val excludeFollowing: Boolean = false,
    val words: List<MutedWord> = emptyList(),          // INFRA-1 model, newest first
    val isSaving: Boolean = false, val error: String? = null,
)
```

**Depends on:** 01 Tasks 1-3 and 01 Task 5.
**Size:** M

- [ ] `MutedWordsViewModel.add()` — validate on the trimmed value with a single leading `#`
      stripped; empty ⇒ error "Please enter a valid word, tag, or phrase to mute". Otherwise
      build `MutedWord(id = null, value = field, targets = if (tagsOnly)
      setOf(MutedWordTarget.TAG) else setOf(MutedWordTarget.TAG, MutedWordTarget.CONTENT),
      actorTarget = if (excludeFollowing) "exclude-following" else "all",
      expiresAt = duration.duration?.let { Instant.now().plus(it) })` and call
      `upsertMutedWords(listOf(word))`. Canonical sanitization (leading `#` → `TAG` target) is
      01 Task 1's `PreferencesMapper` responsibility — do not duplicate it here.
      `remove(word)` = `removeMutedWords(listOf(word))` after the confirm dialog;
      `renew(word, duration)` = `updateMutedWord(word.copy(expiresAt = …))`. List rendered
      reverse-chronologically.
- [ ] `MutedWordsScreen` becomes the M13 `ModalBottomSheet` (scrollable): text field
      (`KeyboardCapitalization.None`, no autocorrect, IME Done submits), duration + target
      radio chips, exclude-following checkbox, Add button (disabled while saving/empty);
      list rows with "in text & tags"/"in tags" suffix, expiry sub-line
      ("Expires {DateUtils.getRelativeTimeSpanString}" / "Expired · Renew" dropdown menu
      24h/7d/30d/Forever / "Excludes users you follow"), remove icon-button with
      `AlertDialog` confirm ("This will delete \"{value}\" from your muted words…"). Empty
      state + error panel per spec. The Moderation-home row opens it (Task 6).
- [ ] `MutedWordMatcherParityTest` — table-driven conformance cases lifted from the SDK's
      `hasMutedWord` suite against 01's `MutedWordMatcher`: single word, `#tag`, multi-word
      phrase, internal apostrophes, punctuation-adjacent tokens, alt-text hit, expired word
      inert, `exclude-following` skip, tag-target vs content-target separation. This test file
      is additive coverage for 01's implementation; if a case fails, the fix belongs in 01's
      matcher, not in a second matcher here.

```kotlin
@Test
fun `tag-only word ignores plain text but matches a tag`() {
    val words = listOf(MutedWord(id = null, value = "spoilers",
        targets = setOf(MutedWordTarget.TAG), actorTarget = "all", expiresAt = null))

    assertNull(MutedWordMatcher.matches(words, text = "no spoilers here", tags = emptyList(),
        altTexts = emptyList(), authorFollowed = false, now = NOW))
    assertNotNull(MutedWordMatcher.matches(words, text = "no spoilers here", tags = listOf("Spoilers"),
        altTexts = emptyList(), authorFollowed = false, now = NOW))
}
```

- [ ] `MutedWordsViewModelTest` extension: renewing an expired word calls `updateMutedWord`
      with a future `expiresAt`; removing calls `removeMutedWords` with the single-element
      list; a failed `upsertMutedWords` surfaces `error` and restores the previous list.

---

### Task 8: Muted/blocked accounts, mod lists, thread mute, hidden posts

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ModerationSettingsScreen.kt` (split into MutedAccountsScreen + BlockedAccountsScreen)
- Modify: `app/src/main/kotlin/blue/catbird/feature/settings/ModerationSettingsViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/ModerationListsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/ModerationListsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/ListRepository.kt` (modlist purpose filter + list mute/block passthrough)
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (overflow menu: mute account, mute thread, hide post)
- Modify: `app/src/main/kotlin/blue/catbird/feature/thread/ThreadViewModel.kt` (mute/unmute thread action)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/moderation/ModerationListsViewModelTest.kt`

**Interfaces:**
- Consumes: Task 1 `ModerationRepository` (typed mutes/blocks/thread/list ops), 01
  `PreferencesRepository.hidePost/unhidePost`, 01 `ProfileShadowManager.update(did) { … }` for
  optimistic mute/block propagation (`PostShadowManager` has **no** profile methods — all
  profile-level shadows live on `ProfileShadowManager`), existing `ListRepository`.
- Produces:

```kotlin
data class ModerationListsUiState(
    val lists: List<ModListItem> = emptyList(), val isLoading: Boolean = false,
    val cursor: String? = null, val error: String? = null,
)
data class ModListItem(
    val uri: String, val name: String, val description: String?, val avatarUrl: String?,
    val isMuted: Boolean, val blockedUri: String?,
)
// Post overflow additions (PostCard callbacks):
data class PostMenuActions(
    val onMuteAccount: () -> Unit, val onMuteThread: () -> Unit,
    val onHidePost: () -> Unit, val onBlockAccount: () -> Unit, val onReport: () -> Unit,
)
```

**Depends on:** Task 1, Task 5 (menu surfaces on PostCard), 01 Task 2, 01 Task 8.
**Size:** M

- [ ] Split the two-tab screen into `MutedAccountsScreen` (`moderation/muted`) and
      `BlockedAccountsScreen` (`moderation/blocked`) with header copy per M15/M16 and the
      existing pagination logic retained (repository now typed via Task 1). Rows navigate to
      profile; trailing Unmute/Unblock buttons optimistic via
      `profileShadowManager.update(did) { it.copy(muted = false) }` /
      `{ it.copy(blockingUri = ShadowUri.Cleared) }`, rolled back on failure.
- [ ] `ModerationListsScreen` (`moderation/modlists`): `ListRepository.getLists(actor = me)`
      filtered to `purpose == "app.bsky.graph.defs#modlist"`; empty state "You have no
      moderation lists."; row menu: Mute list / Unmute list
      (`moderationRepository.muteActorList`), Block list / Unblock list (`blockList` /
      `unblockList` with the stored `viewer.blocked` URI). List creation/editing remains in
      the lists area.
- [ ] PostCard overflow menu additions (menu itself exists for like/repost etc. — extend):
      "Mute account" / "Unmute account", "Mute thread" / "Unmute thread" (root URI =
      `post.rootPost?.uri ?: post.uri`), "Hide post for me" →
      `preferencesRepository.hidePost(uri)` (INFRA-1 syncs `hiddenPostsPref`), "Block
      account", "Report post". All fire through their ViewModel; account-level actions apply
      the `ProfileShadowManager` shadow (`muted = true` / `blockingUri = ShadowUri.Pending` →
      `Set(uri)`), which feeds `filteredAuthorDids` so feeds drop the author within a frame;
      show a snackbar with Undo where reversible (hide, mute).
- [ ] Thread screen: hidden posts render collapsed via `PostHider`
      (`ModerationCause.HiddenPost`, overridable) instead of disappearing.
- [ ] Test:

```kotlin
@Test
fun `only modlist-purpose lists are shown`() = runTest {
    coEvery { listRepository.getLists(any(), any()) } returns Result.success(
        listPage(listOf(list(purpose = "app.bsky.graph.defs#modlist", name = "Spammers"),
                        list(purpose = "app.bsky.graph.defs#curatelist", name = "Cool feeds")))
    )
    val state = viewModel.uiState.first { !it.isLoading }
    assertEquals(listOf("Spammers"), state.lists.map { it.name })
}
```

---

### Task 9: Labeler profile page, per-labeler label configuration & "Liked by"

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/LabelerHeader.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/LabelerLabelsTab.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/LabelerViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/LabelerLikedByScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/profile/LabelerLikedByViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt`, `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/profile/LabelerViewModelTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/profile/LabelerLikedByViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/profile/LabelerLabelsTabTest.kt`

**Interfaces:**
- Consumes: Task 2 `LabelerSubscriptionService` (`getLabeler`, `subscribe`, `unsubscribe`,
  `myLabelers`), 01 `PreferencesRepository.setContentLabelPref(label, pref, labelerDid)` and
  per-labeler prefs at `preferences.moderationPrefs.labelersPrefs[did]`, 01
  `LabelerDefinitionsRepository.labelDefs` + `GlobalLabels.DEFS` for definition resolution,
  existing like/unlike repository (`app.bsky.feed.like` on the labeler service record `uri`),
  existing `ThreadRepository.getLikes` (`app.bsky.feed.getLikes`) for the Liked-by list,
  Task 10 report entry.
- Produces:

```kotlin
data class LabelerUiState(
    val labeler: LabelerView? = null, val isLoading: Boolean = true, val error: String? = null,
    val isSubscribed: Boolean = false, val isSubscribing: Boolean = false,
    val showMaxLabelersPrompt: Boolean = false,
    val labelRows: List<LabelerLabelRow> = emptyList(),
    val adultContentEnabled: Boolean = false,
)
data class LabelerLabelRow(
    val def: InterpretedLabelDefinition, val name: String, val description: String,
    val current: LabelPreference,
    val canWarn: Boolean,            // !(blurs == NONE && severity == NONE)
    val lockedReason: LockedReason?, // ADULT_DISABLED | GLOBAL_LABEL | NOT_SUBSCRIBED
)
enum class LockedReason { ADULT_DISABLED, GLOBAL_LABEL, NOT_SUBSCRIBED }
data class LabelerLikedByUiState(
    val likes: List<ProfileSummary> = emptyList(), val cursor: String? = null,
    val isLoading: Boolean = true, val isLoadingMore: Boolean = false, val error: String? = null,
)
```

**Depends on:** Task 2, Task 6 (shared `GlobalLabelPreference` row composable), 01 Task 2.
**Size:** L

- [ ] `ProfileViewModel` detects `associated.labeler == true` (typed profile field — extend
      the profile mapping from Task 1 if not yet mapped) and exposes `isLabeler`;
      `ProfileScreen` swaps in `LabelerHeader` and adds a "Labels" tab hosting
      `LabelerLabelsTab`. The labeler view itself comes from
      `labelerSubscriptionService.getLabeler(did)` so unsubscribed labelers render too.
- [ ] `LabelerHeader`: Subscribe/Unsubscribe filled/tonal button →
      `labelerSubscriptionService.subscribe/unsubscribe`; `MaxLabelersException` ⇒ AlertDialog
      "Unable to subscribe — You can only subscribe to twenty labelers…"; like heart toggling
      a like record on `labeler.uri` (optimistic, count adjusts locally); overflow: Report
      labeler (account subject, Task 10), Share.
- [ ] **Liked by** (`ProfileLabelerLikedBy` parity, `screens/Profile/ProfileLabelerLikedBy.tsx`):
      the "Liked by N users" text next to the heart is a link, not a label. Add
      `Routes.PROFILE_LABELER_LIKED_BY = "profile/{did}/labeler/liked-by"` +
      `CatbirdNavHost` entry; `LabelerLikedByScreen` shows a "Liked By" top bar and an
      infinite `ProfileCard`-with-follow-button list over
      `ThreadRepository.getLikes(uri = "at://$did/app.bsky.labeler.service/self", cursor)`
      (the record URI social-app builds with `makeRecordUri(handleOrDid,
      'app.bsky.labeler.service', 'self')`; resolve a handle to a DID first via the existing
      profile resolution path). Pull-to-refresh, `ListFooter` load-more, empty state "Nobody
      has liked this labeler yet.", error panel with retry. Rows go through
      `PostModerationMapper.forProfile` and drop `ui(PROFILE_LIST).filter` entries (Task 5
      rule) — the same treatment every people-list gets.
- [ ] `LabelerViewModel.labelRows`: from `labelValues` deduped → resolve via
      `labelDefs[did]` then `GlobalLabels.DEFS`, drop non-`configurable`; per row `current` =
      `labelersPrefs[did][identifier]` → `def.defaultSetting` → `WARN`, adjusted:
      `def.adultOnly && !adultContentEnabled` ⇒ display `HIDE` with
      `LockedReason.ADULT_DISABLED`; `!canWarn && current == WARN` ⇒ display `IGNORE`;
      `def.definedBy == null` ⇒ `GLOBAL_LABEL` locked with "Configured in moderation
      settings." link to Moderation home; not subscribed ⇒ all rows locked with the
      "Subscribe to @handle to use these labels:" header. `onChange` →
      `setContentLabelPref(identifier, pref, labelerDid = did)` (optimistic).
- [ ] Header copy, empty state ("This labeler hasn't declared what labels it publishes, and may
      not be active."), blocking note per M11.
- [ ] JVM tests:

```kotlin
@Test
fun `adult-flagged label is locked to hide while adult content disabled`() = runTest {
    labelerFlow.value = labelerWith(def("nudity-custom", adultOnly = true, definedBy = DID))
    prefsFlow.value = prefsWith(adultContentEnabled = false, labelers = listOf(DID))

    val row = viewModel.uiState.first { it.labeler != null }.labelRows.single()

    assertEquals(LabelPreference.HIDE, row.current)
    assertEquals(LockedReason.ADULT_DISABLED, row.lockedReason)
}

@Test
fun `liked-by queries the labeler service record uri`() = runTest {
    val uriSlot = slot<String>()
    coEvery { threadRepository.getLikes(capture(uriSlot), any()) } returns Result.success(likesPage())

    LabelerLikedByViewModel(threadRepository, savedStateHandleOf("did" to "did:plc:lab")).uiState
        .first { !it.isLoading }

    assertEquals("at://did:plc:lab/app.bsky.labeler.service/self", uriSlot.captured)
}
```

- [ ] Compose test: three-way segmented row fires `setContentLabelPref` with the labeler DID.

---

### Task 10: Report wizard v2, labels-on-me, appeals

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/report/ReportWizardSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/report/ReportWizardViewModel.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/report/ReportOptions.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/report/ReasonCompat.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/LabelsOnMeSheet.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/moderation/AppealViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/moderation/ReportSheet.kt` (delegate to wizard; keep public entry signature for existing call sites)
- Modify: `app/src/main/kotlin/blue/catbird/feature/moderation/ReportViewModel.kt` (retire legacy mapping fns)
- Test: `app/src/test/kotlin/blue/catbird/feature/moderation/report/ReportWizardViewModelTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/moderation/report/ReasonCompatTest.kt`

**Interfaces:**
- Consumes: Task 1 `ModerationRepository.createReport`, Task 2
  `LabelerSubscriptionService.myLabelers` (whose `LabelerView` carries `reasonTypes` /
  `subjectTypes` / `subjectCollections`), `BSKY_MODERATION_DID`, `BuildConfig.APPLICATION_ID`.
- Produces:

```kotlin
object ReportOptions {
    data class Category(val key: String, @StringRes val title: Int, @StringRes val description: Int, val options: List<Option>)
    data class Option(@StringRes val title: Int, val reason: ComAtprotoModerationDefsReasonType)
    val categories: List<Category>                       // 8 categories per M18
    val detailsReasons: Set<ComAtprotoModerationDefsReasonType>       // "*Other" + reasonOther
    val bskyOnlyReasons: Set<ComAtprotoModerationDefsReasonType>      // CSAM, groom, childOther, extremist
    val bskyOnlySubjects: Set<ReportSubjectKind>                       // CONVO_MESSAGE, STATUS
}
object ReasonCompat {
    val newToOld: Map<ComAtprotoModerationDefsReasonType, ComAtprotoModerationDefsReasonType>
    /** Reason actually sent, honoring the labeler's declared reasonTypes (null = send new). */
    fun effectiveReason(selected: ComAtprotoModerationDefsReasonType, labelerReasonTypes: List<ComAtprotoModerationDefsReasonType>?): ComAtprotoModerationDefsReasonType
}
data class ReportWizardState(
    val step: Int = 1,                                    // 1 category, 2 option/NCII, 3 labeler, 4 submit
    val category: ReportOptions.Category? = null, val option: ReportOptions.Option? = null,
    val nciiIsDepicted: Boolean? = null,                  // Yes => external form redirect
    val eligibleLabelers: List<LabelerView> = emptyList(), val labeler: LabelerView? = null,
    val details: String = "", val detailsOpen: Boolean = false,
    val includeVideoTimestamp: Boolean = false, val videoTimestampSeconds: Int? = null,
    val isSubmitting: Boolean = false, val error: String? = null, val done: Boolean = false,
)
const val NCII_FORM_URL = "https://forms.bsky.app/f/ncii"
```

**Depends on:** Task 1, Task 2, Task 4 (details sheet appeal hook), Task 5 (menu entry).
**Size:** L

- [ ] `ReportOptions`: encode all eight categories with the exact option lists and reasons
      from `utils/useReportOptions.ts` (Petrel enum has every value — verified). `Other`
      category auto-selects its single option and jumps to step 3.
- [ ] Wizard reducer parity with `state.ts`: selecting NCII sets step 2 (qualifying
      question "Are you the person depicted, or their authorized representative?");
      Yes ⇒ terminal screen with button opening `NCII_FORM_URL` in Custom Tab (no in-app
      submit); No ⇒ proceed. Clearing category/option/labeler resets downstream state incl.
      `includeVideoTimestamp` (consent scoped to Bluesky).
- [ ] Labeler eligibility: subscribed labelers where (`reasonTypes == null ||` new reason
      `in reasonTypes ||` mapped old reason `in reasonTypes`) and (`subjectTypes == null ||`
      subject kind in it) and (for record subjects, `subjectCollections == null || nsid in
      subjectCollections`); Bluesky-only reasons/subjects restrict the list to the app
      labeler; auto-select single candidate. Chat (Bluesky DM) subjects route only to
      Bluesky; **MLS chat is out of scope and untouched**.
- [ ] Submit: `effectiveReason(...)`; details required-open for `detailsReasons`; video posts
      show the timestamp opt-in checkbox only when `labeler.isAppLabeler`; `modToolMeta`
      passed only then, with `modTool.name = "bsky-app/android/" + BuildConfig.APPLICATION_ID`
      (matches official Android identification). Success ⇒ toast "Thank you. Your report has
      been sent."; failure ⇒ inline error.
- [ ] `ReportSheet.kt` becomes a thin wrapper mapping its existing `ReportSubject` params
      into the wizard so current call sites (post/profile menus) keep compiling; new call
      sites added for list/feed/starterPack/labeler subjects as those screens exist.
- [ ] `LabelsOnMeSheet`: given `List<LabelValue>` + `type` (account/content): rows with
      name/description via `ModerationCauseStrings`/global defs, source labeler link,
      "Expires in …" when `exp` set, self-label footer, account-level callout on content
      type; Appeal button (non-self labels) → inline `AppealForm` (text field ≤ 300 chars,
      Back + Submit). `AppealViewModel.submit(label, text)` =
      `moderationRepository.createReport(reasonType = TOOLS_OZONE_REPORT_DEFS_REASONAPPEAL,
      subject = label.cid?.let { ReportSubject.Record(label.uri, it) }
      ?: ReportSubject.Account(label.uri), reason = text, labelerDid = label.src,
      modToolMeta = null)` — the label's own `cid` decides record-vs-account, exactly as
      social-app's `useLabelSubject` does (`AppealForm.tsx:54-68`); `AlreadyAppealed` is a raw
      server error code the lexicon does not declare, so match on the error string and surface
      "You've already appealed this label and it's being reviewed by our moderation team."
      Entry points: "+n labels" pill (Task 5), own-profile "Labels on your account", details
      sheet Appeal hook (Task 4).
- [ ] Tests:

```kotlin
@Test
fun `legacy-only labeler receives mapped old reason`() {
    val sent = ReasonCompat.effectiveReason(
        selected = TOOLS_OZONE_REPORT_DEFS_REASONHARASSMENTTROLL,
        labelerReasonTypes = listOf(COM_ATPROTO_MODERATION_DEFS_REASONRUDE),
    )
    assertEquals(COM_ATPROTO_MODERATION_DEFS_REASONRUDE, sent)
}

@Test
fun `csam reason restricts labeler choice to bluesky`() = runTest {
    labelersFlow.value = listOf(appLabeler(), thirdPartyLabeler(reasonTypes = null))
    viewModel.selectCategory("childSafety")
    viewModel.selectOption(TOOLS_OZONE_REPORT_DEFS_REASONCHILDSAFETYCSAM)

    val s = viewModel.state.value
    assertEquals(listOf(true), s.eligibleLabelers.map { it.isAppLabeler })
    assertNotNull(s.labeler)   // auto-selected
}
```

---

### Task 11: Cleanup, migration guard-rails, end-to-end verification

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/di/ModerationModule.kt` (final bindings audit)
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/ModerationModels.kt` (remove deprecated `LabelPreferences`/`ContentVisibility`/`ReportType` once no references remain)
- Test: `app/src/androidTest/kotlin/blue/catbird/ModerationEndToEndTest.kt`

**Interfaces:** none new.
**Depends on:** Tasks 1–10.
**Size:** S

- [ ] Compile-time sweep: `ContentFilterService` (retired by 01 Task 6), `LabelPreferences`,
      `ReportType`, the legacy domain `MutedWord` referenced nowhere; deprecated members
      removed (classes stay as `@Deprecated(level = ERROR)` husks per no-delete policy, or
      moved to `_trash/` with Josh's ack).
- [ ] Duplication audit — grep-verify this area declares exactly **one** of each shared
      concept and none of 01's: no second labeler-definitions cache or Room table (only
      `LabelerDefinitionsRepository`), no second `MutedWordMatcher`, no second `ContentHider` /
      `ScreenHider` / `PostAlerts` / `ModerationDetailsSheet` (only `ui/moderation/`), no
      profile-shadow methods on `PostShadowManager`, no locally-declared `ModerationUi` /
      `InterpretedLabelDefinition` / `LabelPreference` / `MutedWord`.
- [ ] Instrumented smoke (`ModerationEndToEndTest`, UiAutomator + Compose): seeded fake
      server or recorded fixtures — (1) adult post blurred under Warn, revealed on tap;
      (2) muting an account removes its posts from the visible feed; (3) report wizard
      reaches submit with a category/option/labeler selected.
- [ ] Manual verification per workspace done-criteria: `./gradlew :app:installDebug`, launch
      on device, walk Moderation home → toggle a label pref → observe feed change; screenshot
      each surface (feed blur, thread pills, profile ScreenHider, labeler page, muted words
      sheet, report wizard) and attach to the PR/summary.

---

### Task dependency order

```
01 Tasks 1-2 (prefs) ─┐
01 Task 4 (labeler defs) ─┬→ Task 2 ─┐
01 Task 5 (engine) ───────┘          ├→ Task 3 → Task 4 → Task 5 ─→ Task 8 ─→ Task 11
01 Task 6 (ui/moderation) ───────────┘            │           │
01 Tasks 8-9 (shadows, accounts) ─────────────────┘           │
Task 1 ──────────────────────────────────────────────────────►┤
                                       Task 6 → Task 9 ───────┘
                                       Task 7 (01 Tasks 1-3, 5 only)
Task 10 depends on Tasks 1, 2, 4, 5
```

Prerequisites from 01 before anything here starts: Task 1 needs none; Task 2 needs 01 Tasks
2+4; Task 3 needs 01 Task 5; Tasks 4-5 need 01 Task 6 (+ 8/9 for shadow-driven filtering).
Parallelizable lanes after Task 3: {4→5}, {6→9}, {7}, {10 after 4}.

### Total size estimate

3 L (Tasks 5, 9, 10) + 7 M (1, 2, 3, 4, 6, 7, 8) + 1 S (11) ≈ **6–8 engineer-weeks**, heavily
parallelizable across 3 agents after the Task 1–3 spine lands. (Tasks 2, 4 and 7 shrank from
the original estimate once the labeler-definitions cache, the shared hider composables and the
muted-word matcher were recognized as 01-owned.)

### Risks

1. **INFRA-2 landing order, not contract drift** — every signature here is copied from
   `01-infra.md`, so the risk is schedule, not naming: Tasks 3-5 cannot compile until 01 Tasks
   5-6 land, and Task 2 needs 01 Task 4's `LabelerDefinitionsRepository` (plus its two additive
   changes). Mitigation: sequence 01 Tasks 4→5→6 ahead of this area's Task 3, and land Task 1
   (pure data-layer) in the meantime. If 01 renames anything, follow 01 — never fork a second
   type here.
2. **Per-call proxy header** — the generated `createReport` extension cannot set
   `atproto-proxy`, forcing a typed-body/manual-transport hybrid. If Petrel later adds
   per-call headers, delete the escape hatch (marked `PETREL-TODO`).
3. **Nest gateway pass-through** — report/labeler calls traverse the nest OAuth gateway; the
   `atproto-proxy` and `atproto-accept-labelers` headers must be forwarded verbatim.
   Verify early with one live labeler-routed report; if nest strips headers, a gateway change
   is needed (cross-repo).
4. **`FeedPost.labels` type change** is a wide-blast-radius refactor (feed, search, lists,
   profile, Room feed cache entities from the recent caching commit). Do it in one commit with
   the full consumer sweep; the Room cache schema may need a migration if labels are
   persisted.
5. **Performance** — running `moderatePost` per post per recomposition. Compute once per post
   in the repository/ViewModel `combine` (never in composables), memoized by
   `(postUri, ModerationStateProvider.revision)`.
6. **Regional authority + age-assurance scope creep** — the regional table is static and cheap
   (Task 2) and resolves the region from the device (`TelephonyManager`/`Locale`), **not** from
   a geolocation service: 01 Task 4 defers geolocation and 13-shell documents the deferral of
   the geolocation dialog/service. A user travelling with a foreign SIM therefore sees a
   different authority set than the official app would; documented divergence, revisit when
   13-shell lands geolocation. Age assurance stays deferred behind an `AgeAssuranceGate` stub
   so the Moderation home doesn't need rework later.
