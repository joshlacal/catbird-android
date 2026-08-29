# Catbird Android — Official Bluesky App Parity: Master Spec & Program Plan

> **For agentic workers:** This is the program-level index. Each area document (01–13) is a
> self-contained implementation plan. REQUIRED SUB-SKILL when executing any area doc:
> `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans`.
> Execute one area doc at a time; respect the wave ordering below.

**Date:** 2026-08-24
**Parity target:** `bluesky-social/social-app` at the commit cloned to
`/Users/joshlacalamito/Developer/Catbird+Petrel/social-app` (shallow clone of `main`, 2026-08-24).
Every spec item in docs 01–13 cites the social-app source file it was derived from.
**Subject:** `android/Catbird` (Kotlin 2.x, Jetpack Compose M3 + adaptive, Hilt, Room,
petrel-kotlin typed ATProto client, Media3, WorkManager, FCM).

**Goal:** Full feature parity with the official Bluesky client on Android, while preserving
Catbird's own extensions — MLS E2EE chat, the nest gateway OAuth flow, the unified
MLS + Bluesky inbox, and the Pkl brand-token design pipeline. Parity is defined by observable
behavior in the running app, not by endpoint coverage.

---

## Document map

| Doc | Area | Headline scope |
|---|---|---|
| [01-infra.md](01-infra.md) | **Shared infrastructure (INFRA-1..4)** — *normative* | Server-synced PreferencesRepository (`getPreferences`/`putPreferences`), ModerationEngine (Kotlin port of `@atproto/api` decisions), multi-account AccountManager + per-DID DB scoping, PostShadowManager/ProfileShadowManager rewrite |
| [02-feeds.md](02-feeds.md) | Feeds, timeline & feed management | FeedTuner port, Home pinned-feed pager, load-new-posts pill, saved-feeds editor, feed info screens, `sendInteractions` feedback, video feeds |
| [03-composer.md](03-composer.md) | Post composer | External link cards, multi-post threads, GIF picker, 10-image gallery, video parity + captions, threadgate/postgate sheet, server-synced drafts (`app.bsky.draft.*`), interaction-settings screen |
| [04-post-thread.md](04-post-thread.md) | Post interactions, thread & post detail | Full 17-item post menu (translate, mute thread, hide reply, detach quote, pin, delete…), share/copy, server bookmarks migration, threadgate/postgate repos, thread-view parity (tree/linear, sort), liked-by/reposted-by/quotes screens |
| [05-profiles.md](05-profiles.md) | Profiles | 10-tab gating, pinned posts, verification state machine, follows-you chips, suggested follows, profile search, labeler profile variant, Live Now, verification-settings screen |
| [06-search.md](06-search.md) | Search & Explore | SearchQueryParser (operators), five result tabs, advanced-filter sheet, recent/saved searches, Explore modules, hashtag/topic screens |
| [07-notifications.md](07-notifications.md) | Notifications & push | Grouping engine, All/Mentions tabs, unread badge manager, `putPreferencesV2` sync, activity subscriptions, `registerPush` + native social push rendering |
| [08-chat.md](08-chat.md) | Chat (`chat.bsky.convo`) | getLog event bus (replaces polling), reactions, requests inbox, DM creation, post embeds in DMs, reports, allowIncoming settings — unified inbox with MLS preserved |
| [09-moderation.md](09-moderation.md) | Moderation & labeling | Enforcement wiring everywhere (via INFRA-2), labeler subscriptions + per-labeler prefs, muted words, mute/block lists, Ozone report wizard, labels-on-me/appeals |
| [10-settings-account.md](10-settings-account.md) | Settings & account | Email/password/handle/birthdate management, app passwords, deactivate/delete, CAR export, accessibility/language settings, external-embed consent, accent picker, automation-label / app-icon / beta-features screens |
| [11-media.md](11-media.md) | Media viewing & playback | Real lightbox (zoom/pager/save/share/ALT), in-feed autoplay coordinator, fullscreen video, GIF playback, 12-source external embed players with consent |
| [12-lists-starterpacks.md](12-lists-starterpacks.md) | Lists & starter packs | Typed ListRepository rework, mute/block-list subscriptions, pin-to-feeds, starter pack view/wizard/follow-all/QR share |
| [13-shell-onboarding.md](13-shell-onboarding.md) | Shell, onboarding, auth & platform | Native signup + onboarding, 5-tab shell with per-tab stacks, drawer, DeepLinkRouter, in-app browser, LinkWarning, invite friends, ServiceConfig, ProgressGuide, NUX framework, session-status gates |

**Interface authority:** `01-infra.md` is normative for all shared interfaces
(PreferencesRepository, ModerationEngine, PostShadowManager, ProfileShadowManager,
AccountManager, saved-feeds API, LabelerDefinitionsRepository, `ui/moderation/` composables) —
see its **Normative interface appendix**. Area docs consume those signatures; any drift found
during execution is resolved in 01's favor, or by amending 01 first.

**Single-owner registry** (settled during cross-review; do not re-litigate during execution):
thread prefs + legacy migration → 01 · saved-feeds write path/types/TID → 01 (editor UI → 02) ·
autoplay + large-ALT-badge keys and toggles → 10 (consumed by 11) · content/app languages +
`requireAltText` → 10 · `postLanguage`/history → 03 · bookmarks record layer + migration → 04
(toggle path via PostInteractionService per 01) · interaction-settings screen → 03 ·
verification-settings screen → 05 · Live Now UI → 05 (ServiceConfigRepository → 13) ·
interstitial/ProgressGuide content → 13 (slot seam → 02) · notification deep links → 07/13 shared
DeepLinkRouter.

---

## Current-state baseline (verified against code, 2026-08-24)

What Android already has: following/custom/author/list feeds with Room SWR cache; a capable
composer (images, video, facets, threadgate, languages, self-labels); thread view on
`getPostThreadV2`; profiles with 4 tabs + edit; search with 4 tabs + trends; grouped in-app
notifications; **MLS E2EE chat near-complete** (groups, reactions, encrypted images, device
management, recovery); Bluesky DMs read/reply; lists CRUD; adaptive nav; gateway OAuth;
baseline profiles + outbox/network-monitor infra (partially unwired).

Systemic issues the program fixes along the way:
- **Dead code with zero call sites:** `ContentFilterService` (labels never enforced — safety
  issue), `PostShadowManager`, `FeedTuner`, `MediaDownloadService`/`MediaShareService`,
  `OutboxManager` (fully built offline queue, never called).
- **Raw JSON bypasses:** `ProfileRepository`, `SearchRepository`, `ModerationRepository` (and
  parts of lists) hand-parse `JsonElement` instead of using the typed petrel-kotlin client.
  Policy: every task that touches these files folds in the typed-client migration.
- **Device-local-only preferences**; server prefs never written (`putPreferences` unused).
- **Single-session auth**; `MLSDatabase` singleton ignores `userDID` after first init.
- Push: social notification types explicitly logged-and-dropped; `registerPush` never called.

---

## Execution waves

Dependencies flow downward. Within a wave, tracks are independent and parallelizable
(one agent/engineer per doc lane). Sizes are the area docs' own estimates.

### Wave 0 — Spikes & cross-repo prerequisites (≤1 week, mostly probes)
Small, blocking, and cheap to answer first:
1. **nest gateway probes** (each is a one-hour curl/manual test): does it forward
   `atproto-proxy` (sendInteractions §02, registerPush §07, report-to-labeler §09) and
   `atproto-accept-labelers` (§01/§09) headers; proxy `app.bsky.draft.*` (§03),
   `searchPostsV2` + unspecced suggestion endpoints (§06),
   `chat.bsky.notification.*` (§08), full-auth `com.atproto.server.*`
   (email/2FA/app-passwords/delete, §10); allow concurrent multi-DID gateway sessions (§01);
   expose `emailConfirmed` (§12/§05/§13).
2. **Petrel SDK checks/fixes**: ATIdentifier `toString()` serializer bug (§04); default-header
   injection support (§01); `sync.getRepo` returns raw CAR bytes (§10);
   `getSuggestedOnboardingUsers` generated (§13). Fixes go through the lexicon/generator
   pipeline per workspace rules — never hand-edit generated code.
3. **Push architecture decision** (§07 OQ-1): Bluesky courier vs own relay
   (`bluesky-push-notifier`/`catbird-firehose` already exist in the workspace).
4. **Signup session decision** (§13 OQ-1): nest adoption endpoint vs signup-then-OAuth handoff.

### Wave 1 — Foundations + independent tracks (parallel)
- **01-infra** Tasks 1–8 (PreferencesRepository, LabelerDefinitionsRepository,
  ModerationEngine, moderation composables, shadow managers). *Longest pole — start first.*
- **11-media** (only prefs rows depend on 10; everything else independent): lightbox,
  autoplay coordinator, GIF pipeline.
- **03-composer** link cards, GIF picker, image/video parity, thread UI (drafts + interaction
  defaults wait for INFRA-1).
- **06-search** parser + typed migration + history + tabs (Explore modules can trail).
- **08-chat** event bus, reactions, requests, DM creation (independent of infra).
- **Quick wire-ups** from the existing gap analysis that need no new infra: outbox wiring,
  delete-post menu item, tab badges, media save/share, thread-sort param.

### Wave 2 — Infra consumers (parallel once 01 lands)
- **09-moderation** enforcement + settings + muted words + report wizard (consumes INFRA-1/2).
- **02-feeds** FeedTuner + Home pager + saved-feeds editor + feedback (INFRA-1/2/4).
- **04-post-thread** menus, bookmarks migration, threadgate/postgate, thread parity (INFRA-1/4).
- **05-profiles** tabs, pins, verification, header parity (INFRA-1/2/4).
- **07-notifications** grouping, prefs sync, activity subscriptions, push (INFRA-1/2/3).
- **10-settings-account** account ops, accessibility/languages, settings hub (INFRA-1/3).

### Wave 3 — Account/shell/growth surfaces
- **01-infra** Tasks 9–12 (AccountManager, per-DID DB scoping, switcher, saved-feeds write
  path) if not already landed in Wave 1's tail; then multi-account UI in 10/13.
- **12-lists-starterpacks** (starter packs need profiles/search integration points).
- **13-shell-onboarding** signup, onboarding, 5-tab shell, DeepLinkRouter, in-app browser,
  LinkWarning, invite friends, NUX/ProgressGuide, ServiceConfig.
- **02-feeds** video feeds (grid first, immersive player may trail).

### Effort roll-up (docs' own estimates, single engineer per lane)
01: 8–10 wk · 02: 4–6 wk · 03: ~2 wk · 04: 5–7 wk · 05: ~1.5 wk · 06: ~3 wk · 07: 3–4 wk ·
08: ~2 wk · 09: 7–9 wk · 10: 5–7 wk · 11: 5–7 wk · 12: 6–8 wk · 13: XL (~8+ wk).
**Serial total ≈ 55–70 engineer-weeks; with 4–5 parallel lanes and the wave structure above,
roughly 3–4 calendar months.** Treat as rough sizing, not commitments.

---

## Global constraints (apply to every task in every doc)

- Kotlin 2.x, 4-space indent, `kotlin.code.style=official`; explicit return types on public APIs.
- Compose M3 + `material3-adaptive`; entry composables stateless; Hilt-injected ViewModels.
- All new network calls use the **typed petrel-kotlin generated client**; `performRequest`
  escape hatches only where the plan explicitly says so (with a `PETREL-TODO` marker).
- Never hand-edit generated code (petrel-kotlin, `mlsffi`); lexicon/generator changes go
  through the Petrel pipeline with a `jj new` checkpoint first.
- Room migrations are real from now on — no `fallbackToDestructiveMigration` in new schema
  versions.
- minSdk 26 / targetSdk 35; 48dp touch targets; TalkBack semantics; dynamic type to 200%.
- Preserve: MLS chat stack, nest gateway OAuth, unified inbox, brand-token pipeline.
- Tests per task as specified in each doc (JUnit4 + MockK/Robolectric; Compose UI tests where
  UI-critical). New deps require the open-question sign-off list below.
- VCS: jj only; conventional commits (`feat:`/`fix:`…); seal each task, then `jj new`
  immediately. Don't delete files — move to `_trash/`.

## Definition of done (per area, per workspace policy)

A wave item is done only when: `:app:assembleDebug` + `:app:testDebugUnitTest` green; the
feature is **observed running on an emulator with a screenshot** (build → install → navigate →
capture); behavior matches the spec section's acceptance criteria; and the plan doc's
checkboxes are ticked. A clean compile is not done.

---

## Consolidated open questions for Josh

**Product decisions**
1. Adopt the official 5-tab shell (Home/Search/Chats/Notifications/Profile) with unified
   MLS+Bluesky Chats tab? Keep drawer as secondary feed access or drop it? (§13 OQ-4, §02)
2. New-chat UX: segmented Encrypted/Bluesky control, or default to one? Combined vs split
   unread badge? (§08)
3. Live Now, app passwords (gateway-only login makes them third-party-client-only), and the
   accent-picker palette scope. (§05, §10)
4. Offline banner: keep (Catbird divergence) or strict parity (official has none)? (§13 OQ-5)
5. List editor UX change: lock list purpose by entry point (official behavior) vs current free
   picker. (§12)

**Dependency approvals** (each individually small; approve/deny per lib)
`me.saket.telephoto` (lightbox zoom) · uCrop (image crop) · `com.google.zxing:core` (QR) ·
`sh.calvin.reorderable` (drag reorder) · ML Kit translate (~4MB + models) vs translate-URL ·
CameraX + ML Kit barcode (invite scanner) · hCaptcha SDK vs Play Integrity project (§13 OQ-2).

**Architecture decisions**
6. Thread publishing: sequential `createRecord` (partial-failure risk) vs Kotlin DAG-CBOR CID
   work for atomic `applyWrites`. (§03)
7. Push: courier (`did:web:api.bsky.app#bsky_notif`) with Catbird's Firebase project — will it
   deliver? — vs own relay. Spike first. (§07 OQ-1)
8. Signup session adoption path with nest. (§13 OQ-1)
9. Preferences migration policy: server-wins over device-local on first sync (planned). (§01)
10. `AppDatabase` multi-account scoping: ownerDid column (planned) vs per-DID files. (§01)
11. Regional/geolocation labeler authorities: defer (planned) or include. (§01/§13)
12. MLS-specific: share-post-into-MLS as URL text (planned) vs new embed payload; MLS history
    export alongside official chat export. (§04, §10)

**Cross-repo work queued by Wave 0 outcomes:** possible nest routes (header pass-through,
signup adoption, draft stash), Petrel generator fixes (ATIdentifier serializer, header
injection, missing unspecced endpoints), possible push-relay work.

---

## Deliberate divergences from the official app (documented, not accidental)

- MLS E2EE chat and the unified inbox (Catbird's flagship extension) — kept.
- nest gateway OAuth instead of on-device password/OAuth session management — kept; drives
  the Wave 0 proxy probes and the signup adoption question.
- `chat.bsky.group.*` (Catbird gateway groups) — preserved but not part of official parity.
- Deferred with rationale in docs: find-contacts flow (geo-gated), age assurance,
  geolocation service + regional authorities (open question), web-only embed dialog,
  dev/debug screens, Statsig/Sentry-parity telemetry.
