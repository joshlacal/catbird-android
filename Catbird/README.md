# Catbird Android

Build Catbird from this directory, which contains the Gradle wrapper. The debug app runs on an ARM64 device or emulator with Android API 26 or later.

## Build a debug APK

1. Use Java 21 for the Gradle daemon. Install Android SDK platform 37.2 and NDK `30.0.16248370`. Set the SDK location in `local.properties` or `ANDROID_HOME`. The app compiles Java bytecode for Java 17. [Gradle version catalog](gradle/libs.versions.toml)
2. Place the pinned `Petrel` and `PetrelCatbird` repositories next to the Android repository. Gradle includes their `kotlin/` directories as subprojects. In a fresh standalone checkout, the bootstrap script prepares the two siblings at their locked revisions:

   ```sh
   python3 scripts/checkout-siblings.py --workspace-root ../.. --profile jvm
   ```

   In a shared development workspace, use the existing sibling checkouts. For an alternate layout, pass `-PpetrelKotlinDir=/path/to/Petrel/kotlin` and `-PpetrelCatbirdKotlinDir=/path/to/PetrelCatbird/kotlin` to Gradle. [Pinned sibling revisions](sibling-repos.lock.json)
3. Fetch the native messaging libraries and build the debug APK:

   ```sh
   python3 mlsffi/mls_jni_bundle.py fetch
   ./gradlew :app:assembleDebug
   ```

   The fetch verifies all four library sizes and hashes against the committed receipt. The debug APK contains the ARM64 library. Find the APK at `app/build/outputs/apk/debug/app-debug.apk`. To install it on a connected ARM64 target, run `./gradlew :app:installDebug`.

## Run checks

```sh
./gradlew :verifySiblingPins -PcatbirdStrictSiblingPins=true -PcatbirdSiblingOnly=Petrel,PetrelCatbird
./gradlew :app:testDebugUnitTest :app:lintDebug
```

The standard JVM suite uses Robolectric. Native messaging and on-device protocol tests have additional Rust and fixture prerequisites. [Contributor checks](AGENTS.md) · [Protocol test fixture](mlsffi/test-fixture/README.md)

## Work on a module

| Module | Responsibility |
| --- | --- |
| `:app` | Compose UI, account state, app data in Room and the Android messaging adapter |
| `:baselineprofile` | Device benchmarks that generate baseline profiles for app startup and common interactions |
| `:mlsffi` | Generated Kotlin bindings and per-architecture native messaging libraries. The Rust core owns the per-account encrypted database. |
| `:petrel-kotlin` and `:petrel-catbird-kotlin` | Generated AT Protocol and Catbird lexicon APIs from the sibling repositories |

When changing the Rust bindings, regenerate them and both build receipts together. [Native library guide](mlsffi/README.md)

## Enable encrypted chat and message backup

In chat settings, open **Encrypted Chat & Backup**. On the **Recovery** tab of **Encrypted Devices & Backup**, turn on **Encrypted Chat**. The app checks the account’s OAuth grants and the personal data server’s Spaces support before registering the device. If approval is required, approve the new device from an existing one. Standard Bluesky direct messages remain available independently.

Select **Enable Message Backup** to establish an encrypted history archive. The control reads **Backup Active** after the app establishes the archive. Use the recovery methods in this tab or pair with an existing device to restore history on a new device.
