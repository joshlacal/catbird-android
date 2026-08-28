# 03 — Post Composer: Feature Spec, Gap Analysis, Implementation Plan

Area: **Post composer** (text input, embeds, link cards, GIFs, media, threads, gates, labels, languages, drafts, publishing) **plus the standalone screen that edits the global post-interaction defaults** (`/moderation/interaction-settings`, spec 1.14 / Task 12 — 09-moderation contributes only the nav row).
Parity target: official Bluesky app (`social-app/src/view/com/composer/*`, `src/state/shell/composer`, `src/lib/api/index.ts`, `src/screens/ModerationInteractionSettings/`).
Android target: `android/Catbird/app/src/main/kotlin/blue/catbird/feature/composer/` (incl. `feature/composer/interactionsettings/`), `services/posting/`.

Prefs ownership at a glance: `requireAltText` is **device-local, owned by 10-settings** (consumed here, never declared here); `postLanguage` + `postLanguageHistory` + `savePostLanguageToHistory()` are **device-local `SettingsRepository` keys owned by this doc** (Task 10); `postInteractionSettings` is **server-synced via INFRA-1** and read as `preferences.map { it.postInteractionSettings }`.

---

## Part 1 — Feature Spec

### 1.1 Composer entry contexts

**Behavior** (`social-app/src/state/shell/composer/index.tsx`): the composer opens with `ComposerOpts`:
- `replyTo` (post ref incl. author, text, `langs`, moderation), `quote` (full `PostView`, pre-cached into the resolve-link cache so quoting is instant), `mention` (pre-fills `@handle ` and highlights it), `text` (share intents; links inside are auto-extracted into a link-card/quote suggestion), `imageUris` (share intent, up to gallery cap), `videoUri` (share intent; duration probed on Android if missing), `openGallery` (auto-open media picker), `logContext`.
- Opening against a blocked/blocking author is refused with a toast ("Cannot interact with a blocked user").
- A second `openComposer` while one is open is ignored (never replace an open composer).
- On close, temp image files are purged and resolve-link/gif query caches are dropped.

**Acceptance criteria**
- All entry contexts above reachable on Android (reply, quote, mention, text/image/video share intents, FAB, open-gallery).
- Share-intent text containing a `bsky.app` post URL becomes a quote suggestion; other URLs become a link-card suggestion (at most one of each, via the suggestion algorithm in 1.4).
- Blocked-author guard present.

**Lexicon/endpoints**: none at open time except pre-cache of quote record.
**Sources**: `state/shell/composer/index.tsx`, `view/com/composer/state/composer.ts` (`createComposerState`).

### 1.2 Multi-post thread composing

**Behavior** (`state/composer.ts`, `Composer.tsx`):
- Composer state is a `ThreadDraft { posts: PostDraft[], postgate, threadgate }` plus `activePostIndex`. Each `PostDraft` has its own richtext, self labels, and embed slots (`quote`, `media`, `link`).
- "+" in footer appends a new post *after the active post*; shown only when the active post is non-empty and the next post (if any) is non-empty.
- Inactive posts render at 50% opacity; tapping focuses them. Removing a post (X button, only when >1 post) prompts "Discard post?" if it has content; active index moves to the previous post. Removing a post with an in-flight video aborts that upload.
- Publish button label: "Post" / "Post All" (thread) / "Reply". Top bar shows publishing stage text while posting.
- Empty-post filtering at publish: trailing empty posts are silently dropped; *non-trailing* empty posts trigger a "Skip empty posts?" prompt ("Post anyway" / "Keep editing").
- `canPost` requires: no missing-alt error, at least one non-empty post, and every non-empty post within 300 graphemes (link-shortened length) with no errored video.
- Publishing (`lib/api/index.ts post()`): a **single atomic `com.atproto.repo.applyWrites`** containing one `app.bsky.feed.post` create per post (TID rkeys, `createdAt` incremented 1 ms per post), plus a threadgate record (same rkey as root) when non-default, plus a postgate record per post when it has embedding rules/detached URIs. Reply refs for post N+1 use a locally computed CID of post N's record. Facet resolution/embed uploads per post run concurrently ("no waterfalls").
- If a video in a non-empty post is still compressing/uploading/processing, pressing Post enters a "publish queued" state (`publishOnUpload`), disables the button, and auto-publishes when all videos finish (aborts queue if any video errors).
- After publish: waits (retry 5×1 s) for `app.bsky.unspecced.getPostThreadV2` to show all posts before firing `onPostSuccess`; failures here are non-fatal. Success toast: "Your post was sent" / "Your reply was sent" / "Your posts were sent" + "View" action navigating to the thread.
- Error mapping: reply deleted → "The post you are replying to has been deleted."; `EmbeddingDisabledError` → "This post's author has disabled quote posts."; network error → "Post failed to upload. Please check your Internet connection and try again."

**Acceptance criteria**: thread UI with add/remove/focus semantics above; skip-empty prompt; queued publish on in-flight video; per-post embeds and labels; success/error UX as above.
**Lexicons**: `com.atproto.repo.applyWrites`, `app.bsky.feed.post`, `app.bsky.feed.threadgate`, `app.bsky.feed.postgate`, `app.bsky.unspecced.getPostThreadV2` (readiness poll), `app.bsky.feed.getPosts` (reply root resolution).
**Sources**: `Composer.tsx:1028–1353`, `state/composer.ts`, `lib/api/index.ts`.

### 1.3 Rich text, counting, mentions

**Behavior**:
- Character budget 300 graphemes, counted on **link-shortened** text (`shortenLinks(rt).graphemeLength`) — a long URL counts as its shortened display form.
- At publish, text is trimmed (leading whitespace-only lines and trailing whitespace), newlines cleaned, facets detected with handle resolution against the appview, links shortened, invalid mentions stripped.
- Mention typeahead in the input; `initMention` pre-inserts a highlighted mention.
- CharProgress ring shows remaining count; exceeding the limit blocks publish (but not typing).

**Acceptance criteria**: link-shortened grapheme counting; publish-time trim; typeahead preserved (Android already has it).
**Sources**: `lib/api/index.ts resolveRT`, `Composer.tsx` (`MAX_GRAPHEME_LENGTH = 300`, `lib/constants.ts:65`).

### 1.4 Link cards (external embeds)

**Behavior**:
- While typing, detected link facets feed `suggestLinkCardUri` (`text-input/text-input-util.ts`): a URL is auto-attached as a card only when the user has clearly finished typing it (stable across keystrokes with editing before the link, followed by whitespace, or punctuation+space). Pasted/share-intent URLs attach **immediately**. Dismissed/attached URLs are never re-suggested while still present in the text (`pastSuggestedUris`); deleting the URL from the text re-arms the suggestion. URL validity is checked with a host/domain regex (rejects bare words, private IP ranges).
- `bsky.app` post URLs fill the **quote** slot instead of the link slot; only one quote and one link at a time.
- The card slot renders only when there is **no media** (media wins; the link stays in state and text, but the external embed is not published — quote + media still both publish via `recordWithMedia`).
- Resolution (`lib/api/resolve.ts`): short links resolved first; `bsky.app` post/feed/list/starter-pack URLs (and chat-invite links — Catbird has its own MLS chat, treat as N/A) resolve to **record embeds** with `{uri, cid}`; everything else goes to the cardyb metadata proxy `GET https://cardyb.bsky.app/v1/extract?url=<enc>` → `{url, title, description, image}`; the thumbnail is downloaded, resized (≤2048px/≤1 MB), uploaded via `com.atproto.repo.uploadBlob`, and set as `external.thumb`. Missing metadata falls back to empty strings; resolution failure still allows posting the bare URL text (card shows error state and can be removed).
- Quoting a post whose author disabled quoting throws `EmbeddingDisabledError` at publish.
- Removing the link card clears self labels if there is also no media (labels only apply to media/link content).

**Acceptance criteria**: typing-stability suggestion algorithm; dismiss = never re-suggest until retyped; post-URL→quote routing; feed/list/starter-pack URLs→record embed; cardyb card with uploaded thumb; card suppressed by media at publish time; label reset rule.
**Lexicons**: `app.bsky.embed.external`, `app.bsky.embed.record`, `app.bsky.embed.recordWithMedia`, `com.atproto.identity.resolveHandle`, `app.bsky.feed.getPosts`, `app.bsky.feed.getFeedGenerator`, `app.bsky.graph.getList`, `app.bsky.graph.getStarterPack`, `com.atproto.repo.uploadBlob`.
**Sources**: `text-input/text-input-util.ts`, `lib/api/resolve.ts`, `state/queries/resolve-link.ts`, `ExternalEmbed.tsx`, `state/composer.ts` (`embed_add_uri`, `embed_remove_link`).

### 1.5 Quote posts

**Behavior**: quote renders as a lazy post preview below the text; removable (X) except the initial quote on the first post (`canRemoveQuote = index > 0 || !initQuote`). Quote + images/video/GIF publish as `recordWithMedia`. After publishing a quote post, the composer waits until the quoted post's `quoteCount` increments in the appview before invoking `onPost` (so counts refresh correctly).
**Sources**: `Composer.tsx:1247–1264, 2064–2077`, `lib/api/index.ts resolveEmbed`.

### 1.6 Images

**Behavior** (`photos/Gallery.tsx`, `state/composer.ts`, `lib/api/index.ts`):
- Up to **10 images** per post (`MAX_GALLERY_IMAGES = 10`). ≤4 images publish as legacy `app.bsky.embed.images`; 5–10 publish as `app.bsky.embed.gallery` (items are `app.bsky.embed.gallery#image`). Removing images below 5 demotes back to the legacy shape. Cap overflow: adding past the cap shows a toast; partial adds keep the first N and toast "Only X of Y images added; limit is 10".
- Sources: photo picker (multi-select), camera button, paste. Selecting images locks the media slot to images (video/GIF buttons disable); clearing media unlocks.
- Per-image controls: alt-text dialog (max 2000 chars, `MAX_ALT_TEXT`), edit/**crop** dialog (native uses a cropper; the transformed image replaces the original), remove. An "ALT" badge shows when alt is set.
- Publish: each image is compressed (≤2048 px longest edge, ≤1 MB), uploaded via `uploadBlob`, and the embed carries `alt` and **`aspectRatio {width, height}`** from the (post-crop) dimensions.
- "Require alt text" preference: **device-local**, not server-synced (official app stores it in persisted device state). On Android it is `SettingsRepository.requireAltText` (default `false`), **owned by 10-settings Task 10** — this doc only *consumes* `SettingsRepository.observeRequireAltText(): Flow<Boolean>` and creates no settings row for it. When on, any image/GIF/video missing alt blocks publish with an inline error admonition.

**Acceptance criteria**: 10-image cap with variant switching; toasts on cap; crop; aspectRatio on wire; alt-required gate.
**Sources**: `Composer.tsx:193–252, 969–994`, `state/composer.ts:167–191`, `lib/api/index.ts:331–385`, `photos/EditImageDialog*`, `photos/ImageAltTextDialog.tsx`.

### 1.7 GIF picker (Tenor/Klipy)

**Behavior** (`features/gifPicker/*`, `photos/SelectGifBtn.tsx`, `GifAltText.tsx`):
- GIF button (disabled when any media selected) opens a picker dialog: "featured" grid + search, infinite scroll, powered by the Bluesky GIF proxy `https://gifs.bsky.app/klipy/v2/featured|search?client_key=bluesky-android&…` returning Tenor-shaped `Gif` objects (`media_formats.{gif,tinygif,preview,mp4,webm}` with `dims`).
- Selecting a GIF fills the media slot (`type: 'gif'`, alt defaults to empty). Alt dialog overlays the preview ("ALT" badge).
- Publish: GIF becomes an `app.bsky.embed.external` whose `uri` is the gif URL with `?hh=<h>&ww=<w>` (+Klipy `mp4`/`webm` slugs), `title` = content description, `description` = `createGIFDescription(title, alt)` (`ALT: <alt>` convention embedded in the description, `Animated GIF` fallback), `thumb` = downloaded preview frame uploaded as a blob.

**Acceptance criteria**: featured+search picker with paging; GIF external embed with dims query params and alt-in-description convention; alt-required gate applies.
**Sources**: `features/gifPicker/queries.ts`, `lib/api/resolve.ts resolveGif`, `lib/api/index.ts:431–450`, `lib/constants.ts:185–190`.

### 1.8 Video

**Behavior** (`state/video.ts`, `videos/*`, `Composer.tsx`):
- One video per post, mutually exclusive with other media. Sources: picker, share intent, paste (web), **animated GIF files are treated as video** with `presentation: 'gif'`.
- Duration limit **3 minutes** (`VIDEO_MAX_DURATION_MS`), 10 minutes behind a feature gate; over-limit fails fast before compressing. Missing duration (share-intent URIs) is probed from metadata.
- Pipeline states: `compressing → uploading → processing → done | error`, driven by an abortable process: compress, then `app.bsky.video.getUploadLimits` (`canUpload`, message), then upload to the video service (`app.bsky.video.uploadVideo`, service-auth token minted for the PDS host with `lxm: com.atproto.repo.uploadBlob`), then poll `app.bsky.video.getJobStatus` until `JOB_STATE_COMPLETED` (blob available) or `JOB_STATE_FAILED`. A progress toolbar replaces the media buttons showing phase text ("Compressing video…", "Uploading video…", "Processing video…", GIF variants) and a progress wheel; done shows a check.
- Alt text + **captions**: dialog to set alt and attach `.vtt` subtitle files per language; captions upload as `text/vtt` blobs at publish and go into `embed.captions[{lang, file}]`.
- Publish embed: `app.bsky.embed.video { video: blobRef, alt?, captions?, aspectRatio? (omitted when 0), presentation: 'gif'|'default' }`.
- Errors surface in the top error banner including the video service `Job ID`; clearing the error clears the video. Errored videos block publish for that post; queued publish (1.2) aborts if a video errors.

**Acceptance criteria**: 3-minute limit; states + progress toolbar; publish-on-upload queueing; alt/captions; aspect-ratio guard; job-id error surfacing.
**Lexicons**: `app.bsky.video.getUploadLimits`, `app.bsky.video.uploadVideo`, `app.bsky.video.getJobStatus`, `app.bsky.embed.video`.
**Sources**: `state/video.ts`, `state/videoProgress.ts`, `Composer.tsx:404–513, 2698–2767`, `lib/media/video/upload.ts`, `lib/constants.ts:197–214`.

### 1.9 Threadgate + postgate (interaction settings)

**Behavior** (`threadgate/ThreadgateBtn.tsx`, `state/queries/threadgate/util.ts`, `state/queries/postgate/util.ts`):
- Pill above the footer (hidden on replies): "Anyone can interact" / "Interaction limited", opening the interaction settings dialog with (a) **quote setting** — allow/disallow quote posts (`postgate.embeddingRules = [app.bsky.feed.postgate#disableRule]`), and (b) **reply rules** — Everybody | Nobody | any combination of {Mentioned users, Followed users (following), Your followers, up to N of "Users in <list>"}.
- Rule mapping: everybody → `allow` undefined; nobody → `allow: []`; else `mentionRule`/`followingRule`/`followerRule`/`listRule{list}` items.
- Initial values come from the server preference `postInteractionSettings` (INFRA-1); a "save as default" checkbox persists the current dialog state back to preferences (`usePostInteractionSettingsMutation`).
- First-use tooltip nudge ("Psst! You can edit who can interact with this post."), shown once.
- On publish: threadgate record written **only for the root post and only when non-default**; postgate record per post when `embeddingRules` or `detachedEmbeddingUris` non-empty; both share the post's rkey, `createdAt`, and `post` URI.

**Acceptance criteria**: full rule set incl. lists and combinations, nobody semantics (`allow: []`), quote gating, defaults from and persisted to server preferences.
**Sources**: as above plus `Composer.tsx:2082–2152`, `lib/api/index.ts:140–168`.

### 1.10 Self labels

**Behavior** (`labels/LabelsBtn.tsx`): pill visible only when the active post has media or a link. Adult-content values `sexual` ("Suggestive"), `nudity` ("Nudity"), `porn` ("Adult") — mutually exclusive group — plus `graphic-media` ("Graphic media"). Per-post. Publishing writes `labels: {$type: com.atproto.label.defs#selfLabels, values:[{val}]}`. Labels auto-clear when the last media *and* link are removed (`embed_remove_image`/`embed_remove_video`/`embed_remove_link` reducers).
**Sources**: `labels/LabelsBtn.tsx`, `state/composer.ts:428–559`, `lib/api/index.ts:102–108`.

### 1.11 Languages

**Behavior** (`select-language/*`):
- Footer language selector shows current post language(s); selection is app-wide and **device-local** (`languagePrefs.postLanguage` + `postLanguageHistory` in the official app's persisted device schema — *not* `app.bsky.actor.getPreferences`), max 3 langs on the record. On Android these two keys live in `SettingsRepository` and are **owned by this doc** (03-composer Task 10 adds them); the sibling device-local language keys `appLanguage` / `primaryLanguage` / `contentLanguages` are owned by 10-settings Task 10 and only read here.
- `postLanguage` is a **comma-joined** BCP-47/ISO-639-1 code list (`"en"`, `"en,ja"`), capped at 3 codes. `savePostLanguageToHistory()` prepends the current `postLanguage` string to `postLanguageHistory`, removing an existing duplicate, and truncates to **6** entries.
- **Suggested language banner**: on-device language detection (ML Kit on native) over debounced text (min 10 chars); if detected ≠ current with confidence ≥0.9 (boosted for device locales), shows "Are you writing in <X>?" with accept (switches this post's language, not the global pref) / dismiss; also "nudges" (pulses) the selector, rate-limited to 10 s. Replying inherits a hint from `replyTo.langs`.
**Sources**: `select-language/SuggestedLanguage.tsx`, `select-language/PostLanguageSelect.tsx`, `Composer.tsx:318–368, 1246`.

### 1.12 Drafts (server-synced)

**Behavior** (`drafts/*`):
- **Storage model**: draft metadata lives server-side in private stash via `app.bsky.draft.*`; media stays **device-local** (files under a `bsky-draft-media/` dir keyed by `localRef.path` like `image:<nanoid>` / `video:<mime>:<nanoid>.<ext>`), so a draft opened on another device shows "missing media" placeholders (detected via `deviceId` UUID + local file existence).
- Endpoints: `app.bsky.draft.createDraft {draft} → {id}` (error `DraftLimitReached`), `updateDraft {draft+id}` (silently ignores unknown ids), `deleteDraft {id}`, `getDrafts {cursor?} → {drafts: DraftView[], cursor}` (DraftView = `{id, draft, createdAt, updatedAt}`).
- Draft shape: `posts[]` with `text` (limit **1000** graphemes, larger than post limit), `labels`, `embedGallery` (always written for images now; `embedImages` still read for back-compat), `embedVideos` (localRef+alt+captions inline as text), `embedExternals` (link URL; GIFs encoded as the gif URL with `hh/ww/alt` query params and detected by Tenor/Klipy hostname), `embedRecords` (quote strongRef); plus thread-level `threadgateAllow`, `postgateEmbeddingRules`, `deviceId`, `deviceName`.
- **Save flow**: server write first, then copy media files into local storage, then delete orphaned media (refs no longer in the draft). Saving an existing draft reuses `localRefPath`s. Text >1000 blocks save with an inline error.
- **Cancel prompt** (non-reply): content present → "Save draft?" (or "Save changes?" when editing a draft) with Save / Discard / Keep editing; over-limit text → "Discard post?" only. Replies get a plain "Discard draft?" prompt.
- **Drafts button** (top bar, hidden for replies): opens the drafts list dialog — cards show relative time, text preview, media thumbnails/missing-media notes, post/quote counts, per-draft delete (with confirm). Selecting a draft with current composer content prompts to save/discard first. Loading restores posts, media (re-runs the whole video pipeline from the local file, restoring alt+captions), quote (as bsky.app URL), link, labels, gates; marks `draftId` + `isDirty=false`.
- **Publish cleanup**: after successful publish of a loaded draft, `deleteDraft` + delete its local media.
- Dirty tracking: every state mutation sets `isDirty`; closing an unmodified loaded draft skips the prompt.

**Acceptance criteria**: full CRUD against `app.bsky.draft.*` typed client; device-local media store with orphan cleanup; missing-media UX; restore incl. video re-processing; prompts and limit errors as above.
**Sources**: `drafts/state/{api,queries,storage,schema}.ts`, `drafts/DraftsButton.tsx`, `drafts/DraftsListDialog.tsx`, `Composer.tsx:695–907, 1544–1600`.

### 1.13 Misc / hardening

- Android hardware back triggers the cancel/save prompt (`BackHandler`, `Composer.tsx:950–967`).
- Keyboard: composer is a keyboard-avoiding modal; keyboard dismissed on background.
- Alt-text reminder + error banner render inside the top bar area.
- Emoji picker is web-only; camera button native.
- The official app keeps composer state in React state only (lost on process death); Android should do better via `SavedStateHandle` (explicitly flagged as a gap in our app — improvement, not strict parity).

### 1.14 Global post-interaction-settings screen (`/moderation/interaction-settings`)

**Behavior** (`social-app/src/screens/ModerationInteractionSettings/index.tsx`, route registered in `src/routes.ts:23` as `ModerationInteractionSettings: '/moderation/interaction-settings'`, entered from the Moderation home "Interaction settings" row, `screens/Moderation/index.tsx:262–275`):
- A full **screen** (not a dialog) titled "Post Interaction Settings", with a back button and a tip admonition: "The following settings will be used as your defaults when creating new posts. You can edit these for a specific post from the composer."
- The body is the **same form component** the composer's interaction-settings dialog uses (`components/dialogs/PostInteractionSettingsDialog.tsx` → `PostInteractionSettingsForm`): "Who can reply" (Everybody / Nobody exclusive, plus combinable Mentioned users / Followed users / Your followers / the user's curate lists) and "Quote settings" (allow-quotes switch → `postgate.embeddingRules = []` or `[app.bsky.feed.postgate#disableRule]`). Here it is rendered **without** the composer-only "Set as default" (`persist`) checkbox — on this screen saving *is* setting the default.
- Initial values come from the server preference `postInteractionSettings` (INFRA-1 `BskyPreferences.postInteractionSettings`): `threadgateAllowRules` is fed through the same record→UI-setting mapper used by the composer (a **null/absent** `allow` means Everybody, an **empty list** means Nobody), and `postgateEmbeddingRules` through `createPostgateRecord`.
- **Save is enabled only when edited** (`canSave = wasEdited`, a deep-equal against the loaded values) and shows a spinner while pending. Success → toast "Settings saved". Failure → inline error admonition "Failed to save settings. Please try again." (the screen does **not** navigate away on either outcome).
- Persisting writes both halves of the pref in one call — `{threadgateAllowRules, postgateEmbeddingRules}` — and invalidates the preferences query so the composer picks the new defaults up immediately.
- While preferences are still loading the form is replaced by a centered spinner.

**Acceptance criteria**: dedicated screen at the named route; identical rule set/semantics to the composer sheet (incl. `null` = everybody vs `[]` = nobody and lists); save gated on dirtiness; toast + inline error; composer defaults reflect a save without an app restart.
**Lexicons**: `app.bsky.actor.getPreferences` / `putPreferences` (`app.bsky.actor.defs#postInteractionSettingsPref`), `app.bsky.graph.getLists` (curate lists for the list rules).
**Sources**: `screens/ModerationInteractionSettings/index.tsx`, `state/queries/post-interaction-settings.ts`, `components/dialogs/PostInteractionSettingsDialog.tsx:298+`, `screens/Moderation/index.tsx:262–275`.

---

## Part 2 — Gap Table

| # | Spec feature | Android status | Android references |
|---|---|---|---|
| 1.1 | Entry: reply/quote/mention/share text+images | **Partial** — reply/quote via nav args; share intents for text/images exist; no mention entry, no `openGallery`, no share-intent video, no blocked-author guard | `navigation/Routes.kt:27`, `services/deeplink/ShareIntentHandler.kt`, `feature/composer/PostComposerViewModel.kt:104–126` |
| 1.2 | Multi-post thread UI + atomic publish | **Absent (UI)** / partial (service): `PostingService.createThread` does sequential `createRecord`; no thread UI, no skip-empty, no queued publish | `services/posting/PostingService.kt:144–183` |
| 1.3 | Link-shortened grapheme counting; publish-time trim | **Partial** — code-point count of raw text; no link shortening in count; no trim | `PostComposerViewModel.kt:89–91, 511–514`, `services/posting/FacetDetector.kt` |
| 1.4 | Link cards (suggest, resolve, external embed) | **Absent** — `buildEmbed` has no external branch; no cardyb client; no suggestion algorithm; feed/list/starter-pack URL → record embed absent | `services/posting/PostingService.kt:275–339` |
| 1.5 | Quote UX (remove rules, quoteCount wait, embedding-disabled error) | **Partial** — quote + quote-with-media publish; no embeddingDisabled check, no post-publish wait | `PostingService.kt:284–336`, `PostComposerViewModel.kt:161–169` |
| 1.6 | Images: 10-img gallery, crop, aspectRatio, alt-required | **Partial** — ≤4 images, alt dialog present; no gallery embed, no crop, `aspectRatio` never populated, no alt-required gate | `PostComposerViewModel.kt:276–359`, `feature/composer/AltTextDialog.kt`, `PostingService.kt:357–371` |
| 1.7 | GIF picker | **Absent** | — |
| 1.8 | Video: 3-min limit, states, queued publish, captions, presentation=gif | **Partial** — single video ≤60 s ≤100 MB, upload+poll+progress; wrong duration cap, no compression, no captions, no queued publish, no job-id error UI, no gif presentation | `PostComposerViewModel.kt:375–430`, `PostingService.kt:376–441`, `feature/composer/VideoMetadataExtractor.kt` |
| 1.9 | Threadgate full rules + postgate + server defaults | **Partial** — threadgate sheet with mention/follower/following (no lists, no "nobody", no combination w/ lists); **no postgate**; no server-pref defaults / save-as-default | `feature/composer/ComposerOptionsSheets.kt:36–183`, `PostingService.kt:103–135` |
| 1.10 | Self labels incl. visibility rule + auto-clear | **Partial** — label sheet exists; shown unconditionally; labels not cleared when media removed | `ComposerOptionsSheets.kt:392–440`, `PostComposerViewModel.kt:440–442` |
| 1.11 | Language picker + suggestion banner + history | **Partial** — language sheet exists (device default); no suggestion/detection, no history, no reply-langs hint, not synced to prefs | `ComposerOptionsSheets.kt:185–390` |
| 1.12 | Drafts (`app.bsky.draft.*` + local media) | **Absent** — no repository/UI; petrel-kotlin has full generated client | `Petrel/kotlin/.../AppBskyDraft*.kt` |
| 1.13 | Cancel/save prompt, back-press guard, process-death survival | **Partial** — no discard prompt, no back guard, state lost on process death (`SavedStateHandle` only carries nav args) | `feature/composer/PostComposerScreen.kt`, `PostComposerViewModel.kt:95` |
| 1.14 | Global post-interaction-settings screen (`/moderation/interaction-settings`) | **Absent** — no screen, no route, no server-pref defaults anywhere; 09-moderation's Moderation home will link to a destination that does not yet exist | `navigation/Routes.kt:38`, `feature/settings/ModerationSettingsScreen.kt` |
| — | Typed-client purity | **Gap** — composer target fetch parses `record` as raw `JsonObject` (`text`, `reply.root`), and `PostingService` serializes records through `addTypeField` on `JsonElement` | `PostComposerViewModel.kt:128–188`, `PostingService.kt:87–99, 496–503` |

Catbird-specific behavior to preserve: nest-gateway auth (`SessionManager`), MLS chat untouched; existing mention typeahead, share-intent handler, `PostingServiceRootCidTest`-covered reply-root logic.

---

## Part 3 — Implementation Plan

**Goal**: Bring the Android composer to feature parity with the official Bluesky composer — multi-post threads, link cards, GIFs, 10-image galleries with crop/aspect-ratio, full video pipeline UX, interaction settings (threadgate+postgate) with server defaults plus the standalone screen that edits those defaults, self-label rules, language suggestions, and server-synced drafts — while preserving Catbird's nest-gateway auth and MLS stack.

**Architecture**: A new `ComposerThreadState` (parcelable, `SavedStateHandle`-backed) replaces the single-post `ComposerUiState`; `PostComposerViewModel` becomes a thin reducer over it. Network concerns split into small Hilt singletons — `LinkResolver` (cardyb + record URLs), `GifService` (Klipy proxy), `DraftRepository` (`app.bsky.draft.*` + local media store) — all speaking the typed petrel-kotlin client; `PostingService` grows external/gallery/gif embed branches and a thread publisher. UI stays in `feature/composer` as Compose M3 sheets/dialogs keyed off the state holder.

**Tech stack**: Kotlin 2.x, Jetpack Compose M3 (+ adaptive), Hilt, Room (not needed here; drafts are server+files), petrel-kotlin typed client, Ktor (via petrel), Timber, Coil (existing) for previews, ML Kit `language-id` for language detection, JUnit4 + MockK + Robolectric, Compose UI tests.

**Spec**: Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/03-composer.md`).

**Global constraints**: Kotlin 2.x with 4-space indent; Compose M3 + material3-adaptive; Hilt DI; Room where persistent cache is needed; prefer petrel-kotlin typed generated client over raw `performRequest`/`JsonElement`; Timber logging; minSdk 26; Conventional Commits sealed via jj (`feat(composer): …`); never hand-edit generated Petrel/UniFFI sources.

All paths below are relative to `android/Catbird/`.

---

### Task 1: Composer thread-state model + reducer + process-death persistence

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/state/ComposerModels.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/state/ComposerReducer.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/ComposerReducerTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Serializable
data class ComposerPostDraft(
    val id: String,
    val text: String = "",
    val labels: List<String> = emptyList(),
    val images: List<ComposerImageRef> = emptyList(),   // uri-based, cache-file backed
    val video: ComposerVideoState? = null,
    val gif: ComposerGif? = null,
    val linkUrl: String? = null,
    val dismissedLinkUrls: Set<String> = emptySet(),
    val quoteUri: String? = null,
)

@Serializable
data class ComposerThreadState(
    val posts: List<ComposerPostDraft>,
    val activePostIndex: Int = 0,
    val threadgate: List<ThreadgateSetting> = listOf(ThreadgateSetting.Everybody),
    val quotesDisabled: Boolean = false,                 // postgate disableRule
    val languages: List<String>,
    val draftId: String? = null,
    val isDirty: Boolean = false,
)

@Serializable
sealed interface ThreadgateSetting {
    @Serializable data object Everybody : ThreadgateSetting
    @Serializable data object Nobody : ThreadgateSetting
    @Serializable data object Mention : ThreadgateSetting
    @Serializable data object Following : ThreadgateSetting
    @Serializable data object Followers : ThreadgateSetting
    @Serializable data class ListRule(val listUri: String) : ThreadgateSetting
}

sealed interface ComposerAction { /* AddPost, RemovePost(postId), FocusPost(postId), UpdateText(postId, text, cursor), AddImages, RemoveImage, SetAlt, SetVideo, RemoveVideo, SetGif, SetGifAlt, AttachLink(url), DismissLink(url), RemoveQuote, SetLabels, SetThreadgate, SetQuotesDisabled, SetLanguages, RestoreFromDraft(...), MarkSaved(draftId), Clear */ }

fun composerReduce(state: ComposerThreadState, action: ComposerAction): ComposerThreadState
```
- Consumes: `SavedStateHandle` (`getStateFlow` + JSON snapshot on every reduce), existing `PostVideo`/`PostImage` domain models.

**Depends on:** — (foundation; INFRA-1 only for initial threadgate defaults, injected later in Task 7).

**Size:** L

**Steps:**
- [ ] Add `ComposerModels.kt` with the types above (kotlinx-serialization `@Serializable`; images persist as `uri` + `altText` + `width/height`; video persists as picked-uri + alt + captions metadata — transient upload progress is *not* serialized, restore re-enters `Idle`).
- [ ] Write `composerReduce` as a pure function implementing the official reducer semantics: `AddPost` inserts after active index; `RemovePost` guards `posts.size >= 2`, moves active to `max(0, index-1)`; media mutual exclusion (images xor video xor gif); label auto-clear when last media *and* link removed; `AttachLink` routes `https://bsky.app/profile/*/post/*` URLs to `quoteUri` (only if empty) else `linkUrl` (only if empty); every mutation sets `isDirty = true`.
- [ ] Rewrite `PostComposerViewModel` around `MutableStateFlow<ComposerThreadState>` + `dispatch(action)`; on each dispatch, write the JSON-encoded state into `SavedStateHandle["composerState"]`; on init, restore from it before applying nav args. Keep mention typeahead, target-post fetch, and per-image compression exactly as today (moved to operate on the active post).
- [ ] Derive `canPost`, `activePost`, `isEmptyPost(post)` (`text.isBlank() && images.isEmpty() && video == null && gif == null && linkUrl == null && quoteUri == null`) as computed properties.
- [ ] `ComposerReducerTest.kt` (JUnit4, no Robolectric) covering add/remove/focus, media exclusivity, label auto-clear, link-vs-quote routing, dirty tracking. Representative test:
```kotlin
@Test
fun `removing last image and link clears labels`() {
    var s = initialState().let { composerReduce(it, ComposerAction.SetLabels(it.posts[0].id, listOf("porn"))) }
    s = composerReduce(s, ComposerAction.AddImages(s.posts[0].id, listOf(imageRef("a"))))
    s = composerReduce(s, ComposerAction.RemoveImage(s.posts[0].id, "a"))
    assertEquals(emptyList<String>(), s.posts[0].labels)
}
```

---

### Task 2: Link suggestion + link resolution

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/services/posting/LinkCardSuggester.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/LinkResolver.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerViewModel.kt`
- Test: `app/src/test/kotlin/blue/catbird/services/posting/LinkCardSuggesterTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/LinkResolverTest.kt`

**Interfaces:**
- Produces:
```kotlin
class LinkCardSuggester {
    data class DetectedLink(val url: String, val byteEnd: Int, val textAfter: String)
    /** Port of social-app suggestLinkCardUri: returns at most one newly stable URL. */
    fun suggest(
        immediate: Boolean,                       // paste / share-intent
        next: List<DetectedLink>, prev: List<DetectedLink>,
        pastSuggested: MutableSet<String>,
    ): String?
    fun isValidUrlAndDomain(value: String): Boolean
}

sealed interface ResolvedLink {
    data class External(val uri: String, val title: String, val description: String, val thumbUrl: String?) : ResolvedLink
    data class Record(val uri: String, val cid: String, val kind: Kind) : ResolvedLink {
        enum class Kind { POST, FEED, LIST, STARTER_PACK }
    }
}
@Singleton class LinkResolver @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val httpClient: OkHttpClient,        // existing app OkHttp/Coil client for cardyb
) {
    suspend fun resolve(url: String): Result<ResolvedLink>   // in-memory LruCache(64), 1h TTL
    class EmbeddingDisabledException : Exception("Embedding is disabled for this record")
}
```
- Consumes: typed client calls `com.atproto.identity.resolveHandle`, `app.bsky.feed.getPosts` (checks `viewer.embeddingDisabled` → `EmbeddingDisabledException`), `app.bsky.feed.getFeedGenerator`, `app.bsky.graph.getList`, `app.bsky.graph.getStarterPack`; HTTP GET `https://cardyb.bsky.app/v1/extract?url=<enc>` parsed with kotlinx-serialization (`{url, title?, description?, image?}`; non-2xx or `error` field → `External` with empty title/desc, no thumb).

**Depends on:** Task 1.

**Size:** M

**Steps:**
- [ ] Implement `LinkCardSuggester.suggest` with the three stability heuristics from `text-input-util.ts` (same-text-after-uri, trailing whitespace, punctuation-then-space) plus the `pastSuggested` re-arm rule (drop entries whose URL vanished from `next`). Port the URL/domain validation regex verbatim.
- [ ] Implement `LinkResolver.resolve` branching: bsky post URL → resolve handle → `getPosts` → `Record(POST)` (throw `EmbeddingDisabledException` when flagged); feed/list/starter-pack URLs (`/profile/{a}/feed/{r}`, `/profile/{a}/lists/{r}`, `/starter-pack/{a}/{r}` and `bsky.app/start/`) → respective typed getters; else cardyb.
- [ ] Wire into the ViewModel: on `onTextChanged`, run `FacetDetector` link detection over the active post, feed the suggester (`immediate = false`; `immediate = true` for share-intent init text and paste), dispatch `AttachLink`; `DismissLink` adds to `dismissedLinkUrls` which the suggester receives as `pastSuggested`.
- [ ] `LinkCardSuggesterTest`: typing `"check google.com"` char-by-char yields no suggestion until the trailing space; dismissed URL not re-suggested until deleted and retyped:
```kotlin
@Test
fun `url suggested only after trailing space`() {
    val past = mutableSetOf<String>()
    val prev = listOf(DetectedLink("https://google.com", 10, ""))
    val next = listOf(DetectedLink("https://google.com", 10, " "))
    assertNull(suggester.suggest(false, prev, emptyList(), past))       // still typing
    assertEquals("https://google.com", suggester.suggest(false, next, prev, past))
    assertNull(suggester.suggest(false, next, next, past))              // already suggested
}
```
- [ ] `LinkResolverTest` (MockK on `ATProtoClient` network layer + OkHttp `MockWebServer` for cardyb): post URL yields `Record(POST)`; `embeddingDisabled` throws; cardyb 200 yields `External` with title/desc/thumb; cardyb 500 yields empty `External`.

---

### Task 3: External / GIF / gallery embed publishing in PostingService

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/services/posting/PostingService.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/DraftPost.kt` (add `externalLink: ResolvedLink.External?`, `gif: ComposerGif?`, allow `images.size <= 10`)
- Test: `app/src/test/kotlin/blue/catbird/services/posting/PostingServiceEmbedTest.kt`

**Interfaces:**
- Produces (new/changed private + internal API):
```kotlin
// buildEmbed precedence, matching lib/api/index.ts resolveEmbed:
// quote + media -> RecordWithMedia; media alone -> media; quote alone -> Record;
// external link only when no media; media = images(<=4)|gallery(5..10)|video|gif-external
internal suspend fun buildExternalEmbed(link: ResolvedLink.External): AppBskyEmbedExternal
internal suspend fun buildGifEmbed(gif: ComposerGif): AppBskyEmbedExternal  // uri + ?hh&ww, desc = createGifDescription(title, alt)
internal fun buildGalleryEmbed(images: List<PostImage>, blobs: List<Blob>): AppBskyEmbedGallery
internal fun createGifDescription(title: String, alt: String?): String       // "ALT: $alt" convention, "Animated GIF" fallback
```
- Consumes: `LinkResolver` (Task 2) for thumb URL, `com.atproto.repo.uploadBlob` for thumb/gif-preview blobs, generated `AppBskyEmbedExternal`, `AppBskyEmbedGallery(Image)`, `AppBskyFeedPostEmbedUnion.External/Gallery`, `AppBskyEmbedRecordWithMediaMediaUnion` (add `External` is NOT valid — recordWithMedia media is images|gallery|video|external per lexicon; use generated union variants that exist).

**Depends on:** Task 2 (for `ResolvedLink`), Task 1.

**Size:** M

**Steps:**
- [ ] Extend `buildEmbed` with `external` and `gallery` branches and the media-beats-link rule (`externalLink` ignored when images/video/gif present). Thumb: download via OkHttp, downscale to ≤2048 px / ≤1 MB JPEG (reuse the compression loop from `addImages`), `uploadBlob`, set `thumb`.
- [ ] Populate `aspectRatio` for every image from `PostImage.aspectRatio` (Task 5 fills it); keep ≤4 → `AppBskyEmbedImages`, 5–10 → `AppBskyEmbedGallery` with `AppBskyEmbedGalleryItemsUnion.Image` items.
- [ ] Add `presentation = "gif"` to `buildVideoEmbed` when the source mime is `image/gif`.
- [ ] Route quote publishing through `LinkResolver` so `EmbeddingDisabledException` maps to the user-facing message "This post's author has disabled quote posts." in the ViewModel.
- [ ] `PostingServiceEmbedTest` (Robolectric + MockK): verify the union chosen for each combination (link-only → External with uploaded thumb; images+link → Images only; 6 images → Gallery; quote+gif → RecordWithMedia(External)); verify gif description convention:
```kotlin
@Test
fun `gif embed carries dims and alt convention`() = runTest {
    val gif = ComposerGif(url = "https://media.tenor.com/x/y.gif", width = 498, height = 280,
        title = "dancing cat", previewUrl = "https://media.tenor.com/x/p.png", alt = "a cat dancing")
    val embed = service.buildGifEmbed(gif)
    assertTrue(embed.external.uri.toString().contains("hh=280") && embed.external.uri.toString().contains("ww=498"))
    assertEquals("ALT: a cat dancing", embed.external.description)
}
```

---

### Task 4: GIF picker (Klipy proxy)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/GifRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/GifPickerSheet.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerScreen.kt` (GIF toolbar button, disabled when any media present)
- Test: `app/src/test/kotlin/blue/catbird/data/repository/GifRepositoryTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/composer/GifPickerSheetTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Serializable data class ComposerGif(
    val url: String, val width: Int, val height: Int,
    val title: String, val previewUrl: String, val alt: String = "",
    val mp4Slug: String? = null, val webmSlug: String? = null,   // Klipy per-format slugs
)
@Singleton class GifRepository @Inject constructor(private val httpClient: OkHttpClient, private val json: Json) {
    data class GifPage(val gifs: List<ComposerGif>, val next: String?)
    suspend fun featured(pos: String? = null): Result<GifPage>   // GET https://gifs.bsky.app/klipy/v2/featured
    suspend fun search(query: String, pos: String? = null): Result<GifPage>  // .../klipy/v2/search?q=
}
```
Both requests send `client_key=bluesky-android`, `limit=30`, `locale=<device>`, `pos` for paging; response is Tenor-shaped `{results:[{title, content_description, media_formats:{gif:{url,dims}, preview:{url}, mp4?, webm?}}], next}` mapped into `ComposerGif`.
- Consumes: dispatches `ComposerAction.SetGif` / `SetGifAlt`; `buildGifEmbed` (Task 3) consumes `ComposerGif`.

**Depends on:** Task 1; Task 3 for publishing.

**Size:** M

**Steps:**
- [ ] Implement `GifRepository` with kotlinx-serialization DTOs (ignore unknown keys) and error mapping to `Result.failure`.
- [ ] `GifPickerSheet`: `ModalBottomSheet` (skipPartiallyExpanded) with a search `TextField` (300 ms debounce), `LazyVerticalStaggeredGrid` (2 columns phone / 3 expanded via adaptive window size class) of Coil `AsyncImage` previews, infinite scroll on `next`, empty state ("No results"), error state with retry. Featured feed loads on open, never cached across opens.
- [ ] Selected GIF renders in the composer as a preview card with remove (X) and an "ALT" chip opening the existing `AltTextDialog` re-used for GIF alt.
- [ ] Alt-required gate (Task 7 wires the preference): GIF with empty alt contributes to the missing-alt error.
- [ ] `GifRepositoryTest` with `MockWebServer`: parses a canned Klipy payload into `ComposerGif` incl. dims and preview URL; paging passes `pos`.
- [ ] `GifPickerSheetTest` (Compose UI test): typing a query and clicking the first result invokes the `onGifSelected` callback:
```kotlin
@Test
fun selectingGifInvokesCallback() {
    var selected: ComposerGif? = null
    composeRule.setContent { GifPickerSheet(pager = fakePager(listOf(gif("g1"))), onGifSelected = { selected = it }, onDismiss = {}) }
    composeRule.onNodeWithContentDescription("GIF: g1").performClick()
    assertEquals("g1", selected?.title)
}
```

---

### Task 5: Image parity — 10-image gallery, crop, aspect ratio

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerViewModel.kt` (cap 4 → 10, capture dimensions, partial-add toasts)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerScreen.kt` (gallery strip: edit/crop + alt + remove per image)
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/ImageCropScreen.kt`
- Modify: `gradle/libs.versions.toml` + `app/build.gradle.kts` (add `com.github.yalantis:ucrop:2.2.10`)
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/ComposerImageCapTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Serializable data class ComposerImageRef(
    val id: String, val uri: String,            // cache-file uri of (possibly cropped) compressed jpeg
    val altText: String = "", val width: Int, val height: Int,
    val localRefPath: String? = null,           // reused when editing a draft (Task 9)
)
sealed interface AddImagesResult { data object Full : AddImagesResult; data class Partial(val added: Int, val dropped: Int) : AddImagesResult; data object Ok : AddImagesResult }
fun applyGalleryCap(current: Int, incoming: Int): AddImagesResult   // MAX_GALLERY_IMAGES = 10
```
- Consumes: uCrop `ActivityResultContract` (freestyle crop, JPEG output into `cacheDir`); `buildGalleryEmbed`/`buildImageEmbed` (Task 3) read `width/height` into `aspectRatio`.

**Depends on:** Task 1; Task 3.

**Size:** M

**Steps:**
- [ ] Raise cap to 10 with `applyGalleryCap`; emit snackbar strings "You can only add up to 10 images per post" (full) and "Only X of Y images added; limit is 10" (partial) via a `ComposerEvent` `SharedFlow`.
- [ ] Record post-compression `width`/`height` on `ComposerImageRef` (already computed during the scale pass) and thread them into `PostImage.aspectRatio` when publishing.
- [ ] Crop: per-image "Edit" action launches uCrop with the source uri; on result, re-run the compression pass on the cropped file and replace the image in state (new dimensions, alt preserved).
- [ ] Keep the existing `AltTextDialog` (extend max length check to 2000 chars, show counter).
- [ ] `ComposerImageCapTest` (JUnit4): `applyGalleryCap(9, 3) == Partial(added=1, dropped=2)`; reducer add of 11 images keeps 10.

---

### Task 6: Video parity — limits, states, captions, queued publish

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/VideoMetadataExtractor.kt`
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/DraftPost.kt` (`MAX_VIDEO_DURATION_MS = 3 * 60_000`)
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/state/ComposerVideoState.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/posting/PostingService.kt` (captions upload, structured errors)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerScreen.kt` (upload toolbar w/ phase text + progress ring, error banner w/ job id, captions/alt dialog)
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/ComposerVideoStateTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Serializable
sealed interface ComposerVideoState {
    val uri: String; val altText: String; val captions: List<VideoCaption>
    @Serializable data class Idle(...) : ComposerVideoState
    @Serializable data class Uploading(val progress: Float, ...) : ComposerVideoState
    @Serializable data class Processing(val jobId: String, val progress: Float, ...) : ComposerVideoState
    @Serializable data class Done(val jobId: String, val blobJson: String, val width: Int, val height: Int, ...) : ComposerVideoState
    @Serializable data class Error(val message: String, val jobId: String?, ...) : ComposerVideoState
}
@Serializable data class VideoCaption(val lang: String, val vttUri: String)
class VideoUploadException(message: String, val jobId: String?) : Exception(message)
```
- Consumes: existing `uploadVideo` polling loop (refactored to emit `ComposerVideoState` via callback instead of bare `Float`); SAF document picker (`OpenDocument`, mime `text/vtt`) for captions; `app.bsky.video.getUploadLimits/uploadVideo/getJobStatus`.

**Depends on:** Task 1.

**Size:** M

**Steps:**
- [ ] Change duration cap to 3 minutes (message "Videos must be less than 3 minutes long."); keep the 100 MB size cap and probe missing duration/mime via `MediaMetadataRetriever` (share-intent path).
- [ ] Start upload **immediately on selection** (matching official behavior) instead of at post time: `addVideo` kicks off `uploadVideo` in `viewModelScope` with a cancellable `Job` stored per post id; `RemoveVideo`/`RemovePost` cancels it. State transitions dispatched as `ComposerAction.SetVideoState`.
- [ ] Queued publish: `post()` with any video not `Done` sets `publishQueued = true` (UI: disabled Post button + stage text); a collector on the state flow re-invokes publish when all videos reach `Done`, aborts the queue on `Error`.
- [ ] Captions: alt/captions dialog listing `VideoCaption` rows (language dropdown of the composer language list + `.vtt` picker); publish uploads each vtt via `uploadBlob(encoding = "text/vtt")` into `AppBskyEmbedVideo.captions`.
- [ ] Error banner: show `state.message` and "Job ID: <jobId>" when present; dismiss clears the video.
- [ ] `presentation = "gif"` when source mime is `image/gif` (picker delivers animated GIFs as video assets).
- [ ] `ComposerVideoStateTest`: a fake poll sequence `queued → processing(50) → completed(blob)` produces `Uploading → Processing → Done`; `failed` yields `Error` with jobId:
```kotlin
@Test
fun `failed job surfaces jobId in error state`() = runTest {
    every { client.jobStatusSequence() } returns listOf(status("JOB_STATE_FAILED", error = "too long"))
    val states = mutableListOf<ComposerVideoState>()
    service.uploadVideo(video) { states += it }
    val err = states.last() as ComposerVideoState.Error
    assertEquals("job-1", err.jobId); assertTrue(err.message.contains("too long"))
}
```

---

### Task 7: Thread composer UI + publishing pipeline + prompts

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerScreen.kt` (multi-post list, add-post button, per-post remove, inactive dimming, link card + gif + quote preview rendering, alt-required admonition, error banner, publishing stage text)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerViewModel.kt` (publish orchestration)
- Modify: `app/src/main/kotlin/blue/catbird/services/posting/PostingService.kt` (`createThread` gains per-post embeds/labels/langs + threadgate/postgate writes; keep sequential `createRecord` so server CIDs feed reply refs)
- Test: `app/src/test/kotlin/blue/catbird/services/posting/PostingServiceThreadTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/composer/ThreadComposerUiTest.kt`

**Interfaces:**
- Produces:
```kotlin
// PostingService
data class ThreadPublishRequest(
    val posts: List<DraftPost>,                 // each already carrying facets-source text, media, labels
    val replyTo: ReplyRef?,
    val threadgate: List<ThreadgateSetting>,
    val quotesDisabled: Boolean,
    val languages: List<String>,                // capped to 3
    val onStage: (PublishStage) -> Unit,
)
enum class PublishStage { PROCESSING, UPLOADING_IMAGES, UPLOADING_THUMB, POSTING }
suspend fun publishThread(request: ThreadPublishRequest): Result<List<String>>  // post at-uris in order
```
- Consumes: Tasks 3/5/6 embed builders; `ThreadgateSetting → AppBskyFeedThreadgateAllowUnion` mapping (everybody → `allow = null`; nobody → `allow = emptyList()`; incl. `ListRule` and `FollowerRule`); postgate record write `AppBskyFeedPostgate(post, embeddingRules = [DisableRule], createdAt)` with the post's rkey; INFRA-1 `PreferencesRepository.preferences.map { it.postInteractionSettings }` (derived per-field flow off the single `preferences: StateFlow<BskyPreferences>` — there is no per-field accessor method) for initial gate state; 10-settings `SettingsRepository.observeRequireAltText(): Flow<Boolean>` (device-local, default `false`) for the alt gate.

**Depends on:** Tasks 1, 3, 5, 6; INFRA-1.

**Size:** L

**Steps:**
- [ ] Screen: `LazyColumn` of post cards (avatar + `BasicTextField` + embeds); active card full opacity, others 50% with click-to-focus; X on active card when >1 post (confirm dialog when it has content); "+" in footer per visibility rule (`!activePost.isEmpty && (next == null || !next.isEmpty)`); footer also hosts media buttons (disabled per media lock), GIF button, language chip, char ring (link-shortened count), threadgate pill (hidden on replies), labels pill (only when active post has media/link).
- [ ] Publish flow in ViewModel: compute filtered thread (drop trailing empties; non-trailing empties → `AlertDialog` "Skip empty posts?" / "Post anyway"); block on missing alt when `SettingsRepository.requireAltText` is on; queue on in-flight video (Task 6); call `publishThread`; on success emit snackbar "Your post was sent"/"Your reply was sent"/"Your posts were sent" with "View" action navigating to `Routes.thread(rootUri)`; map `EmbeddingDisabledException` and deleted-reply errors to the official strings.
- [ ] `publishThread`: per post — detect facets (`FacetDetector`), trim text (leading blank lines + trailing whitespace), build embed, `createRecord`; thread reply refs chain server-returned `{uri, cid}` (root = first response, preserving existing root-cid logic covered by `PostingServiceRootCidTest`); after root creation write threadgate (non-default only, same rkey) and postgate (when `quotesDisabled`, one per post, same rkey). Languages capped to 3. NOTE: official app uses one atomic `applyWrites` with locally computed DAG-CBOR CIDs; we keep sequential `createRecord` to avoid client-side CID computation — see Risks + open question.
- [ ] Migrate the target-post fetch off raw `JsonObject`: use typed `app.bsky.feed.getPosts` (`AppBskyFeedGetPostsParameters(uris = listOf(uri))`) and read `record` through the generated `AppBskyFeedPost` decode (replaces `ThreadRepository.getThread` + `jsonObject["reply"]` spelunking in `PostComposerViewModel.fetchTargetPost`); reply langs from the decoded record feed the language-suggestion hint (Task 10).
- [ ] `PostingServiceThreadTest` (MockK): 3-post thread issues 3 `createRecord` calls with correct reply chaining, one threadgate write for `listOf(Nobody)` with `allow = []`, one postgate per post when `quotesDisabled`:
```kotlin
@Test
fun `nobody threadgate writes empty allow array on root rkey`() = runTest {
    service.publishThread(request(posts = listOf(draft("root"), draft("second")), threadgate = listOf(ThreadgateSetting.Nobody)))
    val tg = capturedCreates.first { it.collection.toString() == "app.bsky.feed.threadgate" }
    assertEquals(rkeyOf(capturedCreates[0]), tg.rkey)
    assertEquals(emptyList<AppBskyFeedThreadgateAllowUnion>(), decodeThreadgate(tg.record).allow)
}
```
- [ ] `ThreadComposerUiTest` (Compose): tapping "+" adds a second post card; back press with content shows the discard/save prompt.

---

### Task 8: Post interaction settings dialog (threadgate + postgate + defaults)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/PostInteractionSettingsSheet.kt` (replaces `ThreadgateSheet` in `ComposerOptionsSheets.kt`)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/ComposerOptionsSheets.kt` (remove old ThreadgateSheet; keep Language/SelfLabel sheets)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerScreen.kt` (pill label "Anyone can interact"/"Interaction limited", one-time tooltip nudge)
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/ThreadgateMappingTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/composer/PostInteractionSettingsSheetTest.kt`

**Interfaces:**
- Produces:
```kotlin
/** Reusable form body — the rule UI itself, with no sheet chrome and no Save button.
 *  Task 12 renders this same composable inside the standalone settings screen. */
@Composable fun PostInteractionSettingsForm(
    settings: List<ThreadgateSetting>, quotesDisabled: Boolean,
    myLists: List<ListRef>,                                 // ListRef(uri, name), from app.bsky.graph.getLists(actor = me)
    replySettingsDisabled: Boolean = false,                  // true on replies: "Reply settings are chosen by the author of the thread"
    onChange: (List<ThreadgateSetting>, quotesDisabled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
)

@Composable fun PostInteractionSettingsSheet(
    settings: List<ThreadgateSetting>, quotesDisabled: Boolean,
    myLists: List<ListRef>,
    isDirty: Boolean,                                        // differs from server default
    onChange: (List<ThreadgateSetting>, quotesDisabled: Boolean) -> Unit,
    onSave: (persistAsDefault: Boolean) -> Unit, onDismiss: () -> Unit,
)
fun List<ThreadgateSetting>.toAllowUnion(): List<AppBskyFeedThreadgateAllowUnion>?   // null = everybody, [] = nobody
fun threadgateSettingsFromPref(pref: AppBskyActorDefsPostInteractionSettingsPref?): Pair<List<ThreadgateSetting>, Boolean>
```
- Consumes: INFRA-1 `PreferencesRepository` — defaults read as `preferences.map { it.postInteractionSettings }` (derived from the single `preferences: StateFlow<BskyPreferences>`; INFRA-1 exposes no per-field accessor) and persisted with the INFRA-1 mutator `suspend fun setPostInteractionSettings(threadgateAllowRules: List<AppBskyFeedThreadgateAllowUnion>?, postgateEmbeddingRules: List<AppBskyFeedPostgateEmbeddingRulesUnion>): Result<Unit>` (signature per 01-infra Task 2) for "save as default"; typed `app.bsky.graph.getLists` for the user's lists; small `DataStore` boolean for the one-time tooltip nudge.

**Depends on:** Task 1; INFRA-1.

**Size:** M

**Steps:**
- [ ] Build `PostInteractionSettingsForm` as the reusable body: "Quote settings" switch (Anyone / Nobody can quote) + "Reply settings" — Everybody and Nobody as exclusive options; Mentioned / Following / Followers / each of the user's lists as multi-select chips (selecting any deselects Everybody/Nobody and vice versa; clearing every chip falls back to Everybody). It owns **no** Save button and **no** "Set as default" checkbox so Task 12 can reuse it verbatim.
- [ ] Wrap it in `PostInteractionSettingsSheet` (`ModalBottomSheet`), which adds the composer-only "Set as default" checkbox (shown when `isDirty`) and the Save button (spinner while persisting).
- [ ] Initialize composer gates from `preferences.map { it.postInteractionSettings }` at ViewModel init (replacing the current hard default).
- [ ] Pill + tooltip in the screen; hidden for replies.
- [ ] `ThreadgateMappingTest`: `[Everybody] → null`, `[Nobody] → []`, `[Mention, ListRule(u)] → [mentionRule, listRule(u)]`, round-trip through `threadgateSettingsFromPref`.
- [ ] Compose test: choosing "Nobody" disables the other reply chips and `onChange` receives `[Nobody]`.

---

### Task 9: Drafts — repository, local media store, UI, prompts

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/data/repository/DraftRepository.kt`
- Create: `app/src/main/kotlin/blue/catbird/data/repository/DraftMediaStore.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/drafts/DraftMapper.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/drafts/DraftsSheet.kt`
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerScreen.kt` (Drafts top-bar button — hidden on replies; cancel prompt: Save draft / Save changes / Discard / Keep editing; >1000-char save block)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerViewModel.kt` (save/load/cleanup orchestration, `MAX_DRAFT_GRAPHEMES = 1000`)
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/drafts/DraftMapperTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/DraftRepositoryTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Singleton class DraftRepository @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val mediaStore: DraftMediaStore,
    private val deviceIds: DeviceIdProvider,     // stable UUID in DataStore + Build.MODEL device name
) {
    data class DraftPage(val drafts: List<DraftSummary>, val cursor: String?)
    suspend fun list(cursor: String? = null): Result<DraftPage>              // app.bsky.draft.getDrafts
    suspend fun save(state: ComposerThreadState, existingId: String?): Result<String>  // create/updateDraft; returns id
    suspend fun delete(id: String, localRefs: Set<String>): Result<Unit>     // deleteDraft + media cleanup
    class DraftLimitReachedException : Exception()
}
data class DraftSummary(
    val id: String, val createdAt: Instant, val updatedAt: Instant,
    val draft: AppBskyDraftDefsDraft,
    val postCount: Int, val mediaCount: Int, val hasMissingMedia: Boolean,
    val isOriginatingDevice: Boolean, val previewText: String,
)
class DraftMediaStore @Inject constructor(@ApplicationContext ctx: Context) {
    fun save(localRefPath: String, source: Uri)      // filesDir/bsky-draft-media/<urlencoded ref>
    fun load(localRefPath: String): File?            // null when missing
    fun exists(localRefPath: String): Boolean
    fun delete(localRefPath: String)
}
object DraftMapper {
    fun toServerDraft(state: ComposerThreadState, deviceId: String, deviceName: String): Pair<AppBskyDraftDefsDraft, Map<String, Uri>> // draft + localRefPath -> source uri
    fun fromServerDraft(draft: AppBskyDraftDefsDraft, loadedMedia: Map<String, File>): ComposerThreadState
}
```
- Consumes: generated `AppBskyDraftCreateDraftInput/Output` (+ `DraftLimitReached` error name in `errorBody`), `AppBskyDraftUpdateDraftInput(AppBskyDraftDefsDraftWithId)`, `AppBskyDraftDeleteDraft`, `AppBskyDraftGetDraftsParameters`; `ComposerThreadState` (Task 1); video restore re-enters the Task 6 pipeline from the local file.

**Depends on:** Tasks 1, 4, 5, 6 (media shapes), Task 7 (publish cleanup hook).

**Size:** L

**Steps:**
- [ ] `DraftMapper.toServerDraft`: text verbatim; labels → `SelfLabels` union; images always → `embedGallery` (items of `draftEmbedImage` with `localRef.path = existing ?: "image:" + UUID`, alt); video → `embedVideos[0]` with path `"video:<mime>:<uuid>.<ext>"` + captions inlined as text (read vtt file contents); gif → `embedExternals[0]` with `?ww&hh&alt` params; link (no media) → `embedExternals[0]` bare; quote → `embedRecords[0]` strongRef (resolved via `LinkResolver`); thread gates → `threadgateAllow`/`postgateEmbeddingRules`.
- [ ] `fromServerDraft`: read both `embedImages` (legacy) and `embedGallery`; GIF detection by tenor/klipy hostname + `hh/ww` params (strip params to rebuild the gif url, recover alt); quote → bsky.app URL into `quoteUri`; non-gif external → `linkUrl`; missing media files skipped (summary flags `hasMissingMedia`); cross-device drafts load with media placeholders only.
- [ ] `save`: enforce ≤1000 graphemes per post (else fail with typed error the UI maps to "One or more posts are too long to save as a draft."); **server write first**, then persist media files, then delete orphans (`originalLocalRefs - newRefs`); map `DraftLimitReached` → "You've reached the maximum number of drafts".
- [ ] `DraftsSheet`: paged list (cursor) of draft cards — relative timestamp, preview text, thumbnail row (Coil over local files; "Media saved on another device" note when missing), post/quote count badges, per-card delete with confirm; selecting with dirty composer content prompts save/discard first; select dispatches `RestoreFromDraft` and (for videos) starts re-processing.
- [ ] Cancel prompt wiring per spec 1.12 incl. reply short-circuit ("Discard draft?" only) and the >1000-char discard-only variant; publish success of a loaded draft calls `delete(draftId, originalLocalRefs)`.
- [ ] `DraftMapperTest` (JUnit4): round-trip state → draft → state preserving text/labels/alt/gate settings; gif URL round-trip; legacy `embedImages` read path:
```kotlin
@Test
fun `gif survives draft round trip via external url params`() {
    val state = stateWithGif(ComposerGif(url = "https://media.tenor.com/a/b.gif", width = 100, height = 50, title = "", previewUrl = "p", alt = "waving"))
    val (draft, _) = DraftMapper.toServerDraft(state, "dev-1", "Pixel 9")
    val restored = DraftMapper.fromServerDraft(draft, emptyMap())
    val gif = restored.posts[0].gif!!
    assertEquals(100, gif.width); assertEquals("waving", gif.alt)
    assertEquals("https://media.tenor.com/a/b.gif", gif.url)
}
```
- [ ] `DraftRepositoryTest` (MockK): create-vs-update chosen by `existingId`; orphaned media deleted on re-save; `DraftLimitReached` error body maps to the typed exception.

---

### Task 10: Language suggestion + device-local post-language storage

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/LanguageSuggester.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt` (**this doc owns** the two composer language keys — see below)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/ComposerOptionsSheets.kt` (LanguageSheet reads/writes the composer language keys + history section)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerScreen.kt` (suggestion banner above footer)
- Modify: `gradle/libs.versions.toml` + `app/build.gradle.kts` (`com.google.mlkit:language-id:17.0.6`)
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/LanguageSuggesterTest.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/settings/PostLanguagePrefsTest.kt` (Robolectric)

**Interfaces:**
- Produces:
```kotlin
class LanguageSuggester @Inject constructor(private val identifier: LanguageIdentifierProvider) {
    data class Suggestion(val languageCode: String, val confidence: Float)
    /** Debounced (500ms) detection; null when text < 10 chars, confidence < threshold, or already selected. */
    suspend fun suggest(text: String, currentLanguages: List<String>, deviceLocales: List<String>): Suggestion?
    companion object { const val ACCEPTANCE = 0.9f; const val DEVICE_LOCALE_ACCEPTANCE = 0.6f }
}
```
- Produces (**device-local `SettingsRepository` additions owned by 03-composer**, same SharedPreferences + `observeKey` pattern as the rest of the file; 10-settings Task 10 owns `appLanguage`/`primaryLanguage`/`contentLanguages`/`requireAltText` and must not redeclare these two):
```kotlin
// SharedPreferences key "post_language", String.
// Comma-joined ISO-639-1 codes, max 3 (e.g. "en", "en,ja").
// Default: Locale.getDefault().language.ifBlank { "en" }
var postLanguage: String
fun observePostLanguage(): Flow<String>

// SharedPreferences key "post_language_history", StringSet is NOT usable (order matters):
// stored as a JSON array string of comma-joined code lists, max 6 entries, most-recent-first.
// Default: listOf(Locale.getDefault().language) + listOf("en", "ja", "pt", "de") distinct, take(6)
var postLanguageHistory: List<String>
fun observePostLanguageHistory(): Flow<List<String>>

/** Prepends the current [postLanguage] to [postLanguageHistory], removing an existing
 *  duplicate of it, then truncates to MAX_POST_LANGUAGE_HISTORY = 6. Called on publish. */
fun savePostLanguageToHistory()

companion object { const val MAX_POST_LANGUAGES = 3; const val MAX_POST_LANGUAGE_HISTORY = 6 }
```
- Consumes: ML Kit `LanguageIdentification.getClient()` behind a `LanguageIdentifierProvider` interface (fake in tests). No INFRA-1 involvement — post language is device-local in the official app too (`state/persisted/schema.ts` `languagePrefs`), so nothing here touches `BskyPreferences`.

**Depends on:** Task 1.

**Size:** S

**Steps:**
- [ ] Add `postLanguage`, `postLanguageHistory`, their observers, `savePostLanguageToHistory()`, and the two constants to `SettingsRepository` exactly as specified above (defaults seeded from `Locale.getDefault()`; history serialized with kotlinx-serialization so ordering survives).
- [ ] Implement threshold logic: accept at ≥0.9, or ≥0.6 when the candidate is among device locales; ignore `und`.
- [ ] Banner: "Are you writing in <Name>?" with accept (sets a *temporary* per-composer language override; cleared on manual selection) and dismiss; replying seeds `replyToLanguages` from the decoded parent record (Task 7) as an additional prior.
- [ ] LanguageSheet: default selection parsed from `postLanguage` instead of the raw device locale; cap 3 (`MAX_POST_LANGUAGES`) with counter; history row rendered from `postLanguageHistory`; selection writes back to `postLanguage`; publish calls `savePostLanguageToHistory()`.
- [ ] `LanguageSuggesterTest` with a fake identifier: `("hola como estas", ["en"], ["es"])` at conf 0.7 suggests `es` (device-locale boost); same at 0.5 suggests nothing; text already in `currentLanguages` suggests nothing.
- [ ] `PostLanguagePrefsTest` (Robolectric) locks the history semantics:
```kotlin
@Test
fun savePostLanguageToHistory_dedupesAndCapsAtSix() {
    val repo = SettingsRepository(ApplicationProvider.getApplicationContext())
    repo.postLanguageHistory = listOf("en", "ja", "pt", "de", "fr", "it")
    repo.postLanguage = "de"
    repo.savePostLanguageToHistory()
    assertEquals(listOf("de", "en", "ja", "pt", "fr", "it"), repo.postLanguageHistory)
    assertEquals(6, repo.postLanguageHistory.size)
}
```

---

### Task 11: Entry-context completion + polish + typed-client cleanup

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/services/deeplink/ShareIntentHandler.kt` (video share intents → composer arg)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` + `navigation/CatbirdNavHost.kt` (`mention`, `initialText`, `openGallery` args)
- Modify: `app/src/main/kotlin/blue/catbird/feature/composer/PostComposerViewModel.kt` (blocked-author guard, mention pre-fill, share-text link extraction, publish-time text trim)
- Modify: `app/src/main/kotlin/blue/catbird/services/posting/FacetDetector.kt` (expose `shortenedGraphemeLength(text): Int` used by the counter)
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/ComposerEntryTest.kt`

**Interfaces:**
- Produces:
```kotlin
// Routes.kt
fun composer(replyToUri: String? = null, quoteUri: String? = null, mention: String? = null,
             initialText: String? = null, openGallery: Boolean = false): String
// FacetDetector
fun shortenedGraphemeLength(text: String): Int   // urls count as shortened display form (host+path truncated to 27 chars + ellipsis)
```
- Consumes: decoded parent/quote author `viewer.blocking/blockedBy` from the typed `getPosts` call (Task 7) → snackbar "Cannot interact with a blocked user" + close; `LinkCardSuggester` immediate mode for `initialText`.

**Depends on:** Tasks 1, 2, 7.

**Size:** M

**Steps:**
- [ ] Share intents: `video/*` single-send routed to composer with the uri (duration probed by Task 6 path); keep existing text/image handling; `mention` entry from profile screens ("Mention" action can land later — route support now).
- [ ] `initialText` links: run immediate suggestion at init — bsky post URL → quote, other URL → link card (max one each).
- [ ] Counter: switch `charCount` to `shortenedGraphemeLength` (port `shortenLinks` truncation: display form `host + path` truncated to 27 chars: `toShortUrl`); publish-time trim of leading blank lines/trailing whitespace before facet detection.
- [ ] Blocked-author guard on target fetch.
- [ ] `ComposerEntryTest`: init with `initialText = "look https://example.com/a"` attaches the link immediately; with a bsky post URL sets `quoteUri`; `shortenedGraphemeLength("https://example.com/very/long/path/segments/here x")` counts the shortened form, not the raw URL.

---

### Task 12: Global post-interaction-settings screen (`moderation/interaction-settings`)

Implements spec 1.14. Owned here because it renders the *same* form as the composer's
interaction-settings sheet (Task 8). **09-moderation** builds only the "Interaction settings"
nav row on Moderation home and navigates to the route constant defined below; it does not
build this screen.

**Navigation ownership (normative):** this task is the SOLE declarer of the
`MODERATION_INTERACTION_SETTINGS` constant in `Routes.kt` and the SOLE registrant of its
`composable(...)` destination in `CatbirdNavHost.kt`. 09-moderation only adds a
`NavigationRow` that calls `navController.navigate(Routes.MODERATION_INTERACTION_SETTINGS)`
and touches neither file for this route — declaring it twice is a Kotlin redeclaration error.

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/interactionsettings/PostInteractionDefaultsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/composer/interactionsettings/PostInteractionDefaultsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (route constant)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (register the composable destination)
- Test: `app/src/test/kotlin/blue/catbird/feature/composer/interactionsettings/PostInteractionDefaultsViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/feature/composer/interactionsettings/PostInteractionDefaultsScreenTest.kt`

**Interfaces:**
- Produces:
```kotlin
// Routes.kt — THE route name other plans reference (09-moderation's Moderation home row
// navigates to Routes.MODERATION_INTERACTION_SETTINGS; mirrors web /moderation/interaction-settings)
const val MODERATION_INTERACTION_SETTINGS = "moderation/interaction-settings"

data class PostInteractionDefaultsUiState(
    val isLoading: Boolean = true,
    val myLists: List<ListRef> = emptyList(),          // ListRef(uri, name) — same type as Task 8
    val settings: List<ThreadgateSetting> = listOf(ThreadgateSetting.Everybody),
    val quotesDisabled: Boolean = false,
    val canSave: Boolean = false,                       // edited vs. the loaded server values
    val isSaving: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class PostInteractionDefaultsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val atProtoClient: ATProtoClient,
) : ViewModel() {
    val uiState: StateFlow<PostInteractionDefaultsUiState>
    fun onChange(settings: List<ThreadgateSetting>, quotesDisabled: Boolean)
    fun save()
}

@Composable fun PostInteractionDefaultsScreen(
    onNavigateBack: () -> Unit,
    viewModel: PostInteractionDefaultsViewModel = hiltViewModel(),
)
```
- Consumes: Task 8's `PostInteractionSettingsForm(settings, quotesDisabled, myLists, replySettingsDisabled = false, onChange)`, `List<ThreadgateSetting>.toAllowUnion()` and `threadgateSettingsFromPref(...)`; INFRA-1 `PreferencesRepository.preferences.map { it.postInteractionSettings }` for the loaded defaults (no per-field accessor exists on INFRA-1) and the INFRA-1 mutator `suspend fun setPostInteractionSettings(threadgateAllowRules: List<AppBskyFeedThreadgateAllowUnion>?, postgateEmbeddingRules: List<AppBskyFeedPostgateEmbeddingRulesUnion>): Result<Unit>` (signature per 01-infra Task 2) to persist; typed `app.bsky.graph.getLists(AppBskyGraphGetListsParameters(actor = myDid))` filtered to curate lists.

**Depends on:** Task 8 (form + mapping helpers); INFRA-1.

**Size:** S

**Steps:**
- [ ] Add `Routes.MODERATION_INTERACTION_SETTINGS` and register `PostInteractionDefaultsScreen` in `CatbirdNavHost` (`composable(Routes.MODERATION_INTERACTION_SETTINGS) { PostInteractionDefaultsScreen(onNavigateBack = navController::popBackStack) }`). Land this before 09-moderation's Moderation home task so its "Interaction settings" row has a live destination.
- [ ] ViewModel load: collect `preferencesRepository.preferences.map { it.postInteractionSettings }`, run it through `threadgateSettingsFromPref` to get `(settings, quotesDisabled)`, store that pair as the *baseline*, and mirror it into editable state; fetch curate lists in parallel. `isLoading` until the first preferences emission resolves.
- [ ] `canSave` = editable state `!=` baseline (structural equality on the `List<ThreadgateSetting>` treated as a set, plus `quotesDisabled`) — matching the official `wasEdited` deep-equal gate; the Save button is disabled otherwise.
- [ ] `save()`: `isSaving = true`; call `setPostInteractionSettings(settings.toAllowUnion(), if (quotesDisabled) listOf(AppBskyFeedPostgateEmbeddingRulesUnion.DisableRule(AppBskyFeedPostgateDisableRule())) else emptyList())`; on success reset the baseline to the saved values (so `canSave` goes false), clear `error`, and emit snackbar "Settings saved"; on failure set `error = "Failed to save settings. Please try again."` and log with Timber. **Never navigate away on either outcome.**
- [ ] Screen: M3 `Scaffold` + `TopAppBar` title "Post Interaction Settings" with a back arrow; body is a scrollable column with a tip card ("These settings will be used as your defaults when creating new posts. You can edit these for a specific post from the composer."), then `PostInteractionSettingsForm`, then an error card when `error != null`, then the Save button (`enabled = canSave && !isSaving`, `CircularProgressIndicator` while saving). While `isLoading`, replace the form with a centered spinner. No "Set as default" checkbox here — saving *is* setting the default.
- [ ] `PostInteractionDefaultsViewModelTest` (MockK on `PreferencesRepository` + the lists call):
```kotlin
@Test
fun `save writes empty allow for nobody and re-baselines canSave`() = runTest {
    every { preferencesRepository.preferences } returns MutableStateFlow(
        prefsWith(postInteractionSettings = pref(threadgateAllowRules = null, postgateEmbeddingRules = emptyList()))
    )
    coEvery { preferencesRepository.setPostInteractionSettings(any(), any()) } returns Result.success(Unit)
    val vm = PostInteractionDefaultsViewModel(preferencesRepository, atProtoClient)
    assertFalse(vm.uiState.value.canSave)                       // untouched
    vm.onChange(listOf(ThreadgateSetting.Nobody), quotesDisabled = true)
    assertTrue(vm.uiState.value.canSave)
    vm.save()
    coVerify {
        preferencesRepository.setPostInteractionSettings(
            emptyList(),                                        // Nobody => [] (not null)
            match { it.size == 1 },                             // disableRule
        )
    }
    assertFalse(vm.uiState.value.canSave)                       // baseline moved to the saved values
    assertNull(vm.uiState.value.error)
}
```
- [ ] `PostInteractionDefaultsScreenTest` (Compose UI test with a fake state holder): Save is disabled on open; selecting "Nobody" enables it; a failing save renders the error text and leaves the screen on-stack.

---

### Dependency order

```
Task 1 ──┬── Task 2 ── Task 3 ──┐
         ├── Task 4 ────────────┤
         ├── Task 5 ────────────┼── Task 7 (also INFRA-1) ──┬── Task 9
         ├── Task 6 ────────────┘                           ├── Task 11
         ├── Task 8 (INFRA-1) ── Task 12 (INFRA-1)          │
         └── Task 10 (device-local prefs only)              │
Task 9 additionally depends on Tasks 4, 5, 6 (media shapes) ┘
```
Suggested execution: 1 → {2, 5, 6} → {3, 4} → 7 → {8, 10, 11} → {9, 12}.

Cross-plan seams: 09-moderation's Moderation home links to `Routes.MODERATION_INTERACTION_SETTINGS` (Task 12) and builds only that nav row. 10-settings Task 10 owns `SettingsRepository.requireAltText` (+ `observeRequireAltText()`) and the Accessibility toggle that sets it; Task 7 here only reads it.

**Total size estimate**: 3 L + 7 M + 2 S ≈ 9–11 focused engineer-days; drafts (Task 9) and thread UI (Task 7) are the long poles.

### Risks
1. **Sequential `createRecord` vs. atomic `applyWrites`**: a mid-thread failure leaves a partial thread. Official parity requires local DAG-CBOR CID computation (`computeCid`) to pre-chain reply refs inside one `applyWrites`. Deferred; mitigate by surfacing partial-failure ("Posted N of M") and offering retry of the remainder.
2. **Cardyb/Klipy are unauthenticated Bluesky-operated proxies** — endpoints or client keys may change; isolate URLs in one constants file and fail soft (bare-URL post still works, GIF button hides on repeated failure).
3. **Draft cross-client compat**: the official client both reads legacy `embedImages` and always writes `embedGallery`; mapper tests must lock this or drafts created on Android will render wrong elsewhere.
4. **Video pipeline change** (upload-on-select + cancellation) touches the existing `PostingServiceVideoTest` surface; keep `uploadVideo`'s polling contract intact and adapt tests rather than rewriting the poller.
5. **No client-side video compression** on Android (official compresses before upload); large files may hit the 100 MB cap more often. Consider `androidx.media3` Transformer as a follow-up; not required for functional parity.
6. **uCrop** adds a third-party dependency; if undesired, fallback is aspect-preserving trim via `Bitmap.createBitmap` with a custom Compose overlay (more work, no dependency).

### Open questions for Josh
- Accept sequential `createRecord` for threads (risk 1), or invest in Kotlin DAG-CBOR CID computation now for atomic `applyWrites`?
- Is uCrop acceptable as a dependency for image cropping?
- Chat-invite link embeds (official resolves `chat.bsky.group` join links): skip, or map to Catbird's MLS invite links as a Catbird-specific extension?
- Should drafts go through the nest gateway session (`ATProtoClient` already does) — any stash/private-state caveats on the gateway side to verify before shipping Task 9?
