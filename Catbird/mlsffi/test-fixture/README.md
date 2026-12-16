# Android protocol test library

The JVM and Android instrumentation suites simulate a personal data server, a chat delivery service and an ATProto Space. The tests need all three to return coherent records signed under the fixture accounts’ keys. The test library adds one constructor that opens the real client with the Rust SDK’s in-memory public-read adapter. The standard client constructor still uses the SDK’s independent HTTPS resolver.

Gradle builds this library for the host JVM and for the ARM64 instrumentation APK. It is absent from the app APK. To run against the shipping library on an emulator, select the ordinary startup, SQLCipher and signed-push tests with the instrumentation argument `-e shippingNative true`. To run the two-device enrollment, one-time-code pairing and Circle post fixture, use the default instrumentation process.

Gradle creates the signed-push assets for each instrumentation build. It invokes `export_apple_push_receipt_fixture` from catbird-mls and packages its freshly encrypted synthetic database and test key only in the test APK. If the shipping SDK pin predates that producer, set `CATBIRD_PUSH_FIXTURE_SDK` to a separate catbird-mls checkout at `ebf164ecb9899472204c03d72d97107f94d256e5` or a compatible later revision. The production client checks signer freshness on every run. The test rejects a forged server receipt and decrypts the genuine entry.

To regenerate the Kotlin bindings for the test constructor, start in `Catbird/mlsffi/test-fixture/` after building the shipping module. Use the same Cargo target directory as the shipping SDK build to reuse its dependencies and UniFFI generator.

```bash
export CATBIRD_MLS_DIR="$(cd ../../../../catbird-mls && pwd)"
export CARGO_TARGET_DIR="$CATBIRD_MLS_DIR/target"
./build.sh host
case "$(uname)" in Darwin) extension=dylib ;; *) extension=so ;; esac
cd ../../build/mls-protocol-fixture/host
"$CARGO_TARGET_DIR/debug/uniffi-bindgen" generate \
  --library "lib/libcatbird_android_fixture.$extension" \
  --crate catbird_android_fixture --language kotlin --no-format \
  --out-dir ../../../app/src/sharedTest/kotlin
```

## Golden-50 transcript checks

From `Catbird/`, with the packaged libraries installed and the pinned SDK siblings available, run the native test task against the simulator’s 50 transcripts.

```bash
./gradlew -PcatbirdEnableNativeTests=true \
  -PcatbirdGolden50Dir="$(cd ../../catbird-sim/fixtures/golden_50 && pwd)" \
  :app:testDebugNativeUnitTest --rerun --tests blue.catbird.mls.Golden50ConformanceTest
```

The native test task also accepts `CATBIRD_GOLDEN_50_DIR`. The ordinary JVM task excludes this test by default. The standalone CI checkout lacks the simulator corpus, so the workspace audit runs the check after the simulator verifies its transcripts. Kotlin checks file hashes and protocol invariants and exercises native identifiers and encrypted storage. The simulator owns the full protocol replay.

Only the archived manifest with SHA-256 `097f8c160a9061b936a8d4a2273235ead57360174f8dd1778a41d45e1cba7d72` can contain the former Labyrinth client methods. Its content hashes must also match. Other corpora use the current Partridge namespace.

## Foreground conversation

Install the debug app and its instrumentation APK on an ARM64 emulator. Set `ANDROID_SERIAL` to that emulator and `CATBIRD_PUSH_FIXTURE_SDK` to the SDK checkout at `54ee78f1ab28c1e8c080d439614680f1872078d3` or a compatible later revision containing `mobile_peer::round_trip`. Run `mlsffi/test-fixture/run-foreground.sh` from the Android project root. The runner creates a new encrypted group between two synthetic accounts for each case. It forwards a random host loopback port to the device and removes that mapping when the test ends.

The first case loads the installed app JNI, sends through the Android chat client, and has an independent Rust client verify and decrypt that send. The second case uses the instrumentation library's synthetic identity directory. It receives a signed message from the Rust client, opens the Android conversation and sends a reply through the composer. The peer verifies and decrypts that reply. The test saves the rendered conversation at `/sdcard/Download/catbird-foreground-chat.png`.
