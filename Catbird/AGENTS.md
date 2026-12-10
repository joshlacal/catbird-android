# Repository Guidelines

## Project Structure & Modules
- `app/`: Jetpack Compose Android app. Kotlin in `app/src/main/kotlin/blue/catbird` split into `data`, `domain`, `feature/*`, `mls` (the `MlsSdkManager` clean-slate MLS layer), `services`, `di`, and `util`. Resources live in `app/src/main/res`; instrumentation entry in `app/src/androidTest`.
- `mlsffi/`: Android library wrapping the Rust `catbird-mls` UniFFI bindings and `src/main/jniLibs`, plus build receipts. The public repository tracks the generated Kotlin and receipts. Generate the local JNI libraries with `mlsffi/regenerate.sh`, or install the prebuilt bundle for the committed receipt with `cd mlsffi && python3 mls_jni_bundle.py fetch` (downloads release `mls-jni-<build_id>` from this repository and installs nothing unless all four `.so` files match `native-packaged-manifest.json` byte for byte; CI does the same via `.github/actions/provision-mls-jnilibs`). After a regen, publish the matching bundle once with `python3 mls_jni_bundle.py pack --out <dir>` plus the `gh release create` command it prints, or CI fails at the provision step. Keep ABI filters aligned with `app` defaults.
- `petrel-kotlin/` / `petrel-catbird-kotlin/`: cross-repo includes from `../../Petrel/kotlin` and `../../PetrelCatbird/kotlin` wired in `settings.gradle.kts`; update alongside backend changes.

## Build, Test, and Development
- Build: `./gradlew :app:assembleDebug` for a debuggable APK; `./gradlew :app:assembleRelease` / `:app:bundleRelease` for shrinked release builds (fails closed unless production signing credentials are configured; pass `-PcatbirdAllowDebugReleaseSigning=true` for local-only debug-signed release testing). Override version metadata with `-PcatbirdVersionCode=<int> -PcatbirdVersionName=<semver>` (or `CATBIRD_VERSION_CODE` / `CATBIRD_VERSION_NAME`; defaults to `1` / `"1.0.0"`).
- Releases & provenance (`.github/workflows/release-android.yml`): pushing an annotated SemVer tag `v*.*.*` builds signed AAB + APK artifacts with `-PcatbirdRequireReleaseSigning=true`, verifies `:mlsffi:verifyMlsJniBundle`, emits `SHA256SUMS.txt`, creates SLSA build provenance attestations (`actions/attest-build-provenance`), and publishes a GitHub Release (Google Play Store upload remains omitted pending release signing owner sign-off). Use `workflow_dispatch` for dry-run builds without creating a public release. Verify downloaded releases with `sha256sum -c SHA256SUMS.txt` and `gh attestation verify catbird-android-<version>.apk --owner joshlacal`.
- Run: `./gradlew :app:installDebug` to deploy to a device/emulator.
- Verify (matches `.github/workflows/android-ci.yml` CI jobs):
  - `mlsffi-python-checks`: `cd mlsffi && python3 -m unittest discover -s . -p 'test_*.py' -v && python3 manifest_paths.py check` (or `python3 -m pytest -v`)
  - `kotlin-sdk-compile-gate`: `./gradlew :verifySiblingPins :petrel-kotlin:compileKotlin :petrel-catbird-kotlin:compileKotlin`
  - `android-build-and-lint`: `./gradlew :mlsffi:verifyMlsJniBundle :app:ktlintCheck :baselineprofile:ktlintCheck :app:detekt :baselineprofile:detekt :mlsffi:assembleDebug :app:assembleDebug :mlsffi:lintDebug :app:lintDebug`
  - Auto-format Kotlin (`:app` and `:baselineprofile`; excludes generated `:mlsffi` and brand sources): `./gradlew :app:ktlintFormat :baselineprofile:ktlintFormat`
  - `android-jvm-unit-tests` (pure JVM, skips `cargo` and `pkl`; excludes native JNA `CatbirdMlsNativeJnaBridgeTest` and `Golden50ConformanceTest`): `./gradlew :app:testDebugUnitTest`
  - `android-native-unit-tests` (host JNA `CatbirdMlsNativeJnaBridgeTest` + `MlsffiArtifactCoherenceTest`, plus `Golden50ConformanceTest` when `CATBIRD_GOLDEN_50_DIR` / `-PcatbirdGolden50Dir` is set): `./gradlew :app:testDebugNativeUnitTest -PcatbirdEnableNativeTests=true` (set `CATBIRD_MLS_HOST_DYLIB` to reuse a prebuilt host `libcatbird_mls.{dylib,so}`)
  - Brand token regeneration (opt-in; generated Kotlin is committed under `app/src/generated/brand/kotlin/`): `./gradlew :app:postProcessBrandTokens -PcatbirdRegenerateBrandTokens=true` (pass `-PcatbirdBrandTokensDir=<dir>` if tokens live outside `../../docs/brand/tokens`)
  - Device/emulator UI tests: `./gradlew :app:connectedAndroidTest`
  - Sibling pin manifest (`sibling-repos.lock.json`): `./gradlew :verifySiblingPins` (pass `-PcatbirdStrictSiblingPins=true` to fail on SHA drift); bootstrap clean CI checkouts via `python3 scripts/checkout-siblings.py --workspace-root <dir> --profile jvm|native`
- Local setup: ensure `local.properties` points to the Android SDK/NDK; avoid committing secrets or keystores. Run `bash scripts/install-git-hooks.sh` (or `git config core.hooksPath .githooks` in Git-only checkouts) to enable `.githooks/pre-commit`, and run `bash scripts/check-secret-hygiene.sh --tracked` locally to verify tracked files match `.github/workflows/secret-hygiene.yml`.

## Coding Style & Naming
- Kotlin 2.x, Compose Material3; 4-space indent, `kotlin.code.style=official` (`ktlint_code_style = ktlint_official` in `.editorconfig`), prefer `val` and immutable data classes. Keep public APIs with explicit return types and opt-in flags from Gradle. Enforced by `ktlint` (`./gradlew :app:ktlintCheck :baselineprofile:ktlintCheck`), `detekt` (`./gradlew :app:detekt :baselineprofile:detekt`, config in `config/detekt/detekt.yml`), and strict Android Lint (`abortOnError = true`, `warningsAsErrors = true`, baselines in `app/lint-baseline.xml` and `mlsffi/lint-baseline.xml`).
- Organize UI by feature (`ui/conversation`, `ui/profile`, `ui/settings`); keep entry composables mostly stateless and feed state through ViewModels injected with Hilt (`di`).
- Resource names are lowercase with underscores (`ic_`, `img_`, `bg_`); layout IDs in camelCase. Gradle versions live in `gradle/libs.versions.toml`.
- Use Timber for logging; reserve `Log` for early bring-up only.

## Testing Guidelines
- Frameworks: JUnit4 for unit tests, Espresso and Compose UI Test for instrumentation. Place JVM tests in `app/src/test`, UI/integration in `app/src/androidTest`.
- Prioritize coverage on ViewModels/use-cases and navigation flows; mock network/DB layers to avoid hitting MLS/Petrel backends.
- Name tests clearly (`ConversationViewModelTest`, `NavigationFlowTest`) and run the Gradle tasks above before opening a PR.

## Commit & Pull Request Guidelines
- No visible git history here; use Conventional Commits (`feat:`, `fix:`, `chore:`, `docs:`) with imperative, present-tense subjects and concise context in the body.
- PRs should include purpose/scope, linked issues, steps or commands used for testing, screenshots or recordings for UI changes, and notes on MLS/Petrel compatibility or migration risks.

## Security & Configuration Tips
- Keep `local.properties`, `keystore.properties`, `google-services.json`, `*.keystore`, `*.jks`, `*.p12`, and any credentials out of version control (enforced by root `.gitignore`, `.githooks/pre-commit`, and `.github/workflows/secret-hygiene.yml` via `Catbird/scripts/check-secret-hygiene.sh --tracked`). Release packaging tasks (`assembleRelease`, `bundleRelease`, `packageRelease`, `signReleaseBundle`) fail closed unless all four signing fields (`storeFile`, `storePassword`, `keyAlias`, `keyPassword` in gitignored `Catbird/keystore.properties`, or `CATBIRD_RELEASE_STORE_FILE`, `CATBIRD_RELEASE_STORE_PASSWORD`, `CATBIRD_RELEASE_KEY_ALIAS`, `CATBIRD_RELEASE_KEY_PASSWORD` env vars) are non-blank and `storeFile` exists. For local-only testing with `~/.android/debug.keystore`, pass `-PcatbirdAllowDebugReleaseSigning=true` (never ship that artifact). Pass `-PcatbirdRequireReleaseSigning=true` (or `CATBIRD_REQUIRE_RELEASE_SIGNING=true`) in CI to forbid debug fallback at configuration time.
- Validate native artifacts with `verify-android` against `mlsffi/native-packaged-manifest.json` (command in `CLAUDE.md`), and rebuild with `mlsffi/regenerate.sh` after any `catbird-mls`, `catbird-atproto` or `labyrinth` change. Use the build inputs listed in [mlsffi/README.md](mlsffi/README.md#reproduce-the-petrel-backed-bundle).
- Spaces-backed chat requires the explicit Labyrinth Space scopes in `MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES`; sessions holding only the retired scope forms must re-authorize. Change those strings only together with `catbird_mls::REQUIRED_LABYRINTH_OAUTH_SCOPES`, nest, CatbirdMLSCore and catmos.
