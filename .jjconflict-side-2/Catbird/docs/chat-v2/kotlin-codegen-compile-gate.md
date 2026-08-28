# Kotlin chat-types compile gate: RESOLVED (was FAIL)

**Opened:** 2026-08-14 — the generated `blue.catbird.chat.*` Kotlin did not compile, and
because `:app` depends on that module, the Android app did not build at all.
**Closed:** 2026-08-14, same day, by the Petrel codegen lane. All five retest steps pass.
**Cause:** a gap in the Petrel **Kotlin generator backend** — the def dispatcher fell through
silently for `union`, `bytes`, and plain-`string` defs. Not consumption wiring, not the JDK,
not the lexicons.

Kept as the record of the defect, the controls that localized it, and the measurement traps
it produced — all of which stay useful the next time a generated corpus lands.

## Retest result (acceptance test)

Run against PetrelCatbird Kotlin regenerated at `Aug 14 19:19` from the fixed generator.

| # | step | result |
|---|---|---|
| 1 | regenerate PetrelCatbird Kotlin | done by codegen lane |
| 2 | `:petrel-catbird-kotlin:compileKotlin` | **PASS** — 0 errors (warnings only: redundant `else` on exhaustive `when`) |
| 3 | emission check, **with the v1 `mlsChat` control in the same run** | **PASS** — control valid (5/5); v2 **200/200** declared, up from 179/200 |
| 4 | `:app:assembleDebug` | **PASS** — BUILD SUCCESSFUL in 2m57s |
| 5 | chatv2 core in `:app:testDebugUnitTest` | **PASS** — 31 tests, 0 failures |

Step 3's control is the one that matters most and the easiest to drop: a detector that
reports v1 `mlsChat` as broken is measuring wrong, not finding a second bug. Both of the
wrong intermediate answers recorded below were caught exactly that way.

Step 5 replaces the standalone-harness proxy the chatv2 core was verified against while the
build was red. It now compiles and tests inside `:app` like any other source, and the
harness is gone.

**One thing the retest exposed that the checklist did not predict:** a fresh jj workspace has
no `:mlsffi` generated artifacts, because both the UniFFI Kotlin and the `.so` files are
gitignored (see the FFI seam section of `android-task3-landing-survey.md`). Step 4 cannot run
until they exist — either run `mlsffi/regenerate.sh`, or copy `mlsffi/src/main/{jniLibs,kotlin}`
from a checkout that has them. That is a workspace-setup step, not a build failure, but it
will look like one.

The wider suite is green too: `:app:testDebugUnitTest` in full runs 83 classes / 540 tests,
0 failures, 50 skipped.

---

# The defect, as recorded while it was open

Everything below describes the failure state and is kept for the record.

## Reproduce (historical — these now pass)

```bash
cd /Users/joshlacalamito/Developer/Catbird+Petrel/android-chatv2-ws/Catbird
./gradlew :petrel-catbird-kotlin:compileKotlin    # was 788 errors
./gradlew :app:assembleDebug                      # same failure, via the dependency
```

No `JAVA_HOME` juggling is needed: `gradle/gradle-daemon-jvm.properties` already pins the
Gradle daemon to JBR 21. A bare `java -version` may report 26 from `PATH` — that is **not**
the JVM Gradle uses, and it is not the cause of this failure. Verify with `./gradlew -v`,
which reports `Launcher JVM: 21.0.10` / `Daemon JVM: Compatible with Java 21`.

## The dependency chain

```
:app  ──implementation(project(":petrel-catbird-kotlin"))──▶  :petrel-catbird-kotlin
   app/build.gradle.kts:307                                    settings.gradle.kts:47
                                                               → ../../PetrelCatbird/kotlin
```

`:petrel-catbird-kotlin` is a **cross-repo project include pointing at the live PetrelCatbird
working copy**, not a pinned artifact. So committing the 1.1.0 Kotlin chat output took the
Android client from buildable to unbuildable, and every Android lane — not only v2 chat work —
is blocked behind the generator fix.

## The defect

`blue.catbird.chat.defs` declares 200 defs. The Kotlin backend emits every `object` def and
**declares nothing at all** for 21 of the rest, while the objects it does emit reference them
by name. The generator names types it never declares.

| lexicon def kind | in lexicon | declared | missing |
|---|---|---|---|
| `object` | 159 | 159 | 0 |
| `union` | 14 | 0 | **14** |
| `bytes` | 2 | 0 | **2** |
| `string` (format-only) | 25 | 20 | **5** |

21 missing declarations, **19 of them referenced**, producing 788 errors — all confined to
the 33 `BlueCatbirdChat*.kt` files, zero elsewhere.

Missing `union`: `applicationEmbed`, `applicationFrameBody`, `conversationCreationResult`,
`conversationEntry`, `conversationInventoryItem`, `leafChange`, `leafRecoveryInboxItem`,
`leaveOperationResult`, `participantChange`, `protocolEventPayload`, `recoveryWorkView`,
`signedLeaveOperation`, `signedTransition`, `subscriptionMessage`.
Missing `bytes`: `artifactHash`, `identifierBytes`.
Missing format-only `string`: `bareDid`, `canonicalDatetime`, `deviceId`, `keyId`, `operationId`.

These are not peripheral: `conversationEntry` and `signedTransition` are the protocol's
central types, and `bareDid` / `deviceId` / `canonicalDatetime` carry the master plan's exact
byte-bound predicates. Android cannot express the v2 wire contract in generated types at all.

Representative error:

```
BlueCatbirdChatGetEntries.kt:28:27 Unresolved reference 'BlueCatbirdChatDefsConversationEntry'.
BlueCatbirdChatGetEntries.kt:28:27 Serializer has not been found for type
  'ERROR CLASS: Symbol not found for BlueCatbirdChatDefsConversationEntry'.
```

## Why it is the Kotlin backend specifically

**Swift, from the same lexicon corpus, declares all 21** — 14/14 unions, 2/2 bytes, and the
strings. iOS is unaffected, which is why this shipped unnoticed. Swift's backend is the
working reference for what the Kotlin output should look like.

## Why it was never caught

v1 `blue.catbird.mlsChat.defs` contains **only `object` defs (5 of 5)**, all emitted, and it
compiles clean. The v2 corpus is the first in the Kotlin pipeline to use top-level `union`,
`bytes`, and format-only `string` defs, so the gap was **latent, not a regression**. Anyone
committing the 1.1.0 Kotlin output would have seen 33 new files appear and reasonably
assumed success.

That control matters for a second reason: it is what proves the failure is specific to
these def kinds rather than to the chat corpus, the module, or the toolchain.

## Two measurement traps hit while diagnosing this

Recorded because both produced a confidently wrong intermediate answer.

1. **"The chat types don't exist."** They do. Generated files are flat
   (`BlueCatbirdChatDefs.kt`), not in a `chat/` directory, so `find -type d -name chat`
   returns nothing. Absence of a directory is not absence of types.
2. **"41 defs are missing."** The real figure is 21. Declarations are **nested inside a
   wrapper object** (`object BlueCatbirdChatDefsDefs { ... }`), so a `^`-anchored regex misses
   them, and `knownValues` string enums are emitted under a **doubled** name
   (`BlueCatbirdChatDefsDefs<Name>`, not `BlueCatbirdChatDefs<Name>`) — 20 strings that look
   missing under the obvious pattern are in fact present.

Both were caught by running the **v1 `mlsChat` control**, which a correct detector must show
as fully emitted and compiling. A detector that reports v1 as broken is measuring wrong, not
discovering a second bug.

## What was unblocked meanwhile

`app/src/main/kotlin/blue/catbird/mls/chatv2/` — the clean-chat client core and the
fail-closed `CleanChatGate` — deliberately takes **no dependency on the generated chat types
or on Android**. It compiles and tests today against the app's pinned Kotlin 2.2.10 /
coroutines 1.9.0 / serialization 1.7.3 (31 tests, 0 failures) and drops into `:app` unchanged
once the generator is fixed. Verified out-of-band only while the build was red; it has since
compiled and tested inside `:app` unchanged, exactly as intended.

That design decision is the transferable one: keeping a new client core free of the
generated types and of Android meant a red generated corpus could not block it, and the
"drops in unchanged" claim cost nothing to honour when the fix landed.

## Retest checklist (executed 2026-08-14; all steps passed — see the top of this file)

1. Regenerate PetrelCatbird Kotlin from the fixed generator.
2. `./gradlew :petrel-catbird-kotlin:compileKotlin` — expect zero errors.
3. Re-run the emission check: all 200 `blue.catbird.chat.defs` defs should have a
   declaration, allowing for both the nested-in-wrapper form and the doubled-`Defs` enum
   name. **Keep the v1 `mlsChat` control in the same run** — a detector that reports v1 as
   broken is measuring wrong, not finding a second bug.
4. `./gradlew :app:assembleDebug` — the real gate. Requires `:mlsffi`'s gitignored artifacts
   to be present in the workspace first.
5. Run the chatv2 core through `:app:testDebugUnitTest` and drop the standalone harness.
