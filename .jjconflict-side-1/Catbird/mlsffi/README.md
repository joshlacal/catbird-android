# mlsffi

`android/Catbird/mlsffi` is a generated Android wrapper around the shared `catbird-mls` Rust crate.

## Canonical source

- Rust / UniFFI source of truth: `../../../catbird-mls`
- Kotlin package emitted by UniFFI: `blue.catbird.mls`
- Native library packaged into this module: `libcatbird_mls.so`

Do not hand-edit `src/main/kotlin/blue/catbird/mls/catbird_mls.kt`. Regenerate it from the Rust crate instead.

## Regenerate artifacts

```bash
./regenerate.sh
```

That command rebuilds the Android Rust libraries, regenerates the UniFFI Kotlin bindings, applies the Kotlin exception-field compatibility patch, stages them under `catbird-mls/build/android/mlsffi/`, and syncs the results back into this module.

Checkpoint source changes in the Rust and Android repositories before regenerating. The wrapper uses the Rust checkout's pinned toolchain and locked dependency graph. Set `CATBIRD_MLS_DIR` to an isolated checkout when needed; the same path supplies the binary, bindings, and source contract version.

`native-build-manifest.json` records the source revision, source and lock hashes, UniFFI version, NDK tools, packaging scripts, and the four fresh ABI outputs. `native-packaged-manifest.json` links to that receipt and records the stripped libraries and final Kotlin bytes. Modified source/scripts, missing outputs, partial ABI bundles, and mismatched output hashes fail validation. The contract emitter accepts only a verified complete bundle inside a regeneration invocation. These receipts establish artifact provenance; actual device tests establish runtime behavior.

For a diagnostic partial ABI build, call `catbird-mls/build-android.sh --abi arm64-v8a --no-sync-android-module` directly. The packaged wrapper rejects partial builds.

## Validate

```bash
cd ..
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :mlsffi:assembleDebug
```
