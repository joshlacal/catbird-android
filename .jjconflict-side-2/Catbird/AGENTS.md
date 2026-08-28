# Repository Guidelines

## Project Structure & Modules
- `app/`: Jetpack Compose Android app. Kotlin in `app/src/main/kotlin/blue/catbird` split into `data`, `domain`, `ui/*feature`, `services/mls`, `di`, and `util`. Resources live in `app/src/main/res`; instrumentation entry in `app/src/androidTest`.
- `mlsffi/`: Android library wrapping Rust-generated MLS binaries in `src/main/jniLibs`; keep ABI filters aligned with `app` defaults.
- `petrel-kotlin/`: Pulled from `../../Petrel/petrel-kotlin` and wired in `settings.gradle.kts`; update alongside backend changes.

## Build, Test, and Development
- Build: `./gradlew :app:assembleDebug` for a debuggable APK; `./gradlew :app:assembleRelease` for shrinked builds (uses debug keystore until release signing is configured).
- Run: `./gradlew :app:installDebug` to deploy to a device/emulator.
- Verify: `./gradlew :app:lint` for Android/Compose lint, `./gradlew :app:testDebugUnitTest` for JVM tests, `./gradlew :app:connectedAndroidTest` for device/emulator UI tests. Run `./gradlew :mlsffi:assembleRelease` after updating native libs.
- Local setup: ensure `local.properties` points to the Android SDK/NDK; avoid committing secrets or keystores.

## Coding Style & Naming
- Kotlin 2.x, Compose Material3; 4-space indent, prefer `val` and immutable data classes. Keep public APIs with explicit return types and opt-in flags from Gradle.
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
- Keep `local.properties`, keystores, and any credentials out of version control. Release signing is stubbed; configure your keystore before shipping.
- Validate native artifacts: ensure `mlsffi/src/main/jniLibs` contains the expected ABIs and rebuild from Rust sources when updating MLS.
