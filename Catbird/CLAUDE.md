# CLAUDE.md — Android (Catbird)

Guidance for Claude Code and coding agents when working in the Android client. This is the Kotlin + Jetpack Compose + Material 3 Expressive Bluesky/AT Protocol app with a Rust/UniFFI JNI bridge to `catbird-mls`.

## Build Root (READ FIRST)

**The Gradle project lives at `android/Catbird/`, NOT `android/`.** The wrapper (`gradlew`), `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `sibling-repos.lock.json`, and `gradle/libs.versions.toml` are all under `android/Catbird/`. Always `cd android/Catbird` before running any Gradle command.

```bash
cd android/Catbird && ./gradlew :app:assembleDebug
```

`android/compose-samples/` (if present locally) is an unrelated AOSP reference checkout — it is NOT the app, is gitignored, and is not tracked. Ignore it.

## Overview

- Package / applicationId: `blue.catbird` (debug build appends `.debug` → `blue.catbird.debug`).
- Launcher activity: `blue.catbird/.MainActivity`.
- Modules: `:app` (Compose app), `:baselineprofile` (device benchmarks), `:mlsffi` (Rust/UniFFI MLS bridge), `:petrel-kotlin` (ATProto SDK, sourced cross-repo from `../../Petrel/kotlin`), `:petrel-ozone-kotlin` (Ozone moderation lexicons, from `../../Petrel/kotlin/ozone`), `:petrel-catbird-kotlin` (Catbird lexicon overlay, from `../../PetrelCatbird/kotlin`). `:app` supplies `secp256k1-kmp-jni-android` so source-included Petrel Kotlin has native Android K-256 signing/keygen.
- Run Gradle with Java 21. The app targets Java 17 bytecode. The [version catalog](gradle/libs.versions.toml) pins the Android Gradle Plugin, Kotlin, KSP, and Compose BOM (resolving Maven Central via GCS mirror first for CI resilience).
- Compile against SDK 37.2 (`ndkVersion` `30.0.16248370`). The app supports devices from API 26 and targets API 35.
- DI: Hilt. DB: Room for app data and caches; MLS state is not in Room (the Rust core owns its per-account SQLCipher database, see below). Background: WorkManager. HTTP: Ktor (used by `petrel-kotlin`). Logging: Timber (`android.util.Log` is forbidden in production files by Detekt). Push: Firebase Cloud Messaging (configured manually via Nest push gateway, no Google Services plugin). UI: Material 3 Expressive (`MaterialExpressiveTheme`, `MaterialTheme.motionScheme`, `material3-adaptive*` foldable/tablet navigation-suite, `>=48dp` layout hit targets per [DESIGN.md](DESIGN.md)) and Lucide icons.

## Build, Test & Deploy

All commands run from `android/Catbird/`:

```bash
# Fetch prebuilt SHA-256-verified MLS JNI libraries for the committed receipt
python3 mlsffi/mls_jni_bundle.py fetch

# Verify packaged JNI digests + build a debuggable APK
./gradlew :mlsffi:verifyMlsJniBundle :app:assembleDebug

# Build + install on the connected device/emulator
./gradlew :app:installDebug

# Shrinked release (fails closed unless release signing credentials are configured)
./gradlew :app:assembleRelease

# Versioned release build (defaults to versionCode=1, versionName="1.0.0"; CI derives codes with scripts/derive_release_version.py)
./gradlew :app:bundleRelease :app:assembleRelease \
  -PcatbirdVersionCode=10200999 -PcatbirdVersionName=1.2.0 -PcatbirdRequireReleaseSigning=true

# Local-only shrinked release signed with ~/.android/debug.keystore (DO NOT SHIP)
./gradlew :app:assembleRelease -PcatbirdAllowDebugReleaseSigning=true

# Pure-JVM unit tests (skips cargo/pkl; runs all pure-JVM test classes)
./gradlew :app:testDebugUnitTest

# Host-JVM native JNA + MLS artifact coherence tests (builds/uses host libcatbird_android_fixture)
./gradlew :app:testDebugNativeUnitTest -PcatbirdEnableNativeTests=true

# Instrumentation tests
./gradlew :app:connectedAndroidTest

# Verify pinned sibling repositories against Catbird/sibling-repos.lock.json
./gradlew :verifySiblingPins -PcatbirdStrictSiblingPins=true -PcatbirdSiblingOnly=Petrel,PetrelCatbird

# Kotlin formatting, Detekt static analysis, and strict Android Lint
./gradlew :app:ktlintFormat :baselineprofile:ktlintFormat
./gradlew :app:ktlintCheck :baselineprofile:ktlintCheck :app:detekt :baselineprofile:detekt
./gradlew :app:lintDebug :mlsffi:lintDebug

# Install repository pre-commit hooks (Git-only checkouts)
./scripts/install-git-hooks.sh

# Clean
./gradlew clean
```

Tests: JUnit4 + MockK + Robolectric (JVM, `app/src/test`); Espresso + Compose UI Test + UiAutomator (instrumentation, `app/src/androidTest`).

Deploy + inspect manually:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n blue.catbird.debug/blue.catbird.MainActivity
adb shell am force-stop blue.catbird.debug

# Logcat (debug build is blue.catbird.debug). Filter to app + crash:
adb logcat -v threadtime -b main -b crash AndroidRuntime:E blue.catbird.debug:V '*:S'
# Or use the resilient helper (survives wireless adb drops, tees to ~/catbird-logs/):
./scripts/catbird-logs.sh            # app + crash
./scripts/catbird-logs.sh --filter MLSRust
```

`local.properties` must point at the Android SDK (and NDK, required for `:mlsffi`). Do not commit `local.properties`, `keystore.properties`, `google-services.json`, keystores (`*.keystore`, `*.jks`, `*.p12`), or secrets — enforced by root `.gitignore`, `.githooks/pre-commit` (`./scripts/install-git-hooks.sh`), and `.github/workflows/secret-hygiene.yml` (`./scripts/check-secret-hygiene.sh --tracked`).

### Brand-token codegen (opt-in)

Generated `blue.catbird.brand.*` Kotlin sources (`app/src/generated/brand/kotlin/`) and `app/src/main/assets/brand/tokens.json` are committed so normal builds and CI do not require `pkl` or `pkl-codegen-kotlin`. After modifying `docs/brand/tokens/*.pkl`, regenerate with:

```bash
./gradlew :app:postProcessBrandTokens -PcatbirdRegenerateBrandTokens=true
```

Ensure `pkl`, `pkl-codegen-kotlin`, and `python3` are on PATH (the build also probes `~/.local/bin`, `/opt/homebrew/bin`, `/usr/local/bin`). Override the tokens path with `-PcatbirdBrandTokensDir=<path>`.

## Module Structure

| Module | Path | Role |
|--------|------|------|
| `:app` | `app/` | Material 3 Expressive Compose UI, ViewModels, Hilt DI, MLS/Partridge platform layer, encrypted Circles UI, Room/SQLCipher, services |
| `:baselineprofile` | `baselineprofile/` | Device benchmarks and ART baseline profile generation |
| `:mlsffi` | `mlsffi/` | Android library wrapping the Rust `catbird-mls` crate: UniFFI Kotlin bindings + SHA-256-verified `libcatbird_mls.so` JNI libs |
| `:petrel-kotlin` | `../../Petrel/kotlin` | ATProto SDK (cross-repo include, `settings.gradle.kts`) — edit in the `Petrel` repo, not here |
| `:petrel-ozone-kotlin` | `../../Petrel/kotlin/ozone` | Ozone moderation lexicons (cross-repo include, `settings.gradle.kts`) — edit in the `Petrel` repo, not here |
| `:petrel-catbird-kotlin` | `../../PetrelCatbird/kotlin` | Catbird lexicon overlay incl. `blue.catbird.chat.*`, `blue.catbird.partridge.*`, and `blue.catbird.circle.*` (cross-repo include, `settings.gradle.kts`) — edit in the `PetrelCatbird` repo, not here |

`:app` source is under `app/src/main/kotlin/blue/catbird/`, organized by feature (`feature/{auth,home,chat,circles,composer,search,profile,thread,notifications,settings}`) plus `data`, `domain`, `mls`, `services`, `network`, `navigation`, `theme`, `di`, `util`. The debug app packages `arm64-v8a`. Release builds package all four ABIs supplied by `:mlsffi` (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).

## Rust JNI Bridge (`:mlsffi`)

`mlsffi/` is **generated** — the Rust/UniFFI source of truth is the workspace crate `catbird-mls/` (OpenMLS `0.10.0-rc.1` hybrid post-quantum ciphersuite `0x0010` `MLKEM768X25519`). Do **not** hand-edit `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt`, the `.so` files, or `mlsffi/src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt`. The public repository tracks the generated Kotlin, contract version, and both JSON receipts. For a fresh checkout, fetch the verified native libraries with `python3 mlsffi/mls_jni_bundle.py fetch` from the Gradle root.

```
catbird-mls/ (Rust, OpenMLS 0.10.0-rc.1 suite 0x0010 MLKEM768X25519)
  → build-android.sh  (all four ABIs via NDK, Cargo feature `labyrinth`, UniFFI, native-build-manifest.json)
  → mlsffi/src/main/jniLibs/<abi>/libcatbird_mls.so   (debug-stripped native libs)
  → mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt  (UniFFI Kotlin, pkg blue.catbird.mls, patched)
  → native-packaged-manifest.json + CatbirdMlsContractVersion.kt (source revision, bindings SHA-256, per-ABI sizes & hashes)
  → :mlsffi:verifyMlsJniBundle (Gradle SHA-256 gate wired before all merge*JniLibFolders tasks)
```

Regenerate after any Rust FFI change, from a committed/checkpointed `catbird-mls` and `android` state (and aligned `sibling-repos.lock.json`):

```bash
cd android/Catbird
(cd mlsffi && CMAKE_POLICY_VERSION_MINIMUM=3.5 ./regenerate.sh)

# Verify receipt portability and source/output hashes
(cd mlsffi && CMAKE_POLICY_VERSION_MINIMUM=3.5 python3 manifest_paths.py check --verify)

# Validate Gradle SHA-256 verification and module compilation
./gradlew :mlsffi:verifyMlsJniBundle :mlsffi:assembleDebug

# Pack and publish the prebuilt JNI release bundle required by CI (.github/actions/provision-mls-jnilibs)
(cd mlsffi && python3 mls_jni_bundle.py pack --out /tmp/mls-jni-pack)
```

`regenerate.sh` runs `catbird-mls/build-android.sh` for all four ABIs, verifies the build receipt, strips debug info, applies the Kotlin exception-field patch (`patch_clean_chat_bindings.py`), records `native-packaged-manifest.json`, and emits `CatbirdMlsContractVersion.kt`. Every regeneration creates a new `build_id`; publish the `mls-jni-<build_id>` GitHub Release asset printed by `mls_jni_bundle.py pack` before pushing, or CI will fail when `.github/actions/provision-mls-jnilibs` runs `mls_jni_bundle.py fetch`. Details: [mlsffi/README.md](mlsffi/README.md). If `catbird-mls` (or its `audiopus_sys` transitive dependency) fails under CMake 4.x, export `CMAKE_POLICY_VERSION_MINIMUM=3.5`.

## Architecture (Compose + MLS + Partridge + Circles)

- **UI & Design System ([DESIGN.md](DESIGN.md))**: Jetpack Compose + Material 3 Expressive (`MaterialExpressiveTheme`, `MaterialTheme.motionScheme`, adaptive layout/navigation-suite for foldable/tablet); `>=48 × 48 dp` layout touch targets with `>=8 dp` gutters across Light, Dim, and True Black appearances; ViewModels (Hilt-injected) feed state to mostly-stateless composables; Navigation Compose for routing.
- **MLS platform layer (`app/.../mls/`)**: `MlsSdkManager` owns the single UniFFI `CatbirdMlsClient` per account: Spaces gate (`I15`), default-off opt-in (zero MLS/Spaces network calls or SQLite files until the user explicitly opts in), Nest push-gateway registration, group invite links, and Partridge history backup/restore. `MLSInitializer` drives `I9` (`prepareForBackground()` / `resumeFromBackground()`); `MLSMessageProcessor` delegates sends and reactions to `MlsSdkManager`. Platform callbacks: `AndroidPlatformTransport` (`PlatformTransport` + `PushFetchTransport`) and `AndroidKeyStoreBridge` (`PlatformKeyStore` + `PushKeystore`).
- **MLS storage, non-destructive sign-out & DM isolation**: The Rust core owns one SQLCipher database per account at `filesDir/catbird-mls/<accountDidHash>.db`, shared with the FCM wake path (`CatbirdFirebaseMessagingService`, running Rust `processPushNotification` under a 2 s timeout). Signing out retains the per-account encrypted SQLCipher chat database on device rather than wiping local encrypted history, and Catbird never silently falls back or routes messages between encrypted MLS conversations and standard Bluesky DMs.
- **Partridge cutover & OAuth scopes (`blue.catbird.partridge.*`)**: `MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES` requires the explicit Partridge (Catbird's encrypted message-history archive protocol, formerly Labyrinth) Space scopes (`space:blue.catbird.partridge.mailbox?...` and `space:blue.catbird.partridge.conversation?...&collection=blue.catbird.partridge.mek`), plus create-only `blue.catbird.chat.device` and `blue.catbird.chat.deviceRevocation` grants. Sessions holding only retired `labyrinth` scope strings or missing device grants receive `SpacesUnavailableReason.MissingOAuthScopes` and upgrade incrementally via Nest `/auth/upgrade`; the app never widens grants silently, and Bluesky DMs remain available independently. Multi-device enrollment uses the post-OAuth hybrid post-quantum QR Partridge handoff (`A1` QR URI / `P2` QR login, replacing legacy authorization-server device-delegation) and surfaces `S4` security alerts. Note: while wire lexicons and OAuth scopes use `blue.catbird.partridge.*`, the sibling Rust crate repository in `sibling-repos.lock.json` is still checked out from `joshlacal/labyrinth`.
- **Opt-in Encrypted Circles (`CirclesScreen`)**: Audience-restricted encrypted social feeds (`blue.catbird.circle`) are gated per account on Spaces-capable PDSes via `/auth/upgrade` scope consent and read-only capability probing (ongoing cross-device UI parity and live qualification tracked under `#220`).
- **Recovery attention**: Recovery-code setup and revocation retain replacement recovery material per account in `AndroidKeyStoreBridge` before returning it to UI. Native `recoveryNeedsAttention` is authoritative: both recovery surfaces require generating a fresh code, durably storing it, and explicit user confirmation before native acknowledgement.
- **Push, Anti-Spam & Thread Guards**: `MlsSdkManager` registers the FCM token with Nest's push gateway (`blue.catbird.push.registerKey`, `appId` `blue.catbird.android`, `platform` `fcm`) and registers the returned `pushKey` with the home delivery service (`blue.catbird.chat.registerPushGateway`). Social and chat notifications route through Nest push with split passive v2 reaction channels, collapsed likes, `MessagingStyle` speech rendering, and a zero-latency notification cloak and spam-label shield. Timelines, profiles, and threads enforce Catbird's automated-funnel anti-spam label policy (reply sinking and profile bio callouts) as well as thread self-URI cycle guards and parent-chain collapse.
- **Auth (`data/auth/`)**: Login routes through the **Nest gateway OAuth flow** (`beginGatewayLogin` via Chrome Custom Tabs → `gatewayHandleCallback` / `handleOAuthCallback`, plus `/auth/upgrade` for incremental Spaces/Circles permissions). Sessions persist via `AndroidGatewaySessionStore` + `SessionManager` keyed by DID.

## Known Operational Notes

- **Prebuilt JNI bundle requirement**: Fresh checkouts and CI require JNI libraries matching `mlsffi/native-packaged-manifest.json` (`python3 mlsffi/mls_jni_bundle.py fetch` or `mlsffi/regenerate.sh`). Whenever `regenerate.sh` updates `native-packaged-manifest.json`, publish the `mls-jni-<build_id>` GitHub Release asset before opening or merging a PR.
- **MLS initialization boundary**: `AuthRepository.initializeMLSCore()` resolves the authenticated session's authoritative `granted_scopes`, DID-document PDS endpoint, and read-only `com.atproto.space.listSpaces` capability probe before passing `MlsSessionEvidence` to `MlsSdkManager`. Missing or unreachable evidence fails closed with an explicit retry action; no endpoint, capability, or scope is inferred.
- **Fail-closed release signing**: Configure all four fields (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) in gitignored `Catbird/keystore.properties` or `CATBIRD_RELEASE_*` environment variables (`-PcatbirdRequireReleaseSigning=true` in CI; `-PcatbirdAllowDebugReleaseSigning=true` for local-only debug-keystore testing).
- **Optional Firebase/FCM config**: Injected via `~/.gradle/gradle.properties` or environment (`CATBIRD_FIREBASE_*` BuildConfig fields); absent config is tolerated cleanly.
- **Cross-repo Kotlin SDKs**: `:petrel-kotlin`, `:petrel-ozone-kotlin`, and `:petrel-catbird-kotlin` are cross-repo source includes — regenerate them in `Petrel` / `PetrelCatbird` and bump `sibling-repos.lock.json`; never hand-edit generated ATProto types.

## Coding Style

- Kotlin 2.x, **4-space indent**, `kotlin.code.style=official` (`ktlint_code_style = ktlint_official` in `.editorconfig`). Prefer `val` and immutable data classes; explicit return types on public APIs. Enforced via `ktlintCheck` / `ktlintFormat`, `detekt` (`config/detekt/detekt.yml`), strict Android Lint (`lint.xml` + `lint-baseline.xml`), and `.githooks/pre-commit`.
- Organize UI by feature; keep entry composables stateless, drive state through Hilt-injected ViewModels, and enforce `>=48dp` interactive touch targets (`DESIGN.md`).
- Resource names lowercase-with-underscores (`ic_`, `img_`, `bg_`); layout IDs camelCase. Dependency versions live in `gradle/libs.versions.toml`.
- Use Timber for logging; do not add `android.util.Log` calls in production code.
- Commits: Conventional Commits (`feat:`, `fix:`, `chore:`, `docs:`), imperative present tense.
