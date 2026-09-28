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

## Validate

```bash
cd ..
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :mlsffi:assembleDebug
```

## Captured encrypted-request candidates

Use `regenerate-pinned.py` for the encrypted-request integration. Checkpoint the
Android working copy before generation. Provide a completed disconnected build
capture with sibling `catbird-mls` and `catbird-atproto` trees; the build manifest
records every tracked input file and the original source revisions. The optional
`capture-request-inputs.py` helper operates only in explicitly supplied `.builds`
workspaces and retains their compiler caches. Await capture completion before
starting compilation.

```bash
python3 mlsffi/regenerate-pinned.py --rust /absolute/build-capture/catbird-mls
python3 mlsffi/regenerate-pinned.py --verify
```

The wrapper builds all four ABIs and Kotlin together, checks source identities
before and after, hashes the exact installed artifacts, and retains replaced
outputs under `mlsffi/_trash/`. It also regenerates the application's guarded
callback delegates from the installed interface. These forwarding consumers
preserve typed UniFFI errors and bind each callback to its creating account and
runtime generation. Their generator is `generate-callback-delegates.py`; do not
hand-edit its output.

A verified manifest means the candidate files are coherent. It does not qualify
request delivery. Run Android host tests, load the installed native pair on a
device, and exercise the local server request flow separately. Historical
candidates must be regenerated after any shared interface or source correction.
