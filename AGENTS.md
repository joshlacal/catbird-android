# AGENTS.md (`android`)

Canonical instructions for the `catbird-android` repository (`CLAUDE.md` imports this file).

## Gradle Root (`android/Catbird/`)

**The Gradle project lives in [`Catbird/`](Catbird/), NOT at this repository root.** Always `cd Catbird` (`android/Catbird/` from the `Catbird+Petrel` workspace root) before running `./gradlew`, and read **[`Catbird/AGENTS.md`](Catbird/AGENTS.md)** for full architecture, `:mlsffi` JNI bundle verification, Material 3 Expressive design/accessibility (`>=48dp`, Reduce Motion), sibling pins (`sibling-repos.lock.json`), and release rules.

```bash
export CTL_AGENT="${CTL_AGENT:-agent-android}"
cd Catbird
python3 mlsffi/mls_jni_bundle.py fetch
~/.cargo/bin/ctl run --slot gradle -- \
  ./gradlew :mlsffi:verifyMlsJniBundle :app:ktlintCheck :app:detekt :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

(`compose-samples/`, if present locally, is an untracked AOSP reference checkout — ignore it.)
