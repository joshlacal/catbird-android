# Catbird Android

Build Catbird from this directory, which contains the Gradle wrapper. The debug app runs on an ARM64 device or emulator with Android API 26 or later (targeting API 35 and compiling against SDK 37.2).

## Build a debug APK

1. Use Java 21 for the Gradle daemon. Install Android SDK platform 37.2 and NDK `30.0.16248370`. Set the SDK location in `local.properties` or `ANDROID_HOME`. The app compiles Java bytecode for Java 17. [Gradle version catalog](gradle/libs.versions.toml)
2. Place the pinned `Petrel` and `PetrelCatbird` repositories next to the `android` repository. Gradle includes `Petrel/kotlin` (`:petrel-kotlin`), `Petrel/kotlin/ozone` (`:petrel-ozone-kotlin`), and `PetrelCatbird/kotlin` (`:petrel-catbird-kotlin`) as source subprojects. In a fresh standalone checkout, bootstrap the two JVM siblings at their locked revisions:

   ```sh
   python3 scripts/checkout-siblings.py --workspace-root ../.. --profile jvm
   ```

   In a shared development workspace, use the existing sibling checkouts. For an alternate layout, pass `-PpetrelKotlinDir=/path/to/Petrel/kotlin` and `-PpetrelCatbirdKotlinDir=/path/to/PetrelCatbird/kotlin` to Gradle. [Pinned sibling revisions](sibling-repos.lock.json)
3. Fetch the prebuilt native messaging libraries and build the debug APK:

   ```sh
   python3 mlsffi/mls_jni_bundle.py fetch
   ./gradlew :mlsffi:verifyMlsJniBundle :app:assembleDebug
   ```

   `mls_jni_bundle.py fetch` downloads the `mls-jni-<build_id>` GitHub Release matching `mlsffi/native-packaged-manifest.json` (the same path CI uses via `.github/actions/provision-mls-jnilibs`) and installs nothing unless all four ABI `libcatbird_mls.so` files match the committed sizes and SHA-256 digests. `:mlsffi:verifyMlsJniBundle` also runs automatically before any `merge*JniLibFolders` task to verify all four native binaries and `catbird_mls.kt`. The debug APK packages `arm64-v8a` at `app/build/outputs/apk/debug/app-debug.apk` (release builds package `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`). To install on a connected ARM64 target, run `./gradlew :app:installDebug`.

## Run checks

```sh
./gradlew :verifySiblingPins -PcatbirdStrictSiblingPins=true -PcatbirdSiblingOnly=Petrel,PetrelCatbird
./gradlew :mlsffi:verifyMlsJniBundle :app:ktlintCheck :baselineprofile:ktlintCheck :app:detekt :baselineprofile:detekt
./gradlew :app:testDebugUnitTest :mlsffi:lintDebug :app:lintDebug
```

The standard JVM suite (`:app:testDebugUnitTest`) uses Robolectric and requires neither `cargo` nor `pkl`. Host-JVM native JNA bridge and artifact coherence tests run via `./gradlew :app:testDebugNativeUnitTest -PcatbirdEnableNativeTests=true`. [Contributor checks](AGENTS.md) · [Design specification](DESIGN.md) · [Protocol test fixture](mlsffi/test-fixture/README.md)

## Work on a module

| Module | Responsibility |
| --- | --- |
| `:app` | Material 3 Expressive Compose UI (`>=48dp` touch targets), account state, Room caches, Nest OAuth/push integration, encrypted Circles UI (`CirclesScreen`), and the Android MLS platform adapter |
| `:baselineprofile` | Device benchmarks that generate ART baseline profiles for startup and scrolling |
| `:mlsffi` | Generated UniFFI Kotlin bindings (`blue.catbird.mls`), SHA-256-verified per-ABI `libcatbird_mls.so` binaries (OpenMLS `0.10.0-rc.1` suite `0x0010` `MLKEM768X25519`), and build/packaged receipts. The Rust core owns each account's encrypted SQLCipher database. |
| `:petrel-kotlin`, `:petrel-ozone-kotlin`, `:petrel-catbird-kotlin` | Generated AT Protocol, Ozone moderation, and Catbird lexicon APIs (`blue.catbird.chat.*`, `blue.catbird.partridge.*`, `blue.catbird.circle.*`) from the sibling repositories |

When changing the Rust FFI bindings, regenerate the four-ABI bundle and both receipts together, then pack and publish the matching `mls-jni-<build_id>` GitHub Release asset before CI runs. [Native library guide](mlsffi/README.md)

## Encrypted chat, Partridge backups, and Circles

In chat settings, open **Encrypted Chat & Backup**. On the **Recovery** tab of **Encrypted Devices & Backup**, turn on **Encrypted Chat**. The app verifies the account's OAuth grants (upgrading scopes via Nest `/auth/upgrade` when needed) and probes the personal data server's AT Protocol Spaces capability before registering the device. If multi-device approval is required, approve or pair the new device from an existing enrolled device over a post-OAuth hybrid post-quantum QR handoff.

- **Strict transport separation and sign-out retention**: Standard Bluesky direct messages remain available independently; Catbird never silently falls back or routes messages between encrypted MLS conversations and plain Bluesky DMs. Signing out retains local per-account encrypted SQLCipher chat databases on device rather than wiping them.
- **Partridge message-history backups**: Select **Enable Message Backup** to establish an encrypted history archive under the Partridge namespace (`blue.catbird.partridge.*`, formerly Labyrinth). The status reads **Backup Active** once established; use the configured recovery code or hybrid-PQ QR pairing with an existing device to restore history on a new device.
- **Encrypted Circles**: On Spaces-capable accounts, opt into encrypted Circles (`blue.catbird.circle`) to publish and read audience-restricted encrypted posts (full cross-device UI parity and live qualification tracked under `#220`).
