# 11 — Media Viewing & Playback

Area: lightbox image viewer, video playback (in-feed + fullscreen), GIF playback (Tenor/Klipy), external embed players with per-source consent, ALT/GIF badges, media save/share.

Parity target: official Bluesky app (`social-app/`), extracted from source on 2026-08-24. Android state verified against `android/Catbird/app/src/main/kotlin/blue/catbird` on the same date.

---

## Part 1 — Feature Spec

### 1.1 Lightbox (fullscreen image viewer)

Source: `social-app/src/components/Lightbox/{Lightbox.tsx,state.tsx,types.ts}`, `pager/ImagePager.tsx`, `pager/ImageItem/ImageItem.android.tsx`, `chrome/{Header.tsx,Footer.tsx,ImageMenu.tsx,PagerDots.tsx,CircleChromeButton.tsx}`, opened from `components/Post/Embed/ImageEmbed.tsx`.

**Behavior**

- A global `LightboxContext` holds at most one active lightbox: `{ images: ImageSource[], index, metricsContext? }`. `ImageSource = { uri, thumbUri, dimensions?, alt?, type: 'image' | 'circle-avi' | 'rect-avi' }`. Duplicate open requests while one is active are ignored (`state.tsx:54-64`).
- Opened from: post image embeds (single image, 2–4 grid, 5+ carousel/gallery), profile avatar (`circle-avi`), profile banner (`rect-avi`). Tapping image N opens the pager at index N with all sibling images swipeable (`ImageEmbed.tsx:75-100`).
- Full-size image URIs are prefetched to memory cache on press-in, before the tap lands (`ImageEmbed.tsx:101-108`).
- Shared-element open/close animation from the tapped thumbnail rect (measured on the UI thread at open, `state.tsx:66-91`); skipped when OS reduce-motion is on or thumb rect/dims are missing (`ImagePager.tsx:69-75` `canAnimate`).
- Pager: horizontal swipe across all images; page dots in the header show count + active index (`chrome/PagerDots.tsx`; dots, not numbers).
- Zoom: pinch (bounded between 1x and a max committed scale, with Android-style edge "bumping" so content never pans out of bounds — `ImageItem.android.tsx:108-200`), double-tap to zoom, pan while zoomed with decay/fling.
- Dismiss: vertical drag when not zoomed translates the image and, past a velocity/offset threshold, "flies away" and closes (`ImagePager.tsx:166,356` `onFlyAway`; `dismissSwipePan` at `:566`). Back button/gesture also closes.
- Chrome (header + footer) toggles on single tap; auto-hidden while zoomed or mid-dismiss-drag (`ImagePager.tsx:243,284-300`). Status bar hidden while zoomed or chrome hidden (`:375`).
- Header: overflow "Image options" menu (Share image / Save image, anchored popover — `chrome/ImageMenu.tsx`), pager dots, close button (`chrome/Header.tsx`).
- Footer: ALT-text overlay in a blurred/darkened rounded card pinned to the bottom; collapsed to 3 lines, tap to expand with spring animation; expanded content scrolls, capped at half the screen height; text is selectable via long-press (`chrome/Footer.tsx`). No footer when the image has no alt.
- Save: `useSaveImageToMediaLibrary` — requests photo-library permission, saves, toasts "Image saved" / failure / permission-denied variants (`lib/media/save-image.ts`).
- Share: system share sheet with the image file (`Lightbox.tsx:23` → `shareImageModal`).
- Orientation: the app's portrait lock is released while the lightbox is open (rotation allowed), re-locked after close (`ImagePager.tsx` `ScreenOrientation`, `PORTRAIT_UP`).

**Acceptance criteria**

- Tapping any feed/thread/profile-grid image opens a fullscreen viewer at that image, swipeable across all images of the embed.
- Pinch/double-tap zoom with pan; pan is bounded to content edges.
- Drag-down (or up) while unzoomed dismisses; Back dismisses.
- Tap toggles chrome; chrome contains close, position indicator, and a menu with Share + Save.
- ALT text renders collapsed (3 lines) with tap-to-expand; absent when no alt.
- Save writes into the device gallery (Pictures/Catbird) and surfaces success/failure; permission flow handled on API 26–28.
- Avatar and banner on profile open in the same viewer (single image).

**Lexicon**: display-only; consumes `app.bsky.embed.images#viewImage` (`thumb`, `fullsize`, `alt`, `aspectRatio`) already fetched with the feed. No network writes.

### 1.2 ALT badge on thumbnails + alt dialog

Source: `social-app/src/components/AltBadgeWithDialog.tsx`, `state/preferences/large-alt-badge.tsx`, `screens/Settings/AccessibilitySettings.tsx:36-72`.

- Images/GIFs/videos with alt text show a small "ALT" pill badge (bottom-right for images/GIFs, top-right for videos). Tapping opens an "Alt Text" dialog with the full selectable text and a Close action.
- Accessibility setting "Display larger alt text badges" (`largeAltBadge`) enlarges the badge (fontSize 8 → text_xs, padding 4 → 6).
- GIF embeds show a "GIF" pill next to the ALT pill (`VideoEmbed/GifPresentationControls.tsx:63-97`).

**Acceptance**: badge appears only when alt is non-empty; dialog shows full text; large-badge setting affects all badges live.

### 1.3 Video embeds (in-feed)

Source: `social-app/src/components/Post/Embed/VideoEmbed/index.tsx`, `VideoEmbedInner/VideoEmbedInnerNative.tsx`, `VideoVolumeContext.tsx`, `TimeIndicator.tsx`, `state/preferences/autoplay.tsx`, `screens/Settings/ContentAndMediaSettings.tsx:117-124`.

**Behavior**

- Layout: aspect ratio from `embed.aspectRatio`, clamped to at most 1:2 (tall) and a min mobile aspect of 14:9 via `ConstrainedImage` (`index.tsx:47-67`).
- Active-video policy: only one video is "active" at a time (the native `BlueskyVideoView` module marks the view closest to the viewport center); inactive videos show the thumbnail + play-button overlay. Becoming inactive resets status to pending (`index.tsx:95-103`).
- Autoplay: when the "Autoplay videos and GIFs" setting is ON (default), the active video autoplays **muted**. When autoplay is disabled, videos start only on tap, and start **unmuted** (`VideoEmbedInnerNative.tsx:70-71`: `beginMuted = isGif || (autoplayDisabled ? false : muted)`). Videos inside DM messages never autoplay.
- Mute state is **global and session-scoped**: unmuting one video unmutes subsequent videos (shared `VideoVolumeContext`), not persisted to disk. GIF-presentation videos never write to it.
- Inline controls overlay: play/pause pill (bottom-left), time-remaining countdown pill next to it, mute/unmute pill (bottom-right); tapping the video surface itself enters fullscreen (`VideoEmbedInnerNative.tsx:150-211`).
- ALT badge top-right when `embed.alt` set.
- Loading spinner over the thumbnail, throttled 100 ms to avoid flashes (`index.tsx:82`).
- Errors: error boundary shows "An error occurred while loading the video" + Retry (remounts player).
- Screen kept awake while playing (`KeepAwake`).
- `presentation == 'gif'` videos (`app.bsky.embed.video#view.presentation` hint): loop, always muted, controls are the GIF overlay (center play/pause + GIF/ALT badges), no fullscreen/mute/scrubber.
- Fullscreen (via tap): native fullscreen player with system controls/scrubber; `enterFullscreen(true)` unmutes on entry. Exiting returns to inline at the same position. No PiP in the official native app.

**Acceptance**

- Feed videos autoplay muted when visible/most-central and setting enabled; scrolling away pauses/deactivates them; only one plays at a time.
- Autoplay-off: poster + play button; tap starts unmuted playback.
- Unmuting one video causes the next activated video to start unmuted (session only).
- Tap surface → fullscreen with scrubber, unmuted; back returns inline, position preserved.
- HLS (`playlist` m3u8) plays; failure shows retry.

**Lexicon**: `app.bsky.embed.video#view` — `playlist` (HLS URI), `thumbnail`, `alt`, `aspectRatio`, `presentation` (`'video' | 'gif'`). Petrel-kotlin: `AppBskyEmbedVideoView` (has all five fields).

### 1.4 GIF embeds (Tenor / Klipy external links)

Source: `social-app/src/components/Post/Embed/ExternalEmbed/{index.tsx,Gif.tsx}`, `VideoEmbed/GifPresentationControls.tsx`, `lib/strings/embed-player.ts` (`parseTenorGif` :600+, `parseKlipyGif` :681+), `lib/gif-alt-text.ts`.

- An `app.bsky.embed.external` whose URI matches `media.tenor.com/{id}/{filename}?hh=&ww=` (id contains `AAAAC`) or `static.klipy.com/...` renders as an autoplaying looping GIF card **instead of** a link card (`ExternalEmbed/index.tsx:68-84`).
- Native playback source is an MP4 from Bluesky's proxy CDN: `https://t.gifs.bsky.app/{id with AAAAC→AAAAM}/{filename}` (no data leaks to Tenor ⇒ **exempt from embed consent**, `exemptExternalEmbedSources = {tenor, klipy}`).
- Dimensions come from `hh`/`ww` query params; aspect clamped ≥ 1:2, min mobile aspect 14:9.
- Autoplay follows the same "Autoplay videos and GIFs" setting; always muted; loops forever.
- Tap toggles play/pause (center play icon + dim scrim when paused); loading spinner until first frame.
- "GIF" pill badge bottom-right; ALT pill beside it when the description carries user alt text.
- Alt text encoding (`gif-alt-text.ts`): description `"Alt: <text>"` (user-provided, preferred → show ALT badge) vs `"ALT: <text>"` (Tenor default, not preferred → no badge, still used for a11y label).
- Giphy URLs parse to a webp still (`i.giphy.com/media/{id}/200.webp`) and go through the standard consent-gated external player path, not the GIF fast-path.

**Acceptance**: Tenor GIF posts autoplay-loop muted (setting-respecting), show GIF badge, tap pauses, no consent prompt, alt handled per prefix rule.

### 1.5 External embed players + consent (YouTube, Spotify, …)

Source: `social-app/src/components/Post/Embed/ExternalEmbed/{index.tsx,ExternalPlayer.tsx,ExternalGif.tsx}`, `components/dialogs/EmbedConsent.tsx`, `state/preferences/external-embeds-prefs.tsx`, `lib/strings/embed-player.ts`, `screens/Settings/ExternalMediaPreferences.tsx`.

**Behavior**

- Sources: `youtube`, `youtubeShorts`, `twitch`, `spotify`, `soundcloud`, `appleMusic`, `vimeo`, `giphy`, `tenor`, `klipy`, `flickr`, `bandcamp` with per-type player URIs, e.g. YouTube → `https://bsky.app/iframe/youtube.html?videoId={id}&start={seek}` (bsky-hosted iframe wrapper), Spotify → `https://open.spotify.com/embed/{type}/{id}`, Vimeo → `https://player.vimeo.com/video/{id}?autoplay=1`, SoundCloud → `https://w.soundcloud.com/player/?url=...`, Twitch → `player.twitch.tv/...&parent=`, Bandcamp → `bandcamp.com/EmbeddedPlayer/...`.
- Player area aspect/height per type (`getPlayerAspect`): 16:9 for youtube/twitch/vimeo; 9:16×1.5 for Shorts; fixed heights for music players (spotify album 380, song 232/155, soundcloud track 165, apple song 150); bandcamp 1:1; 16:9 fallback when no thumb.
- Card shows thumbnail (dimmed 30%) + centered play button. Player (a WebView) only mounts after the user taps play — "No information is sent or requested until you press play".
- First tap for an un-consented source opens the **consent dialog**: "This content is hosted by {label}. Do you want to enable external media?" with three actions: *Enable external media* (sets ALL sources to `show`), *Enable {label} only*, *No thanks* (sets that source to `hide`) (`EmbedConsent.tsx`).
- Per-source pref is tri-state `show | hide | undefined`, device-local persisted. A `hide` source renders the plain link card (no player affordance) — `ExternalEmbed/index.tsx:44-51`.
- The WebView allowlists navigation: only the player URI itself (plus `www.youtube.com` for YouTube) may load; `setSupportMultipleWindows=false` blocks ad popups; inline playback allowed; fullscreen video allowed (`ExternalPlayer.tsx:86-113`).
- Player deactivates (unmounts, stopping audio) when scrolled fully offscreen (frame-callback visibility check) and on navigation blur (`ExternalPlayer.tsx:146-189`). Keep-awake while active.
- Settings → Content & Media → External Media Preferences: per-source Show/Hide toggles (consent-exempt tenor/klipy excluded from the list) + privacy admonition.
- Non-player external links: card with 1.91:1 thumb, title (semibold, 3 lines), description (2–4 lines), divider, globe icon + nice domain; long-press shares the URL.

**Acceptance**

- YouTube/Spotify/Vimeo/etc. posts show a play-gated inline player; first-ever play per source asks consent with the three options above; "No thanks" downgrades that source to a plain link card everywhere.
- Player audio stops when scrolled away or on navigation.
- Settings screen lists sources with show/hide, persisted.

**Lexicon**: `app.bsky.embed.external#viewExternal` (`uri`, `title`, `description`, `thumb`). All parsing is client-side URL sniffing.

### 1.6 Media settings inventory

| Setting | Location (official) | Default | Storage | Owner plan |
|---|---|---|---|---|
| Autoplay videos and GIFs | Content & Media | ON | device-local persisted | **10-settings** (key `autoplayDisabled`, default `false` — autoplay is ON when `false`; storage + toggle row) |
| Per-source external embed consent | Content & Media → External Media Preferences (+ consent dialog) | unset | device-local persisted | this plan (Tasks 1, 10) |
| Display larger alt badges | Accessibility | OFF | device-local persisted | **10-settings** (key `largeAltBadgeEnabled`, default `false`; storage + toggle row) |
| Global video mute | in-player toggle | muted | in-memory, session only | this plan (Task 7) |

All are **device-local** in the official app (not part of `app.bsky.actor.putPreferences`), so this area does not depend on INFRA-1 for storage — only on the same SettingsRepository idiom.

**Ownership split (normative):** 10-settings owns the `autoplayDisabled` and `largeAltBadgeEnabled` `SettingsRepository` keys, their defaults, and their single settings toggle rows ("Autoplay videos and GIFs" in Content & Media, "Display larger alt text badges" in Accessibility). This plan **consumes** those keys read-only via `observeAutoplayDisabled(): Flow<Boolean>` and `observeLargeAltBadgeEnabled(): Flow<Boolean>` and **creates no keys, no defaults, and no settings rows for them**. Watch the polarity: the stored key is `autoplayDisabled`, so **autoplay is ON when the value is `false`** — every consumer in this plan derives `val autoplayEnabled = !autoplayDisabled` locally at the collection site.

This plan owns only the per-source external-embed consent map (Task 1) and its dedicated External Media preferences screen (Task 10).

---

## Part 2 — Gap Table

| # | Feature | Android status | Android reference |
|---|---|---|---|
| 1.1 | Lightbox: pager across embed images | **absent** (dialog shows only the tapped image) | `ui/components/PostCard.kt:865-899` `FullscreenImageDialog` (explicit placeholder) |
| 1.1 | Lightbox: pinch/double-tap zoom, pan | **absent** | — |
| 1.1 | Lightbox: drag-to-dismiss, chrome toggle, page dots | **absent** | — |
| 1.1 | Lightbox: ALT footer w/ expand | **absent** | — |
| 1.1 | Lightbox: save/share menu | **absent** — services exist with **zero call sites** | `services/media/MediaDownloadService.kt`, `MediaShareService.kt` |
| 1.1 | Save on API 26–28 | **broken if wired** — `RELATIVE_PATH` is API 29+; no legacy branch, no WRITE permission flow | `MediaDownloadService.kt:52,107` |
| 1.1 | Avatar/banner lightbox | **absent** | `feature/profile/ProfileScreen.kt:153-219` (plain AsyncImage) |
| 1.1 | Prefetch fullsize on press | **absent** | — |
| 1.2 | ALT badge + dialog on thumbnails | **absent** (alt only as contentDescription) | `PostCard.kt:817-826` |
| 1.2 | Large-alt-badge setting | **absent** — key + toggle row owned by 10-settings; this plan only reads `observeLargeAltBadgeEnabled()` | `data/settings/SettingsRepository.kt` (no key) |
| 1.3 | Video: HLS/progressive playback, play/pause/mute/progress, poster, error retry | **present** | `ui/components/CatbirdVideoPlayer.kt` |
| 1.3 | Video: in-feed autoplay policy (one active, visibility-driven) | **absent** (`autoPlay=false` hardcoded, one ExoPlayer per card) | `CatbirdVideoPlayer.kt:80,96-105`, `PostCard.kt:966-977` |
| 1.3 | Video: autoplay setting | **absent** — key + toggle row owned by 10-settings; this plan only reads `observeAutoplayDisabled()` | `SettingsRepository.kt`, `feature/settings/ContentMediaSettingsScreen.kt` |
| 1.3 | Video: global session mute | **absent** (per-instance `isMuted`) | `CatbirdVideoPlayer.kt:88` |
| 1.3 | Video: fullscreen w/ scrubber, unmute-on-enter, position handoff | **absent** | — |
| 1.3 | Video: time-remaining pill, tap-to-fullscreen surface | **partial** (elapsed/duration label; tap toggles controls) | `CatbirdVideoPlayer.kt:310-319,189-196` |
| 1.3 | Video: aspectRatio + presentation from lexicon | **absent** (16:9 hardcoded; fields dropped in mapping) | `FeedRepository.kt:869-876`, `domain/model/FeedModels.kt:111` |
| 1.3 | Keep-awake while playing | **absent** | — |
| 1.4 | Tenor/Klipy GIF playback (looping mp4, GIF badge, tap-pause) | **absent** (renders as plain link card) | `PostCard.kt:906-961` |
| 1.4 | GIF alt prefix parsing | **absent** | — |
| 1.4 | Coil GIF decoder registered | **absent** (`coil-gif` dep declared but never wired into ImageLoader) | `app/build.gradle.kts:421`, `CatbirdApplication.kt:74-84` |
| 1.5 | Embed player URL parser | **absent** | — |
| 1.5 | Inline WebView players | **absent** (card opens system browser) | `PostCard.kt:916` |
| 1.5 | Consent dialog + per-source prefs + settings screen | **absent** | — |
| 1.5 | Player deactivation on scroll-away/navigation | **absent** | — |
| 1.6 | External link card (thumb/title/desc/domain) | **present** (minor: no globe icon, no long-press share) | `PostCard.kt:906-961` |

Feed embed mapping already uses the typed petrel-kotlin client (no raw `JsonElement` in this area's path — `FeedRepository.kt:830-880`); no client-migration work needed here.

---

## Part 3 — Implementation Plan

**Goal:** Bring Catbird Android media viewing/playback to parity with the official Bluesky app: real lightbox (pager + zoom + dismiss + save/share + ALT), feed-video autoplay policy with global mute and fullscreen, Tenor/Klipy GIF playback, consent-gated external embed WebView players, and the supporting settings.

**Architecture:** A root-level `LightboxHost` overlay driven by a `LightboxController` (CompositionLocal) replaces the placeholder dialog; a `FeedPlaybackCoordinator` singleton owns one pooled ExoPlayer and elects a single active video from visibility reports, with per-item lightweight players for GIFs. External players are lazily-mounted WebViews gated by a tri-state per-source consent pref. Media prefs are device-local in the existing `SettingsRepository` (matching official behavior); this plan **adds only the per-source external-embed consent map** and **reads** the `autoplayDisabled` / `largeAltBadgeEnabled` keys that 10-settings owns.

**Tech Stack:** Kotlin 2.x, Jetpack Compose M3 (+ adaptive), Hilt, Room, Media3 1.2 (ExoPlayer + HLS + PlayerView), Coil 2.7 (+ coil-gif), Telephoto `zoomable-image-coil` (new dep), petrel-kotlin typed client, Timber, WorkManager untouched.

**Spec:** Part 1 of this document (`docs/superpowers/plans/2026-08-24-bsky-parity/11-media.md`).

**Global Constraints:** Kotlin 2.x, 4-space indent, `kotlin.code.style=official`; Compose M3 + material3-adaptive; Hilt DI; Room for persistence; petrel-kotlin typed client only (no raw JsonElement); Timber logging; minSdk 26 (legacy MediaStore path required below API 29); Conventional Commits sealed via jj (`feat(media): …`); never remove Catbird-specific MLS chat or nest-gateway OAuth code paths; `feature/composer/PostComposerScreen.kt:321` keeps compiling against `CatbirdVideoPlayer`'s existing signature.

---

### Task 1: External-embed consent map (per-source tri-state pref)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/data/settings/SettingsRepository.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/settings/ExternalEmbedPrefsRepositoryTest.kt`

**Interfaces:**
- Produces (on `SettingsRepository`):
```kotlin
enum class ExternalEmbedPref { SHOW, HIDE, UNSET }

fun getExternalEmbedPref(source: String): ExternalEmbedPref   // KEY_EXTERNAL_EMBED_PREFIX + source
fun setExternalEmbedPref(source: String, pref: ExternalEmbedPref)
fun observeExternalEmbedPref(source: String): Flow<ExternalEmbedPref>
fun setAllExternalEmbedPrefs(sources: List<String>, pref: ExternalEmbedPref)
```
- Consumes (read-only, **defined by 10-settings Task 10 — this task does not declare, default, or write them**):
```kotlin
var autoplayDisabled: Boolean                       // default false ⇒ autoplay ON when false
fun observeAutoplayDisabled(): Flow<Boolean>
var largeAltBadgeEnabled: Boolean                   // default false
fun observeLargeAltBadgeEnabled(): Flow<Boolean>
```
- Consumes: existing `observeKey` callbackFlow helper and SharedPreferences instance.

**Depends on:** none for its own key group. Consumers of `autoplayDisabled` / `largeAltBadgeEnabled` (Tasks 5, 7, 9) depend on 10-settings Task 10 having landed those keys in the same file.

**Size:** S

- [ ] Add **only** the external-embed key group to `SettingsRepository`, following the existing `KEY_ADULT_CONTENT` pattern: `private const val KEY_EXTERNAL_EMBED_PREFIX = "external_embed_"`, value stored as `"show"`/`"hide"`, absent key = `UNSET`. `setAllExternalEmbedPrefs` writes every source in a single `edit {}` batch.
- [ ] Do **not** add `KEY_AUTOPLAY_MEDIA` or `KEY_LARGE_ALT_BADGE` — 10-settings Task 10 owns `autoplayDisabled` and `largeAltBadgeEnabled`. If those keys are not yet present when this task lands, block on 10-settings rather than introducing a second key; a duplicate key would silently split the user's setting between two screens.
- [ ] Do **not** touch `ContentMediaSettingsScreen.kt` / `ContentMediaSettingsViewModel.kt` here. The "Autoplay videos and GIFs" toggle row is 10-settings Task 10's; the "External media" navigation row into `settings/external_media` is wired by this plan's Task 10 alongside the screen it opens.
- [ ] Robolectric test:
```kotlin
@RunWith(RobolectricTestRunner::class)
class ExternalEmbedPrefsRepositoryTest {
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext())

    @Test
    fun externalEmbedPref_defaultsToUnset_andRoundTrips() {
        assertEquals(ExternalEmbedPref.UNSET, repo.getExternalEmbedPref("youtube"))
        repo.setExternalEmbedPref("youtube", ExternalEmbedPref.HIDE)
        assertEquals(ExternalEmbedPref.HIDE, repo.getExternalEmbedPref("youtube"))
        repo.setAllExternalEmbedPrefs(listOf("youtube", "spotify"), ExternalEmbedPref.SHOW)
        assertEquals(ExternalEmbedPref.SHOW, repo.getExternalEmbedPref("spotify"))
    }

    @Test
    fun setAllExternalEmbedPrefs_emitsOnObserver() = runTest {
        repo.setAllExternalEmbedPrefs(listOf("vimeo"), ExternalEmbedPref.SHOW)
        assertEquals(ExternalEmbedPref.SHOW, repo.observeExternalEmbedPref("vimeo").first())
    }
}
```

### Task 2: Embed player URL parser (Kotlin port of `embed-player.ts`)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/util/embed/EmbedPlayerParser.kt`
- Create: `app/src/main/kotlin/blue/catbird/util/embed/GifAltText.kt`
- Test: `app/src/test/kotlin/blue/catbird/util/embed/EmbedPlayerParserTest.kt`

**Interfaces:**
- Produces:
```kotlin
enum class EmbedPlayerSource(val label: String) {
    YOUTUBE("YouTube"), YOUTUBE_SHORTS("YouTube Shorts"), TWITCH("Twitch"),
    SPOTIFY("Spotify"), SOUNDCLOUD("SoundCloud"), APPLE_MUSIC("Apple Music"),
    VIMEO("Vimeo"), GIPHY("GIPHY"), TENOR("Tenor"), KLIPY("KLIPY"),
    FLICKR("Flickr"), BANDCAMP("Bandcamp");
    val key: String get() = name.lowercase()   // SettingsRepository key suffix
}

data class EmbedPlayerParams(
    val type: String,                    // e.g. "youtube_video", "spotify_song", "tenor_gif"
    val playerUri: String,
    val source: EmbedPlayerSource,
    val isGif: Boolean = false,
    val hideDetails: Boolean = false,
    val dimensions: Pair<Int, Int>? = null,   // width to height
)

/** Aspect for the player area; exactly mirrors social-app getPlayerAspect. */
sealed class PlayerSize {
    data class Aspect(val ratio: Float) : PlayerSize()
    data class FixedHeight(val dp: Int) : PlayerSize()
}

object EmbedPlayerParser {
    val consentExemptSources: Set<EmbedPlayerSource> // = {TENOR, KLIPY}
    fun parse(url: String): EmbedPlayerParams?
    fun playerSize(type: String, hasThumb: Boolean, screenHeightDp: Int, widthDp: Int): PlayerSize
}

data class ParsedGifAlt(val alt: String, val isPreferred: Boolean)
fun parseAltFromGifDescription(description: String): ParsedGifAlt
```

**Depends on:** none.

**Size:** M

- [ ] Port `parseEmbedPlayerFromUrl` from `social-app/src/lib/strings/embed-player.ts` using `java.net.URI`/`android.net.Uri`. Cover: youtu.be + youtube.com/watch|shorts (playerUri `https://bsky.app/iframe/youtube.html?videoId={id}&start={seek}`), twitch (`player.twitch.tv` / `clips.twitch.tv/embed` with `parent=bsky.app`), spotify (`open.spotify.com/embed/{album|playlist|track|episode|show}/{id}`), soundcloud (`w.soundcloud.com/player/?url=…&auto_play=true&visual=false&hide_related=true`), apple music, vimeo (`player.vimeo.com/video/{id}?autoplay=1`), giphy (normalize to `https://i.giphy.com/media/{id}/200.webp`, `isGif=true`), flickr/bandcamp, and the Tenor/Klipy GIF fast-paths (`parseTenorGif`: host `media.tenor.com`, id contains `AAAAC`, require `hh`/`ww` query dims, native playerUri `https://t.gifs.bsky.app/{id.replace("AAAAC","AAAAM")}/{filename}`, `isGif=true`).
- [ ] Port `getPlayerAspect` into `playerSize` (16:9 default; shorts `9/16*1.5` (or `*1.75` when screenHeightDp < 600); spotify album/playlist + apple album/playlist + soundcloud set → FixedHeight(380); spotify song → 232 (155 when width ≤ 300dp); soundcloud track → 165; apple song → 150; bandcamp → 1:1).
- [ ] Port `gif-alt-text.ts`: `"Alt: "` prefix → preferred, `"ALT: "` → not preferred, otherwise raw text not preferred.
- [ ] JUnit tests with real-world URLs, one per source, plus negatives:
```kotlin
class EmbedPlayerParserTest {
    @Test
    fun parsesTenorGifWithDims() {
        val p = EmbedPlayerParser.parse(
            "https://media.tenor.com/abcAAAACdef/cat.gif?hh=270&ww=480")
        requireNotNull(p)
        assertEquals(EmbedPlayerSource.TENOR, p.source)
        assertTrue(p.isGif)
        assertEquals(480 to 270, p.dimensions)
        assertEquals("https://t.gifs.bsky.app/abcAAAAMdef/cat.gif", p.playerUri)
    }

    @Test
    fun tenorWithoutDims_isRejected() {
        assertNull(EmbedPlayerParser.parse("https://media.tenor.com/abcAAAACdef/cat.gif"))
    }

    @Test
    fun parsesYoutubeWatchUrl() {
        val p = EmbedPlayerParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=43s")
        assertEquals("youtube_video", requireNotNull(p).type)
        assertTrue(p.playerUri.contains("videoId=dQw4w9WgXcQ") && p.playerUri.contains("start=43"))
    }
}
```

### Task 3: Coil GIF decoding + MediaDownloadService API-26 compatibility

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/CatbirdApplication.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/media/MediaDownloadService.kt`
- Modify: `app/src/main/kotlin/blue/catbird/services/media/MediaShareService.kt`
- Test: `app/src/test/kotlin/blue/catbird/services/media/MediaDownloadServiceTest.kt`

**Interfaces:**
- Produces (added to `MediaShareService`):
```kotlin
suspend fun shareMediaFromUrl(url: String, mimeType: String): Result<Unit> // download → cache file → ACTION_SEND
```
- `MediaDownloadService.saveBytesToGallery` / `downloadAndSaveFromUrl` signatures unchanged; behavior fixed below API 29.

**Depends on:** none.

**Size:** S

- [ ] `CatbirdApplication.newImageLoader()`: append
```kotlin
.components {
    if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory())
    else add(GifDecoder.Factory())
}
```
(`coil-gif` is already on the classpath, `app/build.gradle.kts:421`; this makes static `.gif` stills/animations render anywhere Coil loads them, e.g. giphy webp fallbacks and gif avatars).
- [ ] Fix `MediaDownloadService`: `RELATIVE_PATH`/`IS_PENDING` only on `Build.VERSION.SDK_INT >= 29`. Legacy branch (26–28): write the file into `Environment.getExternalStoragePublicDirectory(DIRECTORY_PICTURES)/Catbird` and insert with `MediaStore.Images.Media.DATA`; document that callers must hold `WRITE_EXTERNAL_STORAGE` there (Task 4 handles the runtime request). Replace `URL(url).readBytes()` with a streamed copy to avoid buffering whole videos in memory.
- [ ] Add `MediaShareService.shareMediaFromUrl` (Dispatchers.IO download into `shared_media` cache dir, then existing `launchShareIntent`).
- [ ] Robolectric test asserting a `saveBytesToGallery` insert lands in `MediaStore.Images` on SDK 29 config and that the legacy branch is selected on SDK 26 (`@Config(sdk = [26])` / `[29]`), e.g.:
```kotlin
@Test
@Config(sdk = [29])
fun saveBytes_usesRelativePath_onQ() = runTest {
    val result = service.saveBytesToGallery(byteArrayOf(1, 2, 3), "t", "image/png")
    assertTrue(result.isSuccess)
}
```

### Task 4: Lightbox (pager + zoom + dismiss + chrome + save/share)

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/lightbox/LightboxController.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/lightbox/LightboxOverlay.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/lightbox/LightboxViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (wrap NavHost in a Box; render `LightboxHost` above it; provide `LocalLightboxController`)
- Modify: `app/src/main/kotlin/blue/catbird/app/build.gradle.kts` + `gradle/libs.versions.toml` (add `me.saket.telephoto:zoomable-image-coil:0.13.0`)
- Test: `app/src/test/kotlin/blue/catbird/ui/lightbox/LightboxControllerTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/lightbox/LightboxOverlayTest.kt`

**Interfaces:**
- Produces:
```kotlin
data class LightboxImage(
    val fullsizeUri: String,
    val thumbUri: String?,
    val alt: String?,
    val aspectRatio: Pair<Int, Int>? = null,
)

data class LightboxRequest(val images: List<LightboxImage>, val initialIndex: Int)

@Singleton
class LightboxController @Inject constructor() {
    val current: StateFlow<LightboxRequest?>
    fun open(request: LightboxRequest)   // ignored if one is already open (parity: state.tsx:54)
    fun close(): Boolean                 // true if something was open
}

val LocalLightboxController = staticCompositionLocalOf<LightboxController> { error("not provided") }

@Composable fun LightboxHost(controller: LightboxController)  // renders LightboxOverlay when current != null

@HiltViewModel
class LightboxViewModel @Inject constructor(
    private val downloadService: MediaDownloadService,
    private val shareService: MediaShareService,
) : ViewModel() {
    val snackbarMessage: StateFlow<String?>
    fun saveImage(uri: String)     // downloadService.downloadAndSaveFromUrl(uri, mimeType = "image/jpeg")
    fun shareImage(uri: String)    // shareService.shareMediaFromUrl(uri, "image/jpeg")
    fun consumeSnackbar()
}
```
- Consumes: `MediaDownloadService`, `MediaShareService` (Task 3), Telephoto `rememberZoomableImageState` / `ZoomableAsyncImage`.

**Depends on:** Task 3.

**Size:** L

- [ ] `LightboxController`: `MutableStateFlow<LightboxRequest?>`; `open` no-ops when already non-null; Hilt `@Singleton`, also injected into `LightboxHost` site via `hiltViewModel`-free constructor injection at the activity level (obtain via `EntryPointAccessors` or provide from `MainActivity`'s Hilt graph and pass down).
- [ ] `LightboxOverlay` composition (rendered above NavHost, full-screen, `Color.Black` scrim):
    - `HorizontalPager(state = rememberPagerState(initialPage = request.initialIndex) { images.size })`; each page a Telephoto `ZoomableAsyncImage(model = fullsizeUri, placeholderMemoryCacheKey = thumbUri)` — gives pinch/double-tap/pan with edge bounds out of the box; `onClick = { chromeVisible = !chromeVisible }`.
    - Drag-to-dismiss: when `zoomableState.zoomFraction == 0f`, a vertical `detectVerticalDragGestures` layer translates the page and fades the scrim (`alpha = 1f - (offsetY.absoluteValue / dismissDistance).coerceIn(0f, 0.6f)`); past `120.dp` offset or `2000f` velocity call `controller.close()`, else spring back. Pager swiping stays horizontal-only so gestures don't conflict.
    - `BackHandler(enabled = true) { controller.close() }`.
    - Chrome auto-hides while zoomed (`zoomFraction > 0f`) or mid-drag; system bars hidden with chrome via `WindowInsetsControllerCompat.hide(systemBars())`, restored on dispose.
- [ ] Chrome header (respects status-bar insets): overflow `IconButton` → `DropdownMenu` with "Share image" / "Save image" (calls `LightboxViewModel`); centered page dots (`Row` of 8.dp circles, active = white, inactive = white@40%, shown only when `images.size > 1`, capped at 10 dots with the active window sliding); close `IconButton` right.
- [ ] Footer ALT overlay (only when `alt` non-blank): rounded 12.dp card, `Color.Black.copy(alpha = 0.7f)` background (spec: Android uses flat 0.7 overlay), `Text(maxLines = if (expanded) Int.MAX_VALUE else 3)` inside a `verticalScroll` capped at `maxHeight = screenHeight / 2`, click toggles `expanded` with `animateContentSize()`; `SelectionContainer` for selectable text.
- [ ] Save permission flow: on API 26–28 wrap `saveImage` in `rememberLauncherForActivityResult(RequestPermission())` for `WRITE_EXTERNAL_STORAGE`; denied → snackbar "Images cannot be saved unless permission is granted." API 29+ needs no permission. Success snackbar "Image saved".
- [ ] Prefetch parity: expose `fun prefetch(context: Context, uris: List<String>)` helper using Coil `ImageRequest` + `context.imageLoader.enqueue`, called by embeds on press (wired in Task 5).
- [ ] Unit test (`LightboxControllerTest`): open-while-open is ignored; `close()` returns true only when open.
- [ ] Compose UI test:
```kotlin
@Test
fun altFooter_expandsOnTap() {
    composeRule.setContent {
        LightboxOverlay(
            request = LightboxRequest(listOf(LightboxImage("u", null, alt = LONG_ALT)), 0),
            onClose = {}, onSave = {}, onShare = {},
        )
    }
    composeRule.onNodeWithText(LONG_ALT, substring = true).performClick()
    // after expand the node reports > 3 lines via semantics text layout assertion helper
}
```

### Task 5: Wire lightbox call sites + ALT badge component

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/components/AltBadge.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (delete `FullscreenImageDialog` placeholder; `ImageEmbed` opens the lightbox with the full image list + index; add badges)
- Modify: `app/src/main/kotlin/blue/catbird/feature/profile/ProfileScreen.kt` (avatar + banner tap → lightbox single-image)
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/components/AltBadgeTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Composable
fun AltBadge(
    text: String,
    modifier: Modifier = Modifier,
    large: Boolean = false,       // driven by SettingsRepository.observeLargeAltBadgeEnabled() (key owned by 10-settings)
)   // "ALT" pill; onClick opens an AlertDialog(title = "Alt Text", text = SelectionContainer(text), confirm = "Close")

@Composable
fun GifBadge(modifier: Modifier = Modifier, large: Boolean = false)  // static "GIF" pill, not clickable
```
- Consumes: `LocalLightboxController` (Task 4); `SettingsRepository.observeLargeAltBadgeEnabled(): Flow<Boolean>` — read-only, key/default/toggle row owned by **10-settings Task 10**; this task adds no settings row.

**Depends on:** Task 4; 10-settings Task 10 (for `largeAltBadgeEnabled`).

**Size:** M

- [ ] `ImageEmbed` in PostCard: replace `fullscreenImage` state with
```kotlin
val lightbox = LocalLightboxController.current
val items = images.map { LightboxImage(it.fullsize, it.thumb, it.alt.ifBlank { null }, it.aspectRatio) }
// per image click:
Modifier.clickable { lightbox.open(LightboxRequest(items, index)) }
```
and remove `FullscreenImageDialog` entirely. Add press-time prefetch of `fullsize` URIs.
- [ ] Overlay `AltBadge` bottom-right (padding 4.dp) on every image in the 1-image and grid layouts when `alt` non-blank; keep `contentDescription = alt` for TalkBack; badge `large` collected once in `PostEmbed` from `settings.observeLargeAltBadgeEnabled().collectAsStateWithLifecycle(initialValue = false)` and passed down (10-settings owns the key and its Accessibility toggle row — do not add one here).
- [ ] `ProfileScreen`: avatar and banner get `Modifier.clickable { lightbox.open(LightboxRequest(listOf(LightboxImage(avatarUrl, null, null)), 0)) }` (guard null URLs). Content descriptions "View profile picture" / "View banner".
- [ ] Compose UI test: `AltBadge` renders "ALT", click shows dialog containing the alt text, dialog Close dismisses.

### Task 6: Feed video model plumbing (aspectRatio + presentation)

**Files:**
- Modify: `app/src/main/kotlin/blue/catbird/domain/model/FeedModels.kt`
- Modify: `app/src/main/kotlin/blue/catbird/data/repository/FeedRepository.kt` (both `toMediaEmbed` and the `AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedVideoView` branch at :869)
- Modify: `app/src/main/kotlin/blue/catbird/data/local/db/AppDatabaseConverters.kt`
- Test: `app/src/test/kotlin/blue/catbird/data/repository/FeedEmbedMappingTest.kt`

**Interfaces:**
- Produces:
```kotlin
data class Video(
    val thumbnail: String?,
    val playlist: String,
    val alt: String?,
    val aspectRatio: Pair<Int, Int>? = null,
    val isGifPresentation: Boolean = false,   // AppBskyEmbedVideoView.presentation == "gif"
) : FeedEmbed()
```
- Consumes: `AppBskyEmbedVideoView.aspectRatio: AppBskyEmbedDefsAspectRatio?`, `.presentation: String?` (petrel-kotlin generated, verified present).

**Depends on:** none.

**Size:** S

- [ ] Extend `FeedEmbed.Video` with the two new defaulted fields; map `vv.aspectRatio?.let { it.width to it.height }` and `vv.presentation == "gif"` in `FeedRepository`.
- [ ] Mirror in `FeedEmbedDto`/Room converters (`AppDatabaseConverters.kt:168-220`) with nullable/defaulted JSON fields so previously-cached rows deserialize (kotlinx.serialization defaults handle absence — no Room schema migration since embeds are serialized JSON columns).
- [ ] Unit test: build an `AppBskyEmbedVideoView` fixture with aspectRatio 640x360 + presentation "gif", assert mapping:
```kotlin
@Test
fun videoView_mapsAspectAndGifPresentation() {
    val embed = mapped(videoViewFixture(width = 640, height = 360, presentation = "gif"))
    val video = assertIs<FeedEmbed.Video>(embed)
    assertEquals(640 to 360, video.aspectRatio)
    assertTrue(video.isGifPresentation)
}
```

### Task 7: Feed playback coordinator + autoplay + global mute + video controls parity

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/video/FeedPlaybackCoordinator.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/video/FeedVideoEmbed.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (`VideoEmbed` → `FeedVideoEmbed`)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt` (provide `LocalFeedPlaybackCoordinator`)
- Test: `app/src/test/kotlin/blue/catbird/ui/video/FeedPlaybackCoordinatorTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Singleton
class FeedPlaybackCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) {
    val activeKey: StateFlow<String?>          // post uri + embed index
    /** Derived: !settings.observeAutoplayDisabled() — key owned by 10-settings. */
    val autoplayEnabled: StateFlow<Boolean>
    val muted: StateFlow<Boolean>              // global session mute, initial true; NOT persisted
    fun setMuted(muted: Boolean)
    fun reportVisibility(key: String, visibleFraction: Float, centerDistancePx: Float)
    fun reportGone(key: String)                // composable left composition
    fun requestActivation(key: String)         // explicit tap when autoplay off
    /** Lazily created, shared ExoPlayer (HLS-capable). Attach only when key == activeKey. */
    fun acquirePlayer(key: String, mediaUri: String): ExoPlayer
    fun releasePlayer(key: String)
    fun pauseAll()                             // navigation away / lifecycle ON_PAUSE
}

val LocalFeedPlaybackCoordinator = staticCompositionLocalOf<FeedPlaybackCoordinator> { error("not provided") }

@Composable
fun FeedVideoEmbed(
    video: FeedEmbed.Video,
    postUri: String,
    modifier: Modifier = Modifier,
)
```
- Consumes: `SettingsRepository.observeAutoplayDisabled(): Flow<Boolean>` — read-only, key/default/toggle row owned by **10-settings Task 10**; the coordinator inverts it once (`autoplayEnabled = observeAutoplayDisabled().map { !it }.stateIn(scope, Eagerly, true)`) and every other site in this plan reads `coordinator.autoplayEnabled`. Also consumes `FeedEmbed.Video` (Task 6), `AltBadge`/`GifBadge` (Task 5), Media3 `ExoPlayer` + `HlsMediaSource` (already wired in `CatbirdVideoPlayer`).

**Depends on:** Task 5, Task 6; 10-settings Task 10 (for `autoplayDisabled`).

**Size:** L

- [ ] Election policy (parity with the native module's "closest to center wins"): coordinator keeps a map `key -> (fraction, centerDistance)`; every report debounced 100 ms recomputes: candidates with `fraction >= 0.5`, winner = min `centerDistance`; winner becomes `activeKey` when `autoplayEnabled.value` (i.e. `!settings.autoplayDisabled`), else `activeKey` only changes via `requestActivation`. `reportGone` removes and, if it was active, clears `activeKey`.
- [ ] Single pooled `ExoPlayer` (`ExoPlayer.Builder(context).build()`, `repeatMode = REPEAT_MODE_ONE`); `acquirePlayer` swaps `setMediaItem(MediaItem.fromUri(mediaUri))` + `prepare()` when the key changes and applies `volume = if (muted.value) 0f else 1f`; collector keeps volume in sync with `muted`. GIF-presentation videos force `volume = 0f` and never call `setMuted`.
- [ ] `FeedVideoEmbed`:
    - Visibility reporting via `Modifier.onGloballyPositioned { coords -> coordinator.reportVisibility(key, coords.visibleFraction(windowBounds), coords.centerDistance(windowBounds)) }` (helpers computed from `boundsInWindow()` vs `LocalWindowInfo` size); `DisposableEffect { onDispose { coordinator.reportGone(key); coordinator.releasePlayer(key) } }`.
    - Aspect: `ratio = (aspectRatio?.let { (w, h) -> w.toFloat() / h }) ?: 16f / 9f`, clamped `coerceAtLeast(0.5f)` (max 1:2 tall), container also `heightIn(max = 9f/14f * width)` equivalent via `aspectRatio(ratio.coerceAtLeast(14f / 9f))` only in feed context — implement exactly: `displayRatio = max(ratio, 14f/9f)` when `ratio > 14f/9f` is false… keep it simple and match official: `constrained = max(ratio, 0.5f)`; feed min mobile aspect `14/9` applied by capping rendered height.
    - Inactive state: poster `AsyncImage(thumbnailUrl)` + centered `PlayButtonIcon` (autoplay off) or nothing while activation pending (autoplay on); tap → `requestActivation`.
    - Active state: `AndroidView(PlayerView, useController = false)` attached to the pooled player, `playWhenReady = true`; overlay controls: play/pause pill bottom-left, time-remaining pill (`"-m:ss"` from `duration - currentPosition`, polled 500 ms) beside it, mute pill bottom-right toggling `coordinator.setMuted`; **tap on the video surface opens fullscreen** (Task 8); `AltBadge` top-right when alt non-blank; `Modifier.keepScreenOn()` (`AndroidView` flag `FLAG_KEEP_SCREEN_ON`) while playing; loading spinner throttled 100 ms (`produceState` + delay); error → thumbnail + "Couldn't play video" + Retry icon re-preparing the player.
    - GIF-presentation (`video.isGifPresentation`): loop muted, overlay = center play/pause toggle + `GifBadge` + `AltBadge` bottom-right, no fullscreen/mute/time.
- [ ] `PostCard.VideoEmbed` → call `FeedVideoEmbed(video, postUri)`; **leave `CatbirdVideoPlayer` untouched** for `PostComposerScreen.kt:321` (local file preview — no coordinator there).
- [ ] Provide the coordinator via CompositionLocal in `CatbirdNavHost` (from a Hilt entry point); call `pauseAll()` in a `LifecycleEventObserver` on `ON_PAUSE` and on nav destination change.
- [ ] Unit test with fake reports:
```kotlin
@Test
fun mostCentralVisibleVideo_becomesActive() = runTest {
    coordinator.reportVisibility("a", 0.9f, 400f)
    coordinator.reportVisibility("b", 1.0f, 80f)
    advanceTimeBy(150)
    assertEquals("b", coordinator.activeKey.value)
    coordinator.reportGone("b")
    advanceTimeBy(150)
    assertEquals("a", coordinator.activeKey.value)
}

@Test
fun autoplayDisabled_requiresExplicitActivation() = runTest {
    settings.autoplayDisabled = true   // 10-settings key; autoplay is ON only when false
    coordinator.reportVisibility("a", 1.0f, 0f)
    advanceTimeBy(150)
    assertNull(coordinator.activeKey.value)
    coordinator.requestActivation("a")
    assertEquals("a", coordinator.activeKey.value)
}
```

### Task 8: Fullscreen video

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/video/VideoFullscreenDialog.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/video/FeedVideoEmbed.kt` (surface tap opens it)
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/video/VideoFullscreenDialogTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Composable
fun VideoFullscreenDialog(
    playerKey: String,
    mediaUri: String,
    alt: String?,
    coordinator: FeedPlaybackCoordinator,
    onDismiss: () -> Unit,
)
```
- Consumes: `FeedPlaybackCoordinator.acquirePlayer` (same pooled player ⇒ position continuity for free).

**Depends on:** Task 7.

**Size:** M

- [ ] Full-screen `Dialog(properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false))`, black background, immersive (hide system bars, restore on dismiss).
- [ ] `PlayerView` with `useController = true` (Media3 default controller = scrubber + play/pause + position/duration), attached to the pooled player; **on entry call `coordinator.setMuted(false)`** (parity: `enterFullscreen(true)` unmutes) and `player.volume = 1f`.
- [ ] Rotation: dialog content honors landscape; no orientation force-lock (activity already unlocked). `BackHandler` + close button (top-start, inset-aware) dismiss; on dismiss the inline embed keeps playing at the current position (player never detached from the pool, only the `PlayerView` target swaps via `PlayerView.switchTargetView`).
- [ ] `contentDescription = alt ?: "Video"` on the player container.
- [ ] Compose UI test: launching the dialog renders a node with the close button; pressing back invokes `onDismiss` (assert via callback flag).

### Task 9: Tenor/Klipy GIF playback in external embeds

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/video/GifEmbedPlayer.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (`ExternalEmbed`: parser fast-path before the link card)
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/video/GifEmbedPlayerTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Composable
fun GifEmbedPlayer(
    params: EmbedPlayerParams,     // isGif == true, source TENOR or KLIPY
    thumb: String?,
    altText: String?,              // shown as AltBadge only when isPreferred
    a11yLabel: String,             // always applied (preferred or default alt)
    modifier: Modifier = Modifier,
)
```
- Consumes: `EmbedPlayerParser` (Task 2), `FeedPlaybackCoordinator.autoplayEnabled` (Task 7 — the inverted view of 10-settings' `autoplayDisabled`; this task never reads the raw key or adds a settings row), `GifBadge`/`AltBadge` (Task 5), `FeedPlaybackCoordinator.reportVisibility` for pause-offscreen (GIFs are a separate "lane": they don't compete for the single active slot; each visible GIF may play).
- In `PostCard.ExternalEmbed`:
```kotlin
val params = remember(link.uri) { EmbedPlayerParser.parse(link.uri) }
if (params?.isGif == true && params.source in EmbedPlayerParser.consentExemptSources) {
    val parsed = parseAltFromGifDescription(link.description)
    GifEmbedPlayer(params, link.thumb, parsed.alt.takeIf { parsed.isPreferred }, parsed.alt)
    return
}
```

**Depends on:** Task 2, Task 5, Task 7 (visibility helpers + `autoplayEnabled`).

**Size:** M

- [ ] Per-item `ExoPlayer` (`remember` + `DisposableEffect` release), `MediaItem.fromUri(params.playerUri)` (progressive mp4), `repeatMode = REPEAT_MODE_ONE`, `volume = 0f` always, `playWhenReady = coordinator.autoplayEnabled.value && visibleFraction > 0.2f`; pause when scrolled offscreen (visibility via `onGloballyPositioned`, same helpers as Task 7).
- [ ] Aspect from `params.dimensions` (`w/h`, clamp ≥ 0.5f, fall back 1f); rounded 12.dp, black background, poster `AsyncImage(thumb)` until first frame (`Player.Listener.onRenderedFirstFrame`).
- [ ] Overlay: full-surface tap toggles play/pause; centered `PlayButtonIcon` + 20% scrim when paused; spinner until loaded; `GifBadge` bottom-right + `AltBadge` beside it when preferred alt; container semantics `contentDescription = a11yLabel`, `stateDescription` "Playing"/"Paused".
- [ ] No consent gate (tenor/klipy exempt — proxied via `t.gifs.bsky.app`).
- [ ] Compose UI test: paused state shows the play icon node; performClick flips `stateDescription` to "Playing" (with a `TestPlayer` fake injected via a `@VisibleForTesting` player factory parameter).

### Task 10: External embed WebView players + consent dialog + settings screen

**Files:**
- Create: `app/src/main/kotlin/blue/catbird/ui/embed/ExternalEmbedPlayer.kt`
- Create: `app/src/main/kotlin/blue/catbird/ui/embed/EmbedConsentDialog.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ExternalMediaSettingsScreen.kt`
- Create: `app/src/main/kotlin/blue/catbird/feature/settings/ExternalMediaSettingsViewModel.kt`
- Modify: `app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt` (`ExternalEmbed`: player branch for non-GIF `params`; add globe-domain row + long-press share parity)
- Modify: `app/src/main/kotlin/blue/catbird/navigation/Routes.kt` (+ `SETTINGS_EXTERNAL_MEDIA = "settings/external_media"`), `navigation/CatbirdNavHost.kt`, `feature/settings/SettingsHomeScreen.kt`/`ContentMediaSettingsScreen.kt` link
- Test: `app/src/test/kotlin/blue/catbird/feature/settings/ExternalMediaSettingsViewModelTest.kt`
- Test: `app/src/androidTest/kotlin/blue/catbird/ui/embed/EmbedConsentDialogTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Composable
fun ExternalEmbedPlayer(
    params: EmbedPlayerParams,
    thumb: String?,
    modifier: Modifier = Modifier,
)   // thumbnail + play overlay → consent check → WebView player

@Composable
fun EmbedConsentDialog(
    source: EmbedPlayerSource,
    onEnableAll: () -> Unit,
    onEnableSource: () -> Unit,
    onHide: () -> Unit,
    onDismiss: () -> Unit,
)

@HiltViewModel
class ExternalMediaSettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
) : ViewModel() {
    data class Row(val source: EmbedPlayerSource, val enabled: Boolean)
    val uiState: StateFlow<List<Row>>          // all sources except consentExemptSources
    fun setEnabled(source: EmbedPlayerSource, enabled: Boolean)  // SHOW / HIDE
}
```
- Consumes: `SettingsRepository` external-embed prefs (Task 1 — this plan's own key group), `EmbedPlayerParser.playerSize` (Task 2), `FeedPlaybackCoordinator.pauseAll` pattern for nav-away.

**Depends on:** Task 1, Task 2, Task 9 (shares the `ExternalEmbed` dispatch in PostCard).

**Size:** L

- [ ] PostCard `ExternalEmbed` dispatch: `params == null || pref == HIDE` (and source not exempt) → existing link card (add globe icon before domain and `combinedClickable(onLongClick = { shareService.shareUrl(link.uri) })` parity); `params.isGif` → Task 9; otherwise render the link card with `ExternalEmbedPlayer(params, link.thumb)` replacing the thumbnail region, title/description/domain below (title hidden for players with `hideDetails`).
- [ ] `ExternalEmbedPlayer` state machine: `Idle` (thumb dimmed 30% + play button) → tap: if `settings.getExternalEmbedPref(params.source.key) == UNSET` show `EmbedConsentDialog`; on consent (either accept action) or if already `SHOW` → `Active`; `Active` mounts `AndroidView(WebView)`:
```kotlin
settings.javaScriptEnabled = true
settings.mediaPlaybackRequiresUserGesture = false
settings.supportMultipleWindows = false
webViewClient = object : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        val allowed = url == params.playerUri ||
            (params.source == EmbedPlayerSource.YOUTUBE ||
             params.source == EmbedPlayerSource.YOUTUBE_SHORTS) &&
                request.url.host?.endsWith("youtube.com") == true
        return !allowed
    }
}
loadUrl(params.playerUri)
```
    with a loading spinner until `onPageFinished`. Sizing from `EmbedPlayerParser.playerSize` (Aspect → `Modifier.aspectRatio`, FixedHeight → `Modifier.height(h.dp)`).
- [ ] Deactivation: `DisposableEffect(Unit) { onDispose { webView.loadUrl("about:blank"); webView.destroy() } }`; visibility reports (same helpers as Task 7) drop to `Idle` when fully offscreen; nav-destination-change listener in `CatbirdNavHost` triggers a shared `EmbedDeactivationBus` (simple `MutableSharedFlow<Unit>`) collected by active players. Keep screen on while `Active`.
- [ ] `EmbedConsentDialog`: M3 `AlertDialog` — title "External Media", body "This content is hosted by {label}. Do you want to enable external media?" + privacy note "External media may allow websites to collect information about you and your device. No information is sent or requested until you press the play button."; buttons stacked: *Enable external media* (`setAllExternalEmbedPrefs(allSourceKeys, SHOW)`), *Enable {label} only*, *No thanks* (`HIDE`).
- [ ] `ExternalMediaSettingsScreen`: admonition card + one `ListItem`+`Switch` per non-exempt source (SHOW ⇔ checked; unchecking writes HIDE; UNSET renders unchecked); route `settings/external_media` registered in `Routes.kt` + `CatbirdNavHost.kt`, and the single "External media" navigation row added to `ContentMediaSettingsScreen` here (via a new `onExternalMediaClick: () -> Unit` parameter). This is the only settings-screen edit in this plan — the autoplay and large-alt-badge toggle rows belong to 10-settings Task 10.
- [ ] ViewModel test (MockK `SettingsRepository`):
```kotlin
@Test
fun togglingSource_writesShowAndHide() = runTest {
    viewModel.setEnabled(EmbedPlayerSource.YOUTUBE, true)
    verify { settings.setExternalEmbedPref("youtube", ExternalEmbedPref.SHOW) }
    viewModel.setEnabled(EmbedPlayerSource.YOUTUBE, false)
    verify { settings.setExternalEmbedPref("youtube", ExternalEmbedPref.HIDE) }
}
```
- [ ] Compose UI test: consent dialog "Enable {label} only" invokes `onEnableSource`; "No thanks" invokes `onHide`.

---

### Task dependency order

**Cross-plan prerequisite:** 10-settings **Task 10** must land the `autoplayDisabled` and `largeAltBadgeEnabled` `SettingsRepository` keys (and their toggle rows) before Tasks 5, 7, and 9 can be completed. Nothing in this plan defines those keys. Tasks 1–4 and 6 are unblocked by it.

1. **Task 1** (external-embed consent map), **Task 2** (parser), **Task 3** (Coil GIF + save/share fixes), **Task 6** (model plumbing) — independent, parallelizable.
2. **Task 4** (lightbox core) after Task 3.
3. **Task 5** (lightbox wiring + badges) after Task 4 **and** 10-settings Task 10 (`largeAltBadgeEnabled`).
4. **Task 7** (playback coordinator + feed video) after Tasks 5, 6 **and** 10-settings Task 10 (`autoplayDisabled`).
5. **Task 8** (fullscreen video) after Task 7.
6. **Task 9** (GIF embeds) after Tasks 2, 5, 7.
7. **Task 10** (external players + consent + settings screen/route/nav row) after Tasks 1, 2, 9.

### Total size estimate

S×3 (Tasks 1, 3, 6 — Task 1 shrank to the consent map only once the autoplay/large-badge keys moved to 10-settings) + M×4 (Tasks 2, 5, 8, 9) + L×3 (Tasks 4, 7, 10) ≈ **5–7 engineer-weeks** including tests and device verification (per workspace done-criteria: build → install → screenshot feed video autoplay, lightbox gestures, consent dialog before declaring complete).

### Risks

- **Gesture arbitration in the lightbox** (pager swipe vs zoom-pan vs dismiss-drag) is the hardest part; Telephoto resolves zoom/pan/pager, but the dismiss layer must only claim vertical drags at zoom == 1. Mitigate with an early spike; fallback is dismiss-via-back/close-only for v1.
- **Telephoto dependency**: version must match Coil 2.7/Compose BOM 2026.03; if it conflicts, hand-roll a `ZoomableImage` (`detectTransformGestures` + bounded `graphicsLayer`), which grows Task 4 by ~1 week.
- **Single pooled ExoPlayer** trades N-player memory for a visible media-switch cost when the active video changes rapidly during fling; debounce (100 ms) mitigates. GIF lane uses per-item players — cap concurrent prepared GIF players at 3 (LRU pause+release) to protect low-RAM devices (Moto G class, per `CatbirdApplication` notes).
- **WebView inside LazyColumn** recomposition/recycling can leak or keep audio alive; strict `DisposableEffect` teardown + `about:blank` is load-bearing; verify with Twitch (the source the official app special-cases for nav-blur).
- **Media3 1.2.0 is old** (fullscreen `switchTargetView`, controller styling); a bump to 1.4+ may be warranted — do it as an isolated commit so regressions bisect cleanly.
- **API 26–28 save path** is untestable on emulator images rarely used in CI; Robolectric SDK-pinned tests cover the branch logic but a manual device check is listed in done-criteria.

### Open questions for Josh

1. OK to add `me.saket.telephoto:zoomable-image-coil` as a dependency for lightbox zoom, or prefer a hand-rolled zoom modifier (≈ +1 week)?
2. External-embed players load `https://bsky.app/iframe/youtube.html` (Bluesky-hosted wrapper) exactly like the official app — acceptable, or should Catbird host its own wrapper page?
3. Media prefs stay device-local (matches official app). Should the external-embed consent map (the only pref this plan owns) later ride INFRA-1 server sync as a Catbird extension, or lock in device-local? Autoplay and large-alt-badge are 10-settings' call, not this plan's.
4. Shared-element open/close animation from thumbnail to lightbox (official has it; plan currently ships fade-in for v1) — is predictive-back + fade acceptable for v1, or is the shared-element transition (Compose `SharedTransitionLayout`, adds ~1 week) required for parity sign-off?
