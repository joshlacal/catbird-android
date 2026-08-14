# Android: where the clean-chat (v2) orchestrator will land

**Date:** 2026-08-14
**Purpose:** de-risk the catbird-mls Task 3 landing by mapping, before it arrives, where
the Android Rust/UniFFI bridge surfaces chat today and what storage namespaces already
exist. Written from the code, not from plans.

**Status of the client right now:** the Android app **does not build**. `:app` depends on
`:petrel-catbird-kotlin`, whose generated `blue.catbird.chat.*` Kotlin does not compile.
Of the 200 defs in `blue.catbird.chat.defs`, the Kotlin backend emits all 159 `object` defs
but declares **none** of the 14 `union` defs, neither `bytes` def, and 5 of the format-only
`string` defs — 21 missing declarations, 19 of which are referenced by the objects it does
emit, producing 788 compile errors. Swift emits all of them from the same lexicons, so this
is a Kotlin-backend gap, not a lexicon problem. Everything below is therefore a map of the *pre-existing* v1 surface; none of it
is currently compilable end to end.

---

## 1. The FFI seam

```
catbird-mls/ (Rust, OpenMLS)
  └─ build-android.sh  → cross-compiles per-ABI .so via NDK, runs UniFFI
       ├─ mlsffi/src/main/jniLibs/<abi>/libcatbird_mls.so
       └─ mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt   (18,161 lines)
```

`:mlsffi` (`namespace = "blue.catbird.mls"`, all four ABIs; `:app` narrows to `arm64-v8a`)
is a **pure generated artifact module**. Regenerate with
`android/Catbird/mlsffi/regenerate.sh`, which execs `catbird-mls/build-android.sh
--android-module-dir <mlsffi>`.

**Trap for anyone landing Task 3 in a fresh workspace:** both generated outputs are
gitignored (`mlsffi/.gitignore` excludes `/src/main/kotlin/blue/` and `/src/main/jniLibs/`).
A newly created jj workspace contains *neither* — only `regenerate.sh`, `build.gradle.kts`,
and the manifest. `:app` cannot build there until `regenerate.sh` has run once. Do not read
their absence as a broken checkout.

`regenerate.sh` resolves the workspace root as `$SCRIPT_DIR/../../..`. That is correct from
both `android/Catbird/mlsffi` and a sibling workspace such as `android-chatv2-ws/Catbird/mlsffi`,
because both sit at the same depth — but it is a relative-path assumption, so a workspace
created at a different depth would silently resolve to the wrong tree.

### Fragility: the generator post-processes Kotlin with a hardcoded patch list

`catbird-mls/build-android.sh:225-285` runs an inline Python pass over the generated
Kotlin before syncing it into `:mlsffi`. UniFFI emits `class Generic(val \`message\`: String)`
alongside an `override val message` getter, which is a Kotlin name collision against
`Throwable.message`, so the script renames the constructor property to `errorMessage` — in
both the class body and its `FfiConverter`.

The patch list is **hardcoded to exactly two exception types**:
`OrchestratorBridgeException` / `FfiConverterTypeOrchestratorBridgeError`, and
`MlsCommitException` / `FfiConverterTypeMLSCommitError`. Its two failure modes are
asymmetric and both bad:

- A **missing head marker** (class renamed or removed) is *silently skipped* by design —
  the regen succeeds and the Kotlin fails to compile later, far from the cause.
- A **missing tail marker** raises `SystemExit`, killing the Android FFI build outright.

So any new v2 error enum carrying a `message` field needs a matching entry here or the
Android build breaks, in one of those two ways. The Task 3 lane is avoiding `message`-named
fields in v2 error types entirely, which sidesteps it — but the script remains a
hand-maintained list that the v2 FFI rebuild can trip over, and nothing in it announces
that it is incomplete.

### Android and web consume the orchestrator differently

WASM consumes the orchestrator **generically through traits**, so v2's trait-based surface
reaches the web target without per-endpoint binding work. Android consumes it through
**UniFFI**, so the v2 surface landing means regenerating the JNI artifacts — and master-plan
Task 4 requires iOS, Android, and WASM artifacts to be rebuilt from **one Rust revision**.
Android is therefore the platform where a v2 orchestrator change costs a real regeneration
step, and the one most exposed to the patch-list fragility above.

### Callback interfaces the Rust orchestrator exports today

From `catbird_mls.kt`:

| Interface | Line | Implemented on Android by |
|---|---|---|
| `OrchestratorStorageCallback` | 15693 | `MLSPlatformLayer` |
| `OrchestratorApiCallback` | 14584 | `MLSPlatformLayer` |
| `OrchestratorCredentialCallback` | 15292 | `MLSPlatformLayer` |
| `OrchestratorEventCallback` | 15541 | **not implemented** |
| `KeychainAccess` | 14349 | `AndroidKeychainAccess` (`MLSClient.kt:270`) |
| `EpochSecretStorage` / `CredentialValidator` / `ExternalJoinAuthorizer` / `MlsLogger` | 14057 / 13944 / 14283 / 14501 | — |

Principal handles: `MlsContextInterface` (4771), `OrchestratorBridgeInterface` (7591),
`CatbirdClientBridgeInterface` (4274).

`MLSPlatformLayer` (`app/src/main/kotlin/blue/catbird/mls/MLSPlatformLayer.kt`, 2,258 lines)
declares all three implemented callbacks on one class at line 244. It builds no paths and
holds no keys; it is purely the DAO + XRPC bridge. **This is the file the v2 orchestrator
bindings land in or beside**, and at 2,258 lines it is already the largest thing in the MLS
package — a v2 counterpart should be a *new* sibling rather than more arms on this class,
both to keep it readable and because old and new protocols must never interoperate.

`MLSClient.kt` (313 lines) is the only place a Rust store path or encryption key is
constructed (`ensureContext`, lines 64–92). Anything v2 needs from the FFI boundary is
reached through it.

---

## 2. Per-DID storage namespaces that exist today

Two independent persistent stores, plus five `EncryptedSharedPreferences` files.

### Rust/OpenMLS store — the one Task 3 replaces

`MLSClient.ensureContext`, `MLSClient.kt:64–72`:

```kotlin
val didHash = sha256Hex(userDid)
val dbDir = File(appContext.filesDir, "mls-state").apply { mkdirs() }
val dbPath = File(dbDir, "$didHash.db").absolutePath
val encryptionKey = keyStoreManager.getOrCreateDatabaseKey().joinToString("") { "%02x".format(it) }
val context = MlsContext(dbPath, encryptionKey, AndroidKeychainAccess(appContext, userDid))
```

Effective path: `filesDir/mls-state/<sha256hex(did)>.db`.

### Room + SQLCipher mirror

One `@Database`: `data/local/db/MLSDatabase.kt`, version 16, 13 entities. Name derived at
lines 337–343 as `mls_database_<base64url(did)>.db` (the comment says "hash"; it is base64
of the raw DID, truncated to 64 chars). Isolation is belt-and-suspenders: per-DID filename
*plus* a `currentUserDID` / `ownerDid` column on six entities — but seven tables
(`pending_messages`, `own_commits`, `reactions`, `recovery_backoff`, `recovery_global_state`,
`pending_local_deletes`, `sequencer_receipts`) have no DID column and rely on the filename
alone.

### Prefs files

| File | Per-DID? | Defined at |
|---|---|---|
| `catbird_secure_prefs` | no — global `db_key` | `java/blue/catbird/crypto/KeyStoreManager.kt:22` |
| `catbird_content_root_prefs_<sha256hex(did)>` | yes, file and key | `KeyStoreManager.kt:30` |
| `catbird_mls_credentials` | file shared; key is `"${did}__$key"` | `mls/MLSCredentialStore.kt:22,82` |
| `catbird_mls_keychain_<rawDid>` | yes, raw DID in filename | `mls/MLSClient.kt:281` |
| `catbird_auth_prefs` | no — single session | `data/auth/SessionManager.kt:17` |
| `catbird_gateway_sessions` | keys `session_<did>` | `data/auth/AndroidGatewaySessionStore.kt:73` |

### There is no namespace versioning anywhere

No schema version, protocol version, or reset generation appears in any database name,
directory name, or prefs filename. `SECURITY_STORAGE_CAPABILITIES_CONTRACT_VERSION`
(`MLSClient.kt:22`) is an FFI contract check, not a storage namespace.

This matters directly: master-plan Task 5 requires **fresh local-store namespaces and a
protocol-reset identifier, never an in-place migration of old MLS state**. Android has no
existing mechanism to hang that on, so v2 must introduce one. The natural shape, given the
above, is a version segment in the directory rather than the filename — e.g.
`filesDir/mls-state-v2/<sha256hex(did)>.db` and `mls_v2_database_<...>.db` — which leaves
every v1 path byte-identical and makes the discard at cutover a directory delete.

---

## 3. Findings that will bite the v2 landing

These are pre-existing v1 defects found while surveying. None is caused by v2 work, and
none is fixed here, but each one changes what "per-DID isolated storage" currently means.

1. **`MLSDatabase.INSTANCE` is DID-blind.** `MLSDatabase.kt:305,320–324` caches one
   singleton with no key, while `DatabaseProvider` (`di/DatabaseModule.kt:239–245`) keeps a
   per-DID map that delegates into it. The second DID in a process receives the **first
   DID's** database object. Account switching without a process restart reuses the previous
   user's DB file; the `currentUserDID` column filters are what keep this from being a
   visible cross-account leak, and seven tables have no such filter.
2. **The injected database can pin to `"anonymous"`.** `DatabaseModule.provideMLSDatabase`
   (lines 104–108) resolves the DID at first injection, defaulting to `"anonymous"` when no
   session is restored yet. Any DAO touched before session restore pins the whole process to
   `mls_database_YW5vbnltb3Vz.db`.
3. **The SQLCipher passphrase is global**, not per-DID (`KeyStoreManager.getOrCreateDatabaseKey`).
   One key protects the Room DB and every account's Rust store.
4. **Logout does not delete the Rust store.** `AuthRepository.clearMLSData` (lines 350–355)
   clears credentials and the Room DB only. `filesDir/mls-state/<did>.db` — group state, key
   packages, epoch secrets — survives indefinitely, as do `catbird_mls_keychain_<did>` and
   the per-DID content-root key (`KeyStoreManager.deleteContentRootKey` exists and has zero
   callers). Logout then re-login as the same account leaves a Rust store whose Kotlin mirror
   was deleted: a split brain the recovery path has to absorb.
5. **`filesDir/mls_group_avatars/` is not DID-namespaced** (`MLSGroupMetadataResolver.kt:255`),
   so decrypted group avatars persist across accounts.
6. **The Rust store lives in `filesDir`, not `noBackupFilesDir`** — MLS group state is
   included in Android auto-backup unless excluded at the manifest level.
7. **WorkManager unique names carry no DID**: `mls_sync_work`, `mls_key_package_refresh`,
   `mls_push_token_sync` (`workers/`). They survive account switches and act on whichever DID
   the singletons hold.

Item 4 is the one that most directly threatens the cutover requirement to discard existing
MLS state: a v2 namespace alone will not remove v1 bytes, because nothing today removes them.

---

## 4. Realtime: where the event-stream client has to live

`subscribeEvents` is the one endpoint nest **never proxies** — locked decision D6b, and
enforced: nest answers it with a refusal (`service.rs:1923-1930`) rather than forwarding.
The flow is two-legged:

1. `getSubscriptionTicket` is an ordinary DPoP'd **POST** *through nest*, which mints a
   one-use ticket binding DID, device, JKT, auth generation, inventory session, cursor, and
   WS path.
2. The client then opens the WebSocket **directly against the delivery service** with that
   ticket. The upgrade carries no DPoP, so it needs no nest secret.

Two consequences for Android:

- The eventual v2 event-stream client is **not** a client of the nest gateway transport. It
  is a separate WebSocket component pointed at a different origin, unlike v1's realtime path.
  It should not be built as another method on whatever wraps the proxied calls.
- **Do not hardcode the delivery-service origin.** Nest derives that `wss://` URL from its
  own configured external base and spells it out in the refusal body; take it from there or
  from the ticket response. A constant in the client would pin a second host that only
  nest's configuration actually knows, and would drift silently when it changes.

## 5. BGTask identifier note

Master-plan Task 5 calls for renaming `blue.catbird.chat.refresh` so the XRPC namespace is
reserved. That identifier is **iOS-only** (`Catbird/App/Info.plist`,
`ChatBackgroundRefreshManager.swift`) and does not exist anywhere in the Android app; the
rename is already done in the iOS chatv2 workspace. Android's three worker names above are
unrelated and need no rename.

---

## 6. What the v2 client core already provides

`app/src/main/kotlin/blue/catbird/mls/chatv2/` (sealed 2026-08-14, dark and unreferenced):
the nest wire contract (headers, 32-endpoint table, preflight routing), canonical UUIDv4
grammar, the protocol error taxonomy, and `CleanChatGate` — the single fail-closed authority
for "clean-chat capable?". It deliberately takes **no dependency on the generated chat types
or on Android**, so it compiles and tests today despite the build being red, and drops into
`:app` unchanged once the generator is fixed (verified standalone against the app's pinned
Kotlin 2.2.10 / coroutines 1.9.0 / serialization 1.7.3: 29 tests, 0 failures).

Until the generator is fixed, the state the app should install at startup is
`Blocked(CLIENT_BINDINGS_UNAVAILABLE)` — which is exactly the master plan's "explicitly
upgrade-blocked", stated in the client's own terms rather than inferred from a failure.
